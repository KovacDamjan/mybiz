package si.mybiz.invoices;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class InvoiceAmountsTest {
    private static BigDecimal d(String input) { return new BigDecimal(input); }

    @Test void roundsHalfUpAfterDiscount() {
        assertEquals(d("2.06"), InvoiceAmounts.line(d("2.5"),d("0.9156"),d("10")));
        assertEquals(d("0.01"), InvoiceAmounts.line(d("1"),d("0.005"),d("0")));
    }

    @Test void appliesDocumentDiscountAfterLineRounding() {
        var line = InvoiceAmounts.line(d("1"),d("0.015"),d("0"));
        assertEquals(d("0.03"), InvoiceAmounts.discounted(line.add(line),d("25")));
        assertEquals(d("0.00"), InvoiceAmounts.discounted(d("999.99"),d("100")));
    }
}
