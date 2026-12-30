package si.mybiz.invoices;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/organizations/{org}/credit-note-drafts/{id}")
public class LiveCreditController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final ObjectMapper json;
    private final InvoicePdfRenderer renderer;
    public LiveCreditController(JdbcTemplate db,OrganizationAccess access,ObjectMapper json,InvoicePdfRenderer renderer){
        this.db=db;this.access=access;this.json=json;this.renderer=renderer;
    }
    record Line(int position,String description,String unit,String quantity,String previouslyCreditedQuantity,String amount) {}
    record Preview(UUID id,UUID sourceId,long version,LocalDate issuedOn,String originalReference,LocalDate originalDate,
                   String originalPdfHash,JsonNode seller,JsonNode buyer,String reason,List<Line> changes,
                   String total,String previouslyCredited,String paid,String remaining,String overpayment) {}
    record Reviewed(Preview data,String fingerprint) {}
    record Issue(Long version,String fingerprint,String language) {}
    record Posted(String number,LocalDate issuedOn,String total) {}
    record Existing(Posted posted,long version,String fingerprint,String language) {}
    record Draft(UUID sourceId,long version,String reason) {}
    record Original(InvoicePdfRenderer.BookedData booked,String pdfHash) {}
    record Quantity(int position,BigDecimal quantity) {}
    record StoredFile(String name,byte[] payload) {}

    @GetMapping("/issue-preview")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Reviewed> preview(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestParam long version){
        access.require(user,org,true);
        if(existing(org,id)!=null)throw conflict("Credit already issued");
        var data=prepare(org,id,version,false);
        return noStore(new Reviewed(data,fingerprint(data)));
    }
    @PostMapping("/issue")
    @Transactional(rollbackFor=IOException.class)
    public ResponseEntity<Posted> issue(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Issue request) throws IOException {
        access.require(user,org,true);
        if(request.version()==null||request.version()<1||request.fingerprint()==null||!request.fingerprint().matches("[0-9a-f]{64}")
            ||!("sl".equals(request.language())||"en".equals(request.language())))throw bad();
        // The same tenant lock serializes receipts, allocations, invoice and credit posting.
        db.queryForList("select id from organizations where id=? for no key update",UUID.class,org);
        var previous=existing(org,id);
        if(previous!=null){
            if(previous.version()!=request.version()||!previous.fingerprint().equals(request.fingerprint())
                ||!previous.language().equals(request.language()))throw conflict("Credit already issued");
            return noStore(previous.posted());
        }
        var data=prepare(org,id,request.version(),true);
        var fingerprint=fingerprint(data);
        if(!fingerprint.equals(request.fingerprint()))throw conflict("Credit review changed");
        int year=data.issuedOn().getYear();
        long sequence=db.queryForObject("""
            insert into official_credit_sequences(organization_id,issue_year,last_number) values(?,?,1)
            on conflict(organization_id,issue_year) do update set last_number=official_credit_sequences.last_number+1
            returning last_number
            """,Long.class,org,year);
        var number="CN-"+year+"-"+sequence;
        var pdf=renderer.renderCredit(number,data,"sl".equals(request.language()));
        var actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,user.getName());
        db.update("""
            insert into official_credit_notes(organization_id,credit_draft_id,source_id,issue_year,sequence_number,
                issued_on,issued_by,source_version,review_fingerprint,language,credit_total,snapshot,file_name,payload)
            values(?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?)
            """,org,id,data.sourceId(),year,sequence,data.issuedOn(),actor,data.version(),fingerprint,
            request.language(),new BigDecimal(data.total()),json.writeValueAsString(data),pdf.filename(),pdf.bytes());
        return noStore(new Posted(number,data.issuedOn(),data.total()));
    }
    @GetMapping("/issued")
    public ResponseEntity<Posted> issued(Principal user,@PathVariable UUID org,@PathVariable UUID id){
        access.require(user,org,false);
        var row=existing(org,id);if(row==null)throw missing();
        return noStore(row.posted());
    }
    @GetMapping(value="/pdf",produces=MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdf(Principal user,@PathVariable UUID org,@PathVariable UUID id){
        access.require(user,org,false);
        var rows=db.query("select file_name,payload from official_credit_notes where organization_id=? and credit_draft_id=?",
            (rs,n)->new StoredFile(rs.getString(1),rs.getBytes(2)),org,id);
        if(rows.isEmpty())throw missing();
        var file=rows.getFirst();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.name(),StandardCharsets.UTF_8).build().toString())
            .body(file.payload());
    }
    private Existing existing(UUID org,UUID id){
        var rows=db.query("""
            select issue_year,sequence_number,issued_on,credit_total,source_version,review_fingerprint,language
            from official_credit_notes where organization_id=? and credit_draft_id=?
            """,(rs,n)->new Existing(new Posted("CN-"+rs.getInt(1)+"-"+rs.getLong(2),rs.getObject(3,LocalDate.class),
                rs.getBigDecimal(4).toPlainString()),rs.getLong(5),rs.getString(6),rs.getString(7)),org,id);
        return rows.isEmpty()?null:rows.getFirst();
    }
    private Preview prepare(UUID org,UUID id,long version,boolean lock){
        var drafts=db.query("""
            select official_source_id,version,reason from credit_note_drafts where organization_id=? and id=?
            """+(lock?" for update":""),(rs,n)->new Draft(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3)),org,id);
        if(drafts.isEmpty())throw missing();
        var draft=drafts.getFirst();
        if(draft.sourceId()==null||draft.version()!=version)throw conflict("Credit draft changed");
        var originals=db.query("""
            select i.issue_year,i.sequence_number,i.issued_on,i.vat_attestation_id,i.snapshot::text,o.sha256
            from official_invoices i join official_invoice_originals o using(organization_id,draft_id)
            where i.organization_id=? and i.draft_id=?
            """,(rs,n)->new Original(new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),rs.getObject(3,LocalDate.class),
                rs.getLong(4),rs.getString(5)),rs.getString(6)),org,draft.sourceId());
        if(originals.isEmpty())throw unsupported();
        var original=originals.getFirst();
        var snapshot=json.readTree(original.booked().snapshot());
        List<CreditAmounts.OriginalLine> source;
        try{
            BookedInvoiceContent.verifiedSubtotal(snapshot,original.booked());
            source=CreditAmounts.originalLines(snapshot,"OFFICIAL");
        }catch(IllegalArgumentException ex){throw unsupported();}
        var date=RecurringDrafts.today();
        if(date.isBefore(original.booked().issuedOn()))throw conflict("Credit date before original");
        var quantities=db.query("""
            select source_position,credited_quantity from credit_note_draft_lines
            where organization_id=? and credit_draft_id=? order by source_position
            """,(rs,n)->new Quantity(rs.getInt(1),rs.getBigDecimal(2)),org,id);
        if(quantities.isEmpty())throw bad();
        var past=db.query("""
            select (line->>'position')::int,sum((line->>'quantity')::numeric)
            from official_credit_notes c cross join lateral jsonb_array_elements(c.snapshot->'changes') line
            where c.organization_id=? and c.source_id=? group by 1
            """,rs->{var m=new java.util.HashMap<Integer,BigDecimal>();while(rs.next())m.put(rs.getInt(1),rs.getBigDecimal(2));return m;},org,draft.sourceId());
        var lines=new ArrayList<Line>();
        var total=new BigDecimal("0.00");
        for(var q:quantities){
            if(q.position()<0||q.position()>=source.size())throw bad();
            var line=source.get(q.position());
            var before=past.getOrDefault(q.position(),BigDecimal.ZERO);
            var after=before.add(q.quantity());
            if(after.compareTo(line.quantity())>0)throw conflict("Credit exceeds remaining quantity");
            var old=before.signum()==0?BigDecimal.ZERO:CreditAmounts.forQuantity(line,before);
            var amount=CreditAmounts.forQuantity(line,after).subtract(old);
            lines.add(new Line(q.position(),line.description(),line.unit(),q.quantity().toPlainString(),before.toPlainString(),money(amount)));
            total=total.add(amount);
        }
        if(total.signum()<=0)throw conflict("No remaining credit amount");
        var balance=db.queryForMap("""
            select invoice_total,credited_total,paid_total from receivable_balances
            where organization_id=? and source_mode='OFFICIAL' and invoice_id=?
            """,org,draft.sourceId());
        var prior=(BigDecimal)balance.get("credited_total");
        var paid=(BigDecimal)balance.get("paid_total");
        var net=((BigDecimal)balance.get("invoice_total")).subtract(prior).subtract(total);
        if(net.signum()<0)throw conflict("Credit exceeds invoice");
        return new Preview(id,draft.sourceId(),version,date,original.booked().year()+"-"+original.booked().sequence(),
            original.booked().issuedOn(),original.pdfHash(),snapshot.path("seller"),snapshot.path("buyer"),draft.reason(),
            List.copyOf(lines),money(total),money(prior),money(paid),money(net.subtract(paid).max(BigDecimal.ZERO)),
            money(paid.subtract(net).max(BigDecimal.ZERO)));
    }
    private String fingerprint(Preview p){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(p)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static String money(BigDecimal n){return n.setScale(2).toPlainString();}
    private static <T> ResponseEntity<T> noStore(T v){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid credit request");}
    private static ResponseStatusException unsupported(){return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Source invoice is not supported");}
    private static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}
}
