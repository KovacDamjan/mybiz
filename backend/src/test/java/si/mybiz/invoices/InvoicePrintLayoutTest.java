package si.mybiz.invoices;

import static org.junit.jupiter.api.Assertions.*;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class InvoicePrintLayoutTest {
    private final InvoicePdfRenderer renderer=new InvoicePdfRenderer(new ObjectMapper());
    private static final String ONE_LINE="""
        {"mode":"DRAFT","draftDate":"2027-01-03","serviceDate":"2027-01-02","dueDate":"2027-01-18",
         "notes":"Dogovorjena storitev za januar.","documentDiscount":"0.00","total":"1200.00",
         "seller":{"name":"Vzorčni studio Javor","address":"Vzorčna cesta 1","postalCode":"3320","city":"Velenje",
                   "taxNumber":"12345678","iban":"SI83000000000000097"},
         "buyer":{"name":"Vzorčno podjetje za informacijske rešitve d.o.o.","address":"Ulica vzorca 14",
                  "postalCode":"1000","city":"Ljubljana","taxNumber":"12345679","registrationNumber":"1234567000"},
         "lines":[{"description":"Razvoj programske opreme","unit":"1","quantity":"60.0000","price":"20.0000",
                   "discount":"0.00","amount":"1200.00"}]}
        """;

    @Test void draftUsesTheInvoiceLayoutWithoutIssuanceOrPaymentDetails() throws Exception {
        for(boolean sl:new boolean[]{true,false}){
            var doc=renderer.renderDraft(ONE_LINE,sl);
            assertEquals("Osnutek_2027-01-03_Vzorčno-podjetje-za-informacijske-rešitve-d-o-o.pdf",doc.filename());
            try(var pdf=Loader.loadPDF(doc.bytes())){
                assertEquals(1,pdf.getNumberOfPages());
                var text=new PDFTextStripper().getText(pdf);
                for(String part: sl?new String[]{"OSNUTEK RAČUNA","Ni za plačilo","Brez številke","IZDAJATELJ","STRANKA","KOLIČINA","CENA / EN.","ZNESEK","20,00 EUR","Skupaj: 1200,00 EUR"}
                                      :new String[]{"INVOICE DRAFT","Do not pay","Unnumbered","ISSUER","CLIENT","QTY","UNIT PRICE","AMOUNT","20.00 EUR","Total: 1200.00 EUR"})
                    assertTrue(text.contains(part),text);
                assertTrue(text.contains("Vzorčno podjetje")&&text.contains("Razvoj programske opreme"));
                assertFalse(text.contains("TEST-")||text.contains("IBAN:")||text.contains("20,0000"));
            }
        }
    }

    @Test void reviewedUsesSameTablePlusNumberAndPaymentBlock() throws Exception {
        var sample=ONE_LINE.replace("\"mode\":\"DRAFT\"", """
            "mode":"TEST","number":"TEST-2027-1","issuedOn":"2027-01-03",
            "vatStatus":"SI_SMALL_BUSINESS_EXEMPT","reviewFingerprint":"%s"
            """.formatted("1".repeat(64)).strip());
        var doc=renderer.renderTest(sample,true);
        try(var pdf=Loader.loadPDF(doc.bytes())){
            assertEquals(1,pdf.getNumberOfPages());
            var text=new PDFTextStripper().getText(pdf);
            for(String part: new String[]{"TESTNI RAČUN","TEST-2027-1","Ni veljaven račun","STRANKA","KOLIČINA","20,00 EUR",
                         "Za plačilo: 1200,00 EUR","IBAN: SI83000000000000097","94. členu"})
                assertTrue(text.contains(part),text);
        }
        try(var pdf=Loader.loadPDF(renderer.renderTest(sample,false).bytes())){
            var text=new PDFTextStripper().getText(pdf);
            assertTrue(text.contains("ISSUER")&&text.contains("CLIENT")&&text.contains("TEST-2027-1"),text);
        }
    }

    @Test void decemberPeriodAndJanuaryIssueStaySeparateInBothLanguages() throws Exception {
        var ranged=ONE_LINE.replace("\"serviceDate\":\"2027-01-02\"",
            "\"serviceStartDate\":\"2026-12-01\",\"serviceDate\":\"2026-12-31\"");
        var sample=ranged.replace("\"mode\":\"DRAFT\"", """
            "mode":"TEST","number":"TEST-2027-1","issuedOn":"2027-01-02",
            "vatStatus":"SI_SMALL_BUSINESS_EXEMPT","reviewFingerprint":"%s"
            """.formatted("1".repeat(64)).strip());
        for(boolean sl:new boolean[]{true,false}){
            for(var doc:new InvoicePdfRenderer.Document[]{renderer.renderDraft(ranged,sl),renderer.renderTest(sample,sl)}){
                try(var pdf=Loader.loadPDF(doc.bytes())){
                    var text=new PDFTextStripper().getText(pdf);
                    assertTrue(text.contains(sl?"OBDOBJE STORITVE":"SERVICE PERIOD"),text);
                    assertTrue(text.contains(sl?"1. 12. 2026":"2026-12-01"),text);
                    assertTrue(text.contains(sl?"31. 12. 2026":"2026-12-31"),text);
                    assertTrue(text.contains(sl?"2027":"2027-01"),text);
                }
            }
        }
    }

    @Test void longDraftRepeatsWarningAndTableOnContinuationPages() throws Exception {
        var rowStart=ONE_LINE.indexOf("[{")+1;
        var rowEnd=ONE_LINE.indexOf("}]",rowStart)+1;
        var row=ONE_LINE.substring(rowStart,rowEnd);
        var lines=java.util.stream.IntStream.rangeClosed(1,63)
            .mapToObj(i->row.replace("Razvoj programske opreme","Razvoj programske opreme: postavka "+i))
            .collect(java.util.stream.Collectors.joining(","));
        var document=ONE_LINE.substring(0,rowStart)+lines+ONE_LINE.substring(rowEnd);
        try(var pdf=Loader.loadPDF(renderer.renderDraft(document,true).bytes())){
            assertTrue(pdf.getNumberOfPages()>=3);
            var stripper=new PDFTextStripper();
            for(int page=1; page<=pdf.getNumberOfPages();page++){
                stripper.setStartPage(page);stripper.setEndPage(page);
                var content=stripper.getText(pdf);
                assertTrue(content.contains("OSNUTEK RAČUNA")&&content.contains("Ni za plačilo"),content);
                if(page<pdf.getNumberOfPages())assertTrue(content.contains("KOLIČINA"),content);
            }
            stripper.setStartPage(1);stripper.setEndPage(pdf.getNumberOfPages());
            assertTrue(stripper.getText(pdf).contains("postavka 63"));
        }
    }

}
