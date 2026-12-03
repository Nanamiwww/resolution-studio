import resstudio.core.*;
import java.awt.Rectangle;

/** where does the experimental rotation start to help? plain vs rotated against the analytic MTF, by sub-pixel shift */
public class RotThreshold {
    public static void main(String[] a) {
        int W = 360, H = 420;
        Rectangle roi = new Rectangle(120, 110, 120, 200);
        System.out.println("shift = how far the edge moves across the selection (px); err = max |MTF − truth| up to Nyquist; MTF50 error");
        for (double sigma : new double[]{0.5, 0.8, 1.2})
            for (double shift : new double[]{0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.65, 0.8, 0.95}) {
                double deg = Math.toDegrees(Math.atan(shift / roi.height));
                double eP = 0, eR = 0, mP = 0, mR = 0; int n = 0;
                for (long seed : new long[]{42, 7, 99}) {
                    float[] d = AlgoTest.edge(W, H, deg, sigma, 200, 3000, 0, false, seed);
                    PixelSource s = RotEdgeTest.src(d, W, H);
                    float[] reg = new float[roi.width * roi.height];
                    for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                    MTFSettings st = new MTFSettings();
                    MTFResult plain = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, st, 0);
                    MTFResult rot = RotatedEdge.analyze(s, roi, st, 0, plain);
                    eP += err(plain, sigma, deg); eR += err(rot, sigma, deg);
                    double f = RotEdgeTest.f50(sigma, deg);
                    mP += Math.abs(plain.mtf50 / f - 1); mR += Math.abs(rot.mtf50 / f - 1); n++;
                }
                MTFResult p0 = null;
                System.out.printf("σ=%.1f shift %.2f px (%.3f°): plain err %.3f MTF50 %5.1f%% | rotated err %.3f MTF50 %5.1f%%  → %s%n",
                        sigma, shift, deg, eP / n, mP / n * 100, eR / n, mR / n * 100, eR < eP * 0.8 ? "rotation better" : eP < eR * 0.8 ? "plain better" : "similar");
            }
    }
    static double err(MTFResult r, double sigma, double deg) {
        double e = 0;
        for (int i = 0; i < r.freq.length; i++) if (r.freq[i] <= 0.5) e = Math.max(e, Math.abs(r.mtf[i] - RotEdgeTest.truth(r.freq[i], sigma, deg)));
        return e;
    }
}
