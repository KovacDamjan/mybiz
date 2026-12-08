package si.mybiz.invoices;

import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/organizations/{org}/booked-invoices")
public class BookedInvoiceViewController {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final ObjectMapper json;

    public BookedInvoiceViewController(JdbcTemplate db,OrganizationAccess access,ObjectMapper json) {
        this.db=db;this.access=access;this.json=json;
    }

    public record Party(String name,String address,String postalCode,String city,String taxNumber) {}
    public record Line(String description,String unit,String quantity,String price,String discount,String amount,String vatRateCode) {}
    public record VatBucket(String code,String rate,String net,String vat,String gross) {}
    public record Details(String reference,LocalDate issuedOn,String serviceOn,String serviceStartOn,String dueOn,Party seller,Party buyer,
                          List<Line> lines,String subtotal,String documentDiscount,String total,String note,
                          String netTotal,String vatRate,String vatAmount,String sellerVatNumber,boolean originalPdf,
                          boolean pricesIncludeVat,List<VatBucket> vatBreakdown) {}

    @GetMapping("/{id}")
    public ResponseEntity<Details> read(Principal user,@PathVariable UUID org,@PathVariable UUID id) {
        access.require(user,org,false);
        var rows=db.query("""
            select issue_year,sequence_number,issued_on,vat_attestation_id,snapshot::text
            from official_invoices where organization_id=? and draft_id=?
            """,(rs,n)->new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),
                rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var booked=rows.getFirst();
        var data=json.readTree(booked.snapshot());
        if (!"OFFICIAL".equals(value(data,"mode")) || !"1".equals(value(data,"schemaVersion"))
            || !booked.issuedOn().toString().equals(value(data,"issuedOn")) || booked.year()!=booked.issuedOn().getYear()
            || !List.of("SI_SMALL_BUSINESS_EXEMPT","SI_STANDARD_SERVICE_NET","SI_DOMESTIC_SERVICE_GROSS").contains(value(data,"vatStatus"))
            || !Long.toString(booked.vatAttestationId()).equals(value(data,"vatAttestationId"))
            || !"EUR".equals(value(data,"currency")) || !"BANK_TRANSFER".equals(value(data,"paymentMethod"))
            || !"SI".equals(value(data.path("buyer"),"country"))
            || !data.path("lines").isArray() || data.path("lines").isEmpty())
            throw unavailable();

        String subtotal;
        try { subtotal=BookedInvoiceContent.verifiedSubtotal(data,booked).toPlainString(); }
        catch(IllegalArgumentException ex) { throw unavailable(); }

        var lines=new ArrayList<Line>();
        for(var line:data.path("lines"))
            lines.add(new Line(value(line,"description"),value(line,"unit"),value(line,"quantity"),
                value(line,"price"),value(line,"discount"),value(line,"amount"),value(line,"vatRateCode")));
        var vatBreakdown=new ArrayList<VatBucket>();
        for(var row:data.path("vatBreakdown"))
            vatBreakdown.add(new VatBucket(value(row,"code"),row.path("rate").isNull()?null:value(row,"rate"),
                value(row,"net"),value(row,"vat"),value(row,"gross")));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            new Details(booked.year()+"-"+booked.sequence(),booked.issuedOn(),value(data,"serviceDate"),value(data,"serviceStartDate"),
                value(data,"dueDate"),party(data.path("seller")),party(data.path("buyer")),List.copyOf(lines),
                subtotal,value(data,"documentDiscount"),value(data,"total"),value(data,"notes"),value(data,"netTotal"),
                value(data,"vatRate"),value(data,"vatAmount"),value(data,"sellerVatNumber"),
                Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from official_invoice_originals where organization_id=? and draft_id=?)",Boolean.class,org,id)),
                data.path("pricesIncludeVat").asBoolean(false),List.copyOf(vatBreakdown)));
    }

    private static Party party(JsonNode p) {
        return new Party(value(p,"name"),value(p,"address"),value(p,"postalCode"),value(p,"city"),value(p,"taxNumber"));
    }
    private static String value(JsonNode node,String property) { return node.path(property).asText(""); }
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"Booked invoice contents unavailable");
    }
}
