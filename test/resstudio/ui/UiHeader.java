package resstudio.ui;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;

/** Screenshots of the header (and the whole window) in light / dark mode and at the minimum width. */
public class UiHeader {
    static MainFrame f;

    public static void main(String[] a) throws Exception {
        final String out = a.length > 0 ? a[0] : "/tmp/hdr/shots";
        new File(out).mkdirs();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });
        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(false));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.openFile(new File("/tmp/hdr/edge.tif")));
        Thread.sleep(2000);
        SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(360, 400, 150, 240)));
        shot(out + "/edge_light_full.png", false);
        shot(out + "/edge_light_header.png", true);
        // hover over the primary button to see the hover state
        SwingUtilities.invokeAndWait(() -> f.openFile(new File("/tmp/hdr/lp.tif")));
        Thread.sleep(2000);
        SwingUtilities.invokeAndWait(() -> { f.setMode(f.lp); f.lp.setLineForTest(new Line2D.Double(60.5, 300.5, 960.5, 300.5), 40); });
        Thread.sleep(800);
        shot(out + "/lp_light_full.png", false);
        shot(out + "/lp_light_header.png", true);
        SwingUtilities.invokeAndWait(() -> f.toggleTheme());
        Thread.sleep(800);
        shot(out + "/lp_dark_full.png", false);
        shot(out + "/lp_dark_header.png", true);
        SwingUtilities.invokeAndWait(() -> f.toggleTheme());
        Thread.sleep(500);
        // hover states: the ImageJ button, then the help icon
        Robot robot = new Robot();
        Point cp = f.getContentPane().getLocationOnScreen();
        int w = f.getContentPane().getWidth();
        robot.mouseMove(cp.x + w - 12 - 32 - 2 - 32 - 8 - 1 - 12 - 60 - 8 - 50, cp.y + 28);
        shot(out + "/hover_secondary.png", true);
        robot.mouseMove(cp.x + w - 12 - 32 - 2 - 16, cp.y + 28);
        shot(out + "/hover_icon.png", true);
        robot.mouseMove(cp.x + 300, cp.y + 400);
        side(out + "/side_light.png");
        SwingUtilities.invokeAndWait(() -> f.setSize(1080, 700));
        Thread.sleep(800);
        shot(out + "/narrow_header.png", true);
        System.exit(0);
    }

    static void side(String path) throws Exception {
        Thread.sleep(600);
        Point p = f.getContentPane().getLocationOnScreen();
        int w = f.getContentPane().getWidth();
        BufferedImage img = new Robot().createScreenCapture(new Rectangle(p.x + w - 420, p.y + 60, 420, 300));
        ImageIO.write(img, "png", new File(path));
        System.out.println("saved " + path);
    }

    static void shot(String path, boolean headerOnly) throws Exception {
        Thread.sleep(600);
        Rectangle b = f.getContentPane().getBounds();
        Point p = f.getContentPane().getLocationOnScreen();
        Rectangle r = new Rectangle(p.x, p.y, b.width, headerOnly ? 72 : b.height);
        BufferedImage img = new Robot().createScreenCapture(r);
        if (headerOnly) {   // 2x nearest-neighbour so details are visible
            BufferedImage big = new BufferedImage(img.getWidth() * 2, img.getHeight() * 2, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = big.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(img, 0, 0, big.getWidth(), big.getHeight(), null);
            g.dispose();
            img = big;
        }
        ImageIO.write(img, "png", new File(path));
        System.out.println("saved " + path);
    }
}
