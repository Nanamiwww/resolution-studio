package resstudio.ui;

import resstudio.core.ViewTransform;
import resstudio.io.Exporter;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** UI walk-through of the straightened line-pair view */
public class UiStraighten {
    static MainFrame f;

    public static void main(String[] a) throws Exception {
        final String dir = a[0], out = a[1];
        new File(out).mkdirs();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });
        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(false));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        // 1. a card tilted by 4°: straightened automatically on opening
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(dir + "/lp_tilt_4.tif")));
        Thread.sleep(2500);
        status("after open (4°)");
        shot(out + "/1_open_tilted.png");
        // 2. a horizontal line across the bars in the straightened view (bar band centre ≈ y 297 in the card frame)
        SwingUtilities.invokeAndWait(() -> {
            ViewTransform v = f.view();
            double dx = (v.viewW - 1000) / 2.0, dy = (v.viewH - 460) / 2.0;
            f.lp.setLineForTest(new Line2D.Double(60.5 + dx, 297.5 + dy, 960.5 + dx, 297.5 + dy), 40);
            f.lp.setSpec("1 1.5 2 2.5 3 3.5 4 5 6 7 8 9 10");
        });
        Thread.sleep(1200);
        shot(out + "/2_line_straightened.png");
        SwingUtilities.invokeAndWait(() -> {
            try {
                File csv = new File(out + "/profile.csv");
                Exporter.profileCsv(csv, f.lp.resultForTest(), f.pixelMm(), "lp_tilt_4.tif");
                String txt = new String(Files.readAllBytes(csv.toPath()), StandardCharsets.UTF_8);
                for (String line : txt.split("\n")) { if (line.startsWith("位置")) break; System.out.println("   csv: " + line.trim()); }
            } catch (Exception e) { e.printStackTrace(); }
            System.out.println("groups: " + f.lp.resultForTest().groups.size() + "  limit " + f.lp.resultForTest().limit);
        });
        // 3. toggle back to the original orientation: the line follows the card
        SwingUtilities.invokeAndWait(() -> f.toggleStraighten());
        Thread.sleep(1200);
        status("after restore");
        shot(out + "/3_restored.png");
        System.out.println("groups (restored): " + f.lp.resultForTest().groups.size() + "  limit " + f.lp.resultForTest().limit);
        SwingUtilities.invokeAndWait(() -> f.toggleStraighten());
        Thread.sleep(1200);
        status("after straighten again");
        // 4. edge mode keeps the original orientation
        SwingUtilities.invokeAndWait(() -> f.setMode(f.edge));
        Thread.sleep(1000);
        shot(out + "/4_edge_mode.png");
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        Thread.sleep(1000);
        // 5. rectangle tool in the straightened view
        SwingUtilities.invokeAndWait(() -> {
            f.lp.setToolForTest(ImageViewer.TOOL_RECT);
            ViewTransform v = f.view();
            double dx = (v.viewW - 1000) / 2.0, dy = (v.viewH - 460) / 2.0;
            f.viewer.setRoi(new Rectangle((int) (60 + dx), (int) (260 + dy), 900, 80));
            f.lp.roiChanged(f.viewer.getRoi(), true);
        });
        Thread.sleep(1200);
        shot(out + "/5_rect_straightened.png");
        System.out.println("groups (rect): " + f.lp.resultForTest().groups.size() + "  limit " + f.lp.resultForTest().limit
                + "  alongX " + f.lp.resultForTest().profile.alongX + "  bin " + f.lp.resultForTest().profile.binPx);
        // 6. dark theme, and an untilted card (no straightening)
        SwingUtilities.invokeAndWait(() -> f.toggleTheme());
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(dir + "/lp_tilt_m12.tif")));
        Thread.sleep(2500);
        status("after open (-12°)");
        shot(out + "/6_dark_m12.png");
        SwingUtilities.invokeAndWait(() -> f.toggleTheme());
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(dir + "/lp_tilt_0.tif")));
        Thread.sleep(2500);
        status("after open (0°)");
        System.exit(0);
    }

    static void status(String when) throws Exception {
        final String[] s = new String[1];
        SwingUtilities.invokeAndWait(() -> s[0] = f.statusForTest());
        System.out.println(when + ": " + s[0] + "  | view " + f.view().angleDeg + "°");
    }

    static void shot(String path) throws Exception {
        Thread.sleep(600);
        Point p = f.getContentPane().getLocationOnScreen();
        Rectangle r = new Rectangle(p, f.getContentPane().getSize());
        ImageIO.write(new Robot().createScreenCapture(r), "png", new File(path));
        System.out.println("saved " + path);
    }
}
