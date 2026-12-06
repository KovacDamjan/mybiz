package si.mybiz.tax;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;

/**
 * Isolated v11 wire component for the synthetic Part VI rehearsal. It does not
 * determine tax, a supported filing period, or the spelling of an inactive
 * settlement field in a real filing. No application route calls it.
 */
final class DddV11PartViFragment {
    private static final String NS="http://edavki.durs.si/Documents/Schemas/DDD_DDD_11.xsd";
    private static final String XSI="http://www.w3.org/2001/XMLSchema-instance";
    private static final String[] ORDER=("""
        E10 E20 E30 E40 E50 E60 E70 E75 E80 E83 E90 E100 E110 E115 E125 E127
        E128 E130 E140 E150 E430 E500 E510 E520 E530 E560 E570 E580 E583 E590
        E600 E610 E626 E630 E640 E650 E763 E765 E767 E770 E780 E790 E800 E810
        E820 E830 E840 E850 E860 E870 E880 E890
        """).strip().split("\\s+");
    private static final Set<String> REVIEWED=Set.of("E10","E30","E90","E830");
    private static final Set<String> CALCULATED=Set.of("E10","E30","E90","E130","E500","E510","E630","E763","E780","E830");
    private static final Pattern CENTS=Pattern.compile("(?:0|[1-9][0-9]{0,21})[.][0-9]{2}");

    private DddV11PartViFragment() {}

    static byte[] writeRehearsal(Map<String,String> amounts) {
        // Snapshot the input so validation concerns the exact values serialized.
        var values=amounts==null?Map.<String,String>of():new java.util.HashMap<>(amounts);
        if(!(REVIEWED.equals(values.keySet())||CALCULATED.equals(values.keySet()))||
            values.values().stream().anyMatch(x->x==null||!CENTS.matcher(x).matches()))
            throw new IllegalArgumentException("Expected one exact set of checked rehearsal fields in canonical cents");
        try {
            var bytes=new ByteArrayOutputStream();
            var out=XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(bytes,StandardCharsets.UTF_8.name());
            try {
                out.writeStartElement("","Att01n",NS);
                out.writeDefaultNamespace(NS);
                out.writeNamespace("xsi",XSI);
                for(String code:ORDER) {
                    out.writeStartElement("",code,NS);
                    if(values.containsKey(code))out.writeCharacters(values.get(code));
                    else out.writeAttribute("xsi",XSI,"nil","true");
                    out.writeEndElement();
                }
                out.writeEndElement();
                out.flush();
            } finally {out.close();}
            return bytes.toByteArray();
        } catch(XMLStreamException e) {
            throw new IllegalStateException("Could not serialize Part VI rehearsal fragment",e);
        }
    }
}
