package si.mybiz.tax;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import si.mybiz.tax.AnnualTaxReviewController.*;
import static org.junit.jupiter.api.Assertions.*;

class AnnualXmlPreviewTest {
    private static final String F="http://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd";
    private static final String EDP="http://edavki.durs.si/Documents/Schemas/EDP-Common-1.xsd";
    private static final AnnualXmlPreview.Issuer ISSUER=new AnnualXmlPreview.Issuer("Vzorčni & Žan <s.p.>","SI12345678","Ulica 1","Ljubljana","1000","1234567000");
    private static Review review(int year,LocalDate from,String revenue,String assessed,AnnualDisclosure.Input annex) {
        var input=new Input(1,from,LocalDate.of(year,12,31),Regime.NORMIRANI,Insurance.PART_TIME,
            revenue,"Synthetic invoices",null,"",assessed,"999.99",null,"",List.of(),annex);
        return new Review(year,1,Status.DRAFT,input,List.of(),false,"synthetic",null,null);
    }
    private static Document parse(byte[] value)throws Exception{
        var f=DocumentBuilderFactory.newDefaultInstance();f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");return f.newDocumentBuilder().parse(new ByteArrayInputStream(value));
    }
    private static String value(Document doc,String ns,String name){return doc.getElementsByTagNameNS(ns,name).item(0).getTextContent();}
    @Test void checkedPreviewUsesSavedAmountsIssuerAndExactWireSchema()throws Exception{
        var noAnnex=new AnnualDisclosure.Input(AnnualDisclosure.Choice.NONE,"Synthetic finding",List.of());
        var data=AnnualXmlPreview.generate(review(2026,LocalDate.of(2026,1,1),"14400.00","500.00",noAnnex),ISSUER);
        assertTrue(new String(data,StandardCharsets.UTF_8).startsWith("<?xml"));
        var doc=parse(data);
        assertEquals("12345678",value(doc,EDP,"taxNumber"));
        assertEquals(ISSUER.name(),value(doc,EDP,"name"));
        assertEquals("SP",value(doc,EDP,"taxpayerType"));
        assertEquals("14400.00",value(doc,F,"E10"));assertEquals("10760.00",value(doc,F,"E500"));
        assertEquals("3640.00",value(doc,F,"E630"));assertEquals("728.00",value(doc,F,"E810"));
        assertEquals("728.00",value(doc,F,"E870"));assertEquals("60.67",value(doc,F,"E880"));
        assertEquals("500.00",value(doc,F,"E830"));assertEquals("228.00",value(doc,F,"E840"));
        assertEquals("",value(doc,F,"E850"));assertEquals("false",value(doc,F,"EnclosedAtt16"));
        assertTrue(value(doc,F,"ProgramSignature").contains("NOT FOR FILING"));
        assertEquals(0,doc.getElementsByTagNameNS(EDP,"Signature").getLength());
    }
    @Test void provisional2027AndAnnexRoundTripAndNegativeSettlement()throws Exception{
        var annex=new AnnualDisclosure.Input(AnnualDisclosure.Choice.DECLARED,"",List.of(
            new AnnualDisclosure.Entry("Vzorčni Č & Co","10000001",AnnualDisclosure.Kind.B,"25.00","Synthetic")));
        var d=parse(AnnualXmlPreview.generate(review(2027,LocalDate.of(2027,1,1),"14400.00","900.00",annex),ISSUER));
        assertEquals("2027-01-01T00:00:00",value(d,F,"PeriodStart"));
        assertEquals("-172.00",value(d,F,"E850"));assertEquals("",value(d,F,"E840"));
        assertEquals("true",value(d,F,"EnclosedAtt16"));assertEquals("25.00",value(d,F,"E10RelationTypeBSum"));
        assertEquals("Vzorčni Č & Co",value(d,F,"RelatedPersonName"));
    }
    @Test void partialPeriodUnknownAdvanceAndUnknownAnnexRemainUnpopulated()throws Exception{
        var d=parse(AnnualXmlPreview.generate(review(2027,LocalDate.of(2027,2,1),"100.00",null,null),ISSUER));
        assertEquals("2027-02-01T00:00:00",value(d,F,"PeriodStart"));
        assertEquals("100.00",value(d,F,"E10"));assertEquals("",value(d,F,"E500"));
        assertEquals("",value(d,F,"E830"));assertEquals(0,d.getElementsByTagNameNS(F,"EnclosedAtt16").getLength());
    }
    @Test void unsupportedYearAndLongAnnexCannotGenerate() {
        assertFalse(AnnualXmlPreview.available(review(2028,LocalDate.of(2028,1,1),"100.00",null,null)));
        var annex=new AnnualDisclosure.Input(AnnualDisclosure.Choice.DECLARED,"",List.of(
            new AnnualDisclosure.Entry("A".repeat(94),"10000001",AnnualDisclosure.Kind.B,"25.00","Synthetic")));
        assertThrows(IllegalArgumentException.class,()->AnnualXmlPreview.generate(review(2026,LocalDate.of(2026,1,1),"100.00","0.00",annex),ISSUER));
    }
}
