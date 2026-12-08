package si.mybiz.catalog;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.dao.DataIntegrityViolationException;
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
import si.mybiz.invoices.InvoiceVatRates.Code;

@RestController
@RequestMapping("/api/v1/organizations/{org}/catalog-csv")
public class CatalogCsvController {
    private static final MediaType CSV=new MediaType("text","csv",StandardCharsets.UTF_8);
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final byte[] previewKey=new SecureRandom().generateSeed(32);

    public CatalogCsvController(JdbcTemplate db,OrganizationAccess access){this.db=db;this.access=access;}

    public record Row(int row,String code,String name,String description,String category,String unit,String price,String discount,boolean active,Code vatRateCode) {}
    public record Issue(int row,String code) {}
    public record Preview(List<Row> rows,List<Issue> issues,String token) {}
    private record Product(Row row,UUID unit,UUID category) {}

    @GetMapping(value="/template",produces="text/csv")
    public ResponseEntity<byte[]> template(Principal user,@PathVariable UUID org){
        access.require(user,org,false);
        return csv("mybiz-catalog-template.csv",header());
    }

    @GetMapping(produces="text/csv")
    public ResponseEntity<byte[]> download(Principal user,@PathVariable UUID org){
        access.require(user,org,false);
        var rows=db.query("""
            select p.code,p.name,p.description,coalesce(c.name,''),u.symbol,p.price::text,p.discount::text,p.active::text,coalesce(p.vat_rate_code,'')
            from products p join units u on u.organization_id=p.organization_id and u.id=p.unit_id
            left join service_categories c on c.organization_id=p.organization_id and c.id=p.category_id
            where p.organization_id=? order by p.code limit ?
            """,(rs,n)->List.of(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getString(9)),org,CatalogCsv.MAX_ROWS+1);
        if(rows.size()>CatalogCsv.MAX_ROWS)throw large();
        var out=header();
        for(var row:rows){
            CatalogCsv.append(out,row,true);
            if(out.length()>CatalogCsv.MAX_BYTES)throw large();
        }
        return csv("mybiz-catalog.csv",out);
    }

    @PostMapping(value="/preview",consumes="text/csv")
    @Transactional(readOnly=true)
    public ResponseEntity<Preview> preview(Principal user,@PathVariable UUID org,HttpServletRequest request) throws IOException {
        access.require(user,org,true);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(plan(org,read(request),false));
    }

    @PostMapping(value="/import",consumes="text/csv")
    @Transactional
    public ResponseEntity<Map<String,Integer>> importRows(Principal user,@PathVariable UUID org,
            @RequestHeader("X-MyBiz-Catalog-Preview") String token,HttpServletRequest request) throws IOException {
        access.require(user,org,true);
        if(!token.matches("[0-9a-f]{64}"))throw stale();
        var bytes=read(request);
        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
        var plan=plan(org,bytes,true);
        if(plan.token()==null||!MessageDigest.isEqual(plan.token().getBytes(StandardCharsets.US_ASCII),
                token.getBytes(StandardCharsets.US_ASCII)))throw stale();
        var units=refs(org,"units","symbol",true);
        var categories=refs(org,"service_categories","name",true);
        for(var row:plan.rows()){
            UUID id=UUID.randomUUID();
            db.update("""
                insert into products(id,organization_id,code,name,description,category_id,unit_id,price,discount,active,vat_rate_code)
                values(?,?,?,?,?,?,?,?,?,?,?)
                """,id,org,row.code(),row.name(),row.description(),categories.get(row.category()),units.get(row.unit()),
                new BigDecimal(row.price()),new BigDecimal(row.discount()),row.active(),row.vatRateCode()==null?null:row.vatRateCode().name());
            db.update("insert into price_history(id,organization_id,product_id,price) values(?,?,?,?)",
                UUID.randomUUID(),org,id,new BigDecimal(row.price()));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("created",plan.rows().size()));
    }

    private Preview plan(UUID org,byte[] bytes,boolean lock){
        List<List<String>> parsed;
        try {parsed=CatalogCsv.parse(bytes);}
        catch(CatalogCsv.Invalid invalid){return new Preview(List.of(),List.of(new Issue(invalid.row,invalid.code)),null);}
        if(parsed.isEmpty())return new Preview(List.of(),List.of(new Issue(2,"EMPTY")),null);
        var units=refs(org,"units","symbol",lock);
        var cats=refs(org,"service_categories","name",lock);
        var codes=new HashSet<String>();
        var newRows=new ArrayList<Product>();
        var issues=new ArrayList<Issue>();
        // One lookup rather than one query per CSV record; locks on import serialize code writers.
        var existing=db.queryForList("select code from products where organization_id=? and code=any(?::text[])",
            String.class,org,parsed.stream().map(row->CatalogCsv.interpretText(row.getFirst()).strip())
                .filter(s->s.length()<=40&&s.indexOf(0)<0).toArray(String[]::new));
        var existingCodes=new HashSet<>(existing);
        for(int i=0;i<parsed.size();i++){
            var fields=parsed.get(i);
            int position=i+2;
            try {
                String code=text(fields.get(0),40,true,false);
                String name=text(fields.get(1),200,true,false);
                String description=text(fields.get(2),10000,false,true);
                String category=text(fields.get(3),120,false,false);
                String unit=text(fields.get(4),20,true,false);
                if(!codes.add(code)){issues.add(new Issue(position,"DUPLICATE"));continue;}
                if(existingCodes.contains(code)){issues.add(new Issue(position,"EXISTS"));continue;}
                if(!units.containsKey(unit)){issues.add(new Issue(position,"UNIT"));continue;}
                if(!category.isEmpty()&&!cats.containsKey(category)){issues.add(new Issue(position,"CATEGORY"));continue;}
                String price=decimal(fields.get(5),12,4),discount=decimal(fields.get(6),3,2);
                if(new BigDecimal(discount).compareTo(new BigDecimal("100"))>0||
                    !List.of("true","false").contains(fields.get(7)))throw new IllegalArgumentException();
                newRows.add(new Product(new Row(position,code,name,description,category,unit,price,discount,
                    Boolean.parseBoolean(fields.get(7)),fields.size()==8||fields.get(8).isEmpty()?null:Code.valueOf(fields.get(8))),units.get(unit),cats.get(category)));
            } catch(IllegalArgumentException ex){issues.add(new Issue(position,"DATA"));}
        }
        return new Preview(newRows.stream().map(Product::row).toList(),List.copyOf(issues),
            issues.isEmpty()?signature(org,bytes,newRows):null);
    }

    private Map<String,UUID> refs(UUID org,String table,String key,boolean lock){
        // Table and column names come only from the fixed call sites above.
        return db.query("select "+key+",id from "+table+" where organization_id=?"+(lock?" for share":""),
            rs->{var map=new HashMap<String,UUID>();while(rs.next())map.put(rs.getString(1),rs.getObject(2,UUID.class));return map;},org);
    }

    private String signature(UUID org,byte[] bytes,List<Product> products){
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(previewKey,"HmacSHA256"));
            mac.update(org.toString().getBytes(StandardCharsets.US_ASCII));
            mac.update(MessageDigest.getInstance("SHA-256").digest(bytes));
            for(var p:products)
                mac.update((":"+p.unit()+":"+p.category()).getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(mac.doFinal());
        }catch(GeneralSecurityException ex){throw new IllegalStateException(ex);}
    }

    private static String text(String raw,int max,boolean required,boolean multiline){
        String value=CatalogCsv.interpretText(raw);
        if(!multiline)value=value.strip();
        if(value.length()>max||required&&value.isEmpty()||value.codePoints().anyMatch(c->Character.isISOControl(c)
            &&!(multiline&&(c=='\n'||c=='\r'||c=='\t'))))throw new IllegalArgumentException();
        return value;
    }

    private static String decimal(String s,int integral,int scale){
        if(!s.matches("[0-9]{1,"+integral+"}(\\.[0-9]{1,"+scale+"})?"))throw new IllegalArgumentException();
        return new BigDecimal(s).setScale(scale).toPlainString();
    }

    private static byte[] read(HttpServletRequest request) throws IOException {
        if(request.getContentLengthLong()>CatalogCsv.MAX_BYTES)throw large();
        byte[] bytes=request.getInputStream().readNBytes(CatalogCsv.MAX_BYTES+1);
        if(bytes.length>CatalogCsv.MAX_BYTES)throw large();
        return bytes;
    }

    private static StringBuilder header(){
        var out=new StringBuilder("\ufeff");CatalogCsv.append(out,CatalogCsv.HEADER,false);return out;
    }
    private static ResponseEntity<byte[]> csv(String filename,StringBuilder out){
        var bytes=out.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>CatalogCsv.MAX_BYTES)throw large();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(CSV).contentLength(bytes.length)
            .header("Content-Disposition",ContentDisposition.attachment().filename(filename).build().toString())
            .header("X-Content-Type-Options","nosniff").body(bytes);
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> conflict(){return Map.of("code","CATALOG_CHANGED");}
    private static ResponseStatusException large(){return new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);}
    private static ResponseStatusException stale(){return new ResponseStatusException(HttpStatus.CONFLICT);}
}
