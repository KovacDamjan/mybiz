package si.mybiz.invoices;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class TestInvoiceIssuance {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Ljubljana");
    private final JdbcTemplate db;
    private final boolean enabled;
    private final InvoiceReadiness readiness;

    TestInvoiceIssuance(JdbcTemplate db, InvoiceReadiness readiness, @Value("${MYBIZ_TEST_ISSUANCE:false}") boolean enabled) {
        this.db=db;
        this.enabled=enabled;
        this.readiness=readiness;
    }

    boolean enabled() { return enabled; }

    @Transactional
    public Map<String,Object> issue(UUID org, UUID id, long expectedVersion, Principal actor) {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        long version = lockDraft(org, id);
        if(Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from official_invoices where organization_id=? and draft_id=?)
            """,Boolean.class,org,id)))throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft already issued");

        var previous = summary(org,id);
        if (!previous.isEmpty()) return previous;
        if (version!=expectedVersion) throw new ResponseStatusException(HttpStatus.CONFLICT,"Draft changed");
        LocalDate issuedOn = LocalDate.now(BUSINESS_ZONE);
        // Read live parties coherently in a single SQL statement while the draft is locked.
        var payload = db.queryForList("""
            select (jsonb_build_object(
                'schemaVersion',1,'mode','TEST','currency','EUR','paymentMethod','BANK_TRANSFER',
                'draftDate',d.invoice_date,'dueDate',d.due_date,'serviceDate',d.service_date,'serviceStartDate',d.service_start_date,'notes',d.notes,
                'documentDiscount',d.document_discount::text,'total',d.total::text,
                'seller',jsonb_build_object('name',o.legal_name,'address',o.address,'postalCode',o.postal_code,
                    'city',o.city,'taxNumber',o.tax_number,'registrationNumber',o.registration_number,'iban',o.iban),
                'buyer',jsonb_build_object('name',p.name,'address',p.address,'postalCode',p.postal_code,
                    'city',p.city,'country',p.country,'taxNumber',p.tax_number,'registrationNumber',p.registration_number),
                'lines',(select jsonb_agg(jsonb_build_object('description',l.description,'unit',l.unit,
                    'quantity',l.quantity::text,'price',l.price::text,'discount',l.discount::text,'amount',l.amount::text)
                    order by l.position) from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id)
            ) || document_logo_reference(o.document_logo_digest))::text as snapshot,
            (select u.id from users u where u.username=? and u.enabled) as actor_id
            from invoice_drafts d join organizations o on o.id=d.organization_id
            join business_partners p on p.organization_id=d.organization_id and p.id=d.partner_id
            where d.organization_id=? and d.id=? and p.country='SI' and p.kind in ('CUSTOMER','BOTH')
                and not d.domestic_standard_vat
                and (d.service_start_date is null or d.service_date<=?)
                and exists (select 1 from invoice_draft_lines l where l.organization_id=d.organization_id and l.draft_id=d.id)
            """,actor.getName(),org,id,issuedOn);
        if (payload.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Draft is not eligible for test issuance");
        var snapshot = payload.getFirst();
        if (snapshot.get("actor_id")==null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);

        long next = db.queryForObject("""
            insert into test_invoice_sequences(organization_id,issue_year,last_number) values(?,?,1)
            on conflict(organization_id,issue_year) do update set last_number=test_invoice_sequences.last_number+1
            returning last_number
            """,Long.class,org,issuedOn.getYear());
        db.update("""
            insert into test_invoice_issuances(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,snapshot)
            values(?,?,?,?,?,?,?,cast(? as jsonb))
            """,org,id,issuedOn.getYear(),next,issuedOn,snapshot.get("actor_id"),version,snapshot.get("snapshot"));
        return summary(org,id);
    }

    // Reviewed issuance writes only to the non-payable TEST series, regardless of the legacy flag.
    @Transactional
    public Map<String,Object> issueReviewed(UUID org, UUID id, long version, String fingerprint, Principal actor) {
        db.queryForList("select id from organizations where id=? for no key update",UUID.class,org);
        var actors = db.queryForList("""
            select u.id from users u join memberships m on m.user_id=u.id
            where u.username=? and u.enabled and m.organization_id=? and m.role='OWNER' for share of u,m
            """,UUID.class,actor.getName(),org);
        if (actors.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (lockDraft(org,id)!=version) throw reviewChanged();
        var previous=summary(org,id);
        if (!previous.isEmpty()) {
            var same=db.queryForObject("""
                select coalesce(snapshot->>'reviewFingerprint'=? and source_version=?,false)
                from test_invoice_issuances where organization_id=? and draft_id=?
                """,Boolean.class,fingerprint,version,org,id);
            if (!Boolean.TRUE.equals(same)) throw reviewChanged();
            return previous;
        }
        if (!readiness.currentVatEvidencePermits(org,id)) throw reviewChanged();
        try {
            var rows=db.queryForList("""
                with input(org,draft,version,issue_day) as (values (?::uuid,?::uuid,?::bigint,
                    (clock_timestamp() at time zone 'Europe/Ljubljana')::date)),
                reviewed as materialized (
                    select *,build_reviewed_invoice_snapshot(org,draft,version,issue_day) as payload from input
                ), approved as (
                    select *,extract(year from issue_day)::integer as issue_year from reviewed
                    where official_invoice_review_fingerprint(org,draft,version,payload)=?
                ), number as (
                    insert into test_invoice_sequences(organization_id,issue_year,last_number)
                    select org,issue_year,1 from approved
                    on conflict(organization_id,issue_year) do update set last_number=test_invoice_sequences.last_number+1
                    returning organization_id, issue_year, last_number
                )
                insert into test_invoice_issuances(organization_id,draft_id,issue_year,sequence_number,issued_on,issued_by,source_version,snapshot)
                select a.org,a.draft,a.issue_year,n.last_number,a.issue_day,?,a.version,
                    a.payload || jsonb_build_object('mode','TEST','reviewFingerprint',?,'draftDate',a.issue_day)
                from approved a join number n on n.organization_id=a.org and n.issue_year=a.issue_year
                returning test_number, issued_on::text as issued_on, source_version, 'TEST' as mode
                """,org,id,version,fingerprint,actors.getFirst(),fingerprint);
            if (rows.isEmpty()) throw reviewChanged();
            return rows.getFirst();
        } catch (org.springframework.dao.DataAccessException e) {
            if (e.getMostSpecificCause() instanceof java.sql.SQLException sql) {
                if ("P0002".equals(sql.getSQLState())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                if ("23514".equals(sql.getSQLState())) throw reviewChanged();
            }
            throw e;
        }
    }

    private static ResponseStatusException reviewChanged() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"Invoice review changed");
    }

    long lockDraft(UUID org, UUID id) {
        var versions = db.queryForList("select version from invoice_drafts where organization_id=? and id=? for update",
            Long.class,org,id);
        if (versions.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return versions.getFirst();
    }

    Map<String,Object> summary(UUID org, UUID id) {
        var rows = db.queryForList("""
            select test_number, issued_on::text as issued_on, source_version, 'TEST' as mode
            from test_invoice_issuances where organization_id=? and draft_id=?
            """,org,id);
        return rows.isEmpty() ? Map.of() : rows.getFirst();
    }

    String readSnapshot(UUID org, UUID id, boolean forPdf) {
        var rows = db.queryForList("""
            select ((case when ? then document_pdf_snapshot(organization_id,snapshot) else snapshot end)
                || jsonb_build_object('number',test_number,'issuedOn',issued_on))::text
            from test_invoice_issuances where organization_id=? and draft_id=?
            """,String.class,forPdf,org,id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.getFirst();
    }
}
