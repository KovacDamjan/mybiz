package si.mybiz.invoices;

import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import si.mybiz.directory.PartnerDirectory;
import si.mybiz.identity.OrganizationAccess;

@RestController
public class InvoiceVatRates {
    public enum Code { STANDARD_22, REDUCED_9_5, SUPER_REDUCED_5, SMALL_BUSINESS_EXEMPT }
    public enum IssuerVatMode { REGISTERED, EXEMPT, UNVERIFIED }
    record Rate(Code code,String percent) {}
    record Catalog(List<Rate> rates,IssuerVatMode issuerVatMode) {}
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final PartnerDirectory directory;

    public InvoiceVatRates(JdbcTemplate db,OrganizationAccess access,PartnerDirectory directory){
        this.db=db;this.access=access;this.directory=directory;
    }

    @GetMapping("/api/v1/organizations/{org}/invoice-settings/vat-rates")
    public Catalog catalog(Principal user,@PathVariable UUID org){
        access.require(user,org,false);
        var rates=db.query("select code,trim_scale(percent)::text from invoice_vat_rates order by display_order",
            (rs,n)->new Rate(Code.valueOf(rs.getString(1)),rs.getString(2)));
        var rows=db.queryForList("""
            select o.tax_number,v.status,v.furs_status,v.furs_tax_number
            from organizations o left join lateral (
                select status,furs_status,furs_tax_number from invoice_vat_attestations
                where organization_id=o.id order by id desc limit 1) v on true
            where o.id=?
            """,org);
        if(rows.isEmpty())return new Catalog(rates,IssuerVatMode.UNVERIFIED);
        var profile=rows.getFirst();
        var tax=PartnerDirectory.normalize((String)profile.get("tax_number")).orElse("");
        var current=directory.vat(tax).status();
        if(!"SI_SMALL_BUSINESS_EXEMPT".equals(profile.get("status")) && current==PartnerDirectory.VatStatus.IDENTIFIED)
            return new Catalog(rates,IssuerVatMode.REGISTERED);
        if("SI_SMALL_BUSINESS_EXEMPT".equals(profile.get("status"))
            && current!=PartnerDirectory.VatStatus.IDENTIFIED && current!=PartnerDirectory.VatStatus.GROUP)
            return new Catalog(rates,IssuerVatMode.EXEMPT);
        return new Catalog(rates,IssuerVatMode.UNVERIFIED);
    }
}
