import resstudio.core.*;
import java.util.*;

/**
 * Tilted line-pair cards: angle detection accuracy, and the CTF read in a straightened view
 * (projection, no interpolation) compared with the untilted card, with theory, with the old
 * bilinear sampling along a perpendicular line, and with doing nothing (horizontal line on a tilted card).
 */
public class StraightenTest {
    static PixelSource src(final CardGen c) {
        return new PixelSource() {
            public int width() { return c.w; } public int height() { return c.h; }
            public float getf(int x, int y) { return c.data[y * c.w + x]; }
        };
    }

    /** the pre-1.2 way: bilinear samples along the line, averaged over `width` parallel lines */
    static Profile bilinearLine(PixelSource src, double x0, double y0, double x1, double y1, int width) {
        Profile p = new Profile();
        p.fromLine = true; p.x0 = x0; p.y0 = y0; p.x1 = x1; p.y1 = y1; p.width = width;
        double L = Math.hypot(x1 - x0, y1 - y0); int n = (int) Math.floor(L) + 1;
        double ux = (x1 - x0) / L, uy = (y1 - y0) / L, nx = -uy, ny = ux;
        p.pos = new double[n]; p.val = new double[n];
        for (int k = 0; k < n; k++) {
            double cx = x0 + ux * k, cy = y0 + uy * k, s = 0;
            for (int j = 0; j < width; j++) { double o = j - (width - 1) / 2.0; s += bil(src, cx + nx * o, cy + ny * o); }
            p.pos[k] = k; p.val[k] = s / width;
        }
        return p;
    }
    static double bil(PixelSource s, double x, double y) {
        double xc = x - 0.5, yc = y - 0.5; int i = (int) Math.floor(xc), j = (int) Math.floor(yc);
        i = Math.max(0, Math.min(s.width() - 2, i)); j = Math.max(0, Math.min(s.height() - 2, j));
        double fx = xc - i, fy = yc - j;
        return (s.getf(i, j) * (1 - fx) + s.getf(i + 1, j) * fx) * (1 - fy) + (s.getf(i, j + 1) * (1 - fx) + s.getf(i + 1, j + 1) * fx) * fy;
    }

    static Map<Double, double[]> groups(Profile p, CardGen c, double sigma, double offX) {
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
        Map<Double, double[]> m = new TreeMap<>();
        for (LinePairAnalyzer.Group g : r.groups) {
            double cmm = (40.5 + g.centre()) * c.pixelMm;
            double near = Double.NaN;
            for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) near = t[2];
            if (Double.isNaN(near)) { m.put(-cmm, new double[]{g.freqCyc / c.pixelMm, g.ctf, 1}); continue; }
            m.put(near, new double[]{g.freqCyc / c.pixelMm, g.ctf, 0});
        }
        return m;
    }

    public static void main(String[] a) {
        double sigma = 1.0, noise = 1.0, px = 0.05;
        int W = 900, H = 420, width = 40;
        CardGen c0 = CardGen.make(W, H, px, sigma, noise, 0, 7);
        double ymid = Math.floor((c0.barY0mm + c0.barY1mm) / 2 / px) + 0.5;
        Map<Double, double[]> ref = groups(Profile.line(src(c0), 40.5, ymid, 860.5, ymid, width), c0, sigma, 0);
        double refT = CardGen.ctfTheory(1 * px, sigma);
        System.out.println("untilted reference (exact pixels):");
        for (Map.Entry<Double, double[]> e : ref.entrySet())
            System.out.printf("   %4.1f lp/mm  f=%.3f  CTF=%.3f  theory=%.3f%n", e.getKey(), e.getValue()[0], e.getValue()[1], CardGen.ctfTheory(e.getKey() * px, sigma) / refT);

        double[] tilts = {0.15, 0.4, -0.8, 1.5, 3, -5, 8, 20, 33, 44};
        for (double t : tilts) {
            CardGen c = CardGen.make(W, H, px, sigma, noise, t, 7);
            PixelSource s = src(c);
            long t0 = System.nanoTime();
            Straightener.Result d = Straightener.detect(s, null);
            long ms = (System.nanoTime() - t0) / 1000000;
            double expect = t; while (expect > 45) expect -= 90; while (expect <= -45) expect += 90;
            ViewTransform vt = ViewTransform.straightened(W, H, d.angleDeg);
            double dx = (vt.viewW - W) / 2.0, dy = (vt.viewH - H) / 2.0;
            Profile ps = Profile.viewLine(s, vt, 40.5 + dx, ymid + dy, 860.5 + dx, ymid + dy, width);
            // the same perpendicular line in image coordinates, read the old way (bilinear)
            java.awt.geom.Point2D.Double p0 = vt.toImage(40.5 + dx, ymid + dy), p1 = vt.toImage(860.5 + dx, ymid + dy);
            Profile pb = bilinearLine(s, p0.x, p0.y, p1.x, p1.y, width);
            // doing nothing: a horizontal line through the card centre on the tilted image
            Profile pn = Profile.line(s, 40.5, ymid, 860.5, ymid, width);
            Map<Double, double[]> gs = groups(ps, c, sigma, 0), gb = groups(pb, c, sigma, 0), gn = groups(pn, c, sigma, 0);
            System.out.printf("%ntilt %+5.1f deg: detected %+6.2f (coarse %+6.2f, error %+.3f, coherence %.2f, %d edge px, %d ms); bins %.1f px%n",
                    t, d.angleDeg, d.coarseDeg, d.angleDeg - expect, d.coherence, d.edgePixels, ms, ps.binPx);
            System.out.println("   lp/mm   ref CTF | straightened: f      CTF   | old bilinear CTF | no correction CTF");
            for (double f : c0.truth.stream().mapToDouble(q -> q[2]).toArray()) {
                double[] r0 = ref.get(f), r1 = gs.get(f), r2 = gb.get(f), r3 = gn.get(f);
                if (r0 == null && r1 == null) continue;
                System.out.printf("   %4.1f    %6s  |  %6s  %6s  |   %6s         |   %6s%n", f,
                        r0 == null ? "—" : String.format("%.3f", r0[1]),
                        r1 == null ? "—" : String.format("%.3f", r1[0]), r1 == null ? "—" : String.format("%.3f", r1[1]),
                        r2 == null ? "—" : String.format("%.3f", r2[1]), r3 == null ? "—" : String.format("%.3f", r3[1]));
            }
            long falseG = gs.values().stream().filter(v -> v[2] > 0).count();
            if (falseG > 0) System.out.println("   !! false groups in straightened profile: " + falseG);
        }
    }
}
