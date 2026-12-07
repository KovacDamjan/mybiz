package si.mybiz.directory;

import java.io.IOException;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/partners")
public class PartnerDirectoryController {
 private final PartnerDirectory directory;
 private final OrganizationAccess access;
 public PartnerDirectoryController(PartnerDirectory directory,OrganizationAccess access) {
  this.directory=directory; this.access=access;
 }
 // POST avoids passing a sole trader's tax number in the reverse proxy URL.
 @PostMapping("/lookup")
 public ResponseEntity<PartnerDirectory.Match> lookup(Principal p,@PathVariable UUID org,@RequestBody Lookup request) {
  access.require(p,org,true);
  String tax=PartnerDirectory.normalize(request.taxNumber())
   .orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST));
  try {
   return directory.find(tax)
    .map(match->ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(match))
    .orElseGet(()->ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build());
  } catch(IOException ex) {
   throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Directory unavailable");
  }
 }
 public record Lookup(String taxNumber) {}
}
