package si.mybiz.invoices;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class CreditArchiveRehearsalTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDate DATE = LocalDate.of(2026,12,5);
    private final UUID org=UUID.randomUUID(), customer=UUID.randomUUID(), actor=UUID.randomUUID();
    private final UUID firstDraft=UUID.randomUUID(), secondDraft=UUID.randomUUID();
    private final UUID firstRequest=UUID.randomUUID(), secondRequest=UUID.randomUUID();
    private final InvoicePdfRenderer.BookedData source=CreditNoteSamplePdfTest.fixture(1,"OFFICIAL");
    private static final String ORIGINAL="SAMPLE-2026-42";
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;

    record Pair(byte[] sl, byte[] en, byte[] slHash, byte[] enHash) {}
    enum Fault { NONE, SECOND_RENDER, SECOND_PERSIST, WRONG_ORIGINAL, WRONG_POSTING }

    @Test @EnabledIfEnvironmentVariable(named="MYBIZ_CREDIT_PDF_DB_URL",matches=".+")
    void snapshotAndBilingualPdfPairShareOneTransactionAndExactRetry() throws Exception {
        var ds=new DriverManagerDataSource(System.getenv("MYBIZ_CREDIT_PDF_DB_URL"),"mybiz",
            System.getenv("MYBIZ_CREDIT_PDF_DB_PASSWORD"));
        jdbc=new JdbcTemplate(ds);
        assertEquals("mybiz_credit_rehearsal",jdbc.queryForObject("select current_database()",String.class));
        assertNull(jdbc.queryForObject("select to_regclass('public.flyway_schema_history')::text",String.class));
        assertEquals("credit_rehearsal",jdbc.queryForObject("select to_regnamespace('credit_rehearsal')::text",String.class));
        tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.setIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);

        var renderer=new InvoicePdfRenderer(JSON);
        byte[] sourceSl=renderer.renderBookedSample(source,true).bytes();
        byte[] sourceEn=renderer.renderBookedSample(source,false).bytes();
        var original=archiveOriginal(sourceSl,sourceEn);

        String review1=review(firstDraft);
        var pair1=postAndArchive(firstDraft,firstRequest,review1,1,Fault.NONE);
        assertText(pair1,"0,78 EUR","0.78 EUR");
        String review2=review(secondDraft);
        assertThrows(IllegalStateException.class,()->postAndArchive(secondDraft,secondRequest,review2,2,Fault.SECOND_RENDER));
        assertCleanFailure(review2);
        for(var fault:new Fault[]{Fault.SECOND_PERSIST,Fault.WRONG_ORIGINAL,Fault.WRONG_POSTING}){
            var bad=assertThrows(DataIntegrityViolationException.class,
                ()->postAndArchive(secondDraft,secondRequest,review2,2,fault));
            assertEquals(fault==Fault.WRONG_ORIGINAL?"23503":"23514",
                ((SQLException)bad.getMostSpecificCause()).getSQLState());
            assertCleanFailure(review2);
        }

        var pair2=postAndArchive(secondDraft,secondRequest,review2,2,Fault.NONE);
        assertText(pair2,"0,77 EUR","0.77 EUR");
        assertPair(pair2,load(secondRequest));
        // A replay must read the stored bytes; fail any attempted render/persist.
        assertPair(pair1,postAndArchive(firstDraft,firstRequest,review1,1,Fault.SECOND_RENDER));
        assertPair(pair2,postAndArchive(secondDraft,secondRequest,review2,2,Fault.SECOND_PERSIST));
        assertThrows(org.springframework.dao.DuplicateKeyException.class,
            ()->postAndArchive(secondDraft,firstRequest,review2,1,Fault.NONE));
        assertEquals("1.55",jdbc.queryForObject(
            "select sum(amount)::text from credit_rehearsal.posted where org=?",String.class,org));
        assertEquals(2L,count("sample_credit_pairs"));
        assertEquals(0L,count("receipt_allocations"));
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update(
            "update credit_rehearsal.sample_credit_pairs set en=sl where org=?",org));
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update(
            "delete from credit_rehearsal.sample_originals where org=?",org));
        assertPair(original,jdbc.queryForObject("""
            select sl,en,sl_hash,en_hash from credit_rehearsal.sample_originals where org=? and source=?
            """,(rs,row)->new Pair(rs.getBytes(1),rs.getBytes(2),rs.getBytes(3),rs.getBytes(4)),org,customer));
    }

    private Pair archiveOriginal(byte[] sl,byte[] en) {
        return tx.execute(status->{
            jdbc.update("insert into credit_rehearsal.organizations values(?)",org);
            jdbc.update("insert into credit_rehearsal.owners values(?,?)",org,actor);
            jdbc.update("insert into credit_rehearsal.invoices values(?,?,?,1.55)",org,customer,ORIGINAL);
            jdbc.update("insert into credit_rehearsal.invoice_lines values(?,?,0,2.50,1.55)",org,customer);
            for(var id:new UUID[]{firstDraft,secondDraft})
                jdbc.update("""
                    insert into credit_rehearsal.drafts values(?,?,?,1,'Synthetic half correction','{"0":"1.2500"}'::jsonb)
                    """,org,id,customer);
            jdbc.update("""
                insert into credit_rehearsal.sample_originals(org,source,invoice_snapshot,snapshot_hash,sl,en)
                values(?,?,?,?,?,?)
                """,org,customer,source.snapshot(),HexFormat.of().parseHex(CreditNoteSamplePdf.fingerprint(source.snapshot())),sl,en);
            return jdbc.queryForObject("""
                select sl,en,sl_hash,en_hash from credit_rehearsal.sample_originals where org=? and source=?
                """,(rs,row)->new Pair(rs.getBytes(1),rs.getBytes(2),rs.getBytes(3),rs.getBytes(4)),org,customer);
        });
    }

    private String review(UUID draft) {
        return jdbc.queryForObject("""
            select credit_rehearsal.fingerprint(credit_rehearsal.project_credit(?,?,?,1))
            """,String.class,org,customer,draft);
    }

    private Pair postAndArchive(UUID draft,UUID request,String review,int ordinal,Fault fault) {
        return tx.execute(status->{
            var snapshot=JSON.readTree(jdbc.queryForObject("""
                select credit_rehearsal.rehearse_post(?,?,?,1,?,?,?)::text
                """,String.class,org,customer,draft,actor,request,review));
            var existing=load(request);
            if(existing!=null)return existing;
            var archived=jdbc.queryForObject("""
                select invoice_snapshot,encode(snapshot_hash,'hex') from credit_rehearsal.sample_originals where org=? and source=?
                """,(rs,row)->new String[]{rs.getString(1),rs.getString(2)},org,customer);
            assertNotNull(archived);
            var booked=new InvoicePdfRenderer.BookedData(source.year(),source.sequence(),source.issuedOn(),
                source.vatAttestationId(),archived[0]);
            assertEquals("REHEARSAL",snapshot.path("mode").asText());
            var changes=new ArrayList<CreditNoteSamplePdf.Change>();
            for(var line:snapshot.path("lines"))
                changes.add(new CreditNoteSamplePdf.Change(line.path("position").asInt(),
                    new BigDecimal(line.path("quantity").asText()),new BigDecimal(line.path("previouslyCreditedQuantity").asText()),
                    new BigDecimal(line.path("amount").asText())));
            var capture=new CreditNoteSamplePdf.Capture(
                UUID.fromString(snapshot.path("organization").asText()),UUID.fromString(snapshot.path("source").asText()),
                snapshot.path("sourceReference").asText(),archived[1],DATE,snapshot.path("reason").asText(),ordinal,
                changes,new BigDecimal(snapshot.path("creditTotal").asText()));
            try {
                byte[] sl=CreditNoteSamplePdf.render(org,customer,booked,capture,true);
                if(fault==Fault.SECOND_RENDER)throw new IOException("Synthetic second-render interruption");
                byte[] en=CreditNoteSamplePdf.render(org,customer,booked,capture,false);
                if(fault==Fault.SECOND_PERSIST)en=new byte[]{0};
                assertEquals(1,jdbc.update("""
                    insert into credit_rehearsal.sample_credit_pairs
                        (org,request,source,original_hash,credit_snapshot_hash,sl,en)
                    select p.org,p.request,p.source,decode(?,'hex'),
                        case when ? then decode(repeat('00',32),'hex')
                            else sha256(convert_to(p.snapshot::text,'UTF8')) end,?,?
                    from credit_rehearsal.posted p where (p.org,p.request,p.source)=(?,?,?)
                    """,fault==Fault.WRONG_ORIGINAL?"0".repeat(64):archived[1],
                        fault==Fault.WRONG_POSTING,sl,en,org,request,customer));
                return load(request);
            } catch(IOException e){
                throw new IllegalStateException(e);
            }
        });
    }

    private Pair load(UUID id) {
        return jdbc.query("""
            select sl,en,sl_hash,en_hash from credit_rehearsal.sample_credit_pairs where org=? and request=?
            """,(rs,row)->new Pair(rs.getBytes(1),rs.getBytes(2),rs.getBytes(3),rs.getBytes(4)),org,id)
            .stream().findFirst().orElse(null);
    }
    private long count(String table) {
        return jdbc.queryForObject("select count(*) from credit_rehearsal."+table+" where org=?",Long.class,org);
    }
    private void assertCleanFailure(String review) {
        assertEquals(review,review(secondDraft));
        assertNull(load(secondRequest));
        assertEquals(1L,count("posted"));
        assertEquals(1L,count("sample_credit_pairs"));
    }
    private static void assertPair(Pair a,Pair b) {
        assertNotNull(b);
        assertArrayEquals(a.sl(),b.sl());
        assertArrayEquals(a.en(),b.en());
        assertArrayEquals(a.slHash(),b.slHash());
        assertArrayEquals(a.enHash(),b.enHash());
    }
    private static void assertText(Pair p,String sl,String en) throws IOException {
        for(int i=0;i<2;i++)try(var doc=Loader.loadPDF(i==0?p.sl():p.en())){
            var text=new PDFTextStripper().getText(doc);
            assertTrue(text.contains(ORIGINAL)&&text.contains(i==0?sl:en));
        }
    }
}
