package si.mybiz.invoices;

import java.math.BigDecimal;
import java.math.RoundingMode;

final class InvoiceAmounts {
    private InvoiceAmounts() {}

    static BigDecimal discounted(BigDecimal amount, BigDecimal percent) {
        return amount.subtract(amount.multiply(percent).movePointLeft(2)).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal line(BigDecimal quantity, BigDecimal price, BigDecimal percent) {
        return discounted(quantity.multiply(price), percent);
    }
}
