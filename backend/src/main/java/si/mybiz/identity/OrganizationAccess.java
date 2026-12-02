package si.mybiz.identity;
import java.security.Principal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Component
public class OrganizationAccess {
 private final JdbcTemplate db;
 public OrganizationAccess(JdbcTemplate db){this.db=db;}
 public void require(Principal user, UUID org, boolean write){
  if(user==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
  var roles=db.queryForList("select m.role from memberships m join users u on u.id=m.user_id where m.organization_id=? and u.username=? and u.enabled=true",String.class,org,user.getName());
  if(roles.isEmpty() || (write && !roles.contains("OWNER")))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
 }
}
