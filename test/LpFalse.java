import resstudio.core.*; import java.util.*;
public class LpFalse {
    public static void main(String[] a) {
        int[] widths = {1, 5, 20, 60};
        for (double sigma : new double[]{0.8, 1.2}) for (double noise : new double[]{1.0, 3.0}) for (int w : widths)
            for (long seed = 1; seed <= 6; seed++) {
                CardGen c = CardGen.make(900, 420, 0.05, sigma, noise, 0, seed * 7919);
                double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
                Profile p = Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, w);
                LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
                List<LinePairAnalyzer.Group> gs = r.groups;
                for (int gi = 0; gi < gs.size(); gi++) { LinePairAnalyzer.Group g = gs.get(gi);
                    double cmm = (p.x0 + g.centre()) * c.pixelMm, near = Double.NaN;
                    for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) near = t[2];
                    if (!Double.isNaN(near)) continue;
                    StringBuilder sb = new StringBuilder();
                    for (LinePairAnalyzer.Extremum e : g.extrema) sb.append(String.format("[%s %.1fmm v=%.0f sp=%.1f] ", e.max ? "M" : "m", (p.x0 + e.pos) * c.pixelMm, e.val, e.span));
                    String prev = gi > 0 ? String.format("%.2f", gs.get(gi-1).freqCyc / c.pixelMm) : "-", next = gi < gs.size()-1 ? String.format("%.2f", gs.get(gi+1).freqCyc / c.pixelMm) : "-";
                    System.out.printf("σ=%.1f n×%.0f w=%d seed=%d FALSE %.2f lp/mm n=%d swing/noise=%.1f prev=%s next=%s :: %s%n", sigma, noise, w, seed, g.freqCyc / c.pixelMm, g.extrema.size(), g.swing / r.noise, prev, next, sb);
                }
            }
    }
}
