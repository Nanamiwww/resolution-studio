package resstudio.ui;
import javax.swing.*; import java.awt.*; import java.awt.geom.Line2D; import java.io.File; import javax.imageio.ImageIO;
/** edge-mode regression + the edge curves overlaid on the line-pair CTF chart */
public class UiEdge {
    static MainFrame f;
    public static void main(String[] a) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });
        java.util.prefs.Preferences.userRoot().node("resstudio").clear(); java.util.prefs.Preferences.userRoot().node("mtfstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(false));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.openFile(new File("/tmp/mtftest/edge.tif")));
        Thread.sleep(2500);
        SwingUtilities.invokeAndWait(() -> { f.edge.selectRoi(new Rectangle(350, 120, 160, 260)); f.edge.saveCurrent("#1 水平向"); });
        SwingUtilities.invokeAndWait(() -> { f.edge.selectRoi(new Rectangle(600, 270, 240, 120)); f.edge.saveCurrent("#2 垂直向"); });
        SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(360, 400, 150, 240)));
        Thread.sleep(600);
        System.out.println("edge: angle=" + f.edge.currentResult().angleDeg + " mtf50=" + f.edge.currentResult().mtf50 + " (MTF Studio 1.0 gave 0.16428)");
        shot("/tmp/rstest/edge_light.png");
        // now a line-pair card in the same session: the CTF chart overlays the edge curves
        SwingUtilities.invokeAndWait(() -> f.openFile(new File("/tmp/rstest/lp_card.tif")));
        Thread.sleep(2500);
        SwingUtilities.invokeAndWait(() -> { f.setMode(f.lp); f.lp.setLineForTest(new Line2D.Double(60.5, 300.5, 960.5, 300.5), 40); f.lp.setSpec("1 1.5 2 2.5 3 3.5 4 5 6 7 8 9 10"); f.lp.selectTab(1); });
        Thread.sleep(800);
        shot("/tmp/rstest/lp_ctf_with_edge.png");
        System.exit(0);
    }
    static void shot(String out) throws Exception {
        Thread.sleep(700);
        ImageIO.write(new Robot().createScreenCapture(f.getBounds()), "png", new File(out));
        System.out.println("saved " + out);
    }
}
