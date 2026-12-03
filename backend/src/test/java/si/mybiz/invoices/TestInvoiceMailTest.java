package si.mybiz.invoices;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TestInvoiceMailTest {
    private static final byte[] PDF="%PDF-1.7\r\nSynthetic header".getBytes(StandardCharsets.US_ASCII);
    private static final Instant FIXED=Instant.parse("2026-01-02T03:04:05Z");
    private static final UUID ID=UUID.fromString("c2ddeb10-59ea-4316-82cf-3fce55d3b8f1");
    private static final String FILENAME="TEST-2026-42-sl.pdf";

    @Test void buildsRepeatableMessageWithoutDependingOnProcessHostname() {
        byte[] first=TestInvoiceMail.prepare(TestInvoiceMail.TO,FILENAME,PDF,ID,FIXED);
        assertArrayEquals(first,TestInvoiceMail.prepare(TestInvoiceMail.TO,FILENAME,PDF,ID,FIXED));
        String mime=new String(first,StandardCharsets.US_ASCII);
        assertTrue(mime.contains("Message-ID: <"+ID+"@sender.invalid>\r\n"));
        assertTrue(mime.contains("To: "+TestInvoiceMail.TO+"\r\n"));
        assertTrue(mime.contains("\r\n TEST-2026-42\r\n"));
        assertFalse(mime.replace("\r\n","").contains("\n"));
    }

    @Test void deniesRealOrInjectedHeadersAndUnsupportedArtifacts(){
        for(String to:new String[]{"actual@example.org","another@recipient.invalid",
            TestInvoiceMail.TO+"\r\nBcc: sneaked@example.org",null})
            assertThrows(IllegalArgumentException.class,()->TestInvoiceMail.prepare(to,FILENAME,PDF,ID,FIXED));
        for(String name:new String[]{"2026-42-sl.pdf","SAMPLE-2026-42-en.pdf","quote-42-en.pdf","../../"+FILENAME,
            "TEST-2026-0-sl.pdf","TEST-2026-42-sl.pdf\r\nBcc: sneaked@example.org","TEST-2026-42-it.pdf"})
            assertThrows(IllegalArgumentException.class,()->TestInvoiceMail.prepare(TestInvoiceMail.TO,name,PDF,ID,FIXED));
        assertThrows(IllegalArgumentException.class,()->TestInvoiceMail.prepare(TestInvoiceMail.TO,FILENAME,new byte[0],ID,FIXED));
        assertThrows(IllegalArgumentException.class,()->TestInvoiceMail.prepare(TestInvoiceMail.TO,FILENAME,new byte[TestInvoiceMail.MAX_PDF+1],ID,FIXED));
    }
}
