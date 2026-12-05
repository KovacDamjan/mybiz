package si.mybiz.reports;

import java.util.List;
import static si.mybiz.reports.SpreadsheetWorkbook.*;

/** Internal register, excluding private notes, attachment contents and internal IDs. */
public final class ExpenseWorkbook {
    private ExpenseWorkbook() {}

    public record Row(String date,String due,String supplier,String number,String category,String description,String amount) {}

    public static byte[] write(List<Row> rows,boolean sl,boolean archived) {
        var out=new StringBuilder("<worksheet xmlns=\""+SHEET+
            "\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"3\" topLeftCell=\"A4\" activePane=\"bottomLeft\" state=\"frozen\"/>"+
            "<selection pane=\"bottomLeft\" activeCell=\"A4\" sqref=\"A4\"/></sheetView></sheetViews>"+
            "<cols><col min=\"1\" max=\"2\" width=\"16\" customWidth=\"1\"/>"+
            "<col min=\"3\" max=\"5\" width=\"25\" customWidth=\"1\"/>"+
            "<col min=\"6\" max=\"6\" width=\"38\" customWidth=\"1\"/>"+
            "<col min=\"7\" max=\"7\" width=\"22\" customWidth=\"1\"/></cols><sheetData>");
        out.append("<row r=\"1\">");
        text(out,"A1",sl ? (archived?"Arhiv stroškov":"Aktivni stroški") : (archived?"Archived expenses":"Active expenses"),1);
        out.append("</row><row r=\"2\">");
        text(out,"A2",sl?"Interna evidenca. Zneski niso dokazilo o plačilu ali davčni obračun."
            :"Internal register. Amounts are not proof of payment or a tax return.",0);
        out.append("</row><row r=\"3\">");
        String[] labels=sl?new String[]{"Datum dokumenta","Rok plačila","Dobavitelj","Številka dokumenta","Kategorija","Opis","Bruto znesek EUR"}:
            new String[]{"Document date","Due date","Supplier","Document number","Category","Description","Gross amount EUR"};
        for(int i=0;i<labels.length;i++) text(out,(char)('A'+i)+"3",labels[i],1);
        out.append("</row>");
        int row=4;
        for(var item:rows) {
            out.append("<row r=\"").append(row).append("\">");
            text(out,"A"+row,item.date(),0);
            if(item.due()!=null) text(out,"B"+row,item.due(),0);
            text(out,"C"+row,item.supplier(),0);
            text(out,"D"+row,item.number(),0);
            text(out,"E"+row,item.category(),0);
            text(out,"F"+row,item.description(),0);
            amount(out,"G"+row,item.amount(),false,sl);
            out.append("</row>");
            row++;
        }
        out.append("</sheetData>");
        if(!rows.isEmpty()) out.append("<autoFilter ref=\"A3:G").append(row-1).append("\"/>");
        return SpreadsheetWorkbook.write(sl?"Stroški":"Expenses",out.append("</worksheet>").toString());
    }
}
