package si.mybiz.invoices;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.NotFoundException;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.decoder.Decoder;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Mode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.junit.jupiter.api.Assertions.*;

class UpnQrTest {
    private static final Charset LATIN2=Charset.forName("ISO-8859-2");
    private static final ObjectMapper JSON=new ObjectMapper();
    // Checksum-only fixture with fictitious bank code 00000. No PDF persisted or exposed.
    private static final String EXPECTED="UPNQR\n\n\n\n\nŠola Čriček\nOb Žagi 2\n3000 Celje\n00000012005\n\n\n"
        +"SCVE\nPlačilo storitve 2026-42\n13.12.2026\nSI83000000000000097\nSI002026-42\nČrt Žagar s.p.\n"
        +"Šolska 1\n3320 Velenje\n167\n";

    private static ObjectNode snapshot() {
        return (ObjectNode)JSON.readTree("""
            {"schemaVersion":1,"mode":"OFFICIAL","vatStatus":"SI_SMALL_BUSINESS_EXEMPT","vatAttestationId":5,
             "currency":"EUR","paymentMethod":"BANK_TRANSFER","issuedOn":"2026-12-03","serviceDate":"2026-12-02",
             "dueDate":"2026-12-13","total":"120.05","documentDiscount":"0.00",
             "lines":[{"description":"Storitev","quantity":"1","unit":"ura","price":"120.05","amount":"120.05","discount":"0.00"}],
             "seller":{"iban":"si83 0000 0000 0000 097","name":"Črt Žagar s.p.","address":"Šolska 1","postalCode":"3320","city":"Velenje","taxNumber":"12345678"},
             "buyer":{"country":"SI","name":"Šola Čriček","address":"Ob Žagi 2","postalCode":"3000","city":"Celje"},
             "upn":{"reference":"SI002026-42","purposeCode":"SCVE","purpose":"Plačilo storitve 2026-42"}}
            """);
    }

    private ObjectNode block(ObjectNode doc,String key) { return (ObjectNode)doc.path(key); }

    @Test void matchesKnownPayloadAndEcibyteVersion() throws Exception {
        assertEquals(EXPECTED,UpnQr.payload(snapshot()));
        var qr=UpnQr.fromBookedSnapshot(snapshot());
        assertEquals(15,qr.getVersion().getVersionNumber());
        assertEquals(ErrorCorrectionLevel.M,qr.getECLevel());
        assertEquals(Mode.BYTE,qr.getMode());
        var decoded=new Decoder().decode(matrix(qr));
        assertEquals(EXPECTED,decoded.getText());
        var bits=new BitSource(decoded.getRawBytes());
        assertEquals(Mode.ECI.getBits(),bits.readBits(4));
        assertEquals(4,bits.readBits(8));
        assertEquals(Mode.BYTE.getBits(),bits.readBits(4));
        assertEquals(EXPECTED.length(),bits.readBits(16));
        for(byte b:EXPECTED.getBytes(LATIN2))assertEquals(b&255,bits.readBits(8));
    }

    @Test void pdfVectorProofDecodesAtTwoScalesButNeverAppearsInInvoiceSamples() throws Exception {
        var proof=new ByteArrayOutputStream();
        try(var pdf=new PDDocument()){
            var page=new PDPage();
            pdf.addPage(page);
            try(var stream=new PDPageContentStream(pdf,page)){
                stream.setNonStrokingColor(.25f,.31f,.29f);
                stream.addRect(30,40,150,12);
                stream.fill();
                UpnQr.draw(stream,UpnQr.fromBookedSnapshot(snapshot()),52,65);
            }
            pdf.save(proof);
        }
        try(var pdf=Loader.loadPDF(proof.toByteArray())){
            var renderer=new PDFRenderer(pdf);
            for(float dpi:new float[]{300,600}){
                var image=renderer.renderImageWithDPI(0,dpi);
                var result=assertDoesNotThrow(()->new QRCodeReader().decode(bitmap(image),
                    java.util.Map.of(com.google.zxing.DecodeHintType.TRY_HARDER,true)),"Could not decode at "+dpi);
                assertEquals(EXPECTED,result.getText());
                assertEquals("M",result.getResultMetadata().get(ResultMetadataType.ERROR_CORRECTION_LEVEL));
            }
        }

        var ready=snapshot();
        var renderer=new InvoicePdfRenderer(JSON);
        var booked=new InvoicePdfRenderer.BookedData(2026,42,java.time.LocalDate.of(2026,12,3),5,ready.toString());
        assertNoQr(renderer.renderBookedSample(booked,true).bytes());
        ready.put("mode","TEST").put("number","TEST-2026-42").put("draftDate","2026-12-02");
        assertNoQr(renderer.renderTest(ready.toString(),false).bytes());
        ready.put("mode","QUOTE").put("quoteDate","2026-12-02").put("validThrough","2026-12-13").remove("number");
        assertNoQr(renderer.renderQuote(ready.toString(),java.util.UUID.randomUUID(),1,true).bytes());
        ready.put("mode","PREVIEW").put("reviewFingerprint","ab".repeat(32));
        assertNoQr(renderer.renderReviewSample(ready.toString(),true).bytes());
    }

    @Test void completeInvoiceLayoutDisplaysExactlyThePaymentItEncodes() throws Exception {
        var document=snapshot();
        var renderer=new InvoicePdfRenderer(JSON);
        var issue=java.time.LocalDate.of(2026,12,3);
        // Long notes force the panel to move without separating the text and code.
        document.put("notes","Opomba za preizkus preloma strani. ".repeat(110));
        for(boolean sl:new boolean[]{true,false}){
            var ready=new InvoicePdfRenderer.BookedData(2026,42,issue,5,document.toString());
            var proof=renderer.renderSyntheticPaymentProof(ready,sl);
            assertEquals(sl?"UPN-REHEARSAL-2026-42-sl.pdf":"UPN-REHEARSAL-2026-42-en.pdf",proof.filename());
            try(var pdf=Loader.loadPDF(proof.bytes())){
                assertTrue(pdf.getNumberOfPages()>1);
                var strip=new org.apache.pdfbox.text.PDFTextStripper();
                strip.setStartPage(pdf.getNumberOfPages());strip.setEndPage(pdf.getNumberOfPages());
                var text=strip.getText(pdf);
                for(String field:java.util.List.of("Črt Žagar s.p.","SI83000000000000097","SI002026-42","Plačilo storitve 2026-42",
                    sl?"Znesek: 120,05 EUR":"Amount: 120.05 EUR",sl?"Rok: 13. 12. 2026":"Due: 2026-12-13",
                    sl?"NE PLAČUJ":"DO NOT PAY"))
                    assertTrue(text.contains(field),field);
                assertQuietSquare(pdf.getPage(pdf.getNumberOfPages()-1));
                var raster=new PDFRenderer(pdf);
                for(float dpi:new float[]{300,600}){
                    var image=raster.renderImageWithDPI(pdf.getNumberOfPages()-1,dpi);
                    var result=new QRCodeReader().decode(bitmap(image),
                        java.util.Map.of(com.google.zxing.DecodeHintType.TRY_HARDER,true));
                    assertEquals(EXPECTED,result.getText());
                    if(dpi==600)assertPrintedGeometry(image,result.getResultPoints());
                }
            }
        }
        // Passing another checksum-valid account must never produce a proof with a real transfer destination.
        block(document,"seller").put("iban","SI56191000000123438");
        var other=new InvoicePdfRenderer.BookedData(2026,42,issue,5,document.toString());
        assertThrows(IllegalArgumentException.class,()->renderer.renderSyntheticPaymentProof(other,true));
    }

    @Test void refusesUnverifiedOrUnrepresentableInstructions() {
        var values=java.util.Map.of(
            "mode",java.util.List.of("TEST","QUOTE","PREVIEW"),
            "currency",java.util.List.of("USD","","eur"),
            "paymentMethod",java.util.List.of("CASH",""),
            "dueDate",java.util.List.of("2026-02-30","", "03.12.2026"),
            "total",java.util.List.of("0.00","-0.01","12.001","1E2","1000000000.00","12.1"));
        values.forEach((key,options)->options.forEach(value->{
            var doc=snapshot().put(key,value);
            assertThrows(IllegalArgumentException.class,()->UpnQr.payload(doc),key+" "+value);
        }));
        var noReference=snapshot(); noReference.remove("upn");
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(noReference));
        var absentPurpose=snapshot(); block(absentPurpose,"upn").remove("purposeCode");
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(absentPurpose));
        var extra=snapshot(); block(extra,"upn").put("iban","SI83000000000000097");
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(extra));
        var alias=snapshot(); block(alias,"upn").remove("reference"); block(alias,"upn").put("sklic","SI002026-42");
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(alias));
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(snapshot().put("schemaVersion","1")));
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(snapshot().put("schemaVersion",1.0)));
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(snapshot().put("schemaVersion",4294967297L)));
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(snapshot().put("total",new java.math.BigDecimal("120.05"))));
        for(var bad:java.util.List.of("SI00","SI08-42","SI00 2026-42","SI002026--42","SI002026-00",
                "SI001234567890123","SI00123456789012-123456789")) {
            var doc=snapshot(); block(doc,"upn").put("reference",bad);
            assertThrows(IllegalArgumentException.class,()->UpnQr.payload(doc),bad);
        }
        for(var bad:java.util.List.of("","SI84000000000000097","SI83\t000000000000097","AT611904300234573201")){
            var doc=snapshot(); block(doc,"seller").put("iban",bad);
            assertThrows(IllegalArgumentException.class,()->UpnQr.payload(doc));
        }
        for(var bad:java.util.List.of("","Prva\nDruga","Prva\rDruga","Prva\u0000Druga","Stavba 🏠","Č".repeat(34))) {
            var doc=snapshot(); block(doc,"seller").put("name",bad);
            assertThrows(IllegalArgumentException.class,()->UpnQr.payload(doc));
        }
        var doc=snapshot();block(doc,"buyer").put("country","AT");
        assertThrows(IllegalArgumentException.class,()->UpnQr.payload(doc));
        var low=snapshot().put("total","0.01");block(low,"seller").put("name","C\u030crt Žagar s.p.");
        assertTrue(UpnQr.payload(low).contains("\n00000000001\n"));
        assertTrue(UpnQr.payload(low).contains("\nČrt Žagar s.p.\n"));
        assertTrue(UpnQr.payload(snapshot().put("total","999999999.99")).contains("\n99999999999\n"));
    }

    @Test void validatedPaymentKeepsTheOriginalFieldsAfterTheInputTreeChanges() throws Exception {
        var input=snapshot();
        var captured=UpnQr.payment(input);
        input.put("total","999.95").put("dueDate","2026-12-24");
        block(input,"seller").put("name","Edited synthetic recipient");
        block(input,"upn").put("reference","SI002026-43").put("purpose","Edited synthetic purpose");
        assertNotEquals(EXPECTED,UpnQr.payload(input));
        assertEquals("Črt Žagar s.p.",captured.recipient());
        assertEquals("SI83000000000000097",captured.iban());
        assertEquals("SI002026-42",captured.reference());
        assertEquals("120.05",captured.amount());
        assertEquals("Plačilo storitve 2026-42",captured.purpose());
        assertEquals(java.time.LocalDate.of(2026,12,13),captured.due());
        assertEquals(EXPECTED,new Decoder().decode(matrix(UpnQr.encode(captured))).getText());
    }

    private static void assertQuietSquare(PDPage page) throws Exception {
        var tokens=new org.apache.pdfbox.pdfparser.PDFStreamParser(page).parse();
        int squares=0;
        for(int i=4;i<tokens.size()-1;i++){
            if(tokens.get(i) instanceof org.apache.pdfbox.contentstream.operator.Operator rectangle
                && "re".equals(rectangle.getName())
                && tokens.get(i+1) instanceof org.apache.pdfbox.contentstream.operator.Operator fill
                && "f".equals(fill.getName())
                && tokens.get(i-2) instanceof org.apache.pdfbox.cos.COSNumber width
                && tokens.get(i-1) instanceof org.apache.pdfbox.cos.COSNumber height
                && Math.abs(width.floatValue()-102)<0.001 && Math.abs(height.floatValue()-102)<0.001)squares++;
        }
        // (77 + 4 + 4) modules × 1.2 pt, including the complete white square.
        assertEquals(1,squares);
    }

    private static void assertPrintedGeometry(BufferedImage image,com.google.zxing.ResultPoint[] markers) throws Exception {
        // At actual size, 1.2 pt modules (0.42333 mm) span ten pixels at 600 dpi.
        // Measure the rendered invoice from its finder patterns, not renderer coordinates.
        assertTrue(markers.length>=3);
        var bottomLeft=markers[0];
        var topLeft=markers[1];
        var topRight=markers[2];
        assertEquals(700,topRight.getX()-topLeft.getX(),1.1);
        assertEquals(700,bottomLeft.getY()-topLeft.getY(),1.1);
        assertEquals(topLeft.getX(),bottomLeft.getX(),1.1);
        assertEquals(topLeft.getY(),topRight.getY(),1.1);
        // The vector check covers the exact outer bounds. Allow two raster pixels
        // for the estimated origin and renderer's subpixel edge rounding.
        float left=topLeft.getX()-35,top=topLeft.getY()-35;
        float right=left+770,bottom=top+770;
        int fromX=(int)Math.ceil(left-38),toX=(int)Math.floor(right+38);
        int fromY=(int)Math.ceil(top-38),toY=(int)Math.floor(bottom+38);
        assertTrue(fromX>=0 && fromY>=0 && toX<image.getWidth() && toY<image.getHeight());
        for(int y=fromY;y<=toY;y++)for(int x=fromX;x<=toX;x++){
            boolean inQuietBand=x<left-1 || x>right+1 || y<top-1 || y>bottom+1;
            if(inQuietBand && (image.getRGB(x,y)&0xffffff)!=0xffffff)
                fail("Required quiet band is not white at "+x+","+y);
        }
        // Sample each module at its center for the known checksum-only fixture.
        var expected=matrix(UpnQr.fromBookedSnapshot(snapshot()));
        for(int row=0;row<77;row++)for(int col=0;col<77;col++){
            int color=image.getRGB(Math.round(left+col*10+5),Math.round(top+row*10+5))&0xffffff;
            assertEquals(expected[row][col]?0:0xffffff,color);
        }
    }

    private static boolean[][] matrix(com.google.zxing.qrcode.encoder.QRCode qr) {
        var matrix=new boolean[77][77];
        for(int y=0;y<77;y++)for(int x=0;x<77;x++)matrix[y][x]=qr.getMatrix().get(x,y)==1;
        return matrix;
    }

    private static BinaryBitmap bitmap(BufferedImage image) {
        int w=image.getWidth(),h=image.getHeight();
        return new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w,h,image.getRGB(0,0,w,h,null,0,w))));
    }

    private static void assertNoQr(byte[] bytes) throws Exception {
        try(var pdf=Loader.loadPDF(bytes)){
            var renderer=new PDFRenderer(pdf);
            for(int page=0;page<pdf.getNumberOfPages();page++){
                var image=bitmap(renderer.renderImageWithDPI(page,300));
                assertThrows(NotFoundException.class,()->new QRCodeReader().decode(image));
            }
        }
    }
}
