package si.mybiz.invoices;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecurringPeriodsTest {
    @Test void resumesTheOriginalDayAfterAShortMonthOrLeapDay() {
        var jan=LocalDate.of(2028,1,31);
        var feb=RecurringPeriods.next(jan,jan,1);
        assertEquals(LocalDate.of(2028,2,29),feb);
        assertEquals(LocalDate.of(2028,3,31),RecurringPeriods.next(jan,feb,1));
        var apr=RecurringPeriods.next(jan,jan,3);
        assertEquals(LocalDate.of(2028,4,30),apr);
        assertEquals(LocalDate.of(2028,7,31),RecurringPeriods.next(jan,apr,3));
        assertEquals(LocalDate.of(2029,2,28),RecurringPeriods.next(feb,feb,12));
        assertEquals(LocalDate.of(2032,2,29),RecurringPeriods.next(feb,LocalDate.of(2031,2,28),12));
        assertNull(RecurringPeriods.next(LocalDate.of(9999,12,31),LocalDate.of(9999,12,31),1));
    }

    @Test void cutoffIsInclusiveAndFutureDatesNeverGenerate() {
        var day=LocalDate.of(2026,12,31);
        assertTrue(RecurringPeriods.due(day,day,day));
        assertFalse(RecurringPeriods.due(day,day.minusDays(1),day));
        assertFalse(RecurringPeriods.due(day,day,day.minusDays(1)));
        assertFalse(RecurringPeriods.due(null,null,day));
        assertThrows(IllegalArgumentException.class,()->RecurringPeriods.next(day,day,2));
    }
}
