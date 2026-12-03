import resstudio.core.*;
import java.awt.Rectangle;

/** experimental rotation for edges with too few sub-pixel phases: accuracy against the analytic MTF */
public class RotEdgeTest {
    static PixelSource src(final float[] d, final int w, final int h) {
        return new PixelSource() { public int width() { return w; } public int height() { return h; } public float getf(int x, int y) { return d[y * w + x]; } };
    }
    static double truth(double f, double sigma, double deg) {
        double th = Math.toRadians(deg);
        return Math.exp(-2 * Math.PI * Math.PI * sigma * sigma * f * f) * Math.abs(AlgoTest.sinc(f * Math.cos(th)) * AlgoTest.sinc(f * Math.sin(th)));
    }
    static double f50(double sigma, double deg) {
        double lo = 0, hi = 2;
        for (int k = 0; k < 60; k++) { double m = (lo + hi) / 2; if (truth(m, sigma, deg) > 0.5) lo = m; else hi = m; }
        return lo;
    }
    static String err(MTFResult r, double sigma, double deg) {
        double e = 0;
        for (int i = 0; i < r.freq.length; i++) if (r.freq[i] <= 0.5) e = Math.max(e, Math.abs(r.mtf[i] - truth(r.freq[i], sigma, deg)));
        return String.format("maxErr %.3f  MTF50 %.4f (%+5.1f%%)", e, r.mtf50, (r.mtf50 / f50(sigma, deg) - 1) * 100);
    }
    public static void main(String[] a) {
        System.out.printf("cubic kernel response: K(0.1)=%.3f K(0.25)=%.3f K(0.4)=%.3f K(0.5)=%.3f K(0.7)=%.3f%n",
                RotatedEdge.kernelResponse(0.1), RotatedEdge.kernelResponse(0.25), RotatedEdge.kernelResponse(0.4), RotatedEdge.kernelResponse(0.5), RotatedEdge.kernelResponse(0.7));
        int W = 360, H = 420;
        Rectangle roi = new Rectangle(120, 110, 120, 200);
        for (boolean horiz : new boolean[]{false, true})
            for (double sigma : new double[]{0.5, 0.8, 1.2})
                for (double deg : new double[]{0, 0.15, 0.4, 0.8, 3}) {
                    float[] d = horiz ? AlgoTest.edge(H, W, deg, sigma, 200, 3000, 0, true, 42) : AlgoTest.edge(W, H, deg, sigma, 200, 3000, 0, false, 42);
                    int w = horiz ? H : W, h = horiz ? W : H;
                    Rectangle r0 = horiz ? new Rectangle(roi.y, roi.x, roi.height, roi.width) : roi;
                    PixelSource s = src(d, w, h);
                    float[] reg = new float[r0.width * r0.height];
                    for (int y = 0; y < r0.height; y++) for (int x = 0; x < r0.width; x++) reg[y * r0.width + x] = d[(r0.y + y) * w + r0.x + x];
                    MTFSettings st = new MTFSettings();
                    MTFResult plain = SlantedEdgeMTF.analyze(reg, r0.width, r0.height, st, 0);
                    MTFResult rot = RotatedEdge.analyze(s, r0, st, 0, plain);
                    // uncorrected rotation, for comparison
                    float[] rd = RotatedEdge.rotatedRegion(s, r0, Math.toRadians(rot.rotatedDeg));
                    MTFResult raw = SlantedEdgeMTF.analyze(rd, r0.width, r0.height, st, 0);
                    System.out.printf("%s σ=%.1f %4.2f°: plain[shift %5.2f px, empty %3.0f%%, sparse=%-5b] %s | rotated %+5.2f° → %5.2f° raw: %s | corrected: %s%n",
                            horiz ? "H" : "V", sigma, deg, plain.edgeShiftPx, plain.emptyBinFraction * 100, plain.sparsePhases(), err(plain, sigma, deg),
                            rot.rotatedDeg, raw.angleDeg, err(raw, sigma, deg), err(rot, sigma, deg));
                }
    }
}
