package si.mybiz.identity;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OwnerBootstrap implements ApplicationRunner {
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final String username, password, organization;
    public OwnerBootstrap(JdbcTemplate db, PasswordEncoder encoder,
        @Value("${MYBIZ_OWNER_USERNAME:}") String username,
        @Value("${MYBIZ_OWNER_PASSWORD:}") String password,
        @Value("${MYBIZ_ORGANIZATION_NAME:}") String organization) {
        this.db=db; this.encoder=encoder; this.username=username; this.password=password; this.organization=organization;
    }
    @Override @Transactional
    public void run(ApplicationArguments args) {
        if (username.isBlank() && password.isBlank() && organization.isBlank()) return;
        db.execute("LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE");
        if (db.queryForObject("select count(*) from users", Long.class) != 0L) return;
        if (!username.matches("[a-zA-Z0-9._@-]{3,100}") || password.length()<16 ||
            password.getBytes(StandardCharsets.UTF_8).length>72 || organization.isBlank() || organization.length()>255)
            throw new IllegalStateException("Invalid initial owner configuration");
        UUID user=UUID.randomUUID(), org=UUID.randomUUID();
        db.update("insert into organizations(id,legal_name) values (?,?)",org,organization.trim());
        db.update("insert into users(id,username,password_hash) values (?,?,?)",user,username,encoder.encode(password));
        db.update("insert into memberships(user_id,organization_id,role) values (?,?,'OWNER')",user,org);
    }
}
