package resstudio.ui;

import ij.ImagePlus;
import ij.io.FileSaver;
import ij.measure.Calibration;
import resstudio.io.Json;
import resstudio.io.ProjectIO;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowEvent;
import java.awt.geom.Line2D;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static java.awt.event.KeyEvent.*;
import static resstudio.ui.UiProject.*;

/**
 * 1.5.2: numbers typed into a field without Enter, then saved, closed, exported, added to the comparison … — with
 * real key events: java.awt.Robot through the X server (Xvfb), or, when the display does not deliver them, key events
 * posted to the event queue (they then still go through the focus manager, the field's key bindings and the window's
 * shortcuts). Exits with 1 when a check fails.
 */
public class UiPending {
    static Robot robot;
    static boolean posted;          // keys go into the event queue instead of through the display
    static final String[] OK = {"确定", "OK"};

    // ------------------------------------------------------------------ keyboard

    /** a key with modifier keys (VK_CONTROL, VK_SHIFT), pressed and released as the keyboard does it */
    static void key(int code, int... mods) throws Exception {
        if (!posted) {
            for (int m : mods) robot.keyPress(m);
            robot.keyPress(code);
            robot.keyRelease(code);
            for (int i = mods.length - 1; i >= 0; i--) robot.keyRelease(mods[i]);
            robot.waitForIdle();
        } else post(code, mods);
        Thread.sleep(80);
        run(() -> {});                 // processed
    }

    private static void post(int code, int... mods) throws Exception {
        int mask = 0;
        for (int m : mods) mask |= m == VK_CONTROL ? InputEvent.CTRL_DOWN_MASK : m == VK_SHIFT ? InputEvent.SHIFT_DOWN_MASK : 0;
        Component target = ui(() -> KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner());
        if (target == null) target = f;
        char ch = code >= VK_0 && code <= VK_9 || code == VK_ENTER ? (char) code
                : code >= VK_A && code <= VK_Z ? Character.toLowerCase((char) code)
                : code == VK_PERIOD ? '.' : code == VK_MINUS ? '-' : code == VK_COMMA ? ',' : code == VK_SPACE ? ' '
                : code == VK_ESCAPE ? (char) 27 : CHAR_UNDEFINED;
        EventQueue q = Toolkit.getDefaultToolkit().getSystemEventQueue();
        long t = System.currentTimeMillis();
        q.postEvent(new KeyEvent(target, KEY_PRESSED, t, mask, code, ch));
        if (ch != CHAR_UNDEFINED && (mask & InputEvent.CTRL_DOWN_MASK) == 0) q.postEvent(new KeyEvent(target, KEY_TYPED, t, mask, VK_UNDEFINED, ch));
        q.postEvent(new KeyEvent(target, KEY_RELEASED, t, mask, code, ch));
    }

    static void type(String s) throws Exception {
        for (char c : s.toCharArray()) key(c == '.' ? VK_PERIOD : c == '-' ? VK_MINUS : KeyEvent.getExtendedKeyCodeForChar(c));
    }

    /** select all in the focused field and type s, no Enter */
    static void retype(String s) throws Exception { key(VK_A, VK_CONTROL); type(s); }

    static Component focusOwner() throws Exception { return ui(() -> KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()); }

    /** gives c the keyboard focus (clicks on it when the window does not have it yet) */
    static boolean focus(final Component c) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            run(() -> { Window w = SwingUtilities.getWindowAncestor(c); if (w != null && !w.isFocused()) w.toFront(); c.requestFocusInWindow(); });
            for (int i = 0; i < 20; i++) { if (focusOwner() == c) return true; Thread.sleep(50); }
            if (!posted) click(c);
        }
        check("「" + c.getClass().getSimpleName() + "」拿到键盘焦点", false, focusOwner());
        return false;
    }

    /**
     * after a message dialog closed: the focus goes back to c — c is the window's most recent focus owner, and once
     * the window is active again (a bare X server has no window manager to re-activate it: a click on an empty spot
     * of the window does) c has the focus
     */
    static boolean focusBackTo(final Component c) throws Exception {
        final Window w = ui(() -> SwingUtilities.getWindowAncestor(c));
        boolean recent = ui(() -> w.getMostRecentFocusOwner() == c);
        for (int attempt = 0; attempt < 2 && focusOwner() != c; attempt++) {
            if (!ui(() -> w.isFocused()) && !posted) {
                robot.mouseMove(w.getX() + 6, w.getY() + 6);     // the padding of the window's first panel
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                robot.waitForIdle();
            } else run(() -> w.toFront());
            for (int i = 0; i < 30 && focusOwner() != c; i++) Thread.sleep(50);
        }
        return recent && focusOwner() == c;
    }

    /** a mouse click on the middle of c, through the display */
    static void click(final Component c) throws Exception {
        run(() -> { if (c instanceof JComponent) ((JComponent) c).scrollRectToVisible(new Rectangle(0, 0, c.getWidth(), c.getHeight())); });
        Thread.sleep(100);
        final Point p = ui(() -> {
            Window w = SwingUtilities.getWindowAncestor(c);
            Point r = SwingUtilities.convertPoint(c, c.getWidth() / 2, c.getHeight() / 2, w);
            return new Point(w.getX() + r.x, w.getY() + r.y);
        });
        robot.mouseMove(p.x, p.y);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        robot.waitForIdle();
        Thread.sleep(150);
    }

    /** presses the key; the dialog it brings up is answered with one of buttons. Returns its text (null: no dialog) */
    static String keyAsked(String[] buttons, int code, int... mods) throws Exception {
        int c0 = clicked.get();
        Thread t = answer(1, buttons);
        key(code, mods);
        for (int i = 0; i < 60 && clicked.get() == c0; i++) Thread.sleep(50);
        t.interrupt();
        Thread.sleep(500);
        return clicked.get() > c0 ? lastDialog() : null;
    }

    /** runs a (which may bring up a dialog) later on the event thread; answers the dialog; returns its text or null */
    static String laterAsked(String[] buttons, Runnable a) throws Exception {
        int c0 = clicked.get();
        Thread t = answer(1, buttons);
        SwingUtilities.invokeLater(a);
        for (int i = 0; i < 60 && clicked.get() == c0; i++) Thread.sleep(50);
        t.interrupt();
        Thread.sleep(500);
        return clicked.get() > c0 ? lastDialog() : null;
    }

    // ------------------------------------------------------------------ fields

    static JFormattedTextField tf(JSpinner s) { return PendingInput.field(s); }
    static String shown(JSpinner s) throws Exception { return ui(() -> tf(s).getText()); }
    static int state(JSpinner s) throws Exception { return ui(() -> PendingInput.state(s)); }
    static boolean blue(JSpinner s) throws Exception { return ui(() -> tf(s).getForeground().equals(Theme.accent())); }
    static String tip(JSpinner s) throws Exception { return ui(() -> String.valueOf(tf(s).getToolTipText())); }
    static Object outline(JSpinner s) throws Exception { return ui(() -> s.getClientProperty("JComponent.outline")); }
    static Color fg(JSpinner s) throws Exception { return ui(() -> tf(s).getForeground()); }

    /** the pixel-size field shown now (event thread) */
    static JSpinner px0() { for (JSpinner s : f.pixelSpinnersForTest()) if (s.isShowing()) return s; return null; }

    static JSpinner pixelField() throws Exception {
        return ui(() -> { for (JSpinner s : f.pixelSpinnersForTest()) if (s.isShowing()) return s; return null; });
    }

    static double um() throws Exception { return ui(() -> f.pixelMm() * 1000); }

    static void awaitSave() throws Exception {
        Thread.sleep(150);
        for (int i = 0; i < 200 && ui(() -> f.savingForTest()); i++) Thread.sleep(100);
        Thread.sleep(250);
    }

    static Map<String, Object> project(File pf) throws Exception { return ProjectIO.read(pf); }
    static double savedUm(File pf) throws Exception { return Json.num(Json.obj(project(pf), "pixel"), "um"); }
    static double savedLp(File pf, String k) throws Exception { return Json.num(Json.obj(project(pf), "lp"), k); }

    static String status() throws Exception { return ui(() -> f.statusForTest()); }

    static String clipboard() {
        try { return (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor); }
        catch (Exception e) { return "?" + e; }
    }

    static JPopupMenu shownPopup() {
        for (Window w : Window.getWindows()) if (w.isShowing()) {
            JPopupMenu p = popupIn(w);
            if (p != null) return p;
        }
        return null;
    }

    private static JPopupMenu popupIn(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JPopupMenu && k.isShowing()) return (JPopupMenu) k;
            if (k instanceof Container) { JPopupMenu p = popupIn((Container) k); if (p != null) return p; }
        }
        return null;
    }

    static JButton buttonWithTip(Container c, String tipStart) {
        for (Component k : c.getComponents()) {
            if (k instanceof JButton && ((JButton) k).getToolTipText() != null && ((JButton) k).getToolTipText().startsWith(tipStart) && k.isShowing()) return (JButton) k;
            if (k instanceof Container) { JButton b = buttonWithTip((Container) k, tipStart); if (b != null) return b; }
        }
        return null;
    }

    static JButton buttonWithText(Container c, String text) {
        for (Component k : c.getComponents()) {
            if (k instanceof JButton && text.equals(((JButton) k).getText()) && k.isShowing()) return (JButton) k;
            if (k instanceof Container) { JButton b = buttonWithText((Container) k, text); if (b != null) return b; }
        }
        return null;
    }

    public static void main(String[] a) throws Exception {
        String samples = a[0], out = a[1];
        File dir = new File(out);
        dir.mkdirs();
        File edgeCal = new File(samples, "示例_模拟钨刃边_139um.tif");
        File cardF = new File(samples, "示例_模拟线对卡_50um.tif");
        if (!edgeCal.isFile() || !cardF.isFile()) { System.out.println("示例图像不全：" + samples); System.exit(2); }
        ImagePlus src = new ij.io.Opener().openImage(edgeCal.getPath());
        ImagePlus nocal = new ImagePlus("edge_nocal.tif", src.getProcessor().duplicate());
        nocal.setCalibration(new Calibration());
        File edgeNoCal = new File(dir, "edge_nocal.tif");
        new FileSaver(nocal).saveAsTiff(edgeNoCal.getPath());
        File raw = new File(dir, "detector.raw");
        Files.write(raw.toPath(), new byte[64 * 64 * 2]);      // 16 bit: guessed as 64 × 64

        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        java.util.prefs.Preferences.userRoot().node("resstudio").putBoolean("calibSnap", false);
        java.util.prefs.Preferences.userRoot().node("resstudio/raw").clear();
        run(() -> Theme.apply(false));
        run(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        final AtomicInteger closes = new AtomicInteger();
        run(() -> f.closeHook = closes::incrementAndGet);           // closing would end the test program
        run(() -> f.setMode(f.edge));
        robot = new Robot();
        robot.setAutoDelay(12);
        Thread.sleep(500);
        Rectangle roi = new Rectangle(350, 120, 160, 260);

        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("A"));
        File pf = new File(dir, "pending.rsproj");
        check("保存项目（窗口关联到它）", saveProject(pf) == null && pf.equals(ui(() -> f.projectFileForTest())), null);

        System.out.println("== 像素尺寸里输入 100、不按回车，直接按 Ctrl+Shift+S");
        JSpinner px = pixelField();
        focus(tf(px));
        retype("100");
        if (!"100".equals(shown(px))) {          // the display did not deliver the keys: through the event queue
            posted = true;
            System.out.println("  （键盘事件改为投递到事件队列）");
            focus(tf(px));
            retype("100");
        }
        System.out.println("  键盘：" + (posted ? "事件队列" : "java.awt.Robot（经 X 服务器）"));
        check("框里是 100，还没有应用（窗口里仍是 139 µm）", "100".equals(shown(px)) && Math.abs(um() - 139) < 0.01, shown(px) + " / " + um());
        check("没应用的数字是蓝色，提示“按回车应用，Esc 撤销”", blue(px) && tip(px).contains("按回车应用，Esc 撤销") && state(px) == PendingInput.PENDING, tip(px));
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("Ctrl+Shift+S：项目文件里的像素尺寸是 100", savedUm(pf) == 100, savedUm(pf));
        check("窗口里也是 100（手动输入），框里不再是蓝色", um() == 100 && "手动输入".equals(ui(() -> f.pixelSourceLabel())) && !blue(px) && state(px) == PendingInput.CLEAN, ui(() -> f.pixelSourceLabel()));
        check("标题没有“（未保存）”", !title().contains("（未保存）"), title());

        System.out.println("== 输入 120、不按回车，点窗口的关闭按钮");
        focus(tf(px));
        retype("120");
        boolean q = asked("取消", () -> f.dispatchEvent(new WindowEvent(f, WindowEvent.WINDOW_CLOSING)));
        check("关闭前提醒，问题里写明“像素尺寸”；选“取消”后不关闭", q && lastDialog().contains("像素尺寸") && closes.get() == 0, lastDialog());
        check("输入的 120 已经应用（与按回车一样）", um() == 120 && state(px) == PendingInput.CLEAN, um());
        check("关闭时再选“保存”：文件里是 120，然后关闭", asked("保存", () -> f.dispatchEvent(new WindowEvent(f, WindowEvent.WINDOW_CLOSING))) && waitSaved(pf, 120) && closes.get() == 1, savedUm(pf) + " / closes " + closes.get());

        System.out.println("== 输入的不是数值：不保存、保留输入、焦点回到输入框");
        String before = text(pf);
        focus(tf(px));
        retype("abc");
        check("“abc”标红框，提示不是有效的数值", "error".equals(outline(px)) && tip(px).contains("不是有效的数值") && state(px) == PendingInput.INVALID, tip(px));
        String d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("Ctrl+Shift+S：提示「像素尺寸」里输入的「abc」不是有效的数值", d != null && d.contains("「像素尺寸」里输入的「abc」不是有效的数值") && d.contains("保存项目"), d);
        Thread.sleep(300);
        boolean back = focusBackTo(tf(px));
        check("没有保存（文件不变），框里仍是 abc，焦点回到框里", text(pf).equals(before) && !ui(() -> f.savingForTest()) && "abc".equals(shown(px)) && back, shown(px) + " / " + focusOwner());
        d = laterAsked(OK, () -> f.dispatchEvent(new WindowEvent(f, WindowEvent.WINDOW_CLOSING)));
        check("关闭也被拦下：同样的提示，窗口不关", d != null && d.contains("abc") && d.contains("关闭") && closes.get() == 1, d);
        focus(tf(px));
        retype("200000");
        d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("200000：提示超出范围（0～100000 µm）", d != null && d.contains("超出范围（0～100000 µm）"), d);
        check("焦点回到框里", focusBackTo(tf(px)), focusOwner());
        key(VK_ESCAPE);
        check("Esc 撤销：框里回到 120，不再标红", "120".equals(shown(px)) && state(px) == PendingInput.CLEAN && outline(px) == null && um() == 120, shown(px));
        retype("12abc");
        check("“12abc”也不是数值（不会悄悄当成 12）", state(px) == PendingInput.INVALID, shown(px));
        key(VK_ENTER);
        check("回车也不采用，框里保留 12abc", "12abc".equals(shown(px)) && um() == 120, shown(px) + " / " + um());
        key(VK_ESCAPE);

        System.out.println("== 回车的路径不变");
        retype("110");
        key(VK_ENTER);
        check("回车：立即应用 110，不再是蓝色", um() == 110 && state(px) == PendingInput.CLEAN && !blue(px), um());
        check("标题显示“（未保存）”", title().contains("（未保存）"), title());
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("Ctrl+Shift+S 后文件里是 110", savedUm(pf) == 110, savedUm(pf));
        check("重新打开项目：框里和计算用的都是 110，没有未保存的改动", openProject(pf) == null && "110".equals(shown(pixelField())) && um() == 110 && !ui(() -> f.projectChanged()),
                shown(pixelField()) + " / " + um());
        px = pixelField();
        focus(tf(px));

        System.out.println("== 加入对比（Ctrl+S、按钮）");
        int n0 = ui(() -> f.edge.savedForTest().size());
        retype("90");
        key(VK_S, VK_CONTROL);
        check("Ctrl+S：新记录用框里的 90 µm", ui(() -> f.edge.savedForTest().size()) == n0 + 1
                && Math.abs(ui(() -> f.edge.savedForTest().get(f.edge.savedForTest().size() - 1).pixelMm) * 1000 - 90) < 1e-9, um());
        focus(tf(px));
        retype("95");
        click(ui(() -> f.edge.saveButtonForTest()));
        check("点“加入对比”按钮：新记录用 95 µm，焦点仍在框里", ui(() -> f.edge.savedForTest().size()) == n0 + 2
                && Math.abs(ui(() -> f.edge.savedForTest().get(f.edge.savedForTest().size() - 1).pixelMm) * 1000 - 95) < 1e-9, um() + " / " + focusOwner());

        System.out.println("== 导出");
        focus(tf(px));
        retype("85");
        JButton copy = ui(() -> buttonWithTip(f.getContentPane(), "复制结果摘要"));
        click(copy);
        check("复制结果摘要：摘要里是框里的 85 µm", clipboard().contains("像素尺寸：85 µm"), clipboard().split("\n").length > 3 ? clipboard().split("\n")[3] : clipboard());
        focus(tf(px));
        retype("80");
        JButton exp = ui(() -> buttonWithText(f.getContentPane(), "导出"));
        click(exp);
        Thread.sleep(300);
        check("点“导出”：先应用 80，再弹出导出菜单", um() == 80 && ui(() -> shownPopup() != null), um());
        key(VK_ESCAPE);
        run(() -> { JPopupMenu p = shownPopup(); if (p != null) p.setVisible(false); });

        System.out.println("== 切换主题：输入的数值随之应用（与切换模式一样）");
        focus(tf(px));
        retype("81");
        check("输入 81：蓝色", blue(px) && state(px) == PendingInput.PENDING, shown(px) + " / " + focusOwner());
        run(() -> f.toggleTheme());
        Thread.sleep(300);
        check("切到深色主题：81 已应用，框里恢复普通颜色", Theme.dark && um() == 81 && state(px) == PendingInput.CLEAN && !blue(px), um() + " / " + fg(px));
        check("没显示的线对卡面板也换成深色（1.5.1 切过去还是浅色）", ui(() -> f.lp.thresholdSpinForTest().getBackground().equals(UIManager.getColor("Spinner.background"))
                && f.lp.widthSpinForTest().getBackground().equals(UIManager.getColor("Spinner.background"))), ui(() -> f.lp.thresholdSpinForTest().getBackground()));
        focus(tf(px));
        retype("abc");
        check("输入 abc：深色主题的红色", ui(() -> tf(px0()).getForeground().equals(Theme.errFg())) && "error".equals(outline(px)), fg(px));
        run(() -> f.toggleTheme());
        Thread.sleep(300);
        check("切回浅色主题：状态栏说明 abc 没有应用，框里恢复为 81", !Theme.dark && status().contains("切换主题时，「像素尺寸」里输入的「abc」不是有效的数值，没有应用")
                && "81".equals(shown(px)) && state(px) == PendingInput.CLEAN, status());

        System.out.println("== 输入 77 后打开另一张图像（拖进窗口的路径）");
        focus(tf(px));
        retype("77");
        int c0 = clicked.get();
        Thread t = answer(1, "不保存，直接打开新图像");
        SwingUtilities.invokeLater(() -> f.openFile(edgeNoCal));
        for (int i = 0; i < 100 && !ui(() -> f.img != null && "edge_nocal.tif".equals(f.img.name)); i++) Thread.sleep(100);
        t.interrupt();
        Thread.sleep(300);
        check("先提醒，问题里写明“像素尺寸”", clicked.get() > c0 && lastDialog().contains("像素尺寸"), lastDialog());
        check("新图像沿用刚输入的 77 µm（未确认）", um() == 77 && ui(() -> f.pixelSourceForTest()) == MainFrame.PX_INHERITED, um() + " / " + ui(() -> f.pixelSourceLabel()));

        System.out.println("== 确认按钮：输入的数值就是手动值，不用确认");
        px = pixelField();
        focus(tf(px));
        retype("70");
        JComponent okBtn = ui(() -> { for (JComponent c : f.pixelConfirmsForTest()) if (c.isShowing()) return c; return null; });
        check("对勾（确认）按钮显示着", okBtn != null, null);
        if (okBtn != null) click(okBtn);
        Thread.sleep(300);
        check("点对勾：应用 70（手动输入），不弹确认菜单", um() == 70 && "手动输入".equals(ui(() -> f.pixelSourceLabel())) && ui(() -> shownPopup() == null) && status().contains("已采用输入的像素尺寸 70 µm"), status());
        run(() -> { JPopupMenu p = shownPopup(); if (p != null) p.setVisible(false); });

        System.out.println("== 线对卡：判定阈值、线宽、数据表里的标称值");
        key(VK_2, VK_CONTROL);
        check("Ctrl+2 切到线对卡", ui(() -> f.activeMode() == f.lp), null);
        open(cardF);
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(new Line2D.Double(60, 230, 940, 230), 30));
        File pl = new File(dir, "pending-lp.rsproj");
        check("保存线对卡项目", saveProject(pl) == null && ui(() -> f.lp.resultForTest()) != null && ui(() -> f.lp.resultForTest().groups.size()) >= 3, null);
        JSpinner thr = ui(() -> f.lp.thresholdSpinForTest()), wid = ui(() -> f.lp.widthSpinForTest());
        focus(tf(thr));
        retype("25");
        check("阈值框里 25 是蓝色", blue(thr) && ui(() -> f.lp.thresholdForTest()) == 10, shown(thr));
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("Ctrl+Shift+S：判定阈值 25 保存进项目", savedLp(pl, "threshold") == 25 && ui(() -> f.lp.thresholdForTest()) == 25, savedLp(pl, "threshold"));
        focus(tf(wid));
        retype("35");
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("Ctrl+Shift+S：线宽 35 保存进项目", savedLp(pl, "width") == 35 && ui(() -> f.lp.lineWidthForTest()) == 35, savedLp(pl, "width"));
        focus(tf(thr));
        retype("95");
        d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("阈值 95：提示「判定阈值」超出范围（1～90 %）；焦点回到阈值框", d != null && d.contains("「判定阈值」里输入的「95」超出范围（1～90 %）") && focusBackTo(tf(thr)), d);
        key(VK_ESCAPE);
        check("Esc：阈值框回到 25", "25".equals(shown(thr)) && state(thr) == PendingInput.CLEAN, shown(thr));
        focus(tf(wid));
        retype("2.5");
        d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("线宽 2.5：提示不是整数（不会悄悄当成 2）；焦点回到线宽框", d != null && d.contains("「线宽」里输入的「2.5」不是整数") && focusBackTo(tf(wid)), d);
        key(VK_ESCAPE);
        check("Esc 后线宽仍是 35、阈值仍是 25", "35".equals(shown(wid)) && "25".equals(shown(thr)), shown(wid) + " / " + shown(thr));

        run(() -> f.lp.selectTab(2));
        final JTable tb = ui(() -> f.lp.tableForTest());
        run(() -> tb.editCellAt(0, 3));
        Component ed = ui(() -> tb.getEditorComponent());
        focus(ed);
        retype("2.5");
        check("数据表里输入的标称值是蓝色", ui(() -> ed.getForeground().equals(Theme.accent())), null);
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        List<Object> edits = Json.list(Json.obj(project(pl), "lp"), "edits");
        boolean nominal = false;
        if (edits != null) for (Object o : edits) { Map<String, Object> e = Json.obj(o); nominal |= "nominal".equals(Json.str(e, "op")) && Json.num(e, "value") == 2.5; }
        check("Ctrl+Shift+S：第 1 组的标称值 2.5 应用并保存进项目，格子不再编辑", nominal && !ui(() -> tb.isEditing())
                && ui(() -> f.lp.resultForTest().groups.get(0).nominalByUser && f.lp.resultForTest().groups.get(0).nominalLpMm == 2.5), edits);
        run(() -> tb.editCellAt(1, 3));
        Component ed2 = ui(() -> tb.getEditorComponent());
        focus(ed2);
        retype("x");
        d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("标称值 x：提示「数据表第 2 组的标称值」里输入的「x」不是有效的数值", d != null && d.contains("「数据表第 2 组的标称值」里输入的「x」不是有效的数值"), d);
        check("格子还在编辑、文字还在、焦点回到格子里", ui(() -> tb.isEditing()) && "x".equals(ui(() -> ((JTextField) tb.getEditorComponent()).getText())) && focusBackTo(ed2), focusOwner());
        key(VK_ENTER);
        check("回车：x 不能应用，格子保持编辑、文字还在（1.5.1 回车会丢掉）", ui(() -> tb.isEditing()) && "x".equals(ui(() -> ((JTextField) tb.getEditorComponent()).getText())), status());
        key(VK_ESCAPE);
        check("Esc 撤销：不再编辑，第 2 组没有标称值改动", !ui(() -> tb.isEditing()) && !ui(() -> f.lp.resultForTest().groups.get(1).nominalByUser), null);
        run(() -> tb.editCellAt(2, 3));
        focus(ui(() -> tb.getEditorComponent()));
        retype("4");
        run(() -> f.lp.selectTab(0));                         // the table is out of sight now, the cell still being edited
        JButton lpCopy = ui(() -> buttonWithTip(f.getContentPane(), "复制结果摘要"));
        click(lpCopy);
        check("复制摘要：第 3 组的标称值 4 先应用", !ui(() -> tb.isEditing()) && ui(() -> f.lp.resultForTest().groups.get(2).nominalByUser && f.lp.resultForTest().groups.get(2).nominalLpMm == 4), null);

        System.out.println("== 线宽：输入后自动应用时保留手动修改");
        final int editsBefore = ui(() -> f.lp.editsForTest().size());
        focus(tf(wid));
        retype("36");
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        List<Object> e2 = Json.list(Json.obj(project(pl), "lp"), "edits");
        check("Ctrl+Shift+S：线宽 36 保存进项目，两处手动改的标称值都还在（1.5.2 初版会全部丢掉）", savedLp(pl, "width") == 36 && editsBefore == 2 && e2 != null && e2.size() == 2
                && ui(() -> f.lp.resultForTest().groups.get(0).nominalByUser && f.lp.resultForTest().groups.get(2).nominalByUser), editsBefore + " → " + e2);
        run(() -> { tb.editCellAt(3, 3); ((JTextField) tb.getEditorComponent()).setText("\uFF15\uFF0E\uFF15"); });   // ５．５ from a Chinese input method
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("全角的 ５．５：按 5.5 应用并保存", !ui(() -> tb.isEditing()) && ui(() -> f.lp.resultForTest().groups.get(3).nominalByUser && f.lp.resultForTest().groups.get(3).nominalLpMm == 5.5), status());
        run(() -> { tb.editCellAt(4, 3); ((JTextField) tb.getEditorComponent()).setText("x"); });
        run(() -> f.lp.deleteGroupForTest(5));
        check("删除一组时：表格里没能应用的 x 在状态栏说明", !ui(() -> tb.isEditing()) && status().contains("「数据表第 5 组的标称值」里输入的「x」不是有效的数值，没有应用"), status());

        System.out.println("== 线宽改动：组的范围略有伸缩也套得上；套不上的保留，保存前先问");
        final int n1 = ui(() -> f.lp.editsForTest().size());
        final int byUser = ui(() -> { int k = 0; for (resstudio.core.LinePairAnalyzer.Group g : f.lp.resultForTest().groups) if (g.nominalByUser) k++; return k; });
        focus(tf(wid));
        retype("20");                                  // 1.5.2 review: at 20 px one group grows by an extremum at its start
        d = keyAsked(new String[]{"继续保存项目"}, VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        final int byUser20 = ui(() -> { int k = 0; for (resstudio.core.LinePairAnalyzer.Group g : f.lp.resultForTest().groups) if (g.nominalByUser) k++; return k; });
        check("线宽 20 + Ctrl+Shift+S：不用多问，所有手动修改都套上、都保存了", d == null && savedLp(pl, "width") == 20 && byUser == 3 && byUser20 == 3
                && Json.list(Json.obj(project(pl), "lp"), "edits").size() == n1, d + " / " + byUser + " → " + byUser20);
        run(() -> {                                      // an edit no group fits any more (as after a large width change)
            Map<String, Object> e = new java.util.LinkedHashMap<String, Object>();
            e.put("op", "nominal"); e.put("a", 5000.0); e.put("b", 0.4); e.put("value", 9.0);
            f.lp.editsForTest().add(e);
        });
        focus(tf(wid));
        retype("22");
        d = keyAsked(new String[]{"取消"}, VK_S, VK_CONTROL, VK_SHIFT);
        Thread.sleep(300);
        check("线宽 22 + Ctrl+Shift+S：先说明 1 处手动修改套不上、问要不要继续；选取消就不保存", d != null && d.contains("线宽改为 22 像素后，1 处线对手动修改套不上新的分组") && d.contains("要继续保存项目吗")
                && savedLp(pl, "width") == 20 && ui(() -> f.lp.editsForTest().size()) == n1 + 1, d);
        focusBackTo(tf(wid));
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("再按 Ctrl+Shift+S：保存，套不上的那一处也在项目里", savedLp(pl, "width") == 22 && Json.list(Json.obj(project(pl), "lp"), "edits").size() == n1 + 1, null);
        check("重新打开：报告 1 处没能恢复（仍保留），其余照旧", openProject(pl) == null && ui(() -> f.lastProjectReport).contains("1 处线对手动修改没能恢复（套不上现在的分组；仍保留在项目里")
                && ui(() -> f.lp.editsForTest().size()) == n1 + 1, ui(() -> f.lastProjectReport));
        run(() -> { f.lp.editsForTest().remove(f.lp.editsForTest().size() - 1); f.lp.selectTab(0); });

        System.out.println("== 切换模式：输入的数值随之应用；不能应用的说明后恢复");
        focus(tf(thr));
        retype("30");
        key(VK_1, VK_CONTROL);
        check("Ctrl+1 切到刃边：阈值 30 已应用", ui(() -> f.activeMode() == f.edge) && ui(() -> f.lp.thresholdForTest()) == 30, ui(() -> f.lp.thresholdForTest()));
        key(VK_2, VK_CONTROL);
        focus(tf(thr));
        retype("abc");
        key(VK_1, VK_CONTROL);
        check("“abc”：照样切过去，状态栏说明没有应用，框里恢复为 30", ui(() -> f.activeMode() == f.edge) && status().contains("「判定阈值」里输入的「abc」不是有效的数值，没有应用")
                && "30".equals(shown(thr)) && ui(() -> f.lp.thresholdForTest()) == 30, status());
        key(VK_2, VK_CONTROL);
        JSpinner lpPx = pixelField();
        focus(tf(lpPx));
        retype("60");
        key(VK_1, VK_CONTROL);
        check("线对卡的像素尺寸框里输入 60，Ctrl+1：刃边模式里也是 60", um() == 60 && "60".equals(shown(pixelField())), um());

        System.out.println("== 标定对话框：实际长度");
        run(() -> f.startCalibration());
        final CalibrationTool cal = ui(() -> f.calibForTest());
        run(() -> cal.lineChanged(new Line2D.Double(100, 100, 300, 100), true));     // 200 pixels
        JSpinner mm = ui(() -> cal.mmSpinForTest());
        focus(tf(mm));
        retype("abc");
        d = laterAsked(OK, () -> cal.applyButtonForTest().doClick());
        check("实际长度 abc：提示「实际长度」里输入的「abc」不是有效的数值，标定还开着", d != null && d.contains("「实际长度」里输入的「abc」不是有效的数值") && ui(() -> f.calibrating()), d);
        check("焦点回到实际长度框里，文字还在", focusBackTo(tf(mm)) && "abc".equals(shown(mm)), focusOwner());
        key(VK_ESCAPE);
        check("Esc：撤销输入，标定仍开着", ui(() -> f.calibrating()) && state(mm) == PendingInput.CLEAN, shown(mm));
        retype("20");
        key(VK_ENTER);
        Thread.sleep(300);
        check("输入 20、回车：像素尺寸 = 20 mm ÷ 200 像素 = 100 µm", !ui(() -> f.calibrating()) && Math.abs(um() - 100) < 1e-6, um());

        System.out.println("== RAW 导入对话框");
        final RawImportDialog[] rd = new RawImportDialog[1];
        c0 = clicked.get();
        Thread t2 = answer(1, "不保存，直接打开新图像");
        SwingUtilities.invokeLater(() -> f.openFile(raw));
        for (int i = 0; i < 100 && rd[0] == null; i++) {
            Thread.sleep(100);
            for (Window w : Window.getWindows()) if (w instanceof RawImportDialog && w.isShowing()) rd[0] = (RawImportDialog) w;
        }
        t2.interrupt();
        check("RAW 对话框打开", rd[0] != null, null);
        if (rd[0] != null) {
            final JSpinner[] sp = ui(() -> rd[0].spinnersForTest());
            run(() -> rd[0].setLayoutForTest(64, 64, 0, 0, 1));
            focus(tf(sp[0]));
            retype("abc");
            check("宽度 abc：检查行说明「宽度」不是有效的数值", ui(() -> rd[0].checkTextForTest()).contains("「宽度」里输入的「abc」不是有效的数值"), ui(() -> rd[0].checkTextForTest()));
            d = laterAsked(OK, () -> rd[0].okButtonForTest().doClick());
            check("点“导入”：提示后不导入，对话框还开着，焦点回到宽度框", d != null && d.contains("「宽度」里输入的「abc」不是有效的数值") && ui(() -> rd[0].isShowing()) && focusBackTo(tf(sp[0])), d);
            focus(tf(sp[0]));
            retype("32");
            focus(tf(sp[1]));
            retype("128");
            check("输入 32 × 128（高度没按回车）：检查行按输入的数值算，完全吻合", ui(() -> rd[0].checkTextForTest()).contains("完全吻合") && state(sp[1]) == PendingInput.PENDING, ui(() -> rd[0].checkTextForTest()));
            click(ui(() -> rd[0].okButtonForTest()));
            for (int i = 0; i < 50 && !ui(() -> f.img != null && "detector.raw".equals(f.img.name)); i++) Thread.sleep(100);
            check("点“导入”：按 32 × 128 导入（不是之前的 64 × 64）", ui(() -> f.img != null && f.img.width() == 32 && f.img.height() == 128), ui(() -> f.img == null ? null : f.img.width() + " × " + f.img.height()));
        }

        System.out.println("== Ctrl+O：先应用，再选文件");
        run(() -> f.setMode(f.edge));
        px = pixelField();
        focus(tf(px));
        retype("66");
        d = keyAsked(new String[]{"取消", "Cancel"}, VK_O, VK_CONTROL);
        check("打开文件对话框之前已应用 66", d != null && um() == 66, um());

        unexpectedDialogs("结束");
        System.out.println(fails == 0 ? "UI 检查全部通过" : fails + " 项 UI 检查失败");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** the project file holds this pixel size (a save started by closing finishes in the background) */
    static boolean waitSaved(File pf, double um) throws Exception {
        for (int i = 0; i < 100; i++) {
            try { if (savedUm(pf) == um) return true; } catch (Exception e) { /* being written */ }
            Thread.sleep(100);
        }
        return false;
    }
}
