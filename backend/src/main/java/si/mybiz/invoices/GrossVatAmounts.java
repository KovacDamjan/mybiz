package si.mybiz.invoices;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** Java cross-check for the immutable SQL snapshot (not a second persisted calculation). */
final class GrossVatAmounts {
    private GrossVatAmounts() {}
    record Line(InvoiceVatRates.Code code,BigDecimal gross) {}
    record Bucket(InvoiceVatRates.Code code,BigDecimal rate,BigDecimal net,BigDecimal vat,BigDecimal gross) {}
    static BigDecimal rate(InvoiceVatRates.Code code) {
        return switch(code){
            case STANDARD_22 -> new BigDecimal("22");
            case REDUCED_9_5 -> new BigDecimal("9.5");
            case SUPER_REDUCED_5 -> new BigDecimal("5");
            case SMALL_BUSINESS_EXEMPT -> null;
        };
    }

    static List<Bucket> split(List<Line> lines,BigDecimal discount) {
        var grossByRate=new EnumMap<InvoiceVatRates.Code,BigDecimal>(InvoiceVatRates.Code.class);
        BigDecimal cumulative=BigDecimal.ZERO,prior=BigDecimal.ZERO;
        for(var line:lines){
            cumulative=cumulative.add(line.gross());
            var discounted=InvoiceAmounts.discounted(cumulative,discount);
            grossByRate.merge(line.code(),discounted.subtract(prior),BigDecimal::add);
            prior=discounted;
        }
        var result=new ArrayList<Bucket>();
        grossByRate.forEach((code,gross)->{
            var rate=rate(code);
            var vat=rate==null?new BigDecimal("0.00"):gross.multiply(rate).divide(BigDecimal.valueOf(100).add(rate),2,RoundingMode.HALF_UP);
            result.add(new Bucket(code,rate,gross.subtract(vat),vat,gross));
        });
        return List.copyOf(result);
    }
}
