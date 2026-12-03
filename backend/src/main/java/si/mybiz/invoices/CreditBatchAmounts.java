package si.mybiz.invoices;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A read-only simulation, never a posting or reservation. */
final class CreditBatchAmounts {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private CreditBatchAmounts() {}
    enum Result { WITHIN_LIMIT, OVER_QUANTITY, ZERO_AMOUNT }
    record Candidate(UUID id,Map<Integer,BigDecimal> quantities) {}
    record Credit(UUID id,String amount) {}
    record Preview(Result result,UUID rejectedDraft,Integer sourcePosition,List<Credit> credits,String total,String remaining) {}

    static Preview preview(List<CreditAmounts.OriginalLine> original,List<Candidate> drafts) {
        var used=new BigDecimal[original.size()];
        java.util.Arrays.fill(used,BigDecimal.ZERO);
        var credits=new ArrayList<Credit>();
        BigDecimal total=ZERO;
        for(var draft:drafts) {
            BigDecimal amount=ZERO;
            for(var selection:draft.quantities().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()){
                int pos=selection.getKey();
                if(pos<0||pos>=original.size())throw new IllegalArgumentException("Invalid stored source position");
                var qty=selection.getValue();
                if(qty.signum()<=0||qty.scale()<0||qty.scale()>4)throw new IllegalArgumentException("Invalid stored credit quantity");
                var line=original.get(pos);
                var after=used[pos].add(qty);
                if(after.compareTo(line.quantity())>0)return rejected(Result.OVER_QUANTITY,draft.id(),pos);
                amount=amount.add(entitlement(line,after).subtract(entitlement(line,used[pos])));
                used[pos]=after;
            }
            if(amount.signum()==0)return rejected(Result.ZERO_AMOUNT,draft.id(),null);
            total=total.add(amount);
            credits.add(new Credit(draft.id(),amount.toPlainString()));
        }
        var originalTotal=original.stream().map(CreditAmounts.OriginalLine::maximum).reduce(ZERO,BigDecimal::add);
        return new Preview(Result.WITHIN_LIMIT,null,null,List.copyOf(credits),total.toPlainString(),
            originalTotal.subtract(total).toPlainString());
    }

    private static BigDecimal entitlement(CreditAmounts.OriginalLine line,BigDecimal quantity) {
        return line.maximum().multiply(quantity).divide(line.quantity(),2,RoundingMode.HALF_UP);
    }

    private static Preview rejected(Result reason,UUID draft,Integer line) {
        return new Preview(reason,draft,line,List.of(),null,null);
    }
}
