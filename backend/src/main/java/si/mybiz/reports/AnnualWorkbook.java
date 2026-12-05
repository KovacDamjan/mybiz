package si.mybiz.reports;

import java.util.Locale;
import static si.mybiz.reports.SpreadsheetWorkbook.*;

/** Fixed, formula-free SpreadsheetML export of the already reconciled overview. */
final class AnnualWorkbook {
    private AnnualWorkbook() {}

    static byte[] write(AnnualReportController.AnnualReport report,boolean sl) {
        return SpreadsheetWorkbook.write(sl?"Letni pregled":"Annual overview",sheet(report,sl));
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
}
