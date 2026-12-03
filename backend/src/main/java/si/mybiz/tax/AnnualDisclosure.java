package si.mybiz.tax;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Local evidence for Annex 16. Never classifies a customer or prepares a filing. */
public final class AnnualDisclosure {
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    public enum Choice { NONE, DECLARED }
    public enum Kind { A, B, C }
    public record Entry(String name,String taxId,Kind kind,String amount,String source) {}
    public record Input(Choice choice,String source,List<Entry> entries) {}
    public record Totals(String a,String b,String c,String total) {}

    private AnnualDisclosure() {}

    static Input normalize(Input input) {
        if(input==null)return null;
        if(input.choice()==null)throw bad();
        var rows=input.entries()==null?List.<Entry>of():input.entries();
        if(rows.size()>120)throw bad();
        String source=line(input.source(),400);
        if(input.choice()==Choice.NONE){
            if(!rows.isEmpty())throw bad();
            return new Input(Choice.NONE,source,List.of());
        }
        var entries=new ArrayList<Entry>();
        var ids=new HashSet<String>();
        for(var row:rows){
            if(row==null||row.kind()==null)throw bad();
            var name=line(row.name(),160);
            var id=line(row.taxId(),8);
            var evidence=line(row.source(),400);
            if(name.isBlank()||!id.matches("[1-9][0-9]{7}")||!ids.add(id)||evidence.isBlank()
                ||row.amount()==null||!row.amount().matches("[0-9]{1,18}(\\.[0-9]{1,2})?"))throw bad();
            var amount=new BigDecimal(row.amount()).setScale(2);
            if(amount.signum()<=0)throw bad();
            entries.add(new Entry(name,id,row.kind(),amount.toPlainString(),evidence));
        }
        return new Input(Choice.DECLARED,"",List.copyOf(entries));
    }

    static boolean complete(Input input) {
        return input!=null&&(input.choice()==Choice.NONE?!input.source().isBlank():!input.entries().isEmpty());
    }

    static Totals totals(Input input) {
        if(!complete(input))return null;
        var values=new BigDecimal[]{ZERO,ZERO,ZERO};
        for(var row:input.entries()){
            int pos=row.kind().ordinal();
            values[pos]=values[pos].add(new BigDecimal(row.amount()));
        }
        return new Totals(values[0].toPlainString(),values[1].toPlainString(),
            values[2].toPlainString(),values[0].add(values[1]).add(values[2]).toPlainString());
    }

    private static String line(String value,int max) {
        if(value==null)return "";
        if(value.length()>max||value.codePoints().anyMatch(c->Character.isISOControl(c)
            ||Character.getType(c)==Character.FORMAT||c==0x2028||c==0x2029))throw bad();
        return Normalizer.normalize(value.strip(),Normalizer.Form.NFC);
    }
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid disclosure");}
}
