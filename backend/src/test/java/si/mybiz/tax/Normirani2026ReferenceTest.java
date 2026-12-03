package si.mybiz.tax;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Normirani2026ReferenceTest {
    private static final LocalDate FROM=LocalDate.of(2026,1,1), THROUGH=LocalDate.of(2026,12,31);
    private static final AnnualTaxReviewController.Regime NORMIRANI=AnnualTaxReviewController.Regime.NORMIRANI;
    private static final Normirani2026Reference.Coverage BELOW=Normirani2026Reference.Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD;
    private static Normirani2026Reference.Input fixture(String revenue){
        return new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,BELOW,revenue,"0.00",true,false);
    }

    @Test void explicitBoundariesAndIndependentExpectedAmounts(){
        var values=Map.of("0.00",new String[]{"0.00","0.00","0.00"},
            "12500",new String[]{"10000","2500","500"},
            "12501",new String[]{"10000.40","2500.60","500.12"},
            "14400",new String[]{"10760","3640","728"},
            "30000",new String[]{"17000","13000","2600"},
            "30001",new String[]{"17000","13001","2600.20"},
            "50000",new String[]{"17000","33000","6600"},
            "50001",new String[]{"17000","33001","6600.35"},
            "60000",new String[]{"17000","43000","10100"});
        values.forEach((revenue,expected)->{
            var output=Normirani2026Reference.calculate(fixture(revenue));
            exact(expected[0],output.normativeExpenses());
            exact(expected[1],output.taxBase());
            exact(expected[2],output.grossIncomeTaxExact());
            assertEquals(Normirani2026Reference.RULE,output.ruleId());
        });
    }

    @Test void fractionsAreNotSilentlyRoundedForAnOfficialReturn(){
        var result=Normirani2026Reference.calculate(fixture("12500.01"));
        exact("0.01",result.deductions().get(1).amount());
        exact("0.004",result.deductions().get(1).result());
        exact("2500.006",result.taxBase());
        exact("500.0012",result.grossIncomeTaxExact());
        var larger=Normirani2026Reference.calculate(fixture("50000.01"));
        exact("0.0035",larger.taxBands().get(1).result());
        exact("6600.0035",larger.grossIncomeTaxExact());
    }

    @Test void returnsNothingForUnverifiedOrOutOfScopeInputs(){
        for(var bad:new Normirani2026Reference.Input[]{
            new Normirani2026Reference.Input(FROM.plusYears(1),THROUGH.plusYears(1),NORMIRANI,BELOW,"100","0",true,false),
            new Normirani2026Reference.Input(FROM.plusDays(1),THROUGH,NORMIRANI,BELOW,"100","0",true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,AnnualTaxReviewController.Regime.OTHER,BELOW,"100","0",true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,Normirani2026Reference.Coverage.UNKNOWN,"100","0",true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,Normirani2026Reference.Coverage.THRESHOLD_MET,"100","0",true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,BELOW,"100.00","1",true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,BELOW,"100.00",null,true,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,BELOW,"100","0",false,false),
            new Normirani2026Reference.Input(FROM,THROUGH,NORMIRANI,BELOW,"100","0",true,true),
            fixture("-1.00"),fixture("1.234"),fixture("1e2"),fixture(null)
        })assertThrows(IllegalArgumentException.class,()->Normirani2026Reference.calculate(bad));
    }

    private static void exact(String expected,BigDecimal actual){
        assertEquals(0,new BigDecimal(expected).compareTo(actual),()->expected+" != "+actual);
    }
}
