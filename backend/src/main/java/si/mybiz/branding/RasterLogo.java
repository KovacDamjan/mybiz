package si.mybiz.branding;

import java.awt.AlphaComposite;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

final class RasterLogo {
    static final int INPUT_LIMIT=1024*1024;
    private static final byte[] PNG_HEADER={(byte)137,80,78,71,13,10,26,10};
    private static final byte[] PNG_END={0,0,0,0,73,69,78,68,(byte)174,66,96,(byte)130};

    private RasterLogo() {}

    static byte[] normalize(byte[] bytes,String mediaType) throws IOException {
        boolean png="image/png".equals(mediaType);
        if(bytes.length<33||bytes.length>INPUT_LIMIT||
            !(png ? Arrays.equals(bytes,0,8,PNG_HEADER,0,8)
                && Arrays.equals(bytes,bytes.length-12,bytes.length,PNG_END,0,12)
                : "image/jpeg".equals(mediaType)
                && bytes[0]==-1&&bytes[1]==-40&&bytes[2]==-1
                && bytes[bytes.length-2]==-1&&bytes[bytes.length-1]==-39))
            throw new IOException("Invalid raster logo");
        var readers=ImageIO.getImageReadersByFormatName(png?"png":"jpeg");
        if(!readers.hasNext())throw new IllegalStateException("Missing raster reader");
        var reader=readers.next();
        boolean[] warning={false};
        reader.addIIOReadWarningListener((source,message)->warning[0]=true);
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(stream,true,true);
            int width=reader.getWidth(0),height=reader.getHeight(0);
            if(width<1||height<1||width>1024||height>1024)throw new IOException("Logo dimensions out of range");
            var image=reader.read(0);
            if(warning[0]||image==null)throw new IOException("Could not decode logo");
            double scale=Math.min(1,Math.min(512.0/width,192.0/height));
            var clean=new BufferedImage(Math.max(1,(int)Math.round(width*scale)),
                Math.max(1,(int)Math.round(height*scale)),BufferedImage.TYPE_INT_ARGB);
            var graphics=clean.createGraphics();
            try {
                graphics.setComposite(AlphaComposite.Src);
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                graphics.drawImage(image,0,0,clean.getWidth(),clean.getHeight(),null);
            } finally { graphics.dispose(); }
            var output=new ByteArrayOutputStream();
            try(var streamOut=new MemoryCacheImageOutputStream(output)) {
                if(!ImageIO.write(clean,"png",streamOut))throw new IOException("Missing PNG writer");
                streamOut.flush();
            }
            if(output.size()>400000)throw new IOException("Normalized logo is too large");
            return output.toByteArray();
        } finally { reader.dispose(); }
    }
}
