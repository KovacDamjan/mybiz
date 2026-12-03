package si.mybiz.invoices;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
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
@RequestMapping("/api/v1/organizations/{org}/invoice-delivery/{mode}/{id}")
public class InvoiceDeliveryController {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Europe/Ljubljana");
    private static final String SCOPED=" e.organization_id=? and e.source_mode=? and e.invoice_id=?";
    private static final String SELECT="""
        select e.revision,e.request_id,e.kind,e.channel,e.happened_on,e.evidence,e.corrected_request_id,e.recorded_at,
           exists(select 1 from invoice_delivery_events c where c.organization_id=e.organization_id
               and c.source_mode=e.source_mode and c.invoice_id=e.invoice_id and c.corrected_request_id=e.request_id) corrected
        from invoice_delivery_events e where
        """;
    public enum Mode { TEST, BOOKED }
    public enum Kind { SENT,ACKNOWLEDGED,FAILED,CORRECTION }
    public enum Channel { EMAIL,HAND,POST,OTHER }
    public record Input(Integer expectedRevision,Boolean attested,Kind kind,Channel channel,LocalDate happenedOn,String evidence,UUID correctedRequestId) {}
    public record Event(int revision,UUID requestId,Kind kind,Channel channel,LocalDate happenedOn,String evidence,UUID correctedRequestId,
                        OffsetDateTime recordedAt,boolean corrected) {
        boolean same(Input i,String note) {
            return revision==i.expectedRevision()+1 && kind==i.kind() && channel==i.channel()
                && Objects.equals(happenedOn,i.happenedOn()) && evidence.equals(note)
                && Objects.equals(correctedRequestId,i.correctedRequestId());
        }
    }
    public record Review(int revision,LocalDate issuedOn,Event current,List<Event> history,Integer nextBefore) {}
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final boolean allowTest;
    private final boolean allowBooked;

    public InvoiceDeliveryController(JdbcTemplate db,OrganizationAccess access,
        @Value("${MYBIZ_TEST_ISSUANCE:false}") boolean allowTest,
        @Value("${MYBIZ_BOOKED_DELIVERY_REVIEW:false}") boolean allowBooked) {
        this.db=db;this.access=access;this.allowTest=allowTest;this.allowBooked=allowBooked;
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Review> read(Principal user,@PathVariable UUID org,@PathVariable Mode mode,@PathVariable UUID id,
           @RequestParam(required=false) Integer before) {
        access.require(user,org,false);
        var issued=source(org,mode,id);
        if(before!=null&&before<1)throw bad();
        var rows=query(" and (?::int is null or e.revision<?) order by e.revision desc limit 16",org,mode,id,before,before);
        var visible=rows.subList(0,Math.min(rows.size(),15));
        return noStore(new Review(revision(org,mode,id),issued,current(org,mode,id),visible,
            rows.size()>15?visible.getLast().revision():null));
    }

    @PutMapping("/events/{requestId}")
    @Transactional
    public ResponseEntity<Event> append(Principal user,@PathVariable UUID org,@PathVariable Mode mode,@PathVariable UUID id,
            @PathVariable UUID requestId,@RequestBody Input input) {
        access.require(user,org,true);
        var issued=source(org,mode,id);
        if(input==null||!Boolean.TRUE.equals(input.attested())||input.kind()==null||input.expectedRevision()==null||input.expectedRevision()<0||
           input.expectedRevision()==Integer.MAX_VALUE||input.evidence()==null)throw bad();
        var note=input.evidence().strip();
        if(note.isEmpty()||note.length()>400||note.codePoints().anyMatch(Character::isISOControl))throw bad();
        if(input.kind()==Kind.CORRECTION){
            if(input.correctedRequestId()==null||input.channel()!=null||input.happenedOn()!=null)throw bad();
        }else if(input.channel()==null||input.happenedOn()==null||input.correctedRequestId()!=null
            ||input.happenedOn().isBefore(issued)||input.happenedOn().isAfter(LocalDate.now(BUSINESS_ZONE)))throw bad();
        // Source is immutable. Serialize writes per source without locking unrelated invoices.
        var locked=db.queryForList("select id from invoice_drafts where organization_id=? and id=? for update",UUID.class,org,id);
        if(locked.isEmpty())throw missing();
        var existing=query(" and e.request_id=?",org,mode,id,requestId);
        if(!existing.isEmpty()){
            var old=existing.getFirst();
            if(!old.same(input,note))throw stale();
            // The immutable response to a retry does not acquire a new correction state.
            return noStore(new Event(old.revision(),old.requestId(),old.kind(),old.channel(),old.happenedOn(),old.evidence(),
                old.correctedRequestId(),old.recordedAt(),false));
        }
        if(revision(org,mode,id)!=input.expectedRevision())throw stale();
        var current=current(org,mode,id);
        if(input.kind()==Kind.CORRECTION){
            if(current==null||!current.requestId().equals(input.correctedRequestId()))throw stale();
        }else if(current!=null&&(current.kind()==Kind.ACKNOWLEDGED||input.happenedOn().isBefore(current.happenedOn()))
            ||input.kind()==Kind.ACKNOWLEDGED&&(current==null||current.kind()!=Kind.SENT))throw stale();
        var actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,user.getName());
        db.update("""
            insert into invoice_delivery_events(organization_id,source_mode,invoice_id,test_invoice_id,official_invoice_id,
              revision,request_id,kind,channel,happened_on,evidence,corrected_request_id,recorded_by)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,org,mode.name(),id,mode==Mode.TEST?id:null,mode==Mode.BOOKED?id:null,input.expectedRevision()+1,requestId,
                input.kind().name(),input.channel()==null?null:input.channel().name(),input.happenedOn(),note,input.correctedRequestId(),actor);
        return noStore(query(" and e.request_id=?",org,mode,id,requestId).getFirst());
    }

    private LocalDate source(UUID org,Mode mode,UUID id){
        if(mode==Mode.TEST&&!allowTest||mode==Mode.BOOKED&&!allowBooked)throw missing();
        // Table names are fixed by the mode. Do not fall back to draft or other ledgers.
        var dates=db.query("select issued_on from "+(mode==Mode.TEST?"test_invoice_issuances":"official_invoices")
            +" where organization_id=? and draft_id=?",(rs,n)->rs.getObject(1,LocalDate.class),org,id);
        if(dates.isEmpty())throw missing();
        return dates.getFirst();
    }

    private int revision(UUID org,Mode mode,UUID id){
        var rows=db.queryForList("select e.revision from invoice_delivery_events e where "+SCOPED+" order by e.revision desc limit 1",
            Integer.class,org,mode.name(),id);
        return rows.isEmpty()?0:rows.getFirst();
    }
    private Event current(UUID org,Mode mode,UUID id){
        var rows=query("""
            and e.kind<>'CORRECTION' and not exists(select 1 from invoice_delivery_events c
                where c.organization_id=e.organization_id and c.source_mode=e.source_mode and c.invoice_id=e.invoice_id
                  and c.corrected_request_id=e.request_id) order by e.revision desc limit 1
            """,org,mode,id);
        return rows.isEmpty()?null:rows.getFirst();
    }
    private List<Event> query(String tail,UUID org,Mode mode,UUID id,Object... rest){
        Object[] args=new Object[rest.length+3];args[0]=org;args[1]=mode.name();args[2]=id;
        System.arraycopy(rest,0,args,3,rest.length);
        return db.query(SELECT+SCOPED+" "+tail,(r,n)->new Event(r.getInt(1),r.getObject(2,UUID.class),Kind.valueOf(r.getString(3)),
            r.getString(4)==null?null:Channel.valueOf(r.getString(4)),r.getObject(5,LocalDate.class),r.getString(6),
            r.getObject(7,UUID.class),r.getObject(8,OffsetDateTime.class),r.getBoolean(9)),args);
    }

    private static <T> ResponseEntity<T> noStore(T result){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException stale(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
