package si.mybiz.tax;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import org.w3c.dom.ls.DOMImplementationLS;
import si.mybiz.tax.AnnualTaxReviewController.Input;
import si.mybiz.tax.AnnualTaxReviewController.Review;

/** User-requested, unsigned import-check candidate; never a filing-ready return. */
final class AnnualXmlPreview {
    private static final String NS="http://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd";
    private static final String EDP="http://edavki.durs.si/Documents/Schemas/EDP-Common-1.xsd";
    private static final String XSI=XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI;
    private static final String[] PART_VI=("E10 E20 E30 E40 E50 E60 E70 E75 E80 E83 E90 E100 E110 E115 E125 E127 "+
        "E128 E130 E140 E150 E430 E500 E510 E520 E530 E560 E570 E580 E583 E590 "+
        "E600 E610 E626 E630 E640 E650 E763 E765 E767 E770 E780 E790 E800 E810 "+
        "E820 E830 E840 E850 E860 E870 E880 E890").split(" ");
    record Issuer(String name,String taxNumber,String address,String city,String postalCode,String registrationNumber) {}

    private AnnualXmlPreview() {}

    static boolean available(Review review) {
        if(review==null||review.revision()<1||review.inputs()==null||!(review.year()==2026||review.year()==2027))return false;
        Input v=review.inputs();
        return v.periodStart()!=null&&v.periodEnd()!=null&&v.periodStart().getYear()==review.year()
            &&v.periodEnd().getYear()==review.year()&&!v.periodStart().isAfter(v.periodEnd())
            &&v.regime()==AnnualTaxReviewController.Regime.NORMIRANI
            &&v.insurance()==AnnualTaxReviewController.Insurance.PART_TIME
            &&v.accountingRevenue()!=null;
    }

    static Map<String,String> amounts(Input v) {
        var m=new LinkedHashMap<String,String>();
        var revenue=new BigDecimal(v.accountingRevenue());
        put(m,"E10",revenue);
        if(v.advancesAssessed()!=null)put(m,"E830",new BigDecimal(v.advancesAssessed()));
        var adjustment=v.directionalAdjustment();
        BigDecimal decreases=null,increases=null;
        if(adjustment!=null){
            if(adjustment.decreases()!=null)decreases=new BigDecimal(adjustment.decreases());
            if(adjustment.increases()!=null)increases=new BigDecimal(adjustment.increases());
        } else if(v.adjustment()==null||new BigDecimal(v.adjustment()).signum()==0){
            // Preview assumption only: no entered adjustment means zero.
            decreases=BigDecimal.ZERO; increases=BigDecimal.ZERO;
        }
        if(decreases!=null)put(m,"E30",decreases);
        if(increases!=null)put(m,"E90",increases);
        if(decreases==null||increases==null||v.adjustment()!=null&&
                increases.subtract(decreases).compareTo(new BigDecimal(v.adjustment()))!=0)return m;
        var recognized=revenue.subtract(decreases).add(increases);
        if(recognized.signum()<0)return m;
        put(m,"E130",recognized);
        // No guessed annualisation or next-year advance for a partial period.
        if(!v.periodStart().equals(LocalDate.of(v.periodStart().getYear(),1,1))
                 ||!v.periodEnd().equals(LocalDate.of(v.periodEnd().getYear(),12,31))||recognized.precision()-2>16)return m;
        // Apply the 2026 reference provisionally, even for the 2027 preview.
        // HALF_UP to cents is a preview assumption, not validated portal rounding.
        var ref=Normirani2026Reference.calculate(new Normirani2026Reference.Input(LocalDate.of(2026,1,1),
            LocalDate.of(2026,12,31),AnnualTaxReviewController.Regime.NORMIRANI,
            Normirani2026Reference.Coverage.EXPLICITLY_BELOW_SELF_EMPLOYMENT_THRESHOLD,
            recognized.setScale(2).toPlainString(),"0.00",true,false));
        var expense=ref.normativeExpenses().setScale(2,RoundingMode.HALF_UP);
        var base=recognized.subtract(expense);
        var tax=base.min(new BigDecimal("33000")).multiply(new BigDecimal("0.20"))
            .add(base.subtract(new BigDecimal("33000")).max(BigDecimal.ZERO).multiply(new BigDecimal("0.35")))
            .setScale(2,RoundingMode.HALF_UP);
        put(m,"E500",expense); for(var code:new String[]{"E510","E630","E763"})put(m,code,base);
        put(m,"E780",tax);put(m,"E810",tax);
        // Ordinary domestic scenario assumes no foreign credit or withholding.
        for(var code:new String[]{"E790","E800","E820"})put(m,code,BigDecimal.ZERO);
        if(v.advancesAssessed()!=null){
            var balance=tax.subtract(new BigDecimal(v.advancesAssessed()));
            if(balance.signum()>0)put(m,"E840",balance);
            else if(balance.signum()<0)put(m,"E850",balance);
            // Equal assessment leaves both conditional directions inactive.
        }
        // For the full-year preview only, estimate the next assessment using
        // the same 2026 reference rates (not verified next-year law).
        put(m,"E860",base);put(m,"E870",tax);
        if(tax.compareTo(new BigDecimal("400"))>0)
            put(m,"E880",tax.divide(new BigDecimal("12"),2,RoundingMode.HALF_UP));
        else put(m,"E890",tax.divide(new BigDecimal("4"),2,RoundingMode.HALF_UP));
        return m;
    }

    private static void put(Map<String,String> m,String code,BigDecimal value){
        m.put(code,value.setScale(2,RoundingMode.HALF_UP).toPlainString());
    }

    static byte[] generate(Review review,Issuer issuer) {
        if(!available(review))throw new IllegalArgumentException("Preview inputs incomplete");
        var v=review.inputs();
        var values=amounts(v);
        var annex=v.disclosure();
        boolean included=annex!=null&&annex.choice()==AnnualDisclosure.Choice.DECLARED
            &&AnnualDisclosure.complete(annex);
        if(included&&annex.entries().stream().anyMatch(x->x.name().codePointCount(0,x.name().length())>93))
            throw new IllegalArgumentException("Annex 16 name exceeds v11 limit");
        try {
            var bytes=new ByteArrayOutputStream();
            var out=XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(bytes,"UTF-8");
            try {
                out.writeStartDocument("UTF-8","1.0");
                out.writeComment("MyBiz: unsigned XML for import validation only. Not a verified tax return. 2026 v11 reference.");
                out.writeStartElement("","Envelope",NS);out.writeDefaultNamespace(NS);
                out.writeNamespace("edp",EDP);out.writeNamespace("xsi",XSI);
                edp(out,"Header");edp(out,"taxpayer");
                String taxNumber=issuer.taxNumber()==null?"":issuer.taxNumber().strip().toUpperCase(java.util.Locale.ROOT).replaceFirst("^SI\\s*","");
                if(taxNumber.matches("[1-9][0-9]{7}"))edpValue(out,"taxNumber",taxNumber);
                edpValue(out,"taxpayerType","SP");
                optionalEdp(out,"name",issuer.name());optionalEdp(out,"address1",issuer.address());
                optionalEdp(out,"city",issuer.city());
                if(issuer.postalCode()!=null&&issuer.postalCode().length()<=12)optionalEdp(out,"postNumber",issuer.postalCode());
                optionalEdp(out,"maticnaStevilka",issuer.registrationNumber());
                out.writeEndElement();out.writeEndElement();edp(out,"Signatures");out.writeEndElement();
                start(out,"body");edp(out,"bodyContent");out.writeEndElement();start(out,"DDD_DDD");
                element(out,"PeriodStart",v.periodStart()+"T00:00:00");element(out,"PeriodEnd",v.periodEnd()+"T00:00:00");
                element(out,"VrstaOdhodkov","Normirani");start(out,"TaxSubjectExt");
                element(out,"NosilecKmtDej","false");element(out,"Resident","true");out.writeEndElement();
                element(out,"AccountingType","Records");
                element(out,"SocialSecurityType1","false");element(out,"SocialSecurityType1Amount",null);
                element(out,"SocialSecurityType2","true");element(out,"SocialSecurityType3","false");element(out,"SocialSecurityType3Amount",null);
                falseFields(out,"SocialSecurityType4 BenefitType1 BenefitType2 BenefitType4 BenefitType3");
                start(out,"AssessmentOfTaxStatus");element(out,"IsAssessmentOfTaxRegular","true");
                falseFields(out,"IsRegularTermination IsExtraordinaryTermination IsStatusChange IsCompanyTransfer IsDebtEnforcement IsAfterTermination");
                out.writeEndElement();element(out,"NormRate",null);start(out,"MannerChange");
                falseFields(out,"IsNormNextYear IsNotNormNextYear IsPavsalKD");out.writeEndElement();
                falseFields(out,"EnclosedAttAjpes StatementSendToAjpes EnclosedAtt01d");element(out,"EnclosedAtt01n","true");
                start(out,"Att01n");for(String code:PART_VI)element(out,code,values.get(code));out.writeEndElement();
                for(String code:"03 04 05 06 07a 08a 08a1 08b 09 10 11 12 13 13a 14a 14b 15".split(" "))element(out,"EnclosedAtt"+code,"false");
                // Omit unknown Annex 16 finding rather than asserting none.
                if(annex!=null&&AnnualDisclosure.complete(annex)){
                    element(out,"EnclosedAtt16",Boolean.toString(included));
                    if(included){
                        start(out,"Att16");start(out,"Table");
                        for(var row:annex.entries()){
                            start(out,"RowData");element(out,"RelatedPersonName",row.name());element(out,"TaxNo",row.taxId());
                            element(out,"RelationType",row.kind().name());element(out,"E10",row.amount());out.writeEndElement();
                        }
                        out.writeEndElement();var totals=AnnualDisclosure.totals(annex);
                        element(out,"E10RelationTypeASum",totals.a());element(out,"E10RelationTypeBSum",totals.b());
                        element(out,"E10RelationTypeCSum",totals.c());element(out,"E10Sum",totals.total());out.writeEndElement();
                    }
                }
                falseFields(out,"EnclosedAttZSRR1 EnclosedAttZSRR2 EnclosedAttZDavP4");
                element(out,"ProgramSignature","MyBiz PREVIEW v11 - NOT FOR FILING");
                out.writeEndElement();out.writeEndElement();out.writeEndElement();out.writeEndDocument();out.flush();
            } finally {out.close();}
            byte[] data=bytes.toByteArray();
            // The unsigned preview is still validated against the exact published schema.
            var validator=SchemaHolder.SCHEMA.newValidator();
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            validator.validate(new StreamSource(new ByteArrayInputStream(data)));
            return data;
        }catch(Exception e){throw new IllegalArgumentException("Preview could not be represented in pinned v11 schema",e);}
    }

    private static void start(XMLStreamWriter w,String n)throws Exception{w.writeStartElement("",n,NS);}
    private static void edp(XMLStreamWriter w,String n)throws Exception{w.writeStartElement("edp",n,EDP);}
    private static void edpValue(XMLStreamWriter w,String n,String v)throws Exception{edp(w,n);w.writeCharacters(v);w.writeEndElement();}
    private static void optionalEdp(XMLStreamWriter w,String n,String v)throws Exception{if(v!=null&&!v.isBlank())edpValue(w,n,v);}
    private static void element(XMLStreamWriter w,String n,String v)throws Exception{
        start(w,n);if(v==null)w.writeAttribute("xsi",XSI,"nil","true");else w.writeCharacters(v);w.writeEndElement();
    }
    private static void falseFields(XMLStreamWriter w,String names)throws Exception{for(String n:names.split(" "))element(w,n,"false");}

    private static final class SchemaHolder {
        static final Schema SCHEMA=loadSchema();
    }
    private static Schema loadSchema(){
        try{
            byte[] root=readSchema("DDD_DDD_11.xsd",340980,"12537c2680c7c3d8232fd07be01ffb91eeeb6331a31d29d6b2b9b93556718458");
            byte[] common=readSchema("EDP-Common-1.xsd",21718,"51134b944aefb468e697c3ce61f3fa10bdf6ba4adc64bd9c29cb0fdf457f4ffd");
            var factory=SchemaFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            var impl=(DOMImplementationLS)DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().getDOMImplementation().getFeature("LS","3.0");
            factory.setResourceResolver((type,namespace,publicId,systemId,baseUri)->{
                if(!EDP.equals(namespace)||!"EDP-Common-1.xsd".equals(systemId)||publicId!=null)throw new IllegalArgumentException("Unpinned schema dependency");
                var input=impl.createLSInput();input.setByteStream(new ByteArrayInputStream(common));input.setSystemId(EDP);return input;
            });
            var source=new StreamSource(new ByteArrayInputStream(root));source.setSystemId(NS);
            return factory.newSchema(source);
        }catch(Exception e){throw new IllegalStateException("Pinned preview schema unavailable",e);}
    }
    private static byte[] readSchema(String name,int size,String hash)throws Exception{
        try(var raw=AnnualXmlPreview.class.getResourceAsStream("/tax/ddd-v11/"+name+".gz.b64")){
            if(raw==null)throw new IllegalStateException("Missing pinned schema");
            try(var gzip=new GZIPInputStream(Base64.getMimeDecoder().wrap(raw))){
                byte[] data=gzip.readNBytes(size+1);
                if(data.length!=size||!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(hash))
                    throw new IllegalStateException("Unexpected schema bytes");
                return data;
            }
        }
    }
}
