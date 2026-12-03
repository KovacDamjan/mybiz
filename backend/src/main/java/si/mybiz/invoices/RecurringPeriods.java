package si.mybiz.invoices;

import java.time.LocalDate;
import java.time.YearMonth;

final class RecurringPeriods {
    private RecurringPeriods() {}

    static boolean validInterval(int months){return months==1||months==3||months==6||months==12;}

    static LocalDate next(LocalDate anchor,LocalDate current,int months) {
        if(!validInterval(months))throw new IllegalArgumentException("Invalid interval");
        var target=YearMonth.from(current).plusMonths(months);
        return target.getYear()>9999?null:target.atDay(Math.min(anchor.getDayOfMonth(),target.lengthOfMonth()));
    }

    static boolean due(LocalDate period,LocalDate end,LocalDate today){
        return period!=null&&!period.isAfter(today)&&(end==null||!period.isAfter(end));
    }
}
