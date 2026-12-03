package resstudio.ui;
import javax.swing.*; import java.awt.*; import java.awt.geom.Line2D; import java.io.File; import javax.imageio.ImageIO;
public class UiLp {
    static MainFrame f;
    public static void main(String[] a) throws Exception {
        boolean dark = a.length > 2 && a[2].equals("dark");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });
        java.util.prefs.Preferences.userRoot().node("resstudio").clear(); java.util.prefs.Preferences.userRoot().node("mtfstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(dark));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(a[0])));
        Thread.sleep(2500);
        double y = Math.floor(a.length > 3 ? Double.parseDouble(a[3]) : 310) + 0.5;
        SwingUtilities.invokeAndWait(() -> f.lp.setLineForTest(new Line2D.Double(60.5, y, 960.5, y), 40));
        Thread.sleep(600);
        SwingUtilities.invokeAndWait(() -> f.lp.setSpec("1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10"));
        Thread.sleep(600);
        print();
        shot(a[1] + "_profile.png");
        SwingUtilities.invokeAndWait(() -> f.lp.selectTab(1)); shot(a[1] + "_ctf.png");
        SwingUtilities.invokeAndWait(() -> f.lp.selectTab(2)); shot(a[1] + "_table.png");
        SwingUtilities.invokeAndWait(() -> f.lp.selectTab(0));
        System.exit(0);
    }
    static void print() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            resstudio.core.LinePairAnalyzer.Result r = f.lp.result();
            if (r == null) { System.out.println("no result"); return; }
            System.out.printf("groups=%d limit=%.2f%s highest=%.2f units=%s warnings=%s%n", r.groups.size(), r.limit, r.limitIsLowerBound ? "+" : "", r.highest, r.lpUnits ? "lp/mm" : "c/p", r.warnings);
        });
    }
    static void shot(String out) throws Exception {
        Thread.sleep(700);
        Rectangle b = f.getBounds();
        ImageIO.write(new Robot().createScreenCapture(b), "png", new File(out));
        System.out.println("saved " + out);
    }
}
