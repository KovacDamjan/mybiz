package si.mybiz.tax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import si.mybiz.tax.AnnualTaxReviewController.Input;
import si.mybiz.tax.AnnualTaxReviewController.Insurance;
import si.mybiz.tax.AnnualTaxReviewController.Regime;
import si.mybiz.tax.AnnualTaxReviewController.RevenueItem;
import si.mybiz.tax.AnnualTaxReviewController.RevenueKind;
import si.mybiz.tax.AnnualXmlExportController.Blocker;
import si.mybiz.tax.AnnualXmlExportController.Invoice;

class AnnualXmlExportControllerTest {
    private static final UUID ID=UUID.fromString("6d5f169a-56c1-4994-839a-456b2044e606");
    private static final LocalDate DATE=LocalDate.of(2026,1,31);
    private static final Invoice ISSUED=new Invoice(ID,"2026-1",DATE,"2026-01-01","2026-01-31",new BigDecimal("100.00"));

    @Test void immutableNetEvidenceMatchesReviewWithoutCashOrVat() {
        var item=invoice("100.00");
        assertNull(AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(item)),List.of(ISSUED)));
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("122.00",List.of(invoice("122.00"))),List.of(ISSUED)));
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("101.00",List.of(item)),List.of(ISSUED)));
    }

    @Test void editedMissingDuplicateAndCrossPeriodSourcesFailClosed() {
        var item=invoice("100.00");
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(item)),List.of()));
        var edited=new RevenueItem(RevenueKind.ISSUED_INVOICE,ID,"2026-9","100.00","Synthetic","2026-01-31","2026-01-31","2026-01-01");
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(edited)),List.of(ISSUED)));
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("200.00",List.of(item,item)),List.of(ISSUED)));
        var crossPeriod=new Invoice(ID,"2026-1",DATE,"2025-12-30","2026-01-31",new BigDecimal("100.00"));
        assertEquals(Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(item)),List.of(crossPeriod)));
        var external=new RevenueItem(RevenueKind.EXTERNAL,null,"Other","100.00","Synthetic",null,null);
        assertEquals(Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(external)),List.of()));
        assertEquals(Blocker.REVENUE_EVIDENCE_REQUIRED,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of()),List.of()));
    }

    @Test void allDocumentsMustBeAccountedForIncludingSignedCreditsAndLaterIssuedInvoices() {
        var creditId=UUID.randomUUID();
        var credit=new Invoice(creditId,"CN-2026-1",DATE,"2026-01-01","2026-01-31",
            new BigDecimal("-25.00"),RevenueKind.CREDIT_NOTE,true);
        var creditItem=new RevenueItem(RevenueKind.CREDIT_NOTE,creditId,credit.reference(),"-25.00","Synthetic",
            "2026-01-31","2026-01-31","2026-01-01");
        assertNull(AnnualXmlExportController.evidenceBlocker(input("75.00",List.of(invoice("100.00"),creditItem)),List.of(ISSUED,credit)));
        assertEquals(Blocker.REVENUE_DOCUMENTS_MISSING,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(invoice("100.00"))),List.of(ISSUED,credit)));
        assertEquals(Blocker.REVENUE_DOCUMENTS_MISSING,
            AnnualXmlExportController.evidenceBlocker(input("0.00",List.of()),List.of(ISSUED)));
        assertNull(AnnualXmlExportController.evidenceBlocker(input("0.00",List.of()),List.of()));
        var tampered=new RevenueItem(RevenueKind.ISSUED_INVOICE,ID,"2026-1","100.00","Synthetic",
            "2026-01-31","2026-01-31","2026-01-02");
        assertEquals(Blocker.REVENUE_EVIDENCE_MISMATCH,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(tampered)),List.of(ISSUED)));
        var boundary=new Invoice(UUID.randomUUID(),"2026-2",DATE,"2025-12-30","2026-01-31",new BigDecimal("2.00"));
        assertEquals(Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE,
            AnnualXmlExportController.evidenceBlocker(input("100.00",List.of(invoice("100.00"))),List.of(ISSUED,boundary)));
    }

    private static Input input(String revenue,List<RevenueItem> items){
        return new Input(1,LocalDate.of(2026,1,1),LocalDate.of(2026,12,31),Regime.NORMIRANI,
            Insurance.PART_TIME,revenue,"Synthetic revenue",null,"","0.00","999.00",null,"",items,null);
    }

    private static RevenueItem invoice(String amount) {
        return new RevenueItem(RevenueKind.ISSUED_INVOICE,ID,"2026-1",amount,"Synthetic","2026-01-31","2026-01-31","2026-01-01");
    }
}
