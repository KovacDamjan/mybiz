package si.mybiz.identity;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TotpSetupQrTest {
    @Test void pngDecodesToMyBizTotpWithTheSameKeyAsManualSetup() throws Exception {
        String key = TotpEngine.base32(new byte[20]);
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder()
                .decode(TotpSetupQr.pngBase64("owner@example.invalid", key))));
        int w = image.getWidth(), h = image.getHeight();
        var source = new RGBLuminanceSource(w, h, image.getRGB(0, 0, w, h, null, 0, w));
        URI scanned = URI.create(new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText());
        assertEquals("otpauth", scanned.getScheme());
        assertEquals("totp", scanned.getHost());
        assertEquals("/MyBiz:owner%40example.invalid", scanned.getRawPath());
        assertEquals("secret=" + key + "&issuer=MyBiz&algorithm=SHA1&digits=6&period=30", scanned.getRawQuery());
    }
}
