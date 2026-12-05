package si.mybiz.tax;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.tax.AnnualTaxReviewController.*;
import tools.jackson.databind.ObjectMapper;

class Ddd2026ReviewedInputsTest {
    private static final LocalDate FROM=LocalDate.of(2026,1,1), THROUGH=LocalDate.of(2026,12,31);
    private static final AdvanceEvidence ASSESSED=new AdvanceEvidence(FROM,THROUGH,"Synthetic assessed statement");
    private static final DirectionalAdjustment BOTH=new DirectionalAdjustment("0.30","0.30","Synthetic evidence for both directions");
    private static final String STAMP="2026-12-04T08:00:00Z";
    private static final Map<String,String> FIELDS=Map.of("E10","14400.01","E30","0.30","E90","0.30","E830","0.00");
    private static final Map<String,String> EXPECTED_CALCULATED=Map.of(
        "E10","14400.00","E30","0.00","E90","0.00","E130","14400.00","E500","10760.00",
        "E510","3640.00","E630","3640.00","E763","3640.00","E780","728.00","E830","500.00");
    private static final List<AnnualDisclosure.Entry> ANNEX_ROWS=List.of(
        new AnnualDisclosure.Entry("MYBIZ FICTIONAL ČEBELA","10000001",AnnualDisclosure.Kind.A,"0.10","Synthetic underlying record A"),
        new AnnualDisclosure.Entry("MYBIZ FICTIONAL ŽOLNA","10000002",AnnualDisclosure.Kind.B,"0.20","Synthetic underlying record B"),
        new AnnualDisclosure.Entry("MYBIZ FICTIONAL ŠKRJANEC","10000004",AnnualDisclosure.Kind.C,"100.01","Synthetic underlying record C"));
    private static final AnnualDisclosure.Totals ANNEX_TOTALS=new AnnualDisclosure.Totals("0.10","0.20","100.01","100.31");
    private record Proof(Ddd2026ReviewedInputs.Captured base,Map<String,String> calculated,
                         AnnualTaxReviewController.Review noAnnex,AnnualTaxReviewController.Review annex) {}



    @Test void capturesExplicitZeroAndBothOffsettingAmountsAndNothingElse() {
        var proof=Ddd2026ReviewedInputs.capture(review(Status.INPUTS_REVIEWED,data(BOTH,ASSESSED,"0.00","12.50"),2026,2));
        assertEquals(2,proof.revision());
        assertEquals(FIELDS,proof.amounts());
        assertFalse(proof.amounts().containsValue("12.50"));
        assertFalse(proof.amounts().containsKey("E130"));
    }

    @Test void refusesUnreviewedUnsupportedOrIncompleteSnapshots() {
        var valid=data(BOTH,ASSESSED,"0.00","12.50");
        for(var bad : List.of(
                review(Status.DRAFT,valid,2026,2),
                review(Status.INPUTS_REVIEWED,valid,2027,2),
                review(Status.INPUTS_REVIEWED,valid,2026,0),
                review(Status.INPUTS_REVIEWED,data(null,ASSESSED,"0.00","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(BOTH,null,"0.00","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(BOTH,ASSESSED,null,"0.00"),2026,2),
                review(Status.INPUTS_REVIEWED,data(BOTH,ASSESSED,"0.005","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(new DirectionalAdjustment("0.30",null,"Source"),ASSESSED,"0.00","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(new DirectionalAdjustment("0.30","0.31","Source"),ASSESSED,"0.00","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(BOTH,new AdvanceEvidence(FROM,THROUGH.minusDays(1),"Source"),"0.00","12.50"),2026,2),
                review(Status.INPUTS_REVIEWED,data(BOTH,new AdvanceEvidence(FROM,THROUGH," "),"0.00","12.50"),2026,2))) {
            assertThrows(IllegalArgumentException.class,()->Ddd2026ReviewedInputs.capture(bad));
        }
    }

    @Test void partViWireDistinguishesZeroFromNilAndRefusesSettlementInputs() {
        var reversed=new java.util.TreeMap<String,String>(java.util.Comparator.reverseOrder());
        reversed.putAll(FIELDS);
        var bytes=DddV11PartViFragment.writeRehearsal(reversed);
        assertArrayEquals(bytes,DddV11PartViFragment.writeRehearsal(FIELDS));
        String xml=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(xml.contains("<E830>0.00</E830>"));
        assertTrue(xml.contains("<E130 xsi:nil=\"true\">"));
        assertTrue(xml.contains("<E840 xsi:nil=\"true\">"));
        assertFalse(xml.contains("Envelope"));
        for(String invalid:List.of("0","00.30","-0.01","0,30","1e+2","0.001")) {
            var changed=new java.util.HashMap<>(FIELDS);
            changed.put("E30",invalid);
            assertThrows(IllegalArgumentException.class,()->DddV11PartViFragment.writeRehearsal(changed));
        }
        for(String extra:List.of("E810","E840","E850","E130")) {
            var changed=new java.util.HashMap<>(FIELDS);
            changed.put(extra,"0.00");
            assertThrows(IllegalArgumentException.class,()->DddV11PartViFragment.writeRehearsal(changed));
        }
        var missing=new java.util.HashMap<>(FIELDS);
        missing.remove("E830");
        assertThrows(IllegalArgumentException.class,()->DddV11PartViFragment.writeRehearsal(missing));
    }

    @Test void annexWireNeverTruncatesNamesOrCopiesWorkingEvidence() {
        var base=data(BOTH,ASSESSED,"0.00","12.50");
        assertTrue(DddV11AnnexFragment.fromReviewed(review(Status.INPUTS_REVIEWED,base,2026,2)).isEmpty());
        assertThrows(IllegalArgumentException.class,()->DddV11AnnexFragment.fromReviewed(review(Status.DRAFT,base,2026,2)));
        assertThrows(IllegalArgumentException.class,()->DddV11AnnexFragment.fromReviewed(review(Status.INPUTS_REVIEWED,base,2027,2)));
        var missing=input(BOTH,ASSESSED,"0.00","12.50","14400.01",null);
        assertThrows(IllegalArgumentException.class,()->DddV11AnnexFragment.fromReviewed(review(Status.INPUTS_REVIEWED,missing,2026,2)));
        var emptyFinding=new AnnualDisclosure.Input(AnnualDisclosure.Choice.NONE,"",List.of());
        var incomplete=input(BOTH,ASSESSED,"0.00","12.50","14400.01",emptyFinding);
        assertThrows(IllegalArgumentException.class,()->DddV11AnnexFragment.fromReviewed(review(Status.INPUTS_REVIEWED,incomplete,2026,2)));
        // 93 Unicode characters (quotes, accented and supplementary text included).
        String name="Ž & <A> "+ "x".repeat(84)+"😂";
        var row=new AnnualDisclosure.Entry(name,"10000001",AnnualDisclosure.Kind.A,"0.10","Do not copy source");
        var declared=new AnnualDisclosure.Input(AnnualDisclosure.Choice.DECLARED,"",List.of(row));
        var filled=input(BOTH,ASSESSED,"0.00","12.50","14400.01",declared);
        var checked=review(Status.INPUTS_REVIEWED,filled,2026,2);
        var bytes=DddV11AnnexFragment.fromReviewed(checked).orElseThrow();
        String xml=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(xml.contains("Ž &amp; &lt;A&gt; "+"x".repeat(84)+"😂"));
        assertTrue(xml.contains("<E10Sum>0.10</E10Sum>"));
        assertFalse(xml.contains("Do not copy source"));
        assertFalse(xml.contains("Envelope"));
        assertArrayEquals(bytes,DddV11AnnexFragment.fromReviewed(checked).orElseThrow());
        var longer=new AnnualDisclosure.Entry(name+"y","10000001",AnnualDisclosure.Kind.A,"0.10","Source");
        var invalid=new AnnualDisclosure.Input(AnnualDisclosure.Choice.DECLARED,"",List.of(longer));
        var invalidReview=review(Status.INPUTS_REVIEWED,input(BOTH,ASSESSED,"0.00","12.50","14400.01",invalid),2026,2);
        assertThrows(IllegalArgumentException.class,()->DddV11AnnexFragment.fromReviewed(invalidReview));
    }

    // Enabled only by the smoke harness against its explicitly designated scratch installation.
    @Test @EnabledIfEnvironmentVariable(named="MYBIZ_DDD_REVIEW_DB_URL",matches=".+")
    void readsActualPersistedRevisionsThroughTheAnnualReviewController() throws IOException {
        var ds=new DriverManagerDataSource(System.getenv("MYBIZ_DDD_REVIEW_DB_URL"),"mybiz",
            System.getenv("MYBIZ_DDD_REVIEW_DB_PASSWORD"));
        var db=new JdbcTemplate(ds);
        assertEquals("mybiz",db.queryForObject("select current_database()",String.class));
        // The native harness and hosted CI have known synthetic installations only.
        assertEquals(Boolean.TRUE,db.queryForObject("""
            select exists(select 1 from users where username in ('ci-owner','vzorec'))
            """,Boolean.class));
        var controller=new AnnualTaxReviewController(db,new OrganizationAccess(db),new ObjectMapper());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var org=UUID.randomUUID();
        var user=UUID.randomUUID();
        Principal owner=()->"synthetic-ddd-"+user;
        var capture=tx.execute(status->{
            status.setRollbackOnly();
            db.update("insert into organizations(id,legal_name) values(?,'Synthetic DDD isolated proof')",org);
            db.update("insert into users(id,username,password_hash) values(?,?,'unused')",user,owner.getName());
            db.update("insert into memberships(user_id,organization_id,role) values(?,?,'OWNER')",user,org);
            controller.save(owner,org,2026,UUID.randomUUID(),new Save(0,true,data(null,null,"0.00","12.50")));
            var old=controller.read(owner,org,2026,1).getBody();
            assertEquals(Status.INPUTS_REVIEWED,old.status()); // local review is not export acceptance
            assertThrows(IllegalArgumentException.class,()->Ddd2026ReviewedInputs.capture(old));
            controller.save(owner,org,2026,UUID.randomUUID(),new Save(1,true,data(BOTH,ASSESSED,"0.00","12.50")));
            var reviewed=controller.read(owner,org,2026,2).getBody();
            assertEquals(FIELDS,Ddd2026ReviewedInputs.capture(reviewed).amounts());
            assertFalse(reviewed.filingAvailable());
            controller.save(owner,org,2026,UUID.randomUUID(),new Save(2,false,data(BOTH,ASSESSED,"99.00","12.50")));
            assertThrows(IllegalArgumentException.class,()->Ddd2026ReviewedInputs.capture(controller.read(owner,org,2026,null).getBody()));
            var frozen=Ddd2026ReviewedInputs.capture(controller.read(owner,org,2026,2).getBody());
            assertEquals(FIELDS,frozen.amounts());
            var zero=new DirectionalAdjustment("0.00","0.00","Both zero, explicitly checked in the synthetic file");
            var noDisclosure=new AnnualDisclosure.Input(AnnualDisclosure.Choice.NONE,"Synthetic evidence: no Annex 16 rows",List.of());
            var estimate=new InitialAdvanceEstimate("125.40","Synthetic initial DD-IPDO estimate");
            controller.save(owner,org,2026,UUID.randomUUID(),new Save(3,true,
                input(zero,ASSESSED,"500.00","917.00","14400.00",noDisclosure,estimate)));
            var saved=controller.read(owner,org,2026,4).getBody();
            var common=Ddd2026ReviewedInputs.capture(saved);
            assertEquals(4,common.revision());
            var raw=common.amounts();
            // The test supplies the independent coverage fact explicitly. A UI
            // claim of part-time status is not evidence of the statutory threshold.
            var evidence=new Ddd2026ReconciliationFixture.Evidence(FROM,THROUGH,
                raw.get("E10"),raw.get("E30"),raw.get("E90"),
                new Ddd2026ReconciliationFixture.Assessment(FROM,THROUGH,raw.get("E830")),
                saved.inputs().advancesPaid(),true,false,
                Normirani2026Reference.Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD);
            var calculated=Ddd2026ReconciliationFixture.candidate(evidence);
            assertEquals(EXPECTED_CALCULATED,calculated);
            assertFalse(calculated.containsValue("917.00"));
            assertEquals(estimate,saved.inputs().initialAdvanceEstimate());
            assertFalse(calculated.containsValue(estimate.amount()));
            var declared=new AnnualDisclosure.Input(AnnualDisclosure.Choice.DECLARED,"",ANNEX_ROWS);
            controller.save(owner,org,2026,UUID.randomUUID(),new Save(4,true,input(zero,ASSESSED,"500.00","917.00","14400.00",declared)));
            var annex=controller.read(owner,org,2026,5).getBody();
            assertEquals(ANNEX_ROWS,annex.inputs().disclosure().entries());
            assertEquals(ANNEX_TOTALS,annex.disclosureTotals());
            assertEquals(AnnualDisclosure.Choice.NONE,saved.inputs().disclosure().choice());
            assertEquals(common.amounts(),Ddd2026ReviewedInputs.capture(annex).amounts());
            assertFalse(annex.filingAvailable());
            var firstStart=LocalDate.of(2026,1,11);
            db.update("insert into tax_calendar_profiles(organization_id,revision,prs_start,recorded_by) values(?,1,?,?)",
                org,firstStart,user);
            var guarded=controller.read(owner,org,2026,null).getBody();
            assertEquals(firstStart,guarded.calendarStart());
            assertEquals(FROM,guarded.inputs().periodStart()); // no replacement of the earlier snapshot
            assertTrue(guarded.reviewBlockers().contains("FIRST_YEAR_START_MISMATCH"));
            assertNull(controller.read(owner,org,2026,5).getBody().calendarStart());
            assertNull(controller.read(owner,org,2027,null).getBody().calendarStart());
            var mismatch=assertThrows(ResponseStatusException.class,()->controller.save(
                owner,org,2026,UUID.randomUUID(),new Save(5,true,annex.inputs())));
            assertEquals(422,mismatch.getStatusCode().value());
            return new Proof(frozen,calculated,saved,annex);
        });
        assertEquals(0,db.queryForObject("select count(*) from annual_tax_review_revisions where organization_id=?",Integer.class,org));
        // An optional handoff to the offline pinned-XSD proof. Only this test's
        // invented values, no identifiers or application XML.
        var fixtureDirectory=System.getenv("MYBIZ_DDD_CAPTURE_FIXTURE_DIR");
        if(fixtureDirectory!=null){
            assertNotNull(capture);
            assertEquals(FIELDS,capture.base().amounts());
            assertEquals(EXPECTED_CALCULATED,capture.calculated());
            var dir=Path.of(fixtureDirectory);
            writeFixture(dir.resolve("ddd-2026-synthetic-inputs.json"),"MYBIZ_DDD_FICTIONAL_REVIEW_2026",
                capture.base().revision(),capture.base().amounts());
            var none=capture.noAnnex();
            assertEquals(AnnualDisclosure.Choice.NONE,none.inputs().disclosure().choice());
            assertTrue(none.inputs().disclosure().entries().isEmpty());
            var noAnnexPayload=Map.of("fixture","MYBIZ_DDD_FICTIONAL_CALCULATION_2026",
                "revision",none.revision(),"amounts",capture.calculated(),"annex16",none.inputs().disclosure().choice().name());
            Files.writeString(dir.resolve("ddd-2026-synthetic-calculation.json"),new ObjectMapper().writeValueAsString(noAnnexPayload),
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
            assertTrue(DddV11AnnexFragment.fromReviewed(none).isEmpty());
            Files.write(dir.resolve("ddd-2026-synthetic-part-vi.fragment.xml"),
                DddV11PartViFragment.writeRehearsal(capture.calculated()),
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
            var annex=capture.annex();
            Files.write(dir.resolve("ddd-2026-synthetic-annex16.fragment.xml"),
                DddV11AnnexFragment.fromReviewed(annex).orElseThrow(),
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
            assertEquals(ANNEX_ROWS,annex.inputs().disclosure().entries());
            assertEquals(ANNEX_TOTALS,annex.disclosureTotals());
            var rows=annex.inputs().disclosure().entries().stream().map(row->Map.of(
                "name",row.name(),"taxNo",row.taxId(),"kind",row.kind().name(),"amount",row.amount())).toList();
            var totals=annex.disclosureTotals();
            var payload=Map.of("fixture","MYBIZ_DDD_FICTIONAL_ANNEX16_2026","revision",annex.revision(),
                "rows",rows,"totals",Map.of("A",totals.a(),"B",totals.b(),"C",totals.c(),"all",totals.total()));
            Files.writeString(dir.resolve("ddd-2026-synthetic-annex16.json"),new ObjectMapper().writeValueAsString(payload),
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
        }
    }

    private static void writeFixture(Path target,String type,int revision,Map<String,String> amounts) throws IOException {
        var payload=Map.of("fixture",type,"revision",revision,"amounts",amounts);
        Files.writeString(target,new ObjectMapper().writeValueAsString(payload),
            java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
    }

    private static Input data(DirectionalAdjustment split,AdvanceEvidence advances,String assessed,String paid) {
        return input(split,advances,assessed,paid,"14400.01");
    }
    private static Input input(DirectionalAdjustment split,AdvanceEvidence advances,String assessed,String paid,String revenue) {
        return input(split,advances,assessed,paid,revenue,
                new AnnualDisclosure.Input(AnnualDisclosure.Choice.NONE,"Synthetic evidence: no Annex 16 rows",List.of()));
    }
    private static Input input(DirectionalAdjustment split,AdvanceEvidence advances,String assessed,String paid,String revenue,
            AnnualDisclosure.Input disclosure) {
        return input(split,advances,assessed,paid,revenue,disclosure,null);
    }
    private static Input input(DirectionalAdjustment split,AdvanceEvidence advances,String assessed,String paid,String revenue,
            AnnualDisclosure.Input disclosure,InitialAdvanceEstimate estimate) {
        return new Input(1,FROM,THROUGH,Regime.NORMIRANI,Insurance.PART_TIME,revenue,"Synthetic accounting record",
                "0.00","Synthetic net note",assessed,paid,"0.00","Synthetic cash reconciliation",List.of(),disclosure,split,advances,estimate);
    }
    private static Review review(Status status,Input input,int year,int revision) {
        return new Review(year,revision,status,input,List.of(),false,STAMP,null,null);
    }
}
