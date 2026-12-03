package si.mybiz.invoices;

import java.io.IOException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

/** Internal rehearsal only. Never resolve samples as the originals of a legal invoice. */
@Service
class BookedSampleArchive {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final TestInvoiceIssuance testMode;
    private final InvoicePdfRenderer renderer;

    BookedSampleArchive(JdbcTemplate db,OrganizationAccess access,TestInvoiceIssuance testMode,InvoicePdfRenderer renderer){
        this.db=db;this.access=access;this.testMode=testMode;this.renderer=renderer;
    }

    record ArchivedSample(String language,String filename,String sha256,String sourceHash,byte[] content) {}
    private record Source(InvoicePdfRenderer.BookedData booked,String hash) {}

    @Transactional(rollbackFor=IOException.class)
    public List<ArchivedSample> archivePair(Principal owner,UUID org,UUID draft) throws IOException {
        requireRehearsalOwner(owner,org);
        // Serialize first capture of both languages for observers of the same ledger row.
        var sources=db.query("""
            select issue_year,sequence_number,issued_on,vat_attestation_id,
                document_pdf_snapshot(organization_id,snapshot)::text,
                encode(sha256(convert_to(snapshot::text,'UTF8')),'hex')
            from official_invoices where organization_id=? and draft_id=? for no key update
            """,(rs,row)->new Source(new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),
                rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),rs.getString(6)),org,draft);
        if(sources.isEmpty())throw missing();
        var source=sources.getFirst();
        var existing=query(org,draft);
        if(!existing.isEmpty())return checkedPair(existing,source.hash());

        var sl=renderer.renderBookedSample(source.booked(),true);
        var en=renderer.renderBookedSample(source.booked(),false);
        var actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,owner.getName());
        store(org,draft,actor,"sl",sl,source.hash());
        store(org,draft,actor,"en",en,source.hash());
        return checkedPair(query(org,draft),source.hash());
    }

    private static List<ArchivedSample> checkedPair(List<ArchivedSample> samples,String expectedHash){
        if(samples.size()!=2||!samples.getFirst().language().equals("en")||!samples.getLast().language().equals("sl")
            ||samples.stream().anyMatch(sample->!sample.sourceHash().equals(expectedHash)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Incomplete or conflicting sample archive");
        return samples;
    }

    private void store(UUID org,UUID draft,UUID actor,String language,InvoicePdfRenderer.Document doc,String sourceHash){
        db.queryForObject("select store_booked_sample_pdf(?,?,?,?,?,?,?)",String.class,
            org,draft,actor,language,doc.filename(),sourceHash,doc.bytes());
    }

    private List<ArchivedSample> query(UUID org,UUID draft){
        return db.query("""
            select language,file_name,sha256,snapshot_hash,payload from booked_invoice_sample_pdfs
            where organization_id=? and draft_id=? order by language
            """,(rs,row)->new ArchivedSample(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getBytes(5)),org,draft);
    }

    private void requireRehearsalOwner(Principal user,UUID org){
        access.require(user,org,true);
        if(!testMode.enabled())throw missing();
    }

    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
}
