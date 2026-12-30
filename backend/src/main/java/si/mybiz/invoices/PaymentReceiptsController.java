package si.mybiz.invoices;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/finance")
public class PaymentReceiptsController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final TestInvoiceIssuance testMode;

    public PaymentReceiptsController(JdbcTemplate db,OrganizationAccess access,TestInvoiceIssuance testMode){
        this.db=db;this.access=access;this.testMode=testMode;
    }

    public enum Mode { OFFICIAL, TEST }
    public record Allocation(UUID invoiceId,BigDecimal amount) {}
    public record OpenReceipt(Mode mode,UUID partnerId,LocalDate paidOn,String currency,BigDecimal amount,String note,List<Allocation> allocations) {}
    public record AllocationBatch(List<Allocation> allocations) {}
    public record VoidReceipt(String reason) {}
    record Head(Mode mode,UUID partner,LocalDate paidOn,BigDecimal amount,String note,String voidReason) {}
    record Balance(UUID partner,LocalDate issuedOn,BigDecimal open) {}

    @GetMapping("/capabilities")
    public Map<String,Boolean> capabilities(Principal user,@PathVariable UUID org){
        access.require(user,org,false);return Map.of("testSources",testMode.enabled());
    }

    @GetMapping("/receivables")
    @Transactional(readOnly=true)
    public List<Map<String,Object>> receivables(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="OFFICIAL") Mode mode,
            @RequestParam(defaultValue="0") int page,@RequestParam(required=false) UUID partnerId,
            @RequestParam(defaultValue="false") boolean openOnly){
        access.require(user,org,false);allow(mode);checkPage(page);
        return db.queryForList("""
            select invoice_id,partner_id,reference,issued_on::text,due_on::text,buyer,invoice_total::text,paid_total::text,open_total::text,credited_total::text,overpaid_total::text,
                case when open_total=0 and credited_total>0 then 'CREDITED' when open_total=0 then 'PAID'
                     when paid_total>0 then 'PARTIAL' else 'UNPAID' end as payment_status,
                (open_total>0 and due_on<?) as overdue
            from receivable_balances where organization_id=? and source_mode=? and (?::uuid is null or partner_id=?)
                and (not ? or open_total>0)
            order by due_on asc,issued_on asc,invoice_id limit 25 offset ?
            """,RecurringDrafts.today(),org,mode.name(),partnerId,partnerId,openOnly,page*25);
    }

    public record ReceivableSummary(LocalDate asOf,String currency,String outstanding,String overdue) {}

    @GetMapping("/receivables/summary")
    @Transactional(readOnly=true)
    public ResponseEntity<ReceivableSummary> receivableSummary(Principal user,@PathVariable UUID org){
        access.require(user,org,false);
        var asOf=RecurringDrafts.today();
        var summary=db.queryForObject("""
            select coalesce(sum(open_total),0.00),
                   coalesce(sum(open_total) filter (where due_on < ?),0.00)
            from receivable_balances
            where organization_id=? and source_mode='OFFICIAL' and open_total>0
            """,(rs,row)->new ReceivableSummary(asOf,"EUR",rs.getBigDecimal(1).setScale(2).toPlainString(),
                rs.getBigDecimal(2).setScale(2).toPlainString()),asOf,org);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(summary);
    }

    @GetMapping("/receipts")
    @Transactional(readOnly=true)
    public List<Map<String,Object>> receipts(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="OFFICIAL") Mode mode,
            @RequestParam(defaultValue="0") int page){
        access.require(user,org,false);allow(mode);checkPage(page);
        return db.queryForList(receiptQuery()+" where p.organization_id=? and p.source_mode=? order by p.paid_on desc,p.recorded_at desc,p.id limit 25 offset ?",
            org,mode.name(),page*25);
    }

    @GetMapping("/receipts/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> get(Principal user,@PathVariable UUID org,@PathVariable UUID id){
        access.require(user,org,false);return read(org,id);
    }

    @PutMapping("/receipts/{id}")
    @Transactional
    public Map<String,Object> record(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody OpenReceipt request){
        access.require(user,org,true);
        if(request.mode()==null||request.partnerId()==null||request.paidOn()==null||request.paidOn().getYear()<1900
            ||request.paidOn().isAfter(RecurringDrafts.today())||!"EUR".equals(request.currency()))throw bad();
        allow(request.mode());
        var amount=amount(request.amount());
        var note=text(request.note(),500,false);
        var allocations=normalize(request.allocations(),true);
        lockOrganization(org);
        var existing=head(org,id);
        if(existing!=null){
            if(existing.mode()!=request.mode()||!existing.partner().equals(request.partnerId())||
               !existing.paidOn().equals(request.paidOn())||existing.amount().compareTo(amount)!=0||!existing.note().equals(note)||
               !batch(org,id,id).equals(allocations))throw conflict("Receipt ID was used with different details");
            return read(org,id);
        }
        var payer=db.queryForList("""
            select p.name from business_partners p where p.organization_id=? and p.id=?
                and (p.kind in ('CUSTOMER','BOTH') or exists (
                    select 1 from receivable_sources i where i.organization_id=p.organization_id
                        and i.partner_id=p.id and i.source_mode=?))
            """,String.class,org,request.partnerId(),request.mode().name());
        if(payer.isEmpty())throw bad();
        var actor=actor(user);
        var receipt=new Head(request.mode(),request.partnerId(),request.paidOn(),amount,note,null);
        // Initial allocations share the receipt ID and commit atomically with the receipt.
        validate(org,id,receipt,allocations);
        db.update("""
            insert into payment_receipts(id,organization_id,source_mode,partner_id,payer_label,paid_on,amount,note,recorded_by)
            values(?,?,?,?,?,?,?,?,?)
            """,id,org,request.mode().name(),request.partnerId(),payer.getFirst(),request.paidOn(),amount,note,actor);
        persist(org,id,id,request.mode(),allocations,actor);
        return read(org,id);
    }

    @PutMapping("/receipts/{id}/allocations/{requestId}")
    @Transactional
    public Map<String,Object> allocate(Principal user,@PathVariable UUID org,@PathVariable UUID id,@PathVariable UUID requestId,
            @RequestBody AllocationBatch request){
        access.require(user,org,true);
        if(id.equals(requestId))throw bad();
        var allocations=normalize(request.allocations(),false);
        lockOrganization(org);
        var receipt=required(org,id);allow(receipt.mode());
        var previous=batch(org,id,requestId);
        if(!previous.isEmpty()){
            if(!previous.equals(allocations))throw conflict("Allocation ID was used with different details");
            return read(org,id);
        }
        if(receipt.voidReason()!=null)throw conflict("Receipt was voided");
        validate(org,id,receipt,allocations);
        persist(org,id,requestId,receipt.mode(),allocations,actor(user));
        return read(org,id);
    }

    @PutMapping("/receipts/{id}/void")
    @Transactional
    public Map<String,Object> voided(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody VoidReceipt request){
        access.require(user,org,true);
        var reason=text(request.reason(),300,true);
        lockOrganization(org);
        var receipt=required(org,id);allow(receipt.mode());
        if(receipt.voidReason()!=null){
            if(!receipt.voidReason().equals(reason))throw conflict("Receipt is already voided");
            return read(org,id);
        }
        db.update("update payment_receipts set void_reason=?,voided_at=now(),voided_by=? where organization_id=? and id=?",
            reason,actor(user),org,id);
        return read(org,id);
    }

    public record PaymentBalance(UUID partnerId,LocalDate issuedOn,String outstanding,String paid,LocalDate today,String credited,String overpayment) {}
    public record FullReceipt(Mode mode,BigDecimal amount,LocalDate paidOn) {}

    @GetMapping("/receivables/{invoiceId}")
    @Transactional(readOnly=true)
    public ResponseEntity<PaymentBalance> paymentBalance(Principal user,@PathVariable UUID org,@PathVariable UUID invoiceId){
        access.require(user,org,false);
        var row=db.query("""
            select partner_id,issued_on,open_total,paid_total,credited_total,overpaid_total from receivable_balances
            where organization_id=? and source_mode='OFFICIAL' and invoice_id=?
            """,(rs,n)->new PaymentBalance(rs.getObject(1,UUID.class),rs.getObject(2,LocalDate.class),
                rs.getBigDecimal(3).setScale(2).toPlainString(),rs.getBigDecimal(4).setScale(2).toPlainString(),
                RecurringDrafts.today(),rs.getBigDecimal(5).setScale(2).toPlainString(),rs.getBigDecimal(6).setScale(2).toPlainString()),org,invoiceId);
        if(row.isEmpty())throw missing();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(row.getFirst());
    }

    @PutMapping("/receivables/{invoiceId}/full-receipts/{id}")
    @Transactional
    public Map<String,Object> fullReceipt(Principal user,@PathVariable UUID org,@PathVariable UUID invoiceId,@PathVariable UUID id,
            @RequestBody FullReceipt request){
        access.require(user,org,true);
        if(request.mode()==null||request.paidOn()==null)throw bad();
        allow(request.mode());
        var expected=amount(request.amount());
        lockOrganization(org);
        var prior=head(org,id);
        if(prior!=null){
            if(prior.mode()!=request.mode()||!prior.paidOn().equals(request.paidOn())||prior.amount().compareTo(expected)!=0
                    ||!prior.note().isEmpty()||!batch(org,id,id).equals(Map.of(invoiceId,expected)))
                throw conflict("Receipt ID was used with different details");
            return read(org,id);
        }
        if(!request.paidOn().equals(RecurringDrafts.today()))throw conflict("The receipt date changed");
        var rows=db.query("""
            select partner_id,issued_on,open_total from receivable_balances
            where organization_id=? and source_mode=? and invoice_id=?
            """,(rs,n)->new Balance(rs.getObject(1,UUID.class),rs.getObject(2,LocalDate.class),rs.getBigDecimal(3)),
            org,request.mode().name(),invoiceId);
        if(rows.isEmpty())throw missing();
        var current=rows.getFirst();
        if(current.open().compareTo(expected)!=0)throw conflict("The invoice balance changed");
        return record(user,org,id,new OpenReceipt(request.mode(),current.partner(),request.paidOn(),"EUR",expected,
            "",List.of(new Allocation(invoiceId,expected))));
    }

    private void validate(UUID org,UUID payment,Head receipt,Map<UUID,BigDecimal> allocations){
        var already=db.queryForObject("""
            select coalesce(sum(amount),0.00) from payment_allocations where organization_id=? and payment_id=?
            """,BigDecimal.class,org,payment);
        var added=allocations.values().stream().reduce(BigDecimal.ZERO,BigDecimal::add);
        if(already.add(added).compareTo(receipt.amount())>0)throw conflict("Allocation exceeds the receipt amount");
        for(var entry:allocations.entrySet()){
            var balances=db.query("""
                select partner_id,issued_on,open_total from receivable_balances
                where organization_id=? and source_mode=? and invoice_id=?
                """,(rs,row)->new Balance(rs.getObject(1,UUID.class),rs.getObject(2,LocalDate.class),rs.getBigDecimal(3)),
                org,receipt.mode().name(),entry.getKey());
            if(balances.isEmpty()||!balances.getFirst().partner().equals(receipt.partner())||
                receipt.paidOn().isBefore(balances.getFirst().issuedOn()))throw bad();
            if(entry.getValue().compareTo(balances.getFirst().open())>0)throw conflict("Allocation exceeds outstanding amount");
        }
    }

    private void persist(UUID org,UUID id,UUID request,Mode mode,Map<UUID,BigDecimal> entries,UUID actor){
        if(entries.isEmpty())return;
        var rows=new ArrayList<Object[]>(entries.size());
        for(var e:entries.entrySet())rows.add(new Object[]{org,id,mode.name(),request,e.getKey(),mode==Mode.OFFICIAL?e.getKey():null,
            mode==Mode.TEST?e.getKey():null,e.getValue(),actor});
        db.batchUpdate("""
            insert into payment_allocations(organization_id,payment_id,source_mode,request_id,invoice_id,
                official_source_id,test_source_id,amount,allocated_by) values(?,?,?,?,?,?,?,?,?)
            """,rows);
    }

    private Map<UUID,BigDecimal> batch(UUID org,UUID id,UUID request){
        return db.query("select invoice_id,amount from payment_allocations where organization_id=? and payment_id=? and request_id=?",
            rs->{var result=new LinkedHashMap<UUID,BigDecimal>();while(rs.next())result.put(rs.getObject(1,UUID.class),rs.getBigDecimal(2));return result;},
            org,id,request);
    }

    private Head head(UUID org,UUID id){
        var rows=db.query("""
            select source_mode,partner_id,paid_on,amount,note,void_reason from payment_receipts where organization_id=? and id=?
            """,(rs,row)->new Head(Mode.valueOf(rs.getString(1)),rs.getObject(2,UUID.class),rs.getObject(3,LocalDate.class),
                rs.getBigDecimal(4),rs.getString(5),rs.getString(6)),org,id);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private Head required(UUID org,UUID id){
        var h=head(org,id);if(h==null)throw missing();return h;
    }

    private Map<String,Object> read(UUID org,UUID id){
        var rows=db.queryForList(receiptQuery()+" where p.organization_id=? and p.id=?",org,id);
        if(rows.isEmpty())throw missing();
        var receipt=rows.getFirst();allow(Mode.valueOf((String)receipt.get("source_mode")));
        receipt.put("allocations",db.queryForList("""
            select a.invoice_id,i.reference,a.amount::text,a.request_id
            from payment_allocations a join receivable_sources i on i.organization_id=a.organization_id and
                i.source_mode=a.source_mode and i.invoice_id=a.invoice_id
            where a.organization_id=? and a.payment_id=? order by a.allocated_at,a.invoice_id
            """,org,id));
        return receipt;
    }

    private static String receiptQuery(){
        return """
            select p.id,p.source_mode,p.partner_id,p.payer_label,p.paid_on::text,p.amount::text,p.note,p.voided_at::text,p.void_reason,
                coalesce(a.total,0.00)::text as allocated_total,(p.amount-coalesce(a.total,0.00))::text as unallocated_total
            from payment_receipts p
            left join lateral (select sum(x.amount) as total from payment_allocations x
                where x.organization_id=p.organization_id and x.payment_id=p.id) a on true
            """;
    }

    private void lockOrganization(UUID org){
        // Same lock order as official booking; serializes receipt writes and all allocation limits within a tenant.
        if(db.queryForList("select 1 from organizations where id=? for no key update",Integer.class,org).isEmpty())throw missing();
    }

    private UUID actor(Principal user){
        return db.queryForObject("select id from users where username=? and enabled",UUID.class,user.getName());
    }

    private void allow(Mode mode){if(mode==Mode.TEST&&!testMode.enabled())throw missing();}
    private static void checkPage(int p){if(p<0||p>1_000_000)throw bad();}
    private static String text(String s,int max,boolean required){
        var value=s==null?"":s.strip();if(value.length()>max||required&&value.isEmpty())throw bad();return value;
    }
    private static BigDecimal amount(BigDecimal n){
        if(n==null||n.scale()<0||n.scale()>2||n.signum()<=0||n.precision()-n.scale()>22)throw bad();
        return n.setScale(2);
    }
    private static Map<UUID,BigDecimal> normalize(List<Allocation> input,boolean permitEmpty){
        if(input==null||input.size()>25||!permitEmpty&&input.isEmpty())throw bad();
        var result=new LinkedHashMap<UUID,BigDecimal>();
        for(var item:input)if(item==null||item.invoiceId()==null||result.put(item.invoiceId(),amount(item.amount()))!=null)throw bad();
        return result;
    }

    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid receipt or invoice allocation");}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> constraint(){return Map.of("code","PAYMENT_CONSTRAINT");}
}
