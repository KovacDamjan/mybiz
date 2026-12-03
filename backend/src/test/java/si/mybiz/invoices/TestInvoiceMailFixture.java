package si.mybiz.invoices;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/** Runnable only from the isolated test runner; production JAR excludes test sources. */
final class TestInvoiceMailFixture {
    public static void main(String[] args) throws Exception {
        if(args.length!=4)throw new IllegalArgumentException("Expected recipient, filename, PDF fixture and rehearsal ID");
        var path=Path.of(args[2]);
        if(Files.size(path)>TestInvoiceMail.MAX_PDF)throw new IllegalArgumentException("PDF fixture is too large");
        var bytes=TestInvoiceMail.prepare(args[0],args[1],Files.readAllBytes(path),UUID.fromString(args[3]),
            Instant.parse("2026-01-02T03:04:05Z"));
        System.out.write(bytes);
    }
}
