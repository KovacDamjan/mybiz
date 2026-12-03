package si.mybiz.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Unexposed 2026 statutory arithmetic reference as of 3 December 2026.
 * This is not an eligibility check, final cent rounding, tax filing or a rules switch.
 */
final class Normirani2026Reference {
    private Normirani2026Reference() {}
    static final String RULE="SI-2026-DEC03-PART-TIME-REFERENCE";
    private static final BigDecimal ZERO=BigDecimal.ZERO;
    private static final BigDecimal FIRST_REVENUE=new BigDecimal("12500");
    private static final BigDecimal SECOND_REVENUE=new BigDecimal("30000");
    private static final BigDecimal TAX_THRESHOLD=new BigDecimal("33000");
    private static final BigDecimal EXPENSE_FIRST=new BigDecimal("0.80");
    private static final BigDecimal EXPENSE_SECOND=new BigDecimal("0.40");
    private static final BigDecimal LOWER_TAX=new BigDecimal("0.20");
    private static final BigDecimal UPPER_TAX=new BigDecimal("0.35");

    enum Coverage { EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD, THRESHOLD_MET, UNKNOWN }
    record Input(LocalDate from,LocalDate through,AnnualTaxReviewController.Regime regime,Coverage coverage,
        String accountingRevenue,String taxAdjustments,boolean reviewedIncomeBasis,boolean hasSpecialTreatment) {}
    record Band(BigDecimal amount,BigDecimal rate,BigDecimal result) {}
    record Worksheet(String ruleId,BigDecimal revenue,List<Band> deductions,BigDecimal normativeExpenses,
        BigDecimal taxBase,List<Band> taxBands,BigDecimal grossIncomeTaxExact) {}

    static Worksheet calculate(Input in) {
        if(in==null||!LocalDate.of(2026,1,1).equals(in.from())||!LocalDate.of(2026,12,31).equals(in.through())
            ||in.regime()!=AnnualTaxReviewController.Regime.NORMIRANI
            ||in.coverage()!=Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD
            ||!in.reviewedIncomeBasis()||in.hasSpecialTreatment()
            ||money(in.taxAdjustments()).signum()!=0)throw unsupported();
        var revenue=money(in.accountingRevenue());
        var first=band(revenue.min(FIRST_REVENUE),EXPENSE_FIRST);
        var second=band(revenue.min(SECOND_REVENUE).subtract(FIRST_REVENUE).max(ZERO),EXPENSE_SECOND);
        var remainder=band(revenue.subtract(SECOND_REVENUE).max(ZERO),ZERO);
        var expenses=first.result().add(second.result());
        var base=revenue.subtract(expenses);
        var lower=band(base.min(TAX_THRESHOLD),LOWER_TAX);
        var upper=band(base.subtract(TAX_THRESHOLD).max(ZERO),UPPER_TAX);
        return new Worksheet(RULE,revenue,List.of(first,second,remainder),expenses,base,
            List.of(lower,upper),lower.result().add(upper.result()));
    }

    private static Band band(BigDecimal portion,BigDecimal rate){
        return new Band(portion,rate,portion.multiply(rate));
    }

    private static BigDecimal money(String raw){
        if(raw==null||raw.length()>19||!raw.matches("(0|[1-9][0-9]{0,15})([.][0-9]{1,2})?"))throw unsupported();
        return new BigDecimal(raw);
    }

    private static IllegalArgumentException unsupported(){
        return new IllegalArgumentException("Only a reviewed, regular 2026 no-adjustment part-time arithmetic fixture is supported");
    }
}
