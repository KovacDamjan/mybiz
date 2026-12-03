package si.mybiz.invoices;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

final class CreditAmounts {
    private CreditAmounts() {}
    record OriginalLine(int position,String description,String unit,BigDecimal quantity,BigDecimal maximum) {}

    static List<OriginalLine> originalLines(JsonNode source,String mode) {
        if(!"1".equals(source.path("schemaVersion").asText())||!mode.equals(source.path("mode").asText())
            || !"EUR".equals(source.path("currency").asText())||!"SI".equals(source.path("buyer").path("country").asText())
            || !"BANK_TRANSFER".equals(source.path("paymentMethod").asText())||!source.path("lines").isArray()
            || source.path("lines").isEmpty()
            || ("OFFICIAL".equals(mode)&&!"SI_SMALL_BUSINESS_EXEMPT".equals(source.path("vatStatus").asText())))throw unsupported();
        var discount=decimal(source,"documentDiscount",2);
        if(discount.compareTo(BigDecimal.valueOf(100))>0)throw unsupported();
        var total=decimal(source,"total",2);
        if(total.signum()<=0)throw unsupported();
        var subtotal=BigDecimal.ZERO;
        var previous=BigDecimal.ZERO;
        var rows=new ArrayList<OriginalLine>();
        for(var line:source.path("lines")) {
            var quantity=decimal(line,"quantity",4);
            var description=line.path("description").asText();
            var unit=line.path("unit").asText();
            if(quantity.signum()<=0||description.isBlank()||unit.isBlank())throw unsupported();
            subtotal=subtotal.add(decimal(line,"amount",2));
            var after=InvoiceAmounts.discounted(subtotal,discount);
            rows.add(new OriginalLine(rows.size(),description,unit,quantity,after.subtract(previous)));
            previous=after;
        }
        // Differences of cumulative rounded values sum exactly to the amount on the source.
        if(previous.compareTo(total)!=0)throw unsupported();
        return List.copyOf(rows);
    }

    static BigDecimal forQuantity(OriginalLine original,BigDecimal quantity) {
        if(quantity==null||quantity.scale()<0||quantity.scale()>4||quantity.signum()<=0||
            quantity.compareTo(original.quantity())>0)throw new IllegalArgumentException("Invalid credited quantity");
        return original.maximum().multiply(quantity).divide(original.quantity(),2,RoundingMode.HALF_UP);
    }

    private static BigDecimal decimal(JsonNode node,String key,int scale) {
        try {
            var raw=node.path(key).asText();
            if(raw.length()>28||!raw.matches("[0-9]+(?:[.][0-9]+)?"))throw unsupported();
            var val=new BigDecimal(raw);
            if(val.scale()>scale)throw unsupported();
            return val;
        }catch(NumberFormatException ex){throw unsupported();}
    }

    private static IllegalArgumentException unsupported(){return new IllegalArgumentException("Unsupported or inconsistent source snapshot");}
}
