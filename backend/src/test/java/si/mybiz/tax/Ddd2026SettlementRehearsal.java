package si.mybiz.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;

/** Synthetic domestic-only cross-check. It cannot issue, export or instruct a payment. */
final class Ddd2026SettlementRehearsal {
    private Ddd2026SettlementRehearsal() {}
    enum Branch { SUPPLEMENT, EXCESS, EVEN }
    record NoSpecialItems(LocalDate from,LocalDate through,String foreignCredit,
                          String foreignCreditAdjustment,String withholding,String source) {}
    record Result(BigDecimal liability,BigDecimal signedDifference,Branch branch) {}

    static Result compare(Ddd2026ReconciliationFixture.Evidence review,NoSpecialItems facts) {
        if (review==null || facts==null || facts.source()==null || facts.source().isBlank()
                || facts.from()==null || facts.through()==null
                || !facts.from().equals(review.from()) || !facts.through().equals(review.through()))
            throw new IllegalArgumentException("Missing evidence for the same period");
        // These are attestations in the fabricated case, not zero defaults or inferred
        // from the local regime. Any special treatment requires a different reviewed path.
        var foreign=confirmedZero(facts.foreignCredit());
        var adjustment=confirmedZero(facts.foreignCreditAdjustment());
        var withholding=confirmedZero(facts.withholding());

        var reference=Ddd2026ReconciliationFixture.candidate(review);
        var liability=amount(reference,"E780").subtract(foreign).add(adjustment); // 23 = 20 − 21 + 22
        var signed=liability.subtract(withholding).subtract(amount(reference,"E830")); // 23 − 24 − 25
        return new Result(liability,signed,signed.signum()>0?Branch.SUPPLEMENT:
                signed.signum()<0?Branch.EXCESS:Branch.EVEN);
    }

    private static BigDecimal amount(Map<String,String> reference,String code) {
        return new BigDecimal(reference.get(code)).setScale(2,RoundingMode.UNNECESSARY);
    }

    private static BigDecimal confirmedZero(String value) {
        if (!"0.00".equals(value)) throw new IllegalArgumentException("Explicit known zero required for the synthetic case");
        return new BigDecimal(value);
    }
}
