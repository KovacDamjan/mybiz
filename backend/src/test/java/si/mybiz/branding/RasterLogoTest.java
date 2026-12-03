package si.mybiz.branding;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class RasterLogoTest {
    @Test void decodingJpegResizesProportionallyAndStoresPng() throws IOException {
        var jpeg=new BufferedImage(1024,128,BufferedImage.TYPE_INT_RGB);
        var bytes=encode(jpeg,"jpeg");
        var png=RasterLogo.normalize(bytes,"image/jpeg");
        assertArrayEquals(new byte[]{(byte)137,80,78,71,13,10,26,10},java.util.Arrays.copyOf(png,8));
        var result=ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(512,result.getWidth());
        assertEquals(64,result.getHeight());
        assertThrows(IOException.class,()->RasterLogo.normalize(bytes,"image/png"));
    }

    @Test void pngPreservesTransparencyAndRejectsOversizeDimensions() throws IOException {
        var original=new BufferedImage(320,480,BufferedImage.TYPE_INT_ARGB);
        original.setRGB(24,30,0x806742b2);
        var result=ImageIO.read(new ByteArrayInputStream(RasterLogo.normalize(encode(original,"png"),"image/png")));
        assertEquals(128,result.getWidth());
        assertEquals(192,result.getHeight());
        assertEquals(0,result.getRGB(0,0));
        var small=new BufferedImage(2,2,BufferedImage.TYPE_INT_ARGB);
        small.setRGB(1,1,0x806742b2);
        var decoded=ImageIO.read(new ByteArrayInputStream(RasterLogo.normalize(encode(small,"png"),"image/png")));
        assertEquals(0x806742b2,decoded.getRGB(1,1));
        var oversized=new BufferedImage(1025,1,BufferedImage.TYPE_INT_RGB);
        assertThrows(IOException.class,()->RasterLogo.normalize(encode(oversized,"png"),"image/png"));
    }

    private static byte[] encode(BufferedImage image,String format) throws IOException {
        var output=new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image,format,output));
        return output.toByteArray();
    }
}
