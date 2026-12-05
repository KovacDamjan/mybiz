package si.mybiz.invoices;

import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import tools.jackson.databind.JsonNode;

/** Internal UPN QR primitive for the domestic service-invoice profile. No preview, issue or download route. */
final class UpnQr {
    private static final Charset CHARSET=Charset.forName("ISO-8859-2");
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM.uuuu",Locale.ROOT);
    private static final int SYMBOL=77, QUIET=4;
    private static final float MODULE_PT=0.42333333f*72f/25.4f;
    static final float SIZE_PT=(SYMBOL+2*QUIET)*MODULE_PT;

    private UpnQr() {}

    record Payment(String payerName,String payerAddress,String payerCity,long cents,String purpose,LocalDate due,
                   String iban,String reference,String recipient,String recipientAddress,String recipientCity) {
        String amount(){return BigDecimal.valueOf(cents,2).toPlainString();}
    }

    static QRCode fromBookedSnapshot(JsonNode snapshot) {
        return encode(payment(snapshot));
    }

    static QRCode encode(Payment payment) {
        try {
            return Encoder.encode(payload(payment),ErrorCorrectionLevel.M,
                Map.of(EncodeHintType.CHARACTER_SET,CHARSET.name(),EncodeHintType.QR_VERSION,15));
        } catch(WriterException e) {
            throw new IllegalStateException("Validated UPN QR data did not fit the required encoding",e);
        }
    }

    static String payload(JsonNode frozen) {
        return payload(payment(frozen));
    }

    // Only use immutable ledger data. The explicit payment block has to be present;
    // no default sklic, missing-account substitution, or lookups of mutable profiles.
    static Payment payment(JsonNode frozen) {
        var buyer=frozen.path("buyer");
        var seller=frozen.path("seller");
        var payment=frozen.path("upn");
        var version=frozen.path("schemaVersion");
        if(!"OFFICIAL".equals(value(frozen,"mode")) ||
            !version.isIntegralNumber() || !"1".equals(version.asText()) ||
            !"EUR".equals(value(frozen,"currency")) ||
            !"BANK_TRANSFER".equals(value(frozen,"paymentMethod")) ||
            !"SI".equals(value(buyer,"country")) || !payment.isObject() || payment.size()!=3)
            throw invalid("Unsupported or incomplete invoice snapshot");

        var iban=value(seller,"iban").replace(" ","").toUpperCase(Locale.ROOT);
        if(!iban.matches("SI[0-9]{17}") || !mod97(iban.substring(4)+"2818"+iban.substring(2,4)))
            throw invalid("Invalid Slovenian recipient IBAN");

        var reference=value(payment,"reference");
        // Deliberately support only the SI00 model; no modulo digit is defined for it.
        if(!reference.matches("SI00[0-9]{1,12}(-[1-9][0-9]{0,11}){0,2}")
            || reference.substring(4).replace("-","").length()>20)
            throw invalid("Unsupported or invalid SI00 payment reference");
        var purpose=value(payment,"purpose");
        if(!"SCVE".equals(value(payment,"purposeCode")))throw invalid("Unsupported service payment purpose code");

        var total=value(frozen,"total");
        if(!total.matches("[0-9]{1,9}\\.[0-9]{2}"))throw invalid("Invoice must have an exact EUR total");
        var cents=new BigDecimal(total).movePointRight(2).longValueExact();
        if(cents<=0)throw invalid("Payment amount must be positive");

        var due=value(frozen,"dueDate");
        if(!due.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}"))throw invalid("Missing or invalid due date");
        LocalDate date;
        try { date=LocalDate.parse(due); }
        catch(java.time.DateTimeException e) { throw invalid("Invalid due date"); }

        return new Payment(field(value(buyer,"name"),33),field(value(buyer,"address"),33),city(buyer),cents,
            field(purpose,42),date,iban,reference,field(value(seller,"name"),33),field(value(seller,"address"),33),city(seller));
    }

    private static String payload(Payment payment) {
        String fields=String.join("\n","UPNQR","","","","",
            payment.payerName(),payment.payerAddress(),payment.payerCity(),
            String.format(Locale.ROOT,"%011d",payment.cents()),"","","SCVE",payment.purpose(),DATE.format(payment.due()),
            payment.iban(),payment.reference(),payment.recipient(),payment.recipientAddress(),payment.recipientCity())+"\n";
        // An ISO-8859-2 encoded character is one byte; all text fields have already been checked.
        int bytes=fields.getBytes(CHARSET).length;
        if(bytes+4>411)throw invalid("UPN QR payload too long");
        return fields+String.format(Locale.ROOT,"%03d\n",bytes);
    }

    private static String value(JsonNode n,String key) {
        var value=n.path(key);
        return value.isTextual()?value.asText():"";
    }

    private static String city(JsonNode party) {
        var postal=value(party,"postalCode");
        if(!postal.matches("[0-9]{4}"))throw invalid("Missing or invalid Slovenian postal code");
        return field(postal+" "+field(value(party,"city"),33),33);
    }

    private static String field(String raw,int max) {
        if(raw.codePoints().anyMatch(cp->Character.isISOControl(cp)
                || (cp!=' ' && (Character.isSpaceChar(cp)||Character.isWhitespace(cp)))))
            throw invalid("UPN QR field contains unsupported whitespace or controls");
        var text=Normalizer.normalize(raw.strip(),Normalizer.Form.NFC);
        if(text.isEmpty() || text.length()>max || !CHARSET.newEncoder().canEncode(text))
            throw invalid("UPN QR field missing, too long or not encodable");
        return text;
    }

    private static boolean mod97(String digits) {
        int remainder=0;
        for(int i=0;i<digits.length();i++)remainder=(remainder*10+digits.charAt(i)-'0')%97;
        return remainder==1;
    }

    /** x and y are the lower left of the white square, including the four-module quiet zone. */
    static void draw(PDPageContentStream stream,QRCode qr,float x,float y) throws IOException {
        var m=qr.getMatrix();
        if(m.getWidth()!=SYMBOL || m.getHeight()!=SYMBOL)throw invalid("Wrong QR dimensions");
        stream.saveGraphicsState();
        stream.setNonStrokingColor(1f,1f,1f);
        stream.addRect(x,y,SIZE_PT,SIZE_PT);
        stream.fill();
        stream.setNonStrokingColor(0f,0f,0f);
        for(int row=0;row<SYMBOL;row++){
            for(int col=0;col<SYMBOL;){
                if(m.get(col,row)!=1){col++;continue;}
                int first=col++;
                while(col<SYMBOL && m.get(col,row)==1)col++;
                stream.addRect(x+(QUIET+first)*MODULE_PT,y+(QUIET+SYMBOL-1-row)*MODULE_PT,
                    (col-first)*MODULE_PT,MODULE_PT);
            }
        }
        stream.fill();
        stream.restoreGraphicsState();
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException(reason);
    }
}
