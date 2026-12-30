package si.mybiz.invoices;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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
        "Izdajatelj","Stranka","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Skupaj","Opombe","Stran");
    private static final Labels EN = new Labels("TEST INVOICE","Not a valid invoice","Test issue date","Draft date","Due date",
        "Issuer","Client","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Total","Notes","Page");

    private static final Labels SAMPLE_SL = new Labels("VZOREC RAČUNA","Ni veljaven račun","Datum izdaje","","Rok plačila",
        "Izdajatelj","Stranka","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Za plačilo","Opombe","Stran");
    private static final Labels SAMPLE_EN = new Labels("INVOICE SAMPLE","Not a valid invoice","Issue date","","Due date",
        "Issuer","Client","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Amount due","Notes","Page");

    private static final Labels REVIEW_SL = new Labels("PREDOGLED RAČUNA","Ni veljaven račun. Brez številke.","Predvideni datum izdaje","","Rok plačila",
        "Izdajatelj","Stranka","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Za plačilo","Opombe","Stran");
    private static final Labels REVIEW_EN = new Labels("INVOICE PREVIEW","Not a valid invoice. No invoice number.","Proposed issue date","","Due date",
        "Issuer","Client","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Amount due","Notes","Page");

    private static final Labels QUOTE_SL = new Labels("PONUDBA","Informativna ponudba, ni račun","Datum ponudbe","","Velja do",
        "Ponudnik","Kupec","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na ponudbo","Skupaj","Opombe","Stran");
    private static final Labels QUOTE_EN = new Labels("QUOTE","This quote is not an invoice","Quote date","","Valid through",
        "Seller","Customer","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Quote discount","Total","Notes","Page");
    private static final Labels DRAFT_SL = new Labels("OSNUTEK RAČUNA","Ni veljaven račun. Ni za plačilo.","","Datum osnutka","Rok plačila",
        "Izdajatelj","Stranka","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Skupaj","Opombe","Stran");
    private static final Labels DRAFT_EN = new Labels("INVOICE DRAFT","Not a valid invoice. Do not pay.","","Draft date","Due date",
        "Issuer","Client","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Total","Notes","Page");
    private static final Labels ISSUED_SL = new Labels("RAČUN","","Datum izdaje","","Rok plačila",
        "Izdajatelj","Stranka","Davčna številka","Matična številka","Postavke","Količina","Cena / enoto","Popust","Znesek","Popust na račun","Za plačilo","Opombe","Stran");
    private static final Labels ISSUED_EN = new Labels("INVOICE","","Issue date","","Due date",
        "Issuer","Client","Tax number","Registration number","Items","Quantity","Unit price","Discount","Amount","Invoice discount","Amount due","Notes","Page");
    private enum Kind { TEST, DRAFT, REVIEWED, ISSUED, BOOKED_SAMPLE, REVIEW_SAMPLE, QUOTE, CREDIT }

    InvoicePdfRenderer(ObjectMapper json) { this.json=json; }

    record Document(String filename, byte[] bytes) {}
    private record Labels(String title,String warning,String issued,String draftDate,String due,String seller,String buyer,String tax,
                          String reg,String items,String qty,String price,String discount,String amount,String invoiceDiscount,
                          String total,String notes,String page) {}

    Document renderDraft(String snapshot,boolean sl) throws IOException {
        var data=json.readTree(snapshot);
        if(!"DRAFT".equals(value(data,"mode")) || data.has("number") || !data.path("lines").isArray() || data.path("lines").isEmpty())
            throw new IllegalArgumentException("Only a saved unissued invoice draft can be rendered");
        var subtotal=new java.math.BigDecimal("0.00");
        for(var line:data.path("lines"))subtotal=subtotal.add(new java.math.BigDecimal(value(line,"amount")));
        if(data.path("domesticStandardVat").asBoolean(false)) {
            var vat=DomesticStandardVat.fromDiscountedNet(new java.math.BigDecimal(value(data,"total")));
            var draft=(tools.jackson.databind.node.ObjectNode)data;
            draft.put("vatStatus","SI_STANDARD_SERVICE_NET");
            draft.put("netTotal",vat.net().toPlainString());
            draft.put("vatRate",vat.ratePercent().toPlainString());
            draft.put("vatAmount",vat.vat().toPlainString());
            draft.put("total",vat.gross().toPlainString());
        }
        var pdf=render(data,"","draft",sl?DRAFT_SL:DRAFT_EN,sl,Kind.DRAFT,subtotal.toPlainString());
        return new Document(namedInvoice("Osnutek",data,"draftDate"),pdf.bytes());
    }

    Document renderTest(String snapshot, boolean sl) throws IOException {
        var data=json.readTree(snapshot);
        var number=value(data,"number");
        if (!"TEST".equals(value(data,"mode")) || !number.matches("TEST-[0-9]{4}-[0-9]+"))
            throw new IllegalArgumentException("Only a test invoice snapshot can be rendered");
        if (value(data,"reviewFingerprint").matches("[0-9a-f]{64}")) {
            var issue=LocalDate.parse(value(data,"issuedOn"));
            if (!number.startsWith("TEST-"+issue.getYear()+"-")
                || !supportedReviewedVat(data))
                throw new IllegalArgumentException("Only a supported reviewed test snapshot can be rendered");
            var subtotal=BookedInvoiceContent.verifiedSubtotal(data,issue);
            var pdf=render(data,number,number,sl?SL:EN,sl,Kind.REVIEWED,subtotal.toPlainString());
            return new Document(namedInvoice(number,data,"issuedOn"),pdf.bytes());
        }
        var pdf=render(data,number,number,sl?SL:EN,sl,Kind.TEST,null);
        return new Document(namedInvoice(number,data,"issuedOn"),pdf.bytes());
    }

    record BookedData(int year,long sequence,LocalDate issuedOn,long vatAttestationId,String snapshot) {}

    Document renderIssued(BookedData booked, boolean sl) throws IOException {
        var data=json.readTree(booked.snapshot());
        if (!"OFFICIAL".equals(value(data,"mode")) || !"1".equals(value(data,"schemaVersion"))
            || !booked.issuedOn().toString().equals(value(data,"issuedOn")) || booked.year()!=booked.issuedOn().getYear()
            || booked.sequence()<1 || booked.vatAttestationId()<1
            || !Long.toString(booked.vatAttestationId()).equals(value(data,"vatAttestationId"))
            || !supportedReviewedVat(data) || !"EUR".equals(value(data,"currency"))
            || !"SI".equals(value(data.path("buyer"),"country")) || !"BANK_TRANSFER".equals(value(data,"paymentMethod"))
            || !data.path("lines").isArray() || data.path("lines").isEmpty() || data.has("number"))
            throw new IllegalArgumentException("Invalid issued-invoice data");
        var subtotal=BookedInvoiceContent.verifiedSubtotal(data,booked);
        var number=booked.year()+"-"+booked.sequence();
        var labels=sl?ISSUED_SL:ISSUED_EN;
        var pdf=render(data,number,number,labels,sl,Kind.ISSUED,subtotal.toPlainString());
        return new Document(namedInvoice(number,data,"issuedOn"),pdf.bytes());
    }

    Document renderCredit(String number,LiveCreditController.Preview data,boolean sl) throws IOException {
        var labels=sl?ISSUED_SL:ISSUED_EN;
        try (var doc=new PDDocument();var bytes=new ByteArrayOutputStream();
             var fontFile=InvoicePdfRenderer.class.getResourceAsStream("/fonts/mybiz-test-sans.ttf")) {
            if(fontFile==null)throw new IOException("Missing PDF font");
            var font=PDType0Font.load(doc,fontFile);
            doc.getDocumentInformation().setTitle((sl?"Dobropis ":"Credit note ")+number);
            doc.getDocumentInformation().setCreator("MyBiz");
            doc.getDocumentCatalog().setLanguage(sl?"sl-SI":"en");
            try(var layout=new Layout(doc,font,labels,number,Kind.CREDIT,null,sl)){
                layout.body((sl?"Datum izdaje: ":"Issue date: ")+data.issuedOn());
                layout.body((sl?"Prvotni račun: ":"Original invoice: ")+data.originalReference()
                    +" / "+data.originalDate());
                layout.heading(labels.seller());
                party(layout,data.seller(),labels);
                layout.heading(labels.buyer());
                party(layout,data.buyer(),labels);
                layout.heading(sl?"Razlog":"Reason");
                layout.body(data.reason());
                layout.heading(sl?"Popravljene postavke":"Corrected lines");
                for(var line:data.changes()){
                    layout.space(5);
                    layout.body((line.position()+1)+". "+line.description());
                    layout.body((sl?"Količina za dobropis: ":"Quantity credited: ")+line.quantity()+" "+line.unit()
                        +" | "+(sl?"Zmanjšanje: ":"Reduction: ")+line.amount()+" EUR");
                }
                layout.heading(sl?"Skupaj dobropis: -"+data.total()+" EUR":"Total credit: -"+data.total()+" EUR");
                layout.body(sl?"Popravek prvotnega računa brez obračunanega DDV po 94. členu ZDDV-1."
                    :"Correction of the original invoice with VAT not charged under Article 94 of ZDDV-1.");
                layout.body(sl?"Dokument zmanjšuje obveznost; ne potrjuje vračila denarja."
                    :"This document reduces the obligation; it does not confirm a refund.");
            }
            doc.save(bytes);
            return new Document(number+".pdf",bytes.toByteArray());
        }
    }

    Document renderBookedSample(BookedData booked, boolean sl) throws IOException {
        return renderBookedSample(booked,sl,false);
    }

    // Internal layout proof only. Never invoke this from a preview, download or issue route.
    Document renderSyntheticPaymentProof(BookedData booked,boolean sl) throws IOException {
        return renderBookedSample(booked,sl,true);
    }

    private Document renderBookedSample(BookedData booked,boolean sl,boolean syntheticPayment) throws IOException {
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
        var subtotal=BookedInvoiceContent.verifiedSubtotal(data,booked);
        var number="SAMPLE-"+booked.year()+"-"+booked.sequence();
        var payment=syntheticPayment?UpnQr.payment(data):null;
        if(payment!=null&&!"SI83000000000000097".equals(payment.iban()))
            throw new IllegalArgumentException("Only the fictitious payment-layout fixture is allowed");
        var filename=payment==null?number:"UPN-REHEARSAL-"+booked.year()+"-"+booked.sequence();
        return render(data,number,filename,sl?SAMPLE_SL:SAMPLE_EN,sl,Kind.BOOKED_SAMPLE,subtotal.toPlainString(),payment);
    }

    Document renderReviewSample(String snapshot,boolean sl) throws IOException {
        var data=json.readTree(snapshot);
        if(!"PREVIEW".equals(value(data,"mode"))||!"1".equals(value(data,"schemaVersion"))
            ||!value(data,"reviewFingerprint").matches("[0-9a-f]{64}")
            ||!value(data,"vatAttestationId").matches("[1-9][0-9]{0,18}")
            ||!supportedReviewedVat(data)
            ||!"EUR".equals(value(data,"currency"))||!"BANK_TRANSFER".equals(value(data,"paymentMethod"))
            ||!"SI".equals(value(data.path("buyer"),"country"))
            ||!data.path("lines").isArray()||data.path("lines").isEmpty()||data.has("number"))
            throw new IllegalArgumentException("Only a supported unnumbered review snapshot can be rendered");
        var issue=LocalDate.parse(value(data,"issuedOn"));
        if(issue.getYear()<1900||issue.getYear()>9999)throw new IllegalArgumentException("Unsupported review date");
        var subtotal=BookedInvoiceContent.verifiedSubtotal(data,issue);
        return render(data,"","invoice-preview",sl?REVIEW_SL:REVIEW_EN,sl,Kind.REVIEW_SAMPLE,subtotal.toPlainString());
    }

    Document renderQuote(String snapshot,UUID id,long version,boolean sl) throws IOException {
        var data=json.readTree(snapshot);
        if(!"QUOTE".equals(value(data,"mode"))||version<1||!data.path("lines").isArray()||data.path("lines").isEmpty()
            ||value(data,"quoteDate").isBlank()||value(data,"validThrough").isBlank()||data.has("number"))
            throw new IllegalArgumentException("Only a saved quote snapshot can be rendered");
        var name=(sl?"ponudba-":"quote-")+id.toString().substring(0,8)+"-v"+version;
        return render(data,"",name,sl?QUOTE_SL:QUOTE_EN,sl,Kind.QUOTE,null);
    }

    private Document render(JsonNode data,String number,String filename,Labels t,boolean sl,Kind kind,String subtotal) throws IOException {
        return render(data,number,filename,t,sl,kind,subtotal,null);
    }

    private static String namedInvoice(String reference,JsonNode data,String dateKey){
        String date=value(data,dateKey);
        if(!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))date="";
        String party=Normalizer.normalize(value(data.path("buyer"),"name"),Normalizer.Form.NFC)
            .replaceAll("[^\\p{L}\\p{N}\\p{M}]+","-").replaceAll("(^-+|-+$)","");
        if(party.codePointCount(0,party.length())>48)
            party=party.substring(0,party.offsetByCodePoints(0,48)).replaceAll("-+$","");
        return reference+(date.isBlank()?"":"_"+date)+(party.isBlank()?"":"_"+party)+".pdf";
    }

    private static String serviceLabel(JsonNode data,boolean sl) {
        return value(data,"serviceStartDate").isBlank()?(sl?"Datum opravljene storitve":"Service date")
            :(sl?"Obdobje opravljanja storitve":"Service period");
    }

    private static String serviceDateText(JsonNode data,boolean sl) {
        if(value(data,"serviceDate").isBlank())return "—";
        return value(data,"serviceStartDate").isBlank()?date(data,"serviceDate",sl)
            :date(data,"serviceStartDate",sl)+" – "+date(data,"serviceDate",sl);
    }

    private Document render(JsonNode data,String number,String filename,Labels t,boolean sl,Kind kind,String subtotal,
                            UpnQr.Payment payment) throws IOException {
        try (var doc=new PDDocument(); var bytes=new ByteArrayOutputStream();
             var fontFile=InvoicePdfRenderer.class.getResourceAsStream("/fonts/mybiz-test-sans.ttf")) {
            if(fontFile==null)throw new IOException("Missing PDF font");
            var font=PDType0Font.load(doc,fontFile);
            doc.getDocumentInformation().setTitle(number.isEmpty()?t.title():t.title()+" "+number);
            doc.getDocumentInformation().setCreator("MyBiz");
            doc.getDocumentCatalog().setLanguage(sl?"sl-SI":"en");
            var encodedLogo=value(data,"logoPng");
            var logo=encodedLogo.isEmpty()?null:PDImageXObject.createFromByteArray(doc,Base64.getMimeDecoder().decode(encodedLogo),"company-logo");
            try(var layout=new Layout(doc,font,t,number,kind,logo,sl)) {
                if(kind==Kind.QUOTE) {
                    layout.quoteDocument(data,sl);
                } else if(kind==Kind.DRAFT||kind==Kind.REVIEWED||kind==Kind.ISSUED) {
                    layout.professionalInvoice(data,sl,subtotal);
                } else if (kind==Kind.BOOKED_SAMPLE||kind==Kind.REVIEW_SAMPLE) {
                    layout.bookedDocument(data,sl,subtotal);
                    if(payment!=null)layout.syntheticPaymentPanel(payment,sl);
                } else {
                layout.body(t.issued()+": "+date(data,"issuedOn",sl)
                    +"    "+t.due()+": "+date(data,"dueDate",sl));
                layout.body(t.draftDate()+": "+date(data,"draftDate",sl));
                if(!value(data,"serviceDate").isBlank())
                    layout.body(serviceLabel(data,sl)+": "+serviceDateText(data,sl));
                layout.heading(t.seller());
                party(layout,data.path("seller"),t);
                layout.heading(t.buyer());
                party(layout,data.path("buyer"),t);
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
                layout.paragraph(t.total()+": "+decimal(data,"total",sl)+" EUR",17,24,.1373f,.2980f,.5176f);
                if(!value(data,"notes").isBlank()) {
                    layout.heading(t.notes());
                    layout.body(value(data,"notes"));
                }
                }
            }
            doc.save(bytes);
            return new Document(filename+(sl?"-sl":"-en")+".pdf",bytes.toByteArray());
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

    private static boolean standardVat(JsonNode data) {
        return "SI_STANDARD_SERVICE_NET".equals(value(data,"vatStatus"));
    }

    private static boolean grossVat(JsonNode data){
        return "SI_DOMESTIC_SERVICE_GROSS".equals(value(data,"vatStatus"));
    }

    private static boolean supportedReviewedVat(JsonNode data) {
        return standardVat(data)||grossVat(data)||"SI_SMALL_BUSINESS_EXEMPT".equals(value(data,"vatStatus"));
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
        private final Kind kind;
        private final boolean sl;
        private final PDImageXObject logo;
        private static final float[] QUOTE_X={48,72,258,335,414,471};
        private static final float[] QUOTE_WIDTH={19,176,68,70,48,76};
        private final Map<Integer,String> glyphs=new java.util.HashMap<>();
        private PDPageContentStream stream;
        private float y;
        private int page;

        Layout(PDDocument doc,PDType0Font font,Labels t,String number,Kind kind,PDImageXObject logo,boolean sl) throws IOException {
            this.doc=doc;this.font=font;this.t=t;this.number=number;this.kind=kind;this.logo=logo;this.sl=sl;
            newPage();
        }

        private void newPage() throws IOException {
            close();
            var paper=new PDPage(PDRectangle.A4);
            doc.addPage(paper);
            stream=new PDPageContentStream(doc,paper);
            page++;
            if(kind==Kind.QUOTE) {
                rectangle(0,TOP-7,PDRectangle.A4.getWidth(),7,.1490f,.2078f,.3059f);
                if(page==1&&logo!=null)drawLogo();
                else {
                    rectangle(LEFT+WIDTH-100,TOP-102,100,60,.9294f,.9490f,.9843f);
                    rectangle(LEFT+WIDTH-57,TOP-102,57,38,.8314f,.8941f,1.0000f);
                }
                text("MYBIZ",11,LEFT,TOP-43,.1922f,.3725f,.6157f);
                text(t.title(),32,LEFT,TOP-86,.1255f,.1608f,.2118f);
                text(t.warning(),10,LEFT,TOP-104,.3216f,.3765f,.4431f);
                rule(LEFT,TOP-119,WIDTH);
                rule(LEFT,40,WIDTH);
                text("MyBiz",9,LEFT,25,.3216f,.3765f,.4431f);
                String footer=t.page()+" "+page;
                right(footer,9,LEFT+WIDTH,25,.3216f,.3765f,.4431f);
                y=TOP-146;
                return;
            }
            if(kind==Kind.DRAFT||kind==Kind.REVIEWED||kind==Kind.ISSUED||kind==Kind.CREDIT) {
                rectangle(LEFT,TOP-43,32,3,.1922f,.3725f,.6157f);
                text(kind==Kind.CREDIT?(sl?"DOBROPIS":"CREDIT NOTE"):(sl?"RAČUN":"INVOICE"),30,LEFT,TOP-79,.1255f,.1608f,.2118f);
                if(page==1&&logo!=null)drawLogo();
                String ref=number.isEmpty()?(sl?"Brez številke":"Unnumbered"):number;
                text(ref,11,LEFT,TOP-100,.3216f,.3765f,.4431f);
                if(kind!=Kind.ISSUED&&kind!=Kind.CREDIT){
                    rectangle(LEFT,TOP-128,WIDTH,18,.98f,.95f,.89f);
                    text(t.title()+"  ·  "+t.warning(),9,LEFT+7,TOP-122,.36f,.25f,.13f);
                }
                rule(LEFT,40,WIDTH);
                text(kind==Kind.ISSUED||kind==Kind.CREDIT?"MyBiz":t.title(),8,LEFT,25,.3216f,.3765f,.4431f);
                right(t.page()+" "+page,8,LEFT+WIDTH,25,.3216f,.3765f,.4431f);
                y=TOP-(kind==Kind.ISSUED||kind==Kind.CREDIT?126:149);
                return;
            }
            if(kind==Kind.BOOKED_SAMPLE||kind==Kind.REVIEW_SAMPLE) {
                rectangle(0,TOP-7,PDRectangle.A4.getWidth(),7,.1490f,.2078f,.3059f);
                boolean hasLogo=page==1&&logo!=null;
                if(hasLogo)drawLogo();
                var header=number.isEmpty()?t.title():t.title()+" · "+number;
                float size=Math.min(23,(WIDTH-(hasLogo?134:0))*1000/font.getStringWidth(header));
                text(header,size,LEFT,TOP-57,.1490f,.2078f,.3059f);
                text(t.warning(),11,LEFT,TOP-79,.55f,.15f,.17f);
                rule(LEFT,TOP-103,WIDTH);rule(LEFT,40,WIDTH);
                text("MyBiz",9,LEFT,25,.3216f,.3765f,.4431f);
                right(t.page()+" "+page,9,LEFT+WIDTH,25,.3216f,.3765f,.4431f);
                y=TOP-128;
                return;
            }
            stream.setNonStrokingColor(.1490f,.2078f,.3059f);
            stream.addRect(0,TOP-110,PDRectangle.A4.getWidth(),110);
            stream.fill();
            String header=number.isEmpty()?t.title():t.title()+" · "+number;
            boolean hasLogo=page==1&&logo!=null;
            float headerSize=Math.min(22,(WIDTH-(hasLogo?134:0))*1000/font.getStringWidth(header));
            if(hasLogo)drawLogo();
            text(header,headerSize,LEFT,TOP-53,1,1,1);
            text(t.warning(),12,LEFT,TOP-79,.8314f,.8941f,1.0000f);
            text("MyBiz  |  "+t.page()+" "+page,10,LEFT,29,.3216f,.3765f,.4431f);
            y=TOP-142;
        }

        private void drawLogo() throws IOException {
            float x=LEFT+WIDTH-118, bottom=TOP-94;
            rectangle(x,bottom,118,60,1,1,1);
            float scale=Math.min(102f/logo.getWidth(),44f/logo.getHeight());
            float width=logo.getWidth()*scale, height=logo.getHeight()*scale;
            stream.drawImage(logo,x+(118-width)/2,bottom+(60-height)/2,width,height);
        }

        void professionalInvoice(JsonNode data,boolean sl,String subtotal) throws IOException {
            boolean draft=kind==Kind.DRAFT;
            float w=(WIDTH-14)/2;
            var seller=quoteParty(data.path("seller"),w-24);
            var buyer=quoteParty(data.path("buyer"),w-24);
            float parties=38+13*Math.max(seller.size(),buyer.size());
            if(y-parties>=145) {
                rectangle(LEFT,y-parties,w,parties,.9490f,.9608f,.9804f);
                rectangle(LEFT+w+14,y-parties,w,parties,.9490f,.9608f,.9804f);
                quotePartyBlock(t.seller(),seller,LEFT+12,y-17);
                quotePartyBlock(t.buyer(),buyer,LEFT+w+26,y-17);
                y-=parties+17;
            } else {
                heading(t.seller());party(this,data.path("seller"),t);
                heading(t.buyer());party(this,data.path("buyer"),t);
                space(14);
            }
            ensure(64);
            float col=WIDTH/3;
            metadata(draft?t.draftDate():(sl?"Datum izdaje":"Issue date"),date(data,draft?"draftDate":"issuedOn",sl),LEFT);
            metadata(value(data,"serviceStartDate").isBlank()?(sl?"Datum storitve":"Service date"):(sl?"Obdobje storitve":"Service period"),
                serviceDateText(data,sl),LEFT+col);
            metadata(t.due(),date(data,"dueDate",sl),LEFT+2*col);
            y-=39;
            rule(LEFT,y+4,WIDTH);
            space(8);
            boolean gross=data.path("pricesIncludeVat").asBoolean(false);
            if(gross)body(sl?"Cene in zneski postavk vključujejo morebitni DDV.":"Line prices and amounts include any applicable VAT.");
            quoteTableHeader(sl);
            int i=0;
            for(var item:data.path("lines")) {
                quoteLine(++i,item,sl,true);
                if(gross)showLineVat(data,item,sl);
            }
            space(14);
            boolean discount=new java.math.BigDecimal(value(data,"documentDiscount")).signum()!=0;
            float width=WIDTH*.59f, end=LEFT+WIDTH-12, height=discount?66:49;
            ensure(height+25);
            rectangle(LEFT+WIDTH-width,y-height,width,height,.9294f,.9490f,.9843f);
            right((sl?"Vmesni seštevek":"Subtotal")+": "+invoiceDecimal(subtotal,sl,2)+" EUR",10,end,y-16,.3216f,.3765f,.4431f);
            if(discount)right(t.invoiceDiscount()+": "+concise(decimal(data,"documentDiscount",sl))+" %",10,end,y-32,.3216f,.3765f,.4431f);
            var total=(draft?t.total():(sl?"Za plačilo":"Amount due"))+": "+invoiceDecimal(value(data,"total"),sl,2)+" EUR";
            float size=Math.min(17f,(width-24)*1000/font.getStringWidth(total));
            right(total,size,end,y-height+13,.1373f,.2980f,.5176f);
            y-=height+8;
            if(standardVat(data)){
                ensure(54);
                body((sl?"Davčna osnova":"Taxable amount")+": "+invoiceDecimal(value(data,"netTotal"),sl,2)+" EUR");
                body((sl?"DDV":"VAT")+" "+value(data,"vatRate")+" %: "+invoiceDecimal(value(data,"vatAmount"),sl,2)+" EUR");
                if(!value(data,"sellerVatNumber").isBlank())
                    body((sl?"ID za DDV izdajatelja":"Seller VAT ID")+": "+value(data,"sellerVatNumber"));
            }
            if(gross)showGrossTax(data,sl);
            if(!draft){
                ensure(82);
                heading(sl?"Plačilo in DDV":"Payment and VAT");
                body(sl?"Plačilo: bančno nakazilo":"Payment: bank transfer");
                body("IBAN: "+BookedInvoiceContent.normalizedIban(value(data.path("seller"),"iban")));
                if(!standardVat(data)&&!grossVat(data))body(sl?"DDV ni obračunan po 94. členu ZDDV-1.":"VAT not charged under Article 94 of the Slovenian VAT Act (ZDDV-1).");
            }
            if(!value(data,"notes").isBlank()){heading(t.notes());body(value(data,"notes"));}
        }

        private void showLineVat(JsonNode data,JsonNode item,boolean sl) throws IOException {
            var code=value(item,"vatRateCode");
            var breakdown=data.path("vatBreakdown");
            if(breakdown.size()==1&&"SMALL_BUSINESS_EXEMPT".equals(value(breakdown.path(0),"code")))
                code="SMALL_BUSINESS_EXEMPT";
            if(code.isBlank())return;
            var rate=GrossVatAmounts.rate(InvoiceVatRates.Code.valueOf(code));
            if(rate==null){
                body(sl?"Oprostitev za male davčne zavezance":"Small-business exemption");
            }else{
                var netUnit=new java.math.BigDecimal(value(item,"price")).multiply(java.math.BigDecimal.valueOf(100))
                    .divide(rate.add(java.math.BigDecimal.valueOf(100)),4,java.math.RoundingMode.HALF_UP);
                body((sl?"DDV ":"VAT ")+localize(rate.stripTrailingZeros().toPlainString(),sl)+" % · "
                    +(sl?"Enota brez DDV: ":"Unit price excl. VAT: ")+invoiceDecimal(netUnit.toPlainString(),sl,2)+" EUR");
            }
        }

        private void showGrossTax(JsonNode data,boolean sl) throws IOException {
            var breakdown=data.path("vatBreakdown");
            if(!breakdown.isArray()||breakdown.isEmpty())return;
            heading(sl?"Razčlenitev DDV":"VAT breakdown");
            if(!value(data,"sellerVatNumber").isBlank())
                body((sl?"ID za DDV izdajatelja":"Seller VAT ID")+": "+value(data,"sellerVatNumber"));
            for(var row:breakdown){
                String heading=row.path("rate").isNull()?(sl?"Oproščeno":"Exempt"):(sl?"DDV ":"VAT ")+decimal(row,"rate",sl)+" %";
                body(heading+": "+(sl?"osnova ":"net ")+invoiceDecimal(value(row,"net"),sl,2)+" EUR · "
                    +(sl?"DDV ":"VAT ")+invoiceDecimal(value(row,"vat"),sl,2)+" EUR · "
                    +(sl?"skupaj ":"gross ")+invoiceDecimal(value(row,"gross"),sl,2)+" EUR");
            }
        }

        private static String localize(String decimal,boolean sl){return sl?decimal.replace('.',','):decimal;}

        private void metadata(String label,String content,float x) throws IOException {
            text(label.toUpperCase(Locale.ROOT),8,x,y,.3216f,.3765f,.4431f);
            text(content,10,x,y-15,.1255f,.1608f,.2118f);
        }

        private String invoiceDecimal(String raw,boolean sl,int minimumScale) {
            var n=new java.math.BigDecimal(raw).stripTrailingZeros();
            String number=n.setScale(Math.max(minimumScale,n.scale())).toPlainString();
            return sl?number.replace('.',','):number;
        }

        void bookedDocument(JsonNode data,boolean sl,String subtotal) throws IOException {
            text(t.issued()+": "+date(data,"issuedOn",sl),10,LEFT,y,.3216f,.3765f,.4431f);
            right(t.due()+": "+date(data,"dueDate",sl),10,LEFT+WIDTH,y,.3216f,.3765f,.4431f);
            y-=17;
            body(serviceLabel(data,sl)+": "+serviceDateText(data,sl));
            space(8);
            float w=(WIDTH-17)/2;
            var seller=quoteParty(data.path("seller"),w-24);
            var buyer=quoteParty(data.path("buyer"),w-24);
            float boxHeight=38+13*Math.max(seller.size(),buyer.size());
            if(y-boxHeight>=130){
                rectangle(LEFT,y-boxHeight,w,boxHeight,.9490f,.9608f,.9804f);
                rectangle(LEFT+w+17,y-boxHeight,w,boxHeight,.9490f,.9608f,.9804f);
                quotePartyBlock(t.seller(),seller,LEFT+12,y-17);
                quotePartyBlock(t.buyer(),buyer,LEFT+w+29,y-17);
                y-=boxHeight+23;
            }else{
                heading(t.seller());party(this,data.path("seller"),t);
                heading(t.buyer());party(this,data.path("buyer"),t);
                space(14);
            }
            quoteTableHeader(sl);
            int i=0;
            for(var item:data.path("lines")){
                quoteLine(++i,item,sl);
                if(data.path("pricesIncludeVat").asBoolean(false))showLineVat(data,item,sl);
            }
            space(16);
            ensure(91);
            float totalWidth=WIDTH*.66f, end=LEFT+WIDTH-13;
            rectangle(LEFT+WIDTH-totalWidth,y-70,totalWidth,70,.9294f,.9490f,.9843f);
            right((sl?"Vmesni seštevek":"Subtotal")+": "+(sl?subtotal.replace('.',','):subtotal)+" EUR",
                10,end,y-17,.3216f,.3765f,.4431f);
            right(t.invoiceDiscount()+": "+decimal(data,"documentDiscount",sl)+" %",10,end,y-34,.3216f,.3765f,.4431f);
            var total=t.total()+": "+decimal(data,"total",sl)+" EUR";
            float size=Math.min(18f,(totalWidth-26)*1000/font.getStringWidth(total));
            right(total,size,end,y-57,.1373f,.2980f,.5176f);
            y-=80;
            if(standardVat(data)){
                ensure(54);
                body((sl?"Davčna osnova":"Taxable amount")+": "+invoiceDecimal(value(data,"netTotal"),sl,2)+" EUR");
                body((sl?"DDV":"VAT")+" "+value(data,"vatRate")+" %: "+invoiceDecimal(value(data,"vatAmount"),sl,2)+" EUR");
                if(!value(data,"sellerVatNumber").isBlank())
                    body((sl?"ID za DDV izdajatelja":"Seller VAT ID")+": "+value(data,"sellerVatNumber"));
            }
            if(data.path("pricesIncludeVat").asBoolean(false))showGrossTax(data,sl);
            ensure(82);
            heading(sl?"Plačilo in DDV":"Payment and VAT");
            body(sl?"Plačilo: bančno nakazilo":"Payment: bank transfer");
            body("IBAN: "+BookedInvoiceContent.normalizedIban(value(data.path("seller"),"iban")));
            if(!standardVat(data)&&!grossVat(data))body(sl?"DDV ni obračunan po 94. členu ZDDV-1.":"VAT not charged under Article 94 of the Slovenian VAT Act (ZDDV-1).");
            if(!value(data,"notes").isBlank()){heading(t.notes());body(value(data,"notes"));}
        }

        void syntheticPaymentPanel(UpnQr.Payment payment,boolean sl) throws IOException {
            space(12);
            float height=143;ensure(height);
            rectangle(LEFT,y-height,WIDTH,height,.9490f,.9608f,.9804f);
            float x=LEFT+12, row=y-20, qrX=LEFT+WIDTH-UpnQr.SIZE_PT-12, qrY=y-height+12;
            text(sl?"VZORČNI UPN QR · NE PLAČUJ":"SAMPLE UPN QR · DO NOT PAY",12,x,row,.55f,.15f,.17f);
            String[] lines={
                (sl?"Prejemnik: ":"Recipient: ")+payment.recipient(),
                "IBAN: "+payment.iban(),
                (sl?"Sklic: ":"Reference: ")+payment.reference(),
                (sl?"Znesek: ":"Amount: ")+(sl?payment.amount().replace('.',','):payment.amount())+" EUR",
                (sl?"Rok: ":"Due: ")+(sl?payment.due().format(SL_DATE):payment.due().toString()),
                (sl?"Namen: ":"Purpose: ")+payment.purpose()
            };
            for(var line:lines){
                row-=16;
                var size=Math.min(10f,(qrX-x-10)*1000/font.getStringWidth(line));
                text(line,size,x,row,.19f,.24f,.32f);
            }
            UpnQr.draw(stream,UpnQr.encode(payment),qrX,qrY);
            y-=height+8;
        }

        void quoteDocument(JsonNode data,boolean sl) throws IOException {
            var dateA=t.issued()+": "+date(data,"quoteDate",sl);
            var dateB=t.due()+": "+date(data,"validThrough",sl);
            text(dateA,10,LEFT,y,.3216f,.3765f,.4431f);
            right(dateB,10,LEFT+WIDTH,y,.3216f,.3765f,.4431f);
            y-=32;

            float w=(WIDTH-17)/2;
            var seller=quoteParty(data.path("seller"),w-24);
            var buyer=quoteParty(data.path("buyer"),w-24);
            int rows=Math.max(seller.size(),buyer.size());
            float boxHeight=38+13*rows;
            rectangle(LEFT,y-boxHeight,w,boxHeight,.9490f,.9608f,.9804f);
            rectangle(LEFT+w+17,y-boxHeight,w,boxHeight,.9490f,.9608f,.9804f);
            quotePartyBlock(t.seller(),seller,LEFT+12,y-17);
            quotePartyBlock(t.buyer(),buyer,LEFT+w+29,y-17);
            y-=boxHeight+23;
            quoteTableHeader(sl);
            int n=0;
            for(var item:data.path("lines"))quoteLine(++n,item,sl);
            space(19);
            ensure(71);
            float totalWidth=WIDTH*.59f, x=LEFT+WIDTH-totalWidth;
            rectangle(x,y-57,totalWidth,57,.9294f,.9490f,.9843f);
            right(t.invoiceDiscount()+": "+decimal(data,"documentDiscount",sl)+" %",9,LEFT+WIDTH-13,y-17,.3216f,.3765f,.4431f);
            var total=t.total()+": "+decimal(data,"total",sl)+" EUR";
            float size=Math.min(19f,(totalWidth-26)*1000/font.getStringWidth(total));
            right(total,size,LEFT+WIDTH-13,y-40,.1373f,.2980f,.5176f);
            y-=67;
            if(!value(data,"notes").isBlank()){
                heading(t.notes());
                body(value(data,"notes"));
            }
        }

        private ArrayList<String> quoteParty(JsonNode party,float width) throws IOException {
            var lines=new ArrayList<String>();
            lines.addAll(wrapped(value(party,"name"),11,width));
            for(var s:java.util.List.of(value(party,"address"),
                    (value(party,"postalCode")+" "+value(party,"city")+" "+value(party,"country")).strip(),
                    prefix(t.tax(),value(party,"taxNumber")),prefix(t.reg(),value(party,"registrationNumber")))){
                if(!s.isBlank())lines.addAll(wrapped(s,10,width));
            }
            return lines;
        }

        private String prefix(String label,String s){return s.isBlank()?"":label+": "+s;}

        private void quotePartyBlock(String title,ArrayList<String> lines,float x,float yy) throws IOException {
            text(title.toUpperCase(Locale.ROOT),9,x,yy,.3216f,.3765f,.4431f);
            yy-=17;
            for(int i=0;i<lines.size();i++){
                if(!lines.get(i).isEmpty())text(lines.get(i),i==0?11:10,x,yy,.1255f,.1608f,.2118f);
                yy-=13;
            }
        }

        private void quoteTableHeader(boolean sl) throws IOException {
            y-=1;
            rectangle(LEFT,y-22,WIDTH,22,.1490f,.2078f,.3059f);
            String[] headings={"#",sl?"POSTAVKA":"ITEM",sl?"KOLIČINA":"QTY",sl?"CENA / EN.":"UNIT PRICE",sl?"POPUST":"DISCOUNT",sl?"ZNESEK":"AMOUNT"};
            for(int i=0;i<headings.length;i++)
                text(headings[i],8,i==0?QUOTE_X[i]+4:QUOTE_X[i],y-14,.9294f,.9490f,.9843f);
            y-=34;
        }

        private void quoteLine(int n,JsonNode item,boolean sl) throws IOException {
            quoteLine(n,item,sl,false);
        }

        private void quoteLine(int n,JsonNode item,boolean sl,boolean invoice) throws IOException {
            String unit=value(item,"unit");
            var values=java.util.List.of(String.valueOf(n),value(item,"description"),
                concise(decimal(item,"quantity",sl))+(invoice&&"1".equals(unit)?"":" "+unit),
                (invoice?invoiceDecimal(value(item,"price"),sl,2):concise(decimal(item,"price",sl)))+" EUR",
                concise(decimal(item,"discount",sl))+" %",decimal(item,"amount",sl)+" EUR");
            var columns=new ArrayList<ArrayList<String>>();
            for(int i=0;i<values.size();i++)columns.add(wrapped(values.get(i),i==1?10:9,QUOTE_WIDTH[i]));
            int rows=columns.stream().mapToInt(ArrayList::size).max().orElse(1);
            for(int row=0;row<rows;row++){
                if(y-14<54){newPage();quoteTableHeader(sl);}
                for(int i=0;i<columns.size();i++){
                    var cell=columns.get(i);
                    if(row<cell.size()&&!cell.get(row).isEmpty()){
                        if(i==5)right(cell.get(row),9,LEFT+WIDTH-3,y,.1373f,.2980f,.5176f);
                        else text(cell.get(row),i==1?10:9,i==0?QUOTE_X[i]+3:QUOTE_X[i],y,.1255f,.1608f,.2118f);
                    }
                }
                y-=14;
            }
            rule(LEFT,y+4,WIDTH);
            y-=8;
        }

        private String concise(String value) {
            return value.indexOf('.')>=0||value.indexOf(',')>=0?value.replaceFirst("0+$","").replaceFirst("[.,]$",""):value;
        }

        private ArrayList<String> wrapped(String s,float size,float width) throws IOException {
            var lines=new ArrayList<String>();
            for(String part:Normalizer.normalize(s,Normalizer.Form.NFC).split("\\R",-1))lines.addAll(wrap(part,size,width));
            return lines;
        }

        private void rule(float x,float yy,float width) throws IOException {
            rectangle(x,yy,width,.65f,.8667f,.8745f,.8902f);
        }

        private void rectangle(float x,float yy,float w,float h,float r,float g,float b) throws IOException {
            stream.setNonStrokingColor(r,g,b);
            stream.addRect(x,yy,w,h);
            stream.fill();
        }

        private void right(String s,float size,float x,float yy,float r,float g,float b) throws IOException {
            text(s,size,x-size*font.getStringWidth(s)/1000,yy,r,g,b);
        }

        void ensure(float need) throws IOException { if(y-need<48)newPage(); }
        void space(float pts) { y-=pts; }
        void heading(String title) throws IOException {
            space(13);ensure(42);
            paragraph(title,13,22,.1373f,.2980f,.5176f);
        }
        void body(String s) throws IOException { paragraph(s,10,16,.19f,.24f,.32f); }

        void paragraph(String source,float size,float step,float red,float green,float blue) throws IOException {
            for(String logical:Normalizer.normalize(source,Normalizer.Form.NFC).split("\\R",-1)) {
                for(String part:wrap(logical,size,WIDTH)) {
                    ensure(step);
                    if(!part.isEmpty())text(part,size,LEFT,y,red,green,blue);
                    y-=step;
                }
            }
        }

        private ArrayList<String> wrap(String input,float size,float limit) throws IOException {
            var out=new ArrayList<String>();
            var line=new StringBuilder();float width=0;int lastSpace=-1;
            for(var chars=input.codePoints().iterator();chars.hasNext();) {
                int cp=chars.nextInt();
                String glyph=glyph(cp);
                if(glyph.isEmpty())continue;
                float add=font.getStringWidth(glyph)*size/1000;
                if(width+add>limit && !line.isEmpty()) {
                    if(lastSpace>=0) {
                        out.add(line.substring(0,lastSpace));
                        line.delete(0,lastSpace+1);
                        width=font.getStringWidth(line.toString())*size/1000;
                    } else {
                        out.add(line.toString());line.setLength(0);width=0;
                    }
                    lastSpace=-1;
                    if(width+add>limit && !line.isEmpty()) {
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
