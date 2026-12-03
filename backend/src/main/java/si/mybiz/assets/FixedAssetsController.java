package si.mybiz.assets;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/assets")
public class FixedAssetsController {
    private static final ZoneId LJUBLJANA=ZoneId.of("Europe/Ljubljana");
    private static final int PAGE_SIZE=25;
    private static final String FIELDS="""
        id,register_number::text,description,acquired_on::text,latest_on::text,version,status,total_cost::text
        """;
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public FixedAssetsController(JdbcTemplate db, OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    public enum Status { ACTIVE, DISPOSED, VOIDED }
    public enum Kind { ACQUISITION, INCREASE, DISPOSAL, VOID }
    public record Acquisition(String description,LocalDate occurredOn,String documentReference,BigDecimal amount,UUID expenseId,String note) {}
    public record MovementRequest(Integer version,Kind kind,LocalDate occurredOn,String documentReference,BigDecimal amount,UUID expenseId,String note) {}
    private record Movement(Kind kind,LocalDate day,String document,BigDecimal amount,UUID expense,String note) {}
    private record Stored(int version,Movement movement) {}
    private record State(int version,LocalDate latestOn,Status status,BigDecimal cost) {}
    public record Page(List<Map<String,Object>> rows,boolean hasNext) {}

    @GetMapping
    public Page list(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="0") int page,@RequestParam(required=false) Status status) {
        access.require(user,org,false);
        if(page<0||page>10000) throw bad();
        String term=field(q,100,false);
        var rows=db.queryForList("select "+FIELDS+"""
            from fixed_asset_summary where organization_id=? and (?::text is null or status=?)
                and (strpos(lower(description),lower(?))>0 or register_number::text=?
                    or exists (select 1 from fixed_asset_movements m where m.organization_id=fixed_asset_summary.organization_id
                      and m.asset_id=fixed_asset_summary.id and strpos(lower(m.document_reference),lower(?))>0))
            order by register_number desc limit 26 offset ?
            """,org,status==null?null:status.name(),status==null?null:status.name(),term,term,term,page*PAGE_SIZE);
        return new Page(rows.subList(0,Math.min(PAGE_SIZE,rows.size())),rows.size()>PAGE_SIZE);
    }

    @GetMapping("/expense-options")
    public List<Map<String,Object>> expenseOptions(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="") String q) {
        access.require(user,org,false);
        String term=field(q,100,false);
        return db.queryForList("""
            select id,document_number,supplier_name,description,document_date::text,archived_at is not null as archived
            from incoming_expenses where organization_id=? and (strpos(lower(document_number),lower(?))>0
                or strpos(lower(supplier_name),lower(?))>0 or strpos(lower(description),lower(?))>0)
            order by document_date desc,id limit 20
            """,org,term,term,term);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> get(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);
        return detail(org,id);
    }

    @PutMapping("/{id}")
    @Transactional
    public Map<String,Object> register(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Acquisition request) {
        access.require(user,org,true);
        String description=field(request.description(),200,true);
        Movement movement=validate(Kind.ACQUISITION,request.occurredOn(),request.documentReference(),request.amount(),request.expenseId(),request.note());
        lockOrg(org);
        var previous=stored(org,id,id);
        if(previous!=null) {
            String label=db.queryForObject("select description from fixed_assets where organization_id=? and id=?",String.class,org,id);
            if(!description.equals(label)||!same(movement,previous.movement())) throw conflict();
            return detail(org,id);
        }
        validateLink(org,movement.expense());
        db.update("""
            insert into fixed_assets(organization_id,id,register_number,description)
            select ?,?,coalesce(max(register_number),0)+1,? from fixed_assets where organization_id=?
            """,org,id,description,org);
        insert(org,id,id,1,movement,user);
        return detail(org,id);
    }

    @PutMapping("/{id}/movements/{movementId}")
    @Transactional
    public Map<String,Object> append(Principal user,@PathVariable UUID org,@PathVariable UUID id,
            @PathVariable UUID movementId,@RequestBody MovementRequest request) {
        access.require(user,org,true);
        if(id.equals(movementId)||request.version()==null||request.version()<1||request.kind()==null||request.kind()==Kind.ACQUISITION) throw bad();
        Movement movement=validate(request.kind(),request.occurredOn(),request.documentReference(),request.amount(),request.expenseId(),request.note());
        lockOrg(org);
        var current=db.query("""
            select version,latest_on,status,total_cost from fixed_asset_summary where organization_id=? and id=?
            """,(rs,n)->new State(rs.getInt(1),rs.getObject(2,LocalDate.class),Status.valueOf(rs.getString(3)),rs.getBigDecimal(4)),org,id);
        if(current.isEmpty()) throw missing();
        State asset=current.getFirst();
        Stored previous=stored(org,id,movementId);
        if(previous!=null) {
            if(request.version()!=previous.version()-1||!same(movement,previous.movement())) throw conflict();
            return detail(org,id);
        }
        if(asset.version()!=request.version()||asset.version()==Integer.MAX_VALUE||asset.status()==Status.VOIDED
            ||(asset.status()==Status.DISPOSED&&movement.kind()!=Kind.VOID)) throw conflict();
        if(movement.day().isBefore(asset.latestOn())) throw bad();
        if(movement.kind()==Kind.INCREASE&&!fits(asset.cost().add(movement.amount()))) throw bad();
        validateLink(org,movement.expense());
        insert(org,id,movementId,asset.version()+1,movement,user);
        return detail(org,id);
    }

    private void lockOrg(UUID org) {
        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
    }

    private void validateLink(UUID org,UUID expense) {
        if(expense!=null&&db.queryForList("select id from incoming_expenses where organization_id=? and id=?",UUID.class,org,expense).isEmpty()) throw bad();
    }

    private Stored stored(UUID org,UUID id,UUID movementId) {
        var rows=db.query("""
            select sequence,kind,occurred_on,document_reference,amount,expense_id,note from fixed_asset_movements
            where organization_id=? and asset_id=? and movement_id=?
            """,(rs,n)->new Stored(rs.getInt(1),new Movement(Kind.valueOf(rs.getString(2)),rs.getObject(3,LocalDate.class),
                rs.getString(4),rs.getBigDecimal(5),rs.getObject(6,UUID.class),rs.getString(7))),org,id,movementId);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private void insert(UUID org,UUID id,UUID movementId,int sequence,Movement m,Principal user) {
        var actor=db.queryForObject("select id from users where username=?",UUID.class,user.getName());
        db.update("""
            insert into fixed_asset_movements(organization_id,asset_id,sequence,movement_id,kind,occurred_on,
                document_reference,amount,expense_id,note,created_by) values(?,?,?,?,?,?,?,?,?,?,?)
            """,org,id,sequence,movementId,m.kind().name(),m.day(),m.document(),m.amount(),m.expense(),m.note(),actor);
    }

    private Map<String,Object> detail(UUID org,UUID id) {
        var rows=db.queryForList("select "+FIELDS+" from fixed_asset_summary where organization_id=? and id=?",org,id);
        if(rows.isEmpty())throw missing();
        var result=rows.getFirst();
        result.put("movements",db.queryForList("""
            select m.sequence,m.movement_id,m.kind,m.occurred_on::text,m.document_reference,m.amount::text,m.expense_id,m.note,
                e.supplier_name as expense_supplier,m.created_at::text
            from fixed_asset_movements m left join incoming_expenses e on e.organization_id=m.organization_id and e.id=m.expense_id
            where m.organization_id=? and m.asset_id=? order by m.sequence
            """,org,id));
        return result;
    }

    private static Movement validate(Kind kind,LocalDate day,String document,BigDecimal amount,UUID expense,String note) {
        if(day==null||day.getYear()<1900||day.isAfter(LocalDate.now(LJUBLJANA))) throw bad();
        boolean money=kind==Kind.ACQUISITION||kind==Kind.INCREASE;
        if(money?!fits(amount):(amount!=null||expense!=null)) throw bad();
        String ref=field(document,160,kind!=Kind.VOID);
        if(kind==Kind.VOID&&!ref.isEmpty())throw bad();
        return new Movement(kind,day,ref,amount==null?null:amount.setScale(2),expense,field(note,500,kind==Kind.VOID));
    }

    private static boolean fits(BigDecimal amount) {
        return amount!=null&&amount.signum()>0&&amount.scale()<=2&&amount.precision()-(long)amount.scale()<=22;
    }

    private static String field(String val,int max,boolean required) {
        String value=val==null?"":val.strip();
        if(value.length()>max||(required&&value.isBlank())||value.codePoints().anyMatch(c->Character.isISOControl(c))) throw bad();
        return value;
    }

    private static boolean same(Movement a,Movement b) {
        return a.kind()==b.kind()&&a.day().equals(b.day())&&a.document().equals(b.document())
            &&Objects.equals(a.amount(),b.amount())&&Objects.equals(a.expense(),b.expense())&&a.note().equals(b.note());
    }

    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
