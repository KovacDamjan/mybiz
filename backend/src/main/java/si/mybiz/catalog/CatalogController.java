package si.mybiz.catalog;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}")
public class CatalogController {
 private final JdbcTemplate db;
 private final OrganizationAccess access;
 public CatalogController(JdbcTemplate db,OrganizationAccess access){this.db=db;this.access=access;}
 record Company(String legalName,String address,String postalCode,String city,String taxNumber,String registrationNumber,String iban){}
 record Category(String name,boolean active){}
 record Unit(String name,String symbol,boolean active){}
 record Product(String code,String name,String description,UUID categoryId,UUID unitId,BigDecimal price,BigDecimal discount,boolean active,si.mybiz.invoices.InvoiceVatRates.Code vatRateCode){}
 private String value(String s,int max,boolean required){
  if(s==null)s="";s=s.trim();
  if(s.length()>max || (required&&s.isBlank()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid field");
  return s;
 }
 private void found(int count){if(count!=1)throw new ResponseStatusException(HttpStatus.NOT_FOUND);}
 private static final String COMPANY_FINGERPRINT="""
  encode(sha256(convert_to(jsonb_build_array(id,legal_name,address,postal_code,city,tax_number,registration_number,iban)::text,'UTF8')),'hex')
  """;
 @GetMapping public ResponseEntity<Map<String,Object>> company(Principal p,@PathVariable UUID org){
  access.require(p,org,false);
  var data=db.queryForMap("select id,legal_name,address,postal_code,city,tax_number,registration_number,iban,"
    +COMPANY_FINGERPRINT+" as profile_fingerprint from organizations where id=?",org);
  var fingerprint=(String)data.remove("profile_fingerprint");
  return ResponseEntity.ok().eTag(fingerprint).cacheControl(CacheControl.noStore()).body(data);
 }
 @PutMapping public void company(Principal p,@PathVariable UUID org,@RequestBody Company c,
      @RequestHeader(name="If-Match",required=false) String ifMatch){
  access.require(p,org,true);
  String expected="";
  if(ifMatch!=null){
   if(!ifMatch.matches("\"[0-9a-f]{64}\""))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid organization profile revision");
   expected=ifMatch.substring(1,65);
  }
  int changed=db.update("update organizations set legal_name=?,address=?,postal_code=?,city=?,tax_number=?,registration_number=?,iban=? "
      +"where id=? and (?='' or "+COMPANY_FINGERPRINT+"=?)",
    value(c.legalName(),255,true),value(c.address(),255,false),value(c.postalCode(),20,false),value(c.city(),100,false),
    value(c.taxNumber(),30,false),value(c.registrationNumber(),30,false),value(c.iban(),34,false),org,expected,expected);
  if(ifMatch!=null&&changed!=1)throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED,"Organization profile changed");
  found(changed);
 }
 @GetMapping("/categories") public List<Map<String,Object>> categories(Principal p,@PathVariable UUID org){
  access.require(p,org,false);return db.queryForList("select id,name,active from service_categories where organization_id=? order by name",org);
 }
 @PutMapping("/categories/{id}") public void category(Principal p,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Category c){
  access.require(p,org,true);found(db.update("insert into service_categories(id,organization_id,name,active) values(?,?,?,?) on conflict(id) do update set name=excluded.name,active=excluded.active where service_categories.organization_id=excluded.organization_id",id,org,value(c.name(),120,true),c.active()));
 }
 @GetMapping("/units") public List<Map<String,Object>> units(Principal p,@PathVariable UUID org){
  access.require(p,org,false);return db.queryForList("select id,name,symbol,active from units where organization_id=? order by name",org);
 }
 @PutMapping("/units/{id}") public void unit(Principal p,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Unit u){
  access.require(p,org,true);found(db.update("insert into units(id,organization_id,name,symbol,active) values(?,?,?,?,?) on conflict(id) do update set name=excluded.name,symbol=excluded.symbol,active=excluded.active where units.organization_id=excluded.organization_id",id,org,value(u.name(),80,true),value(u.symbol(),20,true),u.active()));
 }
 @GetMapping("/products") public List<Map<String,Object>> products(Principal p,@PathVariable UUID org){
  access.require(p,org,false);return db.queryForList("select id,code,name,description,category_id,unit_id,price,discount,price::text as price_text,discount::text as discount_text,active,vat_rate_code from products where organization_id=? order by code",org);
 }
 @PutMapping("/products/{id}") @Transactional public void product(Principal p,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Product s){
  storeProduct(p,org,id,s,false);
 }
 // The guided form may request a standard service unit, in the same transaction as the product.
 @PutMapping("/products/{id}/service") @Transactional public void service(Principal p,@PathVariable UUID org,@PathVariable UUID id,@RequestBody Product s){
  storeProduct(p,org,id,s,true);
 }
 private void storeProduct(Principal p,UUID org,UUID id,Product s,boolean defaultAllowed){
  access.require(p,org,true);
  if((s.unitId()==null&&!defaultAllowed)||s.price()==null||s.discount()==null||s.price().signum()<0||s.price().scale()>4||s.price().precision()-s.price().scale()>12||s.discount().signum()<0||s.discount().compareTo(BigDecimal.valueOf(100))>0||s.discount().scale()>2)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid price or discount");
  db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
  UUID unit=s.unitId()!=null?s.unitId():standardServiceUnit(org);
  var old=db.queryForList("select price from products where id=? and organization_id=?",BigDecimal.class,id,org);
  found(db.update("insert into products(id,organization_id,code,name,description,category_id,unit_id,price,discount,active,vat_rate_code) values(?,?,?,?,?,?,?,?,?,?,?) on conflict(id) do update set code=excluded.code,name=excluded.name,description=excluded.description,category_id=excluded.category_id,unit_id=excluded.unit_id,price=excluded.price,discount=excluded.discount,active=excluded.active,vat_rate_code=excluded.vat_rate_code where products.organization_id=excluded.organization_id",id,org,value(s.code(),40,true),value(s.name(),200,true),value(s.description(),10000,false),s.categoryId(),unit,s.price(),s.discount(),s.active(),s.vatRateCode()==null?null:s.vatRateCode().name()));
  if(old.isEmpty()||old.getFirst().compareTo(s.price())!=0)db.update("insert into price_history(id,organization_id,product_id,price) values(?,?,?,?)",UUID.randomUUID(),org,id,s.price());
 }
 private UUID standardServiceUnit(UUID org){
  for(String symbol:List.of("stor.","storitev","mybiz-stor.")){
   var prior=db.queryForList("select id,active from units where organization_id=? and symbol=?",org,symbol);
   if(prior.isEmpty()){
    var proposed=UUID.randomUUID();
    var inserted=db.queryForList("insert into units(id,organization_id,name,symbol,active) values(?,?,?,?,true) on conflict do nothing returning id",UUID.class,proposed,org,"Storitev",symbol);
    if(!inserted.isEmpty())return inserted.getFirst();
    prior=db.queryForList("select id,active from units where organization_id=? and symbol=?",org,symbol);
   }
   if(!prior.isEmpty()&&Boolean.TRUE.equals(prior.getFirst().get("active")))return (UUID)prior.getFirst().get("id");
  }
  throw new ResponseStatusException(HttpStatus.CONFLICT,"Choose an active service unit");
 }
 @GetMapping("/products/{id}/prices") public List<Map<String,Object>> prices(Principal p,@PathVariable UUID org,@PathVariable UUID id){
  access.require(p,org,false);return db.queryForList("select price,changed_at from price_history where organization_id=? and product_id=? order by changed_at desc",org,id);
 }
 record PriceChange(UUID id,String price,String changedAt){}
 record PricePage(List<PriceChange> rows,UUID nextBefore){}
 @GetMapping("/products/{id}/price-history")
 @Transactional(readOnly=true)
 public ResponseEntity<PricePage> priceHistory(Principal p,@PathVariable UUID org,@PathVariable UUID id,
       @RequestParam(required=false) UUID before){
  access.require(p,org,false);
  found(db.queryForObject("select count(*)::int from products where organization_id=? and id=?",Integer.class,org,id));
  OffsetDateTime cutoff=null;
  if(before!=null){
   var match=db.queryForList("select changed_at from price_history where organization_id=? and product_id=? and id=?",
       OffsetDateTime.class,org,id,before);
   if(match.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
   cutoff=match.getFirst();
  }
  var rows=db.query("""
      select id,price::text,changed_at from price_history where organization_id=? and product_id=?
      and (?::uuid is null or (changed_at,id)<(?::timestamptz,?::uuid))
      order by changed_at desc,id desc limit 21
      """,(r,n)->new PriceChange(r.getObject(1,UUID.class),r.getString(2),
          r.getObject(3,OffsetDateTime.class).toString()),org,id,before,cutoff,before);
  var visible=rows.subList(0,Math.min(rows.size(),20));
  return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
      new PricePage(visible,rows.size()>20?visible.getLast().id():null));
 }
 @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
 @ResponseStatus(HttpStatus.CONFLICT) public Map<String,String> conflict(){return Map.of("code","CATALOG_CONSTRAINT");}
}
