package si.mybiz.tax;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static si.mybiz.tax.SlovenianObligations.*;

class SlovenianObligationsTest {
    @Test void firstAnnualReturnFollowsTheEffectiveRegistrationYear(){
        var start=LocalDate.of(2027,1,1);
        assertTrue(calculate(2026,start,Cadence.UNKNOWN).isEmpty());
        var firstYear=calculate(2027,start,Cadence.UNKNOWN);
        assertTrue(firstYear.stream().noneMatch(r->r.kind()==Kind.FILING||r.kind()==Kind.ADVANCE_MONTH||r.kind()==Kind.ADVANCE_QUARTER));
        var annual=calculate(2028,start,Cadence.UNKNOWN).stream().filter(r->r.kind()==Kind.FILING).findFirst().orElseThrow();
        assertEquals("2027",annual.period());
        assertEquals(LocalDate.of(2028,3,31),annual.dueDate());
        assertEquals(LocalDate.of(2027,1,11),
            firstYear.stream().filter(r->r.kind()==Kind.STARTUP).findFirst().orElseThrow().dueDate());
        assertFalse(firstYear.stream().anyMatch(r->r.period().equals("2026-12")));
    }

    @Test void realFursDatesAndNonWorkingDays(){
        var rows=calculate(2026,LocalDate.of(2025,12,1),Cadence.MONTHLY);
        var advance=rows.stream().filter(r->r.key().equals("ADVANCE_MONTH-2026-11")).findFirst().orElseThrow();
        assertEquals(LocalDate.of(2026,12,20),advance.nominalDate());
        assertEquals(LocalDate.of(2026,12,21),advance.dueDate());
        var correction=rows.stream().filter(r->r.key().equals("OPSV-2026-07")).findFirst().orElseThrow();
        assertEquals(Category.CONDITIONAL,correction.category());
        assertEquals(LocalDate.of(2026,8,17),correction.dueDate());
        var info=rows.stream().filter(r->r.key().equals("POPSV-2026-09")).findFirst().orElseThrow();
        assertEquals(Category.INFORMATION,info.category());
        assertEquals(LocalDate.of(2026,10,10),info.dueDate());
        assertEquals(LocalDate.of(2026,4,7),nextWorkingDay(LocalDate.of(2026,4,6)));
        assertEquals(LocalDate.of(2027,1,4),nextWorkingDay(LocalDate.of(2027,1,1)));
        assertEquals(LocalDate.of(2026,8,17),nextWorkingDay(LocalDate.of(2026,8,15)));
    }

    @Test void quarterlyAndMonthlyAreNotMixed(){
        var q=calculate(2027,LocalDate.of(2026,11,15),Cadence.QUARTERLY);
        var fourth=q.stream().filter(r->r.key().equals("ADVANCE_QUARTER-2026-Q4")).findFirst().orElseThrow();
        assertEquals(LocalDate.of(2027,1,20),fourth.dueDate());
        assertEquals(4,q.stream().filter(r->r.kind()==Kind.ADVANCE_QUARTER).count());
        assertTrue(q.stream().noneMatch(r->r.kind()==Kind.ADVANCE_MONTH));
        assertTrue(calculate(2027,null,Cadence.QUARTERLY).isEmpty());
    }
}
