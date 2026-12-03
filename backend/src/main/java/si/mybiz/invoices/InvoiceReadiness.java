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

@Service
class InvoiceReadiness {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Europe/Ljubljana");
    private final JdbcTemplate db;

    InvoiceReadiness(JdbcTemplate db) { this.db=db; }

    record Result(boolean dataComplete, boolean liveIssuanceEnabled, List<String> errors, List<String> activationBlocks) {}

    Result check(UUID org,UUID id) {
        var rows=db.queryForList("""
            select d.invoice_date::text as invoice_date,d.service_date::text as service_date,
                d.due_date::text as due_date,d.total,
                o.legal_name,o.address,o.postal_code,o.city,o.tax_number,o.iban,
                p.name as buyer_name,p.address as buyer_address,p.postal_code as buyer_postal_code,p.city as buyer_city,
                p.country as buyer_country,p.kind as buyer_kind,p.active as buyer_active,
                exists (select 1 from test_invoice_issuances t where t.organization_id=d.organization_id and t.draft_id=d.id) as test_issued,
                exists (select 1 from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id) as has_lines
            from invoice_drafts d join organizations o on o.id=d.organization_id
            join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
            where d.organization_id=? and d.id=?
            """,org,id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var errors = validate(rows.getFirst(), LocalDate.now(BUSINESS_ZONE));
        return new Result(errors.isEmpty(),false,errors,List.of("VAT_STATUS_UNVERIFIED","LIVE_ISSUANCE_DISABLED"));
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
