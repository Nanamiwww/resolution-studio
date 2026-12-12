import resstudio.core.*;
import resstudio.io.*;
import java.awt.Color;
import java.awt.Rectangle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class Review170 {
    static void check(String name, boolean ok) { Regression.check(name, ok, ""); }
    static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
    static void run(File tmp) throws Exception {
        Naming n = new Naming("验证", "薄膜 A", "30 kV", "中心", "右侧", Naming.DEFAULT_RECORD, Naming.DEFAULT_FILE);
        String longName = "20261212_experiment_detector_000007.tiff";
        Naming.Context c = new Naming.Context(n.labels(false), longName, 7, "水平向", 1000L);
        check("图例模板补零，保留样品与条件", c.record(n.recordPattern, 8, null).equals("008 · 薄膜 A_30 kV · 中心 · 水平向"));
        check("区域随模式独立，自动补文件类型", n.labels(true).region.equals("右侧") &&
                c.file("{项目}_{标识}_{帧}_{区域}", "MTF", ".csv").equals("验证_薄膜 A_30 kV_F007_中心_MTF.csv"));
        check("原名中的模板符号与替换字符不二次解析",
                c.record("A_{原名}_{序号}", 13, "$1{样品}\\原").equals("A_$1{样品}\\原_013"));
        Naming.Context blank = new Naming.Context(Naming.DEFAULT.labels(false), longName, 0, "", 0);
        check("省略空字段，保留长来源名的区分后缀", blank.file(n.filePattern,"MTF",".csv").equals("20261212_experiment_detector_000007_MTF.csv"));
        check("平均帧与日期时间模板", blank.record("{帧}_{日期}_{时间}", 1, null).matches("平均_[0-9]{8}_[0-9]{6}"));
        for (String p : new String[]{"{未定义}", "{序号", "{{序号}}", "", "{原名}", "{类型}"}) {
            try { c.record(p, 1, null); check("拒绝非法模板 "+p, false); }
            catch (IllegalArgumentException expected) { check("拒绝非法模板 "+p, true); }
        }
        String unsafe = Naming.safeStem("../..\\A:1?/x<y>|* .");
        check("文件名不会包含路径穿越或 Windows 保留名", !unsafe.matches(".*[\\\\/:<>|?*].*") && !unsafe.endsWith(".") &&
                Naming.safeStem("con.txt").equals("_con.txt") && Naming.safeStem("NUL").equals("_NUL"));
        String big = String.join("", Collections.nCopies(120,"甲🔬"));
        String bounded = Naming.safeStem(big + "001_MTF");
        check("长 Unicode 文件名保留类型、区分中间差异且适合 ZIP", bounded.endsWith("001_MTF")
                && !bounded.equals(Naming.safeStem(big+"a"+big+"001_MTF")) && bounded.getBytes(StandardCharsets.UTF_8).length <= 220
                && bounded.equals(new String(bounded.getBytes(StandardCharsets.UTF_8),StandardCharsets.UTF_8)));
        Set<String> used = new HashSet<>();
        Naming.unique("ROI",used);
        check("自动名称冲突忽略大小写", Naming.unique("roi",used).equals("roi (2)"));
        File file = new File(tmp,"test.csv");
        Files.write(file.toPath(),new byte[]{1,2,3});
        check("目标已存在时建议另一个文件名",ExportFiles.available(tmp,"test.csv",".csv").getName().equals("test (2).csv"));
        try { Exporter.compareCsv(file, Arrays.asList((Measurement)null)); check("导出失败不覆盖",false); }
        catch (RuntimeException expected) { check("编码失败后已有导出文件保持不变",Arrays.equals(Files.readAllBytes(file.toPath()),new byte[]{1,2,3})); }

        MTFResult r = SlantedEdgeMTF.analyze(AlgoTest.edge(96,96,3,1,5,200,0,false,42),96,96,new MTFSettings(),0);
        Measurement m = new Measurement("A/B",r,longName,new Rectangle(1,2,96,96),new MTFSettings(),Color.BLUE);
        m.setLabels(n.labels(false)); m.sourceFrame = 7;
        Measurement b = m.snapshot();
        b.name = "a:b"; b.region = "边缘";
        check("改名和不同 ROI 不拆分同一样品条件",Repeatability.summary(Arrays.asList(m,b)).size()==1);
        b.condition = "40 kV";
        check("不同条件独立汇总",Repeatability.summary(Arrays.asList(m,b)).size()==2);
        b.condition = m.condition; b.project = "其他项目";
        check("不同项目独立汇总",Repeatability.summary(Arrays.asList(m,b)).size()==2);
        Measurement loaded = ProjectIO.measurement(Json.obj(Json.parse(Json.write(ProjectIO.measurement(m)))),Color.BLACK);
        Map<String,Object> partial = Json.obj(Json.parse(Json.write(ProjectIO.result(r))));
        partial.put("esfX", Collections.emptyList());
        MTFResult intact = ProjectIO.result(partial);
        check("缺损的 ESF 不影响有效的 LSF 和 MTF", intact.esfX.length == 0 && intact.esf.length == 0
                && intact.lsf.length > 0 && intact.lsf.length == r.lsf.length && intact.mtf.length == r.mtf.length);
        check("标签可往返且不改来源和曲线", loaded.labels().describe().equals(m.labels().describe())
                && loaded.imageName.equals(longName) && loaded.result.mtf20 == r.mtf20);
        Exporter.bundle(new File(tmp,"多样品.zip"),Arrays.asList(m,b));
        try (ZipFile zip = new ZipFile(new File(tmp,"多样品.zip"))) {
            check("批量 ZIP 含独立曲线、清单、对比和统计",zip.size()==7 && zip.getEntry("曲线/A_B_MTF.csv")!=null
                    && zip.getEntry("曲线/a_b (2)_ESF_LSF.csv")!=null && zip.getEntry("MTF对比.csv")!=null && zip.getEntry("重复测量.csv")!=null);
            ZipEntry manifest=zip.getEntry("记录清单.csv");
            try (Scanner in = new Scanner(zip.getInputStream(manifest),"UTF-8")) {
                String text=in.useDelimiter("\\A").next();
                check("清单可从原名定位重名处理后的文件",text.contains("曲线/a_b (2)_MTF.csv") && text.contains("a:b,其他项目") && text.contains("30 kV"));
            }
        }
        b.name = "=2+3"; b.sample = "A,\"B\"";
        Exporter.compareCsv(file, Arrays.asList(m,b));
        String content = read(file);
        check("CSV 防止公式执行并转义双引号",content.contains("'=2+3") && content.contains("\"A,\"\"B\"\"\"")
                && content.contains("# 区域,中心,边缘") && content.contains("# 条件,30 kV,30 kV"));
        Exporter.mtfCsv(file,r,m.settings,m.imageName,m.roi,m.labels());
        check("单次 MTF 保留标签与来源", read(file).contains("# 样品,薄膜 A") && read(file).contains(longName));
        Map<String,Object> project = new LinkedHashMap<>();
        project.put("format",ProjectIO.FORMAT);
        check("旧项目使用内置规则", ProjectIO.naming(project) == Naming.DEFAULT);
        project.put("naming",ProjectIO.naming(n));
        File pf = new File(tmp,"命名.rsproj"); ProjectIO.write(pf,project);
        check("项目恢复两个模板和独立区域", ProjectIO.naming(ProjectIO.read(pf)).cardRegion.equals("右侧")
                && ProjectIO.naming(ProjectIO.read(pf)).recordPattern.equals(n.recordPattern));
        Json.obj(project,"naming").put("filePattern","{错误}");
        ProjectIO.write(pf,project);
        try { ProjectIO.read(pf); check("拒绝损坏的模板",false); }
        catch (IOException expected) { check("应用项目前检查模板",expected.getMessage().contains("命名设置")); }

        CardGen sensor = CardGen.make(900,420,.05,1.0,1.0,0,11);
        LinePairAnalyzer.Result lp = Regression.card(sensor,40.5,860.5,60,CardGen.FREQS);
        LinePairAnalyzer.evaluate(lp,.05,true,.455);
        check("最高达标组与最高识别、插值分开", lp.highestPassing < lp.highest && lp.highestPassing == lp.limitLow && lp.limit > lp.highestPassing);
        Exporter.groupsCsv(file,lp,.05,"card.tif","CTF ≥ 45.5%",n.labels(true));
        check("线对 CSV 保留区域、两种最高组和小数阈值",read(file).contains("# 区域,右侧") && read(file).contains("最高达标组")
                && read(file).contains("最高识别组") && read(file).contains("45.5%"));
        LinePairAnalyzer.evaluate(lp,.05,false,1.1);
        check("切换判定后没有达标组时清空旧值",Double.isNaN(lp.highestPassing) && Double.isFinite(lp.highest));
    }
}
