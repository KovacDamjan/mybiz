package si.mybiz.branding;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/document-logo")
public class DocumentBrandingController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public DocumentBrandingController(JdbcTemplate db,OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    @GetMapping
    public ResponseEntity<byte[]> get(Principal user,@PathVariable UUID org) {
        access.require(user,org,false);
        var logos=db.query("""
            select l.png from organizations o join document_logos l
              on l.organization_id=o.id and l.digest=o.document_logo_digest where o.id=?
            """,(rs,row)->rs.getBytes(1),org);
        if(logos.isEmpty())return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
            .header("X-Content-Type-Options","nosniff").body(logos.getFirst());
    }

    @PutMapping(consumes={"image/png","image/jpeg"})
    @Transactional
    public ResponseEntity<Void> put(Principal user,@PathVariable UUID org,HttpServletRequest request) throws IOException {
        access.require(user,org,true);
        if(request.getContentLengthLong()>RasterLogo.INPUT_LIMIT)throw tooLarge();
        byte[] raw=request.getInputStream().readNBytes(RasterLogo.INPUT_LIMIT+1);
        if(raw.length>RasterLogo.INPUT_LIMIT)throw tooLarge();
        byte[] png;
        try {
            var type=MediaType.parseMediaType(request.getContentType());
            png=RasterLogo.normalize(raw,type.getType()
                +"/"+type.getSubtype());
        } catch(IOException|RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid PNG or JPEG logo");
        }
        // Coordinate with the organization lock used by official booking.
        db.queryForObject("select id from organizations where id=? for no key update",UUID.class,org);
        String digest=db.queryForObject("select encode(sha256(?),'hex')",String.class,png);
        db.update("insert into document_logos (organization_id,digest,png) values (?,?,?) on conflict do nothing",org,digest,png);
        db.update("update organizations set document_logo_digest=? where id=?",digest,org);
        return done();
    }

    @DeleteMapping
    @Transactional
    public ResponseEntity<Void> remove(Principal user,@PathVariable UUID org) {
        access.require(user,org,true);
        db.update("update organizations set document_logo_digest=null where id=?",org);
        return done();
    }

    private static ResponseEntity<Void> done() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,"Logo exceeds 1 MiB");
    }
}
