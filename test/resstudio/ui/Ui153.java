package resstudio.ui;

import ij.ImagePlus;
import ij.ImageStack;
import ij.io.FileSaver;
import ij.measure.Calibration;
import resstudio.core.ImageSource;
import resstudio.core.LinePairAnalyzer;
import resstudio.core.Measurement;
import resstudio.io.Exporter;
import resstudio.io.Json;
import resstudio.io.ProjectIO;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowEvent;
import java.awt.geom.Line2D;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static java.awt.event.KeyEvent.*;
import static resstudio.ui.UiPending.*;
import static resstudio.ui.UiProject.*;

/**
 * 1.5.3 in the window, with real key events (as {@link UiPending}): the card's whole list of nominal values (red
 * text that is not used, Enter, Esc, saving / closing / exporting stopped, projects of 1.5.2), changes made while a
 * project or image is read in the background, the image file of every comparison record (kept, checked when the
 * project is opened: the same, changed, missing, moved), and manual line-pair edits restored after a frame change,
 * a moved line and a shorter line. Exits with 1 when a check fails.
 */
public class Ui153 {
    static final String HALF = "1,1.5,2,2.5,3,3.5,4,5,6,7,8,9,10";
    static final String FULL = "１，１．５，２，２．５，３，３．５，４，"
            + "５，６，７，８，９，１０";
    static final Line2D.Double AUDIT_LINE = new Line2D.Double(53.5, 286.5, 729.5, 286.5);

    static JTextField spec() throws Exception { return ui(() -> f.lp.specFieldForTest()); }
    static String specText() throws Exception { return ui(() -> f.lp.specFieldForTest().getText()); }
    static Object specOutline() throws Exception { return ui(() -> f.lp.specFieldForTest().getClientProperty("JComponent.outline")); }
    static String specTip() throws Exception { return ui(() -> String.valueOf(f.lp.specFieldForTest().getToolTipText())); }
    static int limitType() throws Exception { return ui(() -> f.lp.resultForTest() == null ? -1 : f.lp.resultForTest().limitType); }
    static String limitShown() throws Exception { return ui(() -> f.lp.resultForTest() == null ? "" : f.lp.resultForTest().limitDisplay()); }
    static String report() throws Exception { return ui(() -> String.valueOf(f.lastProjectReport)); }

    /** opens pf; in the same event (before the background reading can finish) runs during; answers the questions */
    static String openWhile(File pf, Runnable during, String[]... answers) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        final String[] err = {"(not done)"};
        if (answers.length > 0) answerInOrder(answers);
        SwingUtilities.invokeLater(() -> { f.openProject(pf, e -> { err[0] = e; l.countDown(); }); during.run(); });
        if (!l.await(40, TimeUnit.SECONDS)) unexpectedDialogs("打开项目 " + pf.getName());
        Thread.sleep(600);
        return err[0];
    }

    /** the comparison list's row of a record: the tooltips of its labels (name, status icons) */
    static String rowTips(String recordName) throws Exception {
        return ui(() -> {
            JLabel l = label(f.edge.side(), recordName);
            StringBuilder sb = new StringBuilder();
            if (l != null) tips(l.getParent(), sb);
            return sb.toString();
        });
    }

    private static JLabel label(Container c, String text) {
        for (Component k : c.getComponents()) {
            if (k instanceof JLabel && text.equals(((JLabel) k).getText())) return (JLabel) k;
            if (k instanceof Container) { JLabel l = label((Container) k, text); if (l != null) return l; }
        }
        return null;
    }

    private static void tips(Container c, StringBuilder sb) {
        for (Component k : c.getComponents()) {
            if (k instanceof JLabel && ((JLabel) k).getToolTipText() != null) sb.append(((JLabel) k).getToolTipText()).append(" ‖ ");
            if (k instanceof Container) tips((Container) k, sb);
        }
    }

    static Map<String, Object> lpState(File pf) throws Exception { return Json.obj(ProjectIO.read(pf), "lp"); }

    /** empties the test's own output folder */
    static void clear(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File x : fs) { if (x.isDirectory()) clear(x); x.delete(); }
    }

    static JFileChooser findChooser() {
        for (Window w : Window.getWindows()) if (w instanceof JDialog && w.isShowing()) { JFileChooser c = chooserIn(w); if (c != null) return c; }
        return null;
    }

    private static JFileChooser chooserIn(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JFileChooser) return (JFileChooser) k;
            if (k instanceof Container) { JFileChooser x = chooserIn((Container) k); if (x != null) return x; }
        }
        return null;
    }

    interface Probe { void run() throws Exception; }

    /** the next file dialog: after waitMs (and probe, while it is still open) choose file and approve */
    static Thread chooserAnswer(final File file, final long waitMs, final Probe probe) {
        Thread t = new Thread(() -> {
            try {
                JFileChooser fc = null;
                for (int i = 0; i < 200 && fc == null; i++) { Thread.sleep(100); fc = ui(Ui153::findChooser); }
                if (fc == null) return;
                Thread.sleep(waitMs);
                if (probe != null) probe.run();
                final JFileChooser c = fc;
                SwingUtilities.invokeLater(() -> { c.setSelectedFile(file); c.approveSelection(); });
            } catch (Exception ex) { ex.printStackTrace(System.out); }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** a project file changed as an older version would have written it */
    static void patch(File pf, java.util.function.Consumer<Map<String, Object>> change) throws Exception {
        Map<String, Object> root = ProjectIO.read(pf);
        change.accept(root);
        ProjectIO.write(pf, root);
    }

    public static void main(String[] a) throws Exception {
        String samples = a[0], out = a[1];
        File dir = new File(out);
        clear(dir);                                    // files of an earlier run would bring up "已存在，要覆盖吗？"
        dir.mkdirs();
        File edgeCal = new File(samples, "示例_模拟钨刃边_139um.tif");
        File cardF = new File(samples, "示例_模拟线对卡_50um.tif");
        if (!edgeCal.isFile() || !cardF.isFile()) { System.out.println("示例图像不全：" + samples); System.exit(2); }
        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        java.util.prefs.Preferences.userRoot().node("resstudio").putBoolean("calibSnap", false);
        run(() -> Theme.apply(false));
        run(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        final AtomicInteger closes = new AtomicInteger();
        run(() -> f.closeHook = closes::incrementAndGet);
        robot = new Robot();
        robot.setAutoDelay(12);
        Thread.sleep(500);

        // ================================================================== the card's list of nominal values
        System.out.println("== 整卡标称值：半角、全角");
        run(() -> f.setMode(f.lp));
        open(cardF);
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(AUDIT_LINE, 35));
        JTextField sf = spec();
        focus(sf);
        key(VK_A, VK_CONTROL);
        type(HALF);
        if (!HALF.equals(specText())) {          // the display did not deliver the keys: through the event queue
            posted = true;
            System.out.println("  （键盘事件改为投递到事件队列）");
            focus(sf);
            key(VK_A, VK_CONTROL);
            type(HALF);
        }
        System.out.println("  键盘：" + (posted ? "事件队列" : "java.awt.Robot（经 X 服务器）"));
        check("键盘输入的列表还没按回车：蓝色，提示“按回车应用，Esc 撤销”，还没有采用", ui(() -> f.lp.specAppliedForTest()).isEmpty()
                && ui(() -> sf.getForeground().getRGB() == Theme.accent().getRGB()) && specTip().contains("按回车应用，Esc 撤销") && limitType() != LinePairAnalyzer.LIMIT_ESTIMATE_NEXT, specTip());
        key(VK_ENTER);
        check("回车：采用，≈ 6.01（下一组 7 lp/mm 的估计）", HALF.equals(ui(() -> f.lp.specAppliedForTest())) && limitType() == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT
                && "≈ 6.01".equals(limitShown()) && specOutline() == null && !ui(() -> sf.getForeground().getRGB() == Theme.accent().getRGB()), limitShown());
        run(() -> sf.setText(FULL));                // a Chinese input method puts the composed text into the field
        key(VK_ENTER);
        check("全角数字的同一列表：同样采用，结果不变（1.5.2 读不出，退回 ≥ 6.00）", FULL.equals(ui(() -> f.lp.specAppliedForTest())) && limitType() == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT
                && "≈ 6.01".equals(limitShown()) && specOutline() == null, limitShown());

        System.out.println("== 一项不能识别：整份列表不采用");
        File pf = new File(dir, "spec.rsproj");
        check("先保存一个项目", saveProject(pf) == null, null);
        String saved0 = text(pf);
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,1.5,2,2.5,3,3.5,4,5,6,7abc,8,9,10");
        check("「7abc」：框标红，提示指出这一项，仍按正在使用的 13 个值", "error".equals(specOutline())
                && specTip().contains("「标称值」里的「7abc」不是有效的数值，没有采用</b>：仍按正在使用的列表「1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10」计算")
                && FULL.equals(ui(() -> f.lp.specAppliedForTest())), specTip());
        check("结果仍是 ≈ 6.01（1.5.2 跳过 7、把 8 当下一组，给出接近奈奎斯特的下限）", limitType() == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT && "≈ 6.01".equals(limitShown()), limitShown());
        key(VK_ENTER);
        check("回车：不采用，状态栏给出完整说明，文字保留", status().contains("「标称值」里的「7abc」不是有效的数值，没有采用：仍按正在使用的列表「1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10」计算")
                && specText().contains("7abc") && FULL.equals(ui(() -> f.lp.specAppliedForTest())), status());
        String d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("Ctrl+Shift+S：拦下，说明「7abc」不是有效的数值、这份列表不能采用", d != null && d.contains("「标称值」里的「7abc」不是有效的数值。这份列表不能采用：请改正后再保存项目"), d);
        Thread.sleep(300);
        check("没有保存（文件不变），焦点回到框里，选中「7abc」", text(pf).equals(saved0) && focusBackTo(sf) && "7abc".equals(ui(() -> sf.getSelectedText())),
                ui(() -> sf.getSelectedText()) + " / " + focusOwner());
        d = laterAsked(OK, () -> f.dispatchEvent(new WindowEvent(f, WindowEvent.WINDOW_CLOSING)));
        check("关闭也被拦下", d != null && d.contains("7abc") && d.contains("关闭") && closes.get() == 0, d);
        focusBackTo(sf);
        JButton exp = ui(() -> buttonWithText(f.getContentPane(), "导出"));
        int c0 = clicked.get();
        Thread t = answer(1, OK);
        click(exp);
        for (int i = 0; i < 40 && clicked.get() == c0; i++) Thread.sleep(50);
        t.interrupt();
        Thread.sleep(400);
        check("点“导出”：先拦下，不弹出导出菜单", clicked.get() > c0 && lastDialog().contains("请改正后再导出") && ui(() -> shownPopup() == null), lastDialog());
        run(() -> { JPopupMenu p = shownPopup(); if (p != null) p.setVisible(false); });
        JButton copy = ui(() -> buttonWithTip(f.getContentPane(), "复制结果摘要"));
        c0 = clicked.get();
        t = answer(1, OK);
        click(copy);
        for (int i = 0; i < 40 && clicked.get() == c0; i++) Thread.sleep(50);
        t.interrupt();
        Thread.sleep(400);
        check("复制摘要也被拦下", clicked.get() > c0 && lastDialog().contains("请改正后再复制结果摘要"), lastDialog());
        focus(sf);
        key(VK_ESCAPE);
        check("Esc：框里恢复为正在使用的列表，不再标红", FULL.equals(specText()) && specOutline() == null && status().contains("已撤销「标称值」里的输入"), specText());

        System.out.println("== Infinity、0、负数、NaN");
        key(VK_A, VK_CONTROL);
        type("1,1.5,infinity,2.5");
        d = keyAsked(OK, VK_S, VK_CONTROL, VK_SHIFT);
        check("infinity：不是有效的数值，保存被拦下（1.5.2 当成 ∞）", d != null && d.contains("「infinity」不是有效的数值") && text(pf).equals(saved0), d);
        focusBackTo(sf);
        key(VK_A, VK_CONTROL);
        type("0,-2,1e309");
        check("0、-2、1e309：提示有 3 项不能识别", specTip().contains("有 3 项不能识别：「0」不是正数；「-2」不是正数；「1e309」不是有效的数值") && "error".equals(specOutline()), specTip());
        key(VK_ESCAPE);
        check("Esc：恢复", FULL.equals(specText()) && specOutline() == null, specText());

        System.out.println("== 没按回车的列表：保存、离开输入框、切换模式时采用");
        key(VK_A, VK_CONTROL);
        type(HALF);
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("输入半角列表不按回车，Ctrl+Shift+S：先采用，项目里是这份列表", HALF.equals(Json.str(lpState(pf), "spec")) && HALF.equals(ui(() -> f.lp.specAppliedForTest())), null);
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,2,3");
        focus(tf(ui(() -> f.lp.thresholdSpinForTest())));
        check("离开输入框（点到判定阈值框）：采用 1, 2, 3", "1,2,3".equals(ui(() -> f.lp.specAppliedForTest())), ui(() -> f.lp.specAppliedForTest()));
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,2,3,x");
        focus(tf(ui(() -> f.lp.thresholdSpinForTest())));
        check("不能采用的列表离开输入框：文字保留、仍标红、没有采用", "1,2,3,x".equals(specText()) && "error".equals(specOutline()) && "1,2,3".equals(ui(() -> f.lp.specAppliedForTest())), specText());
        focus(sf);
        key(VK_A, VK_CONTROL);
        run(() -> sf.setText(FULL));
        key(VK_1, VK_CONTROL);
        check("没按回车的全角列表 + Ctrl+1：切换时采用", FULL.equals(ui(() -> f.lp.specAppliedForTest())) && ui(() -> f.activeMode() == f.edge), null);
        key(VK_2, VK_CONTROL);

        System.out.println("== 切换模式、切换主题：不能采用的输入说明后恢复");
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,2,x");
        key(VK_1, VK_CONTROL);
        check("Ctrl+1：照样切过去，状态栏说明「x」没有采用，框里恢复", ui(() -> f.activeMode() == f.edge) && status().contains("「标称值」里的「x」不是有效的数值，没有采用，框里恢复为正在使用的列表")
                && FULL.equals(specText()), status());
        key(VK_2, VK_CONTROL);
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,2,y");
        run(() -> f.toggleTheme());
        Thread.sleep(300);
        check("切到深色主题：说明「y」没有采用，框里恢复，文字是深色主题的普通颜色", Theme.dark && status().contains("「y」不是有效的数值，没有采用") && FULL.equals(specText())
                && ui(() -> sf.getForeground().equals(UIManager.getColor("TextField.foreground"))), status());
        focus(sf);
        key(VK_A, VK_CONTROL);
        type("1,2,z");
        check("深色主题里的红色", ui(() -> sf.getForeground().getRGB() == Theme.errFg().getRGB()) && "error".equals(specOutline()), String.valueOf(ui(() -> sf.getForeground())));
        key(VK_ESCAPE);
        run(() -> f.toggleTheme());
        Thread.sleep(300);

        System.out.println("== 保存、重开、摘要用的是同一份列表");
        focus(sf);
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("Ctrl+Shift+S：保存的是正在使用的列表（全角写成半角，1.5.2 也读得出）", HALF.equals(Json.str(lpState(pf), "spec")) && Json.integer(Json.obj(lpState(pf), "current"), "limitType", -1) == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT,
                Json.str(lpState(pf), "spec"));
        check("重新打开：同样的列表和结果，与保存时一致", openProject(pf) == null && HALF.equals(specText()) && limitType() == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT
                && report().contains("重新计算的结果与保存时一致") && !report().contains("标称值"), report());
        run(() -> f.lp.copySummary());
        check("复制摘要：写明实际采用的 13 个值", clipboard().contains("卡上标称值（实际采用）：1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10 lp/mm，共 13 个"), null);

        System.out.println("== 1.5.2 保存的项目");
        File old = new File(dir, "old152.rsproj");
        run(() -> f.lp.setSpecApplied("1,1.5,2,2.5,3,3.5,4,5,6,7abc,8,9,10"));   // as 1.5.2 kept it: the readable part used
        run(() -> f.lp.reevaluate());
        check("（1.5.2 的做法：只用能识别的 12 项，给出接近奈奎斯特的下限）", limitType() == LinePairAnalyzer.LIMIT_LOWER_NYQUIST, limitShown());
        check("保存这样的项目", saveProject(old) == null, null);
        check("打开 1.5.2 带「7abc」的项目：结果与保存时一致，打开报告说明这一项没有采用", openProject(old) == null && report().contains("重新计算的结果与保存时一致")
                && report().contains("标称值里的「7abc」不是有效的数值，没有采用：按其余 12 个值"), report());
        check("框标黄，提示和结果警告都写明「7abc」没有采用", "warning".equals(specOutline()) && specTip().contains("「7abc」不是有效的数值，没有采用")
                && ui(() -> f.lp.resultForTest().allWarnings().toString()).contains("标称值里的「7abc」不是有效的数值，没有采用"), specTip());
        run(() -> f.lp.selectTab(0));
        focus(sf);
        key(VK_S, VK_CONTROL, VK_SHIFT);
        awaitSave();
        check("没有输入别的：照常可以保存（列表原样留在项目里）", "1,1.5,2,2.5,3,3.5,4,5,6,7abc,8,9,10".equals(Json.str(lpState(old), "spec")) && !ui(() -> f.savingForTest()), null);
        focus(sf);
        key(VK_A, VK_CONTROL);
        type(HALF);
        key(VK_ENTER);
        check("改正后按回车：采用，≈ 6.01，不再标黄", HALF.equals(ui(() -> f.lp.specAppliedForTest())) && limitType() == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT && specOutline() == null, limitShown());
        patch(pf, root -> {                          // as 1.5.2 saved the full-width list: nothing read, a lower bound
            root.put("app", "Resolution Studio 1.5.2");
            Json.obj(root, "lp").put("spec", FULL);
            Map<String, Object> cur = Json.obj(Json.obj(root, "lp"), "current");
            cur.put("limitType", (double) LinePairAnalyzer.LIMIT_LOWER);
            cur.put("limitText", "≥ 6.00 lp/mm");
        });
        Thread t2 = answer(1, "不保存，直接打开项目");
        String e = openProject(pf);
        t2.interrupt();
        check("打开 1.5.2 保存的全角列表项目：说明现在读出 13 个值（那时一个也没读出），结果因此与保存时不同", e == null
                && report().contains("标称值按现在的规则读出 13 个值（1.5.2 及以前读出 0 个：那时不认全角数字和中文句号），结果可能因此与保存时不同")
                && report().contains("与保存时不同：线对卡 极限分辨率 ≥ 6.00 lp/mm → ≈ 6.01 lp/mm"), report());

        // ================================================================== changes while a project is being read
        System.out.println("== 打开项目的后台读取期间又改了分析");
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        File pe = new File(dir, "edge.rsproj");
        check("保存刃边项目", saveProject(pe) == null, null);
        final JSpinner px = pixelField();
        e = openWhile(pe, () -> px.setValue(100.0), new String[]{"取消"});
        check("读取期间改像素尺寸为 100：替换前再问（写明像素尺寸），选取消：保留当前分析", "cancel".equals(e) && lastDialog().contains("像素尺寸") && um() == 100
                && status().contains("已取消打开项目：加载期间当前分析有改动，当前分析保持不变"), lastDialog() + " / " + um());
        e = openWhile(pe, () -> {}, new String[]{"不保存，直接打开项目"});
        check("（先前的改动：打开前照常问，选不保存）项目打开，像素尺寸回到 139", e == null && Math.abs(um() - 139) < 0.01, String.valueOf(um()));
        int asked0 = clicked.get();
        e = openWhile(pe, () -> {});
        check("读取期间没有改动：不多问，直接打开", e == null && clicked.get() == asked0, String.valueOf(clicked.get() - asked0));
        e = openWhile(pe, () -> PendingInput.field(px).setText("100"), new String[]{"取消"});
        check("读取期间输入 100 没按回车：先应用（与回车一样）再问；取消后 100 保留", "cancel".equals(e) && lastDialog().contains("像素尺寸") && um() == 100, lastDialog());
        e = openWhile(pe, () -> {}, new String[]{"不保存，直接打开项目"});
        e = openWhile(pe, () -> PendingInput.field(px).setText("12abc"), OK);
        check("读取期间输入 12abc：说明不能应用，这次打开取消", "cancel".equals(e) && lastDialog().contains("「像素尺寸」里输入的「12abc」不是有效的数值，不能应用。请改正后再打开项目")
                && "12abc".equals(shown(px)), lastDialog());
        run(() -> PendingInput.discard(px));
        e = openWhile(pe, () -> f.edge.selectRoi(new Rectangle(300, 100, 220, 300)), new String[]{"不保存，直接打开项目"});
        check("读取期间重画选区：再问（写明刃边选区），选不保存：按项目恢复", e == null && lastDialog().contains("刃边选区") && new Rectangle(350, 120, 160, 260).equals(ui(() -> f.edge.roiForTest())),
                lastDialog() + " / " + ui(() -> f.edge.roiForTest()));
        run(() -> f.resetProjectForTest());
        e = openWhile(pe, () -> f.edge.saveCurrent("读取期间加的记录"), new String[]{"取消"});
        check("没有关联项目、读取期间加入对比记录：再问（记录没保存到项目），取消后记录保留", "cancel".equals(e) && lastDialog().contains("1 条对比记录还没有保存到项目")
                && ui(() -> f.edge.savedCount()) == 1, lastDialog());
        run(() -> f.resetProjectForTest());
        check("打开项目", openProject(pe) == null, null);
        final File other = new File(dir, "edge_other.tif");
        Files.copy(edgeCal.toPath(), other.toPath(), StandardCopyOption.REPLACE_EXISTING);
        c0 = clicked.get();
        answerInOrder(new String[]{"取消"});
        SwingUtilities.invokeLater(() -> { f.openFile(other); px.setValue(90.0); });
        for (int i = 0; i < 60 && clicked.get() == c0; i++) Thread.sleep(100);
        Thread.sleep(500);
        check("打开图像的后台读取期间改了像素尺寸：同样再问，取消后仍是原来的图像和 90 µm", clicked.get() > c0 && lastDialog().contains("打开新图像后会丢失")
                && "示例_模拟钨刃边_139um.tif".equals(ui(() -> f.img.name)) && um() == 90, lastDialog() + " / " + ui(() -> f.img.name));

        // ================================================================== the image file of every comparison record
        System.out.println("== 对比记录的来源图像");
        File mdir = new File(dir, "multi");
        mdir.mkdirs();
        File ea = new File(mdir, "edge_a.tif"), eb = new File(mdir, "edge_b.tif");
        Files.copy(edgeCal.toPath(), ea.toPath(), StandardCopyOption.REPLACE_EXISTING);
        ImagePlus src = new ij.io.Opener().openImage(edgeCal.getPath());
        ImagePlus nocal = new ImagePlus("edge_b.tif", src.getProcessor().duplicate());
        nocal.setCalibration(src.getCalibration());
        new FileSaver(nocal).saveAsTiff(eb.getPath());
        run(() -> f.resetProjectForTest());
        Thread t3 = answer(1, "不保存，直接打开新图像");
        open(ea);
        t3.interrupt();
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent("A"));
        open(eb);
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent("B"));
        File mp = new File(mdir, "multi.rsproj");
        check("两张图像各一条记录，保存项目", saveProject(mp) == null && ui(() -> f.edge.savedCount()) == 2, null);
        List<Object> recs = Json.list(Json.obj(ProjectIO.read(mp), "edge"), "saved");
        Map<String, Object> sa = Json.obj(Json.obj(recs.get(0)), "source"), sb = Json.obj(Json.obj(recs.get(1)), "source");
        check("项目里每条记录都有自己的图像文件：路径、相对路径、大小、SHA-256", sa != null && sb != null && ea.getAbsolutePath().equals(Json.str(sa, "path")) && "edge_a.tif".equals(Json.str(sa, "relative"))
                && ProjectIO.sha256(ea).equals(Json.str(sa, "sha256")) && ProjectIO.sha256(eb).equals(Json.str(sb, "sha256")) && Json.num(sa, "size", -1) == ea.length(), String.valueOf(sa));
        check("重新打开：另一张图像 edge_a.tif 核对一致", openProject(mp) == null && report().contains("对比记录用到的其他图像：edge_a.tif 一致")
                && rowTips("A").contains("已核对，与保存项目时相同"), report());
        File ea2 = new File(mdir, "edge_a_moved.tif");
        Files.move(ea.toPath(), ea2.toPath());
        check("edge_a.tif 移走后打开：报告“找不到”，记录旁有提示", openProject(mp) == null && report().contains("edge_a.tif 找不到")
                && rowTips("A").contains("来源图像找不到"), report() + " / " + rowTips("A"));
        File csv = new File(dir, "compare.csv");
        Exporter.compareCsv(csv, ui(() -> f.edge.records()));
        String txt = text(csv);
        check("对比 CSV：A 的来源文件核对为“找不到”，B 一致", txt.contains("# 来源文件核对,找不到,已核对，与保存项目时相同"), txt.split("\n").length > 7 ? txt.split("\n")[7] : txt);
        Files.move(ea2.toPath(), ea.toPath());
        byte[] orig = Files.readAllBytes(ea.toPath());
        byte[] ch = orig.clone();
        ch[ch.length - 1] ^= 1;
        Files.write(ea.toPath(), ch);
        check("内容改过（大小不变）：报告“已改变”", openProject(mp) == null && report().contains("edge_a.tif 已改变") && rowTips("A").contains("来源图像文件已改变"), report());
        Files.write(ea.toPath(), orig);
        check("改回原样：一致", openProject(mp) == null && report().contains("edge_a.tif 一致"), report());
        File moved = new File(dir, "moved");
        moved.mkdirs();
        for (File x : new File[]{ea, eb, mp}) Files.copy(x.toPath(), new File(moved, x.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
        for (File x : new File[]{ea, eb}) Files.delete(x.toPath());
        File mp2 = new File(moved, "multi.rsproj");
        check("项目和图像一起搬到别的文件夹：按相对路径找到，核对一致", openProject(mp2) == null && report().contains("edge_a.tif 一致")
                && report().contains("与保存时相同"), report());
        check("再保存", saveProject(mp2) == null, null);
        Map<String, Object> sa2 = Json.obj(Json.obj(Json.list(Json.obj(ProjectIO.read(mp2), "edge"), "saved").get(0)), "source");
        check("再保存：记录的路径改为新位置", new File(moved, "edge_a.tif").getAbsolutePath().equals(Json.str(sa2, "path")) && "edge_a.tif".equals(Json.str(sa2, "relative")), String.valueOf(sa2));

        // ================================================================== manual line-pair edits restored
        System.out.println("== 线对手动修改：换帧、剖面线平移、剖面线变短");
        ImagePlus card = new ij.io.Opener().openImage(cardF.getPath());
        ImageStack st = new ImageStack(card.getWidth(), card.getHeight());
        st.addSlice(card.getProcessor().duplicate());
        ij.process.ImageProcessor noisy = card.getProcessor().duplicate();
        noisy.noise(1.5);
        st.addSlice(noisy);
        ImagePlus two = new ImagePlus("card2.tif", st);
        two.setCalibration(card.getCalibration());
        File card2 = new File(dir, "card2.tif");
        new FileSaver(two).saveAsTiffStack(card2.getPath());
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.lp));
        Thread t4 = answer(1, "不保存，直接打开新图像");
        open(card2);
        t4.interrupt();
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(AUDIT_LINE, 35));
        final int n = ui(() -> f.lp.resultForTest().groups.size());
        run(() -> f.lp.setNominalForTest(0, "1.1"));
        run(() -> f.lp.deleteGroupForTest(n - 1));
        run(() -> f.lp.toggleReferenceForTest(2));
        final double ref0 = ui(() -> f.lp.resultForTest().reference.freqCyc);
        check("手动：第 1 组标称值 1.1、删掉最后一组、第 3 组作 CTF 参照", ui(() -> f.lp.resultForTest().groups.size()) == n - 1 && ui(() -> f.lp.resultForTest().groups.get(0).nominalLpMm) == 1.1
                && ui(() -> f.lp.resultForTest().reference.refLocked), null);
        run(() -> f.setFrameForTest(2, false));
        Thread.sleep(300);
        check("换到第 2 帧（加了噪声）：三处手动修改都还在，没有“套不上”的说明", ui(() -> f.lp.resultForTest().groups.size()) == n - 1 && ui(() -> f.lp.resultForTest().groups.get(0).nominalLpMm) == 1.1
                && ui(() -> f.lp.resultForTest().reference.refLocked) && !status().contains("套不上") && !status().contains("找不到了"), status());
        run(() -> f.setFrameForTest(1, true));
        Thread.sleep(300);
        check("换成多帧平均：同样都在", ui(() -> f.lp.resultForTest().groups.size()) == n - 1 && ui(() -> f.lp.resultForTest().reference.refLocked), status());
        run(() -> f.setFrameForTest(1, false));
        File lpp = new File(dir, "edits.rsproj");
        check("保存", saveProject(lpp) == null, null);
        check("重新打开：手动修改全部恢复，结果一致", openProject(lpp) == null && report().contains("重新计算的结果与保存时一致") && !report().contains("没能恢复")
                && ui(() -> f.lp.resultForTest().groups.size()) == n - 1 && ui(() -> f.lp.resultForTest().reference.refLocked), report());
        patch(lpp, root -> {                         // the line moved 2 pixels along itself: every group moves 2 pixels
            List<Object> l = Json.list(Json.obj(root, "lp"), "line");
            for (int i = 0; i < 4; i += 2) l.set(i, ((Number) l.get(i)).doubleValue() + 2);
        });
        check("剖面线沿自身平移 2 像素：手动修改照样套上", openProject(lpp) == null && !report().contains("没能恢复")
                && ui(() -> f.lp.resultForTest().groups.size()) == n - 1 && ui(() -> f.lp.resultForTest().groups.get(0).nominalLpMm) == 1.1
                && ui(() -> f.lp.resultForTest().reference.refLocked && Math.abs(f.lp.resultForTest().reference.freqCyc - ref0) < 0.02 * ref0), report());
        patch(lpp, root -> {                         // a line half as long: the last groups are not on it
            List<Object> l = Json.list(Json.obj(root, "lp"), "line");
            double x0 = ((Number) l.get(0)).doubleValue(), x1 = ((Number) l.get(2)).doubleValue();
            l.set(2, x0 + (x1 - x0) * 0.45);
        });
        check("剖面线短了一半：前面的修改照样套上；最后一组的删除套不上，报告说明并保留在项目里", openProject(lpp) == null
                && report().contains("1 处线对手动修改没能恢复（套不上现在的分组；仍保留在项目里") && ui(() -> f.lp.resultForTest().groups.get(0).nominalLpMm) == 1.1
                && ui(() -> f.lp.editsForTest().size()) == 2, report());

        // ================================================================== found by the review of 1.5.3
        System.out.println("== 读取期间打开了保存对话框：对话框关掉、保存完之后才替换");
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.edge));
        Thread t5 = answer(1, "不保存，直接打开新图像");
        open(edgeCal);
        t5.interrupt();
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent("mine-1"));
        run(() -> f.edge.saveCurrent("mine-2"));
        final File mine = new File(dir, "mine.rsproj");
        final Object[] seen = new Object[1];
        Thread saveDlg = chooserAnswer(mine, 2500, () -> seen[0] = ui(() -> f.edge.savedCount()));
        answerInOrder(new String[]{"不保存，直接打开项目"});
        final CountDownLatch lo = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> { f.openProject(pe, x -> lo.countDown()); f.saveProject(false); });
        lo.await(60, TimeUnit.SECONDS);
        saveDlg.join(10000);
        awaitSave();
        Thread.sleep(500);
        List<Object> mr = Json.list(Json.obj(ProjectIO.read(mine), "edge"), "saved");
        check("保存对话框开着时没有替换当前分析（仍是 2 条记录，项目已读完）", Integer.valueOf(2).equals(seen[0]), String.valueOf(seen[0]));
        check("mine.rsproj 里是原来的分析：mine-1、mine-2（1.5.2 会写进刚打开的项目）", mr != null && mr.size() == 2 && "mine-1".equals(Json.str(Json.obj(mr.get(0)), "name")),
                String.valueOf(mr == null ? null : mr.size()));
        check("之后项目照常打开", pe.equals(ui(() -> f.projectFileForTest())) && ui(() -> f.edge.savedCount()) == 0, String.valueOf(ui(() -> f.projectFileForTest())));

        System.out.println("== 项目自己的图像换了位置、手动找到");
        File own = new File(dir, "own");
        own.mkdirs();
        File oa = new File(own, "edge_a.tif"), ob = new File(own, "edge_b.tif");
        Files.copy(new File(moved, "edge_a.tif").toPath(), oa.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(new File(moved, "edge_b.tif").toPath(), ob.toPath(), StandardCopyOption.REPLACE_EXISTING);
        run(() -> f.resetProjectForTest());
        open(ob);
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent("B1"));
        open(oa);
        run(() -> f.edge.selectRoi(new Rectangle(350, 120, 160, 260)));
        run(() -> f.edge.saveCurrent("A1"));
        File op = new File(own, "own.rsproj");
        check("保存（项目的图像是 edge_a.tif，A1 在它上面测的）", saveProject(op) == null, null);
        File away = new File(own, "elsewhere");
        away.mkdirs();
        File oa2 = new File(away, "edge_a.tif");
        Files.move(oa.toPath(), oa2.toPath());
        Thread fc = chooserAnswer(oa2, 300, null);
        answerInOrder(new String[]{"找到图像…"});
        e = openProject(op);
        fc.join(5000);
        check("手动找到项目的图像：在它上面测的 A1 也核对一致（不是“找不到”）", e == null && report().contains("图像 edge_a.tif，与保存时相同") && !report().contains("edge_a.tif 找不到")
                && rowTips("A1").contains("已核对，与保存项目时相同") && !rowTips("A1").contains("来源图像找不到"), report() + " / " + rowTips("A1"));
        check("再保存：A1 的路径改为找到的位置", saveProject(op) == null
                && oa2.getAbsolutePath().equals(Json.str(Json.obj(Json.obj(Json.list(Json.obj(ProjectIO.read(op), "edge"), "saved").get(1)), "source"), "path")), null);
        byte[] oab = Files.readAllBytes(oa2.toPath());
        byte[] oac = oab.clone();
        oac[oac.length - 1] ^= 1;
        Files.write(oa2.toPath(), oac);
        answerInOrder(new String[]{"仍要打开"});
        e = openProject(op);
        check("项目的图像改过、仍要打开：报告说与保存时不同，“其他图像”里不再重复列出它；A1 旁提示已改变", e == null && report().contains("与保存时不同")
                && !report().contains("edge_a.tif 已改变") && report().contains("对比记录用到的其他图像：edge_b.tif 一致") && rowTips("A1").contains("来源图像文件已改变"), report());
        Files.write(oa2.toPath(), oab);
        check("改回：一致", openProject(op) == null && report().contains("图像 edge_a.tif，与保存时相同"), report());

        System.out.println("== ImageJ 读不了的文件改按 RAW 导入：读取期间的改动同样先问");
        File junk = new File(dir, "junk.xyz");
        Files.write(junk.toPath(), new byte[1000]);
        final JSpinner px2 = pixelField();
        c0 = clicked.get();
        answerInOrder(new String[]{"是", "是(Y)", "Yes", "Yes(Y)"}, new String[]{"取消"});
        SwingUtilities.invokeLater(() -> { f.openFile(junk); px2.setValue(77.0); });
        for (int i = 0; i < 80 && clicked.get() < c0 + 2; i++) Thread.sleep(100);
        Thread.sleep(600);
        boolean rawShown = false;
        for (Window w : Window.getWindows()) rawShown |= w instanceof RawImportDialog && w.isShowing();
        check("先问 RAW，再问读取期间的改动；取消后不弹出 RAW 对话框，图像和 77 µm 保持", clicked.get() >= c0 + 2 && lastDialog().contains("打开新图像后会丢失") && !rawShown
                && "edge_a.tif".equals(ui(() -> f.img.name)) && um() == 77, lastDialog() + " / " + rawShown);
        for (Window w : Window.getWindows()) if (w instanceof RawImportDialog && w.isShowing()) run(() -> w.dispose());

        System.out.println("== 读取期间在标称值里输入不能采用的列表：取消原因写进状态栏");
        e = openWhile(op, () -> {}, new String[]{"不保存，直接打开项目"});
        run(() -> f.setMode(f.lp));
        e = openWhile(op, () -> f.lp.specFieldForTest().setText("1, 2, 3abc"), OK);
        check("说明「3abc」不能采用、这次打开取消，状态栏写明是哪一项", "cancel".equals(e) && status().contains("已取消打开项目：「标称值」里的「3abc」不是有效的数值"), status());
        run(() -> f.lp.discardSpec());

        System.out.println("== 手改的项目：标称值里有换行");
        patch(op, root -> Json.obj(root, "lp").put("spec", "1,\n1.5, 2"));
        e = openProject(op);
        check("照常打开，框里不会一直是“没采用”，也不算有改动", e == null && !ui(() -> f.lp.specPending()) && !ui(() -> f.anyPendingInput()) && !ui(() -> f.projectChanged()), specText());
        closesDirectly("打开后什么也没改就关闭", closes);

        unexpectedDialogs("结束");
        System.out.println(fails == 0 ? "UI 检查全部通过" : fails + " 项 UI 检查失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
