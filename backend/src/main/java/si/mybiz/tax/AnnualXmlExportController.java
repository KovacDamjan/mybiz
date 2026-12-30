package si.mybiz.tax;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

/** Official export stays gated; a distinct unsigned import-check preview is downloadable. */
@RestController
@RequestMapping("/api/v1/organizations/{org}/tax/annual-review/{year}/ddd-xml")
public class AnnualXmlExportController {
    private static final LocalDate FROM=LocalDate.of(2026,1,1);
    private static final LocalDate THROUGH=LocalDate.of(2026,12,31);
    private static final ZoneId LJUBLJANA=ZoneId.of("Europe/Ljubljana");
    private final OrganizationAccess access;
    private final AnnualTaxReviewController annual;
    private final JdbcTemplate db;

    public AnnualXmlExportController(OrganizationAccess access,AnnualTaxReviewController annual,JdbcTemplate db) {
        this.access=access;
        this.annual=annual;
        this.db=db;
    }

    public enum Blocker {
        SCHEMA_NOT_VERIFIED, REVISION_CHANGED, REVIEW_REQUIRED, UNSUPPORTED_2026_PROFILE,
        ADJUSTMENT_EVIDENCE_REQUIRED, ADVANCE_EVIDENCE_REQUIRED, ANNEX16_EVIDENCE_REQUIRED,
        REVENUE_EVIDENCE_REQUIRED, REVENUE_EVIDENCE_BEYOND_SCOPE, REVENUE_EVIDENCE_MISMATCH, REVENUE_DOCUMENTS_MISSING,
        TAXPAYER_AND_ASSESSMENT_EVIDENCE_REQUIRED, PERIOD_NOT_CLOSED,
        BUSINESS_VALIDATION_REQUIRED, EDAVKI_TEST_IMPORT_REQUIRED
    }
    public record Readiness(int year,int revision,boolean downloadAvailable,List<Blocker> blockers,boolean previewAvailable) {}
    record Invoice(UUID id,String reference,LocalDate issueDate,String serviceFrom,String serviceThrough,BigDecimal net,
            AnnualTaxReviewController.RevenueKind kind,boolean eligible) {
        Invoice(UUID id,String reference,LocalDate issueDate,String serviceFrom,String serviceThrough,BigDecimal net) {
            this(id,reference,issueDate,serviceFrom,serviceThrough,net,AnnualTaxReviewController.RevenueKind.ISSUED_INVOICE,true);
        }
    }

    @GetMapping("/readiness")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Readiness> readiness(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam(required=false) Integer revision) {
        return privateResponse(HttpStatus.OK,inspect(user,org,year,revision));
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Readiness> download(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam int revision) {
        // Do not return an attachment, redirect to eDavki, or expose an environment
        // toggle. Replace this gate only with reviewed business and BETA acceptance.
        return privateResponse(HttpStatus.CONFLICT,inspect(user,org,year,revision));
    }

    @GetMapping("/preview")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<?> preview(Principal user,@PathVariable UUID org,@PathVariable int year,@RequestParam int revision) {
        access.require(user,org,true);
        if(year<1900||year>9998||revision<1)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var review=Objects.requireNonNull(annual.read(user,org,year,null).getBody());
        if(review.revision()!=revision||!AnnualXmlPreview.available(review))
            return privateResponse(HttpStatus.CONFLICT,inspect(user,org,year,revision));
        var issuer=db.queryForObject("""
            select legal_name,tax_number,address,city,postal_code,registration_number from organizations where id=?
            """,(rs,n)->new AnnualXmlPreview.Issuer(rs.getString(1),rs.getString(2),rs.getString(3),
                rs.getString(4),rs.getString(5),rs.getString(6)),org);
        try {
            byte[] data=AnnualXmlPreview.generate(review,issuer);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_XML)
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=DDD-DDD-"+year+"-PREVERJANJE-r"+revision+".xml")
                .header("X-Content-Type-Options","nosniff").header("X-MyBiz-Export-Purpose","IMPORT_CHECK_ONLY").body(data);
        } catch(IllegalArgumentException ex) {
            // Do not leak validation text containing private taxpayer data.
            return ResponseEntity.unprocessableContent().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").body(Map.of("code","DDD_PREVIEW_UNREPRESENTABLE"));
        }
    }

    private Readiness inspect(Principal user,UUID org,int year,Integer requestedRevision) {
        access.require(user,org,true);
        if(year<1900||year>9998||requestedRevision!=null&&requestedRevision<1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var review=Objects.requireNonNull(annual.read(user,org,year,null).getBody());
        var blockers=new ArrayList<Blocker>();
        boolean preview=(requestedRevision==null||requestedRevision==review.revision())&&AnnualXmlPreview.available(review);
        if(requestedRevision!=null&&requestedRevision!=review.revision())blockers.add(Blocker.REVISION_CHANGED);
        if(year!=2026) {
            blockers.add(Blocker.SCHEMA_NOT_VERIFIED);
            return new Readiness(year,review.revision(),false,List.copyOf(blockers),preview);
        }
        if(review.status()!=AnnualTaxReviewController.Status.INPUTS_REVIEWED||review.revision()<1
                ||review.recordedAt()==null||!review.reviewBlockers().isEmpty()) {
            blockers.add(Blocker.REVIEW_REQUIRED);
        } else {
            var fields=review.inputs();
            if(fields.schemaVersion()!=1||!FROM.equals(fields.periodStart())||!THROUGH.equals(fields.periodEnd())
                    ||fields.regime()!=AnnualTaxReviewController.Regime.NORMIRANI
                    ||fields.insurance()!=AnnualTaxReviewController.Insurance.PART_TIME)
                blockers.add(Blocker.UNSUPPORTED_2026_PROFILE);
            var delta=fields.directionalAdjustment();
            if(delta==null||blank(delta.source())||!zero(delta.decreases())||!zero(delta.increases())
                    ||fields.adjustment()!=null&&!zero(fields.adjustment()))
                blockers.add(Blocker.ADJUSTMENT_EVIDENCE_REQUIRED);
            var advances=fields.advanceEvidence();
            if(advances==null||!FROM.equals(advances.periodStart())||!THROUGH.equals(advances.periodEnd())
                    ||blank(advances.source())||!cents(fields.advancesAssessed()))
                blockers.add(Blocker.ADVANCE_EVIDENCE_REQUIRED);
            if(!annexRepresentable(fields.disclosure()))blockers.add(Blocker.ANNEX16_EVIDENCE_REQUIRED);
            var revenue=evidenceBlocker(fields,invoiceSnapshots(org));
            if(revenue!=null)blockers.add(revenue);
        }
        // The working review does not certify residence, activity/type of assessment,
        // full-year coverage facts, or the absence of credits/withholding.
        blockers.add(Blocker.TAXPAYER_AND_ASSESSMENT_EVIDENCE_REQUIRED);
        if(!LocalDate.now(LJUBLJANA).isAfter(THROUGH))blockers.add(Blocker.PERIOD_NOT_CLOSED);
        blockers.add(Blocker.BUSINESS_VALIDATION_REQUIRED);
        blockers.add(Blocker.EDAVKI_TEST_IMPORT_REQUIRED);
        return new Readiness(year,review.revision(),false,List.copyOf(blockers),preview);
    }

    private List<Invoice> invoiceSnapshots(UUID org) {
        // Inspect the entire overlapping period, not only the selected IDs.
        // Otherwise dropping a credit or a newly issued invoice could look complete.
        // The originals join also exposes older official documents without live
        // review proof instead of silently treating them as absent.
        return db.query("""
            select s.invoice_id,s.reference,s.issued_on,s.service_start,s.service_on,s.net_total,s.kind,
                case when s.kind='ISSUED_INVOICE' then i.live_review_fingerprint is not null
                     else c.review_fingerprint is not null end
            from official_revenue_documents s
            left join official_invoices i on i.organization_id=s.organization_id and i.draft_id=s.invoice_id
            left join official_credit_notes c on c.organization_id=s.organization_id and c.credit_draft_id=s.invoice_id
            where s.organization_id=? and (
                (s.issued_on>=? and s.issued_on<=?) or (s.service_on>=? and s.service_start<=?))
            order by s.issued_on,s.invoice_id limit 121
            """,(rs,n)->new Invoice(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,LocalDate.class),
                rs.getString(4),rs.getString(5),rs.getBigDecimal(6),
                AnnualTaxReviewController.RevenueKind.valueOf(rs.getString(7)),rs.getBoolean(8)),
                org,FROM,THROUGH,FROM.toString(),THROUGH.toString());
    }

    static Blocker evidenceBlocker(AnnualTaxReviewController.Input fields,List<Invoice> snapshots) {
        var items=fields.revenueItems();
        if(!cents(fields.accountingRevenue())||blank(fields.revenueSource())||items==null)return Blocker.REVENUE_EVIDENCE_REQUIRED;
        if(items.size()>120||snapshots.size()>120
                ||items.stream().anyMatch(x->x==null||x.kind()==AnnualTaxReviewController.RevenueKind.EXTERNAL))
            return Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE;
        var byId=new HashMap<UUID,Invoice>();
        // Cross-year recognition is still outside this narrow export profile.
        // Even an omitted boundary document must be considered.
        for(var invoice:snapshots) {
            if(!invoice.eligible()||!within(invoice.issueDate().toString())||!within(invoice.serviceFrom())
                    ||!within(invoice.serviceThrough())||invoice.serviceFrom().compareTo(invoice.serviceThrough())>0)
                return Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE;
            byId.put(invoice.id(),invoice);
        }
        var seen=new HashSet<UUID>();
        var total=BigDecimal.ZERO;
        for(var item:items) {
            var invoice=byId.get(item.invoiceId());
            boolean credit=item.kind()==AnnualTaxReviewController.RevenueKind.CREDIT_NOTE;
            String savedStart=item.serviceStartOn()==null?item.serviceOn():item.serviceStartOn();
            if(invoice==null||!seen.add(item.invoiceId())||invoice.kind()!=item.kind()
                    ||!(credit?signedNegativeCents(item.amount()):cents(item.amount()))||invoice.net()==null
                    ||new BigDecimal(item.amount()).compareTo(invoice.net())!=0||!invoice.reference().equals(item.reference())
                    ||!invoice.issueDate().toString().equals(item.issuedOn())||!Objects.equals(invoice.serviceThrough(),item.serviceOn())
                    ||!Objects.equals(invoice.serviceFrom(),savedStart))
                return Blocker.REVENUE_EVIDENCE_MISMATCH;
            total=total.add(invoice.net());
        }
        if(seen.size()!=byId.size())return Blocker.REVENUE_DOCUMENTS_MISSING;
        if(items.isEmpty()&&!zero(fields.accountingRevenue()))return Blocker.REVENUE_EVIDENCE_REQUIRED;
        return total.compareTo(new BigDecimal(fields.accountingRevenue()))==0?null:Blocker.REVENUE_EVIDENCE_MISMATCH;
    }

    private static boolean annexRepresentable(AnnualDisclosure.Input annex) {
        if(!AnnualDisclosure.complete(annex))return false;
        return annex.entries().stream().allMatch(row->row.name().codePointCount(0,row.name().length())<=93
                &&row.name().codePoints().noneMatch(c->!(c>=0x20&&c<=0xD7FF||c>=0xE000&&c<=0xFFFD||c>=0x10000&&c<=0x10FFFF)));
    }

    private static boolean within(String date) {
        return date!=null&&date.length()==10&&date.compareTo(FROM.toString())>=0&&date.compareTo(THROUGH.toString())<=0;
    }
    private static boolean blank(String s){return s==null||s.isBlank();}
    private static boolean cents(String s){return s!=null&&s.matches("(0|[1-9][0-9]{0,15})\\.[0-9]{2}");}
    private static boolean signedNegativeCents(String s){return s!=null&&s.startsWith("-")&&cents(s.substring(1))&&!zero(s.substring(1));}
    private static boolean zero(String s){return "0.00".equals(s);}
    private static ResponseEntity<Readiness> privateResponse(HttpStatus status,Readiness readiness) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options","nosniff").body(readiness);
    }
}
