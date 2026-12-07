package si.mybiz.invoices;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static si.mybiz.directory.PartnerDirectory.VatStatus.*;
import static si.mybiz.invoices.InvoiceVatSettings.Status.*;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import si.mybiz.directory.PartnerDirectory;
import si.mybiz.identity.OrganizationAccess;

class InvoiceVatDirectoryTest {
    private final UUID orgId=UUID.randomUUID(), owner=UUID.randomUUID();
    private final Principal actor=()->"directory-test";
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final PartnerDirectory directory=mock(PartnerDirectory.class);
    private final InvoiceVatSettings settings=new InvoiceVatSettings(db,mock(OrganizationAccess.class),directory);
    private final InvoiceVatSettings.Profile pending=new InvoiceVatSettings.Profile(1,UNCONFIRMED,null,null,null,null);

    @ParameterizedTest
    @EnumSource(value=PartnerDirectory.VatStatus.class,names={"IDENTIFIED","LIMITED","GROUP"})
    void confirmedRegistrationResolvesPreviouslySavedUnconfirmedStatusOnlyOnce(PartnerDirectory.VatStatus code) {
        source(code);
        var other=new InvoiceVatSettings.Profile(2,OTHER,null,null,null,code);
        when(db.queryForList(contains("select u.id"),eq(UUID.class),eq(actor.getName()),eq(orgId)))
            .thenReturn(List.of(owner));
        when(db.query(contains("from invoice_vat_attestations"),org.mockito.ArgumentMatchers.<RowMapper<InvoiceVatSettings.Profile>>any(),eq(orgId)))
            .thenReturn(List.of(pending),List.of(pending),List.of(other),List.of(other));

        var first=settings.fromDirectory(actor,orgId);
        assertTrue(first.applied());
        assertEquals(OTHER,first.profile().status());
        assertEquals(code,first.profile().fursStatus());
        assertEquals(2,first.profile().revision());
        assertFalse(settings.fromDirectory(actor,orgId).applied());
        verify(db,times(1)).update(contains("insert into invoice_vat_attestations"),eq(orgId),eq("OTHER"),isNull(),isNull(),eq(owner),eq(code.name()),eq("12345678"));
    }

    @Test void positiveMatchReportsEvidenceButKeepsManuallyConfirmedExemption() {
        source(LIMITED);
        var date=LocalDate.of(2027,1,1);
        var confirmed=new InvoiceVatSettings.Profile(2,SI_SMALL_BUSINESS_EXEMPT,date,date.plusYears(1),null,null);
        existing(confirmed);
        var result=settings.fromDirectory(actor,orgId);
        assertFalse(result.applied());
        assertEquals(LIMITED,result.evidence().status());
        assertEquals(confirmed,result.profile());
        verify(db,never()).update(anyString(),any(Object[].class));
    }

    @Test void missingOrUnavailableListingDoesNotGuessAnExemption() {
        existing(pending);
        for(var code:List.of(NOT_LISTED,NOT_FOUND,UNKNOWN,INVALID_TAX_NUMBER,UNAVAILABLE)) {
            source(code);
            var result=settings.fromDirectory(actor,orgId);
            assertFalse(result.applied());
            assertEquals(pending,result.profile());
        }
        verify(db,never()).update(anyString(),any(Object[].class));
    }

    private void existing(InvoiceVatSettings.Profile profile) {
        when(db.query(contains("from invoice_vat_attestations"),org.mockito.ArgumentMatchers.<RowMapper<InvoiceVatSettings.Profile>>any(),eq(orgId)))
            .thenReturn(List.of(profile));
    }

    private void source(PartnerDirectory.VatStatus status) {
        when(db.queryForObject(contains("select tax_number"),eq(String.class),eq(orgId))).thenReturn("12345678");
        when(directory.vat("12345678")).thenReturn(new PartnerDirectory.VatEvidence(status,null));
    }
}
