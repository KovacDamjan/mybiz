package si.mybiz.invoices;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class QuotePdfTest {
    private final ObjectMapper json=new ObjectMapper();
    private final InvoicePdfRenderer pdf=new InvoicePdfRenderer(json);
    private final UUID id=UUID.fromString("12345678-39e1-4dbc-a286-5ac468282fc7");

    private String fixture(String mode,int count) {
        var lines=new ArrayList<Map<String,String>>();
        for(int i=1;i<=count;i++)lines.add(Map.of("description","Računalniško vzdrževanje – postavka "+i,
            "unit","ura","quantity","1.0000","price","20.0000","discount","5.00","amount","19.00"));
        var result=new LinkedHashMap<String,Object>();
        result.put("mode",mode);result.put("quoteDate","2026-12-03");result.put("validThrough","2027-01-02");
        result.put("buyer",Map.of("name","Atelje Šumnik","country","SI"));
        result.put("seller",Map.of("name","Studio ČŽŠ","address","Vzorčna ulica 1"));
        result.put("documentDiscount","0.00");result.put("total",count*19+".00");result.put("lines",lines);
        result.put("notes","Opomba: izmišljeni podatki.");
        return json.writeValueAsString(result);
    }

    @Test void quoteHasDatesExactAmountsAndANotInvoiceLabelOnEveryPage() throws Exception {
        var sl=pdf.renderQuote(fixture("QUOTE",51),id,2,true);
        assertEquals("ponudba-12345678-v2-sl.pdf",sl.filename());
        try(var doc=Loader.loadPDF(sl.bytes())) {
            assertTrue(doc.getNumberOfPages()>2);
            var all=new PDFTextStripper().getText(doc);
            assertTrue(all.contains("Datum ponudbe: 3. 12. 2026"));
            assertTrue(all.contains("Velja do: 2. 1. 2027"));
            assertTrue(all.contains("Skupaj: 969,00 EUR"));
            assertTrue(all.contains("postavka 51"));
            for(int page=1;page<=doc.getNumberOfPages();page++){
                var text=new PDFTextStripper();text.setStartPage(page);text.setEndPage(page);
                assertTrue(text.getText(doc).contains("Informativna ponudba, ni račun"));
            }
        }
        var en=pdf.renderQuote(fixture("QUOTE",1),id,2,false);
        assertEquals("quote-12345678-v2-en.pdf",en.filename());
        try(var doc=Loader.loadPDF(en.bytes())) {
            var text=new PDFTextStripper().getText(doc);
            assertTrue(text.contains("This quote is not an invoice"));
            assertTrue(text.contains("Valid through: 2027-01-02"));
            assertTrue(text.contains("Atelje Šumnik"));
            assertTrue(text.contains("Total: 19.00 EUR"));
            assertFalse(text.contains("Service date"));
        }
    }

    @Test void rejectsInvoiceModesAndIncompleteQuotes() {
        for(var mode:java.util.List.of("TEST","OFFICIAL","PREVIEW"))
            assertThrows(IllegalArgumentException.class,()->pdf.renderQuote(fixture(mode,1),id,1,true));
        assertThrows(IllegalArgumentException.class,()->pdf.renderQuote(fixture("QUOTE",0),id,1,true));
        assertThrows(IllegalArgumentException.class,()->pdf.renderQuote(fixture("QUOTE",1),id,0,true));
    }
}
