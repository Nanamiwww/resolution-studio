// Test helper: CardGen physics with a configurable layout (bars per group, gaps, a row that ends early, a text label or
// a gray block in the bar row, inverted polarity). Written for the independent review of 1.4.
import java.awt.*;
import java.awt.image.*;
import java.util.*;

/**
 * CardGen variant (same physics: 4× supersampled render, Gaussian blur, binning, Poisson-like noise) with a
 * configurable layout: frequencies, bars per group, gaps, extra structures drawn in the bar row, polarity.
 */
public class CardX {
    public float[] data; public int w, h; public double pixelMm, barY0mm, barY1mm;
    public java.util.List<double[]> truth = new ArrayList<double[]>(); // {x0mm, x1mm, f}

    public double[] freqs = CardGen.FREQS;
    public int bars = 3;
    public double gapMm = 1.6;
    public double[] gaps;              // per group (gap after group k), overrides gapMm
    public int stopAfter = -1;         // draw only groups 0..stopAfter (a row that ends there)
    public String labelAfter;          // text drawn IN the bar row after the last drawn group
    public double labelGapMm = 1.6;
    public double blockGray = -1;      // a gray rectangle in the bar row after the last drawn group (0..255), -1 = none
    public double blockMm = 0.5, blockGapMm = 1.6;
    public boolean invert;

    public CardX make(int w, int h, double pixelMm, double sigmaPx, double noiseScale, long seed) {
        this.w = w; this.h = h; this.pixelMm = pixelMm;
        int S = 4, W = w * S, H = h * S;
        double sc = S / pixelMm;
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
        double cx0 = 2.0, cx1 = w * pixelMm - 2.0, cy0 = 1.5, cy1 = h * pixelMm - 1.5;
        g.setColor(new Color(236, 236, 236));
        g.fill(new Rectangle.Double(cx0 * sc, cy0 * sc, (cx1 - cx0) * sc, (cy1 - cy0) * sc));
        double x = 4.0;
        barY0mm = 0.40 * h * pixelMm; barY1mm = barY0mm + 0.45 * h * pixelMm;
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, (int) (1.3 * sc)));
        double lastEnd = x;
        for (int k = 0; k < freqs.length; k++) {
            if (stopAfter >= 0 && k > stopAfter) break;
            double f = freqs[k], bw = 0.5 / f, gx0 = x;
            for (int b = 0; b < bars; b++) { g.fill(new Rectangle.Double(x * sc, barY0mm * sc, bw * sc, (barY1mm - barY0mm) * sc)); x += 2 * bw; }
            double gx1 = x - bw;
            truth.add(new double[]{gx0, gx1, f});
            lastEnd = gx1;
            x = gx1 + (gaps != null && k < gaps.length ? gaps[k] : gapMm);
        }
        double ymid = (barY0mm + barY1mm) / 2;
        if (labelAfter != null) {
            FontMetrics fm = g.getFontMetrics();
            g.drawString(labelAfter, (float) ((lastEnd + labelGapMm) * sc), (float) (ymid * sc + fm.getAscent() / 2.0 - fm.getDescent() / 2.0));
        }
        if (blockGray >= 0) {
            g.setColor(new Color((int) blockGray, (int) blockGray, (int) blockGray));
            g.fill(new Rectangle.Double((lastEnd + blockGapMm) * sc, barY0mm * sc, blockMm * sc, (barY1mm - barY0mm) * sc));
        }
        g.dispose();
        Raster ras = im.getRaster(); float[] t = new float[W * H];
        for (int yy = 0; yy < H; yy++) for (int xx = 0; xx < W; xx++) {
            int v = ras.getSample(xx, yy, 0);
            double tr = v >= 250 ? 1.0 : v >= 230 ? 0.93 : 0.04 + (0.93 - 0.04) * v / 236.0;
            t[yy * W + xx] = (float) tr;
        }
        float[] b = CardGen.blur(t, W, H, sigmaPx * S);
        Random rnd = new Random(seed); data = new float[w * h];
        for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
            double s = 0; for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) s += b[(yy * S + j) * W + xx * S + i];
            double mean = 500 + 20000 * s / (S * S);
            double v = mean + noiseScale * Math.sqrt(mean) * rnd.nextGaussian();
            data[yy * w + xx] = (float) (invert ? 21000 - v : v);
        }
        return this;
    }
}
