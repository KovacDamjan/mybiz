package si.mybiz.invoices;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class RecurringDrafts {
    private static final ZoneId ZONE=ZoneId.of("Europe/Ljubljana");
    private static final int BATCH=12;
    private final JdbcTemplate db;

    RecurringDrafts(JdbcTemplate db){this.db=db;}

    record Contract(UUID partner,LocalDate start,LocalDate end,int months,boolean active,LocalDate next,
        String notes,BigDecimal discount,BigDecimal total,long version) {}
    record Run(LocalDate periodOn,UUID draftId,long templateVersion) {}
    record Result(String outcome,List<Run> created,LocalDate nextDueOn,boolean remainingDue) {}
    record Target(UUID org,UUID id) {}

    static LocalDate today(){return LocalDate.now(Clock.system(ZONE));}

    @Transactional
    public Result generate(UUID org,UUID id,LocalDate today,Long expectedVersion){
        var contract=lock(org,id);
        if(expectedVersion!=null&&contract.version()!=expectedVersion)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Contract changed");
        if(!contract.active())return result("PAUSED",contract.next());
        if(!Boolean.TRUE.equals(db.queryForObject("""
            select exists (select 1 from memberships m join users u on u.id=m.user_id
                where m.organization_id=? and m.role='OWNER' and u.enabled)
            """,Boolean.class,org)))return result("NO_OWNER",contract.next());
        var next=contract.next();
        if(!RecurringPeriods.due(next,contract.end(),today))
            return result(next==null||contract.end()!=null&&next.isAfter(contract.end())?"ENDED":"NOT_DUE",next);
        var days=eligiblePaymentDays(org,contract.partner());
        if(days==null)return result("CUSTOMER_INELIGIBLE",next);
        var created=new ArrayList<Run>();
        for(int i=0;i<BATCH&&RecurringPeriods.due(next,contract.end(),today);i++){
            // Contract row lock is shared by the editor and all manual/scheduled runs.
            // A unique period row and the copied invoice draft commit together.
            var draft=UUID.randomUUID();
            db.update("""
                insert into invoice_drafts(id,organization_id,partner_id,invoice_date,due_date,notes,document_discount,total,version)
                values(?,?,?,?,?,?,?,?,1)
                """,draft,org,contract.partner(),today,today.plusDays(days),contract.notes(),contract.discount(),contract.total());
            if(db.update("""
                insert into invoice_draft_lines(organization_id,draft_id,position,product_id,description,unit,quantity,price,discount,amount)
                select organization_id,?,position,product_id,description,unit,quantity,price,discount,amount
                from recurring_contract_lines where organization_id=? and contract_id=?
                """,draft,org,id)==0)throw new ResponseStatusException(HttpStatus.CONFLICT,"Contract has no lines");
            db.update("""
                insert into recurring_invoice_runs(organization_id,contract_id,period_on,draft_id,template_version)
                values(?,?,?,?,?)
                """,org,id,next,draft,contract.version());
            created.add(new Run(next,draft,contract.version()));
            next=RecurringPeriods.next(contract.start(),next,contract.months());
        }
        db.update("update recurring_contracts set next_due_on=?,updated_at=now() where organization_id=? and id=?",next,org,id);
        return new Result("GENERATED",List.copyOf(created),next,RecurringPeriods.due(next,contract.end(),today));
    }

    Contract lock(UUID org,UUID id){
        var rows=db.query("""
            select partner_id,starts_on,ends_on,interval_months,active,next_due_on,notes,document_discount,total,version
            from recurring_contracts where organization_id=? and id=? for update
            """,(rs,row)->new Contract(rs.getObject(1,UUID.class),rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class),
                rs.getInt(4),rs.getBoolean(5),rs.getObject(6,LocalDate.class),rs.getString(7),rs.getBigDecimal(8),
                rs.getBigDecimal(9),rs.getLong(10)),org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.getFirst();
    }

    Integer eligiblePaymentDays(UUID org,UUID partner){
        var days=db.queryForList("""
            select payment_days from business_partners where organization_id=? and id=? and active
                and country='SI' and kind in ('CUSTOMER','BOTH') for share
            """,Integer.class,org,partner);
        return days.isEmpty()?null:days.getFirst();
    }

    List<Target> dueTargets(LocalDate today){
        return db.query("""
            select c.organization_id,c.id from recurring_contracts c
            join business_partners p on p.organization_id=c.organization_id and p.id=c.partner_id
            where c.active and c.next_due_on<=? and (c.ends_on is null or c.next_due_on<=c.ends_on)
                and p.active and p.country='SI' and p.kind in ('CUSTOMER','BOTH')
                and exists (select 1 from memberships m join users u on u.id=m.user_id
                    where m.organization_id=c.organization_id and m.role='OWNER' and u.enabled)
            order by c.next_due_on,c.id limit 100
            """,(rs,row)->new Target(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),today);
    }

    private static Result result(String outcome,LocalDate next){return new Result(outcome,List.of(),next,false);}
}
