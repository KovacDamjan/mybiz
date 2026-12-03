package si.mybiz.invoices;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class InvoicePdfRenderer {
    private final ObjectMapper json;
    private static final DateTimeFormatter SL_DATE = DateTimeFormatter.ofPattern("d. M. uuuu",Locale.forLanguageTag("sl"));
    private static final Labels SL = new Labels("TESTNI RAČUN","Ni veljaven račun","Testna izdaja","Datum osnutka","Rok plačila",
        "Izdajatelj","Kupec","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Skupaj","Opombe","Stran");
    private static final Labels EN = new Labels("TEST INVOICE","Not a valid invoice","Test issue date","Draft date","Due date",
        "Seller","Customer","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Total","Notes","Page");

    private static final Labels SAMPLE_SL = new Labels("VZOREC RAČUNA","Ni veljaven račun","Datum izdaje","","Rok plačila",
        "Izdajatelj","Kupec","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Za plačilo","Opombe","Stran");
    private static final Labels SAMPLE_EN = new Labels("INVOICE SAMPLE","Not a valid invoice","Issue date","","Due date",
        "Seller","Customer","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Amount due","Notes","Page");

    InvoicePdfRenderer(ObjectMapper json) { this.json=json; }

    record Document(String filename, byte[] bytes) {}
    private record Labels(String title,String warning,String issued,String draftDate,String due,String seller,String buyer,String tax,
                          String reg,String items,String qty,String price,String discount,String amount,String invoiceDiscount,
                          String total,String notes,String page) {}

    Document renderTest(String snapshot, boolean sl) throws IOException {
        var data=json.readTree(snapshot);
        var number=value(data,"number");
        if (!"TEST".equals(value(data,"mode")) || !number.matches("TEST-[0-9]{4}-[0-9]+"))
            throw new IllegalArgumentException("Only a test invoice snapshot can be rendered");
        return render(data,number,sl?SL:EN,sl,false);
    }

    record BookedData(int year,long sequence,LocalDate issuedOn,long vatAttestationId,String snapshot) {}

    Document renderBookedSample(BookedData booked, boolean sl) throws IOException {
        var data=json.readTree(booked.snapshot());
        if (!"OFFICIAL".equals(value(data,"mode")) || !"1".equals(value(data,"schemaVersion"))
            || !booked.issuedOn().toString().equals(value(data,"issuedOn")) || booked.year()!=booked.issuedOn().getYear()
            || booked.year()<1900 || booked.year()>9999 || booked.sequence()<1 || booked.vatAttestationId()<1
            || !Long.toString(booked.vatAttestationId()).equals(value(data,"vatAttestationId"))
            || !"SI_SMALL_BUSINESS_EXEMPT".equals(value(data,"vatStatus"))
            || !"EUR".equals(value(data,"currency")) || !"BANK_TRANSFER".equals(value(data,"paymentMethod"))
            || !"SI".equals(value(data.path("buyer"),"country"))
            || !data.path("lines").isArray() || data.path("lines").isEmpty() || data.has("number")
            || value(data,"serviceDate").isBlank() || value(data,"dueDate").isBlank())
            throw new IllegalArgumentException("Only a supported, matching booked snapshot can be rendered as a sample");
        return render(data,"SAMPLE-"+booked.year()+"-"+booked.sequence(),sl?SAMPLE_SL:SAMPLE_EN,sl,true);
    }

    private Document render(JsonNode data,String number,Labels t,boolean sl,boolean bookedSample) throws IOException {
        try (var doc=new PDDocument(); var bytes=new ByteArrayOutputStream();
             var fontFile=InvoicePdfRenderer.class.getResourceAsStream("/fonts/mybiz-test-sans.ttf")) {
            if(fontFile==null)throw new IOException("Missing PDF font");
            var font=PDType0Font.load(doc,fontFile);
            doc.getDocumentInformation().setTitle(t.title()+" "+number);
            doc.getDocumentInformation().setCreator("MyBiz");
            doc.getDocumentCatalog().setLanguage(sl?"sl-SI":"en");
            try(var layout=new Layout(doc,font,t,number)) {
                layout.body(t.issued()+": "+date(data,"issuedOn",sl)+"    "+t.due()+": "+date(data,"dueDate",sl));
                if(!bookedSample)layout.body(t.draftDate()+": "+date(data,"draftDate",sl));
                if(!value(data,"serviceDate").isBlank())
                    layout.body((sl?"Datum opravljene storitve":"Service date")+": "+date(data,"serviceDate",sl));
                layout.heading(t.seller());
                party(layout,data.path("seller"),t);
                layout.heading(t.buyer());
                party(layout,data.path("buyer"),t);
                if(bookedSample) {
                    layout.body(sl?"Plačilo: bančno nakazilo":"Payment: bank transfer");
                    layout.body(sl?"DDV: oprostitev za male davčne zavezance (status v posnetku)"
                        :"VAT: small-business exemption (snapshot status)");
                }
                layout.heading(t.items());
                int row=0;
                for(var line:data.path("lines")) {
                    layout.space(8);
                    layout.ensure(40);
                    layout.paragraph(++row+". "+value(line,"description"),11,16,.09f,.14f,.22f);
                    layout.body(t.qty()+": "+decimal(line,"quantity",sl)+" "+value(line,"unit")
                        +"   |   "+t.price()+": "+decimal(line,"price",sl)+" EUR   |   "+t.discount()+": "
                        +decimal(line,"discount",sl)+" %   |   "+t.amount()+": "+decimal(line,"amount",sl)+" EUR");
                }
                layout.space(16);
                layout.ensure(52);
                layout.body(t.invoiceDiscount()+": "+decimal(data,"documentDiscount",sl)+" %");
                layout.paragraph(t.total()+": "+decimal(data,"total",sl)+" EUR",17,24,.03f,.30f,.29f);
                if(!value(data,"notes").isBlank()) {
                    layout.heading(t.notes());
                    layout.body(value(data,"notes"));
                }
            }
            doc.save(bytes);
            return new Document(number+(sl?"-sl":"-en")+".pdf",bytes.toByteArray());
        }
    }

    private static void party(Layout layout,JsonNode party,Labels t) throws IOException {
        layout.body(value(party,"name"));
        if(!value(party,"address").isBlank())layout.body(value(party,"address"));
        var city=(value(party,"postalCode")+" "+value(party,"city")+" "+value(party,"country")).strip();
        if(!city.isEmpty())layout.body(city);
        if(!value(party,"taxNumber").isBlank())layout.body(t.tax()+": "+value(party,"taxNumber"));
        if(!value(party,"registrationNumber").isBlank())layout.body(t.reg()+": "+value(party,"registrationNumber"));
        if(!value(party,"iban").isBlank())layout.body("IBAN: "+value(party,"iban"));
    }

    private static String value(JsonNode n,String key) { return n.path(key).asText(""); }
    private static String decimal(JsonNode n,String key,boolean sl) {
        var s=value(n,key);return sl?s.replace('.',','):s;
    }
    private static String date(JsonNode n,String key,boolean sl) {
        var s=value(n,key);return sl?LocalDate.parse(s).format(SL_DATE):s;
    }

    private static final class Layout implements AutoCloseable {
        private static final float LEFT=48, TOP=PDRectangle.A4.getHeight(), WIDTH=PDRectangle.A4.getWidth()-2*LEFT;
        private final PDDocument doc;
        private final PDType0Font font;
        private final Labels t;
        private final String number;
        private final Map<Integer,String> glyphs=new java.util.HashMap<>();
        private PDPageContentStream stream;
        private float y;
        private int page;

        Layout(PDDocument doc,PDType0Font font,Labels t,String number) throws IOException {
            this.doc=doc;this.font=font;this.t=t;this.number=number;
            newPage();
        }

        private void newPage() throws IOException {
            close();
            var paper=new PDPage(PDRectangle.A4);
            doc.addPage(paper);
            stream=new PDPageContentStream(doc,paper);
            page++;
            stream.setNonStrokingColor(.06f,.15f,.23f);
            stream.addRect(0,TOP-110,PDRectangle.A4.getWidth(),110);
            stream.fill();
            String header=t.title()+" · "+number;
            float headerSize=Math.min(22,WIDTH*1000/font.getStringWidth(header));
            text(header,headerSize,LEFT,TOP-53,1,1,1);
            text(t.warning(),12,LEFT,TOP-79,.76f,.89f,.89f);
            text("MyBiz  |  "+t.page()+" "+page,10,LEFT,29,.28f,.38f,.46f);
            y=TOP-142;
        }

        void ensure(float need) throws IOException { if(y-need<48)newPage(); }
        void space(float pts) { y-=pts; }
        void heading(String title) throws IOException {
            space(13);ensure(42);
            paragraph(title,13,22,.03f,.36f,.33f);
        }
        void body(String s) throws IOException { paragraph(s,10,16,.19f,.24f,.32f); }

        void paragraph(String source,float size,float step,float red,float green,float blue) throws IOException {
            for(String logical:Normalizer.normalize(source,Normalizer.Form.NFC).split("\\R",-1)) {
                for(String part:wrap(logical,size)) {
                    ensure(step);
                    if(!part.isEmpty())text(part,size,LEFT,y,red,green,blue);
                    y-=step;
                }
            }
        }

        private ArrayList<String> wrap(String input,float size) throws IOException {
            var out=new ArrayList<String>();
            var line=new StringBuilder();float width=0;int lastSpace=-1;
            for(var chars=input.codePoints().iterator();chars.hasNext();) {
                int cp=chars.nextInt();
                String glyph=glyph(cp);
                if(glyph.isEmpty())continue;
                float add=font.getStringWidth(glyph)*size/1000;
                if(width+add>WIDTH && !line.isEmpty()) {
                    if(lastSpace>=0) {
                        out.add(line.substring(0,lastSpace));
                        line.delete(0,lastSpace+1);
                        width=font.getStringWidth(line.toString())*size/1000;
                    } else {
                        out.add(line.toString());line.setLength(0);width=0;
                    }
                    lastSpace=-1;
                    if(width+add>WIDTH && !line.isEmpty()) {
                        out.add(line.toString().stripTrailing());line.setLength(0);width=0;
                    }
                }
                if(glyph.equals(" ")){
                    if(line.isEmpty())continue;
                    lastSpace=line.length();
                }
                line.append(glyph);width+=add;
            }
            out.add(line.toString().stripTrailing());return out;
        }

        private String glyph(int cp) throws IOException {
            if(Character.isWhitespace(cp))return " ";
            if(Character.isISOControl(cp) || Character.getType(cp)==Character.FORMAT)return "";
            var cached=glyphs.get(cp);if(cached!=null)return cached;
            String value=new String(Character.toChars(cp));
            // PDFBox throws for unmapped Unicode; retain a visible replacement instead of dropping text.
            try { font.getStringWidth(value); }
            catch(IllegalArgumentException ex) { value="\uFFFD"; }
            glyphs.put(cp,value);return value;
        }

        private void text(String s,float size,float x,float yy,float r,float g,float b) throws IOException {
            stream.setNonStrokingColor(r,g,b);
            stream.beginText();stream.setFont(font,size);stream.newLineAtOffset(x,yy);stream.showText(s);stream.endText();
        }

        @Override public void close() throws IOException { if(stream!=null){stream.close();stream=null;} }
    }
}
