package resstudio.ui;

import ij.ImagePlus;
import ij.io.FileSaver;
import ij.process.ShortProcessor;
import resstudio.core.MTFResult;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.geom.Line2D;
import java.io.File;
import java.util.Random;

/** UI walk-through: pixel size from a known length (ruler tool), and the experimental edge rotation option */
public class UiCalib {
    static MainFrame f;
    static String out;

    interface Inside { double cover(double x, double y); }   // 1 inside the dark object, 0 outside

    /** 16-bit image: dark object (lo) on a bright background (hi), pixel aperture, Gaussian blur, noise */
    static void render(String path, int w, int h, Inside in, double sigma, double lo, double hi, double noise) {
        double[] im = new double[w * h];
        int ss = 8;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double c = 0;
            for (int j = 0; j < ss; j++) for (int i = 0; i < ss; i++) c += in.cover(x + (i + 0.5) / ss, y + (j + 0.5) / ss);
            im[y * w + x] = hi + (lo - hi) * c / (ss * ss);
        }
        int R = (int) Math.ceil(4 * sigma);
        double[] k = new double[2 * R + 1]; double sum = 0;
        for (int i = -R; i <= R; i++) { k[i + R] = Math.exp(-i * i / (2 * sigma * sigma)); sum += k[i + R]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        double[] t = new double[w * h], o = new double[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { double a = 0; for (int i = -R; i <= R; i++) a += k[i + R] * im[y * w + Math.max(0, Math.min(w - 1, x + i))]; t[y * w + x] = a; }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { double a = 0; for (int i = -R; i <= R; i++) a += k[i + R] * t[Math.max(0, Math.min(h - 1, y + i)) * w + x]; o[y * w + x] = a; }
        Random r = new Random(5);
        short[] px = new short[w * h];
        for (int i = 0; i < px.length; i++) px[i] = (short) Math.max(0, Math.min(65535, Math.round(o[i] + noise * r.nextGaussian())));
        new FileSaver(new ImagePlus(new File(path).getName(), new ShortProcessor(w, h, px, null))).saveAsTiff(path);
    }

    static double erf(double x) {
        double t = 1 / (1 + 0.5 * Math.abs(x));
        double y = 1 - t * Math.exp(-x * x - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? y : -y;
    }

    /** dark left / bright right edge through (x0, h/2) tilted by deg; continuous Gaussian blur, then pixel integration, noise */
    static void renderEdge(String path, int w, int h, double x0, double deg, double sigma, double noise) {
        double th = Math.toRadians(deg), c = Math.cos(th), s = Math.sin(th);
        Random r = new Random(9);
        short[] px = new short[w * h];
        int S = 12;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double acc = 0;
            for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) {
                double dist = (x + (i + 0.5) / S - x0) * c - (y + (j + 0.5) / S - h / 2.0) * s;
                acc += 0.5 * (1 + erf(dist / sigma / Math.sqrt(2)));
            }
            px[y * w + x] = (short) Math.round(600 + 2400 * acc / (S * S) + noise * r.nextGaussian());
        }
        new FileSaver(new ImagePlus(new File(path).getName(), new ShortProcessor(w, h, px, null))).saveAsTiff(path);
    }

    public static void main(String[] a) throws Exception {
        out = a[0];
        new File(out).mkdirs();
        Thread.setDefaultUncaughtExceptionHandler((th, e) -> { System.out.println("UNCAUGHT " + e); e.printStackTrace(System.out); });

        // a tungsten-like plate 900 px long, 300 px wide, turned 3.2°; with 50 µm pixels it is 45 mm long
        final double cx = 550.3, cy = 350.7, L = 900, Wd = 300, th = Math.toRadians(3.2), c = Math.cos(th), s = Math.sin(th);
        render(out + "/plate.tif", 1100, 700, (x, y) -> {
            double u = c * (x - cx) + s * (y - cy), v = -s * (x - cx) + c * (y - cy);
            return Math.abs(u) <= L / 2 && Math.abs(v) <= Wd / 2 ? 1 : 0;
        }, 1.0, 600, 3000, 20);
        // edges for the rotation option (blur before sampling, as in a detector): exactly vertical (0°), and a proper 3° edge
        renderEdge(out + "/edge0.tif", 400, 400, 200.37, 0, 0.8, 8);
        renderEdge(out + "/edge3.tif", 400, 400, 200.37, 3, 0.8, 8);
        renderEdge(out + "/edge26.tif", 400, 400, 200.37, 26.565, 0.8, 8);   // slope 1/2: two sub-pixel phases
        renderEdge(out + "/edge20.tif", 400, 400, 200.37, 20, 0.8, 8);       // large, but an ordinary angle

        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        java.util.prefs.Preferences.userRoot().node("mtfstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(false));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(out + "/plate.tif")));
        Thread.sleep(2500);

        // ---- 1. calibration: draw along the plate, 40 px inside its upper long edge, ends a few px beyond the plate
        SwingUtilities.invokeAndWait(() -> f.startCalibration());
        Thread.sleep(900);
        shot("1_calib_open.png");
        double v0 = -(Wd / 2 - 40);
        double ax = cx + c * (-(L / 2 + 5)) - s * v0, ay = cy + s * (-(L / 2 + 5)) + c * v0;
        double bx = cx + c * (L / 2 + 4) - s * v0, by = cy + s * (L / 2 + 4) + c * v0;
        drag(ax, ay, bx, by);
        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> System.out.println("after drag: line " + str(f.viewer.getLine()) + ", focus owner " + 
                (java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() == null ? "none" : java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner().getClass().getSimpleName())));
        // switching the snapping off measures the line as drawn again, switching it on snaps again
        SwingUtilities.invokeAndWait(() -> {
            JCheckBox snapBox = findCheck(f.calibForTest().dialogForTest().getContentPane());
            snapBox.doClick();
            System.out.printf("snap off: %.3f px, line %s%n", f.calibForTest().lengthForTest(), str(f.viewer.getLine()));
            snapBox.doClick();
            System.out.printf("snap on again: %.3f px, line %s%n", f.calibForTest().lengthForTest(), str(f.viewer.getLine()));
        });
        final double[] got = new double[3];
        // type the length like a user: focus the field, select all, type 45 (no Enter yet)
        final Point[] fieldAt = new Point[1];
        SwingUtilities.invokeAndWait(() -> {
            JDialog d = f.calibForTest().dialogForTest();
            JSpinner sp = findSpinner(d.getContentPane());
            JFormattedTextField tf = ((JSpinner.DefaultEditor) sp.getEditor()).getTextField();
            // the dialog's own location (getLocationOnScreen can be stale under a bare X server without a window manager)
            Point rel = SwingUtilities.convertPoint(tf, tf.getWidth() / 2, tf.getHeight() / 2, d);
            // where CalibrationTool puts the dialog (Java's idea of its location can lag behind under Xvfb without a window manager)
            fieldAt[0] = new Point(f.getX() + f.getWidth() - d.getWidth() - 28 + rel.x, f.getY() + 110 + rel.y);
            System.out.println("dialog bounds " + d.getBounds() + " onScreen " + d.getLocationOnScreen() + " insets " + d.getInsets() + " field rel " + rel + " frame " + f.getBounds());
        });
        Robot kb = new Robot(); kb.setAutoDelay(40);
        kb.mouseMove(fieldAt[0].x, fieldAt[0].y);
        kb.mousePress(InputEvent.BUTTON1_DOWN_MASK); kb.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        Thread.sleep(300);
        SwingUtilities.invokeAndWait(() -> System.out.println("after click at " + fieldAt[0] + ": line " + str(f.viewer.getLine())));
        kb.keyPress(java.awt.event.KeyEvent.VK_CONTROL); kb.keyPress(java.awt.event.KeyEvent.VK_A);
        kb.keyRelease(java.awt.event.KeyEvent.VK_A); kb.keyRelease(java.awt.event.KeyEvent.VK_CONTROL);
        kb.keyPress(java.awt.event.KeyEvent.VK_4); kb.keyRelease(java.awt.event.KeyEvent.VK_4);
        kb.keyPress(java.awt.event.KeyEvent.VK_5); kb.keyRelease(java.awt.event.KeyEvent.VK_5);
        Thread.sleep(400);
        SwingUtilities.invokeAndWait(() -> {
            CalibrationTool ct = f.calibForTest();
            got[0] = ct.lengthForTest();
            got[1] = ct.pixelUm();
            Line2D.Double l = f.viewer.getLine();
            System.out.printf("drawn line now (%.3f, %.3f) → (%.3f, %.3f)%n", l.x1, l.y1, l.x2, l.y2);
        });
        System.out.printf("measured %.3f px (true 900 along the plate axis), typed 45 mm → %.4f µm (true 50)%n", got[0], got[1]);
        shot("2_calib_line.png");
        zoomShot("2b_calib_end_zoom.png", bx, by);
        kb.keyPress(java.awt.event.KeyEvent.VK_ENTER); kb.keyRelease(java.awt.event.KeyEvent.VK_ENTER);
        Thread.sleep(700);
        SwingUtilities.invokeAndWait(() -> System.out.println("after Enter: calib open " + (f.calibForTest() != null)));
        SwingUtilities.invokeAndWait(() -> { if (f.calibForTest() != null) f.endCalibration(true); });
        Thread.sleep(700);
        SwingUtilities.invokeAndWait(() -> System.out.println("pixel model " + f.pixelModel.getNumber() + " | status: " + f.statusForTest() + " | calib open: " + (f.calibForTest() != null)));
        shot("3_calib_applied.png");

        // ---- 2. cancelled by switching the mode
        SwingUtilities.invokeAndWait(() -> f.startCalibration());
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> System.out.println("after mode switch: calib open " + (f.calibForTest() != null) + ", tool " + f.viewer.getTool() + " | status: " + f.statusForTest()));
        shot("4_lp_mode_ruler.png");
        // the line-pair line survives a calibration session
        SwingUtilities.invokeAndWait(() -> f.lp.setLineForTest(new Line2D.Double(300.5, 300.5, 700.5, 300.5), 20));
        Thread.sleep(400);
        final String[] before = new String[1];
        SwingUtilities.invokeAndWait(() -> { before[0] = str(f.viewer.getLine()) + " w" + f.viewer.getLineWidth(); f.startCalibration(); });
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> System.out.println("calibrating in LP: tool " + f.viewer.getTool() + ", line " + str(f.viewer.getLine()) + ", width " + f.viewer.getLineWidth()));
        drag(400, 250, 800, 260);
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> System.out.println("calib line in straightened view: length " + f.calibForTest().lengthForTest()));
        // now along the plate in the straightened view (view coordinates), ends just beyond the plate ends
        final double[] vp = new double[4];
        SwingUtilities.invokeAndWait(() -> {
            java.awt.geom.Point2D.Double pa = f.view().toView(cx + c * (-(L / 2 + 6)) - s * (-(Wd / 2 - 40)), cy + s * (-(L / 2 + 6)) + c * (-(Wd / 2 - 40)));
            java.awt.geom.Point2D.Double pb = f.view().toView(cx + c * (L / 2 + 3) - s * (-(Wd / 2 - 40)), cy + s * (L / 2 + 3) + c * (-(Wd / 2 - 40)));
            vp[0] = pa.x; vp[1] = pa.y; vp[2] = pb.x; vp[3] = pb.y;
        });
        drag(vp[0], vp[1], vp[2], vp[3]);
        Thread.sleep(600);
        SwingUtilities.invokeAndWait(() -> System.out.printf("calib along the plate in the straightened view: %.3f px (true 900)%n", f.calibForTest().lengthForTest()));
        shot("4b_calib_straightened.png");
        SwingUtilities.invokeAndWait(() -> f.endCalibration(false));
        Thread.sleep(400);
        SwingUtilities.invokeAndWait(() -> System.out.println("LP line before " + before[0] + " | after " + str(f.viewer.getLine()) + " w" + f.viewer.getLineWidth() + " | status: " + f.statusForTest()));
        SwingUtilities.invokeAndWait(() -> f.setMode(f.edge));

        // ---- 3. the experimental rotation option on an edge exactly parallel to the pixel columns
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(out + "/edge0.tif")));
        Thread.sleep(2000);
        SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(140, 100, 120, 200)));
        Thread.sleep(600);
        report("0° edge, standard");
        shot("5_edge0_standard.png");
        // click the box: the warning appears; first answer 取消
        clickBoxAndAnswer("取消", "6_rotation_warning.png");
        SwingUtilities.invokeAndWait(() -> System.out.println("after 取消: box selected = " + f.edge.rotateBoxForTest().isSelected()));
        clickBoxAndAnswer("仍要开启", null);
        SwingUtilities.invokeAndWait(() -> System.out.println("after 仍要开启: box selected = " + f.edge.rotateBoxForTest().isSelected()));
        Thread.sleep(600);
        report("0° edge, rotation on");
        shot("7_edge0_rotated.png");
        // edge close to the selection border: the turned edge would leave the selection → standard result + note
        SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(195, 100, 120, 200)));
        Thread.sleep(600);
        report("0° edge 5 px from the border, rotation on");
        shot("7b_edge0_border.png");
        // a proper 3° edge with the option on: not rotated, says why
        SwingUtilities.invokeAndWait(() -> f.openFile(new File(out + "/edge3.tif")));
        Thread.sleep(2000);
        SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(140, 100, 120, 200)));
        Thread.sleep(600);
        report("3° edge, rotation on");
        shot("8_edge3_option_on.png");
        // large angles with the option on: a 'tidy' slope is turned, an ordinary large angle is not
        for (String nm : new String[]{"edge26", "edge20"}) {
            SwingUtilities.invokeAndWait(() -> f.openFile(new File(out + "/" + nm + ".tif")));
            Thread.sleep(2000);
            SwingUtilities.invokeAndWait(() -> f.edge.selectRoi(new Rectangle(100, 150, 200, 100)));
            Thread.sleep(600);
            report(nm + ", rotation on");
            shot("8_" + nm + "_option_on.png");
        }
        // dark theme with the calibration dialog
        SwingUtilities.invokeAndWait(() -> { f.toggleTheme(); f.startCalibration(); });
        Thread.sleep(900);
        shot("9_dark_calib.png");
        System.exit(0);
    }

    static String str(Line2D.Double l) { return l == null ? "null" : String.format("(%.2f,%.2f)-(%.2f,%.2f)", l.x1, l.y1, l.x2, l.y2); }

    static void report(String what) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MTFResult r = f.edge.currentResult();
            if (r == null) { System.out.println(what + ": no result"); return; }
            System.out.printf("%s: angle %.3f°, shift %.2f px, empty %.0f%%, rotated %.2f°, MTF50 %.4f cycles/px (true ≈ 0.2201)%n",
                    what, r.angleDeg, r.edgeShiftPx, r.emptyBinFraction * 100, r.rotatedDeg, r.mtf50);
            for (String w : r.warnings) System.out.println("    warning: " + w);
        });
    }

    static void clickBoxAndAnswer(String answer, String shotName) throws Exception {
        SwingUtilities.invokeLater(() -> f.edge.rotateBoxForTest().doClick());
        Thread.sleep(1200);
        if (shotName != null) shotScreen(shotName);
        final boolean[] done = {false};
        SwingUtilities.invokeAndWait(() -> {
            for (Window w : Window.getWindows())
                if (w.isVisible() && w instanceof JDialog && "开启旋转计算？".equals(((JDialog) w).getTitle())) {
                    JButton b = find((Container) w, answer);
                    if (b != null) { SwingUtilities.invokeLater(b::doClick); done[0] = true; }
                }
        });
        System.out.println("dialog answered '" + answer + "': " + done[0]);
        Thread.sleep(900);
    }

    static JCheckBox findCheck(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JCheckBox) return (JCheckBox) k;
            if (k instanceof Container) { JCheckBox b = findCheck((Container) k); if (b != null) return b; }
        }
        return null;
    }

    static JSpinner findSpinner(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JSpinner) return (JSpinner) k;
            if (k instanceof Container) { JSpinner b = findSpinner((Container) k); if (b != null) return b; }
        }
        return null;
    }

    static JButton find(Container c, String text) {
        for (Component k : c.getComponents()) {
            if (k instanceof JButton && text.equals(((JButton) k).getText())) return (JButton) k;
            if (k instanceof Container) { JButton b = find((Container) k, text); if (b != null) return b; }
        }
        return null;
    }

    /** a left-button drag on the viewer between two image points */
    static void drag(double ix0, double iy0, double ix1, double iy1) throws Exception {
        final Point[] p = new Point[2];
        SwingUtilities.invokeAndWait(() -> {
            Point o = f.viewer.getLocationOnScreen();
            p[0] = new Point(o.x + (int) Math.round(f.viewer.sx(ix0)), o.y + (int) Math.round(f.viewer.sy(iy0)));
            p[1] = new Point(o.x + (int) Math.round(f.viewer.sx(ix1)), o.y + (int) Math.round(f.viewer.sy(iy1)));
            System.out.println("drag screen " + p[0] + " → " + p[1] + ", viewer at " + o + " size " + f.viewer.getSize() + ", scale " + f.viewer.getScale());
        });
        Robot r = new Robot();
        r.setAutoDelay(15);
        r.mouseMove(p[0].x, p[0].y);
        r.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        for (int i = 1; i <= 20; i++) r.mouseMove(p[0].x + (p[1].x - p[0].x) * i / 20, p[0].y + (p[1].y - p[0].y) * i / 20);
        r.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
    }

    static void shot(String name) throws Exception { shotScreen(name); }

    static void shotScreen(String name) throws Exception {
        Thread.sleep(500);
        ImageIO.write(new Robot().createScreenCapture(new Rectangle(0, 0, 1600, 1000)), "png", new File(out + "/" + name));
        System.out.println("saved " + name);
    }

    /** the viewer zoomed onto an image point, to see where the end landed */
    static void zoomShot(String name, double ix, double iy) throws Exception {
        final Rectangle[] box = new Rectangle[1];
        SwingUtilities.invokeAndWait(() -> {
            Point o = f.viewer.getLocationOnScreen();
            int sx = o.x + (int) f.viewer.sx(ix), sy = o.y + (int) f.viewer.sy(iy);
            box[0] = new Rectangle(sx - 90, sy - 70, 180, 140);
        });
        Thread.sleep(300);
        java.awt.image.BufferedImage im = new Robot().createScreenCapture(box[0]);
        java.awt.image.BufferedImage big = new java.awt.image.BufferedImage(540, 420, java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D g = big.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(im, 0, 0, 540, 420, null);
        g.dispose();
        ImageIO.write(big, "png", new File(out + "/" + name));
        System.out.println("saved " + name);
    }
}
