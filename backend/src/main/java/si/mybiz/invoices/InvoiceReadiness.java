package si.mybiz.invoices;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.directory.PartnerDirectory;

@Service
class InvoiceReadiness {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Europe/Ljubljana");
    private final JdbcTemplate db;

    private final PartnerDirectory directory;

    InvoiceReadiness(JdbcTemplate db, PartnerDirectory directory) { this.db=db;this.directory=directory; }

    boolean currentVatEvidencePermits(UUID org, UUID id) {
        var rows=db.queryForList("""
            select d.domestic_standard_vat,d.prices_include_vat,o.tax_number,v.status as vat_status
            from invoice_drafts d join organizations o on o.id=d.organization_id
            left join lateral (select status from invoice_vat_attestations where organization_id=d.organization_id
                order by id desc limit 1) v on true
            where d.organization_id=? and d.id=?
            """,org,id);
        if(rows.isEmpty())return true; // Caller preserves its not-found semantics.
        var row=rows.getFirst();
        if(Boolean.TRUE.equals(row.get("prices_include_vat"))) {
            var current=directory.vat(value(row,"tax_number")).status();
            return "SI_SMALL_BUSINESS_EXEMPT".equals(value(row,"vat_status"))
                ? current!=PartnerDirectory.VatStatus.IDENTIFIED&&current!=PartnerDirectory.VatStatus.GROUP
                : current==PartnerDirectory.VatStatus.IDENTIFIED;
        }
        return !Boolean.TRUE.equals(row.get("domestic_standard_vat"))
            || directory.vat(value(row,"tax_number")).status()==PartnerDirectory.VatStatus.IDENTIFIED;
    }

    record Result(boolean dataComplete, boolean liveIssuanceEnabled, List<String> errors, List<String> activationBlocks) {}

    boolean liveVatEvidencePermits(UUID org,UUID id) {
        var rows=db.queryForList("""
            select d.domestic_standard_vat,d.prices_include_vat,o.tax_number,v.status as vat_status
            from invoice_drafts d join organizations o on o.id=d.organization_id
            left join lateral (select status from invoice_vat_attestations where organization_id=d.organization_id
                order by id desc limit 1) v on true
            where d.organization_id=? and d.id=?
            """,org,id);
        if(rows.isEmpty())return true; // Booking checks existence under the draft lock.
        var row=rows.getFirst();
        var status=directory.vat(value(row,"tax_number")).status();
        if(Boolean.TRUE.equals(row.get("domestic_standard_vat"))
            || Boolean.TRUE.equals(row.get("prices_include_vat"))&&!"SI_SMALL_BUSINESS_EXEMPT".equals(value(row,"vat_status")))
            return status==PartnerDirectory.VatStatus.IDENTIFIED;
        // A manual exemption must not override a positive conflicting registration.
        return status!=PartnerDirectory.VatStatus.IDENTIFIED&&status!=PartnerDirectory.VatStatus.GROUP;
    }

    Result check(UUID org,UUID id) {
        var rows=db.queryForList("""
            select d.invoice_date::text as invoice_date,d.service_date::text as service_date,d.service_start_date::text as service_start_date,
                d.due_date::text as due_date,d.total,d.domestic_standard_vat,d.prices_include_vat,
                exists (select 1 from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id
                    and (l.vat_rate_code is null or l.vat_rate_code='SMALL_BUSINESS_EXEMPT')) as line_rate_missing,
                o.legal_name,o.address,o.postal_code,o.city,o.tax_number,o.iban,
                p.name as buyer_name,p.address as buyer_address,p.postal_code as buyer_postal_code,p.city as buyer_city,
                p.country as buyer_country,p.kind as buyer_kind,p.active as buyer_active,
                vat.status as vat_status,vat.valid_from::text as vat_from,vat.valid_through::text as vat_through,
                vat.furs_status,vat.furs_tax_number,
                exists (select 1 from test_invoice_issuances t where t.organization_id=d.organization_id and t.draft_id=d.id) as test_issued,
                exists (select 1 from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id) as has_lines
            from invoice_drafts d join organizations o on o.id=d.organization_id
            join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
            left join lateral (select status,valid_from,valid_through,furs_status,furs_tax_number from invoice_vat_attestations
                where organization_id=d.organization_id order by id desc limit 1) vat on true
            where d.organization_id=? and d.id=?
            """,org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var data=rows.getFirst();
        var errors=validate(data,LocalDate.now(BUSINESS_ZONE));
        var blocks=activationBlocks(data);
        if(Boolean.TRUE.equals(data.get("prices_include_vat"))) {
            boolean exempt="SI_SMALL_BUSINESS_EXEMPT".equals(value(data,"vat_status"));
            var current=directory.vat(value(data,"tax_number")).status();
            if(exempt && (current==PartnerDirectory.VatStatus.IDENTIFIED||current==PartnerDirectory.VatStatus.GROUP))
                blocks=List.of("VAT_STATUS_EXEMPT_CONFLICT");
            else if(!exempt && blocks.isEmpty() && current!=PartnerDirectory.VatStatus.IDENTIFIED)
                blocks=List.of("VAT_STATUS_STANDARD_EVIDENCE");
            return new Result(errors.isEmpty(),errors.isEmpty()&&blocks.isEmpty(),errors,blocks);
        }
        if (Boolean.TRUE.equals(data.get("domestic_standard_vat")) && !currentVatEvidencePermits(org,id))
            return new Result(errors.isEmpty(),false,errors,List.of("VAT_STATUS_STANDARD_EVIDENCE","LIVE_ISSUANCE_DISABLED"));
        return new Result(errors.isEmpty(),false,errors,blocks);
    }

    static List<String> activationBlocks(Map<String,Object> d) {
        String status=value(d,"vat_status");
        boolean gross=Boolean.TRUE.equals(d.get("prices_include_vat"));
        if(gross && !status.isEmpty() && !List.of("UNCONFIRMED","SI_SMALL_BUSINESS_EXEMPT").contains(status)) {
            if(!"OTHER".equals(status)||!"IDENTIFIED".equals(value(d,"furs_status"))
                ||!taxNumber(value(d,"tax_number"))||!value(d,"tax_number").equals(value(d,"furs_tax_number")))
                return List.of("VAT_STATUS_STANDARD_EVIDENCE");
            if(Boolean.TRUE.equals(d.get("line_rate_missing")))return List.of("VAT_STATUS_LINE_RATE_MISSING");
            return List.of();
        }
        if(Boolean.TRUE.equals(d.get("domestic_standard_vat"))) {
            if("OTHER".equals(status)&&"IDENTIFIED".equals(value(d,"furs_status"))
                &&taxNumber(value(d,"tax_number"))&&value(d,"tax_number").equals(value(d,"furs_tax_number")))
                return List.of("LIVE_ISSUANCE_DISABLED");
            return List.of("VAT_STATUS_STANDARD_EVIDENCE","LIVE_ISSUANCE_DISABLED");
        }
        if(status.isEmpty()||"UNCONFIRMED".equals(status))return gross?List.of("VAT_STATUS_UNVERIFIED"):List.of("VAT_STATUS_UNVERIFIED","LIVE_ISSUANCE_DISABLED");
        if(!"SI_SMALL_BUSINESS_EXEMPT".equals(status))return List.of("VAT_STATUS_UNSUPPORTED","LIVE_ISSUANCE_DISABLED");
        var from=LocalDate.parse(value(d,"vat_from"));
        var through=LocalDate.parse(value(d,"vat_through"));
        var issued=LocalDate.parse(value(d,"invoice_date"));
        String serviceText=value(d,"service_date");
        String serviceStart=value(d,"service_start_date");
        if(serviceText.isEmpty()||!inside(issued,from,through)||!inside(LocalDate.parse(serviceText),from,through)
            ||(!serviceStart.isBlank()&&!inside(LocalDate.parse(serviceStart),from,through)))
            return gross?List.of("VAT_STATUS_OUTSIDE_PERIOD"):List.of("VAT_STATUS_OUTSIDE_PERIOD","LIVE_ISSUANCE_DISABLED");
        return gross?List.of():List.of("LIVE_ISSUANCE_DISABLED");
    }

    private static boolean inside(LocalDate value,LocalDate from,LocalDate through) {
        return !value.isBefore(from)&&!value.isAfter(through);
    }

    static List<String> validate(Map<String,Object> d,LocalDate today) {
        var errors=new ArrayList<String>();
        if(!completeAddress(d,"legal_name","address","postal_code","city"))errors.add("SELLER_ADDRESS");
        if(!taxNumber(value(d,"tax_number")))errors.add("SELLER_TAX_NUMBER");
        if(!validIban(value(d,"iban")))errors.add("SELLER_IBAN");
        if(!"SI".equals(value(d,"buyer_country"))||!List.of("CUSTOMER","BOTH").contains(value(d,"buyer_kind"))
            || !Boolean.TRUE.equals(d.get("buyer_active")))errors.add("BUYER_DOMESTIC_ACTIVE");
        if(!completeAddress(d,"buyer_name","buyer_address","buyer_postal_code","buyer_city"))errors.add("BUYER_ADDRESS");
        var issueDate=LocalDate.parse(value(d,"invoice_date"));
        if(!issueDate.equals(today))errors.add("ISSUE_DATE_NOT_TODAY");
        String service=value(d,"service_date");
        if(service.isBlank()||LocalDate.parse(service).isAfter(today))errors.add("SERVICE_DATE");
        if(LocalDate.parse(value(d,"due_date")).isBefore(today))errors.add("DUE_DATE");
        if(!Boolean.TRUE.equals(d.get("has_lines")))errors.add("LINES");
        if(!(d.get("total") instanceof BigDecimal amount)||amount.signum()<=0)errors.add("POSITIVE_TOTAL");
        if(Boolean.TRUE.equals(d.get("test_issued")))errors.add("TEST_ISSUED");
        return List.copyOf(errors);
    }

    private static String value(Map<String,Object> d,String k) {
        return d.get(k) instanceof String s?s.strip():"";
    }
    private static boolean completeAddress(Map<String,Object> d,String name,String address,String postal,String city) {
        return !value(d,name).isBlank()&&!value(d,address).isBlank()&&value(d,postal).matches("[1-9][0-9]{3}")&&!value(d,city).isBlank();
    }
    private static boolean taxNumber(String input) {
        // Format only: this check neither verifies the taxpayer nor infers their VAT registration.
        return input.matches("[1-9][0-9]{7}");
    }

    static boolean validIban(String input) {
        String iban=input.replace(" ","").toUpperCase(Locale.ROOT);
        // Initial direct-transfer workflow is limited to a Slovenian IBAN.
        if(!iban.matches("SI[0-9]{17}"))return false;
        String ordered=iban.substring(4)+iban.substring(0,4);
        int remainder=0;
        for(int i=0;i<ordered.length();i++){
            char ch=ordered.charAt(i);
            remainder=ch>='A'&&ch<='Z'?(remainder*100+ch-'A'+10)%97:(remainder*10+ch-'0')%97;
        }
        return remainder==1;
    }
}
