package si.mybiz.partners;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/partners/{partner}/activity")
public class PartnerActivityController {
    private static final int SIZE=20;
    private static final String LIMIT=" order by 2 desc,1 desc limit ? offset ?";
    public enum Kind { INVOICE, QUOTE, CONTRACT, RECEIPT, EXPENSE }
    public record Row(UUID id,LocalDate day,String label,String amount,String status) {}
    public record Page(List<Row> rows,boolean hasNext) {}
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final boolean testEnabled;

    public PartnerActivityController(JdbcTemplate db,OrganizationAccess access,
            @Value("${MYBIZ_TEST_ISSUANCE:false}") boolean testEnabled){
        this.db=db;this.access=access;this.testEnabled=testEnabled;
    }

    @GetMapping
    @Transactional(readOnly=true)
    public ResponseEntity<Page> read(Principal user,@PathVariable UUID org,@PathVariable UUID partner,
           @RequestParam Kind kind,@RequestParam(defaultValue="0") int page){
        access.require(user,org,false);
        if(page<0||page>10000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if(!Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from business_partners where organization_id=? and id=?)
            """,Boolean.class,org,partner)))throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var regular=new Object[]{org,partner,SIZE+1,page*SIZE};
        var gated=new Object[]{org,partner,testEnabled,SIZE+1,page*SIZE};
        var rows=switch(kind){
            case INVOICE -> query("""
                select d.id,coalesce(o.issued_on,t.issued_on,d.invoice_date),
                    coalesce(o.issue_year::text||'-'||o.sequence_number::text,t.test_number,''),
                    case when o.draft_id is not null then o.snapshot->>'total'
                         when t.draft_id is not null then t.snapshot->>'total' else d.total::text end,
                    case when o.draft_id is not null then 'BOOKED'
                         when t.draft_id is not null then 'TEST' else 'DRAFT' end
                from invoice_drafts d
                left join official_invoices o on o.organization_id=d.organization_id and o.draft_id=d.id
                left join test_invoice_issuances t on t.organization_id=d.organization_id and t.draft_id=d.id
                where d.organization_id=? and d.partner_id=? and (t.draft_id is null or ?)
                """,gated);
            case QUOTE -> query("""
                select id,quote_date,'',total::text,
                    case when converted_draft_id is null then 'QUOTE' else 'CONVERTED' end
                from sales_quotes where organization_id=? and partner_id=?
                """,regular);
            case CONTRACT -> query("""
                select id,starts_on,title,total::text,
                    case when not active then 'PAUSED' when next_due_on is null or next_due_on>ends_on then 'ENDED' else 'ACTIVE' end
                from recurring_contracts where organization_id=? and partner_id=?
                """,regular);
            case RECEIPT -> query("""
                select id,paid_on,'',amount::text,
                    case when source_mode='TEST' then case when voided_at is null then 'TEST_RECEIPT' else 'TEST_REVERSED' end
                         when voided_at is null then 'RECORDED' else 'REVERSED' end
                from payment_receipts where organization_id=? and partner_id=? and (source_mode='OFFICIAL' or ?)
                """,gated);
            case EXPENSE -> query("""
                select id,document_date,coalesce(nullif(document_number,''),description),gross_amount::text,
                    case when archived_at is null then 'RECORDED' else 'ARCHIVED' end
                from incoming_expenses where organization_id=? and supplier_id=?
                """,regular);
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Page(rows.subList(0,Math.min(SIZE,rows.size())),rows.size()>SIZE));
    }

    private List<Row> query(String select,Object[] args){
        return db.query(select+LIMIT,(r,n)->new Row(r.getObject(1,UUID.class),r.getObject(2,LocalDate.class),
            r.getString(3),r.getString(4),r.getString(5)),args);
    }
}
