package resstudio.io;

import resstudio.core.LinePairAnalyzer;
import resstudio.core.MTFResult;
import resstudio.core.Profile;
import resstudio.core.MTFSettings;
import resstudio.core.Measurement;
import resstudio.core.Provenance;

import java.io.*;
import resstudio.core.Naming;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * CSV and text export. CSV files carry a UTF-8 BOM so Excel shows Chinese headers correctly.
 * Every export also states where the numbers came from (program version, image, frame, colour and value
 * conversion, pixel size and its origin) and repeats every warning shown in the program, so a result that
 * leaves the program keeps its limitations.
 */
public final class Exporter {
    /** Preserve the original percentage without rounding through a fraction. */
    public static String percent(double percent) {
        return java.math.BigDecimal.valueOf(percent).stripTrailingZeros().toPlainString() + "%";
    }

    private Exporter() {}

    interface CsvBody { void write(PrintWriter w) throws IOException; }

    private static void csv(OutputStream os, CsvBody body) throws IOException {
        os.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        PrintWriter w = new PrintWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8));
        body.write(w);
        if (w.checkError()) throw new IOException("CSV 写入失败，请检查磁盘空间与目标位置");
    }

    private static void save(File file, CsvBody body) throws IOException {
        ExportFiles.write(file, out -> csv(out, body));
    }

    private static void labels(PrintWriter w, Naming.Labels v) {
        if (v == null) return;
        if (!v.project.isEmpty()) w.println("# 项目," + q(v.project));
        if (!v.sample.isEmpty()) w.println("# 样品," + q(v.sample));
        if (!v.condition.isEmpty()) w.println("# 条件," + q(v.condition));
        if (!v.region.isEmpty()) w.println("# 区域," + q(v.region));
    }

    /** Retain every sub-micron step instead of rounding adjacent positions to the same millimetre value. */
    private static String axisMm(double v, double pitch, int dec) {
        if (Double.isFinite(v) && pitch > 0 && pitch < 0.001)
            return java.math.BigDecimal.valueOf(v).round(new java.math.MathContext(12)).stripTrailingZeros().toPlainString();
        return n(v, dec);
    }

    private static String n(double v, int dec) {
        return Double.isNaN(v) ? "" : resstudio.core.Numbers.decimal(v, dec);
    }

    /** one CSV field: quoted when it holds a comma, quote or line break */
    static String q(String s) {
        if (s == null) return "";
        // A label must remain text when opened in a spreadsheet. Keep signed numerical columns numeric.
        String t = s.trim();
        if (!t.isEmpty() && "=+-@".indexOf(t.charAt(0)) >= 0
                && !t.matches("[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")) s = "'" + s;
        if (s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0) return s;
        return '"' + s.replace("\"", "\"\"") + '"';
    }

    private static String now() { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()); }

    private static String program(Provenance p) { return p != null && p.version != null ? p.version : "Resolution Studio"; }

    /** image, frame, colour / value conversion and pixel size lines of a CSV header */
    private static void provenance(PrintWriter w, Provenance p, String image) {
        String img = p != null && p.image != null ? p.image : image;
        if (img != null) w.println("# 图像," + q(img));
        if (p == null) return;
        if (p.frame != null) w.println("# 帧," + q(p.frame));
        if (p.color != null) w.println("# 颜色处理," + q(p.color));
        if (p.values != null) w.println("# 数值换算," + q(p.values));
        w.println("# 像素尺寸," + q(p.pixelText()));
    }

    private static void notes(PrintWriter w, List<String> infos, List<String> warnings) {
        if (infos != null) for (String s : infos) w.println("# 说明," + q(s));
        if (warnings != null) for (String s : warnings) w.println("# 警告," + q(s));
        if (warnings != null && warnings.isEmpty()) w.println("# 警告,无");
    }

    /** text block for summaries: image (frame), colour / value conversion */
    private static void provenance(StringBuilder sb, Provenance p, String image) {
        String img = p != null && p.image != null ? p.image : image;
        if (img != null) sb.append("图像：").append(img).append(p != null && p.frame != null ? "（" + p.frame + "）" : "").append('\n');
        if (p == null) return;
        if (p.color != null) sb.append("颜色处理：").append(p.color).append('\n');
        if (p.values != null) sb.append("数值换算：").append(p.values).append('\n');
    }

    private static void notes(StringBuilder sb, List<String> infos, List<String> warnings) {
        if (infos != null) for (String s : infos) sb.append("说明：").append(s).append('\n');
        if (warnings != null && !warnings.isEmpty()) {
            sb.append("警告：\n");
            for (String s : warnings) sb.append("  • ").append(s).append('\n');
        }
    }

    // ------------------------------------------------------------------ slanted edge

    /**
     * How far a slanted-edge result can be taken as it is, in a few words: "直接测量" or the reasons for caution
     * (像素尺寸未确认, 亚像素采样严重不足, 实验性旋转计算 …). Shown in the comparison list and in every export.
     */
    public static String edgeStatus(MTFResult r) {
        List<String> s = new ArrayList<String>();
        if (r.prov != null && r.prov.pixelUnconfirmed && r.hasPixelSize()) s.add("像素尺寸未确认");
        if (r.prov != null && r.prov.colorAssumption != null) s.add(r.prov.colorAssumption);
        if (r.rotated()) s.add("实验性旋转计算");
        else if (r.veryFewPhases()) s.add("亚像素采样严重不足");
        else if (r.clusteredPhases()) s.add("倾角接近整齐斜率");
        else if (r.sparsePhases()) s.add("亚像素采样偏少");
        boolean high20=r.mtf20>=0.5, high10=r.mtf10>=0.5;
        if(high20 || high10) s.add((high20&&high10?"MTF20、MTF10":high20?"MTF20":"MTF10")+" ≥ 奈奎斯特频率");
        boolean sat = false, noise = false, steep = false, missing = false;
        for (String w : r.warnings) {
            sat |= w.contains("饱和");
            noise |= w.contains("对比噪声比");
            steep |= w.contains("偏大");
            missing |= w.contains("无效像素");
        }
        if (sat) s.add("可能饱和");
        if (noise) s.add("噪声偏大");
        if (steep) s.add("倾角偏大");
        if (missing) s.add("含无效像素");
        if (s.isEmpty() && !r.warnings.isEmpty()) s.add("有警告");
        return s.isEmpty() ? "直接测量" : String.join("；", s);
    }

    /** true when {@link #edgeStatus} has reasons for caution */
    public static boolean edgeCaution(MTFResult r) { return !"直接测量".equals(edgeStatus(r)); }

    /**
     * Lines under an exported chart for one of several curves: its legend name, image and frame, direction, pixel size
     * with its origin, MTF20, the status and every remark and warning. Used for every curve of a comparison chart,
     * so a saved measurement keeps its limitations in the picture (1.4 exported only the current one's).
     * @param convertedWithCurrent the curve had no pixel size of its own and is drawn with the current one
     */
    public static List<String> curveCaption(String legend, MTFResult r, String image, boolean convertedWithCurrent) {
        List<String> l = new ArrayList<String>();
        Provenance p = r.prov;
        String img = p != null && p.image != null ? p.image : image;
        StringBuilder a = new StringBuilder("【").append(legend).append("】");
        if (img != null) a.append(img);
        if (p != null && p.frame != null) a.append("（").append(p.frame).append("）");
        a.append(" · ").append(r.directionLabel()).append("，倾角 ").append(n(r.angleDeg, 2)).append("°");
        a.append(" · 像素尺寸 ").append(r.hasPixelSize() ? (p != null ? p.pixelText() : Provenance.um(r.pixelSizeMm) + " µm")
                : convertedWithCurrent ? "测量时未设置，图中按当前像素尺寸换算" : "未设置");
        a.append(" · MTF20 ").append(r.hasPixelSize() ? n(r.toLpMm(r.mtf20), 2) + " lp/mm" : n(r.mtf20, 3) + " cycles/pixel");
        a.append(" · 状态：").append(edgeStatus(r));
        l.add(a.toString());
        if (p != null && p.color != null) l.add("　颜色处理：" + p.color);
        if (p != null && p.values != null) l.add("　数值换算：" + p.values);
        if (r.rotated()) l.add("　实验性旋转计算：选区旋转 " + n(r.rotatedDeg, 2) + "° 后计算，结果仅供参考");
        for (String i : r.infos) l.add("　说明：" + i);
        for (String w : r.warnings) l.add("　警告：" + w);
        return l;
    }

    /** the same with a comparison record's image file under the first line ("D:\data\edge.tif（已核对 …）"; null: none) */
    public static List<String> curveCaption(String legend, MTFResult r, String image, boolean convertedWithCurrent, String source) {
        List<String> l = curveCaption(legend, r, image, convertedWithCurrent);
        if (source != null) l.add(1, "　来源文件：" + source);
        return l;
    }

    /** a record's image file for an export: path (or name), checksum, state of the check */
    private static String[] sourceFields(Measurement m) {
        resstudio.core.ImageSource s = m.source;
        if (s == null) return new String[]{"未记录（旧版本保存的记录，只有名称 " + m.imageName + "）", "", "无法核对"};
        if (!s.hasFile()) return new String[]{"无文件（" + s.name + "，来自 ImageJ）", "", s.stateText()};
        String sha = s.sha256();
        return new String[]{s.pathToSave(), sha == null ? "" : sha, s.stateText() + (s.movedTo() != null ? "；现在在 " + s.movedTo() : "")};
    }

    public static void header(PrintWriter w, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi) {
        w.println("# " + program(r.prov) + " 刃边法 MTF 分析结果");
        w.println("# 导出时间," + now());
        w.println("# 质量状态," + q(edgeStatus(r)));
        provenance(w, r.prov, image);
        if (roi != null) w.println("# 选区 (x y 宽 高)," + roi.x + " " + roi.y + " " + roi.width + " " + roi.height);
        w.println("# 方向," + r.directionLabel());
        w.println("# 刃边倾角 (°)," + n(r.angleDeg, 3));
        if (r.rotated())
            w.println("# 旋转计算（实验性）," + q("亚像素采样不足，选区旋转 " + n(r.rotatedDeg, 2) + "° 后计算（三次卷积插值，已补偿插值核响应），结果仅供参考"));
        w.println("# 像素尺寸 (mm)," + (r.hasPixelSize() ? axisMm(r.pixelSizeMm, r.pixelSizeMm, 5) : "未设置")
                + (r.prov != null && r.prov.nonSquare() && r.hasPixelSize() ? ",测量方向上的像素间距（非方形像素）" : ""));
        w.println("# 过采样," + s.oversample + "×  Hamming窗=" + (s.hammingWindow ? "开" : "关") + "  导数校正=" + (s.derivativeCorrection ? "开" : "关"));
        w.println("# MTF20 (cycles/pixel)," + n(r.mtf20, 4) + (r.hasPixelSize() ? ",lp/mm," + n(r.toLpMm(r.mtf20), 3) : ""));
        w.println("# MTF10 (cycles/pixel)," + n(r.mtf10, 4) + (r.hasPixelSize() ? ",lp/mm," + n(r.toLpMm(r.mtf10), 3) : ""));
        w.println("# 奈奎斯特处 MTF," + n(r.mtfAtNyquist, 4));
        notes(w, r.infos, r.warnings);
    }

    public static void mtfCsv(File f, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi) throws IOException {
        mtfCsv(f, r, s, image, roi, null);
    }

    public static void mtfCsv(File f, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi, Naming.Labels names) throws IOException {
        save(f, w -> mtfCsv(w, r, s, image, roi, names));
    }

    static void mtfCsv(PrintWriter w, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi, Naming.Labels names) throws IOException {
        header(w, r, s, image, roi);
        labels(w, names);
        w.println(r.hasPixelSize() ? "频率 (cycles/pixel),频率 (lp/mm),MTF" : "频率 (cycles/pixel),MTF");
        // Increase the precision if four decimals would collapse neighbouring frequency samples.
        double step = r.freq.length > 1 ? r.freq[1] - r.freq[0] : 1;
        int lpPlaces = r.hasPixelSize() && r.toLpMm(step) < 0.0001 ? 10 : 4;
        for (int i = 0; i < r.freq.length; i++) {
            if (r.hasPixelSize()) w.println(n(r.freq[i], 4) + "," + n(r.toLpMm(r.freq[i]), lpPlaces) + "," + n(r.mtf[i], 6));
            else w.println(n(r.freq[i], 4) + "," + n(r.mtf[i], 6));
        }
    }

    public static void esfLsfCsv(File f, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi) throws IOException {
        esfLsfCsv(f, r, s, image, roi, null);
    }

    public static void esfLsfCsv(File f, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi, Naming.Labels names) throws IOException {
        save(f, w -> esfLsfCsv(w, r, s, image, roi, names));
    }

    static void esfLsfCsv(PrintWriter w, MTFResult r, MTFSettings s, String image, java.awt.Rectangle roi, Naming.Labels names) throws IOException {
        header(w, r, s, image, roi);
        labels(w, names);
        w.println("距刃边距离 (pixel)" + (r.hasPixelSize() ? ",距刃边距离 (mm)" : "") + ",ESF,LSF (归一化)");
        for (int i = 0; i < r.esf.length; i++) {
            double x = r.lsfX[i];
            w.println(n(x, 4) + (r.hasPixelSize() ? "," + axisMm(x * r.pixelSizeMm, r.pixelSizeMm, 5) : "") + "," + n(r.esf[i], 4) + "," + n(r.lsf[i], 6));
        }
    }

    public static void compareCsv(File f, List<Measurement> list) throws IOException {
        if (list.isEmpty()) throw new IOException("没有可导出的对比记录");
        save(f, w -> compareCsv(w, list));
    }

    private static void compareCsv(PrintWriter w, List<Measurement> list) throws IOException {
        Provenance p0 = list.isEmpty() ? null : list.get(0).result.prov;
        w.println("# " + program(p0) + " 刃边法多次测量对比");
        w.println("# 导出时间," + now());
        StringBuilder meta = new StringBuilder("# 名称");
        StringBuilder img = new StringBuilder("# 图像");
        StringBuilder file = new StringBuilder("# 来源文件");
        StringBuilder sha = new StringBuilder("# 来源文件 SHA-256");
        StringBuilder check = new StringBuilder("# 来源文件核对");
        StringBuilder frame = new StringBuilder("# 帧");
        StringBuilder m20 = new StringBuilder("# MTF20 (cycles/pixel)");
        StringBuilder m10 = new StringBuilder("# MTF10 (cycles/pixel)");
        StringBuilder px = new StringBuilder("# 像素尺寸 (mm)");
        StringBuilder src = new StringBuilder("# 像素尺寸来源");
        StringBuilder rot = new StringBuilder("# 旋转计算（实验性）");
        StringBuilder status = new StringBuilder("# 质量状态");
        StringBuilder col = new StringBuilder("# 颜色处理");
        StringBuilder val = new StringBuilder("# 数值换算");
        StringBuilder info = new StringBuilder("# 说明");
        StringBuilder warn = new StringBuilder("# 警告");
        StringBuilder head = new StringBuilder("频率 (cycles/pixel)");
        for (Measurement m : list) {
            Provenance p = m.result.prov;
            meta.append(',').append(q(m.name));
            img.append(',').append(q(p != null && p.image != null ? p.image : m.imageName));
            String[] sf = sourceFields(m);
            file.append(',').append(q(sf[0]));
            sha.append(',').append(q(sf[1]));
            check.append(',').append(q(sf[2]));
            frame.append(',').append(q(p != null && p.frame != null ? p.frame : "单帧"));
            m20.append(',').append(n(m.result.mtf20, 4));
            m10.append(',').append(n(m.result.mtf10, 4));
            px.append(',').append(m.hasPixelSize() ? axisMm(m.pixelMm, m.pixelMm, 5) : "未设置");
            src.append(',').append(q(!m.hasPixelSize() ? "未设置" : p != null ? p.pixelSource : ""));
            rot.append(',').append(m.result.rotated() ? "旋转 " + n(m.result.rotatedDeg, 2) + "°，仅供参考" : "否");
            status.append(',').append(q(edgeStatus(m.result)));
            col.append(',').append(q(p != null && p.color != null ? p.color : ""));
            val.append(',').append(q(p != null && p.values != null ? p.values : ""));
            info.append(',').append(q(String.join("；", m.result.infos)));
            warn.append(',').append(q(m.result.warnings.isEmpty() ? "无" : String.join("；", m.result.warnings)));
            head.append(',').append(q(m.name));
        }
        w.println(meta);
        String[] keys = {"项目", "样品", "条件", "区域", "选区 (x y 宽 高)"};
        for (int i = 0; i < keys.length; i++) {
            w.print("# " + keys[i]);
            for (Measurement m : list) {
                String[] fields = {m.project, m.sample, m.condition, m.region,
                        m.roi.x + " " + m.roi.y + " " + m.roi.width + " " + m.roi.height};
                w.print("," + q(fields[i]));
            }
            w.println();
        }
        w.println(status); w.println(img); w.println(file); w.println(sha); w.println(check);
        w.println(frame); w.println(px); w.println(src); w.println(m20); w.println(m10); w.println(rot);
        w.println(col); w.println(val); w.println(info); w.println(warn);
        w.println(head);
        double[] grid = list.get(0).result.freq;
        for (int i = 0; i < grid.length; i++) {
            StringBuilder sb = new StringBuilder(n(grid[i], 4));
            for (Measurement m : list) {
                MTFResult r = m.result;
                // Avoid a fresh linear interpolation search for every aligned sample.
                double value = i < r.freq.length && r.freq[i] == grid[i] ? r.mtf[i] : r.mtfAt(grid[i]);
                sb.append(',').append(n(value, 6));
            }
            w.println(sb);
        }
    }

    public static void repeatCsv(File f, List<Measurement> records) throws IOException {
        save(f, w -> repeatCsv(w, records));
    }

    private static void repeatCsv(PrintWriter out, List<Measurement> records) {
        resstudio.core.Repeatability.Tables t=resstudio.core.Repeatability.tables(records);
        out.println("# 逐 ROI 统计。按项目、样品、条件、方向、单位、方法、颜色和采集类型分组；标准差采用 n−1。");
        repeatRow(out, resstudio.core.Repeatability.SUMMARY);
        for (String[] row : t.rois) repeatRow(out,row);
        out.println();
        out.println("# 每个来源及帧内的 ROI 统计。");
        repeatRow(out, resstudio.core.Repeatability.PER_FRAME);
        for (String[] row:t.frames) repeatRow(out,row);
        out.println();
        out.println("# 来源及帧间统计。每个来源及帧的均值权重相同；单帧和全帧平均分组。无采集标识或文件 SHA-256 的记录仅进入逐 ROI 表。");
        repeatRow(out, resstudio.core.Repeatability.SUMMARY);
        for (String[] row:t.betweenFrames) repeatRow(out,row);
        out.println();
        out.println("# 原始明细。标准法严重缺相位或相位聚集，及实验性旋转达到 0.35 cycles/pixel 的阈值只保留明细，未计入有效 n。");
        repeatRow(out, resstudio.core.Repeatability.DETAIL);
        for (Measurement m : records) repeatRow(out, resstudio.core.Repeatability.detail(m,edgeStatus(m.result)));
    }

    static void entry(ZipOutputStream zip, String name, CsvBody body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        csv(zip, body);
        zip.closeEntry();
    }

    /** One atomic package. Names are leaf components even when a label contains path separators. */
    public static void bundle(File file, List<Measurement> records) throws IOException {
        if (records.isEmpty()) throw new IOException("没有可打包的对比记录");
        ExportFiles.write(file, out -> {
            try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                Set<String> used = new HashSet<>();
                List<String[]> index = new ArrayList<>();
                index.add(new String[]{"记录","项目","样品","条件","区域","图像","帧（0 为平均）","来源","SHA-256","核对状态","质量状态","MTF 文件","ESF / LSF 文件"});
                for (Measurement m : records) {
                    String base = "曲线/" + Naming.unique(Naming.safeStem(m.name), used);
                    String mtf = base + "_MTF.csv", spread = base + "_ESF_LSF.csv";
                    String[] src = sourceFields(m);
                    entry(zip, mtf, w -> {
                        w.println("# 记录," + q(m.name));
                        mtfCsv(w, m.result, m.settings, m.imageName, m.roi, m.labels());
                    });
                    MTFResult r = m.result;
                    boolean complete = r.esf != null && r.lsfX != null && r.lsf != null && r.esf.length > 0
                            && r.esf.length == r.lsfX.length && r.esf.length == r.lsf.length;
                    if (complete) entry(zip, spread, w -> {
                        w.println("# 记录," + q(m.name));
                        esfLsfCsv(w, r, m.settings, m.imageName, m.roi, m.labels());
                    });
                    index.add(new String[]{m.name, m.project, m.sample, m.condition, m.region, m.imageName,
                            m.sourceFrame < 0 ? "" : Integer.toString(m.sourceFrame),
                            src[0], src[1], src[2], edgeStatus(r), mtf, complete ? spread : "无完整数据"});
                }
                entry(zip, "记录清单.csv", w -> index.forEach(row -> repeatRow(w, row)));
                entry(zip, "MTF对比.csv", w -> compareCsv(w, records));
                entry(zip, "重复测量.csv", w -> repeatCsv(w, records));
            }
        });
    }

    public static void historyCsv(File f, List<CardRecord> rows) throws IOException {
        save(f, out -> {
            repeatRow(out,new String[]{"记录","时间","图像","帧","项目","样品","条件","区域","判据","结果","单位","判定类型","最高识别","最高达标","参照组","剖面","提示","SHA-256"});
            for(CardRecord r:rows) repeatRow(out,new String[]{r.name,r.text("time"),r.image,r.frame,r.text("project"),r.text("sample"),
                    r.text("condition"),r.text("region"),r.criterion,r.limit,r.unit,r.kind,n(r.highest,6),n(r.passing,6),r.reference,r.geometry(),r.notes,r.text("sha256")});
            out.println();
            repeatRow(out,new String[]{"记录","频率","单位","CTF","对比度","计入","参照","手动分组","标称频率 (lp/mm)","手动标称","峰谷差","起点 (px)","终点 (px)","备注"});
            for(CardRecord r:rows) for(Object p:r.points()){
                java.util.Map<String,Object> g=Json.obj(p);
                repeatRow(out,new String[]{r.name,n(Json.num(g,"f"),6),r.unit,n(Json.num(g,"ctf"),6),n(Json.num(g,"contrast"),6),
                        Json.bool(g,"excluded",false)?"否":"是",Json.bool(g,"reference",false)?"是":"否",Json.bool(g,"manual",false)?"是":"否",
                        n(Json.num(g,"nominal"),6),Json.bool(g,"anchor",false)?"是":"否",n(Json.num(g,"swing"),6),
                        n(Json.num(g,"start"),4),n(Json.num(g,"end"),4),Json.str(g,"note")});
            }
        });
    }

    static void repeatRow(PrintWriter w, String[] row) {
        for (int i = 0; i < row.length; i++) {
            if (i > 0) w.print(',');
            w.print(q(row[i] == null ? "" : row[i]));
        }
        w.println();
    }

    public static String summary(MTFResult r, String image) {
        StringBuilder sb = new StringBuilder();
        sb.append(program(r.prov)).append(" · 刃边法 MTF\n");
        sb.append("质量状态：").append(edgeStatus(r)).append('\n');
        provenance(sb, r.prov, image);
        sb.append("方向：").append(r.directionLabel()).append("，刃边倾角 ").append(n(r.angleDeg, 2)).append("°\n");
        if (r.rotated())
            sb.append("注意：实验性旋转计算（选区旋转 ").append(n(r.rotatedDeg, 2)).append("° 后计算，含插值影响），结果仅供参考\n");
        if (r.hasPixelSize()) {
            sb.append("像素尺寸：").append(r.prov != null ? r.prov.pixelText() : Provenance.um(r.pixelSizeMm) + " µm");
            if (r.prov != null && r.prov.nonSquare()) sb.append("；测量方向上 ").append(Provenance.um(r.pixelSizeMm)).append(" µm");
            sb.append("，奈奎斯特频率 ").append(n(0.5 / r.pixelSizeMm, 2)).append(" lp/mm\n");
            sb.append("MTF20 = ").append(n(r.toLpMm(r.mtf20), 2)).append(" lp/mm（").append(n(r.mtf20, 3)).append(" cycles/pixel）\n");
            sb.append("MTF10 = ").append(n(r.toLpMm(r.mtf10), 2)).append(" lp/mm（").append(n(r.mtf10, 3)).append(" cycles/pixel）\n");
        } else {
            sb.append("像素尺寸：未设置\n");
            sb.append("MTF20 = ").append(n(r.mtf20, 3)).append(" cycles/pixel\n");
            sb.append("MTF10 = ").append(n(r.mtf10, 3)).append(" cycles/pixel\n");
        }
        sb.append("奈奎斯特处 MTF = ").append(n(r.mtfAtNyquist, 3)).append('\n');
        sb.append("LSF 半高宽 = ").append(n(r.lsfFwhmPx, 2)).append(" pixel");
        if (r.hasPixelSize()) sb.append("（").append(Provenance.um(r.lsfFwhmPx * r.pixelSizeMm)).append(" µm）");
        sb.append('\n');
        notes(sb, r.infos, r.warnings);
        return sb.toString();
    }

    /** lines under an exported edge chart: what, from where, with which limitations */
    public static List<String> caption(MTFResult r, String image) {
        List<String> l = new ArrayList<String>();
        Provenance p = r.prov;
        String img = p != null && p.image != null ? p.image : image;
        StringBuilder a = new StringBuilder(program(p) + " · 刃边法 MTF");
        if (img != null) a.append(" · ").append(img);
        if (p != null && p.frame != null) a.append("（").append(p.frame).append("）");
        a.append(" · ").append(r.directionLabel()).append("，倾角 ").append(n(r.angleDeg, 2)).append("°");
        a.append(" · 像素尺寸 ").append(r.hasPixelSize() ? (p != null ? p.pixelText() : Provenance.um(r.pixelSizeMm) + " µm") : "未设置");
        a.append(" · 状态：").append(edgeStatus(r));
        l.add(a.toString());
        if (p != null && p.color != null) l.add("颜色处理：" + p.color);
        if (p != null && p.values != null) l.add("数值换算：" + p.values);
        if (r.rotated()) l.add("实验性旋转计算：选区旋转 " + n(r.rotatedDeg, 2) + "° 后计算，结果仅供参考");
        for (String i : r.infos) l.add("说明：" + i);
        for (String w : r.warnings) l.add("警告：" + w);
        return l;
    }

    // ------------------------------------------------------------------ line-pair card

    /**
     * the line-pair counterpart of {@link #edgeStatus}: how the limit was obtained (插值 / 估计 / 区间 / 下限) and the
     * reasons for caution (unconfirmed pixel size, groups left out)
     */
    public static String lpStatus(LinePairAnalyzer.Result r) {
        List<String> s = new ArrayList<String>();
        String k = r.limitKind();
        s.add(k.isEmpty() ? "无达标组" : "极限分辨率为" + k);
        if (r.prov != null && r.prov.pixelUnconfirmed && r.lpUnits) s.add("像素尺寸未确认");
        if (r.prov != null && r.prov.colorAssumption != null) s.add(r.prov.colorAssumption);
        int excluded = 0;
        for (LinePairAnalyzer.Group g : r.groups) if (g.excluded()) excluded++;
        if (excluded > 0) s.add(excluded + " 组不符合频率顺序、未计入");
        boolean freq = false, negative = false, other = false;
        for (String w : r.allWarnings()) {
            if (w.startsWith("像素尺寸 ")) continue;          // the unconfirmed pixel size, already said above
            if (w.startsWith("实测频率")) freq = true;
            else if (w.startsWith("剖面含负")) negative = true;
            else other = true;
        }
        if (freq) s.add("实测频率与标称不符");
        if (negative) s.add("含负灰度值，对比度判定无效");
        if (other) s.add("有警告");
        return String.join("；", s);
    }

    private static void lpHeader(PrintWriter w, LinePairAnalyzer.Result r, double pixelMm, String image, String title) {
        Profile p = r.profile;
        w.println("# " + program(r.prov) + " " + title);
        w.println("# 导出时间," + now());
        if (!r.groups.isEmpty()) w.println("# 质量状态," + q(lpStatus(r)));
        provenance(w, r.prov, image);
        boolean turned = p.viewAngleDeg != 0;
        if (turned)
            w.println("# 画面摆正," + q("旋转 " + n(Math.abs(p.viewAngleDeg), 2) + "°（只旋转显示；剖面取原始像素沿条纹法线投影计算，未插值）"));
        if (p.fromLine) {
            w.println("# 剖面线 (起点 x y → 终点 x y，原始图像像素坐标)," + n(p.ix0, 1) + " " + n(p.iy0, 1) + " → " + n(p.ix1, 1) + " " + n(p.iy1, 1));
            w.println("# 线宽 (像素)," + p.width);
        } else if (turned) {
            w.println("# 矩形选区 (摆正后画面中的 x y 宽 高)," + p.rect.x + " " + p.rect.y + " " + p.rect.width + " " + p.rect.height);
            w.println("# 剖面轴 (起点 x y → 终点 x y，原始图像像素坐标)," + n(p.ix0, 1) + " " + n(p.iy0, 1) + " → " + n(p.ix1, 1) + " " + n(p.iy1, 1));
            w.println("# 平均宽度 (像素)," + p.width);
        } else {
            w.println("# 矩形选区 (x y 宽 高)," + p.rect.x + " " + p.rect.y + " " + p.rect.width + " " + p.rect.height);
            w.println("# 剖面方向," + (p.alongX ? "沿 x（对每列求平均）" : "沿 y（对每行求平均）"));
        }
        if (p.projected)
            w.println("# 剖面采样," + q("像素中心投影到剖面轴、每 " + n(p.binPx, 1) + " 像素一格取平均（未插值）"));
        w.println("# 像素尺寸 (mm)," + (pixelMm > 0 ? axisMm(pixelMm, pixelMm, 5) : "未设置")
                + (r.prov != null && r.prov.nonSquare() && pixelMm > 0 ? ",垂直于条纹方向的像素间距（非方形像素；按剖面在屏幕上与条纹垂直换算）" : ""));
        w.println("# 卡上标称值 (lp/mm，实际采用)," + (r.spec.length == 0 ? "未填" : q(LinePairAnalyzer.listText(r.spec))));
        w.println("# 剖面噪声 (灰度标准差)," + n(r.noise, 3));
    }

    public static void profileCsv(File f, LinePairAnalyzer.Result r, double pixelMm, String image) throws IOException {
        profileCsv(f, r, pixelMm, image, null);
    }

    public static void profileCsv(File f, LinePairAnalyzer.Result r, double pixelMm, String image, Naming.Labels names) throws IOException {
        save(f, w -> profileCsv(w, r, pixelMm, image, names));
    }

    static void profileCsv(PrintWriter w, LinePairAnalyzer.Result r, double pixelMm, String image, Naming.Labels names) throws IOException {
        lpHeader(w, r, pixelMm, image, "线对卡灰度剖面");
        labels(w, names);
        notes(w, null, r.allWarnings());
        w.println("位置 (pixel)" + (pixelMm > 0 ? ",位置 (mm)" : "") + ",灰度值,所属分组");
        double[] pos = r.profile.pos, val = r.profile.val;
        for (int i = 0; i < pos.length; i++) {
            String grp = "";
            for (int k = 0; k < r.groups.size(); k++) {
                LinePairAnalyzer.Group g = r.groups.get(k);
                if (pos[i] >= g.startPos && pos[i] <= g.endPos) { grp = String.valueOf(k + 1); break; }
            }
            w.println(n(pos[i], 2) + (pixelMm > 0 ? "," + axisMm(pos[i] * pixelMm, pixelMm, 4) : "") + "," + n(val[i], 3) + "," + grp);
        }
    }

    /** "≥2.000", "≈2.449", "3.120", "2.000～4.000" */
    static String limitValue(LinePairAnalyzer.Result r, int dec) {
        if (Double.isNaN(r.limit)) return "";
        if (r.limitIsRange) return n(r.limitLow, dec) + "～" + n(r.limitHigh, dec);
        return (r.limitIsLowerBound ? "≥" : r.limitToNextUnresolved ? "≈" : "") + n(r.limit, dec);
    }

    private static String referenceText(LinePairAnalyzer.Result r, String u) {
        LinePairAnalyzer.Group ref = r.reference;
        if (ref == null) return "";
        return n(ref.freq, ref.freq >= 10 ? 1 : 2) + " " + u + (ref.refLocked ? "（手动指定）" : "（自动：最低频的可信组）");
    }

    public static void groupsCsv(File f, LinePairAnalyzer.Result r, double pixelMm, String image, String criterion) throws IOException {
        groupsCsv(f, r, pixelMm, image, criterion, null);
    }

    public static void groupsCsv(File f, LinePairAnalyzer.Result r, double pixelMm, String image, String criterion, Naming.Labels names) throws IOException {
        save(f, w -> groupsCsv(w, r, pixelMm, image, criterion, names));
    }

    static void groupsCsv(PrintWriter w, LinePairAnalyzer.Result r, double pixelMm, String image, String criterion, Naming.Labels names) throws IOException {
        lpHeader(w, r, pixelMm, image, "线对卡分组结果");
        labels(w, names);
        String u = r.lpUnits ? "lp/mm" : "cycles/pixel";
        w.println("# 判定标准," + q(criterion));
        w.println("# 最高达标组 (" + u + ")," + n(r.highestPassing, 4));
        w.println("# 最高识别组（未排除，" + u + "）," + n(r.highest, 4));
        w.println("# 极限分辨率 (" + u + ")," + limitValue(r, 3));
        if (!Double.isNaN(r.limit)) w.println("# 极限分辨率的类型," + r.limitKind());
        if (!Double.isNaN(r.limitLow) && !Double.isNaN(r.limitHigh))
            w.println("# 极限分辨率所在区间 (" + u + ")," + n(r.limitLow, 3) + "," + n(r.limitHigh, 3) + "," + q("两组频率相差 " + n(r.gapRatio(), 2) + " 倍"));
        String kind = r.limitText(u);
        if (!kind.isEmpty()) w.println("# 极限分辨率的得出方式," + q(kind));
        if (r.limitType == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT)
            w.println("# 假设," + q("按卡上标称值，" + n(r.nextNominal, 2) + " " + u + " 组在剖面上但未分辨，" + (r.byContrast ? "对比度" : "CTF") + " 随频率单调下降。"
                    + "若平坦段未对应目标组，估计可能偏低。"));
        w.println("# CTF 参照组," + q(referenceText(r, u)));
        if (!Double.isNaN(r.detectFloor)) w.println("# 识别门限 (" + (criterion.startsWith("CTF") ? "CTF" : "对比度") + ")," + n(r.detectFloor, 4));
        notes(w, null, r.allWarnings());
        w.println("序号,起点 (pixel),终点 (pixel),实测频率 (cycles/pixel),实测频率 (lp/mm),标称频率 (lp/mm),采用频率 (" + u + "),线条数,"
                + "峰值灰度均值,峰值标准差,谷值灰度均值,谷值标准差,峰谷差,峰谷差/噪声,对比度 (Michelson),CTF (相对参照组),MTF 估算 (Coltman),计入结果,CTF 参照组,手动分组,备注");
        int k = 1;
        for (LinePairAnalyzer.Group g : r.groups) {
            w.println(k++ + "," + n(g.startPos, 1) + "," + n(g.endPos, 1) + "," + n(g.freqCyc, 4) + "," + (pixelMm > 0 ? n(g.freqCyc / pixelMm, 3) : "")
                    + "," + n(g.nominalLpMm, 3) + "," + n(g.freq, 4) + "," + g.lines + "," + n(g.meanMax, 2) + "," + n(g.sdMax, 2) + "," + n(g.meanMin, 2) + "," + n(g.sdMin, 2)
                    + "," + n(g.swing, 2) + "," + n(g.snr, 1) + "," + n(g.contrast, 4) + "," + n(g.ctf, 4) + "," + n(g.mtfColtman, 4)
                    + "," + (g.excluded() ? "否" : "是") + "," + (g == r.reference ? "是" : "") + "," + (g.manual ? "是" : "") + "," + q(g.noteText()));
        }
    }

    public static String lpSummary(LinePairAnalyzer.Result r, double pixelMm, String image, String criterion) {
        StringBuilder sb = new StringBuilder();
        String u = r.lpUnits ? "lp/mm" : "cycles/pixel";
        sb.append(program(r.prov)).append(" · 线对卡\n");
        sb.append("质量状态：").append(lpStatus(r)).append('\n');
        provenance(sb, r.prov, image);
        if (pixelMm > 0) {
            sb.append("像素尺寸：").append(r.prov != null ? r.prov.pixelText() : Provenance.um(pixelMm) + " µm");
            if (r.prov != null && r.prov.nonSquare()) sb.append("；垂直于条纹方向每像素 ").append(Provenance.um(pixelMm)).append(" µm");
            sb.append("，奈奎斯特频率 ").append(n(0.5 / pixelMm, 2)).append(" lp/mm\n");
        } else sb.append("像素尺寸：未设置\n");
        sb.append("卡上标称值（实际采用）：").append(r.spec.length == 0 ? "未填" : LinePairAnalyzer.listText(r.spec) + " lp/mm，共 " + r.spec.length + " 个").append('\n');
        int used = 0;
        for (LinePairAnalyzer.Group g : r.groups) if (!g.excluded()) used++;
        sb.append("识别到 ").append(r.groups.size()).append(" 组线对").append(used < r.groups.size() ? "，其中 " + (r.groups.size() - used) + " 组不符合频率顺序、未计入" : "").append('\n');
        if (!Double.isNaN(r.limit)) {
            sb.append("极限分辨率（").append(criterion).append("）：").append(r.limitDisplay()).append(' ').append(u);
            String kind = r.limitText(u);
            if (!kind.isEmpty()) sb.append("（").append(kind).append("）");
            sb.append('\n');
        }
        sb.append("最高达标组（").append(criterion).append("）")
                .append(Double.isNaN(r.highestPassing) ? "无" : n(r.highestPassing, r.lpUnits ? 2 : 3) + " " + u).append('\n');
        if (!Double.isNaN(r.highest)) sb.append("最高识别组（未排除） ").append(n(r.highest, r.lpUnits ? 2 : 3)).append(' ').append(u).append('\n');
        if (r.reference != null) sb.append("CTF 参照组：").append(referenceText(r, u)).append('\n');
        sb.append("各组（频率 / 峰值 / 谷值 / 对比度 / CTF）：\n");
        for (LinePairAnalyzer.Group g : r.groups)
            sb.append("  ").append(n(g.freq, 2)).append(' ').append(u).append("  ").append(n(g.meanMax, 1)).append(" / ").append(n(g.meanMin, 1))
              .append("  ").append(n(g.contrast * 100, 1)).append("%  ").append(n(g.ctf * 100, 1)).append("%")
              .append(g.excluded() ? "  （未计入：" + (g.aliasSuspect ? "疑似混叠" : "疑似误识别") + "）" : "").append('\n');
        notes(sb, null, r.allWarnings());
        return sb.toString();
    }

    /** lines under an exported line-pair chart */
    public static List<String> lpCaption(LinePairAnalyzer.Result r, double pixelMm, String image, String criterion) {
        List<String> l = new ArrayList<String>();
        Provenance p = r.prov;
        String u = r.lpUnits ? "lp/mm" : "cycles/pixel";
        String img = p != null && p.image != null ? p.image : image;
        StringBuilder a = new StringBuilder(program(p) + " · 线对卡");
        if (img != null) a.append(" · ").append(img);
        if (p != null && p.frame != null) a.append("（").append(p.frame).append("）");
        a.append(" · 像素尺寸 ").append(pixelMm > 0 ? (p != null ? p.pixelText() : Provenance.um(pixelMm) + " µm") : "未设置");
        if (!r.groups.isEmpty()) a.append(" · 状态：").append(lpStatus(r));
        l.add(a.toString());
        if (p != null && p.color != null) l.add("颜色处理：" + p.color);
        if (p != null && p.values != null) l.add("数值换算：" + p.values);
        if (r.spec.length > 0) l.add("卡上标称值（实际采用）：" + LinePairAnalyzer.listText(r.spec) + " lp/mm");
        if (!r.groups.isEmpty()) l.add("最高达标组（" + criterion + "）" +
                (Double.isNaN(r.highestPassing) ? "无" : n(r.highestPassing, r.lpUnits ? 2 : 3) + " " + u));
        if (!Double.isNaN(r.limit)) {
            String kind = r.limitText(u);
            l.add("极限分辨率（" + criterion + "）：" + r.limitDisplay() + " " + u + (kind.isEmpty() ? "" : "（" + kind + "）")
                    + (r.reference != null ? " · CTF 参照组 " + referenceText(r, u) : ""));
        }
        for (String w : r.allWarnings()) l.add("警告：" + w);
        return l;
    }
}
