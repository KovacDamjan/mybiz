package si.mybiz.invoices;

import java.io.IOException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.reports.AnnualReportController;
import si.mybiz.tax.AnnualTaxReviewController;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class BookedInvoicePdfTest {
    private final ObjectMapper json=new ObjectMapper();
    private final InvoicePdfRenderer renderer=new InvoicePdfRenderer(json);
    private final LocalDate issue=LocalDate.of(2026,12,3);

    private Map<String,Object> fixture(int count) {
        var lines=new ArrayList<Map<String,String>>();
        for(int i=1;i<=count;i++)lines.add(Map.of("description","Računalniško vzdrževanje – postavka "+i,
            "unit","ura","quantity","1.0000","price","10.0000","discount","0.00","amount","10.00"));
        var result=new LinkedHashMap<String,Object>();
        result.put("mode","OFFICIAL");result.put("schemaVersion",1);result.put("vatAttestationId",5);
        result.put("currency","EUR");result.put("paymentMethod","BANK_TRANSFER");
        result.put("vatStatus","SI_SMALL_BUSINESS_EXEMPT");result.put("issuedOn",issue.toString());
        result.put("serviceDate","2026-12-01");result.put("dueDate","2026-12-13");
        result.put("buyer",Map.of("name","Vzorčni kupec Šumnik","country","SI",
            "address","Vzorčna ulica 2","postalCode","1000","city","Ljubljana"));
        result.put("seller",Map.of("name","Vzorec ČŽŠ d.o.o.","iban","si56 1910 0000 0123 438",
            "address","Vzorčna ulica 1","postalCode","1000","city","Ljubljana","taxNumber","12345678"));
        result.put("documentDiscount","0.00");result.put("total",count+"0.00");result.put("lines",lines);
        return result;
    }

    private InvoicePdfRenderer.BookedData booked(Map<String,Object> payload) {
        return new InvoicePdfRenderer.BookedData(2026,42,issue,5,json.writeValueAsString(payload));
    }

    @Test void markedSampleUsesBookedNumberAndSnapshotInBothLanguages() throws Exception {
        var sl=renderer.renderBookedSample(booked(fixture(55)),true);
        assertEquals("SAMPLE-2026-42-sl.pdf",sl.filename());
        try(var pdf=Loader.loadPDF(sl.bytes())) {
            assertTrue(pdf.getNumberOfPages()>2);
            var all=new PDFTextStripper().getText(pdf);
            assertTrue(all.contains("Za plačilo: 550,00 EUR"));
            assertTrue(all.contains("Računalniško vzdrževanje"));
            assertTrue(all.contains("postavka 55"));
            assertTrue(all.contains("Datum opravljene storitve: 1. 12. 2026"));
            for(int page=1;page<=pdf.getNumberOfPages();page++){
                var text=new PDFTextStripper();text.setStartPage(page);text.setEndPage(page);
                var content=text.getText(pdf);
                assertTrue(content.contains("VZOREC RAČUNA"));
                assertTrue(content.contains("Ni veljaven račun"));
                assertTrue(content.contains("SAMPLE-2026-42"));
            }
        }
        var en=renderer.renderBookedSample(booked(fixture(1)),false);
        var content=text(en);
        assertEquals("SAMPLE-2026-42-en.pdf",en.filename());
        assertTrue(content.contains("Not a valid invoice"));
        assertTrue(content.contains("Payment: bank transfer"));
        assertTrue(content.contains("Vzorčni kupec Šumnik"));
        assertTrue(content.contains("SI56191000000123438"));
        assertTrue(content.contains("Amount due: 10.00 EUR"));
        assertTrue(content.contains("Subtotal: 10.00 EUR"));
        assertTrue(content.contains("Article 94"));
        assertTrue(content.contains("Vzorčna ulica 1")&&content.contains("Vzorčna ulica 2"));
        assertTrue(content.contains("Tax number: 12345678"));
        assertFalse(content.contains("VAT 0%"));
        assertFalse(content.contains("EOR")||content.contains("ZOI"));
        assertTrue(content.contains("Service date: 2026-12-01"));
        var target=System.getenv("MYBIZ_SAMPLE_BOOKED_PDF");
        if(target!=null)java.nio.file.Files.write(java.nio.file.Path.of(target),renderer.renderBookedSample(booked(fixture(2)),true).bytes());
    }

    @Test void previewSharesLayoutButNeverPrintsAnInvoiceNumber() throws Exception {
        var payload=fixture(55);
        assertThrows(IllegalArgumentException.class,()->renderer.renderReviewSample(json.writeValueAsString(payload),true));
        payload.put("mode","PREVIEW");
        payload.put("reviewFingerprint","ab".repeat(32));
        for(boolean sl:new boolean[]{true,false}){
            var sample=renderer.renderReviewSample(json.writeValueAsString(payload),sl);
            assertEquals(sl?"invoice-preview-sl.pdf":"invoice-preview-en.pdf",sample.filename());
            try(var pdf=Loader.loadPDF(sample.bytes())){
                assertTrue(pdf.getNumberOfPages()>2);
                for(int page=1;page<=pdf.getNumberOfPages();page++){
                    var stripper=new PDFTextStripper();stripper.setStartPage(page);stripper.setEndPage(page);
                    var content=stripper.getText(pdf);
                    assertTrue(content.contains(sl?"Ni veljaven račun. Brez številke.":"Not a valid invoice. No invoice number."));
                    assertFalse(content.contains("SAMPLE-")||content.contains("TEST-")||content.contains("ab".repeat(32)));
                }
                var full=new PDFTextStripper().getText(pdf);
                assertTrue(full.contains(sl?"Za plačilo: 550,00 EUR":"Amount due: 550.00 EUR"));
                assertTrue(full.contains("Vzorčni kupec Šumnik")&&full.contains("postavka 55"));
            }
        }
        payload.put("number","SAMPLE-2026-42");
        assertThrows(IllegalArgumentException.class,()->renderer.renderReviewSample(json.writeValueAsString(payload),true));
    }

    @Test void rejectsPreviewTestAndMismatchedLedgerData() {
        for(var invalid:Map.<String,Object>of("mode","PREVIEW","schemaVersion",2,"vatAttestationId",6,
                "issuedOn","2026-12-04","number","OTHER-42","currency","USD","lines",java.util.List.of()).entrySet()){
            var project=fixture(1);project.put(invalid.getKey(),invalid.getValue());
            assertThrows(IllegalArgumentException.class,()->renderer.renderBookedSample(booked(project),true),invalid.getKey());
        }
        var sample=fixture(1);sample.put("mode","TEST");
        assertThrows(IllegalArgumentException.class,()->renderer.renderBookedSample(booked(sample),true));
        var data=booked(fixture(1));
        assertThrows(IllegalArgumentException.class,()->renderer.renderBookedSample(
            new InvoicePdfRenderer.BookedData(2026,0,issue,5,data.snapshot()),true));
    }

    @Test void rejectsOldMixedOrMispricedLedgerContentBeforeRendering() throws Exception {
        for(var changed:Map.<String,Object>of("total","10.01","serviceDate","2026-12-04",
                "dueDate","2026-12-02","documentDiscount","-1.00","seller",
                Map.of("name","Incomplete seller"),"buyer",Map.of("name","Incomplete customer","country","SI")).entrySet()){
            var project=fixture(1);project.put(changed.getKey(),changed.getValue());
            assertThrows(IllegalArgumentException.class,()->renderer.renderBookedSample(booked(project),true),changed.getKey());
        }
        var changed=fixture(1);
        changed.put("lines",java.util.List.of(Map.of("description","Synthetic mismatch","unit","h","quantity","1.0000",
             "price","10.0000","discount","0.00","amount","11.00")));
        changed.put("total","11.00");
        assertThrows(IllegalArgumentException.class,()->renderer.renderBookedSample(booked(changed),true));
        var cents=fixture(1);
        cents.put("lines",java.util.List.of(Map.of("description","Synthetic discounted service","unit","h","quantity","2.5000",
             "price","0.9156","discount","10.00","amount","2.06")));
        cents.put("documentDiscount","25.00");cents.put("total","1.55");
        var sl=text(renderer.renderBookedSample(booked(cents),true));
        assertTrue(sl.contains("Vmesni seštevek: 2,06 EUR"));
        assertTrue(sl.contains("Za plačilo: 1,55 EUR"));
        assertTrue(sl.contains("DDV ni obračunan po 94. členu ZDDV-1."));
    }

    // Only the disposable PostgreSQL instance created by CI should be passed here.
    @Test @EnabledIfEnvironmentVariable(named="MYBIZ_PDF_DB_URL",matches=".+")
    void rendersTheSamePdfContentAfterBuyerAndSellerProfilesChange() {
        var source=new DriverManagerDataSource(System.getenv("MYBIZ_PDF_DB_URL"),"mybiz",System.getenv("MYBIZ_PDF_DB_PASSWORD"));
        var db=new JdbcTemplate(source);
        var access=new OrganizationAccess(db);
        var enabled=new BookedInvoicePdf(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),true),renderer);
        var disabled=new BookedInvoicePdf(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),false),renderer);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var org=UUID.randomUUID();var other=UUID.randomUUID();var ownerId=UUID.randomUUID();var viewerId=UUID.randomUUID();
        var buyer=UUID.randomUUID();var draft=UUID.randomUUID();
        Principal owner=()->"sample-owner-"+ownerId;
        Principal viewer=()->"sample-viewer-"+viewerId;
        tx.executeWithoutResult(status->{
            status.setRollbackOnly();
            var today=db.queryForObject("select (clock_timestamp() at time zone 'Europe/Ljubljana')::date",LocalDate.class);
            var priorService=LocalDate.of(today.getYear()-1,12,31);
            db.update("""
                insert into organizations(id,legal_name,address,postal_code,city,tax_number,iban)
                values(?,'Zaklenjeni izdajatelj','Vzorčna ulica 1','1000','Ljubljana','12345678','SI56191000000123438')
                """,org);
            db.update("insert into organizations(id,legal_name) values(?,'Other sample company')",other);
            db.update("insert into users(id,username,password_hash) values(?,?,'unused'),(?,?,'unused')",
                ownerId,owner.getName(),viewerId,viewer.getName());
            db.update("insert into memberships(user_id,organization_id,role) values(?,?,'OWNER'),(?,?,'OWNER'),(?,?,'VIEWER')",
                ownerId,org,ownerId,other,viewerId,org);
            db.update("""
                insert into business_partners(id,organization_id,name,address,postal_code,city,country,kind,payment_days,discount,active)
                values(?,?,'Zaklenjeni kupec Šumnik','Vzorčna ulica 2','1000','Ljubljana','SI','CUSTOMER',10,0,true)
                """,buyer,org);
            db.update("""
                insert into invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,due_date,document_discount,total,version)
                values(?,?,?,?,?,?,0,10.00,1)
                """,draft,org,buyer,today,priorService,today.plusDays(10));
            db.update("""
                insert into invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
                values(?,?,0,'Zaklenjena storitev','ura',1,10.00,0,10.00)
                """,org,draft);
            db.update("""
                insert into invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by)
                values(?,'SI_SMALL_BUSINESS_EXEMPT',?,?,?)
                """,org,priorService,today,ownerId);
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->enabled.renderSample(owner,org,draft,true)).getStatusCode());
            var beforeBranding=db.queryForObject("""
                select official_invoice_review_fingerprint(?,?,1,build_official_invoice_snapshot(?,?,1,?))
                """,String.class,org,draft,org,draft,today);
            var logo=fixtureLogo();
            var digest=db.queryForObject("select encode(sha256(?),'hex')",String.class,logo);
            db.update("insert into document_logos(organization_id,digest,png) values(?,?,?)",org,digest,logo);
            db.update("update organizations set document_logo_digest=? where id=?",digest,org);
            var review=db.queryForObject("""
                select official_invoice_review_fingerprint(?,?,1,build_official_invoice_snapshot(?,?,1,?))
                """,String.class,org,draft,org,draft,today);
            assertNotEquals(beforeBranding,review);
            var number=db.queryForObject("select sequence_number from book_official_invoice(?,?,1,?,?)",
                Long.class,org,draft,ownerId,review);
            assertEquals(1L,number);
            var delivery=new InvoiceDeliveryController(db,access,true,true);
            var unapproved=new InvoiceDeliveryController(db,access,true,false);
            var mode=InvoiceDeliveryController.Mode.BOOKED;
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->unapproved.read(owner,org,mode,draft,null)).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->delivery.read(owner,org,InvoiceDeliveryController.Mode.TEST,draft,null)).getStatusCode());
            var attested=new InvoiceDeliveryController.Input(0,true,InvoiceDeliveryController.Kind.SENT,
                InvoiceDeliveryController.Channel.HAND,today,"Synthetic handover observed",null);
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,()->delivery.append(
                viewer,org,mode,draft,UUID.randomUUID(),attested)).getStatusCode());
            var attestedId=UUID.randomUUID();
            assertEquals(1,delivery.append(owner,org,mode,draft,attestedId,attested).getBody().revision());
            assertEquals(attestedId,delivery.read(viewer,org,mode,draft,null).getBody().current().requestId());
            var undo=new InvoiceDeliveryController.Input(1,true,InvoiceDeliveryController.Kind.CORRECTION,null,null,"Synthetic correction",attestedId);
            delivery.append(owner,org,mode,draft,UUID.randomUUID(),undo);
            assertNull(delivery.read(viewer,org,mode,draft,null).getBody().current());

            var linked=new si.mybiz.partners.PartnerActivityController(db,access,false);
            var linkedRows=linked.read(viewer,org,buyer,si.mybiz.partners.PartnerActivityController.Kind.INVOICE,0).getBody();
            assertNotNull(linkedRows);
            assertEquals(1,linkedRows.rows().size());
            var linkedInvoice=linkedRows.rows().getFirst();
            assertEquals(draft,linkedInvoice.id());
            assertEquals("BOOKED",linkedInvoice.status());
            assertEquals("10.00",linkedInvoice.amount());
            assertEquals(today.getYear()+"-1",linkedInvoice.label());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,()->linked.read(owner,other,buyer,
                si.mybiz.partners.PartnerActivityController.Kind.INVOICE,0)).getStatusCode());

            var evidence=new AnnualTaxReviewController(db,access,json);
            // Import an authentic pre-disclosure shape directly into the disposable, rolled-back ledger.
            int legacyYear=today.getYear()-3;
            var legacyRequest=UUID.randomUUID();
            var legacyInput=new AnnualTaxReviewController.Input(1,LocalDate.of(legacyYear,1,1),LocalDate.of(legacyYear,12,31),
                AnnualTaxReviewController.Regime.NORMIRANI,AnnualTaxReviewController.Insurance.PART_TIME,
                "0.00","Legacy source",null,"","0.00","0.00","0.00","Legacy advances",java.util.List.of(),null);
            var legacyJson=(tools.jackson.databind.node.ObjectNode)json.valueToTree(legacyInput);
            legacyJson.remove("disclosure");
            legacyJson.remove("directionalAdjustment");
            db.update("""
                insert into annual_tax_review_revisions(organization_id,tax_year,revision,request_id,status,inputs,recorded_by)
                values(?,?,1,?,'INPUTS_REVIEWED',?::jsonb,?)
                """,org,legacyYear,legacyRequest,legacyJson.toString(),ownerId);
            var legacy=evidence.read(owner,org,legacyYear,null).getBody();
            assertNotNull(legacy);
            assertEquals(AnnualTaxReviewController.Status.INPUTS_REVIEWED,legacy.status());
            assertEquals(java.util.List.of("DISCLOSURE_REQUIRED"),legacy.reviewBlockers());
            assertNull(legacy.disclosureTotals());
            assertNull(legacy.inputs().directionalAdjustment());
            assertFalse(legacy.filingAvailable());
            assertEquals(legacy,evidence.save(owner,org,legacyYear,legacyRequest,
                new AnnualTaxReviewController.Save(0,true,legacyInput)).getBody());
            assertEquals(HttpStatus.UNPROCESSABLE_CONTENT,assertThrows(ResponseStatusException.class,()->evidence.save(
                owner,org,legacyYear,UUID.randomUUID(),new AnnualTaxReviewController.Save(1,true,legacyInput))).getStatusCode());

            var priorCandidates=evidence.candidates(viewer,org,priorService.getYear(),"",0).getBody();
            assertNotNull(priorCandidates);
            var bookedItem=priorCandidates.rows().getFirst();
            assertEquals(draft,bookedItem.id());
            assertEquals("10.00",bookedItem.amount());
            assertEquals(priorService.toString(),bookedItem.serviceOn());
            assertEquals(today.toString(),bookedItem.issuedOn());
            assertEquals(bookedItem,evidence.candidates(owner,org,today.getYear(),"",0).getBody().rows().getFirst());
            assertTrue(evidence.candidates(owner,other,today.getYear(),"",0).getBody().rows().isEmpty());

            var selection=new AnnualTaxReviewController.RevenueItem(AnnualTaxReviewController.RevenueKind.ISSUED_INVOICE,
                draft,"Not authoritative","999.99","Synthetic reviewed source",null,null);
            var previousYear=saveEvidence(evidence,owner,org,priorService.getYear(),selection,true).getBody();
            assertNotNull(previousYear);
            assertEquals("10.00",previousYear.evidenceTotal());
            assertEquals(bookedItem.reference(),previousYear.inputs().revenueItems().getFirst().reference());
            assertEquals(bookedItem.serviceOn(),previousYear.inputs().revenueItems().getFirst().serviceOn());
            var duplicate=saveEvidence(evidence,owner,org,today.getYear(),selection,true);
            assertEquals(HttpStatus.CONFLICT,duplicate.getStatusCode());
            assertEquals("REVENUE_ALREADY_REVIEWED",duplicate.getHeaders().getFirst("X-MyBiz-Review-Conflict"));
            assertEquals("no-store",duplicate.getHeaders().getCacheControl());
            assertNull(duplicate.getBody());
            var afterConflict=evidence.read(owner,org,today.getYear(),null).getBody();
            assertNotNull(afterConflict);
            assertEquals(0,afterConflict.revision());
            assertEquals(previousYear,evidence.read(owner,org,priorService.getYear(),null).getBody());
            var laterDraft=saveEvidence(evidence,owner,org,today.getYear(),selection,false).getBody();
            assertNotNull(laterDraft);
            assertEquals(1,laterDraft.revision());
            assertEquals(AnnualTaxReviewController.Status.DRAFT,laterDraft.status());
            assertEquals("10.00",laterDraft.evidenceTotal());
            var payments=new PaymentReceiptsController(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),false));
            var receiptId=UUID.randomUUID();
            var receipt=new PaymentReceiptsController.OpenReceipt(PaymentReceiptsController.Mode.OFFICIAL,buyer,today,
                "EUR",new java.math.BigDecimal("7.50"),"Synthetic booked receipt",
                java.util.List.of(new PaymentReceiptsController.Allocation(draft,new java.math.BigDecimal("5.00"))));
            assertEquals("2.50",payments.record(owner,org,receiptId,receipt).get("unallocated_total"));
            var reports=new AnnualReportController(db,access);
            var annual=reports.annual(viewer,org,today.getYear()).getBody();
            assertNotNull(annual);
            assertEquals(new AnnualReportController.Totals("10.00","7.50","0.00"),annual.totals());
            assertEquals(annual.totals(),annual.months().get(today.getMonthValue()-1).amounts());
            assertEquals(12,annual.months().size());
            assertEquals("0.00",reports.annual(owner,other,today.getYear()).getBody().totals().invoiced());
            assertEquals("0.00",reports.annual(owner,org,today.getYear()-1).getBody().totals().invoiced());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->reports.annual(viewer,other,today.getYear())).getStatusCode());
            assertEquals("5.00",payments.receivables(owner,org,PaymentReceiptsController.Mode.OFFICIAL,0,null,false).getFirst().get("open_total"));
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->payments.get(owner,other,receiptId)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->payments.record(viewer,org,receiptId,receipt)).getStatusCode());
            payments.voided(owner,org,receiptId,new PaymentReceiptsController.VoidReceipt("Synthetic void"));
            var linkedPayment=linked.read(viewer,org,buyer,si.mybiz.partners.PartnerActivityController.Kind.RECEIPT,0)
                .getBody().rows().getFirst();
            assertEquals(receiptId,linkedPayment.id());
            assertEquals("REVERSED",linkedPayment.status());
            assertEquals("7.50",linkedPayment.amount());

            assertEquals(new AnnualReportController.Totals("10.00","0.00","0.00"),
                reports.annual(owner,org,today.getYear()).getBody().totals());
            assertEquals("10.00",payments.receivables(owner,org,PaymentReceiptsController.Mode.OFFICIAL,0,null,false).getFirst().get("open_total"));
            var credits=new CreditNoteDraftController(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),false),json);
            var creditId=UUID.randomUUID();
            assertEquals(draft,credits.sources(owner,org,CreditNoteDraftController.Mode.OFFICIAL,0).getFirst().id());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->credits.source(owner,other,draft,CreditNoteDraftController.Mode.OFFICIAL)).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->credits.source(owner,org,draft,CreditNoteDraftController.Mode.TEST)).getStatusCode());
            var credited=credits.save(owner,org,creditId,new CreditNoteDraftController.Save(0L,
                CreditNoteDraftController.Mode.OFFICIAL,draft,"Vzorec delnega dobropisa",
                java.util.List.of(new CreditNoteDraftController.Selection(0,new java.math.BigDecimal("0.5")))));
            assertEquals("5.00",credited.creditTotal());
            var otherHalf=UUID.randomUUID();
            assertEquals("5.00",credits.save(owner,org,otherHalf,new CreditNoteDraftController.Save(0L,
                CreditNoteDraftController.Mode.OFFICIAL,draft,"Remaining half",
                java.util.List.of(new CreditNoteDraftController.Selection(0,new java.math.BigDecimal("0.5"))))).creditTotal());
            var pack=new CreditNoteDraftController.BatchRequest(CreditNoteDraftController.Mode.OFFICIAL,
                java.util.List.of(new CreditNoteDraftController.BatchSelection(creditId,1L),
                    new CreditNoteDraftController.BatchSelection(otherHalf,1L)));
            var reviewed=credits.batchPreview(viewer,org,draft,pack);
            assertEquals("no-store",reviewed.getHeaders().getCacheControl());
            assertEquals("10.00",reviewed.getBody().total());
            assertEquals("0.00",reviewed.getBody().remaining());
            assertEquals(2,credits.batchDrafts(viewer,org,draft,CreditNoteDraftController.Mode.OFFICIAL,0).getBody().rows().size());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->credits.batchPreview(owner,other,draft,pack)).getStatusCode());
            assertEquals(CreditNoteDraftController.Mode.OFFICIAL,credited.source().mode());
            assertEquals(draft,credited.source().invoice().id());
            assertEquals("Zaklenjeni kupec Šumnik",credited.source().invoice().buyer());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->credits.save(viewer,org,creditId,new CreditNoteDraftController.Save(1L,
                    CreditNoteDraftController.Mode.OFFICIAL,draft,"Denied",java.util.List.of()))).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->disabled.renderSample(owner,org,draft,true)).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                ()->enabled.renderSample(owner,other,draft,true)).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->enabled.renderSample(viewer,org,draft,true)).getStatusCode());
            try {
                var archive=new BookedSampleArchive(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),true),renderer);
                var off=new BookedSampleArchive(db,access,new TestInvoiceIssuance(db,new InvoiceReadiness(db,new si.mybiz.directory.PartnerDirectory("/nonexistent/synthetic-index.tsv")),false),renderer);
                assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                    ()->off.archivePair(owner,org,draft)).getStatusCode());
                assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                    ()->archive.archivePair(viewer,org,draft)).getStatusCode());
                assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,
                    ()->archive.archivePair(owner,other,draft)).getStatusCode());
                var originals=archive.archivePair(owner,org,draft);
                assertEquals(java.util.List.of("en","sl"),originals.stream().map(BookedSampleArchive.ArchivedSample::language).toList());
                assertEquals(originals.getFirst().sourceHash(),originals.getLast().sourceHash());
                for(var saved:originals){
                    assertEquals(db.queryForObject("select encode(sha256(?),'hex')",String.class,saved.content()),saved.sha256());
                    assertTrue(text(new InvoicePdfRenderer.Document(saved.filename(),saved.content()))
                        .contains("SAMPLE-"+today.getYear()+"-1"));
                }
                var captured=originals.getLast();
                var nested=new TransactionTemplate(new DataSourceTransactionManager(source));
                nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
                assertEquals(captured.sha256(),db.queryForObject("select store_booked_sample_pdf(?,?,?,?,?,?,?)",String.class,
                    org,draft,ownerId,"sl",captured.filename(),captured.sourceHash(),captured.content()));
                assertThrows(org.springframework.dao.DuplicateKeyException.class,()->nested.execute(ignored->
                    db.queryForObject("select store_booked_sample_pdf(?,?,?,?,?,?,?)",String.class,
                    org,draft,ownerId,"sl",captured.filename(),captured.sourceHash(),originals.getFirst().content())));
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->nested.execute(ignored->
                    db.queryForObject("select store_booked_sample_pdf(?,?,?,?,?,?,?)",String.class,
                    org,draft,ownerId,"sl",captured.filename(),"0".repeat(64),captured.content())));
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->nested.executeWithoutResult(ignored->
                    db.update("update booked_invoice_sample_pdfs set payload=payload where organization_id=?",org)));
                var export=System.getenv("MYBIZ_BOOKED_SAMPLE_FIXTURE");
                if(export!=null&&!export.isBlank()) {
                    String snapshot=db.queryForObject("select snapshot::text from official_invoices where (organization_id,draft_id)=(?,?)",String.class,org,draft);
                    var content=originals.stream().map(a->Map.of("language",a.language(),"filename",a.filename(),
                        "sha256",a.sha256(),"content",java.util.Base64.getEncoder().encodeToString(a.content()))).toList();
                    java.nio.file.Files.writeString(java.nio.file.Path.of(export),json.writeValueAsString(Map.of("snapshot",json.readTree(snapshot),
                        "snapshotHash",captured.sourceHash(),"samples",content)));
                }
                var before=enabled.renderSample(owner,org,draft,true);
                db.update("update business_partners set name='Novo ime kupca',address='Novi naslov' where id=?",buyer);
                db.update("update organizations set legal_name='Novo ime izdajatelja',document_logo_digest=null where id=?",org);
                var after=enabled.renderSample(owner,org,draft,true);
                var frozenInvoice=db.queryForObject("""
                    select issue_year,sequence_number,issued_on,vat_attestation_id,snapshot::text
                    from official_invoices where (organization_id,draft_id)=(?,?)
                    """,(rs,row)->new InvoicePdfRenderer.BookedData(rs.getInt(1),rs.getLong(2),
                        rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),org,draft);
                assertNotNull(frozenInvoice);
                var sampleRef="SAMPLE-"+today.getYear()+"-"+number;
                var credit=new CreditNoteSamplePdf.Capture(org,draft,sampleRef,
                    CreditNoteSamplePdf.fingerprint(frozenInvoice.snapshot()),today,"Preskus zaklenjenega računa",1,
                    java.util.List.of(new CreditNoteSamplePdf.Change(0,new java.math.BigDecimal("0.50"),
                        java.math.BigDecimal.ZERO,new java.math.BigDecimal("5.00"))),new java.math.BigDecimal("5.00"));
                try(var creditPdf=Loader.loadPDF(CreditNoteSamplePdf.render(org,draft,frozenInvoice,credit,true))){
                    var creditText=new PDFTextStripper().getText(creditPdf);
                    assertTrue(creditText.contains(sampleRef)&&creditText.contains("Zaklenjeni izdajatelj")
                        &&creditText.contains("Zaklenjeni kupec Šumnik")&&creditText.contains("Skupaj zmanjšanje: 5,00 EUR"));
                    assertFalse(creditText.contains("Novo ime"));
                }
                var retry=archive.archivePair(owner,org,draft);
                for(int index=0;index<originals.size();index++){
                    assertEquals(originals.get(index).sha256(),retry.get(index).sha256());
                    assertArrayEquals(originals.get(index).content(),retry.get(index).content());
                }
                assertEquals(credited,credits.get(owner,org,creditId));
                assertEquals(1L,db.queryForObject("select last_number from official_invoice_sequences where organization_id=?",Long.class,org));
                assertEquals("SAMPLE-"+today.getYear()+"-1-sl.pdf",after.filename());
                var content=text(after);
                assertEquals(text(before),content);
                assertEquals(0x176a48,logoPixel(before));
                assertEquals(logoPixel(before),logoPixel(after));
                assertTrue(content.contains("Zaklenjeni kupec Šumnik"));
                assertTrue(content.contains("Zaklenjeni izdajatelj"));
                assertTrue(content.contains("Zaklenjena storitev"));
                assertFalse(content.contains("Novo ime"));
            } catch(IOException e) { fail(e); }

            // January (or later) issuance for a service that began in December:
            // both years can discover it, but neither gets an automatic allocation.
            var spanning=UUID.randomUUID();
            var current=UUID.randomUUID();
            for(var id:java.util.List.of(spanning,current)){
                db.update("""
                    insert into invoice_drafts(id,organization_id,partner_id,invoice_date,service_date,service_start_date,due_date,document_discount,total,version)
                    values(?,?,?,?,?,?,?,0,10.00,1)
                    """,id,org,buyer,today,today,id.equals(spanning)?priorService:today,today.plusDays(10));
                db.update("""
                    insert into invoice_draft_lines(organization_id,draft_id,position,description,unit,quantity,price,discount,amount)
                    values(?,?,0,'Synthetic boundary service','ura',1,10.00,0,10.00)
                    """,org,id);
                var fingerprint=db.queryForObject("""
                    select official_invoice_review_fingerprint(?,?,1,build_official_invoice_snapshot(?,?,1,?))
                    """,String.class,org,id,org,id,today);
                assertNotNull(db.queryForObject("select sequence_number from book_official_invoice(?,?,1,?,?)",
                    Long.class,org,id,ownerId,fingerprint));
            }
            int priorYear=priorService.getYear(),currentYear=today.getYear();
            var previousRows=evidence.candidates(owner,org,priorYear,"",0).getBody().rows();
            assertTrue(previousRows.stream().anyMatch(x->x.id().equals(draft)));
            assertFalse(previousRows.stream().anyMatch(x->x.id().equals(current)));
            var cross=previousRows.stream().filter(x->x.id().equals(spanning)).findFirst().orElseThrow();
            assertEquals(priorService.toString(),cross.serviceStartOn());
            assertEquals(today.toString(),cross.serviceOn());
            assertEquals(today.toString(),cross.issuedOn());
            assertEquals("10.00",cross.amount());
            assertTrue(evidence.candidates(owner,org,currentYear,"",0).getBody().rows().contains(cross));
            assertTrue(evidence.suggestedRevenue(owner,org,priorYear,LocalDate.of(priorYear,1,1),priorService)
                .getBody().rows().isEmpty());
            assertEquals(java.util.List.of(current),evidence.suggestedRevenue(owner,org,currentYear,LocalDate.of(currentYear,1,1),
                LocalDate.of(currentYear,12,31)).getBody().rows().stream().map(AnnualTaxReviewController.SourceInvoice::id).toList());
            var crossedSelection=new AnnualTaxReviewController.RevenueItem(AnnualTaxReviewController.RevenueKind.ISSUED_INVOICE,
                spanning,"Untrusted label","999.99","Boundary review",null,null,"1900-01-01");
            var crossInput=new AnnualTaxReviewController.Input(1,LocalDate.of(priorYear,1,1),priorService,
                AnnualTaxReviewController.Regime.NORMIRANI,AnnualTaxReviewController.Insurance.PART_TIME,
                "10.00","Synthetic boundary evidence",null,"","0","0","0","",java.util.List.of(crossedSelection),
                new si.mybiz.tax.AnnualDisclosure.Input(si.mybiz.tax.AnnualDisclosure.Choice.NONE,"Synthetic disclosure",java.util.List.of()));
            var crossRequest=UUID.randomUUID();
            var crossCommand=new AnnualTaxReviewController.Save(1,true,crossInput);
            var crossed=evidence.save(owner,org,priorYear,crossRequest,crossCommand).getBody();
            assertEquals(priorService.toString(),crossed.inputs().revenueItems().getFirst().serviceStartOn());
            assertEquals("10.00",crossed.evidenceTotal());
            assertEquals(crossed,evidence.save(owner,org,priorYear,crossRequest,crossCommand).getBody());
            assertEquals(crossed,evidence.read(owner,org,priorYear,2).getBody());
            assertEquals(previousYear,evidence.read(owner,org,priorYear,1).getBody());
            // Simulate a saved pre-range revision: replay returns the unchanged old
            // snapshot, whereas a newly saved revision captures the full dates.
            var preRangeRequest=UUID.randomUUID();
            var preRangeJson=(tools.jackson.databind.node.ObjectNode)json.valueToTree(crossed.inputs());
            ((tools.jackson.databind.node.ObjectNode)preRangeJson.get("revenueItems").get(0)).remove("serviceStartOn");
            db.update("""
                insert into annual_tax_review_revisions(organization_id,tax_year,revision,request_id,status,inputs,recorded_by)
                values(?,?,3,?,'DRAFT',?::jsonb,?)
                """,org,priorYear,preRangeRequest,preRangeJson.toString(),ownerId);
            var priorShape=evidence.read(owner,org,priorYear,3).getBody();
            assertNull(priorShape.inputs().revenueItems().getFirst().serviceStartOn());
            assertEquals(priorShape,evidence.save(owner,org,priorYear,preRangeRequest,
                new AnnualTaxReviewController.Save(2,false,crossInput)).getBody());

            // Exercise the new full-period scope query using the actual
            // migrated view, not a mocked list. The other organization has
            // zero revenue and must not see the first organization's documents.
            var xml=new si.mybiz.tax.AnnualXmlExportController(access,evidence,db);
            var zero=new AnnualTaxReviewController.Input(1,LocalDate.of(2026,1,1),LocalDate.of(2026,12,31),
                AnnualTaxReviewController.Regime.NORMIRANI,AnnualTaxReviewController.Insurance.PART_TIME,
                "0.00","Synthetic no activity",null,"","0",null,null,"",java.util.List.of(),
                new si.mybiz.tax.AnnualDisclosure.Input(si.mybiz.tax.AnnualDisclosure.Choice.NONE,"Synthetic disclosure",java.util.List.of()));
            evidence.save(owner,other,2026,UUID.randomUUID(),new AnnualTaxReviewController.Save(0,true,zero));
            var otherXml=xml.readiness(owner,other,2026,1).getBody();
            assertFalse(otherXml.downloadAvailable());
            assertTrue(otherXml.previewAvailable());
            var preview=xml.preview(owner,other,2026,1);
            assertEquals(HttpStatus.OK,preview.getStatusCode());
            assertTrue(preview.getHeaders().getFirst("Content-Disposition").contains("DDD-DDD-2026-PREVERJANJE-r1.xml"));
            assertEquals("IMPORT_CHECK_ONLY",preview.getHeaders().getFirst("X-MyBiz-Export-Purpose"));
            assertTrue(new String((byte[])preview.getBody(),java.nio.charset.StandardCharsets.UTF_8).contains("NOT FOR FILING"));
            assertEquals(HttpStatus.CONFLICT,xml.preview(owner,other,2026,2).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,
                ()->xml.preview(viewer,other,2026,1)).getStatusCode());
            assertFalse(otherXml.blockers().stream().anyMatch(x->x.name().startsWith("REVENUE_")));
            if(currentYear==2026||priorYear==2026){
                var oldRevision=evidence.read(owner,org,2026,null).getBody().revision();
                var zeroReview=evidence.save(owner,org,2026,UUID.randomUUID(),
                    new AnnualTaxReviewController.Save(oldRevision,true,zero)).getBody();
                assertNotNull(zeroReview);
                var blocked=xml.readiness(owner,org,2026,zeroReview.revision()).getBody();
                assertTrue(blocked.blockers().contains(si.mybiz.tax.AnnualXmlExportController.Blocker.REVENUE_EVIDENCE_BEYOND_SCOPE));
                assertFalse(blocked.downloadAvailable());
            }

        });
        assertEquals(0L,db.queryForObject("select count(*) from invoice_delivery_events where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from official_invoices where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from booked_invoice_sample_pdfs where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from official_invoice_sequences where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from credit_note_drafts where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from payment_receipts where organization_id=?",Long.class,org));
        assertEquals(0L,db.queryForObject("select count(*) from annual_tax_review_revisions where organization_id=?",Long.class,org));
    }

    private static org.springframework.http.ResponseEntity<AnnualTaxReviewController.Review> saveEvidence(
            AnnualTaxReviewController controller,Principal owner,UUID org,
            int year,AnnualTaxReviewController.RevenueItem item,boolean reviewed) {
        var input=new AnnualTaxReviewController.Input(1,LocalDate.of(year,1,1),LocalDate.of(year,12,31),
            AnnualTaxReviewController.Regime.NORMIRANI,AnnualTaxReviewController.Insurance.PART_TIME,
            "10.00","Synthetic reconciled invoices",null,"","0","0","0","Synthetic confirmed inputs",java.util.List.of(item),
            new si.mybiz.tax.AnnualDisclosure.Input(si.mybiz.tax.AnnualDisclosure.Choice.NONE,"Synthetic disclosure review",java.util.List.of()));
        return controller.save(owner,org,year,UUID.randomUUID(),new AnnualTaxReviewController.Save(0,reviewed,input));
    }

    private static byte[] fixtureLogo() {
        var image=new java.awt.image.BufferedImage(48,16,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var graphics=image.createGraphics();
        try {
            graphics.setColor(new java.awt.Color(0x176a48));
            graphics.fillRect(0,0,48,16);
        } finally { graphics.dispose(); }
        var bytes=new java.io.ByteArrayOutputStream();
        try { assertTrue(javax.imageio.ImageIO.write(image,"png",bytes)); }
        catch(IOException e) { throw new java.io.UncheckedIOException(e); }
        return bytes.toByteArray();
    }

    private static int logoPixel(InvoicePdfRenderer.Document result) throws IOException {
        try(var pdf=Loader.loadPDF(result.bytes())) {
            var resources=pdf.getPage(0).getResources();
            var image=(org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject)
                resources.getXObject(resources.getXObjectNames().iterator().next());
            return image.getImage().getRGB(4,4)&0xffffff;
        }
    }

    private static String text(InvoicePdfRenderer.Document result) throws IOException {
        try(var pdf=Loader.loadPDF(result.bytes())) { return new PDFTextStripper().getText(pdf); }
    }
}
