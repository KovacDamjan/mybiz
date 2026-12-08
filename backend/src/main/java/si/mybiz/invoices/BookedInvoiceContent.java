package si.mybiz.invoices;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import tools.jackson.databind.JsonNode;

/** Only validate the narrow domestic booked ledger snapshot, never a draft or current profile. */
final class BookedInvoiceContent {
    private static final BigDecimal MAX_PERCENT=BigDecimal.valueOf(100);
    private BookedInvoiceContent() {}

    static BigDecimal verifiedSubtotal(JsonNode data,InvoicePdfRenderer.BookedData booked) {
        return verifiedSubtotal(data,booked.issuedOn());
    }

    static BigDecimal verifiedSubtotal(JsonNode data,LocalDate issueDate) {
        try {
            var service=LocalDate.parse(text(data,"serviceDate"));
            var rawStart=data.path("serviceStartDate");
            if(!rawStart.isMissingNode()&&!rawStart.isNull()&&!rawStart.isTextual())throw invalid();
            var start=rawStart.isMissingNode()||rawStart.isNull()?service:LocalDate.parse(rawStart.asText());
            var due=LocalDate.parse(text(data,"dueDate"));
            if(start.getYear()<1900||start.isAfter(service)||service.getYear()<1900||service.isAfter(issueDate)||
                due.getYear()>9999||due.isBefore(issueDate))throw invalid();
        } catch(DateTimeParseException e){throw invalid();}
        var seller=data.path("seller");
        party(seller);
        party(data.path("buyer"));
        if(!text(seller,"taxNumber").strip().matches("[1-9][0-9]{7}")||!validIban(normalizedIban(text(seller,"iban"))))throw invalid();

        BigDecimal subtotal=new BigDecimal("0.00");
        var grossLines=new java.util.ArrayList<GrossVatAmounts.Line>();
        boolean inclusive=data.path("pricesIncludeVat").asBoolean(false);
        boolean exempt="SI_SMALL_BUSINESS_EXEMPT".equals(data.path("vatStatus").asText());
        for(var item:data.path("lines")) {
            if(text(item,"description").isBlank()||text(item,"unit").isBlank())throw invalid();
            var qty=number(item,"quantity",8,4);
            var price=number(item,"price",12,4);
            var discount=percent(item,"discount");
            var line=number(item,"amount",22,2);
            if(qty.signum()<=0||InvoiceAmounts.line(qty,price,discount).compareTo(line)!=0)throw invalid();
            subtotal=subtotal.add(line);
            if(inclusive){
                var code=InvoiceVatRates.Code.valueOf(text(item,"vatRateCode"));
                if(exempt!=(code==InvoiceVatRates.Code.SMALL_BUSINESS_EXEMPT))throw invalid();
                grossLines.add(new GrossVatAmounts.Line(code,line));
            }
        }
        var total=number(data,"total",22,2);
        var documentDiscount=percent(data,"documentDiscount");
        var net=InvoiceAmounts.discounted(subtotal,documentDiscount);
        if(total.signum()<=0)throw invalid();
        if(inclusive) {
            if(!(exempt||"SI_DOMESTIC_SERVICE_GROSS".equals(data.path("vatStatus").asText()))
                ||!"SI".equals(text(data.path("buyer"),"country"))
                ||!exempt&&!("SI"+text(seller,"taxNumber").strip()).equals(text(data,"sellerVatNumber"))
                ||net.compareTo(total)!=0)throw invalid();
            var breakdown=data.path("vatBreakdown");
            var calculated=GrossVatAmounts.split(grossLines,documentDiscount);
            if(!breakdown.isArray()||breakdown.size()!=calculated.size())throw invalid();
            var vatSum=BigDecimal.ZERO;
            var netSum=BigDecimal.ZERO;
            for(int i=0;i<calculated.size();i++){
                var expected=calculated.get(i);
                var actual=breakdown.path(i);
                if(!expected.code().name().equals(text(actual,"code"))
                    ||expected.net().compareTo(number(actual,"net",22,2))!=0
                    ||expected.gross().compareTo(number(actual,"gross",22,2))!=0
                    ||expected.vat().compareTo(number(actual,"vat",22,2))!=0
                    ||(expected.rate()==null?!actual.path("rate").isNull():expected.rate().compareTo(number(actual,"rate",3,2))!=0))
                    throw invalid();
                vatSum=vatSum.add(expected.vat());netSum=netSum.add(expected.net());
            }
            if(netSum.compareTo(number(data,"netTotal",22,2))!=0||vatSum.compareTo(number(data,"vatAmount",22,2))!=0
                ||netSum.add(vatSum).compareTo(total)!=0)throw invalid();
        } else if("SI_STANDARD_SERVICE_NET".equals(data.path("vatStatus").asText())) {
            if(!"SI".equals(text(data.path("buyer"),"country"))||
                !("SI"+text(seller,"taxNumber").strip()).equals(text(data,"sellerVatNumber")))throw invalid();
            var vat=DomesticStandardVat.fromDiscountedNet(net);
            if(vat.ratePercent().compareTo(number(data,"vatRate",3,2))!=0
                ||vat.net().compareTo(number(data,"netTotal",22,2))!=0
                ||vat.vat().compareTo(number(data,"vatAmount",22,2))!=0
                ||vat.gross().compareTo(total)!=0)throw invalid();
        } else if(net.compareTo(total)!=0)throw invalid();
        return subtotal;
    }

    private static void party(JsonNode p) {
        if(text(p,"name").isBlank()||text(p,"address").isBlank()||text(p,"city").isBlank()
            ||!text(p,"postalCode").strip().matches("[1-9][0-9]{3}"))throw invalid();
    }

    private static String text(JsonNode n,String key) {
        var node=n.path(key);
        if(!node.isTextual())throw invalid();
        return node.asText();
    }

    private static BigDecimal percent(JsonNode n,String key) {
        var result=number(n,key,3,2);
        if(result.compareTo(MAX_PERCENT)>0)throw invalid();
        return result;
    }

    private static BigDecimal number(JsonNode n,String key,int digits,int scale) {
        var s=text(n,key);
        if(s.length()>digits+scale+1||!s.matches("[0-9]{1,"+digits+"}([.][0-9]{1,"+scale+"})?"))throw invalid();
        return new BigDecimal(s);
    }

    static String normalizedIban(String iban) {
        return iban.replace(" ","").toUpperCase(java.util.Locale.ROOT);
    }

    private static boolean validIban(String iban) {
        if(!iban.matches("SI[0-9]{17}"))return false;
        int remainder=0;
        for(char ch:(iban.substring(4)+"2818"+iban.substring(2,4)).toCharArray())
            remainder=(remainder*10+(ch-'0'))%97;
        return remainder==1;
    }

    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Booked domestic invoice content is incomplete or inconsistent");
    }
}
