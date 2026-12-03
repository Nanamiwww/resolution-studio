import resstudio.core.*; import resstudio.io.*; import java.io.File;
public class LpExport {
    public static void main(String[] a) throws Exception {
        LoadedImage li = ImageOpener.open(new File("/tmp/rstest/lp_card.tif"));
        Profile p = Profile.line(li, 60.5, 300.5, 960.5, 300.5, 40);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        double px = li.calibratedPixelSizeMm();
        LinePairAnalyzer.assignNominal(r, LinePairAnalyzer.parseSpec("1 1.5 2 2.5 3 3.5 4 5 6 7 8 9 10"), px);
        LinePairAnalyzer.evaluate(r, px, true, 0.10);
        Exporter.profileCsv(new File("/tmp/rstest/profile.csv"), r, px, li.name);
        Exporter.groupsCsv(new File("/tmp/rstest/groups.csv"), r, px, li.name, "CTF ≥ 10%");
        System.out.println(Exporter.lpSummary(r, px, li.name, "CTF ≥ 10%"));
    }
}
