package si.mybiz.catalog;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class CatalogCsv {
    static final int MAX_BYTES=512*1024, MAX_ROWS=500;
    static final List<String> LEGACY_HEADER=List.of("code","name","description","category","unit","price_eur","discount_pct","active");
    static final List<String> HEADER=List.of("code","name","description","category","unit","price_eur","discount_pct","active","vat_rate_code");
    private CatalogCsv() {}

    static List<List<String>> parse(byte[] bytes) {
        String text;
        try {text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException e){throw new Invalid(1,"UTF8");}
        int i=text.startsWith("\ufeff")?1:0;
        var rows=new ArrayList<List<String>>();
        while(i<text.length()){
            int number=rows.size()+1;
            if(number>MAX_ROWS+1)throw new Invalid(number,"LIMIT");
            var row=new ArrayList<String>(HEADER.size());
            boolean nextCell=true;
            while(nextCell){
                if(row.size()==HEADER.size())throw new Invalid(number,"COLUMNS");
                StringBuilder cell=new StringBuilder();
                boolean quoted=i<text.length()&&text.charAt(i)=='"';
                if(quoted){
                    i++;
                    boolean closed=false;
                    while(i<text.length()){
                        char c=text.charAt(i++);
                        if(c!='"'){cell.append(c);continue;}
                        if(i<text.length()&&text.charAt(i)=='"'){cell.append('"');i++;continue;}
                        closed=true;break;
                    }
                    if(!closed)throw new Invalid(number,"QUOTING");
                }else{
                    while(i<text.length()&&",\r\n".indexOf(text.charAt(i))<0){
                        char c=text.charAt(i++);
                        if(c=='"')throw new Invalid(number,"QUOTING");
                        cell.append(c);
                    }
                }
                row.add(cell.toString());
                nextCell=i<text.length()&&text.charAt(i)==',';
                if(nextCell){i++;continue;}
                if(i==text.length())continue;
                if(text.charAt(i)=='\r')i++;
                if(i==text.length()||text.charAt(i)!='\n')throw new Invalid(number,"QUOTING");
                i++;
            }
            if(number==1 ? row.size()!=HEADER.size()&&row.size()!=LEGACY_HEADER.size() : row.size()!=rows.getFirst().size())
                throw new Invalid(number,"COLUMNS");
            rows.add(List.copyOf(row));
        }
        if(rows.isEmpty()||!HEADER.equals(rows.getFirst())&&!LEGACY_HEADER.equals(rows.getFirst()))throw new Invalid(1,"HEADER");
        return rows.subList(1,rows.size());
    }

    static void append(StringBuilder out,List<String> fields,boolean escapeText) {
        for(int i=0;i<fields.size();i++){
            if(i>0)out.append(',');
            var field=fields.get(i);
            if(escapeText&&i<5&&needsLiteralPrefix(field))field="'"+field;
            out.append('"').append(field.replace("\"","\"\"")).append('"');
        }
        out.append("\r\n");
    }

    static String interpretText(String value) {
        return value.startsWith("'")&&needsLiteralPrefix(value.substring(1))?value.substring(1):value;
    }

    private static boolean needsLiteralPrefix(String value) {
        if(value.startsWith("'"))return true;
        for(int i=0;i<value.length();){
            int c=value.codePointAt(i);
            if(c=='\t'||c=='\r'||c=='\n')return true;
            if(!Character.isWhitespace(c)&&!Character.isSpaceChar(c)&&Character.getType(c)!=Character.FORMAT)
                return "=-+@＝－＋＠".indexOf(c)>=0;
            i+=Character.charCount(c);
        }
        return false;
    }

    static final class Invalid extends RuntimeException {
        final int row;
        final String code;
        Invalid(int row,String code){this.row=row;this.code=code;}
    }
}
