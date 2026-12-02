package si.mybiz.partners;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/partners")
public class PartnerController {
 private final JdbcTemplate db;
 private final OrganizationAccess access;
 public PartnerController(JdbcTemplate db,OrganizationAccess access){this.db=db;this.access=access;}
 record Partner(String name,String address,String postalCode,String city,String country,String taxNumber,String registrationNumber,String email,String contact,String notes,String kind,Integer paymentDays,BigDecimal discount,boolean active){}
 private String value(String s,int max,boolean required){
  if(s==null)s="";s=s.trim();
  if(s.length()>max || (required&&s.isBlank()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid field");
  return s;
 }
 @GetMapping public List<Map<String,Object>> list(Principal p,@PathVariable UUID org){
  access.require(p,org,false);
  return db.queryForList("select id,name,address,postal_code,city,country,tax_number,registration_number,email,contact,notes,kind,payment_days,discount,active from business_partners where organization_id=? order by name,id",org);
 }
 @PutMapping("/{id}") public void save(Principal p,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Partner v){
  access.require(p,org,true);
  if(v.kind()==null||!Set.of("CUSTOMER","SUPPLIER","BOTH").contains(v.kind())||v.paymentDays()==null||v.paymentDays()<0||v.paymentDays()>365||v.discount()==null||v.discount().scale()>2||v.discount().signum()<0||v.discount().compareTo(BigDecimal.valueOf(100))>0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid partner terms");
  String country=value(v.country(),2,true).toUpperCase(Locale.ROOT);
  if(!Set.of(Locale.getISOCountries()).contains(country))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid country");
  int n=db.update("""
   insert into business_partners(id,organization_id,name,address,postal_code,city,country,tax_number,registration_number,email,contact,notes,kind,payment_days,discount,active)
   values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
   on conflict(id) do update set name=excluded.name,address=excluded.address,postal_code=excluded.postal_code,city=excluded.city,country=excluded.country,tax_number=excluded.tax_number,registration_number=excluded.registration_number,email=excluded.email,contact=excluded.contact,notes=excluded.notes,kind=excluded.kind,payment_days=excluded.payment_days,discount=excluded.discount,active=excluded.active where business_partners.organization_id=excluded.organization_id
   """,id,org,value(v.name(),255,true),value(v.address(),255,false),value(v.postalCode(),20,false),value(v.city(),100,false),country,value(v.taxNumber(),30,false),value(v.registrationNumber(),30,false),value(v.email(),254,false),value(v.contact(),150,false),value(v.notes(),10000,false),v.kind(),v.paymentDays(),v.discount(),v.active());
  if(n!=1)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
 }
}
