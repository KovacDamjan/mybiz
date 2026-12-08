package si.mybiz.invoices;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Arithmetic for an explicitly classified domestic supply at the Slovenian standard rate.
 * Registration evidence alone must never select this treatment. */
final class DomesticStandardVat {
    private static final BigDecimal RATE_PERCENT = new BigDecimal("22");

    record Totals(BigDecimal net, BigDecimal ratePercent, BigDecimal vat, BigDecimal gross) {}

    private DomesticStandardVat() {}

    static Totals fromDiscountedNet(BigDecimal netAmount) {
        var net = Objects.requireNonNull(netAmount).setScale(2, RoundingMode.UNNECESSARY);
        if (net.signum() < 0) throw new IllegalArgumentException("Invoice net cannot be negative");
        var vat = net.multiply(RATE_PERCENT).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        return new Totals(net, RATE_PERCENT, vat, net.add(vat));
    }
}
