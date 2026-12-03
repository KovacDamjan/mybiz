package si.mybiz.invoices;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class CreditNoteSamplePdfTest {
    private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID INVOICE = UUID.fromString("00000000-0000-0000-0000-000000000014");
    private static final LocalDate DATE = LocalDate.of(2026,12,3);
    private static final String ORIGINAL = "SAMPLE-2026-42";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static BigDecimal bd(String value){return new BigDecimal(value);}

    private InvoicePdfRenderer.BookedData fixture(int copies, String mode) {
        var lines = new ArrayList<Map<String,String>>();
        for(int i=1;i<=copies;i++)lines.add(Map.of(
            "description","Računalniško vzdrževanje – postavka "+i,
            "unit","ura","quantity","2.5000","price","0.6200","discount","0.00","amount","1.55"));
        var result=new LinkedHashMap<String,Object>();
        result.put("mode",mode);result.put("schemaVersion",1);result.put("vatAttestationId",5);
        result.put("currency","EUR");result.put("paymentMethod","BANK_TRANSFER");
        result.put("vatStatus","SI_SMALL_BUSINESS_EXEMPT");result.put("issuedOn",DATE.toString());
        result.put("serviceDate","2026-12-01");result.put("dueDate","2026-12-13");
        result.put("buyer",Map.of("name","Vzorčni kupec Šumnik","country","SI",
            "address","Vzorčna ulica 2","postalCode","1000","city","Ljubljana"));
        result.put("seller",Map.of("name","Vzorec ČŽŠ d.o.o.","iban","si56 1910 0000 0123 438",
            "address","Vzorčna ulica 1","postalCode","1000","city","Ljubljana","taxNumber","12345678"));
        result.put("documentDiscount","0.00");
        result.put("total",bd("1.55").multiply(BigDecimal.valueOf(copies)).toPlainString());
        result.put("lines",lines);
        return new InvoicePdfRenderer.BookedData(2026,42,DATE,5,JSON.writeValueAsString(result));
    }

    private CreditNoteSamplePdf.Capture capture(InvoicePdfRenderer.BookedData source, String ref,
            String hash, List<CreditNoteSamplePdf.Change> rows, String total) {
        return new CreditNoteSamplePdf.Capture(ORG,INVOICE,ref,
            hash==null?CreditNoteSamplePdf.fingerprint(source.snapshot()):hash,DATE.plusDays(2),
            "Vzorčni popravek obsega storitve",2,rows,bd(total));
    }

    @Test void showsExactSecondHalfCentAndOriginalReferenceInTwoLanguages() throws Exception {
        var source=fixture(1,"OFFICIAL");
        var frozen=capture(source,ORIGINAL,null,List.of(
            new CreditNoteSamplePdf.Change(0,bd("1.2500"),bd("1.2500"),bd("0.77"))),"0.77");
        for(boolean sl:new boolean[]{true,false}){
            var bytes=CreditNoteSamplePdf.render(ORG,INVOICE,source,frozen,sl);
            try(var doc=Loader.loadPDF(bytes)){
                assertEquals(1,doc.getNumberOfPages());
                var text=new PDFTextStripper().getText(doc);
                assertTrue(text.contains(ORIGINAL)&&text.contains("SAMPLE-CN-2"));
                assertTrue(text.contains(sl?"Ni veljaven dobropis":"Not a valid credit note"));
                assertTrue(text.contains(sl?"Skupaj zmanjšanje: 0,77 EUR":"Total reduction: 0.77 EUR"));
                assertTrue(text.contains(sl?"1,25 ura":"1.25 ura"));
                assertTrue(text.contains(sl?"Prvotni račun":"Original invoice"));
                assertTrue(text.contains(sl?"5. 12. 2026":"2026-12-05"));
                assertTrue(text.contains("Vzorčni kupec Šumnik")&&text.contains("Računalniško vzdrževanje"));
                assertFalse(text.contains("SI56")||text.contains("0.78")||text.contains("0,78"));
            }
            var directory=System.getenv("MYBIZ_SAMPLE_CREDIT_DIRECTORY");
            if(directory!=null)Files.write(Path.of(directory).resolve(sl?"credit-sl.pdf":"credit-en.pdf"),bytes);
        }
    }

    @Test void everyContinuationShowsWarningAndOriginal() throws Exception {
        var source=fixture(64,"OFFICIAL");
        var changes=new ArrayList<CreditNoteSamplePdf.Change>();
        for(int p=0;p<64;p++)changes.add(new CreditNoteSamplePdf.Change(p,bd("2.50"),bd("0"),bd("1.55")));
        var frozen=capture(source,ORIGINAL,null,changes,"99.20");
        try(var doc=Loader.loadPDF(CreditNoteSamplePdf.render(ORG,INVOICE,source,frozen,true))){
            assertTrue(doc.getNumberOfPages()>2);
            var all=new PDFTextStripper().getText(doc);
            assertTrue(all.contains("postavka 64")&&all.contains("99,20 EUR"));
            for(int i=1;i<=doc.getNumberOfPages();i++){
                var perPage=new PDFTextStripper();
                perPage.setStartPage(i);perPage.setEndPage(i);
                var content=perPage.getText(doc);
                assertTrue(content.contains("VZOREC DOBROPISA")&&content.contains(ORIGINAL));
            }
        }
    }

    @Test void refusesMismatchedCaptureAndArithmetic() {
        var source=fixture(1,"OFFICIAL");
        var right=new CreditNoteSamplePdf.Change(0,bd("1.25"),bd("1.25"),bd("0.77"));
        var okay=capture(source,ORIGINAL,null,List.of(right),"0.77");
        assertThrows(IllegalArgumentException.class,()->CreditNoteSamplePdf.render(ORG,UUID.randomUUID(),source,okay,true));
        assertThrows(IllegalArgumentException.class,()->CreditNoteSamplePdf.render(UUID.randomUUID(),INVOICE,source,okay,true));
        var test=fixture(1,"TEST");
        assertThrows(IllegalArgumentException.class,()->CreditNoteSamplePdf.render(ORG,INVOICE,test,
            capture(test,ORIGINAL,null,List.of(right),"0.77"),true));
        for(var bad:List.of(
                capture(source,"SAMPLE-2026-88",null,List.of(right),"0.77"),
                capture(source,ORIGINAL,"0".repeat(64),List.of(right),"0.77"),
                capture(source,ORIGINAL,null,List.of(right),"0.78"),
                capture(source,ORIGINAL,null,List.of(right,right),"1.54"),
                capture(source,ORIGINAL,null,List.of(new CreditNoteSamplePdf.Change(0,bd("1.25"),bd("1.251"),bd("0.77"))),"0.77"),
                capture(source,ORIGINAL,null,List.of(new CreditNoteSamplePdf.Change(0,bd("1.25"),bd("1.25"),bd("0.78"))),"0.78"))){
            assertThrows(IllegalArgumentException.class,()->CreditNoteSamplePdf.render(ORG,INVOICE,source,bad,true));
        }
    }
}
