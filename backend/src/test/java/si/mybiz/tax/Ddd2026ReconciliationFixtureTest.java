package si.mybiz.tax;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Ddd2026ReconciliationFixtureTest {
    private static final LocalDate FROM = LocalDate.of(2026,1,1), THROUGH = LocalDate.of(2026,12,31);
    private static final Normirani2026Reference.Coverage BELOW =
        Normirani2026Reference.Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD;
    private static final Map<String,String> CLAIM = Map.of(
        "E10","14400.00","E30","0.00","E90","0.00","E130","14400","E500","10760",
        "E510","3640.0","E630","3640.00","E763","3640","E780","728.00","E830","500");
    private static final Ddd2026ReconciliationFixture.Assessment ASSESSED =
        new Ddd2026ReconciliationFixture.Assessment(FROM,THROUGH,"500.00");

    @Test void confirmedAssessmentIsNotPaidCashOrGrossTax() {
        for (var paid : new String[]{"0","300.00","600","728.00"}) {
            assertDoesNotThrow(()->Ddd2026ReconciliationFixture.verify(evidence("14400","0","0",ASSESSED,paid),CLAIM));
        }
        rejectClaim("E830","300.00");
        rejectClaim("E830","728.00");
        rejectClaim("E830","0");
        var zero = new HashMap<>(CLAIM);
        zero.put("E830","0.00");
        var knownZero = new Ddd2026ReconciliationFixture.Assessment(FROM,THROUGH,"0");
        assertDoesNotThrow(()->Ddd2026ReconciliationFixture.verify(evidence("14400","0","0",knownZero,"20.00"),zero));
        assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(
            evidence("14400","0","0",new Ddd2026ReconciliationFixture.Assessment(FROM,THROUGH,null),"20"),zero));
    }

    @Test void refusesEachIncorrectClaimAndAnyIncompleteOrOverbroadForm() {
        for (var code : CLAIM.keySet()) rejectClaim(code,"1.23");
        var fields = new HashMap<>(CLAIM);
        fields.remove("E780");
        assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(regular(),fields));
        fields.put("E780","728.00");
        fields.put("E840","228.00"); // This fixture intentionally never models official balances.
        assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(regular(),fields));
        for (var malformed : new String[]{null,"500.001","-500.00","5e2","500,00"}) rejectClaim("E830",malformed);
    }

    @Test void blocksOffsetsMissingEvidenceWrongPeriodAndSubcentArithmetic() {
        var next = new Ddd2026ReconciliationFixture.Assessment(FROM.plusYears(1),THROUGH.plusYears(1),"500");
        var cases = new Ddd2026ReconciliationFixture.Evidence[]{
            evidence("14400","2","2",ASSESSED,"300"),
            evidence("14400",null,"0",ASSESSED,"300"),
            evidence("14400","0","0",null,"300"),
            evidence("14400","0","0",next,"300"),
            evidence("14400","0","0",ASSESSED,null),
            new Ddd2026ReconciliationFixture.Evidence(FROM.plusYears(1),THROUGH.plusYears(1),"14400","0","0",next,"300",true,false,BELOW),
            new Ddd2026ReconciliationFixture.Evidence(FROM,THROUGH,"14400","0","0",ASSESSED,"300",false,false,BELOW),
            new Ddd2026ReconciliationFixture.Evidence(FROM,THROUGH,"14400","0","0",ASSESSED,"300",true,true,BELOW)
        };
        for (var fixture : cases)
            assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(fixture,CLAIM));
        // At 12500.03 the exact expenses and base contain fractional cents even
        // though each proposed value has valid wire scale. At 50000.01 only
        // the gross tax contains fractional cents. Neither is rounded here.
        for (var revenue : new String[]{"12500.03","50000.01"}) {
            var failure = assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(
                evidence(revenue,"0","0",ASSESSED,"300"),CLAIM));
            assertTrue(failure.getMessage().contains("Sub-cent result"));
        }
    }

    private static void rejectClaim(String code,String amount) {
        var fields=new HashMap<>(CLAIM);
        fields.put(code,amount);
        assertThrows(IllegalArgumentException.class,()->Ddd2026ReconciliationFixture.verify(regular(),fields));
    }

    private static Ddd2026ReconciliationFixture.Evidence regular() {
        return evidence("14400","0","0",ASSESSED,"300");
    }

    private static Ddd2026ReconciliationFixture.Evidence evidence(String revenue,String decreases,String increases,
        Ddd2026ReconciliationFixture.Assessment assessment,String paid) {
        return new Ddd2026ReconciliationFixture.Evidence(FROM,THROUGH,revenue,decreases,increases,assessment,paid,true,false,BELOW);
    }
}
