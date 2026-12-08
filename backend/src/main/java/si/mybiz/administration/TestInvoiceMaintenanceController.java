package si.mybiz.administration;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

/** Owner-only maintenance for isolated test invoice records. No automatic cleanup. */
@RestController
@RequestMapping("/api/v1/organizations/{org}/administration/test-invoices")
public class TestInvoiceMaintenanceController {
    private static final String COUNTS="""
        jsonb_array_length(payload->'invoices') as invoices,
        jsonb_array_length(payload->'creditDrafts') as "creditDrafts",
        jsonb_array_length(payload->'payments') as payments,
        jsonb_array_length(payload->'allocations') as allocations,
        jsonb_array_length(payload->'delivery') as delivery,
        (payload->>'protectedInvoices')::integer as "protectedInvoices"
        """;
    private static final String FINGERPRINT="encode(sha256(convert_to(payload::text,'UTF8')),'hex')";
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public TestInvoiceMaintenanceController(JdbcTemplate db,OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    record BackupRequest(String fingerprint) {}
    record Confirmation(String confirmation) {}
    record Operation(int invoices) {}

    @GetMapping("/preview")
    public ResponseEntity<Map<String,Object>> preview(Principal user,@PathVariable UUID org) {
        access.require(user,org,true);
        return noStore(db.queryForMap("""
            with b as (select test_invoice_maintenance_bundle(?) as payload)
            select %s,%s as fingerprint from b
            """.formatted(COUNTS,FINGERPRINT),org));
    }

    @GetMapping("/backups")
    public ResponseEntity<List<Map<String,Object>>> backups(Principal user,@PathVariable UUID org) {
        access.require(user,org,true);
        return noStore(db.queryForList("""
            select id,created_at::text as "createdAt",cleaned_at::text as "cleanedAt",
                restored_at::text as "restoredAt",%s
            from test_invoice_maintenance_backups where organization_id=? order by created_at desc,id limit 20
            """.formatted(COUNTS),org));
    }

    @PostMapping("/backups")
    @Transactional
    public ResponseEntity<Map<String,Object>> backup(Principal user,@PathVariable UUID org,@RequestBody BackupRequest request) {
        access.require(user,org,true);
        if(request.fingerprint()==null||!request.fingerprint().matches("[0-9a-f]{64}"))throw bad();
        UUID id=UUID.randomUUID();
        int n=db.update("""
            with b as (select test_invoice_maintenance_bundle(?) as payload)
            insert into test_invoice_maintenance_backups(id,organization_id,created_by,payload)
            select ?,m.organization_id,u.id,b.payload from b,memberships m join users u on u.id=m.user_id
            where m.organization_id=? and m.role='OWNER' and u.username=? and u.enabled
                and %s=? and jsonb_array_length(b.payload->'invoices') between 1 and 2000
                and octet_length(b.payload::text)<=16777216
            """.formatted(FINGERPRINT),org,id,org,user.getName(),request.fingerprint());
        if(n!=1)throw conflict();
        return noStore(Map.of("id",id));
    }

    @GetMapping(value="/backups/{id}/file",produces=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> download(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,true);
        var rows=db.queryForList("""
            select jsonb_build_object('backupId',id,'createdAt',created_at,'records',payload)::text
            from test_invoice_maintenance_backups where organization_id=? and id=?
            """,String.class,org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("MyBiz-testna-kopija-"+id+".json").build().toString())
            .body(rows.getFirst());
    }

    @PostMapping("/backups/{id}/clean")
    @Transactional
    public ResponseEntity<Operation> clean(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Confirmation confirmation) {
        requireConfirmedOwner(user,org,confirmation,"POČISTI TESTNE RAČUNE");
        return noStore(new Operation(db.queryForObject("select clean_test_invoice_maintenance_backup(?,?)",Integer.class,org,id)));
    }

    @PostMapping("/backups/{id}/restore")
    @Transactional
    public ResponseEntity<Operation> restore(Principal user,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Confirmation confirmation) {
        requireConfirmedOwner(user,org,confirmation,"OBNOVI TESTNE RAČUNE");
        return noStore(new Operation(db.queryForObject("select restore_test_invoice_maintenance_backup(?,?)",Integer.class,org,id)));
    }

    private void requireConfirmedOwner(Principal user,UUID org,Confirmation command,String expected){
        access.require(user,org,true);
        if(!expected.equals(command.confirmation()))throw bad();
        var rows=db.queryForList("""
            select u.id from memberships m join users u on u.id=m.user_id
            where m.organization_id=? and m.role='OWNER' and u.username=? and u.enabled for share of m,u
            """,UUID.class,org,user.getName());
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private static <T> ResponseEntity<T> noStore(T body){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseStatusException bad(){
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Missing maintenance confirmation");
    }

    private static ResponseStatusException conflict(){
        return new ResponseStatusException(HttpStatus.CONFLICT,"Test records changed or exceed the maintenance limit");
    }

    @ExceptionHandler({DataIntegrityViolationException.class,PessimisticLockingFailureException.class})
    public ResponseEntity<Map<String,String>> blocked(){
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore()).body(Map.of("code","TEST_MAINTENANCE_BLOCKED"));
    }
}
