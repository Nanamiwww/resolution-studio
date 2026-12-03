package resstudio.core;

/**
 * Puts the end of a measuring line exactly onto a light/dark boundary: the gray-value profile along the line
 * is sampled every 0.25 px around the end point (averaged over 5 px across the line), the clear step nearest
 * to the point is located and the point moved to its half-height crossing (sub-pixel). Distances between such
 * points do not depend on how blurred the boundaries are, as long as both are blurred alike.
 */
public final class EdgeSnap {
    private EdgeSnap() {}

    private static final double STEP = 0.25;

    /**
     * @param x,y    end point (image coordinates, pixel centres at i + 0.5)
     * @param ux,uy  unit direction of the line
     * @param radius search distance along the line, pixels
     * @return offset along (ux, uy) of the boundary, or NaN when there is no clear boundary nearby
     */
    public static double offset(PixelSource src, double x, double y, double ux, double uy, double radius) {
        int n = (int) Math.round(2 * radius / STEP) + 1;
        if (n < 25) return Double.NaN;                        // at least ±3 px
        double nx = -uy, ny = ux;
        double[] t = new double[n], v = new double[n];
        for (int i = 0; i < n; i++) {
            t[i] = -radius + i * STEP;
            double s = 0;
            for (int k = -2; k <= 2; k++) s += Profile.bilinear(src, x + ux * t[i] + nx * k, y + uy * t[i] + ny * k);
            v[i] = s / 5;
        }

        // step strength: difference over ±1 px
        double[] g = new double[n];
        double gmax = 0;
        for (int i = 4; i < n - 4; i++) { g[i] = Math.abs(v[i + 4] - v[i - 4]); gmax = Math.max(gmax, g[i]); }
        if (!(gmax > 0)) return Double.NaN;

        // the clear step nearest to the given point: local maxima of at least half the strongest
        int best = -1;
        for (int i = 4; i < n - 4; i++) {
            if (g[i] < 0.5 * gmax || g[i] < g[i - 1] || g[i] < g[i + 1]) continue;
            if (best < 0 || Math.abs(t[i]) < Math.abs(t[best])) best = i;
        }
        if (best < 0) return Double.NaN;

        // extent of that step: where the strength falls below a fifth of its peak
        double gb = g[best];
        int a = best, b = best;
        while (a > 4 && g[a - 1] > 0.2 * gb) a--;
        while (b < n - 5 && g[b + 1] > 0.2 * gb) b++;
        int lo = a - 4, hi = b + 4;                            // the step runs over v[lo .. hi]
        if (lo < 2 || hi > n - 3) return Double.NaN;          // no flat part on one side inside the search range

        // levels just outside the step (up to 2 px), noise from the 1-px differences of the whole profile
        double left = median(v, Math.max(0, lo - 8), lo + 1), right = median(v, hi, Math.min(n, hi + 9));
        double[] d1 = new double[n - 4];
        for (int i = 0; i + 4 < n; i++) d1[i] = v[i + 4] - v[i];
        double noise = 1.4826 * mad(d1) / Math.sqrt(2);
        double contrast = Math.abs(right - left);
        if (!(contrast > 0) || contrast < 8 * noise) return Double.NaN;

        // half-height crossing within the step, nearest to its strongest point
        double mid = (left + right) / 2;
        double found = Double.NaN, dist = Double.MAX_VALUE;
        for (int i = lo; i < hi; i++) {
            if ((v[i] - mid) * (v[i + 1] - mid) > 0 || v[i] == v[i + 1]) continue;
            double tc = t[i] + (mid - v[i]) / (v[i + 1] - v[i]) * STEP;
            double dd = Math.abs(i + 0.5 - best);
            if (dd < dist) { dist = dd; found = tc; }
        }
        return found;
    }

    private static double median(double[] v, int a, int b) {
        double[] c = java.util.Arrays.copyOfRange(v, a, Math.max(a + 1, b));
        java.util.Arrays.sort(c);
        return c[c.length / 2];
    }

    /** median absolute deviation from the median */
    private static double mad(double[] v) {
        double m = median(v, 0, v.length);
        double[] d = new double[v.length];
        for (int i = 0; i < v.length; i++) d[i] = Math.abs(v[i] - m);
        java.util.Arrays.sort(d);
        return d[d.length / 2];
    }
}
