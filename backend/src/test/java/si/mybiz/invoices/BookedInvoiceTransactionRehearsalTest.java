package si.mybiz.invoices;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.Principal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import tools.jackson.databind.ObjectMapper;

/** Test-only coordination of the installed SQL ledger and the already guarded SAMPLE archive. */
@EnabledIfEnvironmentVariable(named="MYBIZ_PDF_DB_URL",matches=".+")
@EnabledIfEnvironmentVariable(named="MYBIZ_BOOKED_TRANSACTION_REHEARSAL",matches="1")
class BookedInvoiceTransactionRehearsalTest {
    private final UUID org=UUID.randomUUID(), other=UUID.randomUUID(), draft=UUID.randomUUID(), buyer=UUID.randomUUID();
    private final UUID ownerId=UUID.randomUUID(), viewerId=UUID.randomUUID();
    private final Principal owner=()->"booked-pair-owner-"+ownerId, viewer=()->"booked-pair-viewer-"+viewerId;
    private JdbcTemplate db;
    private OrganizationAccess access;
    private TransactionTemplate nested;

    private record Captured(long sequence, List<BookedSampleArchive.ArchivedSample> samples) {}

    @Test void checkedReviewNumberAuditAndBilingualPairShareOneRollbackBoundary() {
        var ds=new DriverManagerDataSource(System.getenv("MYBIZ_PDF_DB_URL"),"mybiz",
            System.getenv("MYBIZ_PDF_DB_PASSWORD"));
        db=new JdbcTemplate(ds);
        access=new OrganizationAccess(db);
        assertEquals(Boolean.TRUE,db.queryForObject("""
            select current_database()='mybiz' and not exists(select 1 from official_invoices)
                and not exists(select 1 from official_invoice_sequences)
                and not exists(select 1 from booked_invoice_sample_pdfs)
            """,Boolean.class),"A clean disposable application database is required");
        var manager=new DataSourceTransactionManager(ds);
        var outer=new TransactionTemplate(manager);
        nested=new TransactionTemplate(manager);
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        outer.executeWithoutResult(status->{
            status.setRollbackOnly(); // no rehearsal record survives this test
            var issue=seed();
            var review=db.queryForObject("""
                select official_invoice_review_fingerprint(?,?,1,build_official_invoice_snapshot(?,?,1,?))
                """,String.class,org,draft,org,draft,issue);
            assertNotNull(review);
            var forbiddenRender=new InvoicePdfRenderer(new ObjectMapper()) {
                @Override Document renderBookedSample(BookedData data, boolean sl) {
                    throw new AssertionError("This path must never render");
                }
            };
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->capture(owner,org,review,false,forbiddenRender)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->capture(viewer,org,review,true,forbiddenRender)).getStatusCode());
            var outOfScope=assertThrows(DataAccessException.class,()->capture(owner,other,review,true,forbiddenRender));
            assertEquals("P0002",((SQLException)outOfScope.getMostSpecificCause()).getSQLState());
            assertPristine();

            var renderCalls=new ArrayList<Boolean>();
            var interrupted=new InvoicePdfRenderer(new ObjectMapper()) {
                @Override Document renderBookedSample(BookedData data, boolean sl) throws IOException {
                    renderCalls.add(sl);
                    assertEquals(1L,count("official_invoices"));
                    assertEquals(0L,count("booked_invoice_sample_pdfs"));
                    if(!sl)throw new IOException("Synthetic failure rendering English SAMPLE");
                    return super.renderBookedSample(data,sl);
                }
            };
            assertThrows(UncheckedIOException.class,()->capture(owner,org,review,true,interrupted));
            assertEquals(List.of(true,false),renderCalls);
            assertPristine();

            var invalidSecond=new InvoicePdfRenderer(new ObjectMapper()) {
                @Override Document renderBookedSample(BookedData data, boolean sl) throws IOException {
                    var bytes=super.renderBookedSample(data,sl);
                    return sl?bytes:new Document(bytes.filename(),new byte[]{0});
                }
            };
            var invalid=assertThrows(DataIntegrityViolationException.class,()->capture(owner,org,review,true,invalidSecond));
            assertEquals("23514",((SQLException)invalid.getMostSpecificCause()).getSQLState());
            assertPristine(); // SL insert, booking and assigned number are rolled back with the rejected EN insert.

            var result=capture(owner,org,review,true,new InvoicePdfRenderer(new ObjectMapper()));
            assertEquals(1,result.sequence());
            assertEquals(List.of("en","sl"),result.samples().stream().map(BookedSampleArchive.ArchivedSample::language).toList());
            assertEquals(Boolean.TRUE,db.queryForObject("""
                select issued_by=? and issued_on=? and issued_at is not null and source_version=1
                    and vat_attestation_id=(snapshot->>'vatAttestationId')::bigint
                    and official_invoice_review_fingerprint(organization_id,draft_id,source_version,snapshot)=?
                from official_invoices where organization_id=? and draft_id=?
                """,Boolean.class,ownerId,issue,review,org,draft));
            assertEquals(2L,db.queryForObject("""
                select count(*) from booked_invoice_sample_pdfs a join official_invoices i using (organization_id,draft_id)
                where a.organization_id=? and a.draft_id=? and a.captured_by=?
                    and a.sha256=encode(sha256(a.payload),'hex')
                    and a.snapshot_hash=encode(sha256(convert_to(i.snapshot::text,'UTF8')),'hex')
                """,Long.class,org,draft,ownerId));

            db.update("update business_partners set name='Edited sample buyer' where organization_id=? and id=?",org,buyer);
            var retry=capture(owner,org,review,true,forbiddenRender);
            assertEquals(result.sequence(),retry.sequence());
            for(int i=0;i<2;i++){
                var saved=result.samples().get(i);var replayed=retry.samples().get(i);
                assertEquals(saved.filename(),replayed.filename());
                assertEquals(saved.sourceHash(),replayed.sourceHash());
                assertEquals(saved.sha256(),replayed.sha256());
                assertArrayEquals(saved.content(),replayed.content());
            }
            assertThrows(DataIntegrityViolationException.class,()->capture(owner,org,"0".repeat(64),true,forbiddenRender));
            assertEquals(1L,count("official_invoices"));
            assertEquals(2L,count("booked_invoice_sample_pdfs"));
            assertEquals(1L,db.queryForObject("select last_number from official_invoice_sequences where organization_id=?",Long.class,org));
        });
        assertPristine();
        assertEquals(0L,db.queryForObject("select count(*) from organizations where id in (?,?)",Long.class,org,other));
    }

    private Captured capture(Principal principal,UUID organization,String review,boolean allowSamples,InvoicePdfRenderer renderer) {
        return nested.execute(status->{
            access.require(principal,organization,true);
            var mode=new TestInvoiceIssuance(db,allowSamples);
            if(!mode.enabled())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            UUID actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,principal.getName());
            long number=db.queryForObject("select sequence_number from book_official_invoice(?,?,1,?,?)",
                Long.class,organization,draft,actor,review);
            try {
                var files=new BookedSampleArchive(db,access,mode,renderer).archivePair(principal,organization,draft);
                return new Captured(number,files);
            } catch(IOException e) {
                throw new UncheckedIOException(e); // outer savepoint also covers the number and audit capture
            }
        });
    }

    private LocalDate seed() {
        var issue=db.queryForObject("select (clock_timestamp() at time zone 'Europe/Ljubljana')::date",LocalDate.class);
        db.update("""
            insert into organizations(id,legal_name,address,postal_code,city,tax_number,iban)
                values(?,'Synthetic seller','Vzorčna ulica 1','1000','Ljubljana','12345678','SI56191000000123438')
            """,org);
        db.update("insert into organizations(id,legal_name) values(?,'Other synthetic organization')",other);
        db.update("insert into users(id,username,password_hash) values(?,?,'unused'),(?,?,'unused')",
            ownerId,owner.getName(),viewerId,viewer.getName());
        db.update("insert into memberships(user_id,organization_id,role) values(?,?,'OWNER'),(?,?,'OWNER'),(?,?,'VIEWER')",
            ownerId,org,ownerId,other,viewerId,org);
        db.update("""
            insert into business_partners(id,organization_id,name,address,postal_code,city,country,kind,payment_days,discount,active)
                values(?,?,'Synthetic buyer','Vzorčna ulica 2','1000','Ljubljana','SI','CUSTOMER',10,0,true)
            """,buyer,org);
        db.update("""
            insert into invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
                values(?,?,?,?,?,?,0,10.00,1)
            """,draft,org,buyer,issue,issue,issue.plusDays(10));
        db.update("""
            insert into invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
                values(?,?,0,'Synthetic service','ura',1,10.00,0,10.00)
            """,org,draft);
        db.update("""
            insert into invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by)
                values(?,'SI_SMALL_BUSINESS_EXEMPT',?,?,?)
            """,org,issue,issue,ownerId);
        return issue;
    }

    private long count(String table) {
        return db.queryForObject("select count(*) from "+table+" where organization_id in (?,?)",Long.class,org,other);
    }
    private void assertPristine() {
        for(var table:List.of("official_invoices","official_invoice_sequences","booked_invoice_sample_pdfs",
            "test_invoice_issuances","test_invoice_sequences","payment_receipts","invoice_delivery_events"))
            assertEquals(0L,count(table),table);
    }
}
