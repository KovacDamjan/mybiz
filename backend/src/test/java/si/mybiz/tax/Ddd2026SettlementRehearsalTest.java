package si.mybiz.tax;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class Ddd2026SettlementRehearsalTest {
    private static final LocalDate FROM=LocalDate.of(2026,1,1), THROUGH=LocalDate.of(2026,12,31);
    private static final Ddd2026SettlementRehearsal.NoSpecialItems CLEAN =
        new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,"0.00","0.00","0.00","Synthetic sources only");

    @Test void exercisesBothDirectionsAndTheExactBoundaryUsingAssessmentsNotPayments() {
        for (String paid : List.of("0.00","300.01","728.00","1000.05")) {
            compare("500.00",paid,"228.00",Ddd2026SettlementRehearsal.Branch.SUPPLEMENT);
            compare("728.00",paid,"0.00",Ddd2026SettlementRehearsal.Branch.EVEN);
            compare("728.01",paid,"-0.01",Ddd2026SettlementRehearsal.Branch.EXCESS);
            compare("727.99",paid,"0.01",Ddd2026SettlementRehearsal.Branch.SUPPLEMENT);
            compare("900.00",paid,"-172.00",Ddd2026SettlementRehearsal.Branch.EXCESS);
        }
    }

    @Test void refusesUnknownOrNonzeroSpecialItemsAndUnverifiedArithmetic() {
        var review=evidence("14400.00","500.00","300.01");
        assertThrows(IllegalArgumentException.class,()->Ddd2026SettlementRehearsal.compare(review,null));
        for (var facts:List.of(
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,null,"0.00","0.00","Fixture"),
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,"0.00","1.00","0.00","Fixture"),
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,"0.02","0.00","0.00","Fixture"),
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,"0.00","0.00","0.01","Fixture"),
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM,THROUGH,"0.00","0.00","0.00"," "),
            new Ddd2026SettlementRehearsal.NoSpecialItems(FROM.plusDays(1),THROUGH,"0.00","0.00","0.00","Fixture"))) {
            assertThrows(IllegalArgumentException.class,()->Ddd2026SettlementRehearsal.compare(review,facts));
        }
        assertThrows(IllegalArgumentException.class,()->Ddd2026SettlementRehearsal.compare(
            evidence("14400.01","500.00","300.01"),CLEAN)); // fractional cents
        assertThrows(IllegalArgumentException.class,()->Ddd2026SettlementRehearsal.compare(
            evidence("14400.00",null,"500.00"),CLEAN)); // cash does not fill the missing assessment
    }

    private static void compare(String assessed,String paid,String expected,Ddd2026SettlementRehearsal.Branch branch) {
        var result=Ddd2026SettlementRehearsal.compare(evidence("14400.00",assessed,paid),CLEAN);
        assertEquals(new BigDecimal("728.00"),result.liability());
        assertEquals(new BigDecimal(expected),result.signedDifference());
        assertEquals(branch,result.branch());
    }
    private static Ddd2026ReconciliationFixture.Evidence evidence(String revenue,String assessed,String paid) {
        return new Ddd2026ReconciliationFixture.Evidence(FROM,THROUGH,revenue,"0","0",
            new Ddd2026ReconciliationFixture.Assessment(FROM,THROUGH,assessed),paid,true,false,
            Normirani2026Reference.Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD);
    }
}
