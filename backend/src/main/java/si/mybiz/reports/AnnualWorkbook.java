package si.mybiz.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Fixed, formula-free SpreadsheetML export of the already reconciled overview. */
final class AnnualWorkbook {
    private static final String SHEET="http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String OFFICE="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE="http://schemas.openxmlformats.org/package/2006/relationships";
    // Excel promises only 15 digits. Preserve extreme values as literal text instead
    // of presenting rounded cents. Never round or cast through double.
    private static final BigDecimal MAX_NUMERIC_CENTS=new BigDecimal("999999999999999");
    private AnnualWorkbook() {}

    static byte[] write(AnnualReportController.AnnualReport report,boolean sl) {
        try(var bytes=new ByteArrayOutputStream(); var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)){
            part(zip,"[Content_Types].xml","""
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                </Types>
                """);
            part(zip,"_rels/.rels","<Relationships xmlns=\""+PACKAGE+"\">"+
                relationship("rId1","officeDocument","xl/workbook.xml")+"</Relationships>");
            part(zip,"xl/_rels/workbook.xml.rels","<Relationships xmlns=\""+PACKAGE+"\">"+
                relationship("rId1","worksheet","worksheets/sheet1.xml")+
                relationship("rId2","styles","styles.xml")+"</Relationships>");
            part(zip,"xl/workbook.xml","<workbook xmlns=\""+SHEET+"\" xmlns:r=\""+OFFICE+"\">"+
                "<bookViews><workbookView/></bookViews><sheets><sheet name=\""+(sl?"Letni pregled":"Annual overview")+
                "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            part(zip,"xl/styles.xml","""
                <styleSheet xmlns="%s">
                  <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>
                  <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
                  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                  <cellXfs count="4">
                    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
                    <xf numFmtId="4" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
                    <xf numFmtId="4" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1" applyNumberFormat="1"/>
                  </cellXfs>
                  <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                </styleSheet>
                """.formatted(SHEET));
            part(zip,"xl/worksheets/sheet1.xml",sheet(report,sl));
            zip.finish();
            return bytes.toByteArray();
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }

    private static void part(ZipOutputStream zip,String path,String body) throws IOException {
        var entry=new ZipEntry(path);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+body).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
    private static String relationship(String id,String type,String target) {
        return "<Relationship Id=\""+id+"\" Type=\""+OFFICE+"/"+type+"\" Target=\""+target+"\"/>";
    }

    private static String sheet(AnnualReportController.AnnualReport report,boolean sl) {
        var out=new StringBuilder("<worksheet xmlns=\""+SHEET+
            "\"><dimension ref=\"A1:D17\"/><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"+
            "<selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/></sheetView></sheetViews>"+
            "<cols><col min=\"1\" max=\"1\" width=\"16\" customWidth=\"1\"/><col min=\"2\" max=\"4\" width=\"28\" customWidth=\"1\"/></cols><sheetData>");
        out.append("<row r=\"1\">");
        text(out,"A1",sl?"Obdobje":"Period",1);
        text(out,"B1",sl?"Izdani računi EUR":"Booked invoices EUR",1);
        text(out,"C1",sl?"Prejeta plačila EUR":"Payments received EUR",1);
        text(out,"D1",sl?"Evidentirani stroški EUR":"Recorded expenses EUR",1);
        out.append("</row>");
        int row=2;
        for(var month:report.months()) {
            values(out,row++,String.format(Locale.ROOT,"%04d-%02d",report.year(),month.month()),month.amounts(),false,sl);
        }
        values(out,row,sl?"Skupaj":"Total",report.totals(),true,sl);
        out.append("<row r=\"16\">");
        text(out,"A16",sl?"Interni poslovni pregled. Ni davčni obračun DDD-DDD.":"Internal business overview. Not a DDD-DDD tax return.",0);
        out.append("</row><row r=\"17\">");
        text(out,"A17",sl?"Zelo veliki zneski so zapisani kot besedilo, da se ohranijo centi.":"Very large amounts use text to preserve exact cents.",0);
        return out.append("</row></sheetData></worksheet>").toString();
    }

    private static void values(StringBuilder out,int row,String label,AnnualReportController.Totals amounts,boolean total,boolean sl) {
        out.append("<row r=\"").append(row).append("\">");
        text(out,"A"+row,label,total?1:0);
        amount(out,"B"+row,amounts.invoiced(),total,sl);
        amount(out,"C"+row,amounts.received(),total,sl);
        amount(out,"D"+row,amounts.recordedExpenses(),total,sl);
        out.append("</row>");
    }
    private static void amount(StringBuilder out,String cell,String value,boolean total,boolean sl) {
        if(!value.matches("-?[0-9]+[.][0-9]{2}"))throw new IllegalArgumentException("Expected exact EUR cents");
        if(new BigDecimal(value).movePointRight(2).abs().compareTo(MAX_NUMERIC_CENTS)>0){
            text(out,cell,sl?value.replace('.',','):value,total?1:0);
            return;
        }
        start(out,cell,total?3:2,"n");
        out.append("<v>").append(value).append("</v></c>");
    }
    private static void text(StringBuilder out,String cell,String value,int style) {
        start(out,cell,style,"inlineStr");
        out.append("<is><t>").append(value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")).append("</t></is></c>");
    }
    private static void start(StringBuilder out,String cell,int style,String type) {
        out.append("<c r=\"").append(cell).append("\" s=\"").append(style).append("\" t=\"").append(type).append("\">");
    }
}
