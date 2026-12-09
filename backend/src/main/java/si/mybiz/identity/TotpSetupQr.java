package si.mybiz.identity;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.imageio.ImageIO;

final class TotpSetupQr {
    private static final String ISSUER = "MyBiz";
    private static final int SIZE = 240;

    private TotpSetupQr() {}

    static String pngBase64(String username, String secret) {
        String label = URLEncoder.encode(username, StandardCharsets.UTF_8);
        String uri = "otpauth://totp/" + ISSUER + ":" + label + "?secret=" + secret
                + "&issuer=" + ISSUER + "&algorithm=SHA1&digits=6&period=30";
        try {
            var matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, SIZE, SIZE);
            var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0xff000000 : 0xffffffff);
                }
            }
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "png", output)) throw new IllegalStateException("PNG encoding unavailable");
            return Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (WriterException | IOException e) {
            // Deliberately omit the provisioning URI and seed from error output.
            throw new IllegalStateException("Authenticator QR generation failed");
        }
    }
}
