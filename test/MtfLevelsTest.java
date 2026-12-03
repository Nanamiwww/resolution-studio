import resstudio.core.*;
import java.awt.Rectangle;

/** accuracy of MTF20 / MTF10 (the values the result card shows): standard method on tilted edges, and 0° edges standard vs rotated */
public class MtfLevelsTest {
    static double truth(double f, double sigma, double deg) { return RotEdgeTest.truth(f, sigma, deg); }
    static double level(double sigma, double deg, double lv) {
        double lo = 0, hi = 3;
        for (int k = 0; k < 80; k++) { double m = (lo + hi) / 2; if (truth(m, sigma, deg) > lv) lo = m; else hi = m; }
        return lo;
    }
    static String pct(double v, double t) { return Double.isNaN(v) ? "  —  " : String.format("%+5.1f%%", (v / t - 1) * 100); }
    public static void main(String[] a) {
        System.out.println("standard method, tilted edges (AlgoTest geometry):");
        for (double[] c : new double[][]{{3, 0.6}, {5, 1.0}, {2, 0.4}, {3, 0.8}, {-4, 0.7}, {3, 2.0}}) {
            double deg = c[0], sigma = c[1];
            float[] d = AlgoTest.edge(360, 420, deg, sigma, 200, 3000, 0, false, 42);
            MTFResult r = SlantedEdgeMTF.analyze(d, 360, 420, new MTFSettings(), 0);
            double t20 = level(sigma, deg, 0.2), t10 = level(sigma, deg, 0.1);
            System.out.printf("  %+4.0f° σ=%.1f: MTF20 %.4f (true %.4f, %s)  MTF10 %.4f (true %.4f, %s)%s%n", deg, sigma,
                    r.mtf20, t20, pct(r.mtf20, t20), r.mtf10, t10, pct(r.mtf10, t10), t10 > 0.5 ? "  [MTF10 above Nyquist]" : "");
        }
        System.out.println("0° edge, phase sweep 0…7/8 px (worst |error|): standard vs rotated");
        int W = 400, H = 400;
        Rectangle roi = new Rectangle(140, 100, 120, 200);
        for (double sigma : new double[]{0.5, 0.8, 1.2}) {
            double t20 = level(sigma, 0, 0.2), t10 = level(sigma, 0, 0.1);
            double p20 = 0, r20 = 0, p10 = 0, r10 = 0;
            for (double ph = 0; ph < 1; ph += 0.125) {
                float[] d = RotPhaseTest.edge(W, H, 200 + ph, 0, sigma, 0, 3);
                float[] reg = new float[roi.width * roi.height];
                for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                MTFResult plain = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, new MTFSettings(), 0);
                MTFResult rot = RotatedEdge.analyze(RotEdgeTest.src(d, W, H), roi, new MTFSettings(), 0, plain);
                p20 = Math.max(p20, Math.abs(plain.mtf20 / t20 - 1)); r20 = Math.max(r20, Math.abs(rot.mtf20 / t20 - 1));
                p10 = Math.max(p10, Math.abs(plain.mtf10 / t10 - 1)); r10 = Math.max(r10, Math.abs(rot.mtf10 / t10 - 1));
            }
            System.out.printf("  σ=%.1f (MTF@Nyq %.3f, true MTF20 %.3f, MTF10 %.3f c/p): MTF20 standard %.1f%% rotated %.1f%% | MTF10 standard %.1f%% rotated %.1f%%%n",
                    sigma, truth(0.5, sigma, 0), t20, t10, p20 * 100, r20 * 100, p10 * 100, r10 * 100);
        }
    }
}
