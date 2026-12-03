package resstudio;

import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Makes failures visible: every uncaught exception is appended to a log file next to the
 * program (or in the user's home folder when that is not writable) and shown in a dialog,
 * so the program never just "does nothing".
 */
public final class ErrorReporter {
    private ErrorReporter() {}

    private static volatile boolean started = false;
    private static long lastDialog = 0;
    private static int dialogs = 0;
    private static File logFile;

    /** installs the default handler; call first thing in main() */
    public static void install() {
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                report(started ? "程序运行时出现错误" : "程序启动失败", e, !started);
            }
        });
    }

    /** the main window is up; later errors no longer end the program */
    public static void startupComplete() { started = true; }

    public static synchronized File logFile() {
        if (logFile != null) return logFile;
        File dir = null;
        try {
            URI u = ErrorReporter.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            File jar = new File(u);
            dir = jar.isFile() ? jar.getParentFile() : jar;
        } catch (Throwable ignored) {}
        if (dir == null || !dir.canWrite()) dir = new File(System.getProperty("user.home", "."));
        return logFile = new File(dir, "resstudio-error.log");
    }

    /** appends a report to the log file; returns the file or null when it could not be written */
    public static File log(String title, Throwable e) {
        File f = logFile();
        PrintWriter w = null;
        try {
            w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(f, true), "UTF-8"));
            w.println("==== " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "  " + title);
            w.println("Resolution Studio " + version() + " · Java " + System.getProperty("java.version")
                    + " (" + System.getProperty("java.vendor") + ", " + System.getProperty("os.arch") + ") · "
                    + System.getProperty("os.name") + " " + System.getProperty("os.version"));
            w.println("java.home = " + System.getProperty("java.home"));
            e.printStackTrace(w);
            w.println();
            return f;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (w != null) w.close();
        }
    }

    public static void report(final String title, final Throwable e, final boolean fatal) {
        e.printStackTrace();
        final File f = log(title, e);
        if (GraphicsEnvironment.isHeadless()) { if (fatal) System.exit(1); return; }
        Runnable show = new Runnable() {
            public void run() {
                long now = System.currentTimeMillis();
                if (!fatal && (dialogs >= 3 || now - lastDialog < 20000)) return;
                lastDialog = now; dialogs++;
                String what = e.getClass().getSimpleName() + (e.getMessage() != null ? "：" + e.getMessage() : "");
                if (what.length() > 300) what = what.substring(0, 300) + "…";
                String msg = title + "。\n\n" + what + "\n\n"
                        + (f != null ? "详细信息已保存到：\n" + f.getAbsolutePath() + "\n反馈问题时请附上这个文件。"
                                     : "（日志文件无法写入）");
                Object[] options = f != null ? new Object[]{"确定", "打开所在文件夹"} : new Object[]{"确定"};
                int r = JOptionPane.showOptionDialog(null, msg, "Resolution Studio",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, options, options[0]);
                if (r == 1 && f != null) {
                    try { Desktop.getDesktop().open(f.getParentFile()); } catch (Throwable ignored) {}
                }
                if (fatal) System.exit(1);
            }
        };
        try {
            if (SwingUtilities.isEventDispatchThread()) show.run();
            else SwingUtilities.invokeAndWait(show);
        } catch (Throwable t) {
            if (fatal) System.exit(1);
        }
    }

    private static String version() {
        try { return resstudio.ui.MainFrame.VERSION; } catch (Throwable t) { return "?"; }
    }
}
