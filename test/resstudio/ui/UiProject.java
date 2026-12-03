package resstudio.ui;

import ij.ImagePlus;
import ij.io.FileSaver;
import ij.measure.Calibration;
import resstudio.core.LinePairAnalyzer;
import resstudio.core.MTFResult;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * UI checks for 1.5: the 1.4 review's D (every curve of an exported comparison chart keeps its origin and warnings)
 * and B / C / E in the window, and projects — save, open, restore exactly, notice a changed or missing image.
 * Exits with 1 when a check fails.
 */
public class UiProject {
    static MainFrame f;
    static int fails;

    static void check(String name, boolean ok, Object detail) {
        if (!ok) fails++;
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + name + (detail == null ? "" : "  (" + detail + ")"));
    }

    static <T> T ui(Callable<T> c) throws Exception {
        final Object[] r = new Object[1];
        final Exception[] e = new Exception[1];
        SwingUtilities.invokeAndWait(() -> { try { r[0] = c.call(); } catch (Exception ex) { e[0] = ex; } });
        if (e[0] != null) throw e[0];
        @SuppressWarnings("unchecked") T t = (T) r[0];
        return t;
    }

    static void run(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }

    static void open(File file) throws Exception {
        final Object before = ui(() -> f.img);
        SwingUtilities.invokeLater(() -> f.openFile(file));      // a question would block invokeAndWait
        for (int i = 0; i < 100; i++) {
            Thread.sleep(100);
            if (ui(() -> f.img != null && f.img != before && f.img.name.equals(file.getName()))) break;
            if (i == 40) unexpectedDialogs("打开 " + file.getName());
        }
        Thread.sleep(300);
    }

    /** a question nobody expected (for instance unsaved changes found where there are none): fail, say what it was, cancel it */
    static void unexpectedDialogs(String during) {
        for (Window w : Window.getWindows()) {
            if (!(w instanceof JDialog) || !w.isShowing()) continue;
            check("没有意外的对话框（" + during + "）", false, dialogText(w));
            JButton b = button(w, new String[]{"取消", "Cancel", "否", "No"});
            if (b != null) SwingUtilities.invokeLater(b::doClick);
        }
    }

    /** the texts of a dialog's labels, without HTML */
    static String dialogText(Container c) {
        StringBuilder sb = new StringBuilder();
        for (Component k : c.getComponents()) {
            if (k instanceof JLabel && ((JLabel) k).getText() != null) sb.append(((JLabel) k).getText().replaceAll("<[^>]*>", "")).append(' ');
            if (k instanceof Container) sb.append(dialogText((Container) k));
        }
        return sb.toString();
    }

    /** texts of the dialogs answered by {@link #answer} / {@link #answerInOrder}, newest last */
    static final List<String> dialogTexts = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());

    /** buttons clicked by {@link #answer} / {@link #answerInOrder} so far */
    static final java.util.concurrent.atomic.AtomicInteger clicked = new java.util.concurrent.atomic.AtomicInteger();

    /** clicks the first button with one of these texts in the next modal dialog(s), from a helper thread */
    static Thread answer(final int dialogs, final String... texts) {
        Thread t = new Thread(() -> {
            int done = 0;
            for (int k = 0; k < 300 && done < dialogs; k++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                for (Window w : Window.getWindows()) {
                    if (!(w instanceof JDialog) || !w.isShowing()) continue;
                    JButton b = button(w, texts);
                    if (b != null) { final JButton bb = b; dialogTexts.add(dialogText(w)); SwingUtilities.invokeLater(bb::doClick); clicked.incrementAndGet(); done++; try { Thread.sleep(300); } catch (InterruptedException e) { return; } break; }
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** the text of the last dialog answered */
    static String lastDialog() { return dialogTexts.isEmpty() ? "" : dialogTexts.get(dialogTexts.size() - 1); }

    /** runs a, which may ask a question; answers it with button and says whether it was asked (and stops waiting otherwise) */
    static boolean asked(String button, Runnable a) throws Exception {
        int c0 = clicked.get();
        Thread t = answer(1, button);
        run(a);
        for (int i = 0; i < 20 && clicked.get() == c0; i++) Thread.sleep(50);
        t.interrupt();
        Thread.sleep(400);
        return clicked.get() > c0;
    }

    /** closing must ask, name what changed, and stay open on 取消 */
    static void closeAsks(String what, String named, java.util.concurrent.atomic.AtomicInteger closes) throws Exception {
        int c0 = closes.get();
        boolean q = asked("取消", () -> f.requestClose());
        check(what + "：关闭前提醒，问题里写明“" + named + "”，选“取消”后不关闭", q && closes.get() == c0 && lastDialog().contains(named), lastDialog());
    }

    static void closesDirectly(String what, java.util.concurrent.atomic.AtomicInteger closes) throws Exception {
        int c0 = closes.get();
        boolean q = asked("取消", () -> f.requestClose());
        check(what + "：直接关闭，不提醒", !q && closes.get() == c0 + 1, q ? lastDialog() : null);
    }

    /** opens the project again without saving the changes (the question comes when there are any) */
    static void reopen(File pf) throws Exception {
        Thread t = answer(1, "不保存，直接打开项目");
        String e = openProject(pf);
        t.interrupt();
        check("重新打开 " + pf.getName(), e == null && !ui(() -> f.projectChanged()), e);
    }

    static String title() throws Exception { Thread.sleep(900); return ui(() -> f.getTitle()); }   // the marker follows within 0.7 s

    /** answers the next modal dialogs in turn: the k-th dialog gets the first button whose text is in answers[k] */
    static void answerInOrder(final String[]... answers) {
        Thread t = new Thread(() -> {
            int done = 0;
            for (int k = 0; k < 600 && done < answers.length; k++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                for (Window w : Window.getWindows()) {
                    if (!(w instanceof JDialog) || !w.isShowing()) continue;
                    JButton b = button(w, answers[done]);
                    if (b != null) { final JButton bb = b; dialogTexts.add(dialogText(w)); SwingUtilities.invokeLater(bb::doClick); clicked.incrementAndGet(); done++; try { Thread.sleep(400); } catch (InterruptedException e) { return; } break; }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    static String text(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8); }

    static void await(CountDownLatch l) throws Exception { l.await(60, TimeUnit.SECONDS); Thread.sleep(300); }

    static JButton button(Container c, String[] texts) {
        for (Component k : c.getComponents()) {
            if (k instanceof JButton) for (String t : texts) if (t.equals(((JButton) k).getText())) return (JButton) k;
            if (k instanceof Container) { JButton b = button((Container) k, texts); if (b != null) return b; }
        }
        return null;
    }

    static String saveProject(File pf) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        final String[] err = new String[1];
        run(() -> f.writeProject(pf, e -> { err[0] = e; l.countDown(); }));
        l.await(60, TimeUnit.SECONDS);
        return err[0];
    }

    static String openProject(File pf) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        final String[] err = new String[1];
        SwingUtilities.invokeLater(() -> f.openProject(pf, e -> { err[0] = e; l.countDown(); }));
        if (!l.await(25, TimeUnit.SECONDS)) { unexpectedDialogs("打开项目 " + pf.getName()); l.await(10, TimeUnit.SECONDS); }
        Thread.sleep(300);
        return err[0];
    }

    /** a TIFF with only the plain tags, no ImageJ description: 8-bit w × h, resolution num/den per unit (2 inch, 3 cm) */
    static void plainTiff(File f, int w, int h, int resUnit, long num, long den) throws Exception {
        int n = 12, ifd = 8, data = ifd + 2 + n * 12 + 4, xres = data, yres = data + 8, pix = data + 16;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(pix + w * h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(ifd).putShort((short) n);
        int[][] e = {{256, 4, 1, w}, {257, 4, 1, h}, {258, 3, 1, 8}, {259, 3, 1, 1}, {262, 3, 1, 1}, {273, 4, 1, pix}, {277, 3, 1, 1},
                {278, 4, 1, h}, {279, 4, 1, w * h}, {282, 5, 1, xres}, {283, 5, 1, yres}, {296, 3, 1, resUnit}};
        for (int[] t : e) {
            b.putShort((short) t[0]).putShort((short) t[1]).putInt(t[2]);
            if (t[1] == 3) b.putShort((short) t[3]).putShort((short) 0); else b.putInt(t[3]);
        }
        b.putInt(0);
        b.putInt((int) num).putInt((int) den).putInt((int) num).putInt((int) den);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.put((byte) (x < w / 2 ? 40 : 200));
        Files.write(f.toPath(), b.array());
    }

    public static void main(String[] a) throws Exception {
        String samples = a[0], out = a[1];
        File dir = new File(out);
        dir.mkdirs();
        File edgeCal = new File(samples, "示例_模拟钨刃边_139um.tif");
        File tilted = new File(samples, "示例_倾斜线对卡_50um.tif");
        if (!edgeCal.isFile() || !tilted.isFile()) { System.out.println("示例图像不全：" + samples); System.exit(2); }
        ImagePlus src = new ij.io.Opener().openImage(edgeCal.getPath());
        ImagePlus nocal = new ImagePlus("edge_nocal.tif", src.getProcessor().duplicate());
        nocal.setCalibration(new Calibration());
        File edgeNoCal = new File(dir, "edge_nocal.tif");
        new FileSaver(nocal).saveAsTiff(edgeNoCal.getPath());
        ImagePlus c50 = new ImagePlus("cal50.tif", src.getProcessor().duplicate());
        c50.getCalibration().setUnit("mm"); c50.getCalibration().pixelWidth = 0.05; c50.getCalibration().pixelHeight = 0.05;
        File c50F = new File(dir, "cal50.tif");
        new FileSaver(c50).saveAsTiff(c50F.getPath());
        File cmF = new File(dir, "plain_cm.tif");
        plainTiff(cmF, 400, 300, 3, 15000, 127);
        byte[] inv = new byte[256];
        for (int i = 0; i < 256; i++) inv[i] = (byte) (255 - i);
        BufferedImage gi = new BufferedImage(200, 100, BufferedImage.TYPE_BYTE_INDEXED, new IndexColorModel(8, 256, inv, inv, inv));
        for (int y = 0; y < 100; y++) for (int x = 0; x < 200; x++) gi.getRaster().setSample(x, y, 0, (x / 10) % 2 == 0 ? 30 : 180);
        File invGif = new File(dir, "inverse.gif");
        javax.imageio.ImageIO.write(gi, "gif", invGif);
        byte[] rr = new byte[256], z = new byte[256];
        for (int i = 0; i < 256; i++) rr[i] = (byte) Math.round(i * i / 255.0);   // a smooth red scale: looks like false colour
        BufferedImage pi = new BufferedImage(200, 100, BufferedImage.TYPE_BYTE_INDEXED, new IndexColorModel(8, 256, rr, z, z));
        for (int y = 0; y < 100; y++) for (int x = 0; x < 200; x++) pi.getRaster().setSample(x, y, 0, x < 100 + y * 0.06 ? 50 : 200);
        File palGif = new File(dir, "palette.gif");
        javax.imageio.ImageIO.write(pi, "gif", palGif);
        File shortRaw = new File(dir, "short.raw");
        Files.write(shortRaw.toPath(), new byte[64]);

        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        run(() -> Theme.apply(false));
        run(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        run(() -> f.setMode(f.edge));
        Rectangle roi = new Rectangle(350, 120, 160, 260), roi2 = new Rectangle(330, 400, 180, 300);

        System.out.println("== 1.4 审查 D：对比图逐条写明来源和警告");
        open(edgeCal);
        open(edgeNoCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent(null));
        run(() -> f.edge.selectRoi(null));                        // Esc: no current result, one saved curve
        List<String> cap = ui(() -> f.edge.chartCaption());
        String cs = String.join("\n", cap);
        check("没有当前结果时：注记写这条历史曲线的图例名称", cs.contains("【#1 水平向 · edge_nocal】"), cap.get(0));
        check("没有当前结果时：注记写“未确认”和来源", cs.contains("未确认") && cs.contains("沿用上一张图像"), null);
        check("没有当前结果时：注记写全部警告", cs.contains("警告：像素尺寸 139 µm 沿用自上一张图像"), null);
        check("注记写质量状态", cs.contains("状态：像素尺寸未确认"), null);
        run(() -> f.edge.selectRoi(roi2));
        cs = String.join("\n", ui(() -> f.edge.chartCaption()));
        check("有当前结果时：历史曲线和当前选区都各有一段", cs.contains("【#1 水平向 · edge_nocal】") && cs.contains("【当前选区】") && cs.contains("2 条曲线"), null);
        check("对比记录旁的状态标记", ui(() -> recordCaution(f)), null);
        run(() -> f.setMode(f.lp));
        run(() -> f.lp.selectTab(1));
        List<String> lc = ui(() -> f.lp.chartCaption());
        check("线对 CTF 图叠加的刃边曲线也写明来源和警告", lc != null && String.join("\n", lc).contains("叠加的刃边 MTF 曲线") && String.join("\n", lc).contains("未确认"), lc);
        run(() -> f.setMode(f.edge));
        run(() -> f.resetProjectForTest());

        System.out.println("== 项目：刃边（选区、参数、对比记录）");
        open(edgeCal);
        run(() -> f.edge.setOversampleForTest(1));                 // 8×
        run(() -> f.edge.setHammingForTest(false));
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("记录 A"));
        run(() -> f.edge.selectRoi(roi2));
        final double m20 = ui(() -> f.edge.currentResult().mtf20);
        File pf = new File(dir, "edge 项目.rsproj");
        check("保存项目", saveProject(pf) == null && pf.isFile(), pf.length() + " 字节");
        check("标题显示项目名", ui(() -> f.getTitle()).contains("edge 项目.rsproj"), ui(() -> f.getTitle()));
        String txt = new String(Files.readAllBytes(pf.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        check("项目里有图像的 SHA-256 和相对路径", txt.contains("\"sha256\": \"") && txt.contains("\"relative\""), null);
        // change everything
        open(c50F);
        run(() -> f.edge.setOversampleForTest(0));
        run(() -> f.edge.setHammingForTest(true));
        // the records are those saved in pf: replacing them loses nothing, so no question
        check("打开项目", openProject(pf) == null, ui(() -> f.lastProjectReport));
        check("图像恢复", "示例_模拟钨刃边_139um.tif".equals(ui(() -> f.img.name)), ui(() -> f.img.name));
        check("选区恢复", roi2.equals(ui(() -> f.edge.roiForTest())), ui(() -> f.edge.roiForTest()));
        check("参数恢复（8 倍过采样、不加窗）", ui(() -> f.edge.settingsForTest().oversample) == 8 && !ui(() -> f.edge.settingsForTest().hammingWindow), null);
        check("对比记录恢复", ui(() -> f.edge.savedForTest().size()) == 1 && "记录 A".equals(ui(() -> f.edge.savedForTest().get(0).name)), null);
        check("当前结果与保存时相同", ui(() -> f.edge.currentResult() != null && f.edge.currentResult().mtf20 == m20), null);
        check("像素尺寸：从文件读取", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_FILE && Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6, ui(() -> f.pixelSourceLabel()));
        check("报告：结果一致", ui(() -> f.lastProjectReport).contains("与保存时相同") && ui(() -> f.lastProjectReport).contains("一致"), ui(() -> f.lastProjectReport));

        System.out.println("== 项目：线对卡（摆正、剖面、参数、手动修改、参照组）");
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.lp));
        open(tilted);
        final double ang = ui(() -> f.lpViewTransform().angleDeg);
        check("倾斜卡自动摆正", Math.abs(ang) > 1, ang);
        run(() -> f.lp.setSpec("1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10"));
        // a horizontal line across the bars in the straightened view: through the card's middle
        final double cy = ui(() -> (double) f.lpViewTransform().viewH / 2);
        final double vw = ui(() -> (double) f.lpViewTransform().viewW);
        run(() -> f.lp.setLineForTest(new Line2D.Double(vw * 0.08, cy, vw * 0.92, cy), 30));
        run(() -> f.lp.setThresholdForTest(15));
        LinePairAnalyzer.Result r0 = ui(() -> f.lp.resultForTest());
        check("线对卡识别出多组", r0 != null && r0.groups.size() >= 5, r0 == null ? null : r0.groups.size());
        run(() -> f.lp.toggleReferenceForTest(1));
        run(() -> f.lp.setNominalForTest(2, "2.5"));
        run(() -> f.lp.deleteGroupForTest(f.lp.resultForTest().groups.size() - 1));
        final LinePairAnalyzer.Result r1 = ui(() -> f.lp.resultForTest());
        final String lim1 = r1.limitDisplay();
        final int g1 = r1.groups.size(), e1 = ui(() -> f.lp.editsForTest().size());
        final double ref1 = r1.reference.freqCyc;
        check("手动修改记录了 2 处（标称值、删除）", e1 == 2, e1);
        File pf2 = new File(dir, "card.rsproj");
        check("保存线对项目", saveProject(pf2) == null, null);
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        check("打开线对项目", openProject(pf2) == null, ui(() -> f.lastProjectReport));
        check("回到线对卡模式", ui(() -> f.activeMode() == f.lp), null);
        check("摆正角度恢复（不重新检测）", ui(() -> f.lpViewTransform().angleDeg) == ang, ui(() -> f.lpViewTransform().angleDeg));
        LinePairAnalyzer.Result r2 = ui(() -> f.lp.resultForTest());
        check("组数、极限分辨率恢复", r2 != null && r2.groups.size() == g1 && lim1.equals(r2.limitDisplay()), r2 == null ? null : r2.groups.size() + " " + r2.limitDisplay() + " vs " + g1 + " " + lim1);
        check("手动指定的参照组恢复", r2 != null && r2.reference.refLocked && r2.reference.freqCyc == ref1, null);
        check("手动修改全部重放", ui(() -> f.lp.editsForTest().size()) == e1, ui(() -> f.lp.editsForTest().size()));
        check("线宽、阈值恢复", ui(() -> f.lp.lineWidthForTest()) == 30 && ui(() -> f.lp.resultForTest()) != null, null);
        check("报告：结果一致", ui(() -> f.lastProjectReport).contains("一致"), ui(() -> f.lastProjectReport));

        System.out.println("== 项目：沿用、未确认的像素尺寸原样恢复");
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        open(edgeNoCal);
        run(() -> f.edge.selectRoi(roi));
        File pf3 = new File(dir, "inherited.rsproj");
        check("保存", saveProject(pf3) == null, null);
        open(c50F);
        check("打开", openProject(pf3) == null && !ui(() -> f.lastProjectReport).contains("没能恢复"), ui(() -> f.lastProjectReport));
        check("像素尺寸来源：沿用、未确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_INHERITED && ui(() -> f.pixelUnconfirmed()), ui(() -> f.pixelSourceLabel()));
        check("数值 139 µm（不是 cal50 的 50 µm）", Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6, ui(() -> f.pixelMm()));
        check("结果仍带“未确认”警告", ui(() -> f.edge.currentResult().warnings.toString()).contains("沿用自"), null);
        check("✓ 按钮可见", ui(() -> f.pixelConfirmsForTest().get(0).isVisible()), null);
        check("警告里写“对勾（确认）按钮”，不用 ✓ 字符（导出图片的字体里可能没有）", !ui(() -> f.pixelWarning()).contains("✓") && ui(() -> f.pixelWarning()).contains("对勾（确认）按钮"), ui(() -> f.pixelWarning()));

        System.out.println("== 项目：图像被改过 / 找不到");
        File copy = new File(dir, "edge_copy.tif");
        Files.copy(edgeCal.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        open(copy);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("copy-A"));
        File pf4 = new File(dir, "copy.rsproj");
        check("保存", saveProject(pf4) == null, null);
        ImagePlus changed = new ij.io.Opener().openImage(copy.getPath());
        changed.getProcessor().blurGaussian(2.0);                 // a blurrier edge: the result must change
        new FileSaver(changed).saveAsTiff(copy.getPath());
        answer(1, "仍要打开");
        check("改过的图像：提示后仍可打开", openProject(pf4) == null, ui(() -> f.lastProjectReport));
        check("报告写明图像与保存时不同、结果不同", ui(() -> f.lastProjectReport).contains("图像 edge_copy.tif，与保存时不同")
                && ui(() -> f.lastProjectReport).contains("重新计算的结果与保存时不同") && ui(() -> f.lastProjectReport).contains("MTF20"), ui(() -> f.lastProjectReport));
        Files.move(copy.toPath(), new File(dir, "edge_copy_moved.tif").toPath(), StandardCopyOption.REPLACE_EXISTING);
        answer(1, "只恢复对比记录");
        check("找不到图像：可只恢复对比记录", openProject(pf4) == null, ui(() -> f.lastProjectReport));
        check("对比记录已恢复", ui(() -> f.edge.savedForTest().size()) == 1 && "copy-A".equals(ui(() -> f.edge.savedForTest().get(0).name)), null);
        check("报告写明只恢复了对比记录", ui(() -> f.lastProjectReport).contains("只恢复了"), ui(() -> f.lastProjectReport));
        check("没有图像时不把窗口记为这个项目（以免另存时把别的图像写进去）", ui(() -> f.projectFileForTest()) == null, ui(() -> f.projectFileForTest()));

        System.out.println("== 线对卡（摆正过的画面）：在刃边模式下换帧后结果不变");
        ImagePlus tc = new ij.io.Opener().openImage(tilted.getPath());
        ij.ImageStack st2 = new ij.ImageStack(tc.getWidth(), tc.getHeight());
        st2.addSlice(tc.getProcessor().duplicate());
        st2.addSlice(tc.getProcessor().duplicate());
        ImagePlus tstack = new ImagePlus("tilted_stack.tif", st2);
        tstack.setCalibration(tc.getCalibration().copy());
        File tstackF = new File(dir, "tilted_stack.tif");
        new FileSaver(tstack).saveAsTiffStack(tstackF.getPath());
        run(() -> f.setMode(f.lp));
        open(tstackF);
        run(() -> f.lp.setSpec("1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10"));
        final double cy2 = ui(() -> (double) f.lpViewTransform().viewH / 2), vw2 = ui(() -> (double) f.lpViewTransform().viewW);
        run(() -> f.lp.setLineForTest(new Line2D.Double(vw2 * 0.08, cy2, vw2 * 0.92, cy2), 30));
        final LinePairAnalyzer.Result a1 = ui(() -> f.lp.resultForTest());
        run(() -> f.setMode(f.edge));
        run(() -> f.setFrameForTest(2, false));                    // the line-pair mode computes again, in the background
        run(() -> f.setMode(f.lp));
        final LinePairAnalyzer.Result a2 = ui(() -> f.lp.resultForTest());
        check("换帧后剖面仍在原来的位置（按线对卡自己的画面方向）", a2 != a1 && a2 != null && Math.abs(a2.profile.ix0 - a1.profile.ix0) < 1e-9 && Math.abs(a2.profile.iy0 - a1.profile.iy0) < 1e-9,
                a2 == null ? null : a2.profile.ix0 + "," + a2.profile.iy0 + " vs " + a1.profile.ix0 + "," + a1.profile.iy0);
        check("换帧后组数和极限分辨率不变（两帧相同）", a2 != null && a2.groups.size() == a1.groups.size() && a2.limitDisplay().equals(a1.limitDisplay()),
                a2 == null ? null : a2.groups.size() + " " + a2.limitDisplay() + " vs " + a1.groups.size() + " " + a1.limitDisplay());
        run(() -> f.setMode(f.edge));

        System.out.println("== 关闭窗口前提醒保存对比记录");
        check("打开项目后：记录没有未保存的改动", !ui(() -> f.edge.recordsChanged), null);
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("new"));
        check("加入对比后：有未保存的改动", ui(() -> f.edge.recordsChanged), null);
        answer(1, "取消");
        run(() -> f.requestClose());
        check("关闭时提醒，选“取消”后窗口仍在", ui(() -> f.isDisplayable() && f.isVisible()), null);
        File pf5 = new File(dir, "close.rsproj");
        check("保存项目", saveProject(pf5) == null, null);
        check("保存后：没有未保存的改动（关闭时不再提醒）", !ui(() -> f.edge.recordsChanged), null);

        System.out.println("== 1.5 审查 H1：保存项目期间的改动");
        run(() -> f.setMode(f.edge));
        run(() -> f.resetProjectForTest());
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("h1-a"));
        File ph = new File(dir, "race.rsproj");
        final CountDownLatch lh = new CountDownLatch(1);
        // added in the same event-thread task as the save starts: certainly while the file is being written
        run(() -> { f.writeProject(ph, e -> lh.countDown()); f.edge.selectRoi(roi2); f.edge.saveCurrent("h1-b"); });
        await(lh);
        String ht = text(ph);
        check("保存期间加入的记录不在项目里，仍标为未保存（关闭时会提醒）", ht.contains("h1-a") && !ht.contains("h1-b") && ui(() -> f.edge.recordsChanged), null);
        check("同一张图像：窗口关联这个项目", ph.equals(ui(() -> f.projectFileForTest())), ui(() -> f.projectFileForTest()));
        check("状态栏说明保存期间的改动不在项目里", ui(() -> f.statusForTest()).contains("保存期间对比记录有改动"), ui(() -> f.statusForTest()));
        final resstudio.io.LoadedImage other = resstudio.io.ImageOpener.open(c50F);
        File ph2 = new File(dir, "race2.rsproj");
        final CountDownLatch lh2 = new CountDownLatch(1);
        run(() -> { f.writeProject(ph2, e -> lh2.countDown()); f.setImage(other, null, null, 1); });
        await(lh2);
        check("保存期间换了图像：窗口不关联这个项目（以免下次保存把另一张图的分析写进去）", ui(() -> f.projectFileForTest()) == null && !ui(() -> f.getTitle()).contains("race2"), ui(() -> f.getTitle()));
        check("状态栏说明保存期间换了图像", ui(() -> f.statusForTest()).contains("保存期间换了图像"), ui(() -> f.statusForTest()));
        check("项目文件照样写好（是保存时的图像）", text(ph2).contains("示例_模拟钨刃边_139um.tif"), null);

        System.out.println("== 1.5 审查 H1：打开项目期间加入的记录");
        run(() -> f.resetProjectForTest());
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("keep-1"));
        answerInOrder(new String[]{"不保存，直接打开项目"}, new String[]{"取消", "Cancel"});
        final CountDownLatch lo = new CountDownLatch(1);
        final String[] lerr = new String[1];
        run(() -> { f.openProject(ph, e -> { lerr[0] = e; lo.countDown(); }); f.edge.selectRoi(roi2); f.edge.saveCurrent("keep-2"); });
        await(lo);
        check("加载期间又加了记录：再问一次，取消后两条记录都在", "cancel".equals(lerr[0]) && ui(() -> f.edge.savedCount()) == 2, lerr[0] + " " + ui(() -> f.edge.savedCount()));

        System.out.println("== 1.5 审查 M5：项目旁边有同名的另一张图像");
        run(() -> f.resetProjectForTest());
        File dA = new File(dir, "expA"), dB = new File(dir, "expB");
        dA.mkdirs(); dB.mkdirs();
        File imgA = new File(dA, "edge.tif");
        Files.copy(edgeCal.toPath(), imgA.toPath(), StandardCopyOption.REPLACE_EXISTING);
        ImagePlus blurred = new ij.io.Opener().openImage(edgeCal.getPath());
        blurred.getProcessor().blurGaussian(2);
        new FileSaver(blurred).saveAsTiff(new File(dB, "edge.tif").getPath());
        open(imgA);
        run(() -> f.edge.selectRoi(roi));
        File pA = new File(dA, "exp.rsproj"), pB = new File(dB, "exp 副本.rsproj");
        check("保存", saveProject(pA) == null, null);
        Files.copy(pA.toPath(), pB.toPath(), StandardCopyOption.REPLACE_EXISTING);
        open(edgeCal);
        check("打开复制到另一处的项目：用原来位置上相同的图像，不问", openProject(pB) == null && imgA.getAbsoluteFile().equals(ui(() -> f.img.file.getAbsoluteFile())),
                ui(() -> f.img.file) + " " + ui(() -> f.lastProjectReport));
        check("报告：与保存时相同、结果一致", ui(() -> f.lastProjectReport).contains("与保存时相同") && ui(() -> f.lastProjectReport).contains("一致"), ui(() -> f.lastProjectReport));

        System.out.println("== 1.5 审查 M1：项目里的摆正角度被改坏");
        String cardTxt = text(pf2);
        File pbad = new File(dir, "bad-angle.rsproj");
        Files.write(pbad.toPath(), cardTxt.replaceFirst("\"lpAngle\": [-0-9.eE]+", "\"lpAngle\": 1e999").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check("照常打开，说明角度无效、按原始方向", openProject(pbad) == null && ui(() -> f.lastProjectReport).contains("摆正角度无效"), ui(() -> f.lastProjectReport));
        check("窗口关联到这个项目、按原始方向", pbad.equals(ui(() -> f.projectFileForTest())) && ui(() -> f.lpViewTransform().angleDeg) == 0, ui(() -> f.projectFileForTest()));
        run(() -> f.setMode(f.edge));

        System.out.println("== 1.5 审查 M3：手动框出的组作 CTF 参照");
        File cardF = new File(samples, "示例_模拟线对卡_50um.tif");
        run(() -> f.setMode(f.lp));
        open(cardF);
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(new Line2D.Double(60, 230, 940, 230), 30));
        final LinePairAnalyzer.Group g3 = ui(() -> f.lp.resultForTest().groups.get(2));
        final double pxm = ui(() -> f.pixelMm());
        run(() -> f.lp.addManualGroupForTest((g3.startPos - 3) * pxm, (g3.endPos + 3) * pxm));
        final int mi = ui(() -> { List<LinePairAnalyzer.Group> gs = f.lp.resultForTest().groups; for (int i = 0; i < gs.size(); i++) if (gs.get(i).manual) return i; return -1; });
        run(() -> f.lp.toggleReferenceForTest(mi));
        final LinePairAnalyzer.Result m0 = ui(() -> f.lp.resultForTest());
        check("手动组作参照", m0.reference != null && m0.reference.manual && m0.reference.refLocked, null);
        File pm = new File(dir, "manual-ref.rsproj");
        check("保存", saveProject(pm) == null, null);
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        check("打开", openProject(pm) == null, ui(() -> f.lastProjectReport));
        final LinePairAnalyzer.Result m1 = ui(() -> f.lp.resultForTest());
        boolean sameCtf = m1 != null && m1.groups.size() == m0.groups.size();
        for (int i = 0; sameCtf && i < m0.groups.size(); i++) sameCtf = Math.abs(m1.groups.get(i).ctf - m0.groups.get(i).ctf) < 1e-9;
        check("参照仍是手动组、锁定；每组 CTF 与保存时相同", m1 != null && m1.reference != null && m1.reference.manual && m1.reference.refLocked && sameCtf, m1 == null ? null : m1.reference);
        check("报告：结果一致", ui(() -> f.lastProjectReport).contains("一致") && !ui(() -> f.lastProjectReport).contains("参照组没能恢复"), ui(() -> f.lastProjectReport));
        // the check compares every group's CTF, not only the limit
        java.util.Map<String, Object> rootM = resstudio.io.ProjectIO.read(pm);
        List<Object> ctfs = resstudio.io.Json.list(resstudio.io.Json.obj(resstudio.io.Json.obj(rootM, "lp"), "current"), "ctf");
        ctfs.set(1, ((Number) ctfs.get(1)).doubleValue() * 0.9);
        File pm2 = new File(dir, "manual-ref-edited.rsproj");
        resstudio.io.ProjectIO.write(pm2, rootM);
        check("保存的 CTF 与重新计算的不同时，报告指出", openProject(pm2) == null && ui(() -> f.lastProjectReport).contains("1 组的 CTF 不同"), ui(() -> f.lastProjectReport));
        run(() -> f.setMode(f.edge));

        System.out.println("== 1.5 复核 N4：先指定参照组、再手动重框同一组");
        run(() -> f.setMode(f.lp));
        open(cardF);
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(new Line2D.Double(60, 230, 940, 230), 30));
        run(() -> f.lp.toggleReferenceForTest(2));                // lock the automatic 3rd group …
        final LinePairAnalyzer.Group a3 = ui(() -> f.lp.resultForTest().groups.get(2));
        run(() -> f.lp.addManualGroupForTest((a3.startPos - 3) * pxm, (a3.endPos + 3) * pxm));   // … then mark it by hand
        final LinePairAnalyzer.Result n0 = ui(() -> f.lp.resultForTest());
        check("参照随之移到手动框出的这一组", n0.reference != null && n0.reference.manual && n0.reference.refLocked, n0.reference == null ? null : n0.reference.freq);
        File pn = new File(dir, "lock-then-mark.rsproj");
        check("保存", saveProject(pn) == null, null);
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        check("重新打开：结果与保存时一致", openProject(pn) == null && ui(() -> f.lastProjectReport).contains("一致"), ui(() -> f.lastProjectReport));
        run(() -> f.setMode(f.edge));

        System.out.println("== 1.5 审查 L7：手动选择的颜色处理与自动的相同");
        run(() -> f.resetProjectForTest());
        open(invGif);
        run(() -> { f.applyColorMode(0); f.applyColorMode(1); });
        check("手动选回按显示的灰度", !ui(() -> f.img.colorModeAuto) && ui(() -> f.img.colorMode) == 1, ui(() -> f.img.colorNote));
        File pc = new File(dir, "manual-colour.rsproj");
        check("保存", saveProject(pc) == null, null);
        open(edgeCal);
        check("打开后仍是手动选择", openProject(pc) == null && !ui(() -> f.img.colorModeAuto) && ui(() -> f.img.colorNote).contains("手动选择"), ui(() -> f.img.colorNote));

        System.out.println("== 1.5 审查 L4：只恢复对比记录时不说恢复了旋转计算");
        File rotImg = new File(dir, "rot_img.tif");
        Files.copy(edgeCal.toPath(), rotImg.toPath(), StandardCopyOption.REPLACE_EXISTING);
        open(rotImg);
        run(() -> f.edge.rotateBoxForTest().setSelected(true));
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("rot"));
        File pr = new File(dir, "rot.rsproj");
        check("保存", saveProject(pr) == null, null);
        run(() -> f.edge.rotateBoxForTest().setSelected(false));   // an unsaved change of rot.rsproj
        Files.delete(rotImg.toPath());
        answer(1, "不保存，直接打开新图像");
        open(edgeCal);
        answer(1, "只恢复对比记录");
        check("只恢复对比记录", openProject(pr) == null && ui(() -> f.lastProjectReport).contains("只恢复了 1 条"), ui(() -> f.lastProjectReport));
        check("报告不提旋转计算，旋转仍关闭", !ui(() -> f.lastProjectReport).contains("旋转") && !ui(() -> f.edge.rotateBoxForTest().isSelected()), ui(() -> f.lastProjectReport));
        run(() -> f.resetProjectForTest());

        System.out.println("== 1.5 复核 N5：项目里没有校验值时仍核对文件大小");
        run(() -> f.resetProjectForTest());
        File n5img = new File(dir, "n5.tif");
        Files.copy(edgeCal.toPath(), n5img.toPath(), StandardCopyOption.REPLACE_EXISTING);
        open(n5img);
        run(() -> f.edge.selectRoi(roi));
        File pn5 = new File(dir, "n5.rsproj");
        check("保存", saveProject(pn5) == null, null);
        java.util.Map<String, Object> r5 = resstudio.io.ProjectIO.read(pn5);
        resstudio.io.Json.obj(r5, "image").remove("sha256");    // as if the file had been unreadable when saving
        resstudio.io.ProjectIO.write(pn5, r5);
        ImagePlus smaller = new ij.io.Opener().openImage(edgeCal.getPath());
        smaller.setRoi(0, 0, 600, 600);
        new FileSaver(smaller.crop()).saveAsTiff(n5img.getPath());
        open(edgeCal);
        answer(1, "仍要打开");
        check("文件大小不同：提示“与保存时不同”", openProject(pn5) == null && ui(() -> f.lastProjectReport).contains("与保存时不同"), ui(() -> f.lastProjectReport));

        System.out.println("== 1.5 复核 N7：保存还没完成时再保存、关闭窗口");
        run(() -> f.resetProjectForTest());
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("n7"));
        File q1 = new File(dir, "q1.rsproj"), q2 = new File(dir, "q2.rsproj");
        final CountDownLatch lq = new CountDownLatch(2);
        final String[] qe = new String[2];
        run(() -> { f.writeProject(q1, e -> { qe[0] = e; lq.countDown(); }); f.writeProject(q2, e -> { qe[1] = e; lq.countDown(); }); });
        await(lq);
        check("第二次保存等第一次写完后接着写，两个文件都在", qe[0] == null && qe[1] == null && q1.isFile() && q2.isFile() && q2.equals(ui(() -> f.projectFileForTest())), qe[0] + " " + qe[1]);
        final int clicks0 = clicked.get();
        answer(1, "取消");
        final CountDownLatch lq3 = new CountDownLatch(1);
        File q3 = new File(dir, "q3.rsproj");
        // closing while a save runs waits for it; records added meanwhile are unsaved, so the usual question follows
        run(() -> { f.writeProject(q3, e -> lq3.countDown()); f.edge.saveCurrent("n7-b"); f.requestClose(); });
        await(lq3);
        Thread.sleep(1500);
        check("保存期间点关闭：先写完项目，再提醒未保存的记录；选“取消”后窗口仍在", q3.isFile() && clicked.get() == clicks0 + 1 && ui(() -> f.isDisplayable() && f.isVisible()),
                "提醒 " + (clicked.get() - clicks0) + " 次");
        File[] tmps = dir.listFiles((d0, n) -> n.endsWith(".tmp"));
        check("没有留下临时文件", tmps != null && tmps.length == 0, tmps == null ? null : java.util.Arrays.toString(tmps));
        run(() -> f.resetProjectForTest());

        System.out.println("== 1.5.1：有未保存的改动时，关闭、打开新图像或项目前先提醒");
        final java.util.concurrent.atomic.AtomicInteger closes = new java.util.concurrent.atomic.AtomicInteger();
        run(() -> f.closeHook = closes::incrementAndGet);           // closing would end the test program
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("u-1"));
        File pu = new File(dir, "unsaved.rsproj");
        check("保存", saveProject(pu) == null, null);
        closesDirectly("完整保存后没有任何改动", closes);
        check("标题没有“未保存”", !title().contains("（未保存）"), ui(() -> f.getTitle()));
        run(() -> { f.edge.selectTab(1); f.setMode(f.lp); f.setMode(f.edge); f.edge.selectTab(0); });
        check("只切换图表页和模式：不算改动", !ui(() -> f.projectChanged()), null);

        run(() -> f.setPixelUm(100, MainFrame.PX_MANUAL));
        check("改了像素尺寸：标题显示“未保存”", title().contains("unsaved.rsproj（未保存）"), ui(() -> f.getTitle()));
        closeAsks("保存后只改像素尺寸", "像素尺寸", closes);
        reopen(pu);
        check("重新打开后：像素尺寸回到保存时的 139 µm、标题没有“未保存”", Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6 && !title().contains("（未保存）"), ui(() -> f.getTitle()));

        run(() -> f.edge.selectRoi(null));                        // Esc
        closeAsks("保存后清空选区", "刃边选区", closes);
        run(() -> f.edge.selectRoi(roi));                         // the same selection again
        check("又框回保存时的选区：不再算改动", !ui(() -> f.projectChanged()), null);
        closesDirectly("改了又改回", closes);

        run(() -> f.edge.deleteRecordForTest(0));
        check("删掉最后一条记录后列表为空", ui(() -> f.edge.savedCount()) == 0, null);
        closeAsks("删掉最后一条对比记录", "对比记录", closes);
        reopen(pu);
        run(() -> f.edge.setRecordVisibleForTest(0, false));
        closeAsks("隐藏一条对比记录", "对比记录", closes);
        reopen(pu);

        // opening another image or project
        final Object img0 = ui(() -> f.img);
        run(() -> f.setPixelUm(120, MainFrame.PX_MANUAL));
        boolean q = asked("取消", () -> f.openFile(c50F));
        Thread.sleep(500);
        check("有改动时打开新图像：先提醒，选“取消”后仍是原来的图像和改动", q && lastDialog().contains("打开新图像") && ui(() -> f.img) == img0
                && Math.abs(ui(() -> f.pixelMm()) - 0.120) < 1e-9, lastDialog());
        File pv = new File(dir, "other.rsproj");
        Files.copy(pu.toPath(), pv.toPath(), StandardCopyOption.REPLACE_EXISTING);
        final CountDownLatch lpv = new CountDownLatch(1);
        Thread tq = answer(1, "保存");
        SwingUtilities.invokeLater(() -> f.openProject(pv, e -> lpv.countDown()));
        await(lpv);
        tq.interrupt();
        String savedText = text(pu);
        check("有改动时打开另一个项目：选“保存”先把改动存进原来的项目，再打开", lastDialog().contains("打开项目") && savedText.contains("\"um\": 120")
                && pv.equals(ui(() -> f.projectFileForTest())), lastDialog());
        run(() -> f.setPixelUm(130, MainFrame.PX_MANUAL));
        q = asked("不保存，直接打开新图像", () -> f.openFile(c50F));
        for (int i = 0; i < 50 && !"cal50.tif".equals(ui(() -> f.img.name)); i++) Thread.sleep(100);
        check("选“不保存”：打开新图像，项目文件不变", q && "cal50.tif".equals(ui(() -> f.img.name)) && ui(() -> f.projectFileForTest()) == null
                && !text(pv).contains("\"um\": 130"), ui(() -> f.img.name));

        // only line-pair work, no comparison records
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.lp));
        open(cardF);
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(new Line2D.Double(60, 230, 940, 230), 30));
        File pl = new File(dir, "lp-only.rsproj");
        check("保存线对项目（没有对比记录）", saveProject(pl) == null && ui(() -> f.edge.savedCount()) == 0, null);
        run(() -> f.lp.deleteGroupForTest(0));
        closeAsks("只做线对分析、删掉一组", "线对手动修改", closes);
        reopen(pl);

        // a change made while the file is being written
        final CountDownLatch lbg = new CountDownLatch(1);
        File pl2 = new File(dir, "lp-bg.rsproj");
        run(() -> { f.writeProject(pl2, e -> lbg.countDown()); f.lp.setThresholdForTest(20); });
        await(lbg);
        check("保存期间改了阈值：保存后仍算未保存的改动", ui(() -> f.projectChanged()) && pl2.equals(ui(() -> f.projectFileForTest()))
                && !text(pl2).contains("\"threshold\": 20"), ui(() -> f.statusForTest()));
        closeAsks("保存期间的改动", "线对参数", closes);
        run(() -> f.setMode(f.edge));

        // a project saved before the line-pair mode was ever shown: its view is straightened automatically on the first
        // visit, as it would have been before saving, and that is no change; the straighten button is one
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.edge));
        open(edgeCal);
        File pa = new File(dir, "auto-view.rsproj");
        check("保存（没看过线对卡模式）", saveProject(pa) == null && text(pa).contains("\"lpAngle\": null"), null);
        reopen(pa);
        run(() -> f.setMode(f.lp));
        check("重新打开后第一次切到线对卡模式：自动摆正，不算改动", Math.abs(ui(() -> f.lpViewTransform().angleDeg)) > 1 && !ui(() -> f.projectChanged()),
                ui(() -> f.lpViewTransform().angleDeg));
        run(() -> f.toggleStraighten());
        check("点摆正按钮恢复原始方向：算改动（线对卡画面方向）", ui(() -> f.projectChanged()) && ui(() -> f.changeSummary()).contains("线对卡画面方向"), ui(() -> f.changeSummary()));
        run(() -> f.closeHook = null);
        Thread tn = answer(1, "不保存，直接打开新图像");
        run(() -> f.setMode(f.edge));
        open(palGif);
        tn.interrupt();
        run(() -> f.closeHook = closes::incrementAndGet);
        run(() -> f.edge.selectRoi(new Rectangle(40, 10, 120, 80)));
        MTFResult pres = ui(() -> f.edge.currentResult());
        check("调色板图像（自动判断）：结果说明写出这个假设和怎样改", pres != null && String.join(" ", pres.infos).contains("程序自动判断按颜色序号分析") && String.join(" ", pres.infos).contains("「颜色」"),
                pres == null ? ui(() -> f.statusForTest()) : pres.infos);
        check("质量状态写出“调色板按颜色序号（自动判断）”", pres != null && resstudio.io.Exporter.edgeStatus(pres).contains("调色板按颜色序号（自动判断）"), pres == null ? null : resstudio.io.Exporter.edgeStatus(pres));
        run(() -> f.applyColorMode(1));
        MTFResult pr2 = ui(() -> f.edge.currentResult());
        check("手动改成按颜色亮度后：不再是假设", pr2 != null && !resstudio.io.Exporter.edgeStatus(pr2).contains("自动判断"), pr2 == null ? null : resstudio.io.Exporter.edgeStatus(pr2));

        System.out.println("== 1.5.1 复核：只算真正的改动；换帧保留线对的手动修改；保存期间排队的操作都执行");
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.lp));
        open(tstackF);                                            // two identical frames of the tilted card
        run(() -> f.lp.setSpec("1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10"));
        final double cy3 = ui(() -> (double) f.lpViewTransform().viewH / 2), vw3 = ui(() -> (double) f.lpViewTransform().viewW);
        run(() -> f.lp.setLineForTest(new Line2D.Double(vw3 * 0.08, cy3, vw3 * 0.92, cy3), 30));
        run(() -> f.lp.deleteGroupForTest(f.lp.resultForTest().groups.size() - 1));
        File pk = new File(dir, "keep-edits.rsproj");
        check("保存", saveProject(pk) == null && ui(() -> f.lp.editsForTest().size()) == 1, null);
        run(() -> f.setMode(f.edge));
        run(() -> f.setFrameForTest(2, false));
        run(() -> f.setFrameForTest(1, false));
        run(() -> f.setMode(f.lp));
        check("刃边模式下换帧再换回：线对的手动修改仍在，不算改动", ui(() -> f.lp.editsForTest().size()) == 1 && !ui(() -> f.projectChanged()),
                ui(() -> f.lp.editsForTest().size()) + " " + (ui(() -> f.projectChanged()) ? ui(() -> f.changeSummary()) : ""));
        run(() -> f.toggleStraighten());                          // back to the original orientation …
        run(() -> f.toggleStraighten());                          // … and straightened again, at the same angle
        check("摆正按钮关了又开（角度不变）：不算改动", !ui(() -> f.projectChanged()), ui(() -> f.projectChanged()) ? ui(() -> f.changeSummary()) : null);
        run(() -> f.lp.setNominalForTest(2, "2.2"));
        run(() -> f.lp.setNominalForTest(2, ""));
        check("标称值改了又清掉：不算改动", !ui(() -> f.projectChanged()), ui(() -> f.projectChanged()) ? ui(() -> f.changeSummary()) : null);
        run(() -> f.setMode(f.edge));
        run(() -> f.resetProjectForTest());
        run(() -> f.setMode(f.lp));
        open(cardF);                                              // the straight card: nothing to straighten
        run(() -> f.lp.setSpec(""));
        run(() -> f.lp.setLineForTest(new Line2D.Double(60, 230, 940, 230), 30));
        File ps = new File(dir, "straight.rsproj");
        check("保存", saveProject(ps) == null, null);
        run(() -> f.toggleStraighten());
        check("没有倾斜时点摆正按钮（画面不变）：不算改动", ui(() -> f.lpViewTransform().angleDeg) == 0 && !ui(() -> f.projectChanged()), ui(() -> f.statusForTest()));
        run(() -> f.setMode(f.edge));
        // records added and deleted again, then another image: the records are those of the project
        run(() -> f.resetProjectForTest());
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("A"));
        File prec = new File(dir, "records.rsproj");
        check("保存", saveProject(prec) == null, null);
        run(() -> f.edge.saveCurrent("B"));
        run(() -> f.edge.deleteRecordForTest(1));
        open(c50F);
        closesDirectly("对比记录加了又删，换图后关闭（记录与项目里相同）", closes);
        // two actions waiting for one save: both are carried out, in order
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        File pw = new File(dir, "waiting.rsproj");
        int cw = closes.get();
        run(() -> { f.writeProject(pw, null); f.requestClose(); f.openFile(c50F); });
        for (int i = 0; i < 100 && !"cal50.tif".equals(ui(() -> f.img.name)); i++) Thread.sleep(100);
        check("保存期间先点关闭、又拖进一个文件：保存完后两件事都照顺序做", closes.get() == cw + 1 && "cal50.tif".equals(ui(() -> f.img.name)), closes.get() - cw + " " + ui(() -> f.img.name));

        // without a project: another image keeps the records, so it does not ask
        run(() -> f.resetProjectForTest());
        open(edgeCal);
        run(() -> f.edge.selectRoi(roi));
        run(() -> f.edge.saveCurrent("free"));
        q = asked("取消", () -> f.openFile(c50F));
        for (int i = 0; i < 50 && !"cal50.tif".equals(ui(() -> f.img.name)); i++) Thread.sleep(100);
        check("没有项目、只有新的对比记录：打开新图像不提醒，记录保留", !q && "cal50.tif".equals(ui(() -> f.img.name)) && ui(() -> f.edge.savedCount()) == 1, q ? lastDialog() : null);
        closeAsks("没有项目、对比记录没保存过", "对比记录", closes);
        run(() -> f.resetProjectForTest());
        run(() -> f.closeHook = null);

        System.out.println("== 1.4 审查 B：RAW 导入对话框");
        RawImportDialog d = ui(() -> new RawImportDialog(f, shortRaw));
        run(() -> d.setLayoutForTest(8, 8, 2, 0, 2));
        check("按所填格式需要 128 字节、文件只有 64：「导入」不可用", !ui(() -> d.okButtonForTest().isEnabled()), null);
        run(() -> d.setLayoutForTest(8, 8, 2, 0, 1));
        check("改成 1 帧（64 字节）：可以导入", ui(() -> d.okButtonForTest().isEnabled()), null);
        run(d::dispose);

        System.out.println("== 1.4 审查 E：厘米制分辨率标签（界面）");
        open(cmF);
        check("每厘米 118.11 像素的 TIFF：来源标为分辨率标签、未确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_DPI && ui(() -> f.pixelUnconfirmed()), ui(() -> f.pixelSourceLabel()));
        check("警告写出每厘米像素数和等效 dpi", ui(() -> f.pixelWarning()).contains("每厘米 118.11 像素") && ui(() -> f.pixelWarning()).contains("300 dpi"), ui(() -> f.pixelWarning()));
        check("状态栏说明分辨率标签", ui(() -> f.statusForTest()).contains("分辨率标签"), ui(() -> f.statusForTest()));

        System.out.println("== 1.4 审查 C：反转灰度 GIF（界面）");
        open(invGif);
        check("出现「颜色」选择（2 种）、默认按显示的灰度", ui(() -> f.colorBoxForTest().isShowing()) && ui(() -> f.colorBoxForTest().getItemCount()) == 2
                && ui(() -> f.colorBoxForTest().getSelectedIndex()) == 1, null);
        check("读数是显示的灰度 225", ui(() -> f.img.getf(5, 5)) == 225f, ui(() -> f.img.getf(5, 5)));

        System.out.println(fails == 0 ? "UI 检查全部通过" : "UI 检查失败 " + fails + " 项");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** the comparison row of a record with an unconfirmed pixel size carries the warning marker */
    static boolean recordCaution(MainFrame f) {
        MTFResult r = f.edge.savedForTest().get(0).result;
        return resstudio.io.Exporter.edgeCaution(r);
    }
}
