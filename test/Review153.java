import ij.ImagePlus;
import ij.io.FileSaver;
import ij.process.ByteProcessor;
import ij.process.ShortProcessor;
import resstudio.core.*;
import resstudio.io.Exporter;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;

import java.awt.Rectangle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static resstudio.io.Json.*;

/**
 * 1.5.3 (part of {@link Regression}): the card's nominal values read by the rules of the other number fields, and
 * the image file of every comparison record kept in a project and checked when it is opened. The keyboard and the
 * window are tested in the UI test Ui153.
 */
final class Review153 {
    private Review153() {}

    static void check(String n, boolean ok, String detail) { Regression.check(n, ok, detail); }

    static final String SPEC_HALF = "1,1.5,2,2.5,3,3.5,4,5,6,7,8,9,10";
    /** the same list as a Chinese input method gives it: full-width digits, points and commas */
    static final String SPEC_FULL = "\uFF11\uFF0C\uFF11\uFF0E\uFF15\uFF0C\uFF12\uFF0C\uFF12\uFF0E\uFF15\uFF0C\uFF13\uFF0C\uFF13\uFF0E\uFF15\uFF0C\uFF14\uFF0C"
            + "\uFF15\uFF0C\uFF16\uFF0C\uFF17\uFF0C\uFF18\uFF0C\uFF19\uFF0C\uFF11\uFF10";

    /** the audit's line on the sample card (width 35, CTF ≥ 10 %, medium sensitivity) with these card values */
    static LinePairAnalyzer.Result sampleCard(File card, double[] spec, double px) throws Exception {
        LoadedImage li = ImageOpener.open(card);
        Profile p = Profile.line(li, 53.5, 286.5, 729.5, 286.5, 35);
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p, 4.5);
        if (px > 0) LinePairAnalyzer.assignNominal(r, spec, px);
        LinePairAnalyzer.evaluate(r, px, true, 0.10);
        r.spec = spec.clone();
        return r;
    }

    static void spec(String samples) throws Exception {
        double[] thirteen = {1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10};
        LinePairAnalyzer.Spec s = LinePairAnalyzer.readSpec(SPEC_HALF);
        check("半角 13 个值：全部采用", s.ok() && Arrays.equals(s.values, thirteen), Arrays.toString(s.values));
        s = LinePairAnalyzer.readSpec(SPEC_FULL);
        check("同一列表的全角数字和全角逗号：同样是 13 个值（1.5.2 一个也读不出）", s.ok() && Arrays.equals(s.values, thirteen)
                && LinePairAnalyzer.parseSpec152(SPEC_FULL).length == 0, Arrays.toString(s.values));
        s = LinePairAnalyzer.readSpec("1,1.5,2abc,2.5");
        check("1,1.5,2abc,2.5：指出「2abc」不是有效的数值，位置是第 7～10 个字符", !s.ok() && s.problems.size() == 1 && "「2abc」不是有效的数值".equals(s.problems.get(0))
                && s.problemSpans.get(0)[0] == 6 && s.problemSpans.get(0)[1] == 10, s.problems + " " + s.problemText());
        s = LinePairAnalyzer.readSpec("1,1.5,Infinity,1e309,2.5");
        check("Infinity、1e309：都不是数值（1.5.2 当成两个 ∞）", !s.ok() && s.problems.size() == 2 && Arrays.equals(s.values, new double[]{1, 1.5, 2.5})
                && "有 2 项不能识别：「Infinity」不是有效的数值；「1e309」不是有效的数值".equals(s.problemText())
                && Double.isInfinite(LinePairAnalyzer.parseSpec152("1,1.5,Infinity,1e309,2.5")[4]), s.problemText());
        s = LinePairAnalyzer.readSpec("1,1.5,0,-2,NaN,2.5");
        check("0、-2、NaN：分别说明不是正数 / 不是有效的数值", !s.ok() && s.problems.equals(Arrays.asList("「0」不是正数", "「-2」不是正数", "「NaN」不是有效的数值")), s.problems.toString());
        s = LinePairAnalyzer.readSpec("1\u30011.5\uFF0C2\uFF1B2.5 3\t3.5\u30004");
        check("顿号、全角逗号、全角分号、制表符、全角空格都能分隔", s.ok() && s.values.length == 7 && s.values[6] == 4, Arrays.toString(s.values));
        s = LinePairAnalyzer.readSpec("2.5f 3d 0x1p2 1e1");
        check("2.5f、3d、0x1p2、1e1 不算数值（与别的输入框一致；1.5.2 当成 2.5、3、4、10）", !s.ok() && s.problems.size() == 4 && s.values.length == 0
                && LinePairAnalyzer.parseSpec152("2.5f 3d 0x1p2 1e1").length == 4, s.problemText());
        s = LinePairAnalyzer.readSpec("1\u30025\uFF0C2");
        check("中文句号当小数点：1.5（1.5.2 丢掉这一项）", s.ok() && Arrays.equals(s.values, new double[]{1.5, 2}), Arrays.toString(s.values));
        check("空的、只有空格的：没有标称值，不算错", LinePairAnalyzer.readSpec("").ok() && LinePairAnalyzer.readSpec("   ").ok()
                && LinePairAnalyzer.readSpec("  ").values.length == 0 && LinePairAnalyzer.readSpec(null).ok(), null);
        StringBuilder big = new StringBuilder("1");
        for (int i = 0; i < 400; i++) big.append('0');
        s = LinePairAnalyzer.readSpec(big + ", 2");
        check("400 位的数：太大；提示里只引前 20 个字符", !s.ok() && s.problems.get(0).endsWith("太大") && s.problems.get(0).contains("…") && s.problems.get(0).length() < 40, s.problems.get(0));
        check("重复的值按输入保留", Arrays.equals(LinePairAnalyzer.readSpec("1,1,2").values, new double[]{1, 1, 2}), null);
        check("单个数值同样的规则：２．５ = 2.5；1e5、0、-1、Infinity 不是正数", Numbers.positive("\uFF12\uFF0E\uFF15") == 2.5 && Double.isNaN(Numbers.positive("1e5"))
                && Double.isNaN(Numbers.positive("0")) && Double.isNaN(Numbers.positive("-1")) && Double.isNaN(Numbers.positive("Infinity")) && Numbers.positive(" 3 ") == 3, null);
        check("逐字符转换，长度不变（错误项的位置对得上原文）", Numbers.fold("\uFF12\u3000\uFF0E5\u3002").equals("2 .5.") && Numbers.fold("abc").length() == 3, Numbers.fold("\uFF12\u3000\uFF0E5\u3002"));

        // the exports name the values that were used
        CardGen c = CardGen.make(900, 420, 0.05, 1.0, 1.0, 0, 11);
        double ymid = Math.floor((c.barY0mm + c.barY1mm) / 2 / c.pixelMm) + 0.5;
        LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(Profile.line(LpTest.src(c), 40.5, ymid, 860.5, ymid, 40), 4.5);
        LinePairAnalyzer.evaluate(r, c.pixelMm, true, 0.10);
        r.spec = new double[]{1, 1.5, 2};
        File tmp = Files.createTempDirectory("rs153").toFile();
        File csv = new File(tmp, "groups.csv");
        Exporter.groupsCsv(csv, r, c.pixelMm, "card.tif", "CTF ≥ 10%");
        String txt = new String(Files.readAllBytes(csv.toPath()), StandardCharsets.UTF_8);
        check("分组 CSV 写明实际采用的标称值", txt.contains("# 卡上标称值 (lp/mm，实际采用),\"1, 1.5, 2\""), null);
        check("摘要写明实际采用的标称值", Exporter.lpSummary(r, c.pixelMm, "card.tif", "CTF ≥ 10%").contains("卡上标称值（实际采用）：1, 1.5, 2 lp/mm，共 3 个"), null);
        check("图表说明写明实际采用的标称值", Exporter.lpCaption(r, c.pixelMm, "card.tif", "CTF ≥ 10%").contains("卡上标称值（实际采用）：1, 1.5, 2 lp/mm"), null);
        r.spec = new double[0];
        Exporter.profileCsv(csv, r, c.pixelMm, "card.tif");
        txt = new String(Files.readAllBytes(csv.toPath()), StandardCharsets.UTF_8);
        check("没填标称值：CSV 和摘要写“未填”", txt.contains("# 卡上标称值 (lp/mm，实际采用),未填") && Exporter.lpSummary(r, c.pixelMm, "card.tif", "CTF ≥ 10%").contains("卡上标称值（实际采用）：未填"), null);

        if (samples == null) return;
        // the audit's reproduction: the same image, line, width and threshold; the half- and the full-width list
        File card = new File(samples, "示例_模拟线对卡_50um.tif");
        LinePairAnalyzer.Result half = sampleCard(card, LinePairAnalyzer.parseSpec(SPEC_HALF), 0.05);
        LinePairAnalyzer.Result full = sampleCard(card, LinePairAnalyzer.parseSpec(SPEC_FULL), 0.05);
        check("示例卡：半角列表 ≈ 6.01（按下一组 7 lp/mm 估计）", half.limitType == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT && "≈ 6.01".equals(half.limitDisplay()), half.limitDisplay());
        check("示例卡：全角列表现在结果相同（1.5.2 读不出列表，退回 ≥ 6.00）", full.limitType == half.limitType && full.limitDisplay().equals(half.limitDisplay())
                && sampleCard(card, LinePairAnalyzer.parseSpec152(SPEC_FULL), 0.05).limitType == LinePairAnalyzer.LIMIT_LOWER, full.limitDisplay());
        LinePairAnalyzer.Result old7 = sampleCard(card, LinePairAnalyzer.parseSpec152("1,1.5,2,2.5,3,3.5,4,5,6,7abc,8,9,10"), 0.05);
        check("示例卡：1.5.2 悄悄跳过「7abc」，把 8 当成下一组（下限：接近奈奎斯特）——所以残缺的列表不再采用", old7.limitType == LinePairAnalyzer.LIMIT_LOWER_NYQUIST
                && old7.nextNominal == 8 && !LinePairAnalyzer.readSpec("1,1.5,2,2.5,3,3.5,4,5,6,7abc,8,9,10").ok(), old7.limitText("lp/mm"));
        LinePairAnalyzer.Result inf = sampleCard(card, LinePairAnalyzer.parseSpec152("1,1.5,2,2.5,3,3.5,4,5,6,Infinity"), 0.05);
        check("示例卡：1.5.2 里 Infinity 会成为“下一组（Infinity lp/mm）”；现在不算数值", inf.limitText("lp/mm").contains("Infinity")
                && !LinePairAnalyzer.readSpec("1,1.5,2,2.5,3,3.5,4,5,6,Infinity").ok(), inf.limitText("lp/mm"));
        LinePairAnalyzer.Result unknown = sampleCard(card, new double[0], 0);
        Regression.rel("像素尺寸未知：全角列表也能反推出 50 µm（1.5.2 读不出列表、推不出）", LinePairAnalyzer.estimatePixelMm(unknown, LinePairAnalyzer.parseSpec(SPEC_FULL)), 0.05, 0.002);
    }

    static Map<String, Object> copy(Map<String, Object> m) throws Exception { return obj(parse(write(m))); }

    static int state(List<Object[]> l, int i) { return (Integer) l.get(i)[0]; }

    static void sources(File tmp) throws Exception {
        File dir = new File(tmp, "sources");
        dir.mkdirs();
        ShortProcessor sp = new ShortProcessor(64, 48);
        for (int i = 0; i < 64 * 48; i++) sp.set(i, 1000 + (i % 64 < 30 ? 0 : 2000));
        File a = new File(dir, "a.tif");
        new FileSaver(new ImagePlus("a", sp)).saveAsTiff(a.getPath());
        LoadedImage la = ImageOpener.open(a);
        ImageSource src = la.source();
        check("记录的来源：名称、绝对路径、读入时的大小", "a.tif".equals(src.name) && a.getAbsolutePath().equals(src.path) && src.size == a.length() && src.raw == null && src.live(), src.path);
        check("同一张图像（另一种颜色处理的副本也是）共用一个来源", la.source() == src && la.withColorMode(0).source() == src, null);
        float[] d = AlgoTest.edge(360, 420, 3, 0.8, 200, 3000, 0, false, 42);
        MTFResult r = SlantedEdgeMTF.analyze(d, 360, 420, new MTFSettings(), 0);
        Measurement ms = new Measurement("#1", r, "a.tif", new Rectangle(1, 2, 30, 40), new MTFSettings(), java.awt.Color.BLUE);
        ms.source = src;
        ms.sourceFrame = 2;
        ms.sourceColorMode = -1;
        File proj = new File(dir, "p.rsproj");
        Map<String, Object> mm = resstudio.io.ProjectIO.measurement(ms);
        Map<String, Object> sm = obj(mm, "source");
        check("写进项目：来源文件的路径、大小、帧和颜色处理", sm != null && a.getAbsolutePath().equals(str(sm, "path")) && num(sm, "size", -1) == a.length()
                && integer(sm, "frame", 0) == 2 && !bool(sm, "average", true) && integer(sm, "colorMode", 9) == -1, String.valueOf(sm));
        String why = resstudio.io.ProjectIO.completeSource(sm, src, proj);
        check("保存时补上相对路径和 SHA-256（从读入时的文件算）", why == null && "a.tif".equals(str(sm, "relative"))
                && resstudio.io.ProjectIO.sha256(a).equals(str(sm, "sha256")) && resstudio.io.ProjectIO.sha256(a).equals(src.sha256()), why);
        Map<String, Object> back = copy(mm);
        Measurement m2 = resstudio.io.ProjectIO.measurement(back, java.awt.Color.RED);
        check("读回：来源、帧、颜色处理都在", m2.source != null && a.getAbsolutePath().equals(m2.source.path) && "a.tif".equals(m2.source.relative)
                && src.sha256().equals(m2.source.sha256()) && m2.sourceFrame == 2 && m2.sourceColorMode == -1 && !m2.source.live(), null);

        // the check when a project is opened
        List<Object> recs = new ArrayList<Object>();
        recs.add(back);
        Map<String, String> known = new HashMap<String, String>();
        List<Object[]> ck = resstudio.io.ProjectIO.checkSources(recs, proj, known);
        check("打开项目时核对：同一个文件", state(ck, 0) == ImageSource.SAME && a.getAbsolutePath().equals(ck.get(0)[1]) && known.containsKey(a.getAbsolutePath()), String.valueOf(ck.get(0)[0]));
        Map<String, String> fake = new HashMap<String, String>();
        fake.put(a.getAbsolutePath(), "0000");
        check("读过的文件不再读（用已知的校验值）", state(resstudio.io.ProjectIO.checkSources(recs, proj, fake), 0) == ImageSource.CHANGED, null);
        byte[] orig = Files.readAllBytes(a.toPath());
        byte[] changed = orig.clone();
        changed[changed.length - 1] ^= 1;
        Files.write(a.toPath(), changed);
        check("文件改过（大小相同、内容不同）：已改变", state(resstudio.io.ProjectIO.checkSources(recs, proj, new HashMap<String, String>()), 0) == ImageSource.CHANGED, null);
        Files.write(a.toPath(), Arrays.copyOf(orig, orig.length + 10));
        check("文件长度不同：已改变", state(resstudio.io.ProjectIO.checkSources(recs, proj, new HashMap<String, String>()), 0) == ImageSource.CHANGED, null);
        Files.delete(a.toPath());
        Object[] miss = resstudio.io.ProjectIO.checkSources(recs, proj, new HashMap<String, String>()).get(0);
        check("文件不在了：找不到；记下项目原本期望的位置", (Integer) miss[0] == ImageSource.MISSING && miss[1] == null && a.getAbsolutePath().equals(miss[2]), String.valueOf(miss[2]));
        File found = new File(tmp, "found-elsewhere.tif");
        Files.write(found.toPath(), orig);
        Map<String, String> picked = new HashMap<String, String>();
        picked.put(found.getAbsolutePath(), resstudio.io.ProjectIO.sha256(found));
        Object[] byHand = resstudio.io.ProjectIO.checkSources(recs, proj, picked).get(0);
        check("记录自己的路径都没有，但同一个文件已在别处找到（手动找到的项目图像）：一致，记下那个位置", (Integer) byHand[0] == ImageSource.SAME
                && found.getAbsolutePath().equals(byHand[1]), String.valueOf(byHand[0]) + " " + byHand[1]);
        Files.write(a.toPath(), orig);
        // a project saved in another folder: the relative path goes up ("../../sources/a.tif"); found there, it is the same place
        File far = new File(tmp, "far" + File.separator + "away");
        far.mkdirs();
        File proj3 = new File(far, "p3.rsproj");
        Map<String, Object> farRec = copy(back);
        resstudio.io.ProjectIO.completeSource(obj(farRec, "source"), resstudio.io.ProjectIO.measurement(copy(back), java.awt.Color.RED).source, proj3);
        List<Object> r3 = new ArrayList<Object>();
        r3.add(farRec);
        Object[] up = resstudio.io.ProjectIO.checkSources(r3, proj3, new HashMap<String, String>()).get(0);
        Measurement mu = resstudio.io.ProjectIO.measurement(copy(farRec), java.awt.Color.RED);
        mu.source.setCheck((Integer) up[0], (String) up[1]);
        check("相对路径带“..”（项目存在别的文件夹）：找到的位置不带“..”，不算换了位置", str(obj(farRec, "source"), "relative").startsWith("../../") && (Integer) up[0] == ImageSource.SAME
                && a.getAbsolutePath().equals(up[1]) && mu.source.movedTo() == null && !mu.source.describe().contains("现在在"), up[1] + " / " + mu.source.describe());
        Map<String, Object> noSha = copy(back);
        obj(noSha, "source").remove("sha256");
        Map<String, Object> noFile = copy(back);
        Map<String, Object> nfs = obj(noFile, "source");
        nfs.remove("path"); nfs.remove("relative"); nfs.remove("sha256");
        Map<String, Object> oldRec = copy(back);
        oldRec.remove("source");
        List<Object> r2 = new ArrayList<Object>();
        r2.add(noSha); r2.add(noFile); r2.add(oldRec);
        List<Object[]> c2 = resstudio.io.ProjectIO.checkSources(r2, proj, new HashMap<String, String>());
        check("没有校验值：找到了但无法核对；来自 ImageJ：没有文件；旧版本的记录：不核对", state(c2, 0) == ImageSource.UNVERIFIABLE && state(c2, 1) == ImageSource.NO_FILE
                && c2.get(2) == null && resstudio.io.ProjectIO.measurement(oldRec, java.awt.Color.RED).source == null, null);

        // project and image moved together: found next to the project, saved with the new place
        File moved = new File(tmp, "moved");
        moved.mkdirs();
        File a2 = new File(moved, "a.tif");
        Files.copy(a.toPath(), a2.toPath());
        File proj2 = new File(moved, "p.rsproj");
        Files.delete(a.toPath());
        Object[] mv = resstudio.io.ProjectIO.checkSources(recs, proj2, new HashMap<String, String>()).get(0);
        check("项目和图像一起搬走：按相对路径找到，核对一致", (Integer) mv[0] == ImageSource.SAME && a2.getAbsolutePath().equals(mv[1]), String.valueOf(mv[1]));
        m2.source.setCheck((Integer) mv[0], (String) mv[1]);
        m2.source.setExpectedAt((String) mv[2]);
        Map<String, Object> again = resstudio.io.ProjectIO.measurement(m2);
        resstudio.io.ProjectIO.completeSource(obj(again, "source"), m2.source, proj2);
        check("再保存：路径改为找到的位置，相对路径仍是 a.tif", a2.getAbsolutePath().equals(str(obj(again, "source"), "path"))
                && "a.tif".equals(str(obj(again, "source"), "relative")), String.valueOf(obj(again, "source")));
        // missing: the place the project expected stays the target of the relative path, also when saved elsewhere
        Measurement m4 = resstudio.io.ProjectIO.measurement(copy(back), java.awt.Color.RED);
        m4.source.setCheck(ImageSource.MISSING, null);
        m4.source.setExpectedAt(new File(dir, "a.tif").getAbsolutePath());
        Map<String, Object> m4s = obj(resstudio.io.ProjectIO.measurement(m4), "source");
        resstudio.io.ProjectIO.completeSource(m4s, m4.source, new File(moved, "elsewhere.rsproj"));
        check("找不到的来源另存到别处：仍指向原来期望的位置", a.getAbsolutePath().equals(str(m4s, "path"))
                && new File(moved, str(m4s, "relative")).getCanonicalFile().equals(a.getCanonicalFile()), str(m4s, "relative"));

        // exports: every record names its file, checksum and check
        m2.source.setCheck(ImageSource.MISSING, null);
        Measurement m3 = resstudio.io.ProjectIO.measurement(oldRec, java.awt.Color.GREEN);
        List<Measurement> list = new ArrayList<Measurement>();
        list.add(m2); list.add(m3);
        File csv = new File(tmp, "compare153.csv");
        Exporter.compareCsv(csv, list);
        String txt = new String(Files.readAllBytes(csv.toPath()), StandardCharsets.UTF_8);
        check("对比 CSV：来源文件、SHA-256、核对结果逐条写明", txt.contains("# 来源文件," + a.getAbsolutePath() + ",") && txt.contains("# 来源文件 SHA-256," + src.sha256())
                && txt.contains("# 来源文件核对,找不到") && txt.contains("未记录（旧版本保存的记录，只有名称 a.tif）"), txt.length() > 600 ? txt.substring(0, 600) : txt);
        List<String> cap = Exporter.curveCaption("#1", m2.result, "a.tif", false, "D:\\x\\a.tif（找不到）");
        check("图表说明：来源文件在第二行", cap.size() >= 2 && "　来源文件：D:\\x\\a.tif（找不到）".equals(cap.get(1)), cap.toString());

        // RAW: the layout goes with the source; an image from ImageJ has no file
        File raw = new File(dir, "d.raw");
        Files.write(raw.toPath(), new byte[16 * 8 * 2 + 4]);
        LoadedImage lr = ImageOpener.openRaw(raw, 16, 8, 1, true, 4, 1);
        long[] lay = lr.source().raw;
        check("RAW 文件：读取格式（宽、高、类型、字节序、偏移、帧数）随来源保存", lay != null && lay[0] == 16 && lay[1] == 8 && lay[2] == 1 && lay[3] == 1 && lay[4] == 4 && lay[5] == 1,
                lay == null ? null : Arrays.toString(lay));
        ImageSource none = new LoadedImage(new ImagePlus("from ImageJ", new ByteProcessor(8, 8)), null).source();
        check("来自 ImageJ 的图像：没有文件", !none.hasFile() && none.state() == ImageSource.NO_FILE && "from ImageJ".equals(none.name), null);
    }
}
