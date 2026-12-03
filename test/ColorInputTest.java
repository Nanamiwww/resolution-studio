import ij.*;
import ij.io.FileSaver;
import ij.plugin.RGBStackMerge;
import ij.process.*;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;
import java.awt.image.IndexColorModel;
import java.io.File;

/** colour files of every kind open as one gray channel with the expected values */
public class ColorInputTest {
    static void show(String what, File f, double x, double y, double expect) {
        LoadedImage li = ImageOpener.open(f);
        java.awt.image.BufferedImage bi = li.displayImage();
        boolean grayDisplay = true;
        for (int yy = 0; yy < bi.getHeight(); yy++) for (int xx = 0; xx < bi.getWidth(); xx++) {
            int c = bi.getRGB(xx, yy);
            if (((c >> 16) & 0xff) != ((c >> 8) & 0xff) || ((c >> 8) & 0xff) != (c & 0xff)) grayDisplay = false;
        }
        System.out.printf("%-34s → %s | frames %d, colour %b, gray-in-colour %b, saturation %.0f, display gray %b | value(%d,%d) = %.2f (expected %.2f)%n   note: %s%n",
                what, li.describe(), li.frames(), li.wasColor, li.grayInColor, li.saturationLevel(), grayDisplay, (int) x, (int) y, li.getf((int) x, (int) y), expect, li.colorNote);
    }
    public static void main(String[] a) throws Exception {
        String d = a[0];
        new File(d).mkdirs();
        int w = 64, h = 48;
        // 1. RGB colour: left half (200, 40, 40), right half (30, 60, 220)
        ColorProcessor cp = new ColorProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) cp.set(x, y, x < 32 ? (200 << 16 | 40 << 8 | 40) : (30 << 16 | 60 << 8 | 220));
        new FileSaver(new ImagePlus("rgb", cp)).saveAsPng(d + "/rgb.png");
        new FileSaver(new ImagePlus("rgb", cp)).saveAsTiff(d + "/rgb.tif");
        // 2. gray saved as RGB
        ColorProcessor gp = new ColorProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int v = x * 3; gp.set(x, y, v << 16 | v << 8 | v); }
        new FileSaver(new ImagePlus("grayrgb", gp)).saveAsPng(d + "/grayrgb.png");
        // 3. 8-bit with a colour palette in no particular order (as in a GIF of a picture), and with a smooth colour scale
        byte[] r = new byte[256], g = new byte[256], b = new byte[256];
        java.util.Random rnd = new java.util.Random(3);
        for (int i = 0; i < 256; i++) { r[i] = (byte) rnd.nextInt(256); g[i] = (byte) rnd.nextInt(256); b[i] = (byte) rnd.nextInt(256); }
        r[80] = (byte) 80; g[80] = (byte) 175; b[80] = (byte) 40;
        ByteProcessor fp = new ByteProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) fp.set(x, y, x * 4);
        fp.setColorModel(ij.plugin.LutLoader.getLut("fire"));
        ImagePlus fire = new ImagePlus("fire", fp);
        new FileSaver(fire).saveAsTiff(d + "/fire8.tif");
        ByteProcessor bp = new ByteProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) bp.set(x, y, x * 4);
        bp.setColorModel(new IndexColorModel(8, 256, r, g, b));
        new FileSaver(new ImagePlus("palette", bp)).saveAsGif(d + "/palette.gif");
        // 4. 16-bit colour: 3 channels (as a 48-bit colour TIFF opens), and a 2-frame 16-bit gray stack for contrast
        ImageStack st = new ImageStack(w, h);
        int[] chv = {40000, 20000, 10000};
        for (int c = 0; c < 3; c++) { ShortProcessor sp = new ShortProcessor(w, h); sp.set(chv[c]); st.addSlice(sp); }
        ImagePlus comp = new ImagePlus("rgb16", st);
        comp.setDimensions(3, 1, 1);
        comp = new CompositeImage(comp, IJ.COMPOSITE);
        new FileSaver(comp).saveAsTiff(d + "/rgb16.tif");
        ImageStack st2 = new ImageStack(w, h);
        for (int c = 0; c < 2; c++) { ShortProcessor sp = new ShortProcessor(w, h); sp.set(1000 * (c + 1)); st2.addSlice(sp); }
        new FileSaver(new ImagePlus("gray16stack", st2)).saveAsTiff(d + "/gray16stack.tif");

        show("RGB PNG", new File(d + "/rgb.png"), 10, 10, 0.299 * 200 + 0.587 * 40 + 0.114 * 40);
        show("RGB TIFF (right half)", new File(d + "/rgb.tif"), 50, 10, 0.299 * 30 + 0.587 * 60 + 0.114 * 220);
        show("gray saved as RGB PNG", new File(d + "/grayrgb.png"), 20, 10, 60);
        show("palette GIF (index 80)", new File(d + "/palette.gif"), 20, 10, 0.299 * 80 + 0.587 * 175 + 0.114 * 40);
        show("16-bit colour, 3 channels", new File(d + "/rgb16.tif"), 5, 5, 0.299 * 40000 + 0.587 * 20000 + 0.114 * 10000);
        show("16-bit gray, 2 frames (unchanged)", new File(d + "/gray16stack.tif"), 5, 5, 1000);
        show("8-bit with Fire LUT (data kept)", new File(d + "/fire8.tif"), 20, 10, 80);
    }
}
