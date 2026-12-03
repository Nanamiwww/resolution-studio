import ij.WindowManager;
import ij.plugin.PlugIn;
import resstudio.ErrorReporter;
import resstudio.ui.MainFrame;
import resstudio.ui.Theme;

import javax.swing.*;
import java.util.prefs.Preferences;

/**
 * ImageJ / Fiji plugin entry: Plugins > Resolution Studio.
 * Opens Resolution Studio with the current ImageJ image and its selection
 * (a rectangle goes to the active mode, a straight line opens the line-pair mode).
 */
public class Resolution_Studio implements PlugIn {
    public void run(String arg) {
        System.setProperty("flatlaf.useNativeLibrary", "false");
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                try {
                    if (!UIManager.getLookAndFeel().getClass().getName().startsWith("resstudio.flatlaf"))
                        Theme.apply(Preferences.userRoot().node("resstudio").getBoolean("dark", false));
                    MainFrame f = new MainFrame(true);
                    f.setVisible(true);
                    if (WindowManager.getCurrentImage() != null) f.importFromImageJ();
                } catch (Throwable t) {
                    // never exit: we are running inside the user's ImageJ / Fiji
                    ErrorReporter.report("Resolution Studio 插件启动失败", t, false);
                }
            }
        });
    }
}
