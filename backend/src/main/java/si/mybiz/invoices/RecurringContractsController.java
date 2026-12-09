package si.mybiz.invoices;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/recurring-contracts")
public class RecurringContractsController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final RecurringDrafts drafts;

    public RecurringContractsController(JdbcTemplate db,OrganizationAccess access,RecurringDrafts drafts) {
        this.db=db;this.access=access;this.drafts=drafts;
    }

    public record Template(Long version, UUID partnerId,String title,LocalDate invoiceDate,LocalDate dueDate,Integer intervalMonths,
        Boolean active,String notes,BigDecimal documentDiscount,List<InvoiceDraftController.Line> lines) {}

    record Generate(Long version) {}

    @GetMapping
    public List<Map<String,Object>> list(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);checkPage(page);
        return db.queryForList("""
            select c.id,c.title,c.partner_id,p.name as partner_name,c.starts_on::text as invoice_date,c.ends_on::text as due_date,
                c.total::text as total,c.version,c.active,c.next_due_on::text as next_due_on,c.interval_months,
                exists(select 1 from recurring_invoice_runs r where r.organization_id=c.organization_id and r.contract_id=c.id) as has_runs
            from recurring_contracts c join business_partners p on p.organization_id=c.organization_id and p.id=c.partner_id
            where c.organization_id=? order by c.updated_at desc,c.id limit 25 offset ?
            """,org,page*25);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> get(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);return read(org,id);
    }

    @GetMapping("/{id}/runs")
    public List<RecurringDrafts.Run> history(Principal user,@PathVariable UUID org,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page){
        access.require(user,org,false);checkPage(page);
        if(!Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from recurring_contracts where organization_id=? and id=?)
            """,Boolean.class,org,id)))throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return runs(org,id,page);
    }

    @PutMapping("/{id}")
    @Transactional
    public Map<String,Object> save(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Template t) {
        access.require(user,org,true);
        if(t.version()==null||t.version()<0||t.partnerId()==null||t.title()==null||t.title().isBlank()||t.title().strip().length()>160
            ||t.invoiceDate()==null||t.invoiceDate().getYear()<1900||t.invoiceDate().getYear()>9999
            ||(t.dueDate()!=null&&(t.dueDate().getYear()>9999||t.dueDate().isBefore(t.invoiceDate())))
            ||t.intervalMonths()==null||!RecurringPeriods.validInterval(t.intervalMonths())||t.active()==null)throw bad();
        LocalDate next=t.invoiceDate();
        if(t.version()>0){
            var existing=drafts.lock(org,id);
            if(existing.version()!=t.version())throw conflict();
            var latest=db.queryForObject("""
                select max(period_on) from recurring_invoice_runs where organization_id=? and contract_id=?
                """,LocalDate.class,org,id);
            if(latest!=null){
                if(!existing.start().equals(t.invoiceDate())||existing.months()!=t.intervalMonths()
                    ||(t.dueDate()!=null&&t.dueDate().isBefore(latest)))throw conflict();
                next=existing.next();
            }
        }
        // Pausing an existing contract must remain possible when its customer has been archived.
        if(drafts.eligiblePaymentDays(org,t.partnerId())==null&&
            (t.active()||t.version()==0||!drafts.lock(org,id).partner().equals(t.partnerId())))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Select an active domestic customer");
        var values=DraftAmounts.prepare(org,id,t.notes(),t.documentDiscount(),t.lines());
        if(values.total().signum()<=0)throw bad();
        int updated;
        if(t.version()==0){
            updated=db.update("""
                insert into recurring_contracts(id,organization_id,partner_id,title,starts_on,ends_on,interval_months,
                    active,next_due_on,notes,document_discount,total,version)
                values(?,?,?,?,?,?,?,?,?,?,?,?,1) on conflict(id) do nothing
                """,id,org,t.partnerId(),t.title().strip(),t.invoiceDate(),t.dueDate(),t.intervalMonths(),t.active(),
                next,values.notes(),values.discount(),values.total());
        }else{
            updated=db.update("""
                update recurring_contracts set partner_id=?,title=?,starts_on=?,ends_on=?,interval_months=?,active=?,
                    next_due_on=?,notes=?,document_discount=?,total=?,version=version+1,updated_at=now()
                where organization_id=? and id=?
                """,t.partnerId(),t.title().strip(),t.invoiceDate(),t.dueDate(),t.intervalMonths(),t.active(),next,
                values.notes(),values.discount(),values.total(),org,id);
        }
        if(updated!=1)throw conflict();
        db.update("delete from recurring_contract_lines where organization_id=? and contract_id=?",org,id);
        db.batchUpdate("""
            insert into recurring_contract_lines(organization_id,contract_id,position,product_id,description,unit,quantity,price,discount,amount)
            values(?,?,?,?,?,?,?,?,?,?)
            """,values.rows());
        return read(org,id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<Void> delete(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestParam long version){
        access.require(user,org,true);
        if(version<1)throw bad();
        // Same lock as generation: a concurrent run either wins and prevents deletion,
        // or observes that the contract no longer exists.
        if(drafts.lock(org,id).version()!=version)throw conflict();
        if(Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from recurring_invoice_runs where organization_id=? and contract_id=?)
            """,Boolean.class,org,id)))throw conflict();
        if(db.update("delete from recurring_contracts where organization_id=? and id=?",org,id)!=1)throw conflict();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/pause")
    @Transactional
    public Map<String,Object> pause(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Generate request){
        access.require(user,org,true);
        if(request.version()==null||request.version()<1)throw bad();
        var current=drafts.lock(org,id);
        if(current.version()!=request.version())throw conflict();
        if(current.active())db.update("""
            update recurring_contracts set active=false,version=version+1,updated_at=now()
            where organization_id=? and id=?
            """,org,id);
        return read(org,id);
    }

    @PostMapping("/{id}/generate")
    public RecurringDrafts.Result generate(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Generate request) {
        access.require(user,org,true);
        if(request.version()==null||request.version()<1)throw bad();
        return drafts.generate(org,id,RecurringDrafts.today(),request.version());
    }

    private Map<String,Object> read(UUID org,UUID id){
        var rows=db.queryForList("""
            select id,partner_id,title,starts_on::text as invoice_date,ends_on::text as due_date,interval_months,active,
                next_due_on::text as next_due_on,notes,document_discount::text as document_discount,total::text as total,version
            from recurring_contracts where organization_id=? and id=?
            """,org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var row=rows.getFirst();
        row.put("lines",db.queryForList("""
            select product_id,description,unit,quantity::text as quantity,price::text as price,
                discount::text as discount,amount::text as amount
            from recurring_contract_lines where organization_id=? and contract_id=? order by position
            """,org,id));
        row.put("runs",runs(org,id,0));
        return row;
    }

    private List<RecurringDrafts.Run> runs(UUID org,UUID id,int page){
        return db.query("""
            select period_on,draft_id,template_version from recurring_invoice_runs
            where organization_id=? and contract_id=? order by period_on desc limit 25 offset ?
            """,(rs,row)->new RecurringDrafts.Run(rs.getObject(1,LocalDate.class),rs.getObject(2,UUID.class),rs.getLong(3)),
            org,id,page*25);
    }

    private static void checkPage(int p){if(p<0||p>1_000_000)throw bad();}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid recurring contract");}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Contract changed or the historical schedule is locked");}

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> constraint(){return Map.of("code","RECURRING_CONSTRAINT");}
}
