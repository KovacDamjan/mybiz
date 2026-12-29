package si.mybiz.invoices;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/booked-invoices")
public class LiveInvoiceController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final InvoiceReadiness readiness;
    private final InvoicePdfRenderer renderer;

    public LiveInvoiceController(JdbcTemplate db,OrganizationAccess access,InvoiceReadiness readiness,InvoicePdfRenderer renderer) {
        this.db=db;this.access=access;this.readiness=readiness;this.renderer=renderer;
    }

    public record Request(Long version,String reviewFingerprint,Boolean acknowledged,String language,String recipientRoute,String paymentMethod) {}
    public record Issued(String number,LocalDate issuedOn) {}
    record Original(String filename,byte[] bytes) {}

    @PostMapping("/{id}/issue")
    @Transactional(rollbackFor=IOException.class)
    public ResponseEntity<Issued> issue(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Request cmd) throws IOException {
        access.require(user,org,true);
        if(cmd==null||cmd.version()==null||cmd.version()<1||!Boolean.TRUE.equals(cmd.acknowledged())
            ||cmd.reviewFingerprint()==null||!cmd.reviewFingerprint().matches("[0-9a-f]{64}")
            ||!("sl".equals(cmd.language())||"en".equals(cmd.language()))
            ||!"PRIVATE_BUSINESS_CONFIRMED".equals(cmd.recipientRoute())
            ||!"BANK_TRANSFER".equals(cmd.paymentMethod()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        db.queryForList("select id from organizations where id=? for no key update",UUID.class,org);
        db.queryForList("select id from invoice_drafts where organization_id=? and id=? for update",UUID.class,org,id);
        var previous=original(org,id);
        if(previous==null && !readiness.liveVatEvidencePermits(org,id))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Current FURS VAT registration unavailable");
        var actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,user.getName());
        try {
            var result=db.queryForObject("""
                select issue_year,sequence_number,issued_on from book_live_invoice(?,?,?,?,?,?,?,?)
                """,(rs,n)->new Issued(rs.getInt(1)+"-"+rs.getLong(2),rs.getObject(3,LocalDate.class)),
                 org,id,cmd.version(),actor,cmd.reviewFingerprint(),cmd.language(),cmd.recipientRoute(),cmd.paymentMethod());
            if(previous==null){
                var booked=db.queryForObject("""
                    select issue_year,sequence_number,issued_on,vat_attestation_id,
                        document_pdf_snapshot(organization_id,snapshot)::text
                    from official_invoices where organization_id=? and draft_id=?
                    """,(rs,n)->new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),
                        rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),org,id);
                var pdf=renderer.renderIssued(booked,"sl".equals(cmd.language()));
                db.update("insert into official_invoice_originals(organization_id,draft_id,file_name,payload) values(?,?,?,?)",
                    org,id,pdf.filename(),pdf.bytes());
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
        } catch(DataAccessException e) {
            if(e.getMostSpecificCause() instanceof java.sql.SQLException sql){
                if("P0002".equals(sql.getSQLState()))throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                if("42501".equals(sql.getSQLState()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                if("23514".equals(sql.getSQLState()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Invoice review changed");
            }
            throw e;
        }
    }

    @GetMapping(value="/{id}/pdf",produces=MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdf(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);
        var file=original(org,id);
        if(file==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.filename(),StandardCharsets.UTF_8).build().toString())
            .body(file.bytes());
    }

    private Original original(UUID org,UUID id){
        var rows=db.query("select file_name,payload from official_invoice_originals where organization_id=? and draft_id=?",
            (rs,n)->new Original(rs.getString(1),rs.getBytes(2)),org,id);
        return rows.isEmpty()?null:rows.getFirst();
    }
}
