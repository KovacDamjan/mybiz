package si.mybiz.tax;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/tax/filing-archive/{year}")
public class TaxFilingArchiveController {
    private static final int LIMIT=8*1024*1024;
    private static final ZoneId LJUBLJANA=ZoneId.of("Europe/Ljubljana");
    private static final String HEAD="""
        select a.id,a.kind,a.edp_reference,a.filed_on::text,a.review_revision,a.prior_id,a.note,
               v.reason as invalid_reason,v.recorded_at::text as invalidated_at,p.edp_reference as prior_reference
        from tax_filing_archive a left join tax_filing_archive_invalidations v
          on (v.organization_id,v.tax_year,v.filing_id)=(a.organization_id,a.tax_year,a.id)
        left join tax_filing_archive p on (p.organization_id,p.tax_year,p.id)=(a.organization_id,a.tax_year,a.prior_id)
        where a.organization_id=? and a.tax_year=?
        """;
    private static final String FILES="""
        select slot,file_name,format,sha256,octet_length(payload) as size
        from tax_filing_archive_files where organization_id=? and tax_year=? and filing_id=?
        """;
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public TaxFilingArchiveController(JdbcTemplate db,OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    public enum Kind { ORIGINAL,CORRECTION }
    public enum Slot { RETURN_COPY,RECEIPT }
    private enum Format { PDF,XML }
    public record RecordInput(Kind kind,String edpReference,LocalDate filedOn,Integer reviewRevision,UUID priorId,String note) {}
    public record Invalidation(String reason) {}
    public record Page(List<Map<String,Object>> rows,boolean hasNext) {}
    private record FileBytes(String fileName,String hash,byte[] bytes) {}

    @GetMapping
    public ResponseEntity<Page> list(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);year(year);
        if(page<0||page>10000)throw bad();
        String term=field(q,65,false).toUpperCase(Locale.ROOT);
        var rows=db.queryForList(HEAD+" and strpos(a.edp_reference,?)>0 order by a.filed_on desc,a.recorded_at desc,a.id limit 21 offset ?",
            org,year,term,page*20);
        return noCache(new Page(rows.subList(0,Math.min(rows.size(),20)),rows.size()>20));
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> get(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID id) {
        access.require(user,org,false);year(year);
        return noCache(detail(org,year,id));
    }

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<Map<String,Object>> record(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID id,
            @RequestBody RecordInput input) {
        access.require(user,org,true);year(year);
        String ref=field(input.edpReference(),65,true).toUpperCase(Locale.ROOT);
        String note=field(input.note(),400,false);
        LocalDate date=input.filedOn();
        if(input.kind()==null||!ref.matches("EDP-[A-Z0-9]+(-[A-Z0-9]+)*")||ref.length()>65||date==null||date.getYear()<year
            ||date.isAfter(LocalDate.now(LJUBLJANA))||id.equals(input.priorId())||(input.priorId()!=null&&input.kind()!=Kind.CORRECTION)
            ||(input.reviewRevision()!=null&&input.reviewRevision()<1))throw bad();
        // Serialize ref checks without making voided erroneous entries reusable as the same record.
        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
        var previous=db.queryForList(HEAD+" and a.id=?",org,year,id);
        if(!previous.isEmpty()){
            var old=previous.getFirst();
            if(!ref.equals(old.get("edp_reference"))||!input.kind().name().equals(old.get("kind"))||!date.toString().equals(old.get("filed_on"))
                ||!note.equals(old.get("note"))||!Objects.equals(input.priorId(),old.get("prior_id"))
                ||!Objects.equals(input.reviewRevision(),old.get("review_revision")))throw conflict();
            return noCache(detail(org,year,id));
        }
        if(input.reviewRevision()!=null&&db.queryForList("""
            select revision from annual_tax_review_revisions where organization_id=? and tax_year=? and revision=?
            """,Integer.class,org,year,input.reviewRevision()).isEmpty())throw bad();
        if(input.priorId()!=null){
            var dates=db.queryForList("select filed_on from tax_filing_archive where organization_id=? and tax_year=? and id=? for update",
                LocalDate.class,org,year,input.priorId());
            if(dates.isEmpty()||date.isBefore(dates.getFirst())||invalidated(org,year,input.priorId())!=null)throw bad();
        }
        // A mistaken local entry may be invalidated and replaced with the correct details.
        var duplicates=db.queryForList(HEAD+" and a.edp_reference=? and v.filing_id is null for update of a",org,year,ref);
        if(!duplicates.isEmpty())throw conflict();
        db.update("""
            insert into tax_filing_archive(organization_id,tax_year,id,kind,edp_reference,filed_on,review_revision,prior_id,note,recorded_by)
            values(?,?,?,?,?,?,?,?,?,?)
            """,org,year,id,input.kind().name(),ref,date,input.reviewRevision(),input.priorId(),note,actor(user));
        return noCache(detail(org,year,id));
    }

    @PutMapping("/{id}/invalidate")
    @Transactional
    public ResponseEntity<Map<String,Object>> invalidate(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID id,
            @RequestBody Invalidation request) {
        access.require(user,org,true);year(year);
        String reason=field(request.reason(),400,true);
        lock(org,year,id);
        String existing=invalidated(org,year,id);
        if(existing!=null){
            if(!existing.equals(reason))throw conflict();
            return noCache(detail(org,year,id));
        }
        db.update("""
            insert into tax_filing_archive_invalidations(organization_id,tax_year,filing_id,reason,recorded_by)
            values(?,?,?,?,?)
            """,org,year,id,reason,actor(user));
        return noCache(detail(org,year,id));
    }

    @PutMapping(value="/{id}/files/{slot}",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Transactional
    public ResponseEntity<Map<String,Object>> include(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID id,
            @PathVariable Slot slot,@RequestParam String name,HttpServletRequest request) throws IOException {
        access.require(user,org,true);year(year);
        if(request.getContentLengthLong()>LIMIT)throw tooLarge();
        byte[] bytes=request.getInputStream().readNBytes(LIMIT+1);
        if(bytes.length>LIMIT)throw tooLarge();
        Format format=format(name,bytes);
        if(slot==Slot.RECEIPT&&format!=Format.XML)throw unsupported();
        String filename=safeFilename(name,format),digest=hash(bytes);
        lock(org,year,id);
        var rows=db.queryForList(FILES+" and slot=?",org,year,id,slot.name());
        if(!rows.isEmpty()){
            var old=rows.getFirst();
            if(!filename.equals(old.get("file_name"))||!digest.equals(old.get("sha256")))throw conflict();
            return noCache(detail(org,year,id));
        }
        if(invalidated(org,year,id)!=null)throw conflict();
        db.update("""
            insert into tax_filing_archive_files(organization_id,tax_year,filing_id,slot,file_name,format,sha256,payload,recorded_by)
            values(?,?,?,?,?,?,?,?,?)
            """,org,year,id,slot.name(),filename,format.name(),digest,bytes,actor(user));
        return noCache(detail(org,year,id));
    }

    @GetMapping("/{id}/files/{slot}")
    public ResponseEntity<byte[]> download(Principal user,@PathVariable UUID org,@PathVariable int year,@PathVariable UUID id,
            @PathVariable Slot slot) {
        access.require(user,org,false);year(year);
        var rows=db.query("""
            select file_name,sha256,payload from tax_filing_archive_files
            where organization_id=? and tax_year=? and filing_id=? and slot=?
            """,(rs,n)->new FileBytes(rs.getString(1),rs.getString(2),rs.getBytes(3)),org,year,id,slot.name());
        if(rows.isEmpty())throw missing();
        var file=rows.getFirst();
        if(!file.hash().equals(hash(file.bytes())))throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
        // Keep the original file bytes opaque. In particular no XML parse,
        // entity resolution, transformation, inline render or signature verdict.
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(file.bytes().length)
            .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff")
            .header("Content-Security-Policy","sandbox; default-src 'none'")
            .header("Content-Disposition",ContentDisposition.attachment().filename(file.fileName()).build().toString()).body(file.bytes());
    }

    private Map<String,Object> detail(UUID org,int year,UUID id){
        var rows=db.queryForList(HEAD+" and a.id=?",org,year,id);
        if(rows.isEmpty())throw missing();
        var result=rows.getFirst();
        result.put("files",db.queryForList(FILES+" order by slot",org,year,id));
        return result;
    }

    private void lock(UUID org,int year,UUID id){
        if(db.queryForList("select id from tax_filing_archive where organization_id=? and tax_year=? and id=? for update",
                UUID.class,org,year,id).isEmpty())throw missing();
    }

    private String invalidated(UUID org,int year,UUID id){
        var rows=db.queryForList("select reason from tax_filing_archive_invalidations where organization_id=? and tax_year=? and filing_id=?",
            String.class,org,year,id);
        return rows.isEmpty()?null:rows.getFirst();
    }

    private UUID actor(Principal user){return db.queryForObject("select id from users where username=?",UUID.class,user.getName());}

    private static Format format(String name,byte[] file){
        if(name==null||name.length()>200)throw bad();
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".pdf")&&starts(file,0x25,0x50,0x44,0x46,0x2d))return Format.PDF;
        if(!lower.endsWith(".xml"))throw unsupported();
        // Detect a plausible XML file header only. UTF-8 and BOM-marked
        // UTF-16 are stored verbatim, not decoded into a document object.
        int pos=starts(file,0xef,0xbb,0xbf)?3:0;
        if(starts(file,0xff,0xfe)||starts(file,0xfe,0xff)){
            boolean little=Byte.toUnsignedInt(file[0])==0xff;
            for(int i=2;i+1<file.length&&i<514;i+=2){
                int first=Byte.toUnsignedInt(file[i]),second=Byte.toUnsignedInt(file[i+1]);
                int word=little?(second<<8)+first:(first<<8)+second;
                if(!space(word)){
                    if(word=='<'&&i+3<file.length)return Format.XML;
                    throw unsupported();
                }
            }
        }else{
            for(int i=pos;i<file.length&&i<256;i++){
                int c=Byte.toUnsignedInt(file[i]);
                if(!space(c)){
                    // An unmarked UTF-16LE '<' also begins with 0x3c, but the
                    // following zero byte cannot belong to a UTF-8 XML opener.
                    if(c=='<'&&i+1<file.length&&file[i+1]!=0)return Format.XML;
                    throw unsupported();
                }
            }
        }
        throw unsupported();
    }

    private static boolean starts(byte[] bytes,int... magic){
        if(bytes.length<=magic.length)return false;
        for(int i=0;i<magic.length;i++)if(Byte.toUnsignedInt(bytes[i])!=magic[i])return false;
        return true;
    }

    private static boolean space(int c){return c==0x20||c==0x09||c==0x0a||c==0x0d;}

    private static String safeFilename(String name,Format f){
        var base=name.substring(Math.max(name.lastIndexOf('/'),name.lastIndexOf((char)92))+1);
        var stem=base.substring(0,Math.max(0,base.lastIndexOf('.'))).replaceAll("[^A-Za-z0-9_-]+","_").replaceAll("^_+|_+$","");
        if(stem.isEmpty())stem="document";
        return stem.substring(0,Math.min(stem.length(),100))+(f==Format.XML?".xml":".pdf");
    }

    private static String hash(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    private static String field(String val,int max,boolean required){
        String s=val==null?"":val.strip();
        if(s.length()>max||(required&&s.isBlank())||s.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))throw bad();
        return s;
    }

    private static void year(int year){if(year<1900||year>9998)throw bad();}
    private static <T> ResponseEntity<T> noCache(T response){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT);}
    private static ResponseStatusException unsupported(){return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);}
    private static ResponseStatusException tooLarge(){return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);}
}
