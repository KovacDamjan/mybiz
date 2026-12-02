package si.mybiz.identity;

import java.security.Principal;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IdentityController {
    private final JdbcTemplate db;
    public IdentityController(JdbcTemplate db) { this.db=db; }
    @GetMapping("/api/v1/auth/csrf")
    public Map<String,String> csrf(CsrfToken token) {
        return Map.of("token",token.getToken(),"headerName",token.getHeaderName());
    }
    @GetMapping("/api/v1/auth/me")
    public Map<String,Object> me(Principal principal) {
        return Map.of("username",principal.getName(),"organizations",
            db.queryForList("select o.id,o.legal_name,m.role from memberships m join organizations o on o.id=m.organization_id join users u on u.id=m.user_id where u.username=? and u.enabled=true order by o.legal_name",principal.getName()));
    }
}
