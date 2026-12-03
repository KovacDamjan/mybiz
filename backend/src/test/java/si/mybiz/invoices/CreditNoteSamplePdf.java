package si.mybiz.invoices;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Test source only. No issuance, download, persistence, or production renderer. */
final class CreditNoteSamplePdf {
    private static final Color INK = new Color(28, 42, 38);
    private static final Color GREEN = new Color(22, 86, 66);
    private static final Color TINT = new Color(234, 244, 238);
    private static final Color MUTED = new Color(63, 81, 74);
    private static final Color WARNING = new Color(140, 45, 37);
    private static final float LEFT = 44, WIDTH = 507;
    private static final DateTimeFormatter SL_DATE = DateTimeFormatter.ofPattern("d. M. uuuu", Locale.ROOT);
    private static final ObjectMapper JSON = new ObjectMapper();

    private CreditNoteSamplePdf() {}

    record Change(int position, BigDecimal quantity, BigDecimal previouslyCreditedQuantity, BigDecimal amount) {}
    record Capture(UUID organization, UUID invoice, String originalReference, String originalSha256,
                   LocalDate sampleDate, String reason, int sampleOrdinal, List<Change> changes, BigDecimal total) {
        Capture { changes = List.copyOf(changes); }
    }
    private record Row(String description, String quantity, String amount) {}

    static String fingerprint(String original) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(original.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] render(UUID org, UUID invoice, InvoicePdfRenderer.BookedData booked, Capture capture, boolean sl)
            throws IOException {
        var original = JSON.readTree(booked.snapshot());
        var ref = "SAMPLE-" + booked.year() + "-" + booked.sequence();
        if (org == null || invoice == null || !org.equals(capture.organization()) || !invoice.equals(capture.invoice())
            || booked.issuedOn() == null || booked.year() != booked.issuedOn().getYear() || booked.year() < 1900
            || booked.year() > 9999 || booked.sequence() < 1 || booked.vatAttestationId() < 1
            || !booked.issuedOn().toString().equals(original.path("issuedOn").asText())
            || !Long.toString(booked.vatAttestationId()).equals(original.path("vatAttestationId").asText())
            || original.has("number") || !ref.equals(capture.originalReference())
            || !fingerprint(booked.snapshot()).equals(capture.originalSha256())
            || capture.sampleDate() == null || capture.sampleDate().isBefore(booked.issuedOn())
            || capture.sampleDate().getYear() > 9999 || capture.sampleOrdinal() < 1
            || capture.changes().isEmpty() || capture.changes().size() > 100) throw invalid();
        BookedInvoiceContent.verifiedSubtotal(original, booked);
        var source = CreditAmounts.originalLines(original, "OFFICIAL");
        var seen = new HashSet<Integer>();
        var rows = new ArrayList<Row>();
        var sum = new BigDecimal("0.00");
        for (Change c : capture.changes()) {
            if (c.position() < 0 || c.position() >= source.size() || !seen.add(c.position())
                || !valid(c.quantity(), 4, true) || !valid(c.previouslyCreditedQuantity(), 4, false)
                || !valid(c.amount(), 2, false)) throw invalid();
            var line = source.get(c.position());
            var next = c.previouslyCreditedQuantity().add(c.quantity());
            if (next.compareTo(line.quantity()) > 0) throw invalid();
            var prev = c.previouslyCreditedQuantity().signum() == 0 ? BigDecimal.ZERO
                : CreditAmounts.forQuantity(line, c.previouslyCreditedQuantity());
            var marginal = CreditAmounts.forQuantity(line, next).subtract(prev);
            if (marginal.compareTo(c.amount()) != 0) throw invalid();
            sum = sum.add(marginal);
            rows.add(new Row((c.position() + 1)+". "+label(line.description(), 350),
                c.quantity().stripTrailingZeros().toPlainString().replace('.', sl ? ',' : '.')+" "+label(line.unit(), 25),
                amount(marginal, sl)));
        }
        if (!valid(capture.total(),2,true)||sum.compareTo(capture.total()) != 0) throw invalid();
        var reason = label(capture.reason(), 280);
        var seller = party(original.path("seller"));
        var buyer = party(original.path("buyer"));
        var issueDate = booked.issuedOn().format(sl ? SL_DATE : DateTimeFormatter.ISO_LOCAL_DATE);
        var creditDate = capture.sampleDate().format(sl ? SL_DATE : DateTimeFormatter.ISO_LOCAL_DATE);
        try (var doc = new PDDocument(); var bytes = new ByteArrayOutputStream();
             var fontBytes = CreditNoteSamplePdf.class.getResourceAsStream("/fonts/mybiz-test-sans.ttf")) {
            if (fontBytes == null) throw new IOException("Missing sample font");
            var font = PDType0Font.load(doc, fontBytes);
            var heading = sl ? "VZOREC DOBROPISA" : "SAMPLE CREDIT NOTE";
            var warning = sl ? "Ni veljaven dobropis. Brez plačila ali vračila." : "Not a valid credit note. No payment or refund.";
            var sampleId = "SAMPLE-CN-" + capture.sampleOrdinal();
            var index = 0;
            do {
                var page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (var stream = new PDPageContentStream(doc, page)) {
                    fill(stream, TINT, LEFT, 667, WIDTH, 127);
                    text(stream, font, heading, 23, LEFT+14, 759, GREEN);
                    text(stream, font, warning, 11, LEFT+14, 738, WARNING);
                    text(stream, font, sampleId, 12, LEFT+14, 712, INK);
                    text(stream, font, (sl ? "Prvotni račun: " : "Original invoice: ")+ref+"  |  "+issueDate,
                        11, LEFT+14, 690, INK);
                    float y = 643;
                    if(index==0){
                        text(stream, font, (sl ? "Datum vzorca: " : "Sample date: ")+creditDate, 11, LEFT,y, MUTED);
                        y = paragraph(stream,font,(sl?"Izdajatelj: ":"Seller: ")+seller,LEFT,y-22,WIDTH,11,INK);
                        y = paragraph(stream,font,(sl?"Prejemnik: ":"Buyer: ")+buyer,LEFT,y-7,WIDTH,11,INK);
                        y = paragraph(stream,font,(sl?"Razlog: ":"Reason: ")+reason,LEFT,y-10,WIDTH,11,INK)-14;
                    }
                    fill(stream,GREEN,LEFT,y-7,WIDTH,23);
                    text(stream,font,sl?"Spremenjena postavka":"Changed line",10,LEFT+9,y,Color.WHITE);
                    text(stream,font,sl?"Količina":"Quantity",10,LEFT+286,y,Color.WHITE);
                    right(stream,font,sl?"Zmanjšanje":"Reduction",10,LEFT+WIDTH-9,y,Color.WHITE);
                    y-=26;
                    while(index<rows.size()){
                        var row=rows.get(index);
                        var description = wrap(font,row.description(),268,10);
                        var quantity = wrap(font,row.quantity(),86,10);
                        var height = 13*Math.max(description.size(),quantity.size())+12;
                        if(y-height<100) break;
                        if(index%2==0) fill(stream,TINT,LEFT,y-height+13,WIDTH,height);
                        lines(stream,font,description,LEFT+9,y,10,INK);
                        lines(stream,font,quantity,LEFT+286,y,10,INK);
                        right(stream,font,row.amount(),Math.min(10,108_000f/font.getStringWidth(row.amount())),LEFT+WIDTH-9,y,INK);
                        index++;
                        y-=height;
                    }
                    if(index==rows.size()){
                        var total=(sl?"Skupaj zmanjšanje: ":"Total reduction: ")+amount(sum,sl);
                        fill(stream,GREEN,LEFT,y-27,WIDTH,31);
                        right(stream,font,total,13,LEFT+WIDTH-9,y-16,Color.WHITE);
                    }
                    text(stream,font,warning,9,LEFT,49,WARNING);
                    right(stream,font,Integer.toString(doc.getNumberOfPages()),9,LEFT+WIDTH,49,MUTED);
                }
            } while(index<rows.size());
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }

    private static boolean valid(BigDecimal n,int scale,boolean positive){
        return n!=null&&n.scale()>=0&&n.scale()<=scale&&n.precision()<=24
            &&(positive?n.signum()>0:n.signum()>=0);
    }
    private static String label(String s,int max){
        if(s==null||s.isBlank()||s.codePointCount(0,s.length())>max
                || s.codePoints().anyMatch(c->Character.getType(c)==Character.FORMAT
                    ||(Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))) throw invalid();
        var compact=s.strip().replaceAll("\\s+"," ");
        return compact;
    }
    private static String party(JsonNode p){
        return label(p.path("name").asText(),100)+", "+label(p.path("address").asText(),100)+", "
            +label(p.path("postalCode").asText(),4)+" "+label(p.path("city").asText(),65);
    }
    private static String amount(BigDecimal n,boolean sl){
        return n.setScale(2,RoundingMode.UNNECESSARY).toPlainString().replace('.',sl?',':'.')+" EUR";
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid synthetic credit or source capture");}

    private static void fill(PDPageContentStream s,Color c,float x,float y,float width,float height) throws IOException {
        s.setNonStrokingColor(c); s.addRect(x,y,width,height); s.fill();
    }
    private static void text(PDPageContentStream s,PDType0Font f,String v,float size,float x,float y,Color c) throws IOException {
        s.setNonStrokingColor(c); s.beginText(); s.setFont(f,size); s.newLineAtOffset(x,y); s.showText(v); s.endText();
    }
    private static void right(PDPageContentStream s,PDType0Font f,String v,float size,float x,float y,Color c) throws IOException {
        text(s,f,v,size,x-f.getStringWidth(v)*size/1000,y,c);
    }
    private static float lines(PDPageContentStream s,PDType0Font f,List<String> lines,float x,float y,float size,Color c) throws IOException {
        for(var line:lines){text(s,f,line,size,x,y,c); y-=13;}
        return y;
    }
    private static float paragraph(PDPageContentStream s,PDType0Font f,String v,float x,float y,float width,float size,Color c) throws IOException {
        return lines(s,f,wrap(f,v,width,size),x,y,size,c);
    }
    private static List<String> wrap(PDType0Font f,String v,float width,float size) throws IOException {
        var result=new ArrayList<String>();
        var line=new StringBuilder();
        float used=0;
        for(var word:v.split(" ")){
            float wordWidth=f.getStringWidth(word)*size/1000;
            float space=f.getStringWidth(" ")*size/1000;
            if(!line.isEmpty()&&used+space+wordWidth>width){result.add(line.toString());line.setLength(0);used=0;}
            if(!line.isEmpty()){line.append(' ');used+=space;}
            for(int point:word.codePoints().toArray()){
                var glyph=new String(Character.toChars(point));
                var w=f.getStringWidth(glyph)*size/1000;
                if(!line.isEmpty()&&used+w>width){result.add(line.toString());line.setLength(0);used=0;}
                line.append(glyph);used+=w;
            }
        }
        if(!line.isEmpty())result.add(line.toString());
        return result;
    }
}
