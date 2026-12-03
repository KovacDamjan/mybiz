package si.mybiz.tax;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import static si.mybiz.tax.SlovenianObligations.*;

@RestController
@RequestMapping("/api/v1/organizations/{org}/tax/calendar")
public class TaxCalendarController {
    private static final ZoneId LJUBLJANA=ZoneId.of("Europe/Ljubljana");
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public TaxCalendarController(JdbcTemplate db,OrganizationAccess access){this.db=db;this.access=access;}

    enum LocalStatus { OPEN,DONE,NOT_APPLICABLE }
    record Profile(int revision,LocalDate prsStart,Cadence advanceCadence) {}
    record ProfileInput(Integer expectedRevision,LocalDate prsStart,Integer advanceYear,Cadence advanceCadence,Boolean confirmedPartTime) {}
    record MarkInput(Integer profileRevision,LocalStatus status) {}
    record Event(Task task,LocalStatus localStatus,boolean overdue) {}
    record Calendar(int year,int firstYear,int lastYear,LocalDate today,String ruleVersion,
                    Profile profile,List<Event> events) {}

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Calendar> get(Principal user,@PathVariable UUID org,@RequestParam(required=false) Integer year){
        access.require(user,org,false);
        LocalDate today=today();
        int selected=year==null?Math.max(FIRST_YEAR,Math.min(LAST_YEAR,today.getYear())):year;
        checkYear(selected);
        var profile=profile(org,selected);
        if(profile.prsStart()==null)return noCache(new Calendar(selected,FIRST_YEAR,LAST_YEAR,today,VERSION,profile,List.of()));
        var states=db.query("select task_key,local_status from tax_calendar_marks where organization_id=?",rs->{
            var output=new java.util.HashMap<String,LocalStatus>();
            while(rs.next())output.put(rs.getString(1),LocalStatus.valueOf(rs.getString(2)));
            return output;
        },org);
        var events=calculate(selected,profile.prsStart(),profile.advanceCadence()).stream().map(t->{
            var status=states==null?LocalStatus.OPEN:states.getOrDefault(t.key(),LocalStatus.OPEN);
            return new Event(t,status,status==LocalStatus.OPEN&&t.category()==Category.DUE&&t.dueDate().isBefore(today));
        }).toList();
        return noCache(new Calendar(selected,FIRST_YEAR,LAST_YEAR,today,VERSION,profile,events));
    }

    @PutMapping("/profile")
    @Transactional
    public ResponseEntity<Profile> saveProfile(Principal user,@PathVariable UUID org,@RequestBody ProfileInput input){
        access.require(user,org,true);
        var start=input.prsStart();
        Integer expected=input.expectedRevision();
        if(input.advanceYear()==null)throw bad();
        int year=input.advanceYear();checkYear(year);
        if(expected==null||expected<0||expected==Integer.MAX_VALUE||input.advanceCadence()==null
                ||!Boolean.TRUE.equals(input.confirmedPartTime())||start==null||start.getYear()<1900||start.isAfter(today()))throw bad();
        serialize(org);
        var existing=profile(org,year);
        if(existing.revision()!=expected){
            if(existing.revision()==expected+1&&start.equals(existing.prsStart())&&input.advanceCadence()==existing.advanceCadence())return noCache(existing);
            throw conflict();
        }
        if(existing.revision()>0&&start.equals(existing.prsStart())&&input.advanceCadence()==existing.advanceCadence())return noCache(existing);
        var actor=actor(user);
        db.update("""
            insert into tax_calendar_profiles(organization_id,revision,prs_start,recorded_by) values(?,?,?,?)
            on conflict(organization_id) do update set revision=excluded.revision,prs_start=excluded.prs_start,
              recorded_by=excluded.recorded_by,recorded_at=now()
            """,org,expected+1,start,actor);
        db.update("""
            insert into tax_calendar_advance_profiles(organization_id,due_year,advance_cadence,recorded_by) values(?,?,?,?)
            on conflict(organization_id,due_year) do update set advance_cadence=excluded.advance_cadence,
              recorded_by=excluded.recorded_by,recorded_at=now()
            """,org,year,input.advanceCadence().name(),actor);
        return noCache(profile(org,year));
    }

    @PutMapping("/{year}/tasks/{key}")
    @Transactional
    public ResponseEntity<Map<String,LocalStatus>> mark(Principal user,@PathVariable UUID org,@PathVariable int year,
            @PathVariable String key,@RequestBody MarkInput input){
        access.require(user,org,true);checkYear(year);
        if(key.length()>48||input.profileRevision()==null||input.status()==null)throw bad();
        serialize(org);
        var current=profile(org,year);
        if(current.revision()!=input.profileRevision())throw conflict();
        var task=calculate(year,current.prsStart(),current.advanceCadence()).stream().filter(t->t.key().equals(key)).findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if(task.category()==Category.INFORMATION||(input.status()==LocalStatus.NOT_APPLICABLE&&task.category()!=Category.CONDITIONAL))throw bad();
        db.update("""
            insert into tax_calendar_marks(organization_id,task_key,local_status,updated_by) values(?,?,?,?)
            on conflict(organization_id,task_key) do update set local_status=excluded.local_status,
              updated_by=excluded.updated_by,updated_at=now()
            """,org,key,input.status().name(),actor(user));
        return noCache(Map.of("localStatus",input.status()));
    }

    private Profile profile(UUID org,int year){
        var rows=db.query("""
            select p.revision,p.prs_start,coalesce(a.advance_cadence,'UNKNOWN')
            from tax_calendar_profiles p left join tax_calendar_advance_profiles a on a.organization_id=p.organization_id
                and a.due_year=? where p.organization_id=?
            """,(rs,n)->new Profile(rs.getInt(1),rs.getObject(2,LocalDate.class),Cadence.valueOf(rs.getString(3))),year,org);
        return rows.isEmpty()?new Profile(0,null,Cadence.UNKNOWN):rows.getFirst();
    }

    private void serialize(UUID org){db.queryForObject("select id from organizations where id=? for update",UUID.class,org);}
    private UUID actor(Principal user){return db.queryForObject("select id from users where username=?",UUID.class,user.getName());}
    private static LocalDate today(){return LocalDate.now(LJUBLJANA);}
    private static void checkYear(int y){if(y<FIRST_YEAR||y>LAST_YEAR)throw bad();}
    private static <T> ResponseEntity<T> noCache(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
