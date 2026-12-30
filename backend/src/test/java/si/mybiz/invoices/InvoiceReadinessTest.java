package si.mybiz.invoices;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InvoiceReadinessTest {
    private static final LocalDate TODAY=LocalDate.of(2027,1,3);

    @Test void completeDataAllowsTheReadinessGateToPass() {
        assertTrue(InvoiceReadiness.validate(fixture(),TODAY).isEmpty());
    }

    @Test void identifiesIncompleteAndUnsupportedData() {
        var input=fixture();
        input.replace("buyer_country","AT");
        input.replace("buyer_address","");
        input.replace("total",BigDecimal.ZERO);
        input.replace("test_issued",true);
        input.replace("invoice_date","2027-01-02");
        input.replace("service_date",null);
        assertEquals(java.util.List.of("BUYER_DOMESTIC_ACTIVE","BUYER_ADDRESS","ISSUE_DATE_NOT_TODAY",
            "SERVICE_DATE","POSITIVE_TOTAL","TEST_ISSUED"),InvoiceReadiness.validate(input,TODAY));
    }

    @Test void legacyExemptPriceModeCanBeIssuedWithValidEvidence() {
        var input=fixture();
        input.put("prices_include_vat",false);
        input.put("vat_status","SI_SMALL_BUSINESS_EXEMPT");
        input.put("vat_from","2027-01-01");
        input.put("vat_through","2027-01-31");
        assertTrue(InvoiceReadiness.activationBlocks(input).isEmpty());
        input.put("vat_through","2027-01-02");
        assertEquals(java.util.List.of("VAT_STATUS_OUTSIDE_PERIOD"),InvoiceReadiness.activationBlocks(input));
    }

    @Test void legacyNetPriceModeRequiresIdentifiedSellerEvidence() {
        var input=fixture();
        input.put("prices_include_vat",false);
        input.put("domestic_standard_vat",true);
        input.put("vat_status","OTHER");
        input.put("furs_status","IDENTIFIED");
        input.put("furs_tax_number","12345678");
        assertTrue(InvoiceReadiness.activationBlocks(input).isEmpty());
        input.put("furs_tax_number","87654321");
        assertEquals(java.util.List.of("VAT_STATUS_STANDARD_EVIDENCE"),InvoiceReadiness.activationBlocks(input));
    }

    @Test void checksSlovenianIbanFormatAndChecksum() {
        assertTrue(InvoiceReadiness.validIban("SI56 1910 0000 0123 438"));
        assertTrue(InvoiceReadiness.validIban("si56191000000123438"));
        assertFalse(InvoiceReadiness.validIban("SI56 1910 0000 0123 439"));
        assertFalse(InvoiceReadiness.validIban("DE89370400440532013000"));
    }

    private static HashMap<String,Object> fixture() {
        return new HashMap<>(Map.ofEntries(
            Map.entry("legal_name","Test seller"),Map.entry("address","Test address 1"),
            Map.entry("postal_code","1000"),Map.entry("city","Ljubljana"),Map.entry("tax_number","12345678"),
            Map.entry("iban","SI56 1910 0000 0123 438"),Map.entry("buyer_name","Test buyer"),
            Map.entry("buyer_address","Test address 2"),Map.entry("buyer_postal_code","1000"),Map.entry("buyer_city","Ljubljana"),
            Map.entry("buyer_country","SI"),Map.entry("buyer_kind","CUSTOMER"),Map.entry("buyer_active",true),
            Map.entry("has_lines",true),Map.entry("test_issued",false),Map.entry("total",new BigDecimal("1.55")),
            Map.entry("invoice_date",TODAY.toString()),Map.entry("service_date","2027-01-01"),Map.entry("due_date","2027-01-13")));
    }
}
