package si.mybiz.invoices;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/organizations/{org}/credit-note-drafts")
public class CreditNoteDraftController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final TestInvoiceIssuance testMode;
    private final ObjectMapper json;

    public CreditNoteDraftController(JdbcTemplate db,OrganizationAccess access,TestInvoiceIssuance testMode,ObjectMapper json) {
        this.db=db;this.access=access;this.testMode=testMode;this.json=json;
    }

    public enum Mode { OFFICIAL, TEST }
    public record Selection(Integer position,BigDecimal quantity) {}
    public record Save(Long version,Mode mode,UUID sourceId,String reason,List<Selection> lines) {}
    public record Brief(UUID id,String reference,LocalDate issuedOn,String buyer,String total) {}
    public record Source(Mode mode,Brief invoice,List<Line> lines) {}
    public record Line(int position,String description,String unit,String quantity,String maximum) {}
    public record Row(UUID id,UUID sourceId,String reference,String buyer,String creditTotal,long version) {}
    public record Draft(UUID id,Source source,String reason,String creditTotal,long version,List<CreditLine> lines) {}
    public record CreditLine(int position,String quantity,String amount) {}
    record Head(UUID officialId,UUID testId,String reason,BigDecimal total,long version) {}
    record Loaded(Source view,List<CreditAmounts.OriginalLine> lines) {}

    @GetMapping("/capabilities")
    public Map<String,Boolean> capabilities(Principal user,@PathVariable UUID org) {
        access.require(user,org,false);
        return Map.of("testSources",testMode.enabled());
    }

    @GetMapping("/sources")
    public List<Brief> sources(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="OFFICIAL") Mode mode,
            @RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);allow(mode);checkPage(page);
        return db.query("""
            select draft_id, %s as reference,issued_on,snapshot#>>'{buyer,name}' as buyer,snapshot->>'total' as total
            from %s where organization_id=? order by issued_on desc,sequence_number desc,draft_id limit 25 offset ?
            """.formatted(reference(mode,""),table(mode)),(rs,row)->new Brief(rs.getObject(1,UUID.class),rs.getString(2),
                rs.getObject(3,LocalDate.class),rs.getString(4),rs.getString(5)),org,page*25);
    }

    @GetMapping("/sources/{id}")
    @Transactional(readOnly=true)
    public Source source(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestParam(defaultValue="OFFICIAL") Mode mode) {
        access.require(user,org,false);
        return loadSource(org,id,mode).view();
    }

    @GetMapping
    public List<Row> list(Principal user,@PathVariable UUID org,@RequestParam(defaultValue="OFFICIAL") Mode mode,
            @RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);allow(mode);checkPage(page);
        return db.query("""
            select c.id,i.draft_id,%s as reference,i.snapshot#>>'{buyer,name}',c.credit_total::text,c.version
            from credit_note_drafts c join %s i on i.organization_id=c.organization_id and i.draft_id=c.%s
            where c.organization_id=? order by c.updated_at desc,c.id limit 25 offset ?
            """.formatted(reference(mode,"i."),table(mode),mode==Mode.TEST?"test_source_id":"official_source_id"),
            (rs,row)->new Row(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getString(5),rs.getLong(6)),org,page*25);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Draft get(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);
        return read(org,id);
    }

    @PutMapping("/{id}")
    @Transactional
    public Draft save(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Save request) {
        access.require(user,org,true);
        if(request.version()==null||request.version()<0||request.mode()==null||request.sourceId()==null||request.reason()==null||
            request.reason().isBlank()||request.reason().strip().length()>1000||request.lines()==null||request.lines().isEmpty())throw bad();
        allow(request.mode());
        UUID officialId=request.mode()==Mode.OFFICIAL?request.sourceId():null;
        UUID testId=request.mode()==Mode.TEST?request.sourceId():null;
        if(request.version()>0){
            var head=head(org,id,true);
            if(head.version()!=request.version()||!java.util.Objects.equals(officialId,head.officialId())
                ||!java.util.Objects.equals(testId,head.testId()))throw conflict();
        }
        var original=loadSource(org,request.sourceId(),request.mode()).lines();
        if(request.lines().size()>original.size())throw bad();
        var existing=new HashSet<Integer>();
        var rows=new ArrayList<Object[]>(request.lines().size());
        var total=BigDecimal.ZERO;
        for(var selection:request.lines()){
            if(selection==null||selection.position()==null||selection.position()<0||selection.position()>=original.size()
                ||!existing.add(selection.position()))throw bad();
            BigDecimal amount;
            try{amount=CreditAmounts.forQuantity(original.get(selection.position()),selection.quantity());}
            catch(IllegalArgumentException ex){throw bad();}
            rows.add(new Object[]{org,id,selection.position(),selection.quantity(),amount});
            total=total.add(amount);
        }
        if(total.signum()<=0)throw bad();
        var actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,user.getName());
        int changed;
        if(request.version()==0){
            changed=db.update("""
                insert into credit_note_drafts(id,organization_id,official_source_id,test_source_id,reason,credit_total,
                    version,created_by,updated_by) values(?,?,?,?,?,?,1,?,?) on conflict(id) do nothing
                """,id,org,officialId,testId,request.reason().strip(),total,actor,actor);
        }else{
            changed=db.update("""
                update credit_note_drafts set reason=?,credit_total=?,version=version+1,updated_by=?,updated_at=now()
                where organization_id=? and id=?
                """,request.reason().strip(),total,actor,org,id);
        }
        if(changed!=1)throw conflict();
        db.update("delete from credit_note_draft_lines where organization_id=? and credit_draft_id=?",org,id);
        db.batchUpdate("""
            insert into credit_note_draft_lines(organization_id,credit_draft_id,source_position,credited_quantity,credit_amount)
            values(?,?,?,?,?)
            """,rows);
        return read(org,id);
    }

    private Draft read(UUID org,UUID id){
        var head=head(org,id,false);
        var mode=head.testId()==null?Mode.OFFICIAL:Mode.TEST;
        var source=loadSource(org,mode==Mode.TEST?head.testId():head.officialId(),mode).view();
        var lines=db.query("""
            select source_position,credited_quantity::text,credit_amount::text
            from credit_note_draft_lines where organization_id=? and credit_draft_id=? order by source_position
            """,(rs,row)->new CreditLine(rs.getInt(1),rs.getString(2),rs.getString(3)),org,id);
        return new Draft(id,source,head.reason(),head.total().toPlainString(),head.version(),lines);
    }

    private Head head(UUID org,UUID id,boolean lock){
        var result=db.query("""
            select official_source_id,test_source_id,reason,credit_total,version
            from credit_note_drafts where organization_id=? and id=?
            """+(lock?" for update":""),(rs,row)->new Head(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getString(3),rs.getBigDecimal(4),rs.getLong(5)),org,id);
        if(result.isEmpty())throw missing();
        return result.getFirst();
    }

    private Loaded loadSource(UUID org,UUID id,Mode mode){
        allow(mode);
        var result=db.query("""
            select %s as reference,issued_on,snapshot::text from %s where organization_id=? and draft_id=?
            """.formatted(reference(mode,""),table(mode)),(rs,row)->{
                var data=json.readTree(rs.getString(3));
                List<CreditAmounts.OriginalLine> originals;
                try{originals=CreditAmounts.originalLines(data,mode.name());}
                catch(IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Source invoice is not supported");}
                var rendered=originals.stream().map(l->new Line(l.position(),l.description(),l.unit(),
                    l.quantity().toPlainString(),l.maximum().toPlainString())).toList();
                var invoice=new Brief(id,rs.getString(1),rs.getObject(2,LocalDate.class),
                    data.path("buyer").path("name").asText(),data.path("total").asText());
                return new Loaded(new Source(mode,invoice,rendered),originals);
            },org,id);
        if(result.isEmpty())throw missing();
        return result.getFirst();
    }

    private void allow(Mode mode){if(mode==Mode.TEST&&!testMode.enabled())throw missing();}
    private static void checkPage(int p){if(p<0||p>1_000_000)throw bad();}
    private static String table(Mode m){return m==Mode.TEST?"test_invoice_issuances":"official_invoices";}
    private static String reference(Mode m,String alias){return m==Mode.TEST?alias+"test_number":
        alias+"issue_year::text || '-' || "+alias+"sequence_number::text";}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Correction draft changed");}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid correction draft");}

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> constraint(){return Map.of("code","CREDIT_DRAFT_CONSTRAINT");}
}
