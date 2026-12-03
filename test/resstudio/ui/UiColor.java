package resstudio.ui;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.io.File;

/** colour images open in gray, with a note in the status line */
public class UiColor {
    static MainFrame f;
    public static void main(String[] a) throws Exception {
        String dir = a[0], out = a[1];
        new File(out).mkdirs();
        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        SwingUtilities.invokeAndWait(() -> Theme.apply(false));
        SwingUtilities.invokeAndWait(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        SwingUtilities.invokeAndWait(() -> f.setMode(f.lp));
        for (String nm : new String[]{"lp_tinted.png", "fire8.tif"}) {
            SwingUtilities.invokeAndWait(() -> f.openFile(new File(dir + "/" + nm)));
            Thread.sleep(2500);
            if (nm.startsWith("lp")) SwingUtilities.invokeAndWait(() -> { f.pixelModel.setValue(50.0); f.lp.setLineForTest(new Line2D.Double(60.5, 300.5, 960.5, 300.5), 40); });
            Thread.sleep(1200);
            SwingUtilities.invokeAndWait(() -> System.out.println(nm + ": " + f.statusForTest()));
            Thread.sleep(400);
            ImageIO.write(new Robot().createScreenCapture(new Rectangle(0, 0, 1440, 900)), "png", new File(out + "/" + nm + ".png"));
        }
        System.exit(0);
    }
}
