import resstudio.core.*;
import java.util.Random;

/** pixel size from a known length: accuracy of the boundary snapping on blurred, noisy, tilted plates */
public class SnapTest {
    static PixelSource src(final float[] d, final int w, final int h) {
        return new PixelSource() { public int width() { return w; } public int height() { return h; } public float getf(int x, int y) { return d[y * w + x]; } };
    }
    /** dark plate (value lo) on bright background (hi): rectangle L × Wd, turned by deg, pixel aperture + Gaussian blur + noise */
    static float[] plate(int w, int h, double cx, double cy, double L, double Wd, double deg, double sigma, double lo, double hi, double noise, long seed) {
        double th = Math.toRadians(deg), c = Math.cos(th), s = Math.sin(th);
        double[] im = new double[w * h];
        int ss = 8;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int in = 0;
            for (int j = 0; j < ss; j++) for (int i = 0; i < ss; i++) {
                double px = x + (i + 0.5) / ss - cx, py = y + (j + 0.5) / ss - cy;
                double u = c * px + s * py, v = -s * px + c * py;
                if (Math.abs(u) <= L / 2 && Math.abs(v) <= Wd / 2) in++;
            }
            double f = in / (double) (ss * ss);
            im[y * w + x] = hi + (lo - hi) * f;
        }
        if (sigma > 0) im = blur(im, w, h, sigma);
        Random r = new Random(seed);
        float[] out = new float[w * h];
        for (int i = 0; i < out.length; i++) out[i] = (float) (im[i] + noise * r.nextGaussian());
        return out;
    }
    static double[] blur(double[] im, int w, int h, double sg) {
        int R = (int) Math.ceil(4 * sg);
        double[] k = new double[2 * R + 1]; double sum = 0;
        for (int i = -R; i <= R; i++) { k[i + R] = Math.exp(-i * i / (2 * sg * sg)); sum += k[i + R]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        double[] t = new double[w * h], o = new double[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { double a = 0; for (int i = -R; i <= R; i++) a += k[i + R] * im[y * w + Math.max(0, Math.min(w - 1, x + i))]; t[y * w + x] = a; }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { double a = 0; for (int i = -R; i <= R; i++) a += k[i + R] * t[Math.max(0, Math.min(h - 1, y + i)) * w + x]; o[y * w + x] = a; }
        return o;
    }
    static double snap(PixelSource s, double x, double y, double ux, double uy, double radius, double len) {
        double o = EdgeSnap.offset(s, x, y, ux, uy, radius);
        if (Double.isNaN(o) && 2 * radius <= len / 3) o = EdgeSnap.offset(s, x, y, ux, uy, 2 * radius);
        return o;
    }
    public static void main(String[] a) {
        int W = 900, H = 700;
        double cx = 450.3, cy = 350.7, L = 500.0, Wd = 200;
        Random rnd = new Random(7);
        System.out.println("plate 500 px long, line drawn along it 30 px inside, ends clicked up to ±6 px off the plate ends");
        for (double sigma : new double[]{0, 0.7, 1.5, 3.0})
            for (double noise : new double[]{0, 20, 60})
                for (double deg : new double[]{0, 3.2, 31}) {
                    float[] d = plate(W, H, cx, cy, L, Wd, deg, sigma, 600, 3000, noise, 11);
                    PixelSource s = src(d, W, H);
                    double th = Math.toRadians(deg), ux = Math.cos(th), uy = Math.sin(th);
                    double worst = 0; int fails = 0;
                    for (int k = 0; k < 20; k++) {
                        double off = (k % 2 == 0 ? 1 : -1) * (Wd / 2 - 25);          // inside the plate, near a long edge
                        double e1 = (rnd.nextDouble() * 2 - 1) * 6, e2 = (rnd.nextDouble() * 2 - 1) * 6;
                        // clicked points (rounded to pixel centres as the viewer does)
                        double ax = Math.floor(cx - ux * (L / 2 + e1) - uy * off) + 0.5, ay = Math.floor(cy - uy * (L / 2 + e1) + ux * off) + 0.5;
                        double bx = Math.floor(cx + ux * (L / 2 + e2) - uy * off) + 0.5, by = Math.floor(cy + uy * (L / 2 + e2) + ux * off) + 0.5;
                        double len = Math.hypot(bx - ax, by - ay), lx = (bx - ax) / len, ly = (by - ay) / len;
                        double ta = snap(s, ax, ay, lx, ly, 10, len), tb = snap(s, bx, by, lx, ly, 10, len);
                        if (Double.isNaN(ta) || Double.isNaN(tb)) { fails++; continue; }
                        double pax = ax + lx * ta, pay = ay + ly * ta, pbx = bx + lx * tb, pby = by + ly * tb;
                        double m = Math.hypot(pbx - pax, pby - pay);
                        // the drawn line may be slightly off the plate axis (pixel rounding): compare with L / cos(dev)
                        double dev = Math.atan2(ly, lx) - th;
                        double truth = L / Math.cos(dev);
                        worst = Math.max(worst, Math.abs(m - truth));
                    }
                    System.out.printf("σ=%.1f noise=%2.0f (CNR %4s) tilt %4.1f°: worst error %.3f px (%.4f%%), no boundary %d/20%n",
                            sigma, noise, noise == 0 ? "∞" : String.format("%.0f", 2400 / noise), deg, worst, worst / L * 100, fails);
                }

        // no boundary nearby → NaN
        float[] flat = plate(W, H, cx, cy, L, Wd, 0, 1, 600, 3000, 30, 3);
        System.out.println("flat region (inside plate): " + EdgeSnap.offset(src(flat, W, H), 450.5, 250.5, 1, 0, 10)
                + " | background: " + EdgeSnap.offset(src(flat, W, H), 30.5, 30.5, 1, 0, 10));

        // bar pattern: period 12 px; the boundary nearest to the click is taken
        int bw = 400, bh = 60; float[] bars = new float[bw * bh];
        double[] bi = new double[bw * bh];
        for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) bi[y * bw + x] = ((x / 6) % 2 == 0) ? 3000 : 600;
        bi = blur(bi, bw, bh, 0.8);
        for (int i = 0; i < bi.length; i++) bars[i] = (float) bi[i];
        PixelSource bs = src(bars, bw, bh);
        for (double px : new double[]{100.5, 103.5, 106.5, 109.5, 112.5}) {
            double o = EdgeSnap.offset(bs, px, 30.5, 1, 0, 10);
            System.out.printf("bars: clicked x=%.1f → boundary at x=%.3f (boundaries every 6 px at 96, 102, 108, 114)%n", px, px + o);
        }
    }
}
