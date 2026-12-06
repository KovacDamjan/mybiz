package si.mybiz.tax;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Optional;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import si.mybiz.tax.AnnualTaxReviewController.Review;
import si.mybiz.tax.AnnualTaxReviewController.Status;

/**
 * An isolated wire component for the v11 rehearsal. This produces neither a
 * DDD-DDD envelope, filing authorization, taxpayer header nor an export response.
 */
final class DddV11AnnexFragment {
    private static final String NS="http://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd";
    private static final String UTF_8=StandardCharsets.UTF_8.name();

    private DddV11AnnexFragment() {}

    static Optional<byte[]> fromReviewed(Review review) {
        if(review==null||review.year()!=2026||review.revision()<1||review.status()!=Status.INPUTS_REVIEWED||
            review.inputs()==null||!LocalDate.of(2026,1,1).equals(review.inputs().periodStart())||
            !LocalDate.of(2026,12,31).equals(review.inputs().periodEnd()))
            throw new IllegalArgumentException("Expected a complete 2026 review snapshot");
        var input=review.inputs().disclosure();
        // Reject noncanonical revisions; never trim, shorten or round at the wire boundary.
        if(input==null||!input.equals(AnnualDisclosure.normalize(input))||!AnnualDisclosure.complete(input))
            throw new IllegalArgumentException("Expected a saved Annex 16 finding");
        if(input.choice()==AnnualDisclosure.Choice.NONE)return Optional.empty();
        for(var entry:input.entries()){
            var name=entry.name();
            if(name.codePointCount(0,name.length())>93 || name.codePoints().anyMatch(c->
                !(c>=0x20 && c<=0xD7FF || c>=0xE000 && c<=0xFFFD || c>=0x10000 && c<=0x10FFFF)))
                throw new IllegalArgumentException("Annex 16 name cannot be represented without changing it");
        }
        var totals=AnnualDisclosure.totals(input);
        try {
            var bytes=new ByteArrayOutputStream();
            var out=XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(bytes,UTF_8);
            try {
                out.writeStartElement("","Att16",NS);
                out.writeDefaultNamespace(NS);
                out.writeStartElement("","Table",NS);
                for(var entry:input.entries()){
                    out.writeStartElement("","RowData",NS);
                    element(out,"RelatedPersonName",entry.name());
                    element(out,"TaxNo",entry.taxId());
                    element(out,"RelationType",entry.kind().name());
                    element(out,"E10",entry.amount());
                    out.writeEndElement();
                }
                out.writeEndElement();
                element(out,"E10RelationTypeASum",totals.a());
                element(out,"E10RelationTypeBSum",totals.b());
                element(out,"E10RelationTypeCSum",totals.c());
                element(out,"E10Sum",totals.total());
                out.writeEndElement();
                out.flush();
            } finally { out.close(); }
            return Optional.of(bytes.toByteArray());
        } catch(XMLStreamException e) {
            throw new IllegalStateException("Could not serialize Annex 16 fragment",e);
        }
    }

    private static void element(XMLStreamWriter out,String name,String value) throws XMLStreamException {
        out.writeStartElement("",name,NS);
        out.writeCharacters(value);
        out.writeEndElement();
    }
}
