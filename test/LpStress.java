import resstudio.core.*; import java.util.*;
public class LpStress {
    public static void main(String[] a) {
        int[] widths = {1, 5, 20, 60};
        for (double sigma : new double[]{0.8, 1.2}) for (double noise : new double[]{1.0, 3.0}) for (int w : widths) {
            int falseG = 0, found = 0, freqBad = 0, runs = 0; double maxErr = 0;
            for (long seed = 1; seed <= 6; seed++) {
                CardGen c = CardGen.make(900, 420, 0.05, sigma, noise, 0, seed * 7919);
                double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
                Profile p = Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, w);
                LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
                LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.1);
                runs++;
                for (LinePairAnalyzer.Group g : r.groups) {
                    double cmm = (p.x0 + g.centre()) * c.pixelMm, near = Double.NaN;
                    for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) near = t[2];
                    if (Double.isNaN(near)) { falseG++; continue; }
                    found++;
                    double fl = g.freqCyc / c.pixelMm, err = Math.abs(fl - near) / near;
                    if (near <= 5) maxErr = Math.max(maxErr, err);
                    if (err > 0.12) freqBad++;
                }
            }
            System.out.printf("σ=%.1f noise×%.0f width=%2d: groups/run=%.1f  false=%d  freq>12%%=%d  max err (≤5 lp/mm)=%.1f%%%n", sigma, noise, w, found / (double) runs, falseG, freqBad, maxErr * 100);
        }
    }
}
