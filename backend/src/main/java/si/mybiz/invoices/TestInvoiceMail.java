package si.mybiz.invoices;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Builds an internal synthetic-only MIME message. No mail client, network access, user
 * address, document lookup or application entry point is supplied by this class.
 */
final class TestInvoiceMail {
    static final String FROM="mybiz-rehearsal@sender.invalid";
    static final String TO="mybiz-rehearsal@recipient.invalid";
    static final int MAX_PDF=8*1024*1024;
    private static final String CRLF="\r\n";
    private static final byte[] PDF_HEADER="%PDF-".getBytes(StandardCharsets.US_ASCII);
    private TestInvoiceMail() {}

    static byte[] prepare(String recipient,String filename,byte[] pdf,UUID attempt,Instant composedAt) {
        if(!TO.equals(recipient))throw new IllegalArgumentException("Only the synthetic recipient is allowed");
        Objects.requireNonNull(attempt);
        Objects.requireNonNull(composedAt);
        if(filename==null||!filename.matches("TEST-[0-9]{4}-[1-9][0-9]{0,18}-(sl|en)\\.pdf"))
            throw new IllegalArgumentException("Only an identified TEST invoice PDF is allowed");
        if(pdf==null||pdf.length<PDF_HEADER.length||pdf.length>MAX_PDF)
            throw new IllegalArgumentException("PDF is missing or over the test limit");
        for(int i=0;i<PDF_HEADER.length;i++)
            if(pdf[i]!=PDF_HEADER[i])throw new IllegalArgumentException("Attachment is not a PDF");
        boolean sl=filename.endsWith("-sl.pdf");
        String number=filename.substring(0,filename.length()-7);
        String boundary="mybiz-rehearsal-"+attempt;
        // The invoice number stays on a separate, folded header continuation.
        String subject=sl?"Preizkus pošte MyBiz:":"MyBiz mail rehearsal:";
        String body=(sl?"Preizkus e-pošte MyBiz. Priponka je testni račun in ni namenjena plačilu."
            :"MyBiz email rehearsal. The attachment is a test invoice and is not payable.")+CRLF;
        var out=new StringBuilder();
        line(out,"Date: "+DateTimeFormatter.RFC_1123_DATE_TIME.format(composedAt.atOffset(ZoneOffset.UTC)));
        line(out,"From: "+FROM);
        line(out,"To: "+TO);
        line(out,"Message-ID: <"+attempt+"@sender.invalid>");
        line(out,"Subject: =?UTF-8?B?"+Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8))+"?=");
        line(out," "+number);
        line(out,"MIME-Version: 1.0");
        line(out,"Content-Type: multipart/mixed;");
        line(out," boundary=\""+boundary+"\"");
        line(out,"");
        line(out,"--"+boundary);
        line(out,"Content-Type: text/plain; charset=UTF-8");
        line(out,"Content-Transfer-Encoding: base64");
        line(out,"");
        part(out,body.getBytes(StandardCharsets.UTF_8));
        line(out,"--"+boundary);
        line(out,"Content-Type: application/pdf");
        line(out,"Content-Transfer-Encoding: base64");
        line(out,"Content-Disposition: attachment;");
        line(out," filename=\""+filename+"\"");
        line(out,"");
        part(out,pdf);
        line(out,"--"+boundary+"--");
        return out.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static void line(StringBuilder out,String text){out.append(text).append(CRLF);}
    private static void part(StringBuilder out,byte[] content){
        line(out,Base64.getMimeEncoder(76,CRLF.getBytes(StandardCharsets.US_ASCII)).encodeToString(content));
    }
}
