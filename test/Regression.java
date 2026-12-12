import ij.CompositeImage;
import ij.ImagePlus;
import ij.ImageStack;
import ij.io.FileSaver;
import ij.measure.Calibration;
import ij.plugin.RGBStackMerge;
import ij.process.ByteProcessor;
import ij.process.ColorProcessor;
import ij.process.ShortProcessor;
import resstudio.core.*;
import resstudio.io.Exporter;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;

import java.awt.Rectangle;
import java.awt.image.IndexColorModel;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Regression tests with tolerances. Every check prints PASS or FAIL; the process exits with 1 when any check
 * fails, so a release script can stop on it. Covers the accuracy of both analyses on simulated images and the
 * seven issues of the 1.3.3 review (each with the review's own reproduction where it is not a UI matter).
 *
 * Usage: java Regression [folder with the sample images]
 */
public class Regression {
    static int pass, fail;
    static final List<String> failed = new ArrayList<String>();

    static void check(String name, boolean ok, String detail) {
        if (ok) pass++; else { fail++; failed.add(name); }
        System.out.printf(Locale.US, "  %s  %s%s%n", ok ? "PASS" : "FAIL", name, detail == null || detail.isEmpty() ? "" : "  (" + detail + ")");
    }

    static void near(String name, double v, double expect, double tol) {
        check(name, Math.abs(v - expect) <= tol, String.format(Locale.US, "%.5g, expected %.5g ± %.3g", v, expect, tol));
    }

    static void rel(String name, double v, double expect, double tolFraction) {
        check(name, Math.abs(v / expect - 1) <= tolFraction, String.format(Locale.US, "%.5g, expected %.5g, %+.2f%% (limit ±%.1f%%)", v, expect, (v / expect - 1) * 100, tolFraction * 100));
    }

    public static void main(String[] a) throws Exception {
        long t0 = System.currentTimeMillis();
        File tmp = Files.createTempDirectory("rs-regression").toFile();
        String samples = a.length > 0 ? a[0] : null;
        section("刃边法精度（标准方法）", Regression::edgeAccuracy);
        section("刃边法 0° 旋转计算", Regression::rotatedEdge);
        section("线对卡精度", Regression::lpAccuracy);
        section("01 有符号 / 带数值校准的图像", () -> audit01(tmp));
        section("02 剖面没覆盖的组不当作未分辨", Regression::audit02);
        section("1.4 审查 A：组间隔大的线对卡只给区间", Regression::review14A);
        section("1.5 审查 M4：单一数值和区间与 3 线组实际极限比较", Regression::review15M4);
        section("04 非方形像素", () -> audit04(tmp));
        section("05 噪声伪组与参照组", Regression::audit05);
        section("05b 频率顺序检查（混叠 / 误识别）", Regression::orderLogic);
        section("06 调色板与多通道的处理方式（含 1.4 审查 C：反转灰度表）", () -> audit06(tmp));
        section("1.4 审查 E：厘米制分辨率标签", () -> review14E(tmp));
        section("1.4 审查 B：RAW 文件长度与帧数", () -> review14B(tmp));
        section("07 导出保留警告和来源（含 1.4 审查 D：对比图逐条写明）", () -> audit07(tmp));
        section("项目文件（读写）", () -> projectFiles(tmp));
        section("1.5 审查：其他修正（L1 L3 L5 L6 L9 L12）", () -> review15Other(tmp));
        section("1.5.1：图上文字、调色板假设、精度说明的条件", () -> review151(tmp));
        section("1.5.2：输入后没按回车的数值", Regression::review152);
        section("1.5.3：整卡标称值的解析与导出", () -> Review153.spec(samples));
        section("1.5.3：对比记录的来源图像", () -> Review153.sources(tmp));
        section("1.6.0：采样、标定、缺失值、无符号整数和重复测量", () -> Review160.run(tmp, samples));
        section("1.7 命名、分组、批量导出与阈值", () -> Review170.run(tmp));
        if (samples!=null) section("1.7 批处理、分享与报告",()->Review172.run(tmp,samples));
        if (samples != null) section("1.8 项目冲突、格式检查和批量输入", () -> Review180.run(tmp,new File(samples)));
        if (samples != null) section("随包示例图像", () -> samples(samples));
        System.out.printf(Locale.US, "%n%d 项通过，%d 项失败（%.1f s）%n", pass, fail, (System.currentTimeMillis() - t0) / 1000.0);
        for (String f : failed) System.out.println("  失败：" + f);
        System.exit(fail == 0 ? 0 : 1);
    }

    interface Body { void run() throws Exception; }

    static void section(String title, Body b) {
        System.out.println("== " + title);
        try { b.run(); } catch (Throwable e) {
            fail++; failed.add(title + "：异常 " + e);
            System.out.println("  FAIL  异常：" + e);
            e.printStackTrace(System.out);
        }
    }

    // ------------------------------------------------------------------ accuracy

    static void edgeAccuracy() {
        for (double[] c : new double[][]{{3, 0.6}, {5, 1.0}, {2, 0.4}, {3, 0.8}, {-4, 0.7}, {3, 2.0}}) {
            double deg = c[0], sigma = c[1];
            float[] d = AlgoTest.edge(360, 420, deg, sigma, 200, 3000, 0, false, 42);
            MTFResult r = SlantedEdgeMTF.analyze(d, 360, 420, new MTFSettings(), 0);
            String n = String.format(Locale.US, "%+.0f° σ=%.1f", deg, sigma);
            rel(n + " MTF20", r.mtf20, MtfLevelsTest.level(sigma, deg, 0.2), 0.012);
            rel(n + " MTF10", r.mtf10, MtfLevelsTest.level(sigma, deg, 0.1), 0.012);
            double e = 0;
            for (int i = 0; i < r.freq.length; i++) if (r.freq[i] <= 0.5) e = Math.max(e, Math.abs(r.mtf[i] - RotEdgeTest.truth(r.freq[i], sigma, deg)));
            check(n + " 奈奎斯特以内最大偏差 ≤ 0.01", e <= 0.01, String.format(Locale.US, "%.4f", e));
            check(n + " 无警告", r.warnings.isEmpty(), r.warnings.toString());
        }
        // horizontal edge
        float[] d = AlgoTest.edge(420, 360, 3, 0.8, 200, 3000, 0, true, 42);
        MTFResult r = SlantedEdgeMTF.analyze(d, 420, 360, new MTFSettings(), 0);
        check("水平刃边识别为水平", r.horizontalEdge, null);
        rel("水平刃边 MTF20", r.mtf20, MtfLevelsTest.level(0.8, 3, 0.2), 0.012);
    }

    static void rotatedEdge() {
        int W = 400, H = 400;
        Rectangle roi = new Rectangle(140, 100, 120, 200);
        for (double sigma : new double[]{0.8, 1.2}) {
            double t20 = MtfLevelsTest.level(sigma, 0, 0.2);
            double p20 = 0, r20 = 0;
            for (double ph = 0; ph < 1; ph += 0.125) {
                float[] d = RotPhaseTest.edge(W, H, 200 + ph, 0, sigma, 0, 3);
                float[] reg = new float[roi.width * roi.height];
                for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                MTFResult plain = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, new MTFSettings(), 0);
                if (ph == 0) check(String.format(Locale.US, "σ=%.1f 0° 刃边给出“采样严重不足”警告", sigma), plain.veryFewPhases() && plain.warnings.toString().contains("亚像素采样严重不足"), null);
                MTFResult rot = RotatedEdge.analyze(RotEdgeTest.src(d, W, H), roi, new MTFSettings(), 0, plain);
                p20 = Math.max(p20, Math.abs(plain.mtf20 / t20 - 1));
                r20 = Math.max(r20, Math.abs(rot.mtf20 / t20 - 1));
            }
            check(String.format(Locale.US, "σ=%.1f 旋转计算 MTF20 最大偏差 ≤ 2%%", sigma), r20 <= 0.02, String.format(Locale.US, "%.2f%%（标准方法 %.1f%%）", r20 * 100, p20 * 100));
        }
    }

    static LinePairAnalyzer.Result card(CardGen c, double x0, double x1, int width, double[] spec) {
        double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
        Profile p = Profile.line(LpTest.src(c), x0, ymid, x1, ymid, width);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        LinePairAnalyzer.addSides(r, LpTest.src(c), null, c.pixelMm);       // as the program does
        if (spec != null) LinePairAnalyzer.assignNominal(r, spec, c.pixelMm);
        LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
        return r;
    }

    static CardGen asCard(CardX x) {
        CardGen c = new CardGen();
        c.data = x.data; c.w = x.w; c.h = x.h; c.pixelMm = x.pixelMm; c.barY0mm = x.barY0mm; c.barY1mm = x.barY1mm;
        c.truth.addAll(x.truth);
        return c;
    }

    /**
     * CTF-10 % limit of a CardGen card (0.05 mm pixels) from theory: where the continuous square-wave response,
     * relative to 1 lp/mm, crosses thr (bisection). Not interpolated between card groups — 1.4 compared with such a
     * linear interpolation, which carries the same bias as the program's and hid the 1.4 review's finding A.
     */
    static double theoryLimit(double sigma, double thr) {
        double ref = CardGen.ctfTheory(0.05, sigma), lo = 1, hi = 10;
        if (CardGen.ctfTheory(hi * 0.05, sigma) / ref >= thr) return Double.NaN;
        for (int i = 0; i < 100; i++) {
            double m = (lo + hi) / 2;
            if (CardGen.ctfTheory(m * 0.05, sigma) / ref >= thr) lo = m; else hi = m;
        }
        return lo;
    }

    /** the true frequency (lp/mm) of the card group under g, NaN when g lies outside every group */
    static double truthOf(CardGen c, Profile p, LinePairAnalyzer.Group g) {
        double ux = (p.x1 - p.x0) / p.length();
        double cmm = (p.x0 + ux * g.centre()) * c.pixelMm;
        for (double[] t : c.truth) if (cmm >= t[0] - 0.3 && cmm <= t[1] + 0.3) return t[2];
        return Double.NaN;
    }

    static void lpAccuracy() {
        CardGen c = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 11);
        LinePairAnalyzer.Result r = card(c, 40.5, 860.5, 60, null);
        check("σ=1.0 识别出 10 组", r.groups.size() == 10, String.valueOf(r.groups.size()));
        for (LinePairAnalyzer.Group g : r.groups) {
            double t = truthOf(c, r.profile, g);
            if (t <= 6) rel(String.format(Locale.US, "%.1f lp/mm 组的实测频率", t), g.freqCyc / c.pixelMm, t, 0.01);
            check(String.format(Locale.US, "%.1f lp/mm 组计入结果", t), !g.excluded(), g.noteText());
        }
        near("σ=1.0 极限分辨率（CTF 10%）", r.limit, 7.05, 0.15);
        check("极限在两组之间插值", r.limitType == LinePairAnalyzer.LIMIT_BETWEEN, String.valueOf(r.limitType));
        LinePairAnalyzer.Result rs = card(c, 40.5, 860.5, 60, CardGen.FREQS);
        near("填标称值后的极限", rs.limit, 6.66, 0.15);
        check("参照组是 1 lp/mm", Math.abs(rs.reference.freq - 1.0) < 0.01, String.valueOf(rs.reference.freq));
    }

    // ------------------------------------------------------------------ 01 signed values

    static void audit01(File tmp) throws Exception {
        int w = 96, h = 32;
        // signed 16-bit little-endian RAW: open background at 3000, between x = 24 and 72 dark bars of 1000, 4 px wide
        // (the review's case: the contrast must be (3000 − 1000) / (3000 + 1000) = 0.5)
        File raw = new File(tmp, "signed.raw");
        writeBars(raw, w, h, 3000, 1000);
        LoadedImage li = ImageOpener.openRaw(raw, w, h, 1, true, 0, 1);
        near("有符号 RAW 读数（亮）", li.getf(1, 5), 3000, 0);
        near("有符号 RAW 读数（暗条）", li.getf(29, 5), 1000, 0);
        check("说明里写了有符号换算", li.valueNote != null && li.valueNote.contains("有符号"), li.valueNote);
        near("有符号 16 位的饱和电平", li.saturationLevel(), 32767, 0);
        Profile p = Profile.line(li, 2.5, 16.5, 93.5, 16.5, 10);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        LinePairAnalyzer.evaluate(r, 0, false, 0.10);
        check("找到条纹组", !r.groups.isEmpty(), null);
        if (!r.groups.isEmpty()) near("Michelson 对比度 (3000−1000)/(3000+1000)", r.groups.get(0).contrast, 0.5, 0.005);

        // unsigned data stays as it is
        File uraw = new File(tmp, "unsigned.raw");
        try (OutputStream os = new FileOutputStream(uraw)) {
            for (int i = 0; i < w * h; i++) { int v = 40000; os.write(v & 0xff); os.write((v >> 8) & 0xff); }
        }
        LoadedImage lu = ImageOpener.openRaw(uraw, w, h, 0, true, 0, 1);
        near("无符号 RAW 读数不变", lu.getf(3, 3), 40000, 0);
        check("无符号数据没有换算说明", lu.valueNote == null, lu.valueNote);
        near("无符号 16 位的饱和电平", lu.saturationLevel(), 65535, 0);

        // linear calibration (as DICOM rescale intercept): value = −1024 + stored
        ShortProcessor sp = new ShortProcessor(w, h);
        sp.set(3000);
        ImagePlus ip = new ImagePlus("dicom-like", sp);
        Calibration cal = ip.getCalibration();
        cal.setFunction(Calibration.STRAIGHT_LINE, new double[]{-1024, 1}, "HU");
        LoadedImage ld = new LoadedImage(ip, null);
        near("线性数值校准（截距 −1024）", ld.getf(1, 1), 1976, 0);
        check("说明里写了校准公式", ld.valueNote != null && ld.valueNote.contains("-1024"), ld.valueNote);
        ld.setAverage(true);
        near("单帧图像勾选平均时读数不变", ld.getf(1, 1), 1976, 0);

        // averaging frames keeps the fraction (ImageJ's own projection rounds 16-bit data)
        ImageStack two = new ImageStack(w, h);
        for (int k = 0; k < 2; k++) { ShortProcessor s1 = new ShortProcessor(w, h); s1.set(1000 + k); two.addSlice(s1); }
        LoadedImage la = new LoadedImage(new ImagePlus("two", two), null);
        la.setAverage(true);
        near("两帧 16 位平均 (1000 + 1001) / 2", la.getf(3, 3), 1000.5, 1e-4);

        // a non-linear calibration is not applied (stored values, with a note)
        ShortProcessor sp2 = new ShortProcessor(w, h);
        sp2.set(500);
        ImagePlus ip2 = new ImagePlus("poly", sp2);
        ip2.getCalibration().setFunction(Calibration.POLY2, new double[]{1, 2, 3}, "x");
        LoadedImage lp2 = new LoadedImage(ip2, null);
        near("非线性校准不采用", lp2.getf(1, 1), 500, 0);
        check("说明里写了非线性校准未采用", lp2.valueNote != null && lp2.valueNote.contains("非线性"), lp2.valueNote);

        // negative values: contrast is meaningless, the evaluation says so
        File nraw = new File(tmp, "negative.raw");
        writeBars(nraw, w, h, 1500, -500);
        LoadedImage ln = ImageOpener.openRaw(nraw, w, h, 1, true, 0, 1);
        near("负值读数", ln.getf(29, 5), -500, 0);
        LinePairAnalyzer.Result rn = LinePairAnalyzer.analyze(Profile.line(ln, 2.5, 16.5, 93.5, 16.5, 10), 4.5);
        LinePairAnalyzer.evaluate(rn, 0, false, 0.10);
        check("含负值时按对比度判定会提示改用 CTF", rn.allWarnings().toString().contains("负的灰度值"), rn.allWarnings().toString());
        LinePairAnalyzer.evaluate(rn, 0, true, 0.10);
        check("CTF 判定不受负值影响", !rn.groups.isEmpty() && Math.abs(rn.groups.get(0).ctf - 1) < 1e-9, null);
    }

    /** signed 16-bit little-endian raw file: `hi` everywhere, dark bars of `lo` (4 px wide, 4 px apart) for 24 ≤ x < 72 */
    static void writeBars(File f, int w, int h, int hi, int lo) throws IOException {
        try (OutputStream os = new FileOutputStream(f)) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int v = x >= 24 && x < 72 && ((x - 24) / 4) % 2 == 1 ? lo : hi;
                os.write(v & 0xff); os.write((v >> 8) & 0xff);
            }
        }
    }

    // ------------------------------------------------------------------ 02 coverage

    static void audit02() {
        double[] spec = CardGen.FREQS;
        CardGen c = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 11);
        // the review's case: the profile crosses only the 1, 1.5 and 2 lp/mm groups, nominal values for the whole card
        double endGap = (c.truth.get(2)[1] + 0.8) / c.pixelMm;
        LinePairAnalyzer.Result r = card(c, 40.5, endGap, 40, spec);
        check("剖面只到 2 lp/mm 组：识别 3 组", r.groups.size() == 3, String.valueOf(r.groups.size()));
        check("结果是下限", r.limitIsLowerBound, null);
        check("下限的原因是剖面没覆盖下一组", r.limitType == LinePairAnalyzer.LIMIT_LOWER_NOT_COVERED, String.valueOf(r.limitType));
        near("下限 = 已测到的最高组", r.limit, 2.0, 1e-9);
        check("说明文字", r.limitText("lp/mm").contains("没有看到完整的下一组"), r.limitText("lp/mm"));
        // ending in the middle of the next group: still not covered
        double endMid = (c.truth.get(3)[0] + c.truth.get(3)[1]) / 2 / c.pixelMm;
        LinePairAnalyzer.Result rm = card(c, 40.5, endMid, 40, spec);
        check("剖面止于下一组中间：仍是下限", rm.limitIsLowerBound && rm.limitType == LinePairAnalyzer.LIMIT_LOWER_NOT_COVERED, rm.limitType + " " + rm.limit);
        // one group only
        double end1 = (c.truth.get(0)[1] + 0.8) / c.pixelMm;
        LinePairAnalyzer.Result r1 = card(c, 40.5, end1, 40, spec);
        check("只有一组：下限，原因是判断不出卡的方向", r1.limitIsLowerBound && r1.limitType == LinePairAnalyzer.LIMIT_LOWER_ONE_GROUP, r1.limitType + "");
        // shortening the profile only lowers the reportable range: never a value above the measured groups
        for (int k = 1; k < 9; k++) {
            double e = (c.truth.get(k - 1)[1] + 0.8) / c.pixelMm;
            LinePairAnalyzer.Result rk = card(c, 40.5, e, 40, spec);
            check("截到第 " + k + " 组：不超过已测到的最高组", rk.limit <= rk.highest + 1e-9 && rk.limitIsLowerBound, rk.limit + " / " + rk.highest);
        }
        // the whole card of a blurrier system: the next group (5 lp/mm, far from Nyquist) lies on the profile as one
        // smooth gray block → estimate (not a lower bound), and the true limit lies in the stated range
        CardGen c2 = CardGen.make(900, 420, 0.05, 1.6, 1.0, 0, 11);
        LinePairAnalyzer.Result re = card(c2, 40.5, 860.5, 20, spec);
        check("整张卡、下一组分辨不出：按 CTF≈0 插值的估计", re.limitType == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT && !re.limitIsLowerBound && re.limitToNextUnresolved && !re.limitIsRange,
                re.limitType + " " + re.limit);
        check("估计值在最高组与下一组之间", re.limit > re.highest && re.limit < re.nextNominal, re.highest + " < " + re.limit + " < " + re.nextNominal);
        double tl = theoryLimit(1.6, 0.10);
        check("理论极限（连续曲线）落在报告的区间内", tl >= re.limitLow && tl <= re.limitHigh, String.format(Locale.US, "理论 %.3f，区间 %.2f～%.2f", tl, re.limitLow, re.limitHigh));
        rel("间隔 1.25 倍：估计值接近理论极限", re.limit, tl, 0.05);
        check("说明里不再保证“估计值～下一组”", !re.limitText("lp/mm").contains("真实极限在 " + String.format(Locale.US, "%.2f", re.limit)), re.limitText("lp/mm"));
        // too noisy to tell: a group meeting the criterion might not be found → lower bound
        CardGen c3 = CardGen.make(900, 420, 0.05, 1.0, 6.0, 0, 11);
        LinePairAnalyzer.Result rf = card(c3, 40.5, 860.5, 1, spec);
        check("噪声门限高于判定标准：下限", rf.limitType == LinePairAnalyzer.LIMIT_LOWER_NOISE && rf.limitIsLowerBound, rf.limitType + " floor " + rf.detectFloor);
        // without nominal values: every measured group passes → lower bound as before
        LinePairAnalyzer.Result rn = card(c, 40.5, endGap, 40, null);
        check("不填标称值：下限（更高频的组未能识别）", rn.limitType == LinePairAnalyzer.LIMIT_LOWER, rn.limitType + "");

        // review of 1.4: an estimate needs the next group whole on the profile, whatever the gap before it
        CardGen cw = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 11, 2.5, 3.0);      // 3 mm gap before 2.5 lp/mm
        boolean wideOk = true;
        String wideBad = "";
        for (double end = 13.0; end <= 16.01; end += 0.25) {
            LinePairAnalyzer.Result rw = card(cw, 40.5, end / cw.pixelMm, 20, spec);
            if (rw.limitToNextUnresolved || !rw.limitIsLowerBound) { wideOk = false; wideBad += String.format(Locale.US, " %.2fmm→%d", end, rw.limitType); }
        }
        check("下一组前的间隙更宽（3 mm）、剖面止于间隙或组内：都只给下限", wideOk, wideBad);
        CardGen c06 = CardGen.make(900, 420, 0.05, 0.6, 1.0, 0, 7919);
        LinePairAnalyzer.Result rc = card(c06, 40.5, 238.8, 20, spec);
        check("剖面截在 2 lp/mm 组中间：下限、不超过已测组", rc.limitIsLowerBound && rc.limit <= rc.highest + 1e-9, rc.limitType + " " + rc.limit);
        CardGen c05 = CardGen.make(900, 420, 0.05, 0.6, 1.0, 0, 5);
        LinePairAnalyzer.Result r82 = card(c05, 40.5, 28.2 / 0.05, 5, spec);
        check("剖面止于 7 lp/mm 组的 82% 处：下限", r82.limitIsLowerBound && !r82.limitToNextUnresolved, r82.limitType + " " + r82.limit);
        CardGen c08 = CardGen.make(900, 420, 0.05, 0.8, 1.0, 0, 7919);
        LinePairAnalyzer.Result r32 = card(c08, 40.5, 32.0 / 0.05, 5, spec);
        LinePairAnalyzer.Group g8 = null;
        for (LinePairAnalyzer.Group g : r32.groups) if (Math.abs(truthOf(c08, r32.profile, g) - 8.0) < 1e-9) g8 = g;
        check("接近奈奎斯特、实测偏高 15% 的 8 lp/mm 组仍对齐到标称 8", g8 != null && g8.nominalLpMm == 8.0, g8 == null ? "没找到" : g8.freqCyc / 0.05 + " → " + g8.nominalLpMm);
        check("这种情况下不给超过真实极限的估计", r32.limitIsLowerBound && r32.limit <= 8.0 + 1e-9, r32.limitType + " " + r32.limit);
        // …but when the 8 lp/mm group is really missing (not found), the 9 lp/mm group measured 9.42 stays 9:
        // the wide gap where the missing group sits makes leaving out a card value cheap there
        LinePairAnalyzer.Result rm8 = card(c08, 40.5, 860.5, 1, spec);
        LinePairAnalyzer.Group g9 = null, g8b = null;
        for (LinePairAnalyzer.Group g : rm8.groups) {
            double t = truthOf(c08, rm8.profile, g);
            if (Math.abs(t - 9.0) < 1e-9) g9 = g;
            if (Math.abs(t - 8.0) < 1e-9) g8b = g;
        }
        check("8 lp/mm 组没找到时，9 lp/mm 组仍对齐到标称 9", g8b == null && g9 != null && g9.nominalLpMm == 9.0, g9 == null ? "没找到 9" : g9.freqCyc / 0.05 + " → " + g9.nominalLpMm);
        LinePairAnalyzer.Result rny = card(c08, 40.5, 30.5 / 0.05, 1, spec);
        check("下一组（8 lp/mm = 0.4 c/p）接近奈奎斯特：下限", rny.limitType == LinePairAnalyzer.LIMIT_LOWER_NYQUIST && rny.limitIsLowerBound, rny.limitType + " " + rny.limit);
        // review of 1.4 (second pass): a block with peaks and valleys inside is no unresolved group — a text label in
        // the bar row after a row that ends, or a resolved group of only two bars that does not form a group
        int labelEst = 0, labelRuns = 0;
        for (long seed = 1; seed <= 2; seed++) {
            CardX cx = new CardX();
            cx.stopAfter = 4; cx.labelAfter = "3.5";
            cx.make(900, 420, 0.05, 1.0, 1.0, seed * 7919);
            CardGen cl = asCard(cx);
            for (int wl : new int[]{1, 5, 20, 60}) for (int dl = 0; dl < 2; dl++) {
                LinePairAnalyzer.Result rl = dl == 0 ? card(cl, 40.5, 860.5, wl, spec) : card(cl, 860.5, 40.5, wl, spec);
                labelRuns++;
                if (rl.limitToNextUnresolved) labelEst++;
            }
        }
        check("一排在 3 lp/mm 后结束、后面是文字“3.5”：不当作分辨不出的 3.5 组", labelEst == 0, labelRuns + " 次中估计 " + labelEst + " 次");
        int twoBad = 0, twoRuns = 0;
        for (double sg : new double[]{1.6, 2.0}) for (long seed = 1; seed <= 2; seed++) {
            CardX cx = new CardX();
            cx.bars = 2;
            cx.make(900, 420, 0.05, sg, 1.0, seed * 7919);
            CardGen c2b = asCard(cx);
            double tlim = theoryLimit(sg, 0.10);
            for (int wl : new int[]{5, 20, 60}) {
                LinePairAnalyzer.Result r2b = card(c2b, 40.5, 860.5, wl, spec);
                twoRuns++;
                if (r2b.limitToNextUnresolved && !(tlim >= r2b.limitLow && tlim <= r2b.limitHigh)) twoBad++;
            }
        }
        check("两线一组的卡：不给把理论极限排除在外的估计", twoBad == 0, twoRuns + " 次中错误估计 " + twoBad + " 次");

        // sweep the end of the profile over a blurrier card (limit well below Nyquist, so estimates can occur):
        // every estimate has the next group whole on the profile and theoretically below the criterion
        for (double sigma : new double[]{1.3, 1.5}) {
          CardGen cb = CardGen.make(900, 420, 0.05, sigma, 1.0, 0, 3);
          int est = 0, badEst = 0;
          for (double end = 6.8; end <= 44.0; end += 0.2) for (int dirn = 0; dirn < 2; dirn++) {
            double a0 = 40.5, a1 = end / cb.pixelMm;
            LinePairAnalyzer.Result rs = dirn == 0 ? card(cb, a0, a1, 20, spec) : card(cb, a1, a0, 20, spec);
            if (rs.limitType != LinePairAnalyzer.LIMIT_ESTIMATE_NEXT) continue;
            est++;
            double[] tn = null;
            for (double[] t : cb.truth) if (Math.abs(t[2] - rs.nextNominal) < 1e-9) tn = t;
            double theory = CardGen.ctfTheory(rs.nextNominal * cb.pixelMm, sigma) / CardGen.ctfTheory(cb.pixelMm, sigma);
            if (tn == null || tn[1] > end || theory >= 0.10) badEst++;
          }
          check("剖面末端扫描：每个估计的下一组完整且理论不达标，σ=" + sigma, badEst == 0, est + " 个估计，有问题 " + badEst);
          if (sigma == 1.3) check("端点扫描实际覆盖可给估计的情形", est > 0, "" + est);
        }
    }

    // ------------------------------------------------------------------ 1.4 review A: cards with widely spaced groups

    /**
     * The 1.4 review's finding A: on a card with groups 1, 2, 4, 6 lp/mm the CTF≈0 interpolation gave 3.36 and called
     * it the lower end of the true limit, which theory puts at 2.63. Now: the range is the result whenever the two
     * groups around the limit are more than 1.3× apart, and every stated range holds the continuous theoretical limit.
     */
    static void review14A() {
        double[] keep = CardGen.FREQS;
        try {
            double[][] specs = {{1, 2, 4, 6}, {1, 1.5, 2, 4, 6}, {1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10}, {1, 1.3, 1.7, 2.2, 2.9, 3.8, 5}, geometric(1.3)};
            int ranges = 0, rangeBad = 0, points = 0, pointBad = 0, wideAsPoint = 0, geoRanges = 0;
            String bad = "", badP = "";
            double worstPoint = 0;
            for (double[] spec : specs) for (double s : new double[]{1.6, 2.0, 2.4, 2.8, 3.2}) for (double noise : new double[]{0, 1.0}) {
                CardGen.FREQS = spec;
                CardGen c = CardGen.make(900, 240, 0.05, s, noise, 0, 11);
                LinePairAnalyzer.Result r = card(c, 40.5, 860.5, 20, spec);
                double th = theoryLimit(s, 0.10);
                if (Double.isNaN(r.limitLow)) continue;                       // lower bounds: nothing to compare
                boolean wide = LinePairAnalyzer.tooWide(r.gapRatio());
                if (wide && !r.limitIsRange) wideAsPoint++;
                if (spec.length == geometric(1.3).length && spec[1] == 1.3 && r.limitIsRange) geoRanges++;
                if (r.limitIsRange) {
                    ranges++;
                    if (!(th >= r.limitLow * 0.94 && th <= r.limitHigh * 1.06)) { rangeBad++; bad += String.format(Locale.US, " %s σ%.1f:%.2f∉%.2f～%.2f", java.util.Arrays.toString(spec), s, th, r.limitLow, r.limitHigh); }
                } else {
                    points++;
                    double e = r.limit / th - 1;
                    worstPoint = Math.max(worstPoint, Math.abs(e));
                    if (Math.abs(e) > 0.075) { pointBad++; badP += String.format(Locale.US, " %s σ%.1f:%.3f vs %.3f", java.util.Arrays.toString(spec), s, r.limit, th); }
                }
            }
            check("间隔超过 1.3 倍时一律只给区间（不给单一数值）", wideAsPoint == 0, wideAsPoint + " 次给了数值");
            check("组间正好 1.3 倍的卡（标称值四舍五入到 0.001）不给区间", geoRanges == 0, geoRanges + " 个区间");
            // the theory is an endless square wave; a card group has 3 bars and reads 3 … 5 % lower, so the theoretical
            // limit may lie a little above a group that just failed (the 3-bar truth is checked in the next section)
            check("区间与理论极限（无限长方波）相差 ≤ 6%（说明写约 5%）", rangeBad == 0 && ranges > 0, ranges + " 个区间，超出 " + rangeBad + bad);
            check("间隔较密时给出的数值与理论极限相差 ≤ 7.5%（说明写约 ±7%）", pointBad == 0 && points > 0, String.format(Locale.US, "%d 个数值，最大偏差 %.1f%%%s", points, worstPoint * 100, badP));

            // the review's own case
            CardGen.FREQS = new double[]{1, 2, 4, 6};
            CardGen c = CardGen.make(900, 240, 0.05, 2.8, 0, 0, 11);
            LinePairAnalyzer.Result r = card(c, 40.5, 860.5, 20, CardGen.FREQS);
            double th = theoryLimit(2.8, 0.10);
            check("审查的例子（1, 2, 4, 6 lp/mm，σ = 2.8）：结果是 2.00～4.00 的区间", r.limitIsRange && r.limitLow == 2.0 && r.limitHigh == 4.0, r.limitDisplay() + " " + r.limitType);
            check("区间包含理论极限 2.63", th >= r.limitLow && th <= r.limitHigh, String.format(Locale.US, "%.3f", th));
            check("不再出现 3.36 这个数值", !r.limitText("lp/mm").contains("3.36") && !r.limitDisplay().contains("3.36"), r.limitText("lp/mm"));
            check("说明写明不插值的原因", r.limitText("lp/mm").contains("不给单一数值"), r.limitText("lp/mm"));
            // wide gap between two measured groups: also a range (the review's sweep, 1, 1.5, 2, 4, 6 at σ = 2.0)
            CardGen.FREQS = new double[]{1, 1.5, 2, 4, 6};
            CardGen cb = CardGen.make(900, 240, 0.05, 2.0, 0, 0, 11);
            LinePairAnalyzer.Result rb = card(cb, 40.5, 860.5, 20, CardGen.FREQS);
            check("两组都测到但相差 2 倍：只给区间", rb.limitType == LinePairAnalyzer.LIMIT_BETWEEN && rb.limitIsRange && rb.limitLow == 2.0 && rb.limitHigh == 4.0,
                    rb.limitType + " " + rb.limitDisplay());
            check("该区间包含理论极限 3.57", theoryLimit(2.0, 0.10) >= rb.limitLow && theoryLimit(2.0, 0.10) <= rb.limitHigh, String.format(Locale.US, "%.3f", theoryLimit(2.0, 0.10)));
            // exports say the same
            String csv = Exporter.lpSummary(r, 0.05, "card", "CTF ≥ 10%");
            check("摘要里写区间", csv.contains("2.00～4.00 lp/mm"), csv.split("\n").length > 4 ? csv.split("\n")[3] : csv);
        } finally {
            CardGen.FREQS = keep;
        }
    }

    /** card values 1, r, r², … up to 10 lp/mm (rounded to 0.001) */
    static double[] geometric(double r) {
        java.util.List<Double> l = new java.util.ArrayList<Double>();
        for (double f = 1; f <= 10.0001; f *= r) l.add(Math.round(f * 1000) / 1000.0);
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /**
     * the limit a lone 3-bar group gives in the program itself (blur σ px, 0.05 mm pixels, CTF criterion thr): the
     * frequency where its measured CTF crosses thr, found by bisection. Real cards have 3-bar groups, whose CTF is
     * a little lower than the endless square wave of the theory.
     */
    static double threeBarLimit(double sigma, double thr) {
        double lo = 1.5, hi = 9.0;
        for (int i = 0; i < 16; i++) {
            double m = (lo + hi) / 2, ctf = loneGroupCtf(m, sigma);
            if (ctf >= thr) lo = m; else hi = m;            // NaN (no longer found) counts as below
        }
        return (lo + hi) / 2;
    }

    static double loneGroupCtf(double f, double sigma) {
        double[] keep = CardGen.FREQS;
        try {
            CardGen.FREQS = new double[]{1, f};
            CardGen c = CardGen.make(600, 240, 0.05, sigma, 0, 0, 11);
            LinePairAnalyzer.Result r = card(c, 40.5, 560.5, 20, null);
            for (LinePairAnalyzer.Group g : r.groups) if (Math.abs(g.freq / f - 1) < 0.05 && Math.abs(g.freq - 1) > 0.2) return g.ctf;
            return Double.NaN;
        } finally { CardGen.FREQS = keep; }
    }

    /**
     * 1.5 review M4: what the documentation claims about accuracy, on dense cards (groups 1.3× apart, the widest that
     * is still interpolated, and the default card), both scan directions, with and without noise: every range
     * contains the 3-bar limit, single values lie within −4 … +5 % of it (checked with −5 … +5.5 %).
     */
    static void review15M4() {
        double[] keep = CardGen.FREQS;
        try {
            double[] sig = {1.4, 2.2, 2.9};               // 2.9: the largest deviation of a fine σ sweep
            double[] truth = new double[sig.length];
            for (int i = 0; i < sig.length; i++) {
                truth[i] = threeBarLimit(sig[i], 0.10);
                double th = theoryLimit(sig[i], 0.10);
                check(String.format(Locale.US, "σ = %.1f：3 线组的极限 %.3f 比理论 %.3f 低 1～8%%", sig[i], truth[i], th), truth[i] < th * 0.99 && truth[i] > th * 0.92,
                        String.format(Locale.US, "%+.1f%%", (truth[i] / th - 1) * 100));
            }
            // dense cards give single values, the sparse ones ranges
            double[][] specs = {geometric(1.3), {1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10}, {1, 2, 4, 6}, {1, 1.5, 2, 4, 6}};
            int points = 0, ranges = 0, pointBad = 0, rangeBad = 0;
            double lo = 0, hi = 0;
            String bad = "";
            for (double[] spec : specs) for (int i = 0; i < sig.length; i++) for (double noise : new double[]{0, 1.0}) for (int dir = 0; dir < 2; dir++) {
                CardGen.FREQS = spec;
                CardGen c = CardGen.make(1100, 240, 0.05, sig[i], noise, 0, 11);
                LinePairAnalyzer.Result r = dir == 0 ? card(c, 40.5, 1060.5, 20, spec) : card(c, 1060.5, 40.5, 20, spec);
                if (Double.isNaN(r.limitLow)) continue;
                double t = truth[i];
                if (r.limitIsRange) {
                    ranges++;
                    if (!(t >= r.limitLow * 0.995 && t <= r.limitHigh * 1.005)) { rangeBad++; bad += String.format(Locale.US, " σ%.1f:%.3f∉%s", sig[i], t, r.limitDisplay()); }
                } else {
                    points++;
                    double e = r.limit / t - 1;
                    lo = Math.min(lo, e); hi = Math.max(hi, e);
                    if (e < -0.05 || e > 0.055) { pointBad++; bad += String.format(Locale.US, " σ%.1f:%.3f vs %.3f", sig[i], r.limit, t); }
                }
            }
            check("每个区间都包含 3 线组的实际极限", rangeBad == 0 && ranges > 0, ranges + " 个区间" + bad);
            check("单一数值与 3 线组的实际极限相差在 −5%～+5.5% 以内（说明写 −4%～+5%）", pointBad == 0 && points > 0,
                    String.format(Locale.US, "%d 个数值，%+.1f%%～%+.1f%%%s", points, lo * 100, hi * 100, bad));
        } finally {
            CardGen.FREQS = keep;
        }
    }

    // ------------------------------------------------------------------ 04 non-square pixels

    static double phi(double z) { return 0.5 * (1 + erf(z / Math.sqrt(2))); }
    static double erf(double x) {
        double t = 1 / (1 + 0.5 * Math.abs(x));
        double y = 1 - t * Math.exp(-x * x - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? y : -y;
    }
    static double sinc(double x) { return x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x); }

    /** edge on pixels pw × ph mm (box aperture), physical tilt deg, Gaussian blur sigma mm */
    static float[] nsEdge(int w, int h, double pw, double ph, double deg, double sigma, boolean horiz) {
        double t = Math.toRadians(deg), c = Math.cos(t), s = Math.sin(t), xc = w * pw / 2 + 0.013, yc = h * ph / 2 + 0.021;
        float[] d = new float[w * h];
        int S = 10;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double acc = 0;
            for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) {
                double X = (x + (i + 0.5) / S) * pw - xc, Y = (y + (j + 0.5) / S) * ph - yc;
                acc += phi((horiz ? Y * c + X * s : X * c - Y * s) / sigma);
            }
            d[y * w + x] = (float) (1000 + 20000 * acc / (S * S));
        }
        return d;
    }

    static double nsLevel(double lv, double pw, double ph, double deg, double sigma, boolean horiz) {
        double t = Math.toRadians(deg), nx = horiz ? Math.sin(t) : Math.cos(t), ny = horiz ? Math.cos(t) : -Math.sin(t);
        double lo = 0, hi = 50;
        for (int k = 0; k < 80; k++) {
            double f = (lo + hi) / 2;
            double m = Math.exp(-2 * Math.PI * Math.PI * sigma * sigma * f * f) * Math.abs(sinc(f * pw * nx) * sinc(f * ph * ny));
            if (m > lv) lo = f; else hi = f;
        }
        return lo;
    }

    static void audit04(File tmp) throws Exception {
        ShortProcessor sp = new ShortProcessor(40, 30);
        ImagePlus ip = new ImagePlus("ns", sp);
        Calibration cal = ip.getCalibration();
        cal.setUnit("mm"); cal.pixelWidth = 0.1; cal.pixelHeight = 0.2;
        File f = new File(tmp, "nonsquare.tif");
        new FileSaver(ip).saveAsTiff(f.getPath());
        LoadedImage li = ImageOpener.open(f);
        near("文件里的像素宽度", li.calibratedPixelSizeMm(), 0.1, 1e-9);
        near("像素宽高比（高 / 宽）", li.pixelAspect(), 2.0, 1e-9);
        ImagePlus sq = new ImagePlus("sq", new ShortProcessor(10, 10));
        sq.getCalibration().setUnit("um"); sq.getCalibration().pixelWidth = 139; sq.getCalibration().pixelHeight = 139;
        near("方形像素的宽高比", new LoadedImage(sq, null).pixelAspect(), 1.0, 0);

        double pw = 0.1, ph = 0.2, sigma = 0.12;
        for (boolean horiz : new boolean[]{false, true}) {
            int w = horiz ? 240 : 120, h = horiz ? 60 : 200;
            float[] d = nsEdge(w, h, pw, ph, 3, sigma, horiz);
            MTFResult r = SlantedEdgeMTF.analyze(d, w, h, new MTFSettings(), 0);
            double eff = PixelPitch.alongEdgeNormal(pw, ph / pw, r.horizontalEdge, r.lineB);
            String n = horiz ? "非方形像素 水平刃边（测垂直方向）" : "非方形像素 竖直刃边（测水平方向）";
            check(n + "：方向识别", r.horizontalEdge == horiz, null);
            rel(n + " MTF20 (lp/mm)", r.mtf20 / eff, nsLevel(0.2, pw, ph, 3, sigma, horiz), 0.01);
            rel(n + " MTF10 (lp/mm)", r.mtf10 / eff, nsLevel(0.1, pw, ph, 3, sigma, horiz), 0.01);
            if (horiz) check("只用像素宽度换算会错一倍（对照）", r.mtf20 / pw > 1.8 * nsLevel(0.2, pw, ph, 3, sigma, true), null);
        }
        // line pairs: bars stacked along y, 1 lp/mm, pixels 0.1 × 0.2 mm → 5 px per period along y;
        // open background above and below the bars (6 … 18 mm)
        int w = 40, h = 120;
        float[] d = new float[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double acc = 0;
            for (int j = 0; j < 10; j++) {
                double Y = (y + (j + 0.5) / 10) * ph;
                acc += Y >= 6 && Y < 18 && Math.floor((Y - 6) / 0.5) % 2 == 1 ? 0 : 1;
            }
            d[y * w + x] = (float) (1000 + 9000 * acc / 10);
        }
        PixelSource src = RotEdgeTest.src(d, w, h);
        Profile p = Profile.line(src, 20.5, 2.5, 20.5, 117.5, 10);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        double along = PixelPitch.along(pw, ph / pw, p.ix1 - p.ix0, p.iy1 - p.iy0);
        near("竖直剖面的像素间距 = 像素高度", along, ph, 1e-12);
        LinePairAnalyzer.evaluate(r, along, true, 0.10);
        check("找到条纹组", !r.groups.isEmpty(), null);
        if (!r.groups.isEmpty()) rel("竖直剖面的线对频率 (lp/mm)", r.groups.get(0).freq, 1.0, 0.02);
        near("斜向 45° 的像素间距", PixelPitch.along(0.1, 2, 1, 1), 0.1 * Math.sqrt((1 + 4) / 2.0), 1e-12);
        // review of 1.4: bars at an angle on non-square pixels, profile drawn perpendicular to them on screen
        for (double[] cfg : new double[][]{{2, 30}, {2, 10}, {2, 3}, {0.5, 30}, {3, 60}}) {
            double asp = cfg[0], phi = Math.toRadians(cfg[1]), pwx = 0.1, phy = 0.1 * asp;
            int W = 300, H = (int) Math.round(300 / asp);
            double nx = Math.cos(phi), ny = Math.sin(phi), xc = W * pwx / 2, yc = H * phy / 2;
            float[] img = new float[W * H];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                double acc = 0;
                for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
                    double dd = ((x + (i + 0.5) / 8) * pwx - xc) * nx + ((y + (j + 0.5) / 8) * phy - yc) * ny;
                    acc += Math.abs(dd) < 6 && Math.floor((dd + 6) / 0.5) % 2 == 1 ? 0 : 1;
                }
                img[y * W + x] = (float) (1000 + 9000 * acc / 64);
            }
            double ux = nx * pwx, uy = ny * phy, un = Math.hypot(ux, uy);
            ux /= un; uy /= un;
            double pitch = PixelPitch.acrossBars(pwx, asp, ux, uy), L = 10 / pitch;
            Profile pp = Profile.line(RotEdgeTest.src(img, W, H), W / 2.0 - ux * L, H / 2.0 - uy * L, W / 2.0 + ux * L, H / 2.0 + uy * L, 9);
            LinePairAnalyzer.Result rr = LinePairAnalyzer.analyze(pp, 4.5);
            LinePairAnalyzer.evaluate(rr, pitch, true, 0.10);
            String n = String.format(Locale.US, "宽高比 %.1f、条纹法线 %.0f°：线对频率 (lp/mm)", asp, cfg[1]);
            if (rr.groups.isEmpty()) check(n, false, "没找到条纹组");
            else rel(n, rr.groups.get(0).freq, 1.0, 0.015);
        }
    }

    // ------------------------------------------------------------------ 05 pseudo-groups

    static void audit05() {
        // the review's case: CardGen σ = 0.8, noise × 3, seed 7919, profile 5 px wide, sensitivity 4.5
        CardGen c = CardGen.make(900, 420, 0.05, 0.8, 3.0, 0, 7919);
        for (double[] spec : new double[][]{null, CardGen.FREQS}) {
            String s = spec == null ? "" : "（填标称值）";
            LinePairAnalyzer.Result r = card(c, 40.5, 860.5, 5, spec);
            LinePairAnalyzer.Group pseudo = null;
            for (LinePairAnalyzer.Group g : r.groups) {
                double t = truthOf(c, r.profile, g);
                if (Double.isNaN(t)) { pseudo = g; continue; }
                if (t <= 6) check(String.format(Locale.US, "真实的 %.1f lp/mm 组计入结果%s", t, s), !g.excluded(), g.noteText());
            }
            check("条纹前的噪声伪组被识别" + s, pseudo != null, null);
            if (pseudo != null) check("噪声伪组标为疑似误识别、不计入" + s, pseudo.misfit && pseudo.excluded(), pseudo.noteText());
            check("CTF 参照组是 1 lp/mm" + s, Math.abs(r.reference.freqCyc / c.pixelMm - 1.0) < 0.03, String.valueOf(r.reference.freqCyc / c.pixelMm));
            if (pseudo != null) {   // deleting the pseudo-group by hand changes nothing: it was not counted anyway
                double before = r.limit, ref = r.reference.swing;
                r.groups.remove(pseudo);
                LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
                check("删掉伪组前后极限分辨率和参照组不变" + s, r.limit == before && r.reference.swing == ref, before + " → " + r.limit);
            }
        }
        // the user can choose the reference
        LinePairAnalyzer.Result r = card(c, 40.5, 860.5, 5, null);
        LinePairAnalyzer.Group two = null;
        for (LinePairAnalyzer.Group g : r.groups) if (Math.abs(truthOf(c, r.profile, g) - 2.0) < 1e-9) two = g;
        two.refLocked = true;
        LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
        check("手动指定的参照组生效", r.reference == two && Math.abs(two.ctf - 1) < 1e-12, null);
        // across noise, widths and seeds: whatever is not a card group is not counted, card groups up to 6 lp/mm are
        int falseKept = 0, realDropped = 0, falseSeen = 0;
        for (double sigma : new double[]{0.8, 1.2}) for (double noise : new double[]{1.0, 3.0}) for (int w : new int[]{1, 5, 20})
            for (long seed = 1; seed <= 3; seed++) {
                CardGen cc = CardGen.make(900, 420, 0.05, sigma, noise, 0, seed * 7919);
                LinePairAnalyzer.Result rr = card(cc, 40.5, 860.5, w, null);
                for (LinePairAnalyzer.Group g : rr.groups) {
                    double t = truthOf(cc, rr.profile, g);
                    if (Double.isNaN(t)) { falseSeen++; if (!g.excluded()) falseKept++; }
                    else if (t <= 6 && g.excluded()) realDropped++;
                }
            }
        check("36 张模拟卡：伪组都不计入", falseKept == 0, falseSeen + " 个伪组，计入 " + falseKept);
        check("36 张模拟卡：6 lp/mm 以下的真实组都计入", realDropped == 0, "误排除 " + realDropped);
    }

    /** groups built by hand: frequencies along the profile, evidence by extremum count and swing */
    static LinePairAnalyzer.Result fake(double[] freq, boolean[] weak) {
        LinePairAnalyzer.Result r = new LinePairAnalyzer.Result();
        Profile p = new Profile();
        p.pos = new double[]{0, 2000};
        p.val = new double[]{0, 0};
        r.profile = p;
        r.noise = 10;
        r.delta = 45;
        double x = 20;
        for (int i = 0; i < freq.length; i++) {
            LinePairAnalyzer.Group g = new LinePairAnalyzer.Group();
            g.freqCyc = freq[i];
            g.periodPx = 1 / freq[i];
            g.startPos = x;
            g.endPos = x + 5 / freq[i];
            x = g.endPos + 30;
            g.swing = weak != null && weak[i] ? 60 : 5000 * (1 - freq[i]);
            g.meanMax = 10000 + g.swing / 2; g.meanMin = 10000 - g.swing / 2;
            for (int k = 0; k < (weak != null && weak[i] ? 4 : 5); k++) g.extrema.add(new LinePairAnalyzer.Extremum(k, x + k, 0, k % 2 == 0));
            g.lines = 3;
            r.groups.add(g);
        }
        LinePairAnalyzer.evaluate(r, 0, true, 0.10);
        return r;
    }

    static String flags(LinePairAnalyzer.Result r) {
        StringBuilder sb = new StringBuilder();
        for (LinePairAnalyzer.Group g : r.groups) sb.append(g.aliasSuspect ? 'A' : g.misfit ? 'M' : '.');
        return sb.toString();
    }

    static void orderLogic() {
        LinePairAnalyzer.Result a = fake(new double[]{0.10, 0.15, 0.20, 0.25, 0.30, 0.36, 0.42, 0.47, 0.40, 0.33}, null);
        check("奈奎斯特以上的组（频率回落）标为疑似混叠", flags(a).equals("........AA"), flags(a));
        LinePairAnalyzer.Result b = fake(new double[]{0.13, 0.05, 0.075, 0.10, 0.125, 0.15}, new boolean[]{true, false, false, false, false, false});
        check("卡前的高频伪组标为误识别", flags(b).equals("M....."), flags(b));
        check("伪组不当参照组", Math.abs(b.reference.freqCyc - 0.05) < 1e-12, String.valueOf(b.reference.freqCyc));
        LinePairAnalyzer.Result c = fake(new double[]{0.33, 0.40, 0.47, 0.42, 0.36, 0.30, 0.25, 0.20, 0.15, 0.10}, null);
        check("反方向画的剖面：混叠组同样识别", flags(c).equals("AA........") && c.cardDirection < 0, flags(c) + " dir " + c.cardDirection);
        LinePairAnalyzer.Result d = fake(new double[]{0.05, 0.075, 0.03, 0.10, 0.125}, new boolean[]{false, false, true, false, false});
        check("低频区的异常组是误识别而不是混叠", flags(d).equals("..M.."), flags(d));
        LinePairAnalyzer.Result e = fake(new double[]{0.05, 0.075, 0.10, 0.125}, null);
        check("正常的卡没有任何标记", flags(e).equals("...."), flags(e));
    }

    // ------------------------------------------------------------------ 06 palette / channels

    static void audit06(File tmp) throws Exception {
        // the review's case: a smooth but non-linear red palette (red = round(i²/255)), indices 50 and 200
        int w = 64, h = 32;
        byte[] r = new byte[256], g0 = new byte[256], b0 = new byte[256];
        for (int i = 0; i < 256; i++) r[i] = (byte) Math.round(i * i / 255.0);
        byte[] px = new byte[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = (byte) (x < 32 ? 50 : 200);
        ByteProcessor bp = new ByteProcessor(w, h, px, new IndexColorModel(8, 256, r, g0, b0));
        File gif = new File(tmp, "smooth.gif");
        new FileSaver(new ImagePlus("smooth", bp)).saveAsGif(gif.getPath());
        LoadedImage li = ImageOpener.open(gif);
        check("平滑调色板：自动判断为显示用伪彩色、按原始数值", li.colorMode == 0 && li.colorModeAuto, li.colorNote);
        near("原始数值（左）", li.getf(5, 5), 50, 0);
        check("可以手动切换（提供两种处理方式）", li.colorModes() != null && li.colorModes().length == 2, null);
        LoadedImage ll = li.withColorMode(1);
        check("手动切换后记为手动选择", !ll.colorModeAuto && ll.colorNote.contains("手动"), ll.colorNote);
        // the same colours as an RGB image
        ColorProcessor cp = new ColorProcessor(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int v = x < 32 ? 10 : 157; cp.set(x, y, v << 16); }
        File png = new File(tmp, "same-colours.png");
        new FileSaver(new ImagePlus("rgb", cp)).saveAsPng(png.getPath());
        LoadedImage lr = ImageOpener.open(png);
        near("按调色板亮度 = 等色 RGB 的亮度（左）", ll.getf(5, 5), lr.getf(5, 5), 1e-4);
        near("按调色板亮度 = 等色 RGB 的亮度（右）", ll.getf(40, 5), lr.getf(40, 5), 1e-4);
        near("等色 RGB 亮度值", lr.getf(40, 5), 0.299 * 157, 1e-3);
        // RGB: a single channel
        LoadedImage lg = lr.withColorMode(1);
        near("RGB 只取 R 通道", lg.getf(40, 5), 157, 0);
        // three 16-bit channels: channel 2 only
        ImageStack st = new ImageStack(w, h);
        for (int ch = 0; ch < 3; ch++) { ShortProcessor s = new ShortProcessor(w, h); s.set(1000 * (ch + 1)); st.addSlice(s); }
        ImagePlus comp = new ImagePlus("ch", st);
        comp.setDimensions(3, 1, 1);
        CompositeImage ci = new CompositeImage(comp, CompositeImage.COMPOSITE);
        LoadedImage lc = new LoadedImage(ci, null);
        check("多通道：可选单个通道", lc.colorModes() != null && lc.colorModes().length == 4, null);
        near("多通道只用通道 2", lc.withColorMode(2).getf(3, 3), 2000, 0);
        // the cases of the existing colour test keep their values
        LoadedImage fire;
        {
            ByteProcessor f8 = new ByteProcessor(w, h);
            f8.set(80);
            f8.setColorModel(ij.plugin.LutLoader.getLut("fire"));
            File ff = new File(tmp, "fire8.tif");
            new FileSaver(new ImagePlus("fire8", f8)).saveAsTiff(ff.getPath());
            fire = ImageOpener.open(ff);
        }
        near("Fire 查找表的 8 位图仍按原始数值", fire.getf(3, 3), 80, 0);
        // review of 1.4: a gray palette in shuffled order is a palette (what is shown ≠ what is stored)
        byte[] gp = new byte[256];
        java.util.Random rnd = new java.util.Random(4);
        for (int i = 0; i < 256; i++) gp[i] = (byte) rnd.nextInt(256);
        gp[10] = (byte) 84; gp[20] = (byte) 8;
        byte[] px2 = new byte[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px2[y * w + x] = (byte) (x < 32 ? 10 : 20);
        File gg = new File(tmp, "shuffled-gray.gif");
        new FileSaver(new ImagePlus("sg", new ByteProcessor(w, h, px2, new IndexColorModel(8, 256, gp, gp, gp)))).saveAsGif(gg.getPath());
        LoadedImage lsg = ImageOpener.open(gg);
        check("乱序灰度调色板：当作调色板、可切换", lsg.colorKind == LoadedImage.KIND_PALETTE && lsg.colorModes() != null, lsg.colorNote);
        near("乱序灰度调色板：自动按显示的灰度（左）", lsg.getf(5, 5), 84, 0);
        near("乱序灰度调色板：自动按显示的灰度（右）", lsg.getf(40, 5), 8, 0);
        // a monotonic but non-linear gray table (gray = round(i²/255)): shown ≠ stored, so a choice; automatically
        // the stored values (as for a smooth colour table), with a note
        byte[] sq = new byte[256];
        for (int i = 0; i < 256; i++) sq[i] = (byte) Math.round(i * i / 255.0);
        ByteProcessor sqb = new ByteProcessor(w, h, px.clone(), new IndexColorModel(8, 256, sq, sq, sq));
        File sqf = new File(tmp, "gray-square.gif");
        new FileSaver(new ImagePlus("gsq", sqb)).saveAsGif(sqf.getPath());
        LoadedImage lsq = ImageOpener.open(sqf);
        check("非线性灰度查找表：提供选择、默认按原始数值、有说明", lsq.colorKind == LoadedImage.KIND_PALETTE && lsq.colorMode == 0 && lsq.getf(5, 5) == 50f
                && lsq.colorNote != null && lsq.colorNote.contains("灰度查找表"), lsq.colorNote);
        near("非线性灰度查找表：改为按查找表的灰度", lsq.withColorMode(1).getf(40, 5), 157, 0);
        // the inverse gray table (1.4 review C): a choice in every case; ImageJ's inverting LUT (TIFF) and data without a
        // file keep the stored values, an ordinary picture (GIF / PNG / BMP) is analysed as displayed
        byte[] inv = new byte[256];
        for (int i = 0; i < 256; i++) inv[i] = (byte) (255 - i);
        ByteProcessor ib = new ByteProcessor(w, h);
        ib.set(30);
        ib.setColorModel(new IndexColorModel(8, 256, inv, inv, inv));
        LoadedImage linv = new LoadedImage(new ImagePlus("inv", ib), null);
        check("反转灰度查找表（无文件）：默认按原始数值、可以切换", linv.colorKind == LoadedImage.KIND_INVERTED && linv.colorModes() != null && linv.colorMode == 0
                && linv.getf(3, 3) == 30f && linv.colorNote != null && linv.colorNote.contains("反转"), linv.colorNote);
        near("反转灰度查找表：改为按显示的灰度", linv.withColorMode(1).getf(3, 3), 225, 0);
        check("按显示的灰度时仍记为 8 位数据", linv.withColorMode(1).bitDepth() == 8 && !linv.withColorMode(1).wasColor, null);
        // the review's reproduction: bars 30 / 180 in a GIF with the inverse table, and the same picture as RGB PNG
        byte[] bars = new byte[w * h];
        int[] rgbBars = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int idx = (x / 5) % 2 == 0 ? 30 : 180;
            bars[y * w + x] = (byte) idx;
            int gv = 255 - idx;
            rgbBars[y * w + x] = (gv << 16) | (gv << 8) | gv;
        }
        java.awt.image.BufferedImage gi = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_BYTE_INDEXED, new IndexColorModel(8, 256, inv, inv, inv));
        gi.getRaster().setDataElements(0, 0, w, h, bars);
        File invGif = new File(tmp, "inverse-gray.gif");
        javax.imageio.ImageIO.write(gi, "gif", invGif);
        java.awt.image.BufferedImage rgbImg = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        rgbImg.setRGB(0, 0, w, h, rgbBars, 0, w);
        File invPng = new File(tmp, "inverse-gray-rgb.png");
        javax.imageio.ImageIO.write(rgbImg, "png", invPng);
        LoadedImage lgif = ImageOpener.open(invGif), lpng = ImageOpener.open(invPng);
        check("反转灰度 GIF：提供两种处理方式", lgif.colorKind == LoadedImage.KIND_INVERTED && lgif.colorModes() != null && lgif.colorModes().length == 2, lgif.colorNote);
        check("反转灰度 GIF：默认按显示的灰度，与等色 RGB 图相同", lgif.colorMode == 1 && lgif.getf(0, 0) == lpng.getf(0, 0) && lgif.getf(5, 0) == lpng.getf(5, 0),
                lgif.getf(0, 0) + "/" + lgif.getf(5, 0) + " vs " + lpng.getf(0, 0) + "/" + lpng.getf(5, 0));
        check("反转灰度 GIF：说明写明处理方式和可以改", lgif.colorNote != null && lgif.colorNote.contains("显示的灰度") && lgif.colorNote.contains("「颜色」"), lgif.colorNote);
        near("反转灰度 GIF：改为按原始数值", lgif.withColorMode(0).getf(0, 0), 30, 0);
        // ImageJ's own TIFF with an inverting LUT: the stored values stay the data
        ByteProcessor tb = new ByteProcessor(w, h, bars.clone(), null);
        tb.invertLut();
        File invTif = new File(tmp, "ij-inverted-lut.tif");
        new FileSaver(new ImagePlus("ijinv", tb)).saveAsTiff(invTif.getPath());
        LoadedImage ltif = ImageOpener.open(invTif);
        check("ImageJ 的反转查找表 TIFF：默认按原始数值、可以切换", ltif.colorKind == LoadedImage.KIND_INVERTED && ltif.colorMode == 0 && ltif.getf(0, 0) == 30f && ltif.colorModes() != null,
                ltif.colorKind + " " + ltif.colorMode + " " + ltif.getf(0, 0));
        // 16-bit with an inverted table (e.g. DICOM MONOCHROME1): stored values, with a note
        ShortProcessor si = new ShortProcessor(w, h);
        si.set(700);
        si.invertLut();
        LoadedImage lsi = new LoadedImage(new ImagePlus("s16inv", si), null);
        check("16 位反转查找表：按原始数值并说明", lsi.getf(3, 3) == 700f && lsi.colorNote != null && lsi.colorNote.contains("反转"), lsi.colorNote);
        // 16-bit data with a colour table keeps the note that the table is only for display
        ShortProcessor s16 = new ShortProcessor(w, h);
        s16.set(1234);
        s16.setColorModel(ij.plugin.LutLoader.getLut("fire"));
        LoadedImage l16 = new LoadedImage(new ImagePlus("s16", s16), null);
        check("16 位带伪彩色查找表：说明只用于显示", l16.colorNote != null && l16.colorNote.contains("只用于显示") && l16.getf(3, 3) == 1234f, l16.colorNote);
        // the file's resolution in dots per inch is flagged (usually print / screen resolution)
        ImagePlus dpi = new ImagePlus("dpi", new ShortProcessor(10, 10));
        dpi.getCalibration().setUnit("inch"); dpi.getCalibration().pixelWidth = 1 / 300.0; dpi.getCalibration().pixelHeight = 1 / 300.0;
        LoadedImage ldpi = new LoadedImage(dpi, null);
        check("按 dpi 给出的像素尺寸被识别出来", ldpi.pixelSizeFromDensityTag() && Math.abs(ldpi.calibratedPixelSizeMm() - 25.4 / 300) < 1e-9, null);
        ImagePlus mmc = new ImagePlus("mm", new ShortProcessor(10, 10));
        mmc.getCalibration().setUnit("mm"); mmc.getCalibration().pixelWidth = 0.139; mmc.getCalibration().pixelHeight = 0.139;
        check("按 mm 给出的像素尺寸不算 dpi", !new LoadedImage(mmc, null).pixelSizeFromDensityTag(), null);
    }

    // ------------------------------------------------------------------ 1.4 review E: resolution tags in centimetres

    /** a TIFF with only the plain tags (no ImageJ description): 8-bit 40 × 8, resolution num/den per unit */
    static void plainTiff(File f, int resUnit, long num, long den) throws IOException {
        int w = 40, h = 8, n = 12, ifd = 8, data = ifd + 2 + n * 12 + 4, xres = data, yres = data + 8, pix = data + 16;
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
        for (int i = 0; i < w * h; i++) b.put((byte) ((i % w) / 5 % 2 == 0 ? 30 : 180));
        Files.write(f.toPath(), b.array());
    }

    // ------------------------------------------------------------------ 1.4 review B: raw files that are too short

    static void review14B(File tmp) throws Exception {
        // the review's reproduction: 8 × 8, 8-bit, 2 frames = 128 bytes, every byte 100
        for (int n : new int[]{32, 64, 80, 127, 128, 140}) {
            File f = new File(tmp, "raw" + n + ".raw");
            byte[] b = new byte[n];
            java.util.Arrays.fill(b, (byte) 100);
            Files.write(f.toPath(), b);
            String err = null;
            LoadedImage li = null;
            try { li = ImageOpener.openRaw(f, 8, 8, 2, true, 0, 2); } catch (IOException ex) { err = ex.getMessage(); }
            if (n < 128) check("RAW " + n + " 字节（需要 128）：拒绝读取，不补 0、不少帧", li == null && err != null && err.contains("缺"), err);
            else check("RAW " + n + " 字节：读出 2 帧，没有 0 值", li != null && li.frames() == 2 && li.processor().getf(7, 7) == 100f && li.raw != null && li.raw.frames == 2,
                    li == null ? err : li.frames() + " 帧");
        }
        File f = new File(tmp, "raw128.raw");
        String err = null;
        try { ImageOpener.openRaw(f, 8, 8, 2, true, 20, 2); } catch (IOException ex) { err = ex.getMessage(); }
        check("偏移把所需长度推过文件末尾：拒绝", err != null, err);
        check("所需字节数 = 偏移 + 宽 × 高 × 字节 × 帧", ImageOpener.rawBytesNeeded(1024, 1024, 0, 512, 3) == 512 + 1024L * 1024 * 2 * 3, null);
    }

    static void review14E(File tmp) throws Exception {
        File in300 = new File(tmp, "plain-300dpi.tif"), cm118 = new File(tmp, "plain-118ppcm.tif"), cm72 = new File(tmp, "plain-72dpi-in-cm.tif");
        plainTiff(in300, 2, 300, 1);
        plainTiff(cm118, 3, 15000, 127);
        plainTiff(cm72, 3, 283465, 10000);
        LoadedImage a = ImageOpener.open(in300), b = ImageOpener.open(cm118), c = ImageOpener.open(cm72);
        check("普通 TIFF、300 dpi（英寸）：按分辨率标签处理、未确认", a.pixelSizeFromDensityTag() && Math.abs(a.calibratedPixelSizeMm() - 25.4 / 300) < 1e-9, a.densityText());
        check("普通 TIFF、每厘米 118.11 像素：同样按分辨率标签处理（审查的例子）", b.pixelSizeFromDensityTag() && Math.abs(b.calibratedPixelSizeMm() - 25.4 / 300) < 1e-6, b.densityText());
        check("厘米标签的说明写出等效 dpi", b.densityText() != null && b.densityText().contains("每厘米") && b.densityText().contains("300 dpi"), b.densityText());
        check("相当于 72 dpi 的厘米标签（352.8 µm）不再被直接采用", c.pixelSizeFromDensityTag() && Math.abs(c.calibratedPixelSizeMm() - 0.35278) < 1e-4, c.densityText());
        // calibrations the user set in ImageJ (its description names the unit) are trusted, in cm and in mm
        for (String unit : new String[]{"cm", "mm"}) {
            ImagePlus ip = new ImagePlus("cal-" + unit, new ByteProcessor(20, 10));
            ip.getCalibration().setUnit(unit);
            ip.getCalibration().pixelWidth = unit.equals("cm") ? 0.0139 : 0.139;
            ip.getCalibration().pixelHeight = ip.getCalibration().pixelWidth;
            File f = new File(tmp, "ij-cal-" + unit + ".tif");
            new FileSaver(ip).saveAsTiff(f.getPath());
            LoadedImage l = ImageOpener.open(f);
            check("ImageJ 标定的 TIFF（" + unit + "）：当作文件里的标定", !l.pixelSizeFromDensityTag() && Math.abs(l.calibratedPixelSizeMm() - 0.139) < 1e-6, l.calibratedPixelSizeMm() + " mm");
        }
    }

    // ------------------------------------------------------------------ 1.5 review, LOW findings

    static LinePairAnalyzer.Group group(double fcyc, double max, double min, double x) {
        LinePairAnalyzer.Group g = new LinePairAnalyzer.Group();
        g.freqCyc = fcyc; g.periodPx = 1 / fcyc; g.startPos = x; g.endPos = x + 5 / fcyc;
        g.meanMax = max; g.meanMin = min; g.swing = max - min;
        double den = max + min;
        g.contrast = den > 0 && min >= 0 ? g.swing / den : Double.NaN;
        for (int k = 0; k < 5; k++) g.extrema.add(new LinePairAnalyzer.Extremum(k, x + k, 0, k % 2 == 0));
        g.lines = 3;
        return g;
    }

    static void review15Other(File tmp) throws Exception {
        // L3: contrast criterion, the group above the last passing one has no defined contrast (valleys below 0)
        LinePairAnalyzer.Result r = new LinePairAnalyzer.Result();
        Profile p = new Profile();
        p.pos = new double[]{0, 2000}; p.val = new double[]{0, 0};
        r.profile = p;
        r.noise = 5; r.delta = 25;
        r.groups.add(group(0.05, 1000, 20, 20));
        r.groups.add(group(0.075, 900, 60, 200));
        r.groups.add(group(0.10, 700, 150, 400));
        r.groups.add(group(0.115, 300, -10, 600));
        LinePairAnalyzer.evaluate(r, 0.05, false, 0.30);
        check("对比度判定、上一组对比度无法计算：给下限，不当作不达标插值", r.limitType == LinePairAnalyzer.LIMIT_LOWER_UNKNOWN && r.limitIsLowerBound
                && "≥ 2.00".equals(r.limitDisplay()), r.limitType + " " + r.limitDisplay());
        check("说明写明对比度无法计算、可改用 CTF", r.limitText("lp/mm").contains("无法计算") && r.limitText("lp/mm").contains("CTF"), r.limitText("lp/mm"));
        // L5: the line-pair status names the warnings
        String st = Exporter.lpStatus(r);
        check("质量状态写出负灰度值的警告", st.contains("下限") && st.contains("含负灰度值"), st);
        r.evalWarnings.add("实测频率普遍比标称高 12%：可能剖面线没有与线条垂直，或像素尺寸不准");
        r.evalWarnings.add("像素尺寸 139 µm 沿用自上一张图像「a.tif」，本图文件里没有像素尺寸信息，还没有确认");
        r.prov = new Provenance("Resolution Studio 1.5", "card.tif", null, null, null, 0.05, 1, "沿用上一张图像「a.tif」，未确认", true);
        st = Exporter.lpStatus(r);
        check("质量状态写出频率与标称不符；像素尺寸的警告只算一次", st.contains("实测频率与标称不符") && st.split("像素尺寸未确认", -1).length == 2 && !st.contains("有警告"), st);

        // L1: cycles/pixel keep three decimals in the tile
        double[] keep = CardGen.FREQS;
        try {
            CardGen.FREQS = new double[]{1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10};
            CardGen c = CardGen.make(900, 240, 0.05, 2.0, 0, 0, 11);
            double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
            LinePairAnalyzer.Result rc = LinePairAnalyzer.analyze(Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, 20), 4.5);
            LinePairAnalyzer.evaluate(rc, 0, true, 0.10);
            check("没有像素尺寸时极限按 cycles/pixel 显示三位小数", !rc.lpUnits && rc.limitDisplay().matches("[^0-9]*\\d\\.\\d{3}"), rc.limitDisplay());
        } finally { CardGen.FREQS = keep; }

        // L6: a centimetre scale set in ImageJ is the user's calibration, only a TIFF's own tag counts as a resolution tag
        ImagePlus mem = new ImagePlus("set-scale", new ByteProcessor(20, 10));
        mem.getCalibration().setUnit("cm");
        mem.getCalibration().pixelWidth = mem.getCalibration().pixelHeight = 0.0139;
        check("在 ImageJ 里 Set Scale（厘米，没有文件）：当作用户的标定", !new LoadedImage(mem.duplicate(), null).pixelSizeFromDensityTag(), null);
        File cmTag = new File(tmp, "plain-cm-setscale.tif");
        plainTiff(cmTag, 3, 15000, 127);
        ImagePlus o = new ij.io.Opener().openImage(cmTag.getPath());
        check("厘米标签的 TIFF 在 ImageJ 里打开再导入：仍是分辨率标签", new LoadedImage(o.duplicate(), null).pixelSizeFromDensityTag(), null);
        ImagePlus o2 = o.duplicate();
        o2.getCalibration().pixelWidth = o2.getCalibration().pixelHeight = 0.0139;   // Set Scale changed it
        check("同一张图在 ImageJ 里改过标尺（厘米）：当作用户的标定", !new LoadedImage(o2, null).pixelSizeFromDensityTag(), null);
        ImagePlus png = new ImagePlus("p", new ByteProcessor(20, 10));
        File pngF = new File(tmp, "scale.png");
        new FileSaver(png).saveAsPng(pngF.getPath());
        ImagePlus po = new ij.io.Opener().openImage(pngF.getPath());
        po.getCalibration().setUnit("cm");
        po.getCalibration().pixelWidth = po.getCalibration().pixelHeight = 0.0139;
        check("PNG 在 ImageJ 里设了厘米标尺：当作用户的标定", !new LoadedImage(po, null).pixelSizeFromDensityTag(), null);

        // L9: one display mapping for the main and the straightened view: contrast for every bit depth, inverted tables
        ByteProcessor bp = new ByteProcessor(64, 4);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 64; x++) bp.set(x, y, 30 + x * 150 / 63);
        LoadedImage g8 = new LoadedImage(new ImagePlus("g8", bp.duplicate()), null);
        g8.fullRange();
        byte[] d8 = g8.displayBytes();
        check("8 位图像的显示按显示范围拉伸（30→0，180→255）", (d8[0] & 255) == 0 && (d8[63] & 255) == 255, (d8[0] & 255) + " … " + (d8[63] & 255));
        check("主画面与摆正画面用同一组显示值", java.util.Arrays.equals(d8, rasterOf(g8.displayImage())), null);
        ByteProcessor ib = (ByteProcessor) bp.duplicate();
        ib.invertLut();
        LoadedImage inv0 = new LoadedImage(new ImagePlus("inv", ib), null);
        inv0.fullRange();
        byte[] di = inv0.displayBytes();
        check("反转灰度表、按原始数值分析：显示与文件一致（数值小的亮）", inv0.colorMode == 0 && (di[0] & 255) == 255 && (di[63] & 255) == 0, (di[0] & 255) + " … " + (di[63] & 255));
        check("反转灰度表：主画面与摆正画面一致", java.util.Arrays.equals(di, rasterOf(inv0.displayImage())), null);
        LoadedImage inv1 = inv0.withColorMode(1);
        inv1.fullRange();
        byte[] dj = inv1.displayBytes();
        check("反转灰度表、按显示的灰度分析：显示同样是数值小的亮", (dj[0] & 255) == 255 && (dj[63] & 255) == 0, (dj[0] & 255) + " … " + (dj[63] & 255));
        ShortProcessor sp = new ShortProcessor(64, 4);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 64; x++) sp.set(x, y, 1000 + x * 100);
        sp.invertLut();
        LoadedImage s16 = new LoadedImage(new ImagePlus("s16inv", sp), null);
        s16.fullRange();
        byte[] ds = s16.displayBytes();
        check("16 位反转灰度表（如 MONOCHROME1）：显示数值小的亮", (ds[0] & 255) == 255 && (ds[63] & 255) == 0, (ds[0] & 255) + " … " + (ds[63] & 255));

        // L12: palette images analysed by their stored values say how they are shown
        byte[] rr = new byte[256], gg = new byte[256], bb = new byte[256];
        for (int i = 0; i < 256; i++) { rr[i] = (byte) i; gg[i] = (byte) (i / 2); bb[i] = (byte) (255 - i); }
        ByteProcessor pal = (ByteProcessor) bp.duplicate();
        pal.setColorModel(new IndexColorModel(8, 256, rr, gg, bb));
        LoadedImage lp0 = new LoadedImage(new ImagePlus("pal.tif", pal), null, 0);
        check("调色板按原始数值分析：图像信息写明伪彩色→灰度显示", lp0.describe().contains("伪彩色→灰度显示"), lp0.describe());
        LoadedImage lp1 = new LoadedImage(new ImagePlus("pal.tif", pal.duplicate()), null, 1);
        check("调色板按颜色亮度分析：写明彩色→灰度", lp1.describe().contains("彩色→灰度") && !lp1.describe().contains("伪彩色"), lp1.describe());

        // N6: an inverted table and a value calibration of negative slope (value = 255 − stored) turn each other back
        ByteProcessor nb = new ByteProcessor(64, 4);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 64; x++) nb.set(x, y, x < 32 ? 30 : 180);
        nb.invertLut();
        ImagePlus ni = new ImagePlus("inv8_cal", nb);
        ni.getCalibration().setFunction(Calibration.STRAIGHT_LINE, new double[]{255, -1}, "value");
        LoadedImage nl = new LoadedImage(ni, null);
        byte[] nd = nl.displayBytes();
        check("反转灰度表 + 斜率为负的数值校准：显示与 ImageJ 一致（存储值小的亮）", nl.value(5, 1) == 225 && (nd[64 + 5] & 255) > (nd[64 + 50] & 255),
                nl.value(5, 1) + " → " + (nd[64 + 5] & 255) + " / " + (nd[64 + 50] & 255));

        // N1: the background checksum holds the file's identity only, not the image, and stops when cancelled
        File big = new File(tmp, "big-tail.raw");
        try (RandomAccessFile rf = new RandomAccessFile(big, "rw")) {
            rf.write(new byte[64 * 64 * 2]);
            rf.setLength(1L << 30);                  // sparse: reading it takes a while, it uses no disk space
        }
        LoadedImage bl = ImageOpener.openRaw(big, 64, 64, 1, true, 0, 1);
        bl.hashInBackground();
        java.lang.ref.WeakReference<LoadedImage> weak = new java.lang.ref.WeakReference<LoadedImage>(bl);
        bl = null;
        boolean collected = false;
        for (int i = 0; i < 20 && !collected; i++) { System.gc(); Thread.sleep(50); collected = weak.get() == null; }
        check("后台计算校验值时，图像本身可以被回收（不再占着内存）", collected && hashThreads() > 0, "回收 " + collected + "，后台线程 " + hashThreads());
        long t0 = System.currentTimeMillis();
        while (hashThreads() > 0 && System.currentTimeMillis() - t0 < 60000) Thread.sleep(50);   // let that one finish
        LoadedImage bl2 = ImageOpener.openRaw(big, 64, 64, 1, true, 0, 1);
        bl2.hashInBackground();
        Thread.sleep(100);
        bl2.cancelBackgroundHash();
        t0 = System.currentTimeMillis();
        while (hashThreads() > 0 && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20);
        check("换了图像（取消）后后台线程很快结束", hashThreads() == 0, (System.currentTimeMillis() - t0) + " ms");
        String sha = bl2.sha256();                 // a project save still gets the checksum (computed now)
        check("取消后保存项目时仍能算出校验值", sha != null && sha.length() == 64, sha);
        big.delete();
    }

    static int hashThreads() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if ("resstudio-sha256".equals(t.getName()) && t.isAlive()) n++;
        return n;
    }

    static byte[] rasterOf(java.awt.image.BufferedImage bi) {
        return ((java.awt.image.DataBufferByte) bi.getRaster().getDataBuffer()).getData().clone();
    }

    // ------------------------------------------------------------------ 1.5.1

    static java.awt.image.BufferedImage drawn(java.util.function.Consumer<java.awt.Graphics2D> paint) {
        java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(60, 40, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = im.createGraphics();
        g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, 60, 40);
        g.setColor(java.awt.Color.BLACK);
        paint.accept(g);
        g.dispose();
        return im;
    }

    static boolean samePixels(java.awt.image.BufferedImage a, java.awt.image.BufferedImage b) {
        for (int y = 0; y < a.getHeight(); y++) for (int x = 0; x < a.getWidth(); x++) if (a.getRGB(x, y) != b.getRGB(x, y)) return false;
        return true;
    }

    /**
     * 1.5.2: a number typed into a field without Enter. What counts as typed but not applied, what is no number, the
     * messages, applying as Enter would and dropping (the keyboard itself is tested in the UI test UiPending).
     */
    static void review152() throws Exception {
        final int CLEAN = resstudio.ui.PendingInput.CLEAN, PENDING = resstudio.ui.PendingInput.PENDING, INVALID = resstudio.ui.PendingInput.INVALID;
        javax.swing.JSpinner px = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(139.00001167600098, 0.0, 100000.0, 1.0));
        px.setEditor(new javax.swing.JSpinner.NumberEditor(px, "0.###"));
        resstudio.ui.PendingInput.watch(px, "像素尺寸", "µm");
        javax.swing.JFormattedTextField t = resstudio.ui.PendingInput.field(px);
        check("像素尺寸框显示 139（实际 139.0000117）：不算没应用", resstudio.ui.PendingInput.state(px) == CLEAN && "139".equals(t.getText()), t.getText());
        t.setText("100");
        check("输入 100（没按回车）：没应用，值仍是 139", resstudio.ui.PendingInput.state(px) == PENDING && ((Number) px.getValue()).doubleValue() > 139, null);
        check("没应用时框里是蓝色、提示“按回车应用，Esc 撤销”", t.getForeground().equals(resstudio.ui.Theme.accent()) && String.valueOf(t.getToolTipText()).contains("按回车应用，Esc 撤销"), t.getToolTipText());
        check("采用：与按回车一样，值变成 100，框里恢复普通颜色", resstudio.ui.PendingInput.commit(px) && ((Number) px.getValue()).doubleValue() == 100
                && resstudio.ui.PendingInput.state(px) == CLEAN && !t.getForeground().equals(resstudio.ui.Theme.accent()), String.valueOf(px.getValue()));
        t.setText("100.0");
        check("输入 100.0：同一个数，不算没应用", resstudio.ui.PendingInput.state(px) == CLEAN, null);
        String[][] bad = {{"12abc", "「12abc」不是有效的数值"}, {"1e5", "「1e5」不是有效的数值"}, {"200000", "「200000」超出范围（0～100000 µm）"},
                {"-1", "「-1」超出范围（0～100000 µm）"}, {"", "不能为空"}, {"1,5", "「1,5」不是有效的数值"}};
        for (String[] b : bad) {
            t.setText(b[0]);
            check("「" + b[0] + "」不能应用：" + b[1], resstudio.ui.PendingInput.state(px) == INVALID && b[1].equals(resstudio.ui.PendingInput.problem(px))
                    && !resstudio.ui.PendingInput.commit(px) && ((Number) px.getValue()).doubleValue() == 100
                    && "error".equals(px.getClientProperty("JComponent.outline")), resstudio.ui.PendingInput.problem(px));
        }
        t.setText("abc");
        check("像素尺寸无效时提示字段、当前输入和恢复方式", ("像素尺寸「abc」不是有效的数值。请修正后再保存项目，或按 Esc 撤销。").equals(resstudio.ui.PendingInput.message(px, "保存项目")),
                resstudio.ui.PendingInput.message(px, "保存项目"));
        resstudio.ui.PendingInput.discard(px);
        check("撤销（Esc）：框里回到 100，不再标红", "100".equals(t.getText()) && resstudio.ui.PendingInput.state(px) == CLEAN && px.getClientProperty("JComponent.outline") == null, t.getText());
        t.setText(" 85 ");
        check("前后的空格不碍事：85", resstudio.ui.PendingInput.commit(px) && ((Number) px.getValue()).doubleValue() == 85 && "85".equals(t.getText()), t.getText());
        t.setText("８０");
        check("全角数字（中文输入法）：80", resstudio.ui.PendingInput.commit(px) && ((Number) px.getValue()).doubleValue() == 80, String.valueOf(px.getValue()));
        t.setText("abc");
        String note = resstudio.ui.PendingInput.settle(px);
        check("切换模式时不能应用的输入：丢掉并说明，框里恢复", "像素尺寸「abc」不是有效的数值，未应用".equals(note) && "80".equals(t.getText()), note);
        t.setText("70");
        check("切换模式时能应用的输入：应用，不说明", resstudio.ui.PendingInput.settle(px) == null && ((Number) px.getValue()).doubleValue() == 70, null);
        // a field of whole numbers (line width 1 … 500 pixels)
        javax.swing.JSpinner w = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(20, 1, 500, 1));
        resstudio.ui.PendingInput.watch(w, "线宽", "像素");
        javax.swing.JFormattedTextField wt = resstudio.ui.PendingInput.field(w);
        wt.setText("2.5");
        check("线宽 2.5：不是整数（Swing 原来会悄悄当成 2）", resstudio.ui.PendingInput.state(w) == INVALID && "「2.5」不是整数".equals(resstudio.ui.PendingInput.problem(w)), resstudio.ui.PendingInput.problem(w));
        wt.setText("1,000");
        check("线宽 1,000：超出范围（1～500 像素）", resstudio.ui.PendingInput.state(w) == INVALID && "「1,000」超出范围（1～500 像素）".equals(resstudio.ui.PendingInput.problem(w)), resstudio.ui.PendingInput.problem(w));
        wt.setText("35");
        check("线宽 35：应用后是整数 35", resstudio.ui.PendingInput.commit(w) && Integer.valueOf(35).equals(w.getValue()), String.valueOf(w.getValue()));
        wt.setText("4294967297");
        check("线宽 4294967297：超出范围（不会绕回成 1）", resstudio.ui.PendingInput.state(w) == INVALID && "「4294967297」超出范围（1～500 像素）".equals(resstudio.ui.PendingInput.problem(w)), resstudio.ui.PendingInput.problem(w));
        javax.swing.JSpinner off = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 1));
        resstudio.ui.PendingInput.watch(off, "文件头偏移", "字节");
        resstudio.ui.PendingInput.field(off).setText("4294967296");
        check("文件头偏移 4294967296：超出范围（不会当成 0、算作没改）", resstudio.ui.PendingInput.state(off) == INVALID, resstudio.ui.PendingInput.problem(off));
        // the threshold (1 … 90 %, one decimal shown)
        javax.swing.JSpinner thr = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(10.0, 1.0, 90.0, 1.0));
        thr.setEditor(new javax.swing.JSpinner.NumberEditor(thr, "0.#"));
        resstudio.ui.PendingInput.watch(thr, "判定阈值", "%");
        resstudio.ui.PendingInput.field(thr).setText("95");
        check("判定阈值 95：提示范围、导出和撤销方式", "判定阈值「95」超出范围（1～90 %）。请修正后再导出，或按 Esc 撤销。".equals(resstudio.ui.PendingInput.message(thr, "导出")),
                resstudio.ui.PendingInput.message(thr, "导出"));
        resstudio.ui.PendingInput.field(thr).setText("12.5");
        check("判定阈值 12.5：可以应用", resstudio.ui.PendingInput.state(thr) == PENDING && resstudio.ui.PendingInput.commit(thr) && ((Number) thr.getValue()).doubleValue() == 12.5, null);
        String[][] cjk = {{"\uFF11\uFF15\uFF0E\uFF15", "15.5"}, {"16\u30025", "16.5"}, {"17\u3000", "17"}, {"\uFF0D0", null}};
        for (String[] c : cjk) {
            resstudio.ui.PendingInput.field(thr).setText(c[0]);
            if (c[1] == null) check("判定阈值 －0（全角负号）：超出范围（1～90 %）", resstudio.ui.PendingInput.state(thr) == INVALID && resstudio.ui.PendingInput.problem(thr).contains("超出范围（1～90 %）"), resstudio.ui.PendingInput.problem(thr));
            else check("中文输入法的「" + c[0] + "」按 " + c[1] + " 应用", resstudio.ui.PendingInput.commit(thr) && ((Number) thr.getValue()).doubleValue() == Double.parseDouble(c[1]), String.valueOf(thr.getValue()));
        }
        t.setText("-0");
        check("像素尺寸 -0：就是 0（不提示超出范围）", resstudio.ui.PendingInput.commit(px) && ((Number) px.getValue()).doubleValue() == 0, resstudio.ui.PendingInput.problem(px));
        t.setText("NaN");
        check("像素尺寸 NaN：不是有效的数值", resstudio.ui.PendingInput.state(px) == INVALID && "「NaN」不是有效的数值".equals(resstudio.ui.PendingInput.problem(px)), resstudio.ui.PendingInput.problem(px));
        resstudio.ui.PendingInput.discard(px);
        // a field that applies while typing (the calibration's known length): only text that is no number is left over
        javax.swing.JSpinner mm = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(10.0, 0.001, 100000.0, 1.0));
        mm.setEditor(new javax.swing.JSpinner.NumberEditor(mm, "0.###"));
        ((javax.swing.text.DefaultFormatter) resstudio.ui.PendingInput.field(mm).getFormatter()).setCommitsOnValidEdit(true);
        resstudio.ui.PendingInput.watch(mm, "实际长度", "mm");
        check("边输入边应用的框：换成严格解析后仍边输入边应用", ((javax.swing.text.DefaultFormatter) resstudio.ui.PendingInput.field(mm).getFormatter()).getCommitsOnValidEdit(), null);
        resstudio.ui.PendingInput.field(mm).setText("0");
        check("实际长度 0：超出范围（0.001～100000 mm）", resstudio.ui.PendingInput.state(mm) == INVALID && "「0」超出范围（0.001～100000 mm）".equals(resstudio.ui.PendingInput.problem(mm)), resstudio.ui.PendingInput.problem(mm));
    }

    static void review151(File tmp) throws Exception {
        // a character the caption font lacks is drawn by the fallback font, not as an empty box
        java.awt.Font lacking = null;
        for (String fam : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) {
            java.awt.Font x = new java.awt.Font(fam, java.awt.Font.PLAIN, 24);
            if (!x.canDisplay(0x2713) && x.canDisplay('a') && !fam.startsWith("Dialog") && !fam.equals("Serif") && !fam.equals("SansSerif") && !fam.equals("Monospaced")) { lacking = x; break; }
        }
        if (lacking == null) check("（本机没有缺 ✓ 字形的字体，跳过图上文字检查）", true, null);
        else {
            final java.awt.Font lf = lacking, dialog = new java.awt.Font(java.awt.Font.DIALOG, java.awt.Font.PLAIN, 24);
            java.awt.image.BufferedImage viaFallback = drawn(g -> resstudio.ui.ChartPanel.drawText(g, "✓", lf, 5, 30));
            java.awt.image.BufferedImage dialogItself = drawn(g -> { g.setFont(dialog); g.drawString("✓", 5, 30); });
            java.awt.image.BufferedImage box = drawn(g -> { g.setFont(lf); g.drawString("✓", 5, 30); });
            check("图上文字：字体里没有的字符（✓）改用后备字体画出，不是空方框（" + lf.getFamily() + "）",
                    samePixels(viaFallback, dialogItself) && !samePixels(viaFallback, box), null);
            java.text.AttributedCharacterIterator it = resstudio.ui.ChartPanel.withFallback("a✓b", lf).getIterator();
            it.setIndex(0);
            Object f0 = it.getAttribute(java.awt.font.TextAttribute.FONT);
            it.setIndex(1);
            Object f1 = it.getAttribute(java.awt.font.TextAttribute.FONT);
            check("只有缺字形的字符换字体，其余仍用原字体", lf.equals(f0) && f1 instanceof java.awt.Font && ((java.awt.Font) f1).getFamily().startsWith("Dialog"), f0 + " / " + f1);
        }

        // palette images: the automatic choice of the colour handling is named in the quality status
        byte[] rr = new byte[256], gg = new byte[256], bb = new byte[256];
        for (int i = 0; i < 256; i++) { rr[i] = (byte) Math.round(i * i / 255.0); }
        ByteProcessor pal = new ByteProcessor(64, 32);
        for (int y = 0; y < 32; y++) for (int x = 0; x < 64; x++) pal.set(x, y, x < 32 ? 50 : 200);
        pal.setColorModel(new IndexColorModel(8, 256, rr, gg, bb));
        LoadedImage auto = new LoadedImage(new ImagePlus("smooth.gif", pal), null);
        LoadedImage manual = auto.withColorMode(auto.colorMode);
        check("平滑调色板自动判断：标为假设（按颜色序号）", "调色板按颜色序号（自动判断）".equals(auto.colorAssumption()) && auto.colorAssumptionNote() != null
                && auto.colorAssumptionNote().contains("「颜色」"), auto.colorAssumption());
        LoadedImage chosen = new LoadedImage(new ImagePlus("smooth.gif", pal.duplicate()), null, 0);
        check("用户手动选择的颜色处理：不是假设", chosen.colorAssumption() == null && chosen.colorAssumptionNote() == null, chosen.colorAssumption());
        LoadedImage gray8 = new LoadedImage(new ImagePlus("g", new ByteProcessor(8, 8)), null);
        check("普通灰度图：没有颜色假设", gray8.colorAssumption() == null, null);
        byte[] gm = new byte[256];
        for (int i = 0; i < 256; i++) gm[i] = (byte) Math.round(255 * Math.pow(i / 255.0, 0.5));   // a gamma table: gray, not the straight ramp
        ByteProcessor gp = new ByteProcessor(16, 8);
        gp.setColorModel(new IndexColorModel(8, 256, gm, gm, gm));
        LoadedImage glut = new LoadedImage(new ImagePlus("gamma.tif", gp), null);
        check("非线性的灰度查找表：假设的说法不提“伪彩色”", "灰度查找表按原始数值（自动判断）".equals(glut.colorAssumption()) && glut.colorAssumptionNote().contains("灰度查找表只改变显示")
                && !glut.colorAssumptionNote().contains("伪彩色"), glut.colorAssumptionNote());
        Provenance pv = new Provenance("Resolution Studio 1.5.1", "smooth.gif", null, auto.colorNote, null, 0.05, 1, "从文件读取", false, auto.colorAssumption());
        MTFResult er = SlantedEdgeMTF.analyze(AlgoTest.edge(120, 200, 3, 0.8, 200, 3000, 0, false, 42), 120, 200, new MTFSettings(), 0);
        er.prov = pv;
        check("刃边质量状态写出颜色假设", Exporter.edgeStatus(er).contains("调色板按颜色序号（自动判断）") && Exporter.edgeCaution(er), Exporter.edgeStatus(er));
        java.util.Map<String, Object> pm = resstudio.io.ProjectIO.provenance(pv);
        check("项目里保存、读回颜色假设", "调色板按颜色序号（自动判断）".equals(resstudio.io.ProjectIO.provenance(pm).colorAssumption)
                && resstudio.io.ProjectIO.provenance(resstudio.io.ProjectIO.provenance(new Provenance("v", "x", null, null, null, 0, 1, "手动输入", false))).colorAssumption == null, null);
        double[] keep = CardGen.FREQS;
        try {
            CardGen.FREQS = new double[]{1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10};
            CardGen c = CardGen.make(900, 240, 0.05, 2.0, 0, 0, 11);
            LinePairAnalyzer.Result lr = card(c, 40.5, 860.5, 20, CardGen.FREQS);
            lr.prov = pv;
            check("线对质量状态写出颜色假设", Exporter.lpStatus(lr).contains("调色板按颜色序号（自动判断）"), Exporter.lpStatus(lr));

            // the ±7 % of single values names where it comes from
            String t1 = lr.limitText("lp/mm");
            CardGen c2 = CardGen.make(900, 240, 0.05, 1.6, 0, 0, 11);
            String t2 = card(c2, 40.5, 860.5, 20, CardGen.FREQS).limitText("lp/mm");
            check("插值说明写明 ±7% 的来源和适用范围", lr.limitType == LinePairAnalyzer.LIMIT_BETWEEN && t1.contains("高斯模糊、3 线组卡的模拟") && t1.contains("实测误差需单独评估"), t1);
            check("估计值说明同样写明", t2.contains("≈") && t2.contains("高斯模糊、3 线组卡的模拟") && t2.contains("实测误差需单独评估"), t2);
        } finally { CardGen.FREQS = keep; }
    }

    // ------------------------------------------------------------------ 07 exports

    static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    /** fields of one CSV line (quotes as written by the exporter) */
    static List<String> fields(String line) {
        List<String> out = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) {
                if (ch == '"') { if (i + 1 < line.length() && line.charAt(i + 1) == '"') { sb.append('"'); i++; } else q = false; }
                else sb.append(ch);
            } else if (ch == '"') q = true;
            else if (ch == ',') { out.add(sb.toString()); sb.setLength(0); }
            else sb.append(ch);
        }
        out.add(sb.toString());
        return out;
    }

    static void audit07(File tmp) throws Exception {
        // the review's case: a 0° edge has the warning "亚像素采样严重不足"; it must reach the CSV and the summary
        float[] d = AlgoTest.edge(200, 300, 0, 0.8, 200, 3000, 0, false, 7);
        MTFResult r = SlantedEdgeMTF.analyze(d, 200, 300, new MTFSettings(), 0);
        r.pixelSizeMm = 0.139;
        r.prov = new Provenance("Resolution Studio 9.9", "edge.tif", "第 2/5 帧", null, "有符号 16 位数据：…", 0.139, 1, "沿用上一张图像「a.tif」，未确认", true);
        r.warnings.add("像素尺寸 139 µm 沿用自上一张图像「a.tif」，还没有确认");
        check("0° 刃边带采样警告", r.warnings.get(0).contains("亚像素采样严重不足"), null);
        File csv = new File(tmp, "mtf.csv");
        Exporter.mtfCsv(csv, r, new MTFSettings(), "edge.tif", new Rectangle(1, 2, 200, 300));
        String t = read(csv);
        for (String w : r.warnings) check("MTF CSV 含警告：" + w.substring(0, Math.min(14, w.length())) + "…", t.contains(w), null);
        check("MTF CSV 含版本", t.contains("Resolution Studio 9.9"), null);
        check("MTF CSV 含帧", t.contains("# 帧,第 2/5 帧"), null);
        check("MTF CSV 含像素尺寸来源", t.contains("沿用上一张图像「a.tif」，未确认"), null);
        check("MTF CSV 含数值换算", t.contains("# 数值换算"), null);
        boolean rowsOk = true;
        for (String line : t.split("\r?\n")) if (!line.startsWith("#") && !line.isEmpty() && !line.startsWith("﻿#") && fields(line).size() != 3) rowsOk = false;
        check("MTF CSV 数据行都是 3 列", rowsOk, null);
        for (String line : t.split("\r?\n")) if (line.startsWith("# 警告")) check("警告行用引号保护逗号（2 个字段）", fields(line).size() == 2, line);
        String sum = Exporter.summary(r, "edge.tif");
        check("复制摘要含采样警告", sum.contains("亚像素采样严重不足"), null);
        check("复制摘要含像素尺寸来源", sum.contains("未确认"), null);
        check("图表注记含警告", Exporter.caption(r, "edge.tif").toString().contains("亚像素采样严重不足"), null);
        // saved measurements keep their own pixel size and origin
        Measurement m = new Measurement("#1", r, "edge.tif", new Rectangle(0, 0, 10, 10), new MTFSettings(), java.awt.Color.RED);
        r.pixelSizeMm = 0.05;
        near("对比记录保存时的像素尺寸不随设置改变", m.pixelMm, 0.139, 0);
        File cmp = new File(tmp, "compare.csv");
        r.pixelSizeMm = 0.139;
        List<Measurement> list = new ArrayList<Measurement>();
        list.add(m);
        Exporter.compareCsv(cmp, list);
        String tc = read(cmp);
        check("对比 CSV 含像素尺寸来源和警告", tc.contains("# 像素尺寸来源") && tc.contains("亚像素采样严重不足"), null);
        // 1.4 review D: a curve of an exported comparison chart keeps its own origin and warnings (no current result needed)
        List<String> cc = Exporter.curveCaption("#1 水平向 · edge", r, "edge.tif", false);
        String ccs = String.join("\n", cc);
        check("对比图注记：每条曲线带图例名称", cc.get(0).startsWith("【#1 水平向 · edge】"), cc.get(0));
        check("对比图注记：像素尺寸未确认", ccs.contains("沿用上一张图像「a.tif」，未确认"), null);
        check("对比图注记：全部警告", ccs.contains("亚像素采样严重不足") && ccs.contains("还没有确认"), null);
        check("质量状态：未确认与采样不足", Exporter.edgeStatus(r).contains("像素尺寸未确认") && Exporter.edgeStatus(r).contains("亚像素采样严重不足"), Exporter.edgeStatus(r));
        check("对比 CSV 含质量状态行", tc.contains("# 质量状态,") && tc.contains("像素尺寸未确认"), null);
        check("单次 CSV 含质量状态行", t.contains("# 质量状态,"), null);
        float[] good = AlgoTest.edge(360, 420, 3, 0.8, 200, 3000, 0, false, 42);
        MTFResult rg = SlantedEdgeMTF.analyze(good, 360, 420, new MTFSettings(), 0);
        check("正常的刃边：状态为直接测量", "直接测量".equals(Exporter.edgeStatus(rg)) && !Exporter.edgeCaution(rg), Exporter.edgeStatus(rg));
        check("没有自己像素尺寸的曲线：注记写明按当前像素尺寸换算",
                String.join("", Exporter.curveCaption("x", rg, "e.tif", true)).contains("按当前像素尺寸换算"), null);

        // line pairs: the limit type and its assumption go into the CSV and the summary
        CardGen c = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 11);
        double endGap = (c.truth.get(2)[1] + 0.8) / c.pixelMm;
        LinePairAnalyzer.Result lr = card(c, 40.5, endGap, 40, CardGen.FREQS);
        lr.prov = new Provenance("Resolution Studio 9.9", "card.tif", null, null, null, 0.05, 1, "从文件读取", false);
        File g = new File(tmp, "groups.csv");
        Exporter.groupsCsv(g, lr, 0.05, "card.tif", "CTF ≥ 10%");
        String tg = read(g);
        check("线对 CSV：极限写成下限", tg.contains("# 极限分辨率 (lp/mm),≥2.000"), null);
        check("线对 CSV：写明得出方式", tg.contains("# 极限分辨率的得出方式,下限：剖面上没有看到完整的下一组"), null);
        check("线对 CSV：写明参照组", tg.contains("# CTF 参照组,1.00 lp/mm（自动"), null);
        String header = null;
        boolean ok = true;
        for (String line : tg.split("\r?\n")) {
            if (line.startsWith("序号")) header = line;
            else if (header != null && !line.isEmpty() && fields(line).size() != fields(header).size()) ok = false;
        }
        check("线对 CSV：每行列数与表头一致", header != null && ok, null);
        String ls = Exporter.lpSummary(lr, 0.05, "card.tif", "CTF ≥ 10%");
        check("线对摘要：下限及原因", ls.contains("≥ 2.00 lp/mm") && ls.contains("没有看到完整的下一组"), null);
        CardGen c2 = CardGen.make(900, 420, 0.05, 1.6, 1.0, 0, 11);
        LinePairAnalyzer.Result le = card(c2, 40.5, 860.5, 20, CardGen.FREQS);
        File g2 = new File(tmp, "groups2.csv");
        Exporter.groupsCsv(g2, le, 0.05, "card.tif", "CTF ≥ 10%");
        String tg2 = read(g2);
        check("线对 CSV：估计值带 ≈ 和假设", tg2.contains("# 极限分辨率 (lp/mm),≈") && tg2.contains("# 假设,"), null);
        check("线对图表注记含得出方式", Exporter.lpCaption(le, 0.05, "card.tif", "CTF ≥ 10%").toString().contains("估计"), null);
    }

    // ------------------------------------------------------------------ project files

    static boolean sameArray(double[] a, double[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (!(a[i] == b[i] || Double.isNaN(a[i]) && Double.isNaN(b[i]))) return false;
        return true;
    }

    static void projectFiles(File tmp) throws Exception {
        // JSON: text with quotes, line breaks and Chinese; NaN; nested lists
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("text", "a \"b\"\n中文\\");
        m.put("nan", Double.NaN);
        m.put("arr", new double[]{0.1, 1e-7, -3.25, Double.NaN, 1234567.875});
        java.util.List<Object> l = new ArrayList<Object>();
        l.add(1); l.add("x"); l.add(null); l.add(true);
        m.put("list", l);
        java.util.Map<String, Object> back = resstudio.io.Json.obj(resstudio.io.Json.parse(resstudio.io.Json.write(m)));
        check("JSON：文字原样读回", "a \"b\"\n中文\\".equals(resstudio.io.Json.str(back, "text")), resstudio.io.Json.str(back, "text"));
        check("JSON：NaN 读回为 NaN", Double.isNaN(resstudio.io.Json.num(back, "nan")), null);
        check("JSON：数组逐位相同", sameArray((double[]) m.get("arr"), resstudio.io.Json.nums(back, "arr")), null);
        check("JSON：列表", resstudio.io.Json.list(back, "list").size() == 4 && resstudio.io.Json.list(back, "list").get(2) == null, null);
        String bad = null;
        try { resstudio.io.Json.parse("{\"a\": [1, 2}"); } catch (IOException ex) { bad = ex.getMessage(); }
        check("JSON：格式错误时给出说明", bad != null && bad.contains("项目文件格式不对"), bad);

        // a complete slanted-edge result survives the round trip, curves bit for bit
        float[] d = AlgoTest.edge(360, 420, 3, 0.8, 200, 3000, 0, false, 42);
        MTFResult r = SlantedEdgeMTF.analyze(d, 360, 420, new MTFSettings(), 0);
        r.pixelSizeMm = 0.139;
        r.prov = new Provenance("Resolution Studio 1.5", "edge.tif", "第 2/3 帧", null, null, 0.139, 1, "沿用上一张图像「a.tif」，未确认", true);
        r.warnings.add("像素尺寸 139 µm 沿用自上一张图像「a.tif」，还没有确认");
        Measurement ms = new Measurement("#1 水平向 · edge", r, "edge.tif", new Rectangle(10, 20, 160, 260), new MTFSettings(), new java.awt.Color(0x12AB34));
        ms.visible = false;
        java.util.Map<String, Object> mm = resstudio.io.Json.obj(resstudio.io.Json.parse(resstudio.io.Json.write(resstudio.io.ProjectIO.measurement(ms))));
        Measurement m2 = resstudio.io.ProjectIO.measurement(mm, java.awt.Color.RED);
        check("对比记录：曲线逐位相同", sameArray(r.freq, m2.result.freq) && sameArray(r.mtf, m2.result.mtf) && sameArray(r.esf, m2.result.esf) && sameArray(r.lsf, m2.result.lsf), null);
        check("对比记录：MTF20 / MTF10 / 倾角相同", r.mtf20 == m2.result.mtf20 && r.mtf10 == m2.result.mtf10 && r.angleDeg == m2.result.angleDeg, null);
        check("对比记录：名称、颜色、显示、时间、选区", "#1 水平向 · edge".equals(m2.name) && m2.color.getRGB() == ms.color.getRGB() && !m2.visible && m2.time == ms.time
                && m2.roi.equals(ms.roi), m2.name);
        check("对比记录：像素尺寸、来源和“未确认”", m2.pixelMm == 0.139 && m2.result.prov.pixelUnconfirmed && m2.result.prov.pixelSource.contains("未确认"), null);
        check("对比记录：警告与质量状态", m2.result.warnings.equals(r.warnings) && Exporter.edgeStatus(m2.result).equals(Exporter.edgeStatus(r)), Exporter.edgeStatus(m2.result));

        // project file: written whole, read back, checked
        java.util.Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        root.put("format", resstudio.io.ProjectIO.FORMAT);
        root.put("version", resstudio.io.ProjectIO.VERSION);
        java.util.Map<String, Object> edgeState = new java.util.LinkedHashMap<String, Object>();
        java.util.List<Object> saved = new ArrayList<Object>();
        saved.add(resstudio.io.ProjectIO.measurement(ms));
        edgeState.put("saved", saved);
        root.put("edge", edgeState);
        File sub = new File(tmp, "proj");
        sub.mkdirs();
        File image = new File(tmp, "proj/images/edge.tif");
        image.getParentFile().mkdirs();
        Files.write(image.toPath(), "abc".getBytes(StandardCharsets.UTF_8));
        File pf = new File(sub, "分析.rsproj");
        root.put("image", resstudio.io.ProjectIO.imageRef(image, pf, resstudio.io.ProjectIO.sha256(image), null));
        resstudio.io.ProjectIO.write(pf, root);
        java.util.Map<String, Object> rr = resstudio.io.ProjectIO.read(pf);
        check("项目文件：读回对比记录", resstudio.io.Json.list(resstudio.io.Json.obj(rr, "edge"), "saved").size() == 1, null);
        java.util.Map<String, Object> im = resstudio.io.Json.obj(rr, "image");
        check("项目文件：图像的 SHA-256（abc）", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad".equals(resstudio.io.Json.str(im, "sha256")), resstudio.io.Json.str(im, "sha256"));
        check("项目文件：相对路径", "images/edge.tif".equals(resstudio.io.Json.str(im, "relative")), resstudio.io.Json.str(im, "relative"));
        // moved together with its image: found next to the project first
        File moved = new File(tmp, "moved");
        new File(moved, "images").mkdirs();
        Files.copy(image.toPath(), new File(moved, "images/edge.tif").toPath());
        java.util.List<File> cand = resstudio.io.ProjectIO.imageCandidates(im, new File(moved, "分析.rsproj"));
        check("项目和图像一起搬走：先按相对路径找", cand.get(0).equals(new File(moved, "images/edge.tif").getAbsoluteFile()) && cand.get(0).isFile(), cand.toString());
        check("其次是原来的绝对路径", cand.size() == 2 && cand.get(1).getAbsolutePath().equals(image.getAbsolutePath()), null);
        // the raw layout is kept
        ImageOpener.RawLayout lay = new ImageOpener.RawLayout(640, 480, 1, false, 1024, 3);
        ImageOpener.RawLayout lay2 = resstudio.io.ProjectIO.rawLayout(resstudio.io.Json.obj(resstudio.io.Json.parse(resstudio.io.Json.write(resstudio.io.ProjectIO.imageRef(image, pf, "x", lay)))));
        check("RAW 格式参数保存在项目里", lay2 != null && lay2.width == 640 && lay2.height == 480 && lay2.typeIndex == 1 && !lay2.littleEndian && lay2.offset == 1024 && lay2.frames == 3, null);
        // not a project / a newer format
        File other = new File(tmp, "other.rsproj");
        Files.write(other.toPath(), "{\"format\": \"something\"}".getBytes(StandardCharsets.UTF_8));
        String e1 = null, e2 = null;
        try { resstudio.io.ProjectIO.read(other); } catch (IOException ex) { e1 = ex.getMessage(); }
        Files.write(other.toPath(), ("{\"format\": \"" + resstudio.io.ProjectIO.FORMAT + "\", \"version\": 99}").getBytes(StandardCharsets.UTF_8));
        try { resstudio.io.ProjectIO.read(other); } catch (IOException ex) { e2 = ex.getMessage(); }
        check("不是项目文件：拒绝并说明", e1 != null && e1.contains("不是"), e1);
        check("更新版本的项目：拒绝并说明", e2 != null && e2.contains("更新版本"), e2);
        // a failed write leaves the previous project untouched
        long before = pf.length();
        java.util.Map<String, Object> broken = new java.util.LinkedHashMap<String, Object>(root);
        broken.put("bad", new Object() { public String toString() { throw new IllegalStateException("x"); } });
        try { resstudio.io.ProjectIO.write(pf, broken); } catch (RuntimeException ignored) { }
        check("写入失败时原来的项目文件不受影响", pf.length() == before && resstudio.io.ProjectIO.read(pf) != null, null);
        File[] leftovers = sub.listFiles((dir, name) -> name.endsWith(".tmp"));
        check("写入失败不留下临时文件", leftovers != null && leftovers.length == 0, leftovers == null ? null : java.util.Arrays.toString(leftovers));
    }

    // ------------------------------------------------------------------ samples

    static void samples(String dir) {
        File edge = new File(dir, "示例_模拟钨刃边_139um.tif");
        if (!edge.exists()) { check("示例刃边图像存在", false, edge.getPath()); return; }
        LoadedImage li = ImageOpener.open(edge);
        near("示例刃边：文件里的像素尺寸", li.calibratedPixelSizeMm(), 0.139, 1e-6);
        Rectangle roi = new Rectangle(350, 120, 160, 260);
        MTFResult r = SlantedEdgeMTF.analyze(li.region(roi), roi.width, roi.height, new MTFSettings(), li.saturationLevel());
        rel("示例刃边 MTF20", r.mtf20, MtfLevelsTest.level(1.1, 3.2, 0.2), 0.015);
        rel("示例刃边 MTF10", r.mtf10, MtfLevelsTest.level(1.1, 3.2, 0.1), 0.015);
        check("示例刃边没有警告", r.warnings.isEmpty(), r.warnings.toString());
    }
}
