package si.mybiz.administration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;

/**
 * An explicitly armed one-time reset for a single-owner synthetic installation.
 * No normal invoice or organization endpoint grants this capability.
 */
@RestController
@RequestMapping("/api/v1/organizations/{org}/administration/synthetic-reset")
public class SyntheticResetController {
    private static final String PHRASE="IZBRIŠI VSE FIKTIVNE PODATKE";
    private static final String BUSINESS_TABLES="""
        annual_invoice_targets,annual_tax_review_revisions,booked_invoice_sample_pdfs,business_partners,
        credit_note_draft_lines,credit_note_drafts,expense_attachments,expense_categories,fixed_asset_movements,
        fixed_assets,incoming_expenses,invoice_delivery_events,invoice_draft_lines,invoice_drafts,
        invoice_vat_attestations,official_credit_notes,official_credit_sequences,official_invoice_originals,official_invoice_sequences,official_invoices,
        payment_allocations,payment_receipts,price_history,products,recurring_contract_lines,recurring_contracts,
        recurring_invoice_runs,sales_quote_lines,sales_quotes,service_categories,tax_calendar_advance_profiles,
        tax_calendar_marks,tax_calendar_profiles,tax_filing_archive_files,tax_filing_archive_invalidations,
        tax_filing_archive,test_invoice_issuances,test_invoice_maintenance_backups,test_invoice_sequences,units
        """.replace("\n"," ");
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final String token;

    public SyntheticResetController(JdbcTemplate db,OrganizationAccess access,
            @Value("${MYBIZ_SYNTHETIC_RESET_TOKEN:}") String token) {
        this.db=db;this.access=access;this.token=token;
    }

    public record Counts(long issued,long test,long drafts,long partners,long services) {}
    public record Status(boolean armed,boolean used,boolean supported,Counts counts) {}
    public record Request(String token,String confirmation) {}

    @GetMapping
    public ResponseEntity<Status> status(Principal user,@PathVariable UUID org) {
        access.require(user,org,true);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Status(armed(),used(),soleInstallation(org),counts(org)));
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Void> reset(Principal user,@PathVariable UUID org,@RequestBody Request cmd) {
        access.require(user,org,true);
        if(!armed()||cmd==null||!PHRASE.equals(cmd.confirmation())||cmd.token()==null
                ||!cmd.token().matches("[0-9A-Fa-f]{48,128}")
                ||!MessageDigest.isEqual(bytes(token),bytes(cmd.token())))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        db.execute("SET LOCAL lock_timeout='5s'");
        db.execute("LOCK TABLE organizations,users,memberships,synthetic_reset_receipt IN SHARE ROW EXCLUSIVE MODE");
        access.require(user,org,true);
        if(!soleInstallation(org)||used()||!knownBusinessScope())throw new ResponseStatusException(HttpStatus.CONFLICT);
        // No CASCADE: an unexpected cross-table dependency must roll the entire operation back.
        // Auth credentials, membership, second factor and the statutory-rate dictionary are not targeted.
        // A legacy SAMPLE archive has its own statement-level guard. The named trigger is
        // suspended only under PostgreSQL's exclusive table lock and restored in this transaction;
        // DB rollback also restores its original state on any failure.
        db.execute("ALTER TABLE booked_invoice_sample_pdfs DISABLE TRIGGER booked_invoice_sample_pdfs_no_truncate");
        db.execute("TRUNCATE TABLE "+BUSINESS_TABLES+" RESTART IDENTITY RESTRICT");
        db.execute("ALTER TABLE booked_invoice_sample_pdfs ENABLE TRIGGER booked_invoice_sample_pdfs_no_truncate");
        db.update("""
            UPDATE organizations SET legal_name='MyBiz', address='', postal_code='', city='',tax_number='',
                registration_number='',iban='',document_logo_digest=NULL WHERE id=?
            """,org);
        // Branding bytes are immutable in ordinary operation. This exclusive access and trigger
        // change are transactional and reachable only through the temporary maintenance gate.
        db.execute("ALTER TABLE document_logos DISABLE TRIGGER document_logos_immutable");
        db.update("DELETE FROM document_logos WHERE organization_id=?",org);
        db.execute("ALTER TABLE document_logos ENABLE TRIGGER document_logos_immutable");
        db.update("INSERT INTO synthetic_reset_receipt(one_time) VALUES (true)");
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private boolean armed(){return token.matches("[0-9A-Fa-f]{48,128}");}
    private boolean used(){return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM synthetic_reset_receipt)",Boolean.class));}
    private boolean soleInstallation(UUID org){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT (SELECT count(*) FROM organizations)=1 AND (SELECT count(*) FROM users)=1
                AND (SELECT count(*) FROM memberships)=1
                AND EXISTS (SELECT 1 FROM memberships WHERE organization_id=? AND role='OWNER')
            """,Boolean.class,org));
    }
    private boolean knownBusinessScope() {
        var scope=new HashSet<>(Arrays.asList(BUSINESS_TABLES.replaceAll("\\s","").split(",")));
        scope.addAll(List.of("memberships","document_logos"));
        return scope.equals(new HashSet<>(db.queryForList("""
            SELECT c.table_name FROM information_schema.columns c
            JOIN information_schema.tables t ON t.table_schema=c.table_schema AND t.table_name=c.table_name
            WHERE c.table_schema='public' AND c.column_name='organization_id' AND t.table_type='BASE TABLE'
            """,String.class)));
    }
    private Counts counts(UUID org) {
        return db.queryForObject("""
            SELECT (SELECT count(*) FROM official_invoices WHERE organization_id=?),
                (SELECT count(*) FROM test_invoice_issuances WHERE organization_id=?),
                (SELECT count(*) FROM invoice_drafts d WHERE organization_id=?
                    AND NOT EXISTS (SELECT 1 FROM official_invoices i WHERE i.organization_id=d.organization_id AND i.draft_id=d.id)
                    AND NOT EXISTS (SELECT 1 FROM test_invoice_issuances t WHERE t.organization_id=d.organization_id AND t.draft_id=d.id)),
                (SELECT count(*) FROM business_partners WHERE organization_id=?),
                (SELECT count(*) FROM products WHERE organization_id=?)
            """,(rs,n)->new Counts(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5)),org,org,org,org,org);
    }
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.US_ASCII);}
}
