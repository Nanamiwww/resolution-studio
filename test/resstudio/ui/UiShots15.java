package resstudio.ui;

import ij.ImagePlus;
import ij.io.FileSaver;
import ij.measure.Calibration;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.io.File;

/** Screenshots of the 1.5 additions for a visual check: project menu, comparison status marker, chart captions, line-pair range. */
public class UiShots15 {
    static MainFrame f;

    static void run(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }

    static void shot(String out, String name) throws Exception {
        Thread.sleep(700);
        ImageIO.write(new Robot().createScreenCapture(new Rectangle(0, 0, 1440, 900)), "png", new File(out, name));
    }

    public static void main(String[] a) throws Exception {
        String samples = a[0], out = a[1];
        File edgeCal = new File(samples, "示例_模拟钨刃边_139um.tif");
        ImagePlus src = new ij.io.Opener().openImage(edgeCal.getPath());
        ImagePlus nocal = new ImagePlus("edge_nocal.tif", src.getProcessor().duplicate());
        nocal.setCalibration(new Calibration());
        File edgeNoCal = new File(out, "edge_nocal.tif");
        new FileSaver(nocal).saveAsTiff(edgeNoCal.getPath());
        // a sparse card 1, 2, 4, 6 lp/mm (the 1.4 review's case A)
        Class<?> cg = Class.forName("CardGen");
        cg.getField("FREQS").set(null, new double[]{1, 2, 4, 6});
        Object c = cg.getMethod("make", int.class, int.class, double.class, double.class, double.class, double.class, long.class)
                .invoke(null, 900, 240, 0.05, 2.8, 0.0, 0.0, 11L);
        ImagePlus card = new ImagePlus("sparse_card.tif", new ij.process.FloatProcessor(900, 240, (float[]) cg.getField("data").get(c)));
        card.getCalibration().setUnit("mm"); card.getCalibration().pixelWidth = 0.05; card.getCalibration().pixelHeight = 0.05;
        File cardF = new File(out, "sparse_card.tif");
        new FileSaver(card).saveAsTiff(cardF.getPath());
        final double barY = (cg.getField("barY0mm").getDouble(c) + cg.getField("barY1mm").getDouble(c)) / 2 / 0.05;

        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        run(() -> Theme.apply(false));
        run(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        run(() -> f.setMode(f.edge));
        UiProject.f = f;
        UiProject.open(edgeCal);
        UiProject.open(edgeNoCal);
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent(null));
        run(() -> f.edge.selectRoi(new Rectangle(330, 400, 180, 300)));
        shot(out, "1_edge_status.png");
        // the exported chart with one block per curve
        run(() -> {
            try { ImageIO.write(chartOf(f.edge).toImage(900, 560, 1.0, f.edge.chartCaption()), "png", new File(out, "2_edge_chart_export.png")); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        run(() -> f.edge.selectRoi(null));
        run(() -> {
            try { ImageIO.write(chartOf(f.edge).toImage(900, 560, 1.0, f.edge.chartCaption()), "png", new File(out, "3_edge_chart_saved_only.png")); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        // project menu
        run(() -> {
            for (Component k : allButtons(f.getContentPane())) if (k instanceof JButton && "项目".equals(((JButton) k).getText())) ((JButton) k).doClick();
        });
        shot(out, "4_project_menu.png");
        run(() -> MenuSelectionManager.defaultManager().clearSelectedPath());
        // sparse card: a range, no single value
        run(() -> f.setMode(f.lp));
        UiProject.open(cardF);
        run(() -> f.lp.setSpec("1, 2, 4, 6"));
        run(() -> f.lp.setLineForTest(new Line2D.Double(40.5, barY, 860.5, barY), 20));
        shot(out, "5_lp_sparse_range.png");
        System.exit(0);
    }

    static ChartPanel chartOf(EdgeMode m) throws Exception {
        java.lang.reflect.Field fl = EdgeMode.class.getDeclaredField("chart");
        fl.setAccessible(true);
        return (ChartPanel) fl.get(m);
    }

    static java.util.List<Component> allButtons(Container c) {
        java.util.List<Component> l = new java.util.ArrayList<Component>();
        for (Component k : c.getComponents()) { l.add(k); if (k instanceof Container) l.addAll(allButtons((Container) k)); }
        return l;
    }
}
