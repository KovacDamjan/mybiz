package si.mybiz.reports;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.IntStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class AnnualWorkbookTest {
    @Test void precisionBoundaryKeepsEveryCentAndNeverWritesAFormula() throws IOException {
        var large=new AnnualReportController.Totals("9999999999999.99","10000000000000.01","-10000000000000.01");
        var ordinary=new AnnualReportController.Totals("0.00","12.34","0.01");
        var months=IntStream.rangeClosed(1,12).mapToObj(m->new AnnualReportController.Month(m,m==1?large:ordinary)).toList();
        var report=new AnnualReportController.AnnualReport(2026,"EUR",large,months);
        for(boolean sl:new boolean[]{true,false}){
            byte[] workbook=AnnualWorkbook.write(report,sl);
            try(var zip=new ZipInputStream(new ByteArrayInputStream(workbook),StandardCharsets.UTF_8)){
                boolean found=false;
                for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                    if(!entry.getName().endsWith("/sheet1.xml"))continue;
                    found=true;
                    var sheet=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                    assertTrue(sheet.contains("<c r=\"B2\" s=\"2\" t=\"n\"><v>9999999999999.99</v>"));
                    String cents=sl?",01":".01";
                    assertTrue(sheet.contains("<c r=\"C2\" s=\"0\" t=\"inlineStr\"><is><t>10000000000000"+cents+"</t>"));
                    assertTrue(sheet.contains("<c r=\"D14\" s=\"1\" t=\"inlineStr\"><is><t>-10000000000000"+cents+"</t>"));
                    assertFalse(sheet.contains("<f>"));
                    break;
                }
                assertTrue(found,"Worksheet missing");
                assertArrayEquals(workbook,AnnualWorkbook.write(report,sl)); // same numbers, same bytes
            }
        }
        var invalid=new AnnualReportController.Totals("=1","0.00","0.00");
        assertThrows(IllegalArgumentException.class,()->AnnualWorkbook.write(
            new AnnualReportController.AnnualReport(2026,"EUR",invalid,months),false));
    }
}
