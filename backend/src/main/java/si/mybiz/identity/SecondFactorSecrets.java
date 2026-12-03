package si.mybiz.identity;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class SecondFactorSecrets {
    private final SecureRandom rng=new SecureRandom();
    private final SecretKeySpec key;

    SecondFactorSecrets(@Value("${MYBIZ_TOTP_KEY:}") String configured) {
        if(configured.isBlank()){this.key=null;return;}
        byte[] parsed;
        try{parsed=Base64.getDecoder().decode(configured.strip());}
        catch(IllegalArgumentException ex){throw new IllegalStateException("MYBIZ_TOTP_KEY must be a Base64-encoded 32-byte key");}
        if(parsed.length!=32)throw new IllegalStateException("MYBIZ_TOTP_KEY must be a Base64-encoded 32-byte key");
        this.key=new SecretKeySpec(parsed,"AES");
        Arrays.fill(parsed,(byte)0);
    }

    boolean available(){return key!=null;}

    byte[] random(int size){byte[] bytes=new byte[size];rng.nextBytes(bytes);return bytes;}

    String seal(UUID user,byte[] secret){
        byte[] nonce=random(12);
        byte[] ciphertext=crypt(Cipher.ENCRYPT_MODE,user,nonce,secret);
        return "v1."+Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)+"."+
            Base64.getUrlEncoder().withoutPadding().encodeToString(ciphertext);
    }

    byte[] open(UUID user,String sealed){
        try{
            var fields=sealed.split("\\.");
            if(fields.length!=3||!fields[0].equals("v1"))throw new IllegalStateException("Stored second factor is unreadable");
            var decoder=Base64.getUrlDecoder();
            return crypt(Cipher.DECRYPT_MODE,user,decoder.decode(fields[1]),decoder.decode(fields[2]));
        }catch(IllegalArgumentException malformed){throw new IllegalStateException("Stored second factor is unreadable");}
    }

    private byte[] crypt(int mode,UUID user,byte[] nonce,byte[] input){
        if(key==null)throw new IllegalStateException("Second-factor encryption key is unavailable");
        try{
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,key,new GCMParameterSpec(128,nonce));
            cipher.updateAAD(("mybiz-totp-v1:"+user).getBytes(StandardCharsets.US_ASCII));
            return cipher.doFinal(input);
        }catch(GeneralSecurityException unavailable){throw new IllegalStateException("Stored second factor is unreadable");}
    }

    static String digest(String compact){
        try{
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(compact.getBytes(StandardCharsets.US_ASCII)));
        }catch(GeneralSecurityException unexpected){throw new IllegalStateException(unexpected);}
    }
}
