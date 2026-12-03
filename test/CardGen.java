import java.awt.*; import java.awt.image.*; import java.util.*;

/** Synthetic X-ray image of a lead line-pair card (3 bars per group), rendered 4x supersampled, blurred, binned, noisy. */
public class CardGen {
    public static double[] FREQS = {1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10};  // lp/mm
    public float[] data; public int w, h; public double pixelMm;
    public java.util.List<double[]> truth = new ArrayList<>(); // {x0mm, x1mm, f}
    public double barY0mm, barY1mm;

    public static CardGen make(int w, int h, double pixelMm, double sigmaPx, double noiseScale, double tiltDeg, long seed) {
        return make(w, h, pixelMm, sigmaPx, noiseScale, tiltDeg, seed, Double.NaN, 0);
    }

    /** as make(), but the gap before the group of frequency gapFreq is gapMm wide instead of 1.6 mm */
    public static CardGen make(int w, int h, double pixelMm, double sigmaPx, double noiseScale, double tiltDeg, long seed, double gapFreq, double gapMm) {
        CardGen c = new CardGen(); c.w = w; c.h = h; c.pixelMm = pixelMm;
        int S = 4; int W = w * S, H = h * S; double sc = S / pixelMm; // supersampled px per mm
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
        g.rotate(Math.toRadians(tiltDeg), W / 2.0, H / 2.0);
        // plastic card body
        double cx0 = 2.0, cx1 = w * pixelMm - 2.0, cy0 = 1.5, cy1 = h * pixelMm - 1.5;
        g.setColor(new Color(236, 236, 236));
        g.fill(new Rectangle.Double(cx0 * sc, cy0 * sc, (cx1 - cx0) * sc, (cy1 - cy0) * sc));
        double x = 4.0; c.barY0mm = 0.40 * h * pixelMm; c.barY1mm = c.barY0mm + 0.45 * h * pixelMm;
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, (int) (1.3 * sc)));
        for (int k = 0; k < FREQS.length; k++) {
            double f = FREQS[k];
            double bw = 0.5 / f; // bar width mm
            double gx0 = x;
            for (int b = 0; b < 3; b++) { g.fill(new Rectangle.Double(x * sc, c.barY0mm * sc, bw * sc, (c.barY1mm - c.barY0mm) * sc)); x += 2 * bw; }
            double gx1 = x - bw;
            c.truth.add(new double[]{gx0, gx1, f});
            String lab = (f == Math.rint(f)) ? String.valueOf((int) f) : String.valueOf(f);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(lab, (float) (((gx0 + gx1) / 2) * sc - fm.stringWidth(lab) / 2.0), (float) ((c.barY0mm - 0.8) * sc));
            x = gx1 + (k + 1 < FREQS.length && FREQS[k + 1] == gapFreq ? gapMm : 1.6);
        }
        g.drawString("lp/mm", (float) (x * sc), (float) ((c.barY0mm - 0.8) * sc));
        g.dispose();
        // gray → transmission (white = plastic-free open, 236 = card body, black = lead)
        Raster ras = im.getRaster(); float[] t = new float[W * H];
        for (int yy = 0; yy < H; yy++) for (int xx = 0; xx < W; xx++) {
            int v = ras.getSample(xx, yy, 0);
            double tr = v >= 250 ? 1.0 : v >= 230 ? 0.93 - (250 - v) * 0.0 : 0.04 + (0.93 - 0.04) * v / 236.0;
            t[yy * W + xx] = (float) tr;
        }
        float[] b = blur(t, W, H, sigmaPx * S);
        Random rnd = new Random(seed); c.data = new float[w * h];
        for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
            double s = 0; for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) s += b[(yy * S + j) * W + xx * S + i];
            double mean = 500 + 20000 * s / (S * S);
            c.data[yy * w + xx] = (float) (mean + noiseScale * Math.sqrt(mean) * rnd.nextGaussian());
        }
        return c;
    }
    static float[] blur(float[] a, int W, int H, double s) {
        int r = (int) Math.ceil(3 * s); double[] k = new double[2 * r + 1]; double sum = 0;
        for (int i = -r; i <= r; i++) { k[i + r] = Math.exp(-i * i / (2 * s * s)); sum += k[i + r]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        float[] t = new float[W * H], o = new float[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { double v = 0; for (int i = -r; i <= r; i++) { int xx = Math.min(W - 1, Math.max(0, x + i)); v += k[i + r] * a[y * W + xx]; } t[y * W + x] = (float) v; }
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { double v = 0; for (int i = -r; i <= r; i++) { int yy = Math.min(H - 1, Math.max(0, y + i)); v += k[i + r] * t[yy * W + x]; } o[y * W + x] = (float) v; }
        return o;
    }
    /** square-wave response of a Gaussian (σ px) + pixel-aperture system, f in cycles/pixel */
    public static double ctfTheory(double f, double sigma) {
        double s = 0;
        for (int k = 1; k <= 31; k += 2) { double fk = k * f; double m = Math.exp(-2 * Math.PI * Math.PI * sigma * sigma * fk * fk) * Math.abs(sinc(fk)); s += (((k - 1) / 2) % 2 == 0 ? 1 : -1) * m / k; }
        return 4 / Math.PI * s;
    }
    static double sinc(double x) { return x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x); }
}
