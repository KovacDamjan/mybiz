package si.mybiz.tax;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
    public record Input(int schemaVersion,LocalDate periodStart,LocalDate periodEnd,Regime regime,Insurance insurance,
        String accountingRevenue,String revenueSource,String adjustment,String adjustmentSource,
        String advancesAssessed,String advancesPaid,String contributionsRecorded,String reconciliationSource) {}
    public record Save(Integer expectedRevision,Boolean reviewed,Input inputs) {}
    public record Review(int year,int revision,Status status,Input inputs,List<String> reviewBlockers,boolean filingAvailable,String recordedAt) {}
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
        return privateResponse(result(year,row));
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
        var inputs=normalize(year,request.inputs());
        var mode=request.reviewed()?Status.INPUTS_REVIEWED:Status.DRAFT;
        if(request.reviewed()&&!blockers(year,inputs).isEmpty())throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);

        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
        var previous=find(org,year,"request_id=?",requestId);
        if(previous!=null){
            if(previous.revision()!=request.expectedRevision()+1||previous.status()!=mode||!inputs.equals(previous.inputs()))throw conflict();
            return privateResponse(result(year,previous));
        }
        var current=latest(org,year);
        if((current==null?0:current.revision())!=request.expectedRevision())throw conflict();
        int version=request.expectedRevision()+1;
        var actor=db.queryForObject("select id from users where username=?",UUID.class,user.getName());
        db.update("""
            insert into annual_tax_review_revisions(organization_id,tax_year,revision,request_id,status,inputs,recorded_by)
            values(?,?,?,?,?,?::jsonb,?)
            """,org,year,version,requestId,mode.name(),json.writeValueAsString(inputs),actor);
        return privateResponse(result(year,find(org,year,"revision=?",version)));
    }

    private Row latest(UUID org,int year) {
        var rows=db.query("""
            select revision,status,inputs::text,recorded_at from annual_tax_review_revisions
            where organization_id=? and tax_year=? order by revision desc limit 1
            """,(rs,n)->new Row(rs.getInt(1),Status.valueOf(rs.getString(2)),json.readValue(rs.getString(3),Input.class),
                rs.getObject(4,OffsetDateTime.class).toString()),org,year);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private Row find(UUID org,int year,String condition,Object argument) {
        // Only constant predicates from the controller are supplied here.
        var rows=db.query("""
            select revision,status,inputs::text,recorded_at from annual_tax_review_revisions
            where organization_id=? and tax_year=? and
            """+condition,(rs,n)->new Row(rs.getInt(1),Status.valueOf(rs.getString(2)),json.readValue(rs.getString(3),Input.class),
                rs.getObject(4,OffsetDateTime.class).toString()),org,year,argument);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private static Review result(int year,Row row) {
        if(row==null){
            var empty=new Input(1,LocalDate.of(year,1,1),LocalDate.of(year,12,31),Regime.UNCONFIRMED,Insurance.UNCONFIRMED,
                null,"",null,"",null,null,null,"");
            return new Review(year,0,Status.DRAFT,empty,blockers(year,empty),false,null);
        }
        // Reviewing inputs is not tax-rule, XSD or eDavki acceptance.
        return new Review(year,row.revision(),row.status(),row.inputs(),blockers(year,row.inputs()),false,row.recordedAt());
    }

    private static Input normalize(int year,Input v) {
        if(v==null||v.schemaVersion()!=1||v.regime()==null||v.insurance()==null)throw bad();
        if((v.periodStart()!=null&&v.periodStart().getYear()!=year)||(v.periodEnd()!=null&&v.periodEnd().getYear()!=year)
            ||(v.periodStart()!=null&&v.periodEnd()!=null&&v.periodEnd().isBefore(v.periodStart())))throw bad();
        return new Input(1,v.periodStart(),v.periodEnd(),v.regime(),v.insurance(),
            money(v.accountingRevenue(),false),field(v.revenueSource()),money(v.adjustment(),true),field(v.adjustmentSource()),
            money(v.advancesAssessed(),false),money(v.advancesPaid(),false),money(v.contributionsRecorded(),false),field(v.reconciliationSource()));
    }

    private static List<String> blockers(int year,Input v) {
        var result=new ArrayList<String>();
        if(!LocalDate.of(year,1,1).equals(v.periodStart())||!LocalDate.of(year,12,31).equals(v.periodEnd()))result.add("REGULAR_YEAR_REQUIRED");
        if(v.regime()!=Regime.NORMIRANI)result.add("NORMIRANI_REQUIRED");
        if(v.insurance()!=Insurance.PART_TIME)result.add("PART_TIME_REQUIRED");
        if(v.accountingRevenue()==null||v.revenueSource().isBlank())result.add("REVENUE_AND_SOURCE_REQUIRED");
        if(v.adjustment()!=null&&new BigDecimal(v.adjustment()).signum()!=0&&v.adjustmentSource().isBlank())result.add("ADJUSTMENT_SOURCE_REQUIRED");
        if(v.advancesAssessed()==null||v.advancesPaid()==null||v.contributionsRecorded()==null||v.reconciliationSource().isBlank())
            result.add("RECONCILIATION_REQUIRED");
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
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
