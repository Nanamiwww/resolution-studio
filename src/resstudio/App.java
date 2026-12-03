package resstudio;

import resstudio.ui.MainFrame;
import resstudio.ui.Theme;

import javax.swing.*;
import java.io.File;
import java.util.Locale;
import java.util.prefs.Preferences;

/** Standalone entry point of Resolution Studio. */
public class App {
    public static void main(final String[] args) {
        ErrorReporter.install();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        boolean windows = os.startsWith("windows");
        System.setProperty("flatlaf.useNativeLibrary", "false");
        if (!windows && !os.contains("mac")) System.setProperty("awt.useSystemAAFontSettings", "on");
        // Java 8 does not scale Swing on high-DPI Windows displays (125 %, 150 % ...), so text would be
        // tiny next to FlatLaf's scaled controls. Let Windows scale the whole window instead.
        // Must be set before AWT starts. Java 9+ scales by itself and ignores this.
        if (windows && System.getProperty("java.specification.version", "").startsWith("1.")
                && System.getProperty("sun.java2d.dpiaware") == null)
            System.setProperty("sun.java2d.dpiaware", "false");
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                try {
                    Theme.apply(Preferences.userRoot().node("resstudio").getBoolean("dark", false));
                    MainFrame f = new MainFrame(false);
                    f.setVisible(true);
                    ErrorReporter.startupComplete();
                    if (args.length > 0 && new File(args[0]).isFile()) f.openFile(new File(args[0]));
                } catch (Throwable t) {
                    ErrorReporter.report("程序启动失败", t, true);
                }
            }
        });
    }
}
