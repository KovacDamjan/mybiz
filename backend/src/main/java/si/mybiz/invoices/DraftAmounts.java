package si.mybiz.invoices;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class DraftAmounts {
    private DraftAmounts() {}
    record Prepared(List<Object[]> rows,BigDecimal discount,BigDecimal total,String notes) {}

    static Prepared prepare(UUID org,UUID id,String rawNotes,BigDecimal documentDiscount,List<InvoiceDraftController.Line> lines) {
        if(lines==null || lines.isEmpty())throw bad();
        String notes=field(rawNotes,10000,false);
        BigDecimal discount=decimal(documentDiscount,3,2,false,true);
        var rows = new ArrayList<Object[]>(lines.size());
        var subtotal = BigDecimal.ZERO;
        for (var line : lines) {
            if (line==null) throw bad();
            var quantity = decimal(line.quantity(), 8, 4, true, false);
            var price = decimal(line.price(), 12, 4, false, false);
            var lineDiscount = decimal(line.discount(), 3, 2, false, true);
            var amount = InvoiceAmounts.line(quantity, price, lineDiscount);
            rows.add(new Object[]{org,id,rows.size(),line.productId(),field(line.description(),10000,true),
                field(line.unit(),20,true),quantity,price,lineDiscount,amount});
            subtotal = subtotal.add(amount);
        }
        var total = InvoiceAmounts.discounted(subtotal, discount);
        if (total.precision()-total.scale()>22) throw bad();

        return new Prepared(rows,discount,total,notes);
    }

    private static BigDecimal decimal(BigDecimal value,int digits,int scale,boolean positive,boolean percent) {
        if (value==null || value.scale()<0 || value.scale()>scale || value.precision()-value.scale()>digits
            || value.signum()<(positive?1:0) || (percent && value.compareTo(BigDecimal.valueOf(100))>0)) throw bad();
        return value;
    }

    private static String field(String value,int max,boolean required) {
        var clean = value==null ? "" : value.strip();
        if (clean.length()>max || (required && clean.isEmpty())) throw bad();
        return clean;
    }

    private static ResponseStatusException bad() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid draft fields");
    }

}
