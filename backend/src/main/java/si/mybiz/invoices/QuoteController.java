package si.mybiz.invoices;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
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

@RestController
@RequestMapping("/api/v1/organizations/{org}/quotes")
public class QuoteController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final InvoicePdfRenderer pdf;

    public QuoteController(JdbcTemplate db,OrganizationAccess access,InvoicePdfRenderer pdf) {
        this.db=db; this.access=access; this.pdf=pdf;
    }
    public record Quote(Long version, UUID partnerId, LocalDate invoiceDate, LocalDate dueDate, String notes,
        BigDecimal documentDiscount, List<InvoiceDraftController.Line> lines) {}
    record Convert(Long version) {}
    record QuotePdfSource(long version,String snapshot) {}
    record Head(UUID partner,LocalDate date,LocalDate validThrough,long version,UUID converted,String notes,BigDecimal discount,BigDecimal total) {}

    @GetMapping
    public List<Map<String,Object>> list(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);
        if(page<0||page>1_000_000)throw bad();
        return db.queryForList("""
            select q.id,q.partner_id,q.party_snapshot #>> '{buyer,name}' as partner_name,q.quote_date::text as invoice_date,q.valid_through::text as due_date,
                q.total::text as total,q.version,q.converted_draft_id
            from sales_quotes q
            where q.organization_id=? order by q.updated_at desc,q.id limit 25 offset ?
            """,org,page*25);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> get(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);
        return read(org,id);
    }

    @GetMapping(value="/{id}/pdf",produces=MediaType.APPLICATION_PDF_VALUE)
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> exportPdf(Principal user,@PathVariable UUID org,@PathVariable UUID id,
            @RequestParam long version,@RequestParam(defaultValue="sl") String locale,
            @RequestParam(defaultValue="false") boolean download) throws IOException {
        access.require(user,org,false);
        if(version<1||(!"sl".equals(locale)&&!"en".equals(locale)))throw bad();
        var rows=db.query("""
            select q.version,(document_pdf_snapshot(q.organization_id,q.party_snapshot) || jsonb_build_object('mode','QUOTE','quoteDate',q.quote_date,
                'validThrough',q.valid_through,'total',q.total::text,'documentDiscount',q.document_discount::text,
                'notes',q.notes,'lines',(select jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
                    'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text)
                    order by l.position) from sales_quote_lines l where l.organization_id=q.organization_id and l.quote_id=q.id)))::text
            from sales_quotes q where q.organization_id=? and q.id=?
            """,(rs,row)->new QuotePdfSource(rs.getLong(1),rs.getString(2)),org,id);
        if(rows.isEmpty())throw missing();
        var saved=rows.getFirst();
        if(saved.version()!=version)throw conflict("Quote changed");
        var result=pdf.renderQuote(saved.snapshot(),id,version,"sl".equals(locale));
        var disposition=(download?ContentDisposition.attachment():ContentDisposition.inline()).filename(result.filename()).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString()).body(result.bytes());
    }

    @PutMapping("/{id}")
    @Transactional
    public Map<String,Object> save(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Quote quote) {
        access.require(user,org,true);
        if(quote.version()==null||quote.version()<0||quote.partnerId()==null||quote.invoiceDate()==null||quote.dueDate()==null||
            quote.invoiceDate().getYear()<1900||quote.dueDate().getYear()>9999||quote.dueDate().isBefore(quote.invoiceDate()))throw bad();
        if(quote.version()>0){
            var head=lock(org,id);
            if(head.converted()!=null||head.version()!=quote.version())throw conflict("Quote changed or was converted");
        }
        paymentDays(org,quote.partnerId());
        var values=DraftAmounts.prepare(org,id,quote.notes(),quote.documentDiscount(),quote.lines());
        int changed;
        if(quote.version()==0){
            changed=db.update("""
                insert into sales_quotes(id,organization_id,partner_id,quote_date,valid_through,notes,document_discount,total,version,party_snapshot)
                values(?,?,?,?,?,?,?,?,1,build_quote_party_snapshot(?,?)) on conflict(id) do nothing
                """,id,org,quote.partnerId(),quote.invoiceDate(),quote.dueDate(),values.notes(),values.discount(),values.total(),org,quote.partnerId());
        }else{
            changed=db.update("""
                update sales_quotes set partner_id=?,quote_date=?,valid_through=?,notes=?,document_discount=?,total=?,
                    version=version+1,updated_at=now(),party_snapshot=build_quote_party_snapshot(?,?)
                where organization_id=? and id=?
                """,quote.partnerId(),quote.invoiceDate(),quote.dueDate(),values.notes(),values.discount(),values.total(),
                org,quote.partnerId(),org,id);
        }
        if(changed!=1)throw conflict("Quote changed");
        db.update("delete from sales_quote_lines where organization_id=? and quote_id=?",org,id);
        db.batchUpdate("""
            insert into sales_quote_lines(organization_id,quote_id,position,product_id,description,unit,quantity,price,discount,amount)
            values(?,?,?,?,?,?,?,?,?,?)
            """,values.rows());
        return read(org,id);
    }

    @PostMapping("/{id}/convert")
    @Transactional
    public Map<String,UUID> convert(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Convert request) {
        access.require(user,org,true);
        if(request.version()==null||request.version()<1)throw bad();
        var head=lock(org,id);
        if(head.version()!=request.version())throw conflict("Quote changed");
        if(head.converted()!=null)return Map.of("draft_id",head.converted());
        var today=db.queryForObject("select (clock_timestamp() at time zone 'Europe/Ljubljana')::date",LocalDate.class);
        if(today.isBefore(head.date())||today.isAfter(head.validThrough())||head.total().signum()<=0)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Quote is outside its validity period or has no payable amount");
        var due=today.plusDays(paymentDays(org,head.partner()));
        var draft=UUID.randomUUID();
        db.update("""
            insert into invoice_drafts(id,organization_id,partner_id,invoice_date,due_date,notes,document_discount,total,version)
            values(?,?,?,?,?,?,?,?,1)
            """,draft,org,head.partner(),today,due,head.notes(),head.discount(),head.total());
        if(db.update("""
            insert into invoice_draft_lines(organization_id,draft_id,position,product_id,description,unit,quantity,price,discount,amount)
            select organization_id,?,position,product_id,description,unit,quantity,price,discount,amount
            from sales_quote_lines where organization_id=? and quote_id=?
            """,draft,org,id)==0)throw conflict("Quote has no lines");
        db.update("update sales_quotes set converted_draft_id=?,updated_at=now() where organization_id=? and id=?",draft,org,id);
        return Map.of("draft_id",draft);
    }

    private int paymentDays(UUID org,UUID partner) {
        var days=db.queryForList("""
            select payment_days from business_partners where organization_id=? and id=? and active
                and country='SI' and kind in ('CUSTOMER','BOTH') for share
            """,Integer.class,org,partner);
        if(days.isEmpty())throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Select an active domestic customer");
        return days.getFirst();
    }

    private Head lock(UUID org,UUID id) {
        var rows=db.query("""
            select partner_id,quote_date,valid_through,version,converted_draft_id,notes,document_discount,total
            from sales_quotes where organization_id=? and id=? for update
            """,(rs,row)->new Head(rs.getObject(1,UUID.class),rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class),
                rs.getLong(4),rs.getObject(5,UUID.class),rs.getString(6),rs.getBigDecimal(7),rs.getBigDecimal(8)),org,id);
        if(rows.isEmpty())throw missing();
        return rows.getFirst();
    }

    private Map<String,Object> read(UUID org,UUID id) {
        var rows=db.queryForList("""
            select id,partner_id,quote_date::text as invoice_date,valid_through::text as due_date,notes,
                document_discount::text as document_discount,total::text as total,version,converted_draft_id,
                party_snapshot #>> '{buyer,name}' as buyer_name
            from sales_quotes where organization_id=? and id=?
            """,org,id);
        if(rows.isEmpty())throw missing();
        var result=rows.getFirst();
        result.put("lines",db.queryForList("""
            select product_id,description,unit,quantity::text as quantity,price::text as price,
                discount::text as discount,amount::text as amount
            from sales_quote_lines where organization_id=? and quote_id=? order by position
            """,org,id));
        return result;
    }

    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid quote");}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> constraint(){return Map.of("code","QUOTE_CONSTRAINT");}
}
