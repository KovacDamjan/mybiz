package si.mybiz.invoices;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class TestInvoicePdfTest {
    private final ObjectMapper json=new ObjectMapper();
    private final TestInvoicePdf renderer=new TestInvoicePdf(new InvoicePdfRenderer(json));

    private String fixture(int count) {
        var lines=new ArrayList<Map<String,String>>();
        for(int i=1;i<=count;i++) {
            lines.add(Map.of("description","Čiščenje – večvrstični opis\nŽoga in škatla, postavka "+i,
                "unit","kos","quantity","1.0000","price","12.3000","discount","0.00","amount","12.30"));
        }
        var snapshot=new LinkedHashMap<String,Object>();
        snapshot.put("mode","TEST");snapshot.put("number","TEST-2026-21");snapshot.put("issuedOn","2026-12-03");
        snapshot.put("draftDate","2026-12-01");snapshot.put("dueDate","2026-12-31");
        snapshot.put("buyer",Map.of("name","Testni kupec Šumnik","country","SI"));
        snapshot.put("seller",Map.of("name","Vzorec ČŽŠ d.o.o.","postalCode","1000","city","Ljubljana","iban","TEST"));
        snapshot.put("documentDiscount","0.00");snapshot.put("total","12.30");snapshot.put("lines",lines);
        snapshot.put("notes","Opomba: "+ "Č".repeat(220) +" – tiskovni preskus.");
        return json.writeValueAsString(snapshot);
    }

    @Test void repeatsWarningAndInvoiceNumberOnEveryPage() throws Exception {
        var result=renderer.render(fixture(55),true);
        assertEquals("TEST-2026-21_2026-12-03_Testni-kupec-Šumnik.pdf",result.filename());
        try(var doc=Loader.loadPDF(result.bytes())) {
            assertTrue(doc.getNumberOfPages()>2);
            var all=new PDFTextStripper().getText(doc);
            assertTrue(all.contains("Čiščenje"));
            assertTrue(all.contains("Žoga in škatla, postavka 55"));
            assertTrue(all.contains("12,30 EUR"));
            for(int page=1;page<=doc.getNumberOfPages();page++){
                var text=new PDFTextStripper();text.setStartPage(page);text.setEndPage(page);
                var content=text.getText(doc);
                assertTrue(content.contains("TEST-2026-21"));
                assertTrue(content.contains("Ni veljaven račun"));
                assertTrue(content.contains("Stran "+page));
            }
        }
        var target=System.getenv("MYBIZ_SAMPLE_PDF");
        if(target!=null)java.nio.file.Files.write(java.nio.file.Path.of(target),result.bytes());
    }

    @Test void englishLabelsKeepSlovenianNamesAndExactMoney() throws Exception {
        try(var doc=Loader.loadPDF(renderer.render(fixture(1),false).bytes())) {
            var text=new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Not a valid invoice"));
            assertTrue(text.contains("Testni kupec Šumnik"));
            assertTrue(text.contains("Total: 12.30 EUR"));
        }
    }

    @Test void rejectsNonTestDocuments() {
        assertThrows(IllegalArgumentException.class,()->renderer.render(
            fixture(1).replace("\"mode\":\"TEST\"","\"mode\":\"PRODUCTION\""),true));
    }
}
