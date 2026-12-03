package si.mybiz.tax;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

final class SlovenianObligations {
    static final int FIRST_YEAR=2026,LAST_YEAR=2028;
    static final String VERSION="si-regular-2026-12-03";
    private static final String FILING="https://edavki.durs.si/EdavkiPortal/openportal/CommonPages/Opdynp/PageD.aspx?category=introduction_submissioncalendar";
    private static final String START="https://edavki.durs.si/EdavkiPortal/openportal/CommonPages/Opdynp/PageD.aspx?category=dohodek_iz_dejavnosti_zacetek_fod";
    private static final String SOCIAL="https://www.fu.gov.si/poslovni_dogodki_podjetja/prispevki_za_socialno_varnost_za_zavarovanca_osebo_ki_opravlja_dejavnost_kot_postranski_poklic/";
    private static final String ADVANCES="https://www.fu.gov.si/davki_in_druge_dajatve/podrocja/dohodnina/dohodnina_dohodek_iz_dejavnosti/";
    private static final Set<MonthDay> NON_WORKING=Set.of(MonthDay.of(1,1),MonthDay.of(1,2),MonthDay.of(2,8),
        MonthDay.of(4,27),MonthDay.of(5,1),MonthDay.of(5,2),MonthDay.of(6,25),MonthDay.of(8,15),
        MonthDay.of(10,31),MonthDay.of(11,1),MonthDay.of(12,25),MonthDay.of(12,26));

    enum Cadence { UNKNOWN,NONE,MONTHLY,QUARTERLY }
    enum Kind { STARTUP,FILING,POPSV,OPSV,CONTRIBUTIONS,ADVANCE_MONTH,ADVANCE_QUARTER }
    enum Category { INFORMATION,CONDITIONAL,DUE }
    record Task(String key,Kind kind,Category category,String period,LocalDate nominalDate,LocalDate dueDate,String source) {}

    static List<Task> calculate(int dueYear,LocalDate started,Cadence cadence){
        if(started==null)return List.of();
        var tasks=new ArrayList<Task>();
        LocalDate startup=started.plusDays(8);
        add(tasks,dueYear,Kind.STARTUP,Category.DUE,started.toString(),startup,START);
        int prior=dueYear-1;
        if(!started.isAfter(LocalDate.of(prior,12,31))) {
            add(tasks,dueYear,Kind.FILING,Category.DUE,String.valueOf(prior),LocalDate.of(dueYear,3,31),FILING);
        }
        // December of the previous contribution/assessment period is payable in January.
        for(int i=0;i<12;i++){
            var month=YearMonth.of(prior,12).plusMonths(i);
            if(started.isAfter(month.atEndOfMonth()))continue;
            var next=month.plusMonths(1);
            String period=month.toString();
            add(tasks,dueYear,Kind.POPSV,Category.INFORMATION,period,next.atDay(10),SOCIAL);
            add(tasks,dueYear,Kind.OPSV,Category.CONDITIONAL,period,next.atDay(15),SOCIAL);
            add(tasks,dueYear,Kind.CONTRIBUTIONS,Category.DUE,period,next.atDay(20),SOCIAL);
            if(cadence==Cadence.MONTHLY)add(tasks,dueYear,Kind.ADVANCE_MONTH,Category.DUE,period,next.atDay(20),ADVANCES);
            if(cadence==Cadence.QUARTERLY&&month.getMonthValue()%3==0) {
                String quarter=month.getYear()+"-Q"+month.getMonthValue()/3;
                add(tasks,dueYear,Kind.ADVANCE_QUARTER,Category.DUE,quarter,next.atDay(20),ADVANCES);
            }
        }
        return tasks.stream().sorted(Comparator.comparing(Task::dueDate).thenComparing(Task::kind)).toList();
    }

    private static void add(List<Task> tasks,int year,Kind kind,Category category,String period,LocalDate nominal,String source){
        // POPSV is information from FURS, not the owner's filing deadline.
        LocalDate due=category==Category.INFORMATION?nominal:nextWorkingDay(nominal);
        if(due.getYear()==year)tasks.add(new Task(kind.name()+"-"+period,kind,category,period,nominal,due,source));
    }

    static LocalDate nextWorkingDay(LocalDate day){
        while(day.getDayOfWeek()==DayOfWeek.SATURDAY||day.getDayOfWeek()==DayOfWeek.SUNDAY
                ||NON_WORKING.contains(MonthDay.from(day))||day.equals(easter(day.getYear()).plusDays(1)))day=day.plusDays(1);
        return day;
    }

    // Gregorian computus; Easter Sunday and Pentecost always fall on Sunday.
    private static LocalDate easter(int year){
        int a=year%19,b=year/100,c=year%100,d=b/4,e=b%4,f=(b+8)/25,g=(b-f+1)/3;
        int h=(19*a+b-d-g+15)%30,i=c/4,k=c%4,l=(32+2*e+2*i-h-k)%7,m=(a+11*h+22*l)/451;
        int value=h+l-7*m+114;
        return LocalDate.of(year,value/31,value%31+1);
    }
}
