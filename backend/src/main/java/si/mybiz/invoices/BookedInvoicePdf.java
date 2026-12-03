package si.mybiz.invoices;

import java.io.IOException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

// Deliberately internal. There is no HTTP route to render a booked record or issue an invoice.
@Service
class BookedInvoicePdf {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final TestInvoiceIssuance testMode;
    private final InvoicePdfRenderer renderer;

    BookedInvoicePdf(JdbcTemplate db,OrganizationAccess access,TestInvoiceIssuance testMode,InvoicePdfRenderer renderer) {
        this.db=db;
        this.access=access;
        this.testMode=testMode;
        this.renderer=renderer;
    }

    @Transactional(readOnly=true)
    public InvoicePdfRenderer.Document renderSample(Principal owner,UUID org,UUID draft,boolean sl) throws IOException {
        access.require(owner,org,true);
        if(!testMode.enabled())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var booked=db.query("""
            select issue_year,sequence_number,issued_on,vat_attestation_id,document_pdf_snapshot(organization_id,snapshot)::text
            from official_invoices where organization_id=? and draft_id=?
            """,(rs,row)->new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),
                rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),org,draft);
        if(booked.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return renderer.renderBookedSample(booked.getFirst(),sl);
    }
}
