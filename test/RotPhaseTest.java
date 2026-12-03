import resstudio.core.*;
import java.awt.Rectangle;

/** 0° edge with the blur before sampling (physical): rotated estimate vs edge phase, against a well-tilted edge */
public class RotPhaseTest {
    static double phi(double z) { return 0.5 * (1 + erf(z / Math.sqrt(2))); }
    static double erf(double x) { // Abramowitz-Stegun 7.1.26 is too coarse; use a series/continued fraction via Math
        double t = 1 / (1 + 0.5 * Math.abs(x));
        double y = 1 - t * Math.exp(-x * x - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? y : -y;
    }
    /** pixel x covers [x, x+1); edge at x0 tilted by deg (vertical edge); continuous Gaussian blur σ, then pixel integration */
    static float[] edge(int w, int h, double x0, double deg, double sigma, double noise, long seed) {
        double th = Math.toRadians(deg), c = Math.cos(th), s = Math.sin(th);
        java.util.Random r = new java.util.Random(seed);
        float[] d = new float[w * h];
        int S = 16;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double acc = 0;
            for (int j = 0; j < (deg == 0 ? 1 : S); j++) for (int i = 0; i < S; i++) {
                double px = x + (i + 0.5) / S, py = y + (deg == 0 ? 0.5 : (j + 0.5) / S);
                double dist = (px - x0) * c - (py - h / 2.0) * s;
                acc += phi(dist / sigma);
            }
            acc /= deg == 0 ? S : S * S;
            d[y * w + x] = (float) (600 + 2400 * acc + noise * r.nextGaussian());
        }
        return d;
    }
    public static void main(String[] a) {
        int W = 400, H = 400;
        Rectangle roi = new Rectangle(140, 100, 120, 200);
        for (double sigma : new double[]{0.5, 0.8, 1.2}) {
            double f = RotEdgeTest.f50(sigma, 0);
            StringBuilder sp = new StringBuilder(), sr = new StringBuilder();
            double wp = 0, wr = 0;
            for (double ph : new double[]{0.0, 0.125, 0.25, 0.375, 0.5, 0.625, 0.75, 0.875}) {
                float[] d = edge(W, H, 200 + ph, 0, sigma, 0, 3);
                PixelSource s = RotEdgeTest.src(d, W, H);
                float[] reg = new float[roi.width * roi.height];
                for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                MTFSettings st = new MTFSettings();
                MTFResult plain = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, st, 0);
                MTFResult rot = RotatedEdge.analyze(s, roi, st, 0, plain);
                double ep = (plain.mtf50 / f - 1) * 100, er = (rot.mtf50 / f - 1) * 100;
                wp = Math.max(wp, Math.abs(ep)); wr = Math.max(wr, Math.abs(er));
                sp.append(String.format("%+5.1f ", ep)); sr.append(String.format("%+5.1f ", er));
            }
            System.out.printf("σ=%.1f (MTF@Nyq %.3f) MTF50 error %% by edge phase 0…7/8 px%n   standard: %s (worst %.1f%%)%n   rotated:  %s (worst %.1f%%)%n",
                    sigma, RotEdgeTest.truth(0.5, sigma, 0), sp, wp, sr, wr);
        }
    }
}
