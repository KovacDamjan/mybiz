package si.mybiz.expenses;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.reports.ExpenseWorkbook;

@RestController
@RequestMapping("/api/v1/organizations/{org}/expenses")
public class ExpensesController {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int PAGE_SIZE = 25;
    private static final int EXPORT_LIMIT = 2000;
    private static final MediaType XLSX=MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final String MATCHING="""
        where e.organization_id=? and (e.archived_at is not null)=? and (?::uuid is null or e.category_id=?)
          and (?::date is null or (e.document_date>=? and e.document_date<?))
          and (strpos(lower(e.supplier_name),lower(?))>0 or strpos(lower(e.document_number),lower(?))>0
            or strpos(lower(e.description),lower(?))>0)
        order by e.document_date desc,e.id limit ? offset ?
        """;
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public ExpensesController(JdbcTemplate db, OrganizationAccess access) {
        this.db = db;
        this.access = access;
    }

    public record Category(Integer version, String name, Boolean active) {}
    public record Expense(Integer version, UUID supplierId, UUID categoryId, String documentNumber, String description,
                          LocalDate documentDate, LocalDate dueDate, BigDecimal grossAmount, String currency, String note) {}
    public record Archive(Integer version) {}
    private record Current(int version, UUID supplier, String supplierName, UUID category, boolean archived) {}
    private record Attachment(String fileName, String mediaType, String hash, byte[] payload) {}

    @GetMapping("/categories")
    public List<Map<String,Object>> categories(Principal user, @PathVariable UUID org) {
        access.require(user, org, false);
        return db.queryForList("select id, name, active, version from expense_categories where organization_id=? order by lower(name),id",org);
    }

    @PutMapping("/categories/{id}")
    @Transactional
    public Map<String,Object> category(Principal user, @PathVariable UUID org, @PathVariable UUID id, @RequestBody Category input) {
        access.require(user, org, true);
        int version = version(input.version());
        String name = field(input.name(),100,true);
        if (input.active()==null || (version==0 && !input.active())) throw bad();
        try {
            int n = version==0
                ? db.update("insert into expense_categories(organization_id,id,name,active,version) values(?,?,?,?,1)",org,id,name,true)
                : db.update("update expense_categories set name=?,active=?,version=version+1 where organization_id=? and id=? and version=?",
                    name,input.active(),org,id,version);
            if (n!=1) throw conflict();
        } catch (DuplicateKeyException e) { throw conflict(); }
        return db.queryForMap("select id,name,active,version from expense_categories where organization_id=? and id=?",org,id);
    }

    @GetMapping
    public List<Map<String,Object>> list(Principal user, @PathVariable UUID org,
            @RequestParam(defaultValue="false") boolean archived, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="") String q, @RequestParam(required=false) UUID categoryId,
            @RequestParam(required=false) Integer year) {
        access.require(user, org, false);
        if (page<0 || page>10000) throw bad();
        return db.queryForList(query()+MATCHING,matching(org,archived,q,categoryId,year,PAGE_SIZE,page*PAGE_SIZE));
    }

    @GetMapping("/xlsx")
    public ResponseEntity<byte[]> export(Principal user, @PathVariable UUID org,
            @RequestParam(defaultValue="false") boolean archived, @RequestParam(defaultValue="") String q,
            @RequestParam(required=false) UUID categoryId, @RequestParam(required=false) Integer year,
            @RequestParam(defaultValue="sl") String locale) {
        access.require(user,org,false);
        if (!"sl".equals(locale) && !"en".equals(locale)) throw bad();
        var rows=db.query("""
            select e.document_date::text,e.due_date::text,e.supplier_name,e.document_number,c.name,
              e.description,e.gross_amount::text
            from incoming_expenses e join expense_categories c on c.organization_id=e.organization_id and c.id=e.category_id
            """+MATCHING,(rs,n)->new ExpenseWorkbook.Row(rs.getString(1),rs.getString(2),rs.getString(3),
            rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7)),
            matching(org,archived,q,categoryId,year,EXPORT_LIMIT+1,0));
        if(rows.size()>EXPORT_LIMIT) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);
        byte[] bytes=ExpenseWorkbook.write(rows,"sl".equals(locale),archived);
        String filename="mybiz-expenses-"+(archived?"archive":"active")+(year==null?"":"-"+year)+"-"+locale+".xlsx";
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .header("Content-Disposition",ContentDisposition.attachment().filename(filename).build().toString())
            .header("X-Content-Type-Options","nosniff").contentLength(bytes.length).body(bytes);
    }

    private static Object[] matching(UUID org,boolean archived,String q,UUID categoryId,Integer year,int limit,int offset) {
        if (year!=null && (year<1900 || year>9998)) throw bad();
        String term=field(q,100,false);
        LocalDate start=year==null?null:LocalDate.of(year,1,1);
        LocalDate finish=start==null?null:start.plusYears(1);
        return new Object[]{org,archived,categoryId,categoryId,start,start,finish,term,term,term,limit,offset};
    }

    @GetMapping("/{id}")
    public Map<String,Object> get(Principal user, @PathVariable UUID org, @PathVariable UUID id) {
        access.require(user, org, false);
        return detail(org,id);
    }

    @PutMapping("/{id}")
    @Transactional
    public Map<String,Object> save(Principal user, @PathVariable UUID org, @PathVariable UUID id, @RequestBody Expense input) {
        access.require(user, org, true);
        int version=version(input.version());
        LocalDate date=input.documentDate(), due=input.dueDate();
        BigDecimal amount=input.grossAmount();
        if (input.supplierId()==null || input.categoryId()==null || !validDate(date)
            || (due!=null && (!validDate(due)||due.isBefore(date))) || !"EUR".equals(input.currency())
            || amount==null || amount.signum()<=0 || amount.scale()>2 || amount.precision()-(long)amount.scale()>22) throw bad();
        String number=field(input.documentNumber(),100,false), description=field(input.description(),200,true);
        String note=field(input.note(),1000,false);
        Current current=lock(org,id);
        if ((current==null && version!=0) || (current!=null && (current.archived()||current.version()!=version))) throw conflict();
        String supplier;
        if (current!=null && current.supplier().equals(input.supplierId())) {
            supplier=current.supplierName(); // Preserve the label captured on this document.
        } else {
            var names=db.queryForList("""
                select name from business_partners where organization_id=? and id=? and active
                and kind in ('SUPPLIER','BOTH') for share
                """,String.class,org,input.supplierId());
            if (names.isEmpty()) throw bad();
            supplier=names.getFirst();
        }
        if (current==null || !current.category().equals(input.categoryId())) {
            if (db.queryForList("select active from expense_categories where organization_id=? and id=? and active for share",
                    Boolean.class,org,input.categoryId()).isEmpty()) throw bad();
        }
        UUID actor=actor(user);
        try {
            if (current==null) {
                db.update("""
                    insert into incoming_expenses(organization_id,id,supplier_id,supplier_name,category_id,document_number,
                      description,document_date,due_date,gross_amount,currency,note,version,created_by,updated_by)
                    values(?,?,?,?,?,?,?,?,?,?,'EUR',?,1,?,?)
                    """,org,id,input.supplierId(),supplier,input.categoryId(),number,description,date,due,amount,note,actor,actor);
            } else {
                db.update("""
                    update incoming_expenses set supplier_id=?,supplier_name=?,category_id=?,document_number=?,description=?,
                      document_date=?,due_date=?,gross_amount=?,note=?,version=version+1,updated_at=now(),updated_by=?
                    where organization_id=? and id=?
                    """,input.supplierId(),supplier,input.categoryId(),number,description,date,due,amount,note,actor,org,id);
            }
        } catch (DuplicateKeyException e) { throw conflict(); }
        return detail(org,id);
    }

    @PutMapping("/{id}/archive")
    @Transactional
    public Map<String,Object> archive(Principal user, @PathVariable UUID org, @PathVariable UUID id, @RequestBody Archive input) {
        access.require(user, org, true);
        int version=version(input.version());
        Current row=lock(org,id);
        if (row==null) throw missing();
        if (row.archived()) return detail(org,id);
        if (row.version()!=version) throw conflict();
        UUID actor=actor(user);
        db.update("""
            update incoming_expenses set archived_at=now(),archived_by=?,updated_at=now(),updated_by=?,version=version+1
            where organization_id=? and id=?
            """,actor,actor,org,id);
        return detail(org,id);
    }

    @PutMapping(value="/{expense}/attachments/{id}",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Transactional
    public Map<String,Object> upload(Principal user, @PathVariable UUID org, @PathVariable UUID expense,
            @PathVariable UUID id, @RequestParam String name, HttpServletRequest request) throws IOException {
        access.require(user, org, true);
        if (request.getContentLengthLong()>MAX_BYTES) throw tooLarge();
        byte[] bytes=request.getInputStream().readNBytes(MAX_BYTES+1);
        if (bytes.length>MAX_BYTES) throw tooLarge();
        String type=signature(bytes);
        String filename=safeFilename(name,type);
        String digest=sha256(bytes);
        Current row=lock(org,expense);
        if (row==null) throw missing();
        var existing=db.queryForList(attachmentQuery()+" and id=?",org,expense,id);
        if (!existing.isEmpty()) {
            var stored=existing.getFirst();
            if (!filename.equals(stored.get("file_name")) || !digest.equals(stored.get("sha256"))) throw conflict();
            return stored;
        }
        if (row.archived()) throw conflict();
        if (db.queryForObject("select count(*) from expense_attachments where organization_id=? and expense_id=?",Long.class,
                org,expense)>=10) throw conflict();
        db.update("""
            insert into expense_attachments(organization_id,expense_id,id,file_name,media_type,sha256,payload,recorded_by)
            values(?,?,?,?,?,?,?,?)
            """,org,expense,id,filename,type,digest,bytes,actor(user));
        return db.queryForMap(attachmentQuery()+" and id=?",org,expense,id);
    }

    @GetMapping("/{expense}/attachments/{id}")
    public ResponseEntity<byte[]> download(Principal user, @PathVariable UUID org, @PathVariable UUID expense,
            @PathVariable UUID id) {
        access.require(user, org, false);
        var rows=db.query("""
            select file_name,media_type,sha256,payload from expense_attachments
            where organization_id=? and expense_id=? and id=?
            """,(rs,n)->new Attachment(rs.getString(1),rs.getString(2),rs.getString(3),rs.getBytes(4)),org,expense,id);
        if (rows.isEmpty()) throw missing();
        Attachment file=rows.getFirst();
        if (!sha256(file.payload()).equals(file.hash())) throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
        // Untrusted user content is never rendered inline.
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.mediaType())).cacheControl(CacheControl.noStore())
            .header("Content-Disposition",ContentDisposition.attachment().filename(file.fileName()).build().toString())
            .header("X-Content-Type-Options","nosniff")
            .contentLength(file.payload().length).body(file.payload());
    }

    private Map<String,Object> detail(UUID org, UUID id) {
        var rows=db.queryForList(query()+" where e.organization_id=? and e.id=?",org,id);
        if (rows.isEmpty()) throw missing();
        var row=rows.getFirst();
        row.put("attachments",db.queryForList(attachmentQuery()+" order by recorded_at,id",org,id));
        return row;
    }

    private Current lock(UUID org, UUID id) {
        var rows=db.query("""
            select version,supplier_id,supplier_name,category_id,archived_at is not null
            from incoming_expenses where organization_id=? and id=? for update
            """,(rs,n)->new Current(rs.getInt(1),rs.getObject(2,UUID.class),rs.getString(3),rs.getObject(4,UUID.class),rs.getBoolean(5)),org,id);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private UUID actor(Principal user) {
        return db.queryForObject("select id from users where username=?",UUID.class,user.getName());
    }

    private static String query() {
        return """
            select e.id,e.supplier_id,e.supplier_name,e.category_id,c.name as category_name,e.document_number,e.description,
              e.document_date::text,e.due_date::text,e.gross_amount::text,e.currency,e.note,e.version,
              e.archived_at is not null as archived
            from incoming_expenses e join expense_categories c on c.organization_id=e.organization_id and c.id=e.category_id
            """;
    }

    private static String attachmentQuery() {
        return """
            select id,file_name,media_type,sha256,octet_length(payload) as size
            from expense_attachments where organization_id=? and expense_id=?
            """;
    }

    private static int version(Integer n) {
        if (n==null || n<0 || n>=Integer.MAX_VALUE) throw bad();
        return n;
    }

    private static boolean validDate(LocalDate day) {
        return day!=null && day.getYear()>=1900 && day.getYear()<=9998;
    }

    private static String field(String val,int max,boolean required) {
        String s=val==null?"":val.strip();
        if (s.length()>max || (required&&s.isBlank()) || s.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t')) throw bad();
        return s;
    }

    private static String signature(byte[] bytes) {
        if (starts(bytes,0x25,0x50,0x44,0x46,0x2d)) return "application/pdf";
        if (starts(bytes,0xff,0xd8,0xff)) return "image/jpeg";
        if (starts(bytes,0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a)) return "image/png";
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    private static boolean starts(byte[] bytes,int... magic) {
        if (bytes.length<=magic.length) return false;
        for (int i=0;i<magic.length;i++) if (Byte.toUnsignedInt(bytes[i])!=magic[i]) return false;
        return true;
    }

    private static String safeFilename(String name,String mime) {
        if (name.length()>200) throw bad();
        String ext=switch (mime) { case "application/pdf" -> ".pdf"; case "image/png" -> ".png"; default -> ".jpg"; };
        String base=name.substring(Math.max(name.lastIndexOf('/'),name.lastIndexOf((char)92))+1);
        int dot=base.lastIndexOf('.');
        if (dot>0) base=base.substring(0,dot);
        base=base.replaceAll("[^A-Za-z0-9_-]+","_").replaceAll("^_+|_+$","");
        if (base.isBlank()) base="attachment";
        return base.substring(0,Math.min(base.length(),100))+ext;
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static ResponseStatusException bad() { return new ResponseStatusException(HttpStatus.BAD_REQUEST); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
    private static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT); }
    private static ResponseStatusException tooLarge() { return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE); }
}
