package si.mybiz.identity;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TotpEngineTest {
    private static final byte[] KEY="12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test void matchesRfc6238Sha1Vectors() {
        long[] times={59,1111111109,1111111111,1234567890,2000000000,20000000000L};
        String[] vectors={"94287082","07081804","14050471","89005924","69279037","65353130"};
        for(int i=0;i<times.length;i++)assertEquals(vectors[i],TotpEngine.code(KEY,times[i]/30,8));
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",TotpEngine.base32(KEY));
    }

    @Test void rejectsOldOrReusedSteps(){
        long now=1500;
        var current=TotpEngine.code(KEY,now,6);
        assertEquals(now,TotpEngine.acceptedStep(KEY,current,now,now-1));
        assertNull(TotpEngine.acceptedStep(KEY,current,now,now));
        assertNull(TotpEngine.acceptedStep(KEY,TotpEngine.code(KEY,now-2,6),now,0));
        assertNull(TotpEngine.acceptedStep(KEY,"12345678",now,0));
    }

    @Test void encryptedConfigurationIsBoundToUserAndKey(){
        var secretStore=new SecondFactorSecrets(Base64.getEncoder().encodeToString(new byte[32]));
        var id=UUID.randomUUID();
        String ciphertext=secretStore.seal(id,KEY);
        assertArrayEquals(KEY,secretStore.open(id,ciphertext));
        assertNotEquals(ciphertext,secretStore.seal(id,KEY));
        assertThrows(IllegalStateException.class,()->secretStore.open(UUID.randomUUID(),ciphertext));
        var unavailable=new SecondFactorSecrets("");
        assertFalse(unavailable.available());
        assertThrows(IllegalStateException.class,()->unavailable.open(id,ciphertext));
    }
}
