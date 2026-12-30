package si.mybiz.tax;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/organizations/{org}/tax/annual-review")
public class AnnualTaxReviewController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final ObjectMapper json;

    public AnnualTaxReviewController(JdbcTemplate db,OrganizationAccess access,ObjectMapper json) {
        this.db=db;
        this.access=access;
        this.json=json;
    }

    public enum Regime { UNCONFIRMED,NORMIRANI,OTHER }
    public enum Insurance { UNCONFIRMED,PART_TIME,OTHER_OR_CHANGED }
    public enum Status { DRAFT,INPUTS_REVIEWED }
    public enum RevenueKind { ISSUED_INVOICE,CREDIT_NOTE,EXTERNAL }
    public record RevenueItem(RevenueKind kind,UUID invoiceId,String reference,String amount,String note,
            String issuedOn,String serviceOn,String serviceStartOn) {
        public RevenueItem(RevenueKind kind,UUID invoiceId,String reference,String amount,String note,
                String issuedOn,String serviceOn) {
            this(kind,invoiceId,reference,amount,note,issuedOn,serviceOn,null);
        }
    }
    public record SourceInvoice(UUID id,String reference,String buyer,String amount,String issuedOn,String serviceOn,RevenueKind kind,String serviceStartOn) {}
    public record SourcePage(List<SourceInvoice> rows,boolean hasNext) {}
    public record Input(int schemaVersion,LocalDate periodStart,LocalDate periodEnd,Regime regime,Insurance insurance,
        String accountingRevenue,String revenueSource,String adjustment,String adjustmentSource,
        String advancesAssessed,String advancesPaid,String contributionsRecorded,String reconciliationSource,List<RevenueItem> revenueItems,
        AnnualDisclosure.Input disclosure,DirectionalAdjustment directionalAdjustment,AdvanceEvidence advanceEvidence,
        InitialAdvanceEstimate initialAdvanceEstimate) {
        // Old revisions and callers carry only the net memo. Never infer the
        // gross amounts from that memo, even if its value is zero.
        public Input(int schemaVersion,LocalDate periodStart,LocalDate periodEnd,Regime regime,Insurance insurance,
                String accountingRevenue,String revenueSource,String adjustment,String adjustmentSource,
                String advancesAssessed,String advancesPaid,String contributionsRecorded,String reconciliationSource,
                List<RevenueItem> revenueItems,AnnualDisclosure.Input disclosure) {
            this(schemaVersion,periodStart,periodEnd,regime,insurance,accountingRevenue,revenueSource,adjustment,
                adjustmentSource,advancesAssessed,advancesPaid,contributionsRecorded,reconciliationSource,
                revenueItems,disclosure,null,null,null);
        }
    }
    public record DirectionalAdjustment(String decreases,String increases,String source) {}
    public record AdvanceEvidence(LocalDate periodStart,LocalDate periodEnd,String source) {}
    public record InitialAdvanceEstimate(String amount,String source) {}
    public record Save(Integer expectedRevision,Boolean reviewed,Input inputs) {}
    public record Review(int year,int revision,Status status,Input inputs,List<String> reviewBlockers,boolean filingAvailable,
                         String recordedAt,String evidenceTotal,AnnualDisclosure.Totals disclosureTotals,LocalDate calendarStart) {
        public Review(int year,int revision,Status status,Input inputs,List<String> reviewBlockers,boolean filingAvailable,
                      String recordedAt,String evidenceTotal,AnnualDisclosure.Totals disclosureTotals) {
            this(year,revision,status,inputs,reviewBlockers,filingAvailable,recordedAt,evidenceTotal,disclosureTotals,null);
        }
    }
    public record HistoryEntry(int revision,Status status,String recordedAt) {}
    public record HistoryPage(List<HistoryEntry> items,Integer nextBefore) {}
    private record Row(int revision,Status status,Input inputs,String recordedAt) {}

    @GetMapping("/{year}")
    public ResponseEntity<Review> read(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam(required=false) Integer revision) {
        access.require(user,org,false);
        checkYear(year);
        if(revision!=null&&revision<1)throw bad();
        Row row=revision==null?latest(org,year):find(org,year,"revision=?",revision);
        if(row==null&&revision!=null)throw missing();
        return privateResponse(result(year,row,revision==null?laterStart(org,year):null));
    }

    @GetMapping("/{year}/revenue-candidates")
    public ResponseEntity<SourcePage> candidates(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);checkYear(year);
        if(page<0||page>10000||q.length()>100)throw bad();
        String needle=q.strip();
        var rows=db.query(invoiceQuery()+"""
              and (strpos(lower(s.reference),lower(?))>0 or strpos(lower(s.buyer),lower(?))>0)
              order by s.issued_on desc,s.invoice_id limit 26 offset ?
              """,AnnualTaxReviewController::invoice,org,LocalDate.of(year,1,1),LocalDate.of(year+1,1,1),
            boundary(year),boundary(year+1),needle,needle,page*25);
        return privateResponse(new SourcePage(rows.subList(0,Math.min(rows.size(),25)),rows.size()>25));
    }

    @GetMapping("/{year}/revenue-suggestion")
    public ResponseEntity<SourcePage> suggestedRevenue(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam LocalDate from,@RequestParam LocalDate through) {
        access.require(user,org,false);checkYear(year);
        if(from.getYear()!=year||through.getYear()!=year||through.isBefore(from))throw bad();
        // Auto-fill only unambiguous in-period invoices. Cross-period documents
        // remain available in the manual picker, with their dates shown.
        var rows=db.query(invoiceQuery()+"""
            and s.issued_on between ? and ?
            and s.service_start>=?
            and s.service_on<=?
            and not exists (
                select from (
                    select distinct on(tax_year) inputs from annual_tax_review_revisions
                    where organization_id=? and tax_year<>? and status='INPUTS_REVIEWED'
                    order by tax_year,revision desc
                ) other
                cross join lateral jsonb_array_elements(
                    case when jsonb_typeof(other.inputs->'revenueItems')='array'
                         then other.inputs->'revenueItems' else '[]'::jsonb end) candidate
                where candidate->>'invoiceId'=s.invoice_id::text
            )
            order by s.issued_on,s.invoice_id limit 121
            """,AnnualTaxReviewController::invoice,org,LocalDate.of(year,1,1),LocalDate.of(year+1,1,1),
            boundary(year),boundary(year+1),from,through,from.toString(),through.toString(),org,year);
        return privateResponse(new SourcePage(rows.subList(0,Math.min(rows.size(),120)),rows.size()>120));
    }

    @GetMapping("/{year}/history")
    public ResponseEntity<HistoryPage> history(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam(required=false) Integer before) {
        access.require(user,org,false);
        checkYear(year);
        if(before!=null&&before<1)throw bad();
        var rows=db.query("""
            select revision,status,recorded_at from annual_tax_review_revisions
            where organization_id=? and tax_year=? and (?::int is null or revision<?)
            order by revision desc limit 16
            """,(rs,n)->new HistoryEntry(rs.getInt(1),Status.valueOf(rs.getString(2)),
                rs.getObject(3,OffsetDateTime.class).toString()),org,year,before,before);
        var visible=rows.subList(0,Math.min(rows.size(),15));
        return privateResponse(new HistoryPage(visible,rows.size()>15?visible.getLast().revision():null));
    }

    @PutMapping("/{year}/revisions/{requestId}")
    @Transactional
    public ResponseEntity<Review> save(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID requestId,
            @RequestBody Save request) {
        access.require(user,org,true);
        checkYear(year);
        if(request.expectedRevision()==null||request.expectedRevision()<0||request.expectedRevision()==Integer.MAX_VALUE||request.reviewed()==null)throw bad();
        var inputs=normalize(org,year,request.inputs());
        var mode=request.reviewed()?Status.INPUTS_REVIEWED:Status.DRAFT;

        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
        var calendarStart=laterStart(org,year);
        var previous=find(org,year,"request_id=?",requestId);
        if(previous!=null){
            if(previous.revision()!=request.expectedRevision()+1||previous.status()!=mode||!sameReplay(inputs,previous.inputs()))
                return conflict("REQUEST_ID_REUSED");
            return privateResponse(result(year,previous,calendarStart));
        }
        if(request.reviewed()&&!blockers(year,inputs,calendarStart).isEmpty())throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);
        var current=latest(org,year);
        if((current==null?0:current.revision())!=request.expectedRevision())return conflict("STALE_REVISION");
        if(request.reviewed()&&duplicateReviewed(org,year,inputs.revenueItems()))return conflict("REVENUE_ALREADY_REVIEWED");
        int version=request.expectedRevision()+1;
        var actor=db.queryForObject("select id from users where username=?",UUID.class,user.getName());
        db.update("""
            insert into annual_tax_review_revisions(organization_id,tax_year,revision,request_id,status,inputs,recorded_by)
            values(?,?,?,?,?,?::jsonb,?)
            """,org,year,version,requestId,mode.name(),json.writeValueAsString(inputs),actor);
        return privateResponse(result(year,find(org,year,"revision=?",version),calendarStart));
    }

    private Row latest(UUID org,int year) {
        var rows=db.query("""
            select revision,status,inputs::text,recorded_at from annual_tax_review_revisions
            where organization_id=? and tax_year=? order by revision desc limit 1
            """,(rs,n)->new Row(rs.getInt(1),Status.valueOf(rs.getString(2)),readInputs(rs.getString(3)),
                rs.getObject(4,OffsetDateTime.class).toString()),org,year);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private Row find(UUID org,int year,String condition,Object argument) {
        // Only constant predicates from the controller are supplied here.
        var rows=db.query("""
            select revision,status,inputs::text,recorded_at from annual_tax_review_revisions
            where organization_id=? and tax_year=? and
            """+condition,(rs,n)->new Row(rs.getInt(1),Status.valueOf(rs.getString(2)),readInputs(rs.getString(3)),
                rs.getObject(4,OffsetDateTime.class).toString()),org,year,argument);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private LocalDate laterStart(UUID org,int year) {
        var rows=db.query("""
            select prs_start from tax_calendar_profiles where organization_id=?
            and prs_start>? and prs_start<?
            """,(rs,n)->rs.getObject(1,LocalDate.class),org,LocalDate.of(year,1,1),LocalDate.of(year+1,1,1));
        return rows.isEmpty()?null:rows.getFirst();
    }

    private static Review result(int year,Row row,LocalDate calendarStart) {
        if(row==null){
            var empty=new Input(1,LocalDate.of(year,1,1),LocalDate.of(year,12,31),Regime.UNCONFIRMED,Insurance.UNCONFIRMED,
                null,"",null,"",null,null,null,"",List.of(),null);
            return new Review(year,0,Status.DRAFT,empty,blockers(year,empty,calendarStart),false,null,null,null,calendarStart);
        }
        // Reviewing inputs is not tax-rule, XSD or eDavki acceptance.
        return new Review(year,row.revision(),row.status(),row.inputs(),blockers(year,row.inputs(),calendarStart),false,row.recordedAt(),evidenceTotal(row.inputs().revenueItems()),
            AnnualDisclosure.totals(row.inputs().disclosure()),calendarStart);
    }

    private Input normalize(UUID org,int year,Input v) {
        if(v==null||v.schemaVersion()!=1||v.regime()==null||v.insurance()==null)throw bad();
        if((v.periodStart()!=null&&v.periodStart().getYear()!=year)||(v.periodEnd()!=null&&v.periodEnd().getYear()!=year)
            ||(v.periodStart()!=null&&v.periodEnd()!=null&&v.periodEnd().isBefore(v.periodStart())))throw bad();
        return new Input(1,v.periodStart(),v.periodEnd(),v.regime(),v.insurance(),
            money(v.accountingRevenue(),false),field(v.revenueSource()),money(v.adjustment(),true),field(v.adjustmentSource()),
            money(v.advancesAssessed(),false),money(v.advancesPaid(),false),money(v.contributionsRecorded(),false),
            field(v.reconciliationSource()),normalizeItems(org,year,v.revenueItems()),AnnualDisclosure.normalize(v.disclosure()),
            normalizeDirectional(v.directionalAdjustment()),normalizeAdvanceEvidence(year,v.advanceEvidence()),
            normalizeEstimate(v.initialAdvanceEstimate()));
    }

    private static boolean sameReplay(Input normalized,Input stored) {
        if(normalized.equals(stored))return true;
        if(normalized.revenueItems().size()!=stored.revenueItems().size())return false;
        var legacyCompatible=new ArrayList<RevenueItem>();
        for(int i=0;i<normalized.revenueItems().size();i++) {
            var next=normalized.revenueItems().get(i);
            var prior=stored.revenueItems().get(i);
            // Old immutable revisions did not capture a start date; no other field
            // may differ on replay, and a captured start date must still match.
            legacyCompatible.add(prior.serviceStartOn()==null?new RevenueItem(next.kind(),next.invoiceId(),
                next.reference(),next.amount(),next.note(),next.issuedOn(),next.serviceOn()):next);
        }
        var compatible=new Input(normalized.schemaVersion(),normalized.periodStart(),normalized.periodEnd(),
            normalized.regime(),normalized.insurance(),normalized.accountingRevenue(),normalized.revenueSource(),
            normalized.adjustment(),normalized.adjustmentSource(),normalized.advancesAssessed(),
            normalized.advancesPaid(),normalized.contributionsRecorded(),normalized.reconciliationSource(),
            List.copyOf(legacyCompatible),normalized.disclosure(),normalized.directionalAdjustment(),
            normalized.advanceEvidence(),normalized.initialAdvanceEstimate());
        return compatible.equals(stored);
    }

    private Input readInputs(String value) {
        var input=json.readValue(value,Input.class);
        if(input.revenueItems()!=null)return input;
        return new Input(input.schemaVersion(),input.periodStart(),input.periodEnd(),input.regime(),input.insurance(),
            input.accountingRevenue(),input.revenueSource(),input.adjustment(),input.adjustmentSource(),
            input.advancesAssessed(),input.advancesPaid(),input.contributionsRecorded(),input.reconciliationSource(),
            List.of(),input.disclosure(),input.directionalAdjustment(),input.advanceEvidence(),input.initialAdvanceEstimate());
    }

    private List<RevenueItem> normalizeItems(UUID org,int year,List<RevenueItem> items) {
        if(items==null)return List.of();
        if(items.size()>120)throw bad();
        var output=new ArrayList<RevenueItem>();
        var ids=new HashSet<UUID>();
        var external=new HashSet<String>();
        for(var item:items){
            if(item==null||item.kind()==null)throw bad();
            String note=field(item.note());
            if(item.kind()==RevenueKind.ISSUED_INVOICE||item.kind()==RevenueKind.CREDIT_NOTE){
                if(item.invoiceId()==null||!ids.add(item.invoiceId()))throw bad();
                var invoice=db.query(invoiceQuery()+" and s.invoice_id=?",AnnualTaxReviewController::invoice,
                    org,LocalDate.of(year,1,1),LocalDate.of(year+1,1,1),boundary(year),boundary(year+1),item.invoiceId());
                if(invoice.isEmpty())throw bad();
                var stored=invoice.getFirst();
                if(stored.kind()!=item.kind())throw bad();
                // The immutable invoice, not the browser, defines the linked amount and dates.
                output.add(new RevenueItem(stored.kind(),stored.id(),stored.reference(),stored.amount(),note,
                    stored.issuedOn(),stored.serviceOn(),stored.serviceStartOn()));
            }else{
                String reference=field(item.reference());
                String amount=money(item.amount(),true);
                if(item.invoiceId()!=null||reference.isBlank()||reference.length()>100||!external.add(reference.toLowerCase(Locale.ROOT))
                    ||note.isBlank()||amount==null||new BigDecimal(amount).signum()==0)throw bad();
                output.add(new RevenueItem(RevenueKind.EXTERNAL,null,reference,amount,note,null,null));
            }
        }
        var total=evidenceTotal(output);
        if(total!=null&&new BigDecimal(total).precision()-2>22)throw bad();
        return List.copyOf(output);
    }

    private boolean duplicateReviewed(UUID org,int year,List<RevenueItem> items) {
        // Check the most recent review in other years. A later unreviewed
        // draft does not release its reviewed links.
        for(var item:items){
            if(item.invoiceId()==null)continue;
            Boolean used=db.queryForObject("""
                select exists(select 1 from (
                    select distinct on(tax_year) inputs from annual_tax_review_revisions
                    where organization_id=? and tax_year<>? and status='INPUTS_REVIEWED'
                    order by tax_year,revision desc
                ) other
                cross join lateral jsonb_array_elements(
                    case when jsonb_typeof(other.inputs->'revenueItems')='array'
                         then other.inputs->'revenueItems' else '[]'::jsonb end) candidate
                where candidate->>'invoiceId'=?)
                """,Boolean.class,org,year,item.invoiceId().toString());
            if(Boolean.TRUE.equals(used))return true;
        }
        return false;
    }

    private static String evidenceTotal(List<RevenueItem> items) {
        if(items.isEmpty())return null;
        return items.stream().map(i->new BigDecimal(i.amount())).reduce(BigDecimal.ZERO,BigDecimal::add).setScale(2).toPlainString();
    }

    private static String boundary(int year){return String.format(Locale.ROOT,"%04d-01-01",year);}

    private static SourceInvoice invoice(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return new SourceInvoice(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),RevenueKind.valueOf(rs.getString(7)),rs.getString(8));
    }

    private static String invoiceQuery(){
        return """
            select s.invoice_id,s.reference,s.buyer,s.net_total::text,s.issued_on::text,s.service_on,s.kind,s.service_start
            from official_revenue_documents s
            where s.organization_id=? and (
              (s.issued_on>=? and s.issued_on<?) or (s.service_on>=? and s.service_start<?))
            """;
    }

    private static DirectionalAdjustment normalizeDirectional(DirectionalAdjustment value) {
        if(value==null)return null;
        return new DirectionalAdjustment(money(value.decreases(),false),money(value.increases(),false),field(value.source()));
    }

    private static InitialAdvanceEstimate normalizeEstimate(InitialAdvanceEstimate value) {
        if(value==null)return null;
        String amount=money(value.amount(),false),source=field(value.source());
        if(amount==null||source.isBlank())throw bad();
        return new InitialAdvanceEstimate(amount,source);
    }

    private static AdvanceEvidence normalizeAdvanceEvidence(int year,AdvanceEvidence value) {
        if(value==null)return null;
        var start=value.periodStart();
        var end=value.periodEnd();
        if((start!=null&&start.getYear()!=year)||(end!=null&&end.getYear()!=year)
                ||(start!=null&&end!=null&&end.isBefore(start)))throw bad();
        return new AdvanceEvidence(start,end,field(value.source()));
    }

    private static List<String> blockers(int year,Input v,LocalDate calendarStart) {
        var result=new ArrayList<String>();
        if(!LocalDate.of(year,1,1).equals(v.periodStart())||!LocalDate.of(year,12,31).equals(v.periodEnd()))result.add("REGULAR_YEAR_REQUIRED");
        if(calendarStart!=null&&!calendarStart.equals(v.periodStart()))result.add("FIRST_YEAR_START_MISMATCH");
        if(v.regime()!=Regime.NORMIRANI)result.add("NORMIRANI_REQUIRED");
        if(v.insurance()!=Insurance.PART_TIME)result.add("PART_TIME_REQUIRED");
        if(v.accountingRevenue()==null||v.revenueSource().isBlank())result.add("REVENUE_AND_SOURCE_REQUIRED");
        String evidence=evidenceTotal(v.revenueItems());
        if(evidence!=null&&!evidence.equals(v.accountingRevenue()))result.add("REVENUE_ITEMS_MISMATCH");
        if(v.adjustment()!=null&&new BigDecimal(v.adjustment()).signum()!=0&&v.adjustmentSource().isBlank())result.add("ADJUSTMENT_SOURCE_REQUIRED");
        var directional=v.directionalAdjustment();
        if(directional!=null) {
            if(directional.decreases()==null||directional.increases()==null||directional.source().isBlank())
                result.add("DIRECTIONAL_ADJUSTMENT_INCOMPLETE");
            if(v.adjustment()!=null&&directional.decreases()!=null&&directional.increases()!=null
                &&new BigDecimal(directional.increases()).subtract(new BigDecimal(directional.decreases()))
                    .compareTo(new BigDecimal(v.adjustment()))!=0)
                result.add("DIRECTIONAL_ADJUSTMENT_CONFLICT");
        }
        // A bank payment and a contribution record are local bookkeeping only.
        // Do not infer the assessed advance from them or require them to review a return.
        if(v.advancesAssessed()==null)result.add("RECONCILIATION_REQUIRED");
        var advance=v.advanceEvidence();
        if(advance!=null) {
            if(advance.periodStart()==null||advance.periodEnd()==null||advance.source().isBlank()||v.advancesAssessed()==null)
                result.add("ASSESSED_EVIDENCE_INCOMPLETE");
            else if(!advance.periodStart().equals(v.periodStart())||!advance.periodEnd().equals(v.periodEnd()))
                result.add("ASSESSED_EVIDENCE_PERIOD_MISMATCH");
        }
        if(!AnnualDisclosure.complete(v.disclosure()))result.add("DISCLOSURE_REQUIRED");
        return result;
    }

    private static String money(String input,boolean signed) {
        if(input==null||input.isBlank())return null;
        if(input.length()>26||!input.matches((signed?"-?":"")+"[0-9]{1,22}(\\.[0-9]{1,2})?"))throw bad();
        return new BigDecimal(input).setScale(2).toPlainString();
    }

    private static String field(String val) {
        String s=val==null?"":val.strip();
        if(s.length()>400||s.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))throw bad();
        return s;
    }

    private static void checkYear(int year){if(year<1900||year>9998)throw bad();}
    private static <T> ResponseEntity<T> privateResponse(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseEntity<Review> conflict(String code){
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
            .header("X-MyBiz-Review-Conflict",code).build();
    }
}
