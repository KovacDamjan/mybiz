package si.mybiz.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;

/**
 * Test-only comparison of independently entered synthetic Part VI totals.
 * Never interprets taxpayer evidence, builds XML, or calculates a payable balance.
 */
final class Ddd2026ReconciliationFixture {
    private Ddd2026ReconciliationFixture() {}

    record Evidence(LocalDate from, LocalDate through, String accountingRevenue,
        String decreases, String increases, Assessment assessed, String cashPaid,
        boolean reviewed, boolean hasSpecialTreatment, Normirani2026Reference.Coverage coverage) {}
    record Assessment(LocalDate from, LocalDate through, String amount) {}

    private static Map<String,BigDecimal> exact(Evidence input) {
        if (input == null || input.assessed() == null) throw invalid("Missing assessment evidence");
        var assessment = input.assessed();
        if (assessment.from() == null || assessment.through() == null
            || !assessment.from().equals(input.from()) || !assessment.through().equals(input.through()))
            throw invalid("Assessment period mismatch");
        var assessed = money(assessment.amount(),"assessed advances");
        money(input.cashPaid(),"cash paid"); // Recorded separately; never used for form line 25.
        var decreases = money(input.decreases(),"revenue decreases");
        var increases = money(input.increases(),"revenue increases");
        if (decreases.signum()!=0 || increases.signum()!=0)
            throw invalid("Adjustments are outside this fixture, including offsetting adjustments");
        var worksheet = Normirani2026Reference.calculate(new Normirani2026Reference.Input(
            input.from(),input.through(),AnnualTaxReviewController.Regime.NORMIRANI,input.coverage(),
            input.accountingRevenue(),"0",input.reviewed(),input.hasSpecialTreatment()));
        var expected = Map.of("E10",worksheet.revenue(),"E30",decreases,"E90",increases,
            "E130",worksheet.revenue(),"E500",worksheet.normativeExpenses(),
            "E510",worksheet.taxBase(),"E630",worksheet.taxBase(),"E763",worksheet.taxBase(),
            "E780",worksheet.grossIncomeTaxExact(),"E830",assessed);
        // Validate the entire candidate before accepting any part; exact conversion only.
        expected.forEach(Ddd2026ReconciliationFixture::requireExactCents);
        return expected;
    }

    static Map<String,String> candidate(Evidence input) {
        var result=new java.util.HashMap<String,String>();
        exact(input).forEach((code,amount)->result.put(code,amount.setScale(2,RoundingMode.UNNECESSARY).toPlainString()));
        return Map.copyOf(result);
    }

    static void verify(Evidence input, Map<String,String> claimed) {
        var expected=exact(input);
        if (claimed == null || !expected.keySet().equals(claimed.keySet()))
            throw invalid("Unexpected or missing Part VI fields");
        expected.forEach((code, amount) -> {
            if (amount.compareTo(money(claimed.get(code), code)) != 0)
                throw invalid("Part VI mismatch: "+code);
        });
    }

    private static BigDecimal money(String raw, String field) {
        if (raw == null || raw.length() > 19 || !raw.matches("(0|[1-9][0-9]{0,15})([.][0-9]{1,2})?"))
            throw invalid("Missing or invalid amount: "+field);
        return new BigDecimal(raw);
    }

    private static void requireExactCents(String code, BigDecimal amount) {
        try {
            amount.setScale(2,RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw invalid("Sub-cent result requires authoritative rounding: "+code);
        }
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException(reason);
    }
}
