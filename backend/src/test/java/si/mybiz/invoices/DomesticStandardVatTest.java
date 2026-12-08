package si.mybiz.invoices;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DomesticStandardVatTest {
    private static BigDecimal d(String x) { return new BigDecimal(x); }

    @Test void vatUsesDiscountedNetAndRoundsOnlyTheTaxToCents() {
        var net = InvoiceAmounts.discounted(d("100.01"), d("10"));
        var result = DomesticStandardVat.fromDiscountedNet(net);
        assertEquals(d("90.01"), result.net());
        assertEquals(d("22"), result.ratePercent());
        assertEquals(d("19.80"), result.vat());
        assertEquals(d("109.81"), result.gross());
        assertEquals(d("0.06"), DomesticStandardVat.fromDiscountedNet(d("0.25")).vat());
    }

    @Test void rejectsNegativeAmountsAndRequiresAnAlreadyRoundedTaxBase() {
        assertThrows(IllegalArgumentException.class, () -> DomesticStandardVat.fromDiscountedNet(d("-0.01")));
        assertThrows(ArithmeticException.class, () -> DomesticStandardVat.fromDiscountedNet(d("0.001")));
        assertEquals(d("0.00"), DomesticStandardVat.fromDiscountedNet(d("0")).gross());
    }
}
