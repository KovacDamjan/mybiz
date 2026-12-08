package si.mybiz.invoices;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.Principal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

            assertMalformedPairRejected(review,false);
            assertMalformedPairRejected(review,true);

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

    @Test
    @EnabledIfEnvironmentVariable(named="MYBIZ_INVOICE_CONCURRENCY_DB_URL",matches=".+")
    void concurrentConfirmationReusesCommittedPairAndCanRecoverFromFirstFailure() throws Exception {
        var ds=new DriverManagerDataSource(System.getenv("MYBIZ_INVOICE_CONCURRENCY_DB_URL"),"mybiz",
            System.getenv("MYBIZ_PDF_DB_PASSWORD"));
        db=new JdbcTemplate(ds);
        access=new OrganizationAccess(db);
        // The races involve real commits. Run only on a fresh isolated database dropped by the caller.
        assertEquals(Boolean.TRUE,db.queryForObject("""
            select current_database()='mybiz_invoice_concurrency' and not exists(select 1 from organizations)
                and not exists(select 1 from official_invoices) and not exists(select 1 from booked_invoice_sample_pdfs)
            """,Boolean.class),"A fresh isolated concurrency database is required");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        nested=new TransactionTemplate(tx.getTransactionManager());
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        var secondDraft=UUID.randomUUID();
        var issue=tx.execute(status->{
            var day=seed();
            seedDraft(secondDraft,day);
            return day;
        });
        race(tx,draft,issue,true,1);
        race(tx,secondDraft,issue,false,2);
        assertEquals(2L,count("official_invoices"));
        assertEquals(4L,count("booked_invoice_sample_pdfs"));
        assertEquals(2L,db.queryForObject("select last_number from official_invoice_sequences where organization_id=?",Long.class,org));
        for(var table:List.of("test_invoice_issuances","test_invoice_sequences","payment_receipts","invoice_delivery_events"))
            assertEquals(0L,count(table),table);
    }

    private void race(TransactionTemplate tx,UUID draftId,LocalDate issue,boolean firstFails,long expectedNumber) throws Exception {
        var review=db.queryForObject("""
            select official_invoice_review_fingerprint(?,?,1,build_official_invoice_snapshot(?,?,1,?))
            """,String.class,org,draftId,org,draftId,issue);
        assertNotNull(review);
        var pauseReached=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var firstPid=new AtomicInteger();
        var secondPid=new AtomicInteger();
        var secondRenders=new AtomicInteger();
        var first=new InvoicePdfRenderer(new ObjectMapper()) {
            @Override Document renderBookedSample(BookedData data,boolean sl) throws IOException {
                if(!sl){
                    pauseReached.countDown();
                    try {
                        if(!release.await(20,TimeUnit.SECONDS))throw new AssertionError("Rehearsal failed to release first confirmation");
                    } catch(InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    if(firstFails)throw new IOException("Synthetic failure rendering English SAMPLE during concurrent confirmation");
                }
                return super.renderBookedSample(data,sl);
            }
        };
        var second=new InvoicePdfRenderer(new ObjectMapper()) {
            @Override Document renderBookedSample(BookedData data,boolean sl) throws IOException {
                secondRenders.incrementAndGet();
                return super.renderBookedSample(data,sl);
            }
        };
        try(var workers=Executors.newFixedThreadPool(2)){
            var a=workers.submit(()->attempt(tx,draftId,review,firstPid,first));
            try {
                assertTrue(pauseReached.await(20,TimeUnit.SECONDS),"First confirmation did not reach PDF rendering");
                var b=workers.submit(()->attempt(tx,draftId,review,secondPid,second));
                awaitBlockingLock(firstPid.get(),secondPid);
                assertEquals(0,secondRenders.get());
                assertEquals(0L,db.queryForObject("select count(*) from official_invoices where organization_id=? and draft_id=?",
                    Long.class,org,draftId),"No partially issued invoice should be visible");
                assertEquals(0L,db.queryForObject("select count(*) from booked_invoice_sample_pdfs where organization_id=? and draft_id=?",
                    Long.class,org,draftId));
                release.countDown();
                var result=b.get(20,TimeUnit.SECONDS);
                assertEquals(expectedNumber,result.sequence());
                assertEquals(2,result.samples().size());
                if(firstFails){
                    var failed=assertThrows(ExecutionException.class,()->a.get(20,TimeUnit.SECONDS));
                    assertInstanceOf(UncheckedIOException.class,failed.getCause());
                    assertEquals(2,secondRenders.get());
                } else {
                    var duplicate=a.get(20,TimeUnit.SECONDS);
                    assertEquals(0,secondRenders.get(),"Duplicate confirmation must not render PDFs again");
                    assertEquals(duplicate.sequence(),result.sequence());
                    for(int i=0;i<2;i++){
                        assertEquals(duplicate.samples().get(i).sha256(),result.samples().get(i).sha256());
                        assertArrayEquals(duplicate.samples().get(i).content(),result.samples().get(i).content());
                    }
                }
            } finally {
                release.countDown();
            }
        }
    }

    private Captured attempt(TransactionTemplate tx,UUID draftId,String review,AtomicInteger pid,InvoicePdfRenderer renderer){
        return tx.execute(status->{
            db.execute("set local statement_timeout = '20s'");
            pid.set(db.queryForObject("select pg_backend_pid()",Integer.class));
            return capture(owner,org,draftId,review,true,renderer);
        });
    }

    private void awaitBlockingLock(int lockOwner,AtomicInteger contender) throws InterruptedException {
        var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<deadline){
            var pid=contender.get();
            if(pid!=0&&Boolean.TRUE.equals(db.queryForObject("select ?=any(pg_blocking_pids(?))",Boolean.class,lockOwner,pid)))
                return;
            Thread.sleep(25);
        }
        fail("Second confirmation did not reach the lock held by the first");
    }

    private void assertMalformedPairRejected(String review,boolean wrongLink){
        var rejection=assertThrows(DataIntegrityViolationException.class,()->nested.executeWithoutResult(status->{
            db.queryForObject("select sequence_number from book_official_invoice(?,?,1,?,?)",
                Long.class,org,draft,ownerId,review);
            // Bypass the checked Java/SQL helper, so the deferred database constraint is exercised directly.
            insertBareSample("sl",false);
            if(wrongLink)insertBareSample("en",true);
            assertEquals(wrongLink?2:1,count("booked_invoice_sample_pdfs"));
            db.execute("set constraints booked_invoice_sample_pair_complete immediate");
        }));
        assertEquals("23514",((SQLException)rejection.getMostSpecificCause()).getSQLState());
        assertTrue(rejection.getMostSpecificCause().getMessage().contains("both correctly linked languages"));
        assertPristine();
    }

    private void insertBareSample(String language,boolean wrongLink){
        db.update("""
            insert into booked_invoice_sample_pdfs(organization_id,draft_id,language,file_name,snapshot_hash,payload,captured_by)
            select organization_id,draft_id,?, 'SAMPLE-'||issue_year||'-'||sequence_number||'-'||?||'.pdf',
                case when ? then repeat('0',64) else encode(sha256(convert_to(snapshot::text,'UTF8')),'hex') end,
                convert_to('%PDF-'||repeat('x',40),'UTF8'), ?
            from official_invoices where organization_id=? and draft_id=?
            """,language,language,wrongLink,ownerId,org,draft);
    }

    private Captured capture(Principal principal,UUID organization,String review,boolean allowSamples,InvoicePdfRenderer renderer) {
        return capture(principal,organization,draft,review,allowSamples,renderer);
    }

    private Captured capture(Principal principal,UUID organization,UUID draftId,String review,boolean allowSamples,InvoicePdfRenderer renderer) {
        return nested.execute(status->{
            access.require(principal,organization,true);
            var mode=new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),allowSamples);
            if(!mode.enabled())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            UUID actor=db.queryForObject("select id from users where username=? and enabled",UUID.class,principal.getName());
            long number=db.queryForObject("select sequence_number from book_official_invoice(?,?,1,?,?)",
                Long.class,organization,draftId,actor,review);
            try {
                var files=new BookedSampleArchive(db,access,mode,renderer).archivePair(principal,organization,draftId);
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
        seedDraft(draft,issue);
        db.update("""
            insert into invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by)
                values(?,'SI_SMALL_BUSINESS_EXEMPT',?,?,?)
            """,org,issue,issue,ownerId);
        return issue;
    }

    private void seedDraft(UUID draftId,LocalDate issue) {
        db.update("""
            insert into invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
                values(?,?,?,?,?,?,0,10.00,1)
            """,draftId,org,buyer,issue,issue,issue.plusDays(10));
        db.update("""
            insert into invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
                values(?,?,0,'Synthetic service','ura',1,10.00,0,10.00)
            """,org,draftId);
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
