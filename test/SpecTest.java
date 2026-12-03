import resstudio.core.*;
public class SpecTest {
    public static void main(String[] a) {
        double[] spec = LinePairAnalyzer.parseSpec("1, 1.5，2、2.5 3;3.5 4 5 6 7 8 9 10");
        System.out.println("parsed: " + java.util.Arrays.toString(spec));
        for (double sigma : new double[]{0.7, 1.0, 1.5}) {
            CardGen c = CardGen.make(900, 420, 0.05, sigma, 1.0, 0, 5);
            double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
            Profile p = Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, 40);
            LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
            double est = LinePairAnalyzer.estimatePixelMm(r, spec);
            LinePairAnalyzer.assignNominal(r, spec, c.pixelMm);
            LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
            StringBuilder sb = new StringBuilder();
            for (LinePairAnalyzer.Group g : r.groups) sb.append(String.format("%.2f→%s  ", g.freqCyc / c.pixelMm, Double.isNaN(g.nominalLpMm) ? "?" : String.valueOf(g.nominalLpMm)));
            System.out.printf("σ=%.1f est pixel=%.2f µm (true 50)  limit=%.2f%s lp/mm  %s%n", sigma, est * 1000, r.limit, r.limitIsLowerBound ? "+" : "", sb);
        }
        // wrong pixel size: groups should still align and a warning should appear
        CardGen c = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 5);
        double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, 40), 4.5);
        LinePairAnalyzer.assignNominal(r, spec, 0.055);
        LinePairAnalyzer.evaluate(r, 0.055, true, 0.10);
        System.out.println("pixel entered 55 µm (true 50): warnings=" + r.allWarnings());
    }
}
