import resstudio.core.*; import java.util.*;
public class LpTest {
    static PixelSource src(final CardGen c) { return new PixelSource() { public int width(){return c.w;} public int height(){return c.h;} public float getf(int x,int y){return c.data[y*c.w+x];} }; }
    public static void run(String name, double sigma, double noise, int lineWidth, double sens, double tilt, boolean rect) {
        CardGen c = CardGen.make(900, 420, 0.05, sigma, noise, tilt, 11);
        double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
        Profile p = rect ? Profile.rect(src(c), new java.awt.Rectangle(40, (int)(ymid-40), 820, 80))
                         : Profile.line(src(c), 40.5, ymid, 860.5, ymid, lineWidth);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, sens);
        LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
        double refTheory = CardGen.ctfTheory(1 * c.pixelMm, sigma);
        System.out.printf("== %s: noise=%.2f delta=%.1f groups=%d limit=%.2f%s highest=%.2f warnings=%s%n", name, r.noise, r.delta, r.groups.size(), r.limit, r.limitIsLowerBound?"(>=)":"", r.highest, r.warnings);
        for (LinePairAnalyzer.Group g : r.groups) {
            double fl = g.freqCyc / c.pixelMm; // lp/mm
            double near = Double.NaN; double cmm = (p.x0 + (p.alongX || p.fromLine ? g.centre() : 0)) * c.pixelMm;
            for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) near = t[2];
            if (Double.isNaN(near)) { System.out.printf("  !! FALSE GROUP at %.2f mm  %.2f lp/mm lines=%d n=%d swing=%.0f (%.1f x noise)%n", cmm, fl, g.lines, g.extrema.size(), g.swing, g.swing / r.noise); continue; }
            double th = CardGen.ctfTheory(near * c.pixelMm, sigma) / refTheory;
            System.out.printf("  %5.2f lp/mm (true %4.1f, err %+5.1f%%) n=%d sw/noise=%5.1f lines=%d  max=%7.0f min=%7.0f  C=%.3f  CTF=%.3f (theory %.3f)  MTFc=%.3f %s%n",
                fl, near, (fl - near) / near * 100, g.extrema.size(), g.swing / Math.max(1e-9, r.noise), g.lines, g.meanMax, g.meanMin, g.contrast, g.ctf, th, g.mtfColtman, g.noteText());
        }
    }
    public static void main(String[] a) {
        run("clean σ=1.0, width 60", 1.0, 0.0, 60, 4.5, 0, false);
        run("noisy σ=1.0, width 60", 1.0, 1.0, 60, 4.5, 0, false);
        run("noisy σ=1.0, width 1", 1.0, 1.0, 1, 4.5, 0, false);
        run("noisy σ=0.7, rect", 0.7, 1.0, 1, 4.5, 0, true);
        run("noisy σ=1.5, width 40", 1.5, 1.0, 40, 4.5, 0, false);
    }
}
