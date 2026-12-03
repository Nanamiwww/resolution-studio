import resstudio.core.*; import java.util.*;
public class FreqBias {
    public static void main(String[] a) {
        for (double sigma : new double[]{0.7, 1.0, 1.5}) {
            CardGen c = CardGen.make(900, 420, 0.05, sigma, 0.0, 0, 11);
            double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
            Profile p = Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, 60);
            LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
            System.out.println("sigma=" + sigma);
            for (LinePairAnalyzer.Group g : r.groups) {
                List<LinePairAnalyzer.Extremum> e = g.extrema; int n = e.size();
                double all = 2 * (e.get(n-1).pos - e.get(0).pos) / (n - 1);
                double inner = n >= 5 ? 2 * (e.get(n-2).pos - e.get(1).pos) / (n - 3) : Double.NaN;
                // same-type spacing: average distance between consecutive extrema of the same kind
                double s = 0; int k = 0; for (int i = 0; i + 2 < n; i++) { s += e.get(i+2).pos - e.get(i).pos; k++; }
                double same = s / k;
                double avg = (all + inner) / 2;
                double nearest = Double.NaN; double cmm = (p.x0 + g.centre()) * c.pixelMm;
                for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) nearest = t[2];
                if (Double.isNaN(nearest)) { System.out.printf("  (no truth group at %.2f mm: false group, n=%d)%n", cmm, n); continue; }
                double tp = 1 / (nearest * c.pixelMm);
                System.out.printf("  true %4.1f  n=%d  all %+5.1f%%  inner %+5.1f%%  same %+5.1f%%  avg %+5.1f%%%n", nearest, n,
                    (tp/all - 1) * 100, (tp/inner - 1) * 100, (tp/same - 1) * 100, (tp/avg - 1) * 100);
            }
        }
    }
}
