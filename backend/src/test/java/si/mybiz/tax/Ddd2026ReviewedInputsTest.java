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
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.tax.AnnualTaxReviewController.*;
import tools.jackson.databind.ObjectMapper;

class Ddd2026ReviewedInputsTest {
    private static final LocalDate FROM=LocalDate.of(2026,1,1), THROUGH=LocalDate.of(2026,12,31);
    private static final AdvanceEvidence ASSESSED=new AdvanceEvidence(FROM,THROUGH,"Synthetic assessed statement");
    private static final DirectionalAdjustment BOTH=new DirectionalAdjustment("0.30","0.30","Synthetic evidence for both directions");
    private static final String STAMP="2026-12-04T08:00:00Z";
    private static final Map<String,String> FIELDS=Map.of("E10","14400.01","E30","0.30","E90","0.30","E830","0.00");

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
            return frozen;
        });
        assertEquals(0,db.queryForObject("select count(*) from annual_tax_review_revisions where organization_id=?",Integer.class,org));
        // An optional handoff to the offline pinned-XSD proof. Only this test's
        // four invented values, no identifiers or application XML.
        var fixtureDirectory=System.getenv("MYBIZ_DDD_CAPTURE_FIXTURE_DIR");
        if(fixtureDirectory!=null){
            assertNotNull(capture);
            assertEquals(FIELDS,capture.amounts());
            var target=Path.of(fixtureDirectory).resolve("ddd-2026-synthetic-inputs.json");
            var payload=Map.of("fixture","MYBIZ_DDD_FICTIONAL_REVIEW_2026","revision",capture.revision(),
                "amounts",capture.amounts());
            Files.writeString(target,new ObjectMapper().writeValueAsString(payload),
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
        }
    }

    private static Input data(DirectionalAdjustment split,AdvanceEvidence advances,String assessed,String paid) {
        return new Input(1,FROM,THROUGH,Regime.NORMIRANI,Insurance.PART_TIME,"14400.01","Synthetic accounting record",
                "0.00","Synthetic net note",assessed,paid,"0.00","Synthetic cash reconciliation",List.of(),
                new AnnualDisclosure.Input(AnnualDisclosure.Choice.NONE,"Synthetic evidence: no Annex 16 rows",List.of()),
                split,advances);
    }
    private static Review review(Status status,Input input,int year,int revision) {
        return new Review(year,revision,status,input,List.of(),false,STAMP,null,null);
    }
}
