package resstudio.core;

import java.awt.Rectangle;
import java.util.Arrays;

/**
 * Finds how far a pattern of straight bars or edges (a line-pair card, a phantom, a frame) is turned
 * against the pixel grid.
 *  1. Sobel gradients; keep the strongest 15 % (the edges).
 *  2. Their orientations, taken four-fold (4θ), give the grid direction modulo 90° — bars and the
 *     card frame at right angles to them agree instead of cancelling.
 *  3. Refinement: the angle at which the edge gradients, projected onto the two grid axes and binned
 *     at 0.5 px, add up most sharply (every straight edge then falls into one or two bins).
 * Typical accuracy is a few hundredths of a degree for a line-pair card.
 */
public final class Straightener {
    private Straightener() {}

    public static final class Result {
        /** direction (degrees, image coordinates with y down) of the grid's first axis, in (-45, 45] */
        public double angleDeg;
        /** 0..1: how consistently the edges share one orientation (4θ coherence) */
        public double coherence;
        public int edgePixels;
        public boolean found;
        /** first estimate from the 4θ average, before refinement (diagnostics) */
        public double coarseDeg;
    }

    public static Result detect(PixelSource src, Rectangle region) {
        Result res = new Result();
        int W = src.width(), H = src.height();
        Rectangle r = region == null ? new Rectangle(0, 0, W, H) : region.intersection(new Rectangle(0, 0, W, H));
        if (r.width < 16 || r.height < 16) return res;
        long n = (long) (r.width - 2) * (r.height - 2);
        int stride = (int) Math.max(1, Math.ceil(Math.sqrt(n / 1.5e6)));
        int cols = (r.width - 2 + stride - 1) / stride, rows = (r.height - 2 + stride - 1) / stride;
        int m = cols * rows;
        float[] gx = new float[m], gy = new float[m], mag = new float[m];
        int[] px = new int[m], py = new int[m];
        int k = 0;
        for (int y = r.y + 1; y < r.y + r.height - 1; y += stride)
            for (int x = r.x + 1; x < r.x + r.width - 1; x += stride) {
                if (k >= m) break;
                double a = src.value(x - 1, y - 1), b = src.value(x, y - 1), c = src.value(x + 1, y - 1);
                double d = src.value(x - 1, y), f = src.value(x + 1, y);
                double g = src.value(x - 1, y + 1), h = src.value(x, y + 1), i = src.value(x + 1, y + 1);
                double sx = (c + 2 * f + i) - (a + 2 * d + g);
                double sy = (g + 2 * h + i) - (a + 2 * b + c);
                gx[k] = (float) sx; gy[k] = (float) sy; mag[k] = (float) Math.hypot(sx, sy);
                px[k] = x; py[k] = y;
                k++;
            }
        m = k;
        if (m < 100) return res;
        float[] sorted = Arrays.copyOf(mag, m);
        Arrays.sort(sorted);
        float median = sorted[m / 2], p85 = sorted[(int) (m * 0.85)];
        float thr = Math.max(p85, 4 * median);
        if (!(thr > 0)) return res;

        // strong edge pixels, coordinates relative to the region centre
        double cx = r.x + r.width / 2.0, cy = r.y + r.height / 2.0;
        int e = 0;
        for (int j = 0; j < m; j++) if (mag[j] >= thr) e++;
        if (e < 50) return res;
        double[] ex = new double[e], ey = new double[e], egx = new double[e], egy = new double[e];
        double c4 = 0, s4 = 0, wsum = 0;
        e = 0;
        for (int j = 0; j < m; j++) {
            if (mag[j] < thr) continue;
            ex[e] = px[j] + 0.5 - cx; ey[e] = py[j] + 0.5 - cy;
            egx[e] = gx[j]; egy[e] = gy[j];
            double th = Math.atan2(gy[j], gx[j]);
            c4 += mag[j] * Math.cos(4 * th); s4 += mag[j] * Math.sin(4 * th); wsum += mag[j];
            e++;
        }
        res.edgePixels = e;
        res.coherence = Math.hypot(c4, s4) / wsum;
        double a0 = Math.atan2(s4, c4) / 4;

        res.coarseDeg = Math.toDegrees(a0);

        // refinement: sharpest projection of the edge gradients onto the grid axes. Gradients are binned at
        // 0.25 px and smoothed (σ 0.6 px) so that the pixel lattice itself (which lines up perfectly at 0°)
        // cannot win over the true direction of slightly tilted edges.
        double diag = Math.hypot(r.width, r.height) / 2 + 4;
        int nb = (int) Math.ceil(8 * diag) + 2;
        double[] au = new double[nb], av = new double[nb], tmp = new double[nb];
        double best = a0, bestE = -1;
        double step = Math.toRadians(0.1), span = Math.toRadians(3.0);
        for (double a = a0 - span; a <= a0 + span + 1e-12; a += step) {
            double en = energy(a, ex, ey, egx, egy, au, av, tmp, diag);
            if (en > bestE) { bestE = en; best = a; }
        }
        double c = best;
        step = Math.toRadians(0.01);
        for (double a = c - Math.toRadians(0.12); a <= c + Math.toRadians(0.12) + 1e-12; a += step) {
            double en = energy(a, ex, ey, egx, egy, au, av, tmp, diag);
            if (en > bestE) { bestE = en; best = a; }
        }
        double deg = Math.toDegrees(best);
        while (deg > 45) deg -= 90;
        while (deg <= -45) deg += 90;
        res.angleDeg = Math.round(deg * 100) / 100.0;
        res.found = res.coherence >= 0.2;
        return res;
    }

    private static final double[] KERNEL = gaussian(0.6 * 4);   // σ 0.6 px in 0.25-px bins

    private static double[] gaussian(double sigmaBins) {
        int r = (int) Math.ceil(3 * sigmaBins);
        double[] k = new double[2 * r + 1];
        double sum = 0;
        for (int i = -r; i <= r; i++) { k[i + r] = Math.exp(-i * i / (2 * sigmaBins * sigmaBins)); sum += k[i + r]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        return k;
    }

    private static double energy(double a, double[] x, double[] y, double[] gx, double[] gy, double[] au, double[] av, double[] tmp, double diag) {
        java.util.Arrays.fill(au, 0); java.util.Arrays.fill(av, 0);
        double ca = Math.cos(a), sa = Math.sin(a);
        int nb = au.length;
        for (int i = 0; i < x.length; i++) {
            double u = x[i] * ca + y[i] * sa, v = -x[i] * sa + y[i] * ca;
            int bu = (int) ((u + diag) * 4), bv = (int) ((v + diag) * 4);
            if (bu >= 0 && bu < nb) au[bu] += gx[i] * ca + gy[i] * sa;
            if (bv >= 0 && bv < nb) av[bv] += -gx[i] * sa + gy[i] * ca;
        }
        return smoothedSquares(au, tmp) + smoothedSquares(av, tmp);
    }

    private static double smoothedSquares(double[] h, double[] tmp) {
        int n = h.length, r = KERNEL.length / 2;
        double s = 0;
        for (int i = 0; i < n; i++) {
            double v = 0;
            int a = Math.max(0, i - r), b = Math.min(n - 1, i + r);
            for (int j = a; j <= b; j++) v += h[j] * KERNEL[j - i + r];
            s += v * v;
        }
        return s;
    }
}
