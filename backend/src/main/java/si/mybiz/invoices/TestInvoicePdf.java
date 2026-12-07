package si.mybiz.invoices;

import java.io.IOException;
import org.springframework.stereotype.Component;

@Component
class TestInvoicePdf {
    private final InvoicePdfRenderer renderer;

    TestInvoicePdf(InvoicePdfRenderer renderer) { this.renderer=renderer; }

    InvoicePdfRenderer.Document render(String snapshot,boolean sl) throws IOException {
        return renderer.renderTest(snapshot,sl);
    }

    InvoicePdfRenderer.Document renderDraft(String snapshot,boolean sl) throws IOException {
        return renderer.renderDraft(snapshot,sl);
    }

    InvoicePdfRenderer.Document renderReview(String snapshot,boolean sl) throws IOException {
        return renderer.renderReviewSample(snapshot,sl);
    }
}
