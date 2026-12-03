package resstudio.ui;

import ij.ImagePlus;
import ij.ImageStack;
import ij.io.FileSaver;
import ij.measure.Calibration;
import ij.process.ByteProcessor;
import ij.process.FloatProcessor;
import ij.process.ImageProcessor;
import ij.process.ShortProcessor;
import resstudio.core.LinePairAnalyzer;
import resstudio.core.MTFResult;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.image.IndexColorModel;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.Callable;

/**
 * UI checks for the 1.3.3 review: per-image pixel size (inherited → confirm), saved records keep their pixel size,
 * frame in the provenance, colour handling choice, line-pair pseudo-group / reference lock, renamed button,
 * and that a file opened later always wins. Exits with 1 when a check fails.
 */
public class UiAudit {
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
        run(() -> f.openFile(file));
        for (int i = 0; i < 100; i++) { Thread.sleep(100); if (ui(() -> f.img != null && f.img != before && f.img.name.equals(file.getName()))) break; }
        Thread.sleep(300);
    }

    static int countPopups() {
        for (Window w : Window.getWindows())
            if (w.isShowing() && w instanceof RootPaneContainer) {
                for (Component c : ((RootPaneContainer) w).getLayeredPane().getComponents()) {
                    JPopupMenu p = find(c);
                    if (p != null) return p.getComponentCount();
                }
            }
        return -1;
    }

    static JPopupMenu find(Component c) {
        if (c instanceof JPopupMenu && c.isShowing()) return (JPopupMenu) c;
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) { JPopupMenu p = find(k); if (p != null) return p; }
        return null;
    }

    static void shot(String out, String name) throws Exception {
        Thread.sleep(500);
        ImageIO.write(new Robot().createScreenCapture(new Rectangle(0, 0, 1440, 900)), "png", new File(out, name));
    }

    public static void main(String[] a) throws Exception {
        String samples = a[0], out = a[1];
        File dir = new File(out);
        dir.mkdirs();
        // ---- test images
        File edgeCal = new File(samples, "示例_模拟钨刃边_139um.tif");
        ImagePlus src = new ij.io.Opener().openImage(edgeCal.getPath());
        ImagePlus nocal = new ImagePlus("edge_nocal.tif", src.getProcessor().duplicate());
        nocal.setCalibration(new Calibration());
        File edgeNoCal = new File(dir, "edge_nocal.tif");
        new FileSaver(nocal).saveAsTiff(edgeNoCal.getPath());
        ImageStack st = new ImageStack(src.getWidth(), src.getHeight());
        for (int k = 0; k < 3; k++) st.addSlice(src.getProcessor().duplicate());
        ImagePlus stack = new ImagePlus("edge_stack.tif", st);
        stack.setCalibration(src.getCalibration().copy());
        File edgeStack = new File(dir, "edge_stack.tif");
        new FileSaver(stack).saveAsTiffStack(edgeStack.getPath());
        byte[] r = new byte[256], z = new byte[256];
        for (int i = 0; i < 256; i++) r[i] = (byte) Math.round(i * i / 255.0);
        ByteProcessor bp = new ByteProcessor(400, 300);
        for (int y = 0; y < 300; y++) for (int x = 0; x < 400; x++) bp.set(x, y, x < 200 ? 50 : 200);
        bp.setColorModel(new IndexColorModel(8, 256, r, z, z));
        File gif = new File(dir, "smooth.gif");
        new FileSaver(new ImagePlus("smooth.gif", bp)).saveAsGif(gif.getPath());
        File gifNoCal = gif;
        // the review's pseudo-group case; CardGen lives in the default package, so through reflection
        Class<?> cg = Class.forName("CardGen");
        Object c = cg.getMethod("make", int.class, int.class, double.class, double.class, double.class, double.class, long.class)
                .invoke(null, 900, 420, 0.05, 0.8, 3.0, 0.0, 7919L);
        final double barY0 = cg.getField("barY0mm").getDouble(c), barY1 = cg.getField("barY1mm").getDouble(c);
        ImagePlus card = new ImagePlus("card.tif", new FloatProcessor(900, 420, (float[]) cg.getField("data").get(c)));
        card.getCalibration().setUnit("mm"); card.getCalibration().pixelWidth = 0.05; card.getCalibration().pixelHeight = 0.05;
        File cardF = new File(dir, "card.tif");
        new FileSaver(card).saveAsTiff(cardF.getPath());
        // non-square pixels, a plain image without calibration, a 50 µm image, a 300 dpi TIFF, a sharp card
        ImagePlus ns = new ImagePlus("nonsquare.tif", src.getProcessor().duplicate());
        ns.getCalibration().setUnit("mm"); ns.getCalibration().pixelWidth = 0.1; ns.getCalibration().pixelHeight = 0.2;
        File nsF = new File(dir, "nonsquare.tif");
        new FileSaver(ns).saveAsTiff(nsF.getPath());
        ImagePlus plain = new ImagePlus("plain.tif", src.getProcessor().duplicate());
        plain.setCalibration(new Calibration());
        File plainF = new File(dir, "plain.tif");
        new FileSaver(plain).saveAsTiff(plainF.getPath());
        ImagePlus c50 = new ImagePlus("cal50.tif", src.getProcessor().duplicate());
        c50.getCalibration().setUnit("mm"); c50.getCalibration().pixelWidth = 0.05; c50.getCalibration().pixelHeight = 0.05;
        File c50F = new File(dir, "cal50.tif");
        new FileSaver(c50).saveAsTiff(c50F.getPath());
        ImagePlus d300 = new ImagePlus("dpi300.tif", src.getProcessor().duplicate());
        d300.getCalibration().setUnit("inch"); d300.getCalibration().pixelWidth = 1 / 300.0; d300.getCalibration().pixelHeight = 1 / 300.0;
        File dpiF = new File(dir, "dpi300.tif");
        new FileSaver(d300).saveAsTiff(dpiF.getPath());
        Object sharp = cg.getMethod("make", int.class, int.class, double.class, double.class, double.class, double.class, long.class)
                .invoke(null, 900, 420, 0.05, 0.6, 1.0, 0.0, 5L);
        ImagePlus sharpImp = new ImagePlus("sharp.tif", new FloatProcessor(900, 420, (float[]) cg.getField("data").get(sharp)));
        sharpImp.getCalibration().setUnit("mm"); sharpImp.getCalibration().pixelWidth = 0.05; sharpImp.getCalibration().pixelHeight = 0.05;
        File sharpF = new File(dir, "sharp.tif");
        new FileSaver(sharpImp).saveAsTiff(sharpF.getPath());
        ShortProcessor big = new ShortProcessor(6000, 6000);
        big.set(1000);
        File bigF = new File(dir, "big.tif");
        new FileSaver(new ImagePlus("big.tif", big)).saveAsTiff(bigF.getPath());

        java.util.prefs.Preferences.userRoot().node("resstudio").clear();
        run(() -> Theme.apply(false));
        run(() -> { f = new MainFrame(false); f.setSize(1440, 900); f.setLocation(0, 0); f.setVisible(true); });
        run(() -> f.setMode(f.edge));
        Rectangle roi = new Rectangle(350, 120, 160, 260);

        System.out.println("== 03 像素尺寸属于每一张图像");
        open(edgeCal);
        check("带标定的文件：来源 = 文件", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_FILE, ui(() -> f.pixelSourceLabel()));
        check("带标定的文件：像素尺寸 139 µm", Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6, ui(() -> f.pixelMm()));
        check("带标定的文件：确认按钮隐藏", !ui(() -> f.pixelConfirmsForTest().get(0).isVisible()), null);
        run(() -> f.edge.selectRoi(roi));
        MTFResult r1 = ui(() -> f.edge.currentResult());
        check("结果带来源快照", r1.prov != null && "从文件读取".equals(r1.prov.pixelSource), r1.prov == null ? null : r1.prov.pixelSource);
        run(() -> f.edge.saveCurrent("A"));
        check("按钮改名为「加入对比」", "加入对比".equals(ui(() -> f.edge.saveButtonForTest().getText())), ui(() -> f.edge.saveButtonForTest().getText()));

        open(edgeNoCal);
        check("无标定的文件：来源 = 沿用、未确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_INHERITED, ui(() -> f.pixelSourceLabel()));
        check("无标定的文件：数值沿用 139 µm", Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6, ui(() -> f.pixelMm()));
        check("状态栏说明沿用、未确认", ui(() -> f.statusForTest()).contains("沿用") && ui(() -> f.statusForTest()).contains("未确认"), ui(() -> f.statusForTest()));
        check("确认按钮出现", ui(() -> f.pixelConfirmsForTest().get(0).isVisible()), null);
        check("输入框标黄（warning 轮廓）", "warning".equals(ui(() -> f.pixelSpinnersForTest().get(0).getClientProperty("JComponent.outline"))), null);
        check("提示里写明来源", ui(() -> f.pixelSpinnersForTest().get(0).getToolTipText()).contains("沿用上一张图像"), null);
        run(() -> f.edge.selectRoi(roi));
        MTFResult r2 = ui(() -> f.edge.currentResult());
        check("结果里有“沿用、未确认”的警告", r2.warnings.toString().contains("沿用自上一张图像"), r2.warnings);
        check("结果的来源快照标记未确认", r2.prov.pixelUnconfirmed, r2.prov.pixelSource);
        shot(out, "audit_inherited.png");
        run(() -> ((AbstractButton) f.pixelConfirmsForTest().get(0)).doClick());   // opens the two choices
        Thread.sleep(400);
        shot(out, "audit_confirm_menu.png");
        check("✓ 按钮给出两种确认方式", ui(() -> { for (MenuElement m : MenuSelectionManager.defaultManager().getSelectedPath()) if (m instanceof JPopupMenu) return ((JPopupMenu) m).getComponentCount(); return countPopups(); }) == 2, null);
        run(() -> MenuSelectionManager.defaultManager().clearSelectedPath());
        run(() -> f.confirmPixel(false));
        Thread.sleep(300);
        check("点 ✓ 后：已确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_CONFIRMED, ui(() -> f.pixelSourceLabel()));
        check("点 ✓ 后：按钮隐藏、轮廓恢复", !ui(() -> f.pixelConfirmsForTest().get(0).isVisible()) && ui(() -> f.pixelSpinnersForTest().get(0).getClientProperty("JComponent.outline")) == null, null);
        MTFResult r3 = ui(() -> f.edge.currentResult());
        check("点 ✓ 后：警告消失（重新计算）", r3 != r2 && !r3.warnings.toString().contains("沿用自"), r3.warnings);
        // batch: confirmed once for the whole run, the next image without calibration takes it without asking
        open(edgeCal);
        open(edgeNoCal);
        run(() -> f.confirmPixel(true));
        open(gifNoCal);
        check("本次运行统一确认后：下一张无标定图像直接沿用", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_BATCH && !ui(() -> f.pixelConfirmsForTest().get(0).isVisible()), ui(() -> f.pixelSourceLabel()));
        check("统一确认的来源写进结果", "沿用本次运行统一确认的值".equals(ui(() -> f.provenance().pixelSource)), null);
        run(() -> f.pixelModel.setValue(50.0));
        check("手动改值：来源 = 手动输入", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_MANUAL, ui(() -> f.pixelSourceLabel()));
        open(edgeNoCal);
        check("改值后恢复逐张确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_INHERITED, ui(() -> f.pixelSourceLabel()));
        check("对比记录保留加入时的像素尺寸", Math.abs(ui(() -> f.edge.savedForTest().get(0).pixelMm) - 0.139) < 1e-6, ui(() -> f.edge.savedForTest().get(0).pixelMm));
        run(() -> f.pixelModel.setValue(0.0));
        check("清零：来源 = 未设置", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_NONE, null);
        open(edgeNoCal);
        check("没有像素尺寸时打开无标定文件：不出现“沿用”", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_NONE && !ui(() -> f.pixelConfirmsForTest().get(0).isVisible()), null);

        System.out.println("== 03/04 复核：宽高比、dpi、统一确认");
        open(nsF);
        check("非方形文件：宽高比 2", ui(() -> f.pixelAspect()) == 2.0 && ui(() -> f.pixelSourceForTest()) == MainFrame.PX_FILE, ui(() -> f.pixelAspect()));
        open(plainF);
        check("无标定图像沿用非方形尺寸：警告写明宽、高", ui(() -> f.pixelWarning()).contains("宽 100 × 高 200 µm"), ui(() -> f.pixelWarning()));
        check("无标定图像自己的宽高比是 1（标定工具按它算）", ui(() -> f.imageAspect()) == 1.0, null);
        run(() -> f.pixelModel.setValue(120.0));
        check("手动输入：按方形像素处理", ui(() -> f.pixelAspect()) == 1.0 && !ui(() -> f.nonSquare()), ui(() -> f.pixelAspect()));
        open(dpiF);
        check("300 dpi 的 TIFF：读入但标为未确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_DPI && ui(() -> f.pixelUnconfirmed()), ui(() -> f.pixelSourceLabel()));
        check("dpi 的警告说明来源", ui(() -> f.pixelWarning()).contains("300 dpi"), ui(() -> f.pixelWarning()));
        check("dpi 的状态栏说明", ui(() -> f.statusForTest()).contains("dpi"), ui(() -> f.statusForTest()));
        run(() -> f.confirmPixel(false));
        check("确认后：dpi 已确认", ui(() -> f.pixelSourceForTest()) == MainFrame.PX_DPI_OK && !ui(() -> f.pixelUnconfirmed()), ui(() -> f.pixelSourceLabel()));
        open(edgeCal);
        open(plainF);
        run(() -> f.confirmPixel(true));
        open(c50F);
        check("统一确认后打开 50 µm 的标定文件：用文件的值", Math.abs(ui(() -> f.pixelMm()) - 0.05) < 1e-6 && ui(() -> f.pixelSourceForTest()) == MainFrame.PX_FILE, ui(() -> f.pixelMm()));
        open(plainF);
        check("再打开无标定图像：仍用统一确认的 139 µm", Math.abs(ui(() -> f.pixelMm()) - 0.139) < 1e-6 && ui(() -> f.pixelSourceForTest()) == MainFrame.PX_BATCH, ui(() -> f.pixelSourceLabel()) + " " + ui(() -> f.pixelMm()));
        run(() -> f.pixelModel.setValue(0.0));

        System.out.println("== 07 帧写进来源");
        open(edgeStack);
        run(() -> f.setFrameForTest(2, false));
        run(() -> f.edge.selectRoi(roi));
        check("单帧：第 2/3 帧", "第 2/3 帧".equals(ui(() -> f.edge.currentResult().prov.frame)), ui(() -> f.edge.currentResult().prov.frame));
        run(() -> f.setFrameForTest(1, true));
        check("平均：3 帧平均", "3 帧平均".equals(ui(() -> f.edge.currentResult().prov.frame)), ui(() -> f.edge.currentResult().prov.frame));

        System.out.println("== 06 颜色处理可切换");
        open(gif);
        check("调色板图像：出现「颜色」选择", ui(() -> f.colorBoxForTest().isShowing()) && ui(() -> f.colorBoxForTest().getItemCount()) == 2, null);
        check("自动：按原始数值", ui(() -> f.colorBoxForTest().getSelectedIndex()) == 0 && ui(() -> f.img.getf(10, 10)) == 50f, null);
        run(() -> f.colorBoxForTest().setSelectedIndex(1));
        Thread.sleep(300);
        check("改为按调色板亮度", ui(() -> f.img.colorMode) == 1 && Math.abs(ui(() -> f.img.getf(10, 10)) - 2.99f) < 1e-3, ui(() -> f.img.getf(10, 10)));
        check("状态栏说明改了颜色处理", ui(() -> f.statusForTest()).startsWith("颜色处理已改为"), ui(() -> f.statusForTest()));
        shot(out, "audit_colour.png");
        open(edgeCal);
        check("灰度图像：「颜色」选择隐藏", !ui(() -> f.colorBoxForTest().isShowing()), null);

        System.out.println("== 05 线对卡伪组与参照组");
        run(() -> f.setMode(f.lp));
        open(cardF);
        double ymid = Math.floor((barY0 + barY1) / 2 / 0.05) + 0.5;
        Line2D.Double line = new Line2D.Double(40.5, ymid, 860.5, ymid);
        run(() -> f.lp.setLineForTest(line, 5));
        Thread.sleep(400);
        LinePairAnalyzer.Result lr = ui(() -> f.lp.resultForTest());
        int misfit = 0, excluded = 0;
        for (LinePairAnalyzer.Group g : lr.groups) { if (g.misfit) misfit++; if (g.excluded()) excluded++; }
        check("伪组标为疑似误识别（只有它）", misfit == 1 && excluded == 1, misfit + "/" + excluded);
        check("参照组 1 lp/mm", Math.abs(lr.reference.freq - 1.0) < 0.01, lr.reference.freq);
        shot(out, "audit_lp.png");
        int two = -1;
        for (int i = 0; i < lr.groups.size(); i++) if (Math.abs(lr.groups.get(i).freq - 2.0) < 0.05) two = i;
        final int ti = two;
        run(() -> f.lp.toggleReferenceForTest(ti));
        LinePairAnalyzer.Result lr2 = ui(() -> f.lp.resultForTest());
        check("手动指定 2 lp/mm 组为参照", lr2.reference.refLocked && Math.abs(lr2.reference.freq - 2.0) < 0.05, lr2.reference.freq);
        run(() -> f.lp.setLineForTest(new Line2D.Double(40.5, ymid + 3, 860.5, ymid + 3), 5));
        LinePairAnalyzer.Result lr3 = ui(() -> f.lp.resultForTest());
        check("剖面移动后仍是手动参照组", lr3 != lr2 && lr3.reference.refLocked && Math.abs(lr3.reference.freq - 2.0) < 0.05, lr3.reference.freq);
        shot(out, "audit_lp_ref.png");
        final int li = lr3.groups.indexOf(lr3.reference);    // the same group, in the new profile's list
        run(() -> f.lp.toggleReferenceForTest(li));
        check("再点一次恢复自动", !ui(() -> f.lp.resultForTest().reference.refLocked), null);

        // review of 1.4: the reference stays on the same group of the card when the line is moved
        open(sharpF);
        double ys = Math.floor((barY0 + barY1) / 2 / 0.05) + 0.5;
        run(() -> f.lp.setLineForTest(new Line2D.Double(40.5, ys, 860.5, ys), 5));
        LinePairAnalyzer.Result sr = ui(() -> f.lp.resultForTest());
        int i84 = -1;
        for (int i = 0; i < sr.groups.size(); i++) if (Math.abs(sr.groups.get(i).freqCyc / 0.05 - 8.4) < 0.3) i84 = i;
        check("锐利的卡上找到约 8.4 lp/mm 的组", i84 >= 0, null);
        if (i84 >= 0) {
            final int fi = i84;
            final double f84 = sr.groups.get(i84).freqCyc;
            run(() -> f.lp.toggleReferenceForTest(fi));
            run(() -> f.lp.setLineForTest(new Line2D.Double(40.5 + 37.9, ys, 860.5, ys), 5));
            LinePairAnalyzer.Result sr2 = ui(() -> f.lp.resultForTest());
            check("剖面起点移动 37.9 px 后参照组仍是同一组", sr2.reference.refLocked && Math.abs(sr2.reference.freqCyc / f84 - 1) < 0.05, sr2.reference.freqCyc / 0.05);
        }

        System.out.println("== 后打开的文件生效");
        run(() -> { f.openFile(bigF); f.openFile(cardF); });
        Thread.sleep(6000);
        check("先开大文件、紧接着开小文件：最后显示小文件", "card.tif".equals(ui(() -> f.img.name)), ui(() -> f.img.name));
        run(() -> { f.openFile(bigF); f.setImage(new resstudio.io.LoadedImage(new ImagePlus("direct", new ShortProcessor(50, 50)), null), null, null, 1); });
        Thread.sleep(6000);
        check("被取代的加载结束后鼠标不再是等待状态", ui(() -> f.getCursor().getType()) == Cursor.DEFAULT_CURSOR && "direct".equals(ui(() -> f.img.name)), ui(() -> f.getCursor().getType()));

        System.out.println(fails == 0 ? "UI 检查全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
