package resstudio.ui;
import javax.swing.*; import java.awt.*; import java.awt.geom.Line2D; import java.io.File; import javax.imageio.ImageIO;
/** pixel size unknown → estimate from card values; rectangle tool; manual group; delete group; dark mode */
public class UiLp2 {
    static MainFrame f;
    public static void main(String[] a) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });
        java.util.prefs.Preferences.userRoot().node("resstudio").clear(); java.util.prefs.Preferences.userRoot().node("mtfstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(true));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        SwingUtilities.invokeAndWait(() -> f.openFile(new File("/tmp/rstest/lp_nocal.tif")));
        Thread.sleep(2500);
        SwingUtilities.invokeAndWait(() -> f.lp.setLineForTest(new Line2D.Double(60.5, 300.5, 960.5, 300.5), 30));
        SwingUtilities.invokeAndWait(() -> f.lp.setSpec("1 1.5 2 2.5 3 3.5 4 5 6 7 8 9 10"));
        Thread.sleep(800);
        UiLp.f = f; UiLp.print();
        shot("/tmp/rstest/lp2_estimate.png");
        // rectangle tool over three groups
        SwingUtilities.invokeAndWait(() -> f.lp.importRect(new Rectangle(70, 220, 330, 150)));
        Thread.sleep(600);
        UiLp.print();
        // back to the line, delete one group, add one manually over 7 lp/mm region (positions in px since pixel unknown)
        SwingUtilities.invokeAndWait(() -> f.lp.setLineForTest(new Line2D.Double(60.5, 300.5, 960.5, 300.5), 30));
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> f.pixelModel.setValue(50.0));
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> f.lp.addManualGroupForTest(24.3, 25.3)); // mm (7 lp/mm group)
        Thread.sleep(500);
        UiLp.print();
        SwingUtilities.invokeAndWait(() -> f.lp.selectTab(1));
        shot("/tmp/rstest/lp2_ctf_dark.png");
        System.exit(0);
    }
    static void shot(String out) throws Exception {
        Thread.sleep(700);
        ImageIO.write(new Robot().createScreenCapture(f.getBounds()), "png", new File(out));
        System.out.println("saved " + out);
    }
}
