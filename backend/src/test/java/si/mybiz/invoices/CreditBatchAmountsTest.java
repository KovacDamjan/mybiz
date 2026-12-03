package si.mybiz.invoices;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CreditBatchAmountsTest {
    private static CreditAmounts.OriginalLine source(int pos,String qty,String total) {
        return new CreditAmounts.OriginalLine(pos,"Work","hour",new BigDecimal(qty),new BigDecimal(total));
    }

    private static CreditBatchAmounts.Candidate draft(int pos,String qty) {
        return new CreditBatchAmounts.Candidate(UUID.randomUUID(),Map.of(pos,new BigDecimal(qty)));
    }

    @Test void splitCentsTelescopeToExactOriginalAmount() {
        var line=List.of(source(0,"2.5000","1.55"));
        var first=draft(0,"1.2500");
        var second=draft(0,"1.2500");
        var result=CreditBatchAmounts.preview(line,List.of(first,second));
        assertEquals(CreditBatchAmounts.Result.WITHIN_LIMIT,result.result());
        assertEquals(List.of(new CreditBatchAmounts.Credit(first.id(),"0.78"),
            new CreditBatchAmounts.Credit(second.id(),"0.77")),result.credits());
        assertEquals("1.55",result.total());
        assertEquals("0.00",result.remaining());
        var reversed=CreditBatchAmounts.preview(line,List.of(second,first));
        assertEquals(result.total(),reversed.total());
        assertEquals(second.id(),reversed.credits().getFirst().id());
        assertEquals("0.78",reversed.credits().getFirst().amount());
    }

    @Test void excessOnAnIndividualLineRejectsWholeBatchEvenWithUnusedValueElsewhere() {
        var lines=List.of(source(0,"1","1.00"),source(1,"10","100.00"));
        var over=draft(0,"0.5001");
        var result=CreditBatchAmounts.preview(lines,List.of(draft(0,"0.5"),over));
        assertEquals(CreditBatchAmounts.Result.OVER_QUANTITY,result.result());
        assertEquals(over.id(),result.rejectedDraft());
        assertEquals(0,result.sourcePosition());
        assertTrue(result.credits().isEmpty());
        assertNull(result.total());
    }

    @Test void centCannotBeCreditedTwiceAndLargePreciseTotalsAreNotConvertedToFloat() {
        var cent=List.of(source(0,"2","0.01"));
        assertEquals(CreditBatchAmounts.Result.ZERO_AMOUNT,
            CreditBatchAmounts.preview(cent,List.of(draft(0,"1"),draft(0,"1"))).result());
        var high=List.of(source(0,"3.0000","9007199254740993.01"));
        var result=CreditBatchAmounts.preview(high,List.of(draft(0,"1"),draft(0,"1"),draft(0,"1")));
        assertEquals("9007199254740993.01",result.total());
        assertEquals("0.00",result.remaining());
    }
}
