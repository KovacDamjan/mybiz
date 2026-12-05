package si.mybiz.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** One formula-free SpreadsheetML sheet with exact decimal and literal text cells. */
final class SpreadsheetWorkbook {
    static final String SHEET="http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String OFFICE="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE="http://schemas.openxmlformats.org/package/2006/relationships";
    // Excel promises only 15 digits. Preserve extreme values as literal text instead
    // of presenting rounded cents. Never round or cast through double.
    private static final BigDecimal MAX_NUMERIC_CENTS=new BigDecimal("999999999999999");
    private static final Pattern SPREADSHEET_ESCAPE=Pattern.compile("_(x[0-9A-Fa-f]{4}_)");
    private SpreadsheetWorkbook() {}

    static byte[] write(String name,String sheet) {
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
                "<bookViews><workbookView/></bookViews><sheets><sheet name=\""+xml(name)+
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
            part(zip,"xl/worksheets/sheet1.xml",sheet);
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

    static void amount(StringBuilder out,String cell,String value,boolean total,boolean sl) {
        if(!value.matches("-?[0-9]+[.][0-9]{2}"))throw new IllegalArgumentException("Expected exact EUR cents");
        if(new BigDecimal(value).movePointRight(2).abs().compareTo(MAX_NUMERIC_CENTS)>0){
            text(out,cell,sl?value.replace('.',','):value,total?1:0);
            return;
        }
        start(out,cell,total?3:2,"n");
        out.append("<v>").append(value).append("</v></c>");
    }
    static void text(StringBuilder out,String cell,String value,int style) {
        start(out,cell,style,"inlineStr");
        out.append(value.equals(value.strip()) ? "<is><t>" : "<is><t xml:space=\"preserve\">")
            .append(xml(value)).append("</t></is></c>");
    }

    private static String xml(String value) {
        // Preserve spreadsheet escape-like strings literally; never construct a formula element.
        String literal=SPREADSHEET_ESCAPE.matcher(value).replaceAll("_x005F_$1");
        var out=new StringBuilder(literal.length());
        literal.codePoints().forEach(c -> {
            switch(c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\r' -> out.append("&#13;");
                default -> out.appendCodePoint((c>=32 && c<=0xD7FF || c>=0xE000 && c<=0xFFFD ||
                    c>=0x10000 || c=='\t' || c=='\n')?c:0xFFFD);
            }
        });
        return out.toString();
    }

    private static void start(StringBuilder out,String cell,int style,String type) {
        out.append("<c r=\"").append(cell).append("\" s=\"").append(style).append("\" t=\"").append(type).append("\">");
    }
}
