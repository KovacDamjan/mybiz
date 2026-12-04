package si.mybiz.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * An offline rehearsal adapter, deliberately excluded from the runtime jar.
 * Carries only explicitly sourced inputs; does not classify revenue, calculate tax,
 * create an envelope, or certify legal applicability.
 */
final class Ddd2026ReviewedInputs {
    private static final LocalDate FROM = LocalDate.of(2026,1,1);
    private static final LocalDate THROUGH = LocalDate.of(2026,12,31);

    private Ddd2026ReviewedInputs() {}

    record Captured(int revision, Map<String,String> amounts) {}

    static Captured capture(AnnualTaxReviewController.Review review) {
        if (review==null || review.year()!=2026 || review.revision()<1
                || review.status()!=AnnualTaxReviewController.Status.INPUTS_REVIEWED
                || review.reviewBlockers()==null || !review.reviewBlockers().isEmpty()
                || review.recordedAt()==null || review.recordedAt().isBlank() || review.filingAvailable())
            throw missing("A saved 2026 working review is required");
        var input = review.inputs();
        if (input==null || input.schemaVersion()!=1 || !FROM.equals(input.periodStart())
                || !THROUGH.equals(input.periodEnd()) || input.regime()!=AnnualTaxReviewController.Regime.NORMIRANI
                || input.insurance()!=AnnualTaxReviewController.Insurance.PART_TIME)
            throw missing("Unsupported period or review profile");
        requireSource(input.revenueSource(),"accounting revenue");
        var split = input.directionalAdjustment();
        if (split==null) throw missing("Separate adjustment evidence required");
        requireSource(split.source(),"adjustments");
        var declines = exact(split.decreases(),"E30");
        var increases = exact(split.increases(),"E90");
        if (input.adjustment()!=null &&
                increases.subtract(declines).compareTo(new BigDecimal(input.adjustment()))!=0)
            throw missing("Net memo disagrees with directional evidence");
        var assessed = input.advanceEvidence();
        if (assessed==null || !FROM.equals(assessed.periodStart()) || !THROUGH.equals(assessed.periodEnd()))
            throw missing("Assessed advances require evidence for the same period");
        requireSource(assessed.source(),"assessed advances");
        return new Captured(review.revision(),Map.of(
            "E10",exact(input.accountingRevenue(),"E10").toPlainString(),
            "E30",declines.toPlainString(),"E90",increases.toPlainString(),
            "E830",exact(input.advancesAssessed(),"E830").toPlainString()));
    }

    private static BigDecimal exact(String amount,String code) {
        // The working ledger normalizes to decimal cents. Refuse missing, noncanonical
        // or out-of-reference values; do not infer a maximum accepted by eDavki.
        if (amount==null || !amount.matches("(0|[1-9][0-9]{0,15})\\.[0-9]{2}"))
            throw missing("Missing or invalid exact amount: "+code);
        return new BigDecimal(amount);
    }

    private static void requireSource(String source,String name) {
        if(source==null || source.isBlank()) throw missing("Missing source for "+name);
    }

    private static IllegalArgumentException missing(String message) {
        return new IllegalArgumentException(message);
    }
}
