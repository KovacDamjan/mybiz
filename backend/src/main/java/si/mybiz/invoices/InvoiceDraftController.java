package si.mybiz.invoices;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/invoice-drafts")
public class InvoiceDraftController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final TestInvoiceIssuance issuance;
    private final TestInvoicePdf pdf;
    private final InvoiceReadiness readiness;
    private final InvoiceVatSettings vatSettings;

    public InvoiceDraftController(JdbcTemplate db, OrganizationAccess access, TestInvoiceIssuance issuance, TestInvoicePdf pdf, InvoiceReadiness readiness, InvoiceVatSettings vatSettings) {
        this.db = db;
        this.access = access;
        this.issuance = issuance;
        this.pdf = pdf;
        this.readiness = readiness;
        this.vatSettings = vatSettings;
    }

    public record Line(UUID productId, String description, String unit, BigDecimal quantity, BigDecimal price, BigDecimal discount, InvoiceVatRates.Code vatRateCode) {
        public Line(UUID productId,String description,String unit,BigDecimal quantity,BigDecimal price,BigDecimal discount) {
            this(productId,description,unit,quantity,price,discount,null);
        }
    }
    public record Draft(Long version, UUID partnerId, LocalDate invoiceDate, LocalDate dueDate, LocalDate serviceDate, LocalDate serviceStartDate,
                        String notes, BigDecimal documentDiscount, List<Line> lines, Boolean domesticStandardVat, Boolean pricesIncludeVat) {}

    record IssueRequest(Long version) {}
    record ReviewRehearsal(Long version, String reviewFingerprint, Boolean acknowledged) {}
    record ReviewSample(Long version,String reviewFingerprint) {}
    record PreviewData(String json, String fingerprint) {}

    @GetMapping("/{id}/issue-readiness")
    public InvoiceReadiness.Result issueReadiness(Principal user, @PathVariable UUID org, @PathVariable UUID id) {
        access.require(user,org,false);
        return readiness.check(org,id);
    }

    @GetMapping(value="/{id}/official-preview", produces=MediaType.APPLICATION_JSON_VALUE)
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<String> officialPreview(Principal user, @PathVariable UUID org, @PathVariable UUID id,
                                                   @RequestParam long version) {
        access.require(user,org,true);
        if (version<1) throw bad();
        var preview=loadOfficialPreview(org,id,version,false);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(preview.json());
    }

    // Test-mode rehearsal only. No numbering, persistence, dispatch or official booking.
    @PostMapping("/{id}/official-preview/rehearsal")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> rehearseOfficialReview(Principal user, @PathVariable UUID org,
            @PathVariable UUID id, @RequestBody ReviewRehearsal request) {
        access.require(user,org,true);
        if (!issuance.enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (request.version()==null || request.version()<1 || !Boolean.TRUE.equals(request.acknowledged())
            || request.reviewFingerprint()==null || !request.reviewFingerprint().matches("[0-9a-f]{64}")) throw bad();
        var current=loadOfficialPreview(org,id,request.version(),false);
        if (!current.fingerprint().equals(request.reviewFingerprint()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Invoice review changed");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(Map.of("mode","REHEARSAL","confirmed",true,"issued",false));
    }

    // Unnumbered layout rehearsal. This does not book, archive or send the invoice.
    @PostMapping(value="/{id}/official-preview/sample-pdf", produces=MediaType.APPLICATION_PDF_VALUE)
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> sampleReviewPdf(Principal user,@PathVariable UUID org,@PathVariable UUID id,
            @RequestBody ReviewSample request,@RequestParam(defaultValue="sl") String locale) throws IOException {
        access.require(user,org,true);
        if(!issuance.enabled())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if(request.version()==null||request.version()<1||request.reviewFingerprint()==null
            ||!request.reviewFingerprint().matches("[0-9a-f]{64}")||!("sl".equals(locale)||"en".equals(locale)))throw bad();
        var current=loadOfficialPreview(org,id,request.version(),true);
        if(!current.fingerprint().equals(request.reviewFingerprint()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Invoice review changed");
        var result=pdf.renderReview(current.json(),"sl".equals(locale));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,pdfAttachment(result.filename()))
            .body(result.bytes());
    }

    private PreviewData loadOfficialPreview(UUID org, UUID id, long version, boolean forPdf) {
        if (!readiness.currentVatEvidencePermits(org,id)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Current FURS VAT registration unavailable");
        try {
            return db.queryForObject("""
                with input(org,draft,version) as (values (?::uuid,?::uuid,?::bigint)),
                reviewed as materialized (
                    select *,build_reviewed_invoice_snapshot(org,draft,version,
                        (statement_timestamp() at time zone 'Europe/Ljubljana')::date) as payload from input
                ), fingerprints as (
                    select org,payload,official_invoice_review_fingerprint(org,draft,version,payload) as fingerprint from reviewed
                )
                select ((case when ? then document_pdf_snapshot(org,payload) else payload end)
                    || jsonb_build_object('mode','PREVIEW','reviewFingerprint',fingerprint))::text,fingerprint
                from fingerprints
                """,(rs,row)->new PreviewData(rs.getString(1),rs.getString(2)),org,id,version,forPdf);
        } catch (org.springframework.dao.DataAccessException e) {
            if (e.getMostSpecificCause() instanceof java.sql.SQLException sql) {
                if ("P0002".equals(sql.getSQLState())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                if ("23514".equals(sql.getSQLState())) throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft not ready for preview");
            }
            throw e;
        }
    }

    @GetMapping("/capabilities")
    public Map<String,Boolean> capabilities(Principal user, @PathVariable UUID org) {
        access.require(user,org,false);
        return Map.of("testIssuance",issuance.enabled(),"reviewedIssuance",true);
    }

    @PostMapping("/{id}/issue-test")
    public Map<String,Object> issueTest(Principal user, @PathVariable UUID org, @PathVariable UUID id,
                                        @RequestBody IssueRequest request) {
        access.require(user,org,true);
        if (request.version()==null || request.version()<1) throw bad();
        return issuance.issue(org,id,request.version(),user);
    }

    @PostMapping("/{id}/issue-reviewed")
    public ResponseEntity<Map<String,Object>> issueReviewed(Principal user, @PathVariable UUID org,
            @PathVariable UUID id, @RequestBody ReviewRehearsal request) {
        access.require(user,org,true);
        if (request.version()==null || request.version()<1 || !Boolean.TRUE.equals(request.acknowledged())
            || request.reviewFingerprint()==null || !request.reviewFingerprint().matches("[0-9a-f]{64}")) throw bad();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(issuance.issueReviewed(org,id,request.version(),request.reviewFingerprint(),user));
    }

    @GetMapping(value="/{id}/draft-pdf", produces=MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> draftPdf(Principal user, @PathVariable UUID org, @PathVariable UUID id,
                                          @RequestParam long version,
                                          @RequestParam(defaultValue="sl") String locale) throws IOException {
        access.require(user,org,false);
        if (version<1 || !("sl".equals(locale)||"en".equals(locale))) throw bad();
        var rows=db.query("""
            select d.version, exists(select 1 from test_invoice_issuances t where t.organization_id=d.organization_id and t.draft_id=d.id)
                or exists(select 1 from official_invoices i where i.organization_id=d.organization_id and i.draft_id=d.id),
                document_pdf_snapshot(d.organization_id,jsonb_build_object(
                    'mode','DRAFT','draftDate',d.invoice_date,'dueDate',d.due_date,'serviceDate',d.service_date,'serviceStartDate',d.service_start_date,'notes',d.notes,
                    'documentDiscount',d.document_discount::text,'total',d.total::text,'domesticStandardVat',d.domestic_standard_vat,
                    'pricesIncludeVat',d.prices_include_vat,
                    'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
                        'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number),
                    'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
                        'city',p.city,'taxNumber',p.tax_number,'registrationNumber',p.registration_number),
                    'lines',(select jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
                        'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text,'vatRateCode',l.vat_rate_code)
                        order by l.position) from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id)
                ) || CASE WHEN d.prices_include_vat THEN coalesce(gross_invoice_amounts(d.organization_id,d.id,
                    EXISTS (SELECT 1 FROM invoice_vat_attestations a WHERE a.id=(SELECT max(last.id) FROM invoice_vat_attestations last WHERE last.organization_id=d.organization_id)
                        AND a.status='SI_SMALL_BUSINESS_EXEMPT' AND d.invoice_date BETWEEN a.valid_from AND a.valid_through
                        AND d.service_date BETWEEN a.valid_from AND a.valid_through
                        AND coalesce(d.service_start_date,d.service_date) BETWEEN a.valid_from AND a.valid_through)), '{}'::jsonb) ELSE '{}'::jsonb END
                || document_logo_reference(o.document_logo_digest))::text
            from invoice_drafts d join organizations o on o.id=d.organization_id
            join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
            where d.organization_id=? and d.id=?
            """,(rs,row)->new DraftPdfData(rs.getLong(1),rs.getBoolean(2),rs.getString(3)),org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var data=rows.getFirst();
        if(data.version()!=version || data.issued())throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed or was issued");
        var result=pdf.renderDraft(data.snapshot(),"sl".equals(locale));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,pdfAttachment(result.filename()))
            .body(result.bytes());
    }

    private record DraftPdfData(long version,boolean issued,String snapshot) {}

    @GetMapping(value="/{id}/test-issuance", produces="application/json")
    public String testSnapshot(Principal user, @PathVariable UUID org, @PathVariable UUID id) {
        access.require(user,org,false);
        return issuance.readSnapshot(org,id,false);
    }

    @GetMapping(value="/{id}/test-issuance/pdf", produces=MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> testPdf(Principal user, @PathVariable UUID org, @PathVariable UUID id,
                                          @RequestParam(defaultValue="sl") String locale) throws IOException {
        access.require(user,org,false);
        if (!"sl".equals(locale) && !"en".equals(locale)) throw bad();
        var result=pdf.render(issuance.readSnapshot(org,id,true), "sl".equals(locale));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, pdfAttachment(result.filename()))
            .body(result.bytes());
    }

    @GetMapping
    public List<Map<String,Object>> list(Principal user, @PathVariable UUID org,
                                         @RequestParam(defaultValue="0") int page,
                                         @RequestParam(required=false,defaultValue="") String stage,
                                         @RequestParam(defaultValue="") String q) {
        access.require(user, org, false);
        if (page < 0 || page > 1_000_000 || q.length()>120) throw bad();
        if(!stage.isEmpty()){
            // Worklist views use the locked buyer/date/total rather than a subsequently edited master record.
            String condition=switch(stage){
                case "ALL"->"true";
                case "WORK"->"t.draft_id is null or i.draft_id is not null";
                case "DRAFT"->"t.draft_id is null and i.draft_id is null";
                case "TEST"->"t.draft_id is not null and i.draft_id is null";
                case "ISSUED"->"i.draft_id is not null";
                default->throw bad();
            };
            String order=switch(stage){
                case "TEST"->"t.issued_on desc,t.sequence_number desc,d.id";
                case "ISSUED"->"i.issued_on desc,i.sequence_number desc,d.id";
                default->"d.updated_at desc,d.id";
            };
            return db.queryForList("""
                select d.id,d.partner_id,d.version,
                  coalesce(i.snapshot#>>'{buyer,name}',t.snapshot#>>'{buyer,name}',p.name) as partner_name,
                  coalesce(i.issued_on,t.issued_on,d.invoice_date)::text as invoice_date,
                  coalesce(i.snapshot->>'dueDate',t.snapshot->>'dueDate',d.due_date::text) as due_date,
                  coalesce(i.snapshot->>'total',t.snapshot->>'total',d.total::text) as total,
                  t.test_number,case when i.draft_id is not null then i.issue_year||'-'||i.sequence_number end as official_reference
                from invoice_drafts d join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
                left join test_invoice_issuances t on t.organization_id=d.organization_id and t.draft_id=d.id
                left join official_invoices i on i.organization_id=d.organization_id and i.draft_id=d.id
                where d.organization_id=? and (%s)
                  and position(lower(?) in lower(concat_ws(' ',
                    coalesce(i.snapshot#>>'{buyer,name}',t.snapshot#>>'{buyer,name}',p.name),
                    t.test_number,case when i.draft_id is not null then i.issue_year||'-'||i.sequence_number end)))>0
                order by %s limit 25 offset ?
                """.formatted(condition,order),org,q.strip(),page*25);
        }
        return db.queryForList("""
            select d.id,d.partner_id,p.name as partner_name,d.invoice_date::text as invoice_date,d.due_date::text as due_date,d.total::text as total,d.version,t.test_number
            from invoice_drafts d join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
            left join test_invoice_issuances t on t.organization_id=d.organization_id and t.draft_id=d.id
            where d.organization_id=? order by d.updated_at desc,d.id limit 25 offset ?
            """, org, page * 25);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> get(Principal user, @PathVariable UUID org, @PathVariable UUID id) {
        access.require(user, org, false);
        return read(org, id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<Void> delete(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestParam long version){
        access.require(user,org,true);
        if(version<1)throw bad();
        if(issuance.lockDraft(org,id)!=version||isIssued(org,id))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed or was issued");
        // Keep the period as cancelled so a recurrence can never recreate it.
        // If another dependency (for example a converted quote) blocks deletion,
        // the transaction also rolls back the cancellation.
        db.update("""
            update recurring_invoice_runs set draft_id=null,cancelled_at=now()
            where organization_id=? and draft_id=?
            """,org,id);
        if(db.update("delete from invoice_drafts where organization_id=? and id=? and version=?",org,id,version)!=1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed");
        return ResponseEntity.noContent().build();
    }

    private boolean isIssued(UUID org,UUID id){
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from test_invoice_issuances where organization_id=? and draft_id=?)
              or exists(select 1 from official_invoices where organization_id=? and draft_id=?)
            """,Boolean.class,org,id,org,id));
    }

    @PutMapping("/{id}")
    @Transactional
    public Map<String,Object> save(Principal user, @PathVariable UUID org, @PathVariable UUID id, @RequestBody Draft draft) {
        access.require(user, org, true);
        if (draft.version()==null || draft.version()<0 || draft.partnerId()==null || draft.invoiceDate()==null
            || draft.dueDate()==null || draft.invoiceDate().getYear()<1900 || draft.dueDate().getYear()>9999
            || draft.dueDate().isBefore(draft.invoiceDate())
            || (draft.serviceDate()!=null && (draft.serviceDate().getYear()<1900 || draft.serviceDate().getYear()>9999
                || (draft.serviceStartDate()==null && draft.serviceDate().isAfter(draft.invoiceDate()))))
            || (draft.serviceStartDate()!=null && (draft.serviceDate()==null || draft.serviceStartDate().getYear()<1900
                || draft.serviceStartDate().isAfter(draft.serviceDate()))) || draft.lines()==null || draft.lines().isEmpty()) throw bad();
        // The FURS directory is consulted automatically on draft save, before taking the draft lock.
        // Match the organization-then-draft lock order used by issuance.
        if(Boolean.TRUE.equals(draft.pricesIncludeVat()))vatSettings.fromDirectory(user,org);
        if (draft.version()>0 && (issuance.lockDraft(org,id)!=draft.version() || isIssued(org,id)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed or was test-issued");
        if (db.queryForObject("""
            select count(*) from business_partners where organization_id=? and id=?
              and country='SI' and kind in ('CUSTOMER','BOTH')
            """, Long.class, org, draft.partnerId()) != 1L) throw bad();
        var values=DraftAmounts.prepare(org,id,draft.notes(),draft.documentDiscount(),draft.lines());
        boolean gross=Boolean.TRUE.equals(draft.pricesIncludeVat());
        if (gross && Boolean.TRUE.equals(draft.domesticStandardVat())
            || !gross && draft.lines().stream().anyMatch(line->line.vatRateCode()!=null)) throw bad();
        if (draft.version()>0 && gross!=Boolean.TRUE.equals(db.queryForObject(
            "select prices_include_vat from invoice_drafts where organization_id=? and id=?",Boolean.class,org,id)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft price mode cannot be changed");

        int changed;
        if (draft.version()==0) {
            changed = db.update("""
                insert into invoice_drafts(id,organization_id,partner_id,invoice_date,due_date,service_date,service_start_date,notes,document_discount,total,domestic_standard_vat,prices_include_vat,version)
                values(?,?,?,?,?,?,?,?,?,?,?,?,1) on conflict(id) do nothing
                """, id,org,draft.partnerId(),draft.invoiceDate(),draft.dueDate(),draft.serviceDate(),draft.serviceStartDate(),values.notes(),values.discount(),values.total(),Boolean.TRUE.equals(draft.domesticStandardVat()),gross);
        } else {
            changed = db.update("""
                update invoice_drafts set partner_id=?,invoice_date=?,due_date=?,service_date=?,service_start_date=?,notes=?,document_discount=?,total=?,domestic_standard_vat=?,
                    version=version+1,updated_at=now() where organization_id=? and id=? and version=?
                """, draft.partnerId(),draft.invoiceDate(),draft.dueDate(),draft.serviceDate(),draft.serviceStartDate(),values.notes(),values.discount(),values.total(),Boolean.TRUE.equals(draft.domesticStandardVat()),org,id,draft.version());
        }
        if (changed!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed or cannot be saved");
        db.update("delete from invoice_draft_lines where organization_id=? and draft_id=?",org,id);
        var rows=new java.util.ArrayList<Object[]>(values.rows().size());
        for(int i=0;i<values.rows().size();i++){
            var row=java.util.Arrays.copyOf(values.rows().get(i),11);
            var rate=draft.lines().get(i).vatRateCode();
            row[10]=rate==null?null:rate.name();
            rows.add(row);
        }
        db.batchUpdate("""
            insert into invoice_draft_lines(organization_id,draft_id,position,product_id,description,unit,quantity,price,discount,amount,vat_rate_code)
            values(?,?,?,?,?,?,?,?,?,?,?)
            """, rows);
        return read(org,id);
    }

    private Map<String,Object> read(UUID org, UUID id) {
        var drafts = db.queryForList("""
            select id,partner_id,invoice_date::text as invoice_date,due_date::text as due_date,service_date::text as service_date,service_start_date::text as service_start_date,notes,
                document_discount::text as document_discount,total::text as total,version,domestic_standard_vat,prices_include_vat
            from invoice_drafts where organization_id=? and id=?
            """,org,id);
        if (drafts.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var draft = drafts.getFirst();
        // Existing single-day drafts keep their pre-upgrade JSON shape.
        if(draft.get("service_start_date")==null)draft.remove("service_start_date");
        if(!Boolean.TRUE.equals(draft.get("domestic_standard_vat")))draft.remove("domestic_standard_vat");
        boolean gross=Boolean.TRUE.equals(draft.get("prices_include_vat"));
        if(!gross)draft.remove("prices_include_vat");
        var lines=db.queryForList("""
            select product_id,description,unit,quantity::text as quantity,price::text as price,
                discount::text as discount,amount::text as amount,vat_rate_code
            from invoice_draft_lines where organization_id=? and draft_id=? order by position
            """, org,id);
        if(!gross)lines.forEach(line->line.remove("vat_rate_code"));
        draft.put("lines",lines);
        draft.put("test_issuance", issuance.summary(org,id));
        if(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from official_invoices where organization_id=? and draft_id=?)",Boolean.class,org,id)))
            draft.put("official_issued",true);
        return draft;
    }

    private static String pdfAttachment(String filename){
        var disposition=ContentDisposition.attachment();
        if(filename.chars().allMatch(c->c<128))return disposition.filename(filename).build().toString();
        return disposition.filename(filename,StandardCharsets.UTF_8).build().toString();
    }

    private static ResponseStatusException bad() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid draft");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> conflict() {
        return Map.of("code","INVOICE_DRAFT_CONSTRAINT");
    }
}
