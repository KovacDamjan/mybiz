package si.mybiz.invoices;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class CreditAmountsTest {
    private final ObjectMapper json=new ObjectMapper();
    private static final String SOURCE="""
        {"schemaVersion":1,"mode":"OFFICIAL","currency":"EUR","paymentMethod":"BANK_TRANSFER",
         "vatStatus":"SI_SMALL_BUSINESS_EXEMPT","buyer":{"country":"SI"},"documentDiscount":"25.00","total":"1.55",
         "lines":[{"description":"First line","unit":"ura","quantity":"2.5000","amount":"2.06"},
                  {"description":"Second line","unit":"ura","quantity":"1.0000","amount":"0.01"}]}
        """;

    @Test void documentDiscountAllocationReconcilesToStoredTotal() {
        var lines=CreditAmounts.originalLines(json.readTree(SOURCE),"OFFICIAL");
        assertEquals(new BigDecimal("1.55"),lines.getFirst().maximum());
        assertEquals(new BigDecimal("0.00"),lines.getLast().maximum());
        var full=lines.stream().map(l->CreditAmounts.forQuantity(l,l.quantity())).reduce(BigDecimal.ZERO,BigDecimal::add);
        assertEquals(new BigDecimal("1.55"),full);
        assertEquals(new BigDecimal("0.78"),CreditAmounts.forQuantity(lines.getFirst(),new BigDecimal("1.2500")));
    }

    @Test void rejectsUnsupportedSnapshotsAndQuantities() {
        for(var invalid:java.util.List.of(SOURCE.replace("EUR","USD"),SOURCE.replace("SI_SMALL_BUSINESS_EXEMPT","OTHER"),
            SOURCE.replace("1.55","1.56"),SOURCE.replace("OFFICIAL","TEST"),SOURCE.replace("2.06","-2.06")))
            assertThrows(IllegalArgumentException.class,()->CreditAmounts.originalLines(json.readTree(invalid),"OFFICIAL"));
        var line=CreditAmounts.originalLines(json.readTree(SOURCE),"OFFICIAL").getFirst();
        for(var q:java.util.List.of("0","-1","2.5001","1.00001","1E+1"))
            assertThrows(IllegalArgumentException.class,()->CreditAmounts.forQuantity(line,new BigDecimal(q)));
    }
}
