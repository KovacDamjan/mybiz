package si.mybiz.identity;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class TotpEngine {
    private static final String BASE32="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    static String base32(byte[] bytes) {
        var result=new StringBuilder();
        int buffer=0,bits=0;
        for(byte value:bytes){
            buffer=(buffer<<8)|Byte.toUnsignedInt(value);
            bits+=8;
            while(bits>=5)result.append(BASE32.charAt((buffer>>(bits-=5))&31));
        }
        if(bits>0)result.append(BASE32.charAt((buffer<<(5-bits))&31));
        return result.toString();
    }

    static String code(byte[] secret,long step,int digits) {
        try {
            var mac=Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret,"HmacSHA1"));
            byte[] result=mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset=result[result.length-1]&15;
            int value=ByteBuffer.wrap(result,offset,4).getInt()&Integer.MAX_VALUE;
            return String.format(Locale.ROOT,"%0"+digits+"d",value%(digits==8?100_000_000:1_000_000));
        }catch(GeneralSecurityException unexpected){throw new IllegalStateException(unexpected);}
    }

    static Long acceptedStep(byte[] secret,String input,long current,long last) {
        if(input==null||!input.matches("[0-9]{6}"))return null;
        byte[] provided=input.getBytes(StandardCharsets.US_ASCII);
        Long match=null;
        for(long candidate=Math.max(0,current-1);candidate<=current+1;candidate++){
            boolean equal=MessageDigest.isEqual(provided,code(secret,candidate,6).getBytes(StandardCharsets.US_ASCII));
            if(equal&&candidate>last)match=candidate;
        }
        return match;
    }
}
