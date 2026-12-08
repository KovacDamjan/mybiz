package si.mybiz.reports;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

@RestController
@RequestMapping("/api/v1/organizations/{org}/reports/annual")
public class AnnualReportController {
    private static final ZoneId LJUBLJANA=ZoneId.of("Europe/Ljubljana");
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    private final JdbcTemplate db;
    private final OrganizationAccess access;

    public AnnualReportController(JdbcTemplate db,OrganizationAccess access) {
        this.db=db;
        this.access=access;
    }

    private record Values(BigDecimal invoiced,BigDecimal received,BigDecimal expenses) {
        Values add(Values other) {
            return new Values(invoiced.add(other.invoiced),received.add(other.received),expenses.add(other.expenses));
        }

        Totals formatted() {
            return new Totals(money(invoiced),money(received),money(expenses));
        }

        private static String money(BigDecimal value) {
            return value.setScale(2).toPlainString();
        }
    }

    private record MonthValues(int month,Values values) {}
    public record Totals(String invoiced,String received,String recordedExpenses) {}
    public record Month(int month,Totals amounts) {}
    public record AnnualReport(int year,String currency,Totals totals,List<Month> months) {}

    @GetMapping
    public ResponseEntity<AnnualReport> annual(Principal user,@PathVariable UUID org,@RequestParam(required=false) Integer year) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(load(user,org,year));
    }

    public record IssuedInvoice(UUID id,String reference,String buyer,LocalDate issuedOn,String grossTotal) {}
    public record IssuedPage(List<IssuedInvoice> rows,boolean hasNext) {}

    @GetMapping("/issued")
    public ResponseEntity<IssuedPage> issued(Principal user,@PathVariable UUID org,@RequestParam int year,
            @RequestParam(defaultValue="0") int page) {
        access.require(user,org,false);
        if(year<1900||year>9998||page<0||page>10000)throw bad();
        LocalDate start=LocalDate.of(year,1,1);
        // Same immutable source, year and amount basis as the "Issued invoices" total.
        var rows=db.query("""
            select s.invoice_id,s.reference,s.buyer,s.issued_on,s.invoice_total
            from receivable_sources s
            join official_invoices i on i.organization_id=s.organization_id and i.draft_id=s.invoice_id
            where s.organization_id=? and s.source_mode='OFFICIAL' and s.issued_on>=? and s.issued_on<?
            order by s.issued_on desc,i.sequence_number desc,s.invoice_id limit 26 offset ?
            """,(rs,n)->new IssuedInvoice(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                rs.getObject(4,LocalDate.class),Values.money(rs.getBigDecimal(5))),org,start,start.plusYears(1),page*25);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new IssuedPage(rows.subList(0,Math.min(rows.size(),25)),rows.size()>25));
    }

    @GetMapping(value="/csv",produces="text/csv")
    public ResponseEntity<byte[]> export(Principal user,@PathVariable UUID org,@RequestParam Integer year,
            @RequestParam(defaultValue="sl") String locale) {
        if(!"sl".equals(locale)&&!"en".equals(locale))throw bad();
        var report=load(user,org,year);
        // Only fixed headings, calendar months and exact numeric data are exported.
        // No user-entered values can become spreadsheet formulas.
        boolean sl=locale.equals("sl");
        var csv=new StringBuilder("\ufeff");
        csv.append(sl?"Obdobje;Izdani računi EUR;Prejeta plačila EUR;Evidentirani stroški EUR\r\n":
            "Period,Booked invoices EUR,Payments received EUR,Recorded expenses EUR\r\n");
        for(var month:report.months()) {
            csvRow(csv,String.format(Locale.ROOT,"%04d-%02d",report.year(),month.month()),month.amounts(),sl);
        }
        csvRow(csv,sl?"Skupaj":"Total",report.totals(),sl);
        byte[] bytes=csv.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(new MediaType("text","csv",StandardCharsets.UTF_8)).contentLength(bytes.length)
            .header("Content-Disposition",ContentDisposition.attachment().filename("mybiz-"+year+"-business-"+locale+".csv").build().toString())
            .header("X-Content-Type-Options","nosniff").body(bytes);
    }

    @GetMapping(value="/xlsx",produces="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> exportWorkbook(Principal user,@PathVariable UUID org,@RequestParam Integer year,
            @RequestParam(defaultValue="sl") String locale) {
        if(!"sl".equals(locale)&&!"en".equals(locale))throw bad();
        var report=load(user,org,year);
        byte[] bytes=AnnualWorkbook.write(report,locale.equals("sl"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .contentLength(bytes.length)
            .header("Content-Disposition",ContentDisposition.attachment().filename("mybiz-"+year+"-business-"+locale+".xlsx").build().toString())
            .header("X-Content-Type-Options","nosniff").body(bytes);
    }

    private static void csvRow(StringBuilder csv,String label,Totals value,boolean sl) {
        char separator=sl?';':',';
        csv.append(label).append(separator).append(csvAmount(value.invoiced(),sl))
            .append(separator).append(csvAmount(value.received(),sl))
            .append(separator).append(csvAmount(value.recordedExpenses(),sl)).append("\r\n");
    }

    private static String csvAmount(String value,boolean sl) {
        return sl?value.replace('.',','):value;
    }

    private AnnualReport load(Principal user,UUID org,Integer selectedYear) {
        access.require(user,org,false);
        int year=selectedYear==null?LocalDate.now(LJUBLJANA).getYear():selectedYear;
        if(year<1900||year>9998)throw bad();
        LocalDate start=LocalDate.of(year,1,1),end=start.plusYears(1);
        // One statement gives all series a single PostgreSQL snapshot. Date ranges
        // are half-open and each series uses its own business date, not insertion time.
        var months=db.query("""
            with events as (
                select issued_on as day,'INVOICED' as kind,invoice_total as amount
                from receivable_sources where organization_id=? and source_mode='OFFICIAL' and issued_on>=? and issued_on<?
                union all
                select paid_on,'RECEIVED',amount from payment_receipts
                where organization_id=? and source_mode='OFFICIAL' and voided_at is null and paid_on>=? and paid_on<?
                union all
                select document_date,'EXPENSE',gross_amount from incoming_expenses
                where organization_id=? and archived_at is null and document_date>=? and document_date<?
            ), monthly as (
                select extract(month from day)::int as month,
                    sum(amount) filter (where kind='INVOICED') as invoiced,
                    sum(amount) filter (where kind='RECEIVED') as received,
                    sum(amount) filter (where kind='EXPENSE') as expenses
                from events group by 1
            )
            select bucket.month,coalesce(monthly.invoiced,0.00),coalesce(monthly.received,0.00),coalesce(monthly.expenses,0.00)
            from generate_series(1,12) as bucket(month) left join monthly using(month) order by bucket.month
            """,(rs,n)->new MonthValues(rs.getInt(1),new Values(rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getBigDecimal(4))),
            org,start,end,org,start,end,org,start,end);
        var total=months.stream().map(MonthValues::values).reduce(new Values(ZERO,ZERO,ZERO),Values::add);
        return new AnnualReport(year,"EUR",total.formatted(),
            months.stream().map(m->new Month(m.month,m.values.formatted())).toList());
    }

    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
}
