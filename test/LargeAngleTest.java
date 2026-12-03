import resstudio.core.*;
import java.awt.Rectangle;

/** edges at large tilts: what the standard method measures, and what turning the selection would change */
public class LargeAngleTest {
    static double sinc(double x) { return x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x); }
    /** MTF along the edge normal at angle deg: isotropic Gaussian blur × pixel aperture seen along that direction */
    static double along(double f, double s, double deg) {
        double t = Math.toRadians(deg);
        return Math.exp(-2 * Math.PI * Math.PI * s * s * f * f) * Math.abs(sinc(f * Math.cos(t)) * sinc(f * Math.sin(t)));
    }
    static double level(double s, double deg, double lv) {
        double lo = 0, hi = 3;
        for (int k = 0; k < 80; k++) { double m = (lo + hi) / 2; if (along(m, s, deg) > lv) lo = m; else hi = m; }
        return lo;
    }
    static String pct(double v, double t) { return String.format("%+6.1f%%", (v / t - 1) * 100); }
    static String rot(float[] d, int W, int H, Rectangle roi, MTFResult std, double target, double n20, double n10) {
        try {
            MTFResult r = RotatedEdge.analyze(RotEdgeTest.src(d, W, H), roi, new MTFSettings(), 0, std, target);
            return String.format("%5.1f°: %s %s (empty %2.0f%%)", target, pct(r.mtf20, n20), pct(r.mtf10, n10), r.emptyBinFraction * 100);
        } catch (IllegalArgumentException e) { return String.format("%5.1f°: failed", target); }
    }
    public static void main(String[] a) {
        int W = 520, H = 520;
        System.out.println("isotropic blur σ, edge tilted θ: errors of MTF20 / MTF10 against the true MTF along the edge normal");
        for (double sigma : new double[]{0.6, 1.1})
            for (double deg : new double[]{3, 10, 14.036, 15, 18.435, 20, 26.565, 30, 33.690, 40, 44.5}) {
                double tn = Math.tan(Math.toRadians(deg));
                int h = (int) Math.min(240, 120 / tn), w = 200;
                Rectangle roi = new Rectangle(260 - w / 2, 260 - h / 2, w, h);
                float[] d = RotPhaseTest.edge(W, H, 260.3, deg, sigma, 0, 1);
                float[] reg = new float[roi.width * roi.height];
                for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                MTFResult std = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, new MTFSettings(), 0);
                double n20 = level(sigma, deg, 0.2), n10 = level(sigma, deg, 0.1), x20 = level(sigma, 0, 0.2), x10 = level(sigma, 0, 0.1);
                double sg = Math.signum(std.angleDeg);
                System.out.printf("σ=%.1f θ=%6.3f° ROI %dx%d: standard %s %s (empty %2.0f%%, veryFew %-5b) | normal vs axis %s %s | turned to %s | %s | %s%n",
                        sigma, deg, w, h, pct(std.mtf20, n20), pct(std.mtf10, n10), std.emptyBinFraction * 100, std.veryFewPhases(),
                        pct(n20, x20), pct(n10, x10),
                        rot(d, W, H, roi, std, sg * 4, n20, n10),
                        rot(d, W, H, roi, std, std.angleDeg + 4 * sg * (Math.abs(std.angleDeg) > 38 ? -1 : 1), n20, n10),
                        rot(d, W, H, roi, std, std.angleDeg - 3 * sg * (Math.abs(std.angleDeg) > 38 ? -1 : 1), n20, n10));
            }
    }
}
