package resstudio.core;

import java.awt.Rectangle;
import java.awt.geom.Point2D;

/**
 * A gray-value profile: values along an axis, each one the average across `width` pixels
 * perpendicular to the axis (like ImageJ's wide-line Plot Profile).
 *
 * Axis-parallel selections read the pixels directly. Tilted ones (an oblique line, or any selection
 * made in a straightened view) are built by projecting every pixel centre onto the axis and averaging
 * per bin, so no interpolation blurs the bars; the spread of sub-pixel phases even allows 0.5-px bins.
 */
public class Profile {
    public double[] pos;     // distance from the start of the axis, in pixels
    public double[] val;     // averaged gray value
    public boolean fromLine; // false = taken from a rectangle
    public double x0, y0, x1, y1;  // axis in view coordinates (= image coordinates unless straightened)
    public int width;        // pixels averaged across the axis
    public Rectangle rect;   // rectangle profiles only (view coordinates)
    public boolean alongX;   // rectangle profiles: true when the profile runs along x
    public boolean projected;      // built by projecting pixel centres (tilted axis), not by direct reading
    public double binPx = 1;       // sampling step along the axis, pixels
    public double viewAngleDeg;    // rotation of a straightened view, 0 = original orientation
    public double ix0, iy0, ix1, iy1; // axis in original image coordinates

    public double length() { return Math.hypot(x1 - x0, y1 - y0); }

    /** image position of profile coordinate s */
    public Point2D.Double at(double s) {
        double L = length();
        if (L == 0) return new Point2D.Double(x0, y0);
        return new Point2D.Double(x0 + (x1 - x0) * s / L, y0 + (y1 - y0) * s / L);
    }

    /** unit normal of the axis */
    public double[] normal() {
        double L = length();
        if (L == 0) return new double[]{0, 1};
        return new double[]{-(y1 - y0) / L, (x1 - x0) / L};
    }

    public double angleDeg() { return Math.toDegrees(Math.atan2(y1 - y0, x1 - x0)); }

    /** profile along a straight line (image coordinates), averaging over a strip `width` pixels wide */
    public static Profile line(PixelSource src, double x0, double y0, double x1, double y1, int width) {
        if (Math.abs(x1 - x0) > 1e-9 && Math.abs(y1 - y0) > 1e-9 && Math.hypot(x1 - x0, y1 - y0) >= 2) {
            Profile p = strip(src, x0, y0, x1, y1, Math.max(1, width), false);
            p.fromLine = true;
            return p;
        }
        Profile p = new Profile();
        p.fromLine = true;
        p.x0 = x0; p.y0 = y0; p.x1 = x1; p.y1 = y1;
        p.width = Math.max(1, width);
        double L = p.length();
        boolean horizontal = Math.abs(x1 - x0) >= Math.abs(y1 - y0);
        double start = horizontal ? x0 : y0, end = horizontal ? x1 : y1;
        int size = horizontal ? src.width() : src.height();
        int first = Math.max(0, (int) Math.ceil(Math.min(start, end) - 0.5));
        int last = Math.min(size - 1, (int) Math.floor(Math.max(start, end) - 0.5));
        int n = last - first + 1;
        if (n < 2) throw new IllegalArgumentException("剖面太短，至少需要两个图内像素中心");
        double cross = horizontal ? y0 : x0;
        double low = cross - p.width / 2.0, high = cross + p.width / 2.0;
        int j0 = Math.max(0, (int) Math.floor(low));
        int j1 = Math.min(horizontal ? src.height() : src.width(), (int) Math.ceil(high));
        if (j0 >= j1) throw new IllegalArgumentException("剖面线不在图像范围内");
        p.pos = new double[n];
        p.val = new double[n];
        for (int k = 0; k < n; k++) {
            if ((k & 31) == 0) Progress.check();
            int i = end >= start ? first + k : last - k;
            double sum = 0, weight = 0;
            for (int j = j0; j < j1; j++) {
                double overlap = Math.min(high, j + 1) - Math.max(low, j);
                sum += overlap * (horizontal ? src.value(i, j) : src.value(j, i));
                weight += overlap;
            }
            p.pos[k] = Math.abs(i + 0.5 - start);
            p.val[k] = sum / weight;
        }
        p.ix0 = x0; p.iy0 = y0; p.ix1 = x1; p.iy1 = y1;
        return p;
    }

    /** profile across a rectangle: the direction is chosen automatically (perpendicular to the bars) */
    public static Profile rect(PixelSource src, Rectangle r) {
        Profile p = new Profile();
        p.fromLine = false;
        p.rect = new Rectangle(r);
        double gx = 0, gy = 0;
        for (int y = r.y; y < r.y + r.height - 1; y++) {
            Progress.check();
            for (int x = r.x; x < r.x + r.width - 1; x++) {
                double v = src.value(x, y);
                gx += Math.abs(src.value(x + 1, y) - v);
                gy += Math.abs(src.value(x, y + 1) - v);
            }
        }
        // intensity changing along x means the bars run vertically, so the profile runs along x
        p.alongX = gx >= gy;
        int n = p.alongX ? r.width : r.height;
        int m = p.alongX ? r.height : r.width;
        p.width = m;
        p.pos = new double[n];
        p.val = new double[n];
        for (int k = 0; k < n; k++) {
            if ((k & 31) == 0) Progress.check();
            double sum = 0;
            for (int j = 0; j < m; j++)
                sum += p.alongX ? src.value(r.x + k, r.y + j) : src.value(r.x + j, r.y + k);
            p.pos[k] = k + 0.5;
            p.val[k] = sum / m;
        }
        if (p.alongX) { p.x0 = r.x; p.y0 = r.y + r.height / 2.0; p.x1 = r.x + r.width; p.y1 = p.y0; }
        else { p.x0 = r.x + r.width / 2.0; p.y0 = r.y; p.x1 = p.x0; p.y1 = r.y + r.height; }
        p.ix0 = p.x0; p.iy0 = p.y0; p.ix1 = p.x1; p.iy1 = p.y1;
        return p;
    }

    /** a line drawn in a straightened view: mapped back to the image and read without interpolation */
    public static Profile viewLine(PixelSource src, ViewTransform vt, double x0, double y0, double x1, double y1, int width) {
        if (vt == null || vt.isIdentity()) return line(src, x0, y0, x1, y1, width);
        Point2D.Double a = vt.toImage(x0, y0), b = vt.toImage(x1, y1);
        Profile p = strip(src, a.x, a.y, b.x, b.y, Math.max(1, width), false);
        p.fromLine = true;
        p.x0 = x0; p.y0 = y0; p.x1 = x1; p.y1 = y1;
        p.viewAngleDeg = vt.angleDeg;
        return p;
    }

    /**
     * A rectangle drawn in a straightened view (axis-parallel there, turned in the image). The profile
     * runs across the bars: the direction with the stronger intensity changes, as for {@link #rect}.
     */
    public static Profile viewRect(PixelSource src, ViewTransform vt, Rectangle r) {
        if (vt == null || vt.isIdentity()) return rect(src, r);
        double a = Math.toRadians(vt.angleDeg), ca = Math.cos(a), sa = Math.sin(a);
        Rectangle bb = vt.imageBounds(new java.awt.geom.Rectangle2D.Double(r.x, r.y, r.width, r.height));
        double ex = 0, ey = 0;
        int W = src.width(), H = src.height();
        for (int y = Math.max(1, bb.y); y < Math.min(H - 1, bb.y + bb.height); y++) {
            Progress.check();
            for (int x = Math.max(1, bb.x); x < Math.min(W - 1, bb.x + bb.width); x++) {
                Point2D.Double v = vt.toView(x + 0.5, y + 0.5);
                if (!r.contains(v)) continue;
                double gx = src.value(x + 1, y) - src.value(x - 1, y), gy = src.value(x, y + 1) - src.value(x, y - 1);
                ex += Math.abs(gx * ca + gy * sa);      // change along the view's x axis
                ey += Math.abs(-gx * sa + gy * ca);     // change along the view's y axis
            }
        }
        boolean alongX = ex >= ey;
        double vx0, vy0, vx1, vy1, width;
        if (alongX) { vx0 = r.x; vy0 = r.y + r.height / 2.0; vx1 = r.x + r.width; vy1 = vy0; width = r.height; }
        else { vx0 = r.x + r.width / 2.0; vy0 = r.y; vx1 = vx0; vy1 = r.y + r.height; width = r.width; }
        Point2D.Double p0 = vt.toImage(vx0, vy0), p1 = vt.toImage(vx1, vy1);
        Profile p = strip(src, p0.x, p0.y, p1.x, p1.y, width, true);
        p.fromLine = false;
        p.rect = new Rectangle(r);
        p.alongX = alongX;
        p.x0 = vx0; p.y0 = vy0; p.x1 = vx1; p.y1 = vy1;
        p.viewAngleDeg = vt.angleDeg;
        return p;
    }

    /**
     * Profile along the axis (x0,y0)→(x1,y1), image coordinates, by projection: every pixel whose centre
     * lies in the strip |t| ≤ width/2 adds its raw value to the bin of its axis coordinate s, and each bin
     * is placed at the mean s of its pixels. 0.5-px bins when the tilt spreads the pixels over enough
     * sub-pixel phases (as in the slanted-edge method), else 1-px bins.
     * centred = true: bins [kΔ, (k+1)Δ) covering [0, L); false: bins centred on kΔ, k = 0 … L/Δ.
     */
    static Profile strip(PixelSource src, double x0, double y0, double x1, double y1, double width, boolean centred) {
        double L = Math.hypot(x1 - x0, y1 - y0);
        if (L < 1) throw new IllegalArgumentException("剖面太短");
        double ux = (x1 - x0) / L, uy = (y1 - y0) / L, nx = -uy, ny = ux, hw = width / 2.0;
        int W = src.width(), H = src.height();
        // bounding box of the strip's four corners, one pixel of margin
        double bx0 = Math.min(x0, x1) - Math.abs(nx) * hw - 1, bx1 = Math.max(x0, x1) + Math.abs(nx) * hw + 1;
        double by0 = Math.min(y0, y1) - Math.abs(ny) * hw - 1, by1 = Math.max(y0, y1) + Math.abs(ny) * hw + 1;
        int ia = Math.max(0, (int) Math.floor(bx0)), ib = Math.min(W - 1, (int) Math.ceil(bx1));
        int ja = Math.max(0, (int) Math.floor(by0)), jb = Math.min(H - 1, (int) Math.ceil(by1));
        for (double d : new double[]{0.5, 1}) {
            int nb = centred ? (int) Math.floor(L / d + 1e-9) : (int) Math.floor(L / d + 1e-9) + 1;
            if (nb < 2) continue;
            double[] sum = new double[nb], ssum = new double[nb];
            int[] cnt = new int[nb];
            for (int j = ja; j <= jb; j++) {
                if ((j & 31) == 0) Progress.check();
                double cy = j + 0.5 - y0;
                for (int i = ia; i <= ib; i++) {
                    double cx = i + 0.5 - x0;
                    double t = cx * nx + cy * ny;
                    if (t < -hw || t > hw) continue;
                    double sp = cx * ux + cy * uy;
                    int k = centred ? (int) Math.floor(sp / d) : (int) Math.floor(sp / d + 0.5);
                    if (sp < (centred ? 0 : -d / 2) || k < 0 || k >= nb) continue;
                    sum[k] += src.value(i, j); ssum[k] += sp; cnt[k]++;
                }
            }
            // 0.5-px bins only when (nearly) all of them are well filled; judged on the bins whose
            // whole slice of the strip lies inside the image, so a selection running off the edge does not count
            if (d < 1) {
                boolean[] in = new boolean[nb];
                int interior = 0, sparse = 0;
                long total = 0;
                for (int k = 1; k < nb - 1; k++) {
                    double sc = centred ? (k + 0.5) * d : k * d;
                    double cx = x0 + ux * sc, cy = y0 + uy * sc;
                    in[k] = inside(cx + nx * hw, cy + ny * hw, W, H) && inside(cx - nx * hw, cy - ny * hw, W, H);
                    if (in[k]) { interior++; total += cnt[k]; }
                }
                if (interior < 4) continue;
                double mean = (double) total / interior;
                for (int k = 1; k < nb - 1; k++) if (in[k] && cnt[k] < Math.max(2, 0.3 * mean)) sparse++;
                if (sparse > 0.01 * interior) continue;
            }
            Profile p = new Profile();
            p.projected = true;
            p.binPx = d;
            p.width = (int) Math.round(width);
            p.x0 = x0; p.y0 = y0; p.x1 = x1; p.y1 = y1;
            p.ix0 = x0; p.iy0 = y0; p.ix1 = x1; p.iy1 = y1;
            int filled = 0;
            for (int k = 0; k < nb; k++) if (cnt[k] > 0) filled++;
            if (filled < 2) throw new IllegalArgumentException("剖面线不在图像范围内");
            p.pos = new double[filled];
            p.val = new double[filled];
            int q = 0;
            for (int k = 0; k < nb; k++) {
                if (cnt[k] == 0) continue;
                p.pos[q] = ssum[k] / cnt[k];
                p.val[q] = sum[k] / cnt[k];
                q++;
            }
            return p;
        }
        throw new IllegalArgumentException("剖面太短");
    }

    private static boolean inside(double x, double y, int w, int h) { return x >= 1 && y >= 1 && x <= w - 1 && y <= h - 1; }

    /** bilinear interpolation; pixel centres sit at (i + 0.5, j + 0.5) */
    static double bilinear(PixelSource s, double x, double y) {
        double xc = x - 0.5, yc = y - 0.5;
        int w = s.width(), h = s.height();
        if (xc < 0) xc = 0; if (yc < 0) yc = 0;
        if (xc > w - 1) xc = w - 1; if (yc > h - 1) yc = h - 1;
        int i = (int) Math.floor(xc), j = (int) Math.floor(yc);
        if (i >= w - 1) i = w - 2; if (j >= h - 1) j = h - 2;
        if (i < 0) i = 0; if (j < 0) j = 0;
        double fx = xc - i, fy = yc - j;
        if (w == 1) { fx = 0; } if (h == 1) { fy = 0; }
        int i1 = Math.min(i + 1, w - 1), j1 = Math.min(j + 1, h - 1);
        double a = s.value(i, j), b = s.value(i1, j), c = s.value(i, j1), d = s.value(i1, j1);
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
    }
}
