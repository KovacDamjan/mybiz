package si.mybiz.reports;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/organizations/{org}/reports/annual/targets/{year}")
public class AnnualInvoiceTargetController {
    private static final Pattern MONEY=Pattern.compile("[0-9]{1,12}(\\.[0-9]{1,2})?");
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public AnnualInvoiceTargetController(JdbcTemplate db,OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    public record Target(int year,int revision,String amount) {}
    private static final RowMapper<Target> TARGET=(rs,rowNum)->{
        var amount=rs.getBigDecimal("target_amount");
        return new Target(rs.getInt("target_year"),rs.getInt("revision"),
                amount==null?null:amount.toPlainString());
    };

    @GetMapping
    public ResponseEntity<Target> read(Principal user,@PathVariable UUID org,@PathVariable int year) {
        access.require(user,org,false);
        checkYear(year);
        var rows=db.query("""
            select target_year,revision,target_amount from annual_invoice_targets
            where organization_id=? and target_year=?
            """,TARGET,org,year);
        return noStore(rows.isEmpty()?new Target(year,0,null):rows.getFirst());
    }

    @PutMapping
    public ResponseEntity<Target> save(Principal user,@PathVariable UUID org,@PathVariable int year,
            @RequestBody JsonNode body) {
        access.require(user,org,true);
        checkYear(year);
        if(!body.isObject()||body.size()!=2)throw bad();
        var version=body.get("expectedRevision");
        var amount=body.get("amount");
        if(version==null||!version.isInt()||amount==null)throw bad();
        int expected=version.intValue();
        if(expected<0||expected==Integer.MAX_VALUE||(!amount.isNull()&&!amount.isTextual()))throw bad();
        var value=amount.isNull()?null:decimal(amount.asText());
        // Clearing preserves the revision. A stale first save cannot replace a target
        // or silently resurrect one once cleared.
        if(expected==0&&value==null)throw bad();
        var rows=expected==0?db.query("""
            insert into annual_invoice_targets(organization_id,target_year,revision,target_amount,updated_by)
            values (?,?,1,?,(select id from users where username=?))
            on conflict (organization_id,target_year) do nothing
            returning target_year,revision,target_amount
            """,TARGET,org,year,value,user.getName()):db.query("""
            update annual_invoice_targets set revision=revision+1,target_amount=?,updated_at=now(),
                updated_by=(select id from users where username=?)
            where organization_id=? and target_year=? and revision=?
            returning target_year,revision,target_amount
            """,TARGET,value,user.getName(),org,year,expected);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT);
        return noStore(rows.getFirst());
    }

    private static BigDecimal decimal(String raw) {
        if(!MONEY.matcher(raw).matches())throw bad();
        return new BigDecimal(raw).setScale(2);
    }

    private static void checkYear(int year) {
        if(year<1900||year>9998)throw bad();
    }

    private static ResponseEntity<Target> noStore(Target value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }

    private static ResponseStatusException bad() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
}
