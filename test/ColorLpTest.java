import ij.*;
import ij.io.FileSaver;
import ij.process.*;
import resstudio.core.*;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;
import java.io.File;

/** the line-pair sample as an 8-bit gray image and as a tinted colour image: the analysis should agree */
public class ColorLpTest {
    public static void main(String[] a) throws Exception {
        String sample = a[0], dir = a[1];
        new File(dir).mkdirs();
        ImagePlus src = IJ.openImage(sample);
        ImageProcessor ip = src.getProcessor();
        ip.resetMinAndMax();
        double min = ip.getMin(), max = ip.getMax();
        int w = ip.getWidth(), h = ip.getHeight();
        ByteProcessor gray = new ByteProcessor(w, h);
        ColorProcessor col = new ColorProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double v = (ip.getf(x, y) - min) / (max - min);
            int g8 = (int) Math.round(v * 255);
            gray.set(x, y, g8);
            col.set(x, y, ((int) Math.round(v * 250) << 16) | ((int) Math.round(v * 205) << 8) | (int) Math.round(v * 120));   // warm tint
        }
        new FileSaver(new ImagePlus("gray8", gray)).saveAsPng(dir + "/lp_gray8.png");
        new FileSaver(new ImagePlus("tinted", col)).saveAsPng(dir + "/lp_tinted.png");
        for (String nm : new String[]{"lp_gray8.png", "lp_tinted.png"}) {
            LoadedImage li = ImageOpener.open(new File(dir + "/" + nm));
            Profile p = Profile.line(li, 60.5, 300.5, 960.5, 300.5, 40);
            LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
            LinePairAnalyzer.evaluate(r, 0.05, true, 10);
            StringBuilder f = new StringBuilder();
            for (LinePairAnalyzer.Group g : r.groups) f.append(String.format(" %.2f", g.freqCyc / 0.05));
            System.out.printf("%-14s %-34s groups %2d, limit %.2f lp/mm, frequencies:%s%n", nm, li.describe(), r.groups.size(), r.limit, f);
        }
    }
}
