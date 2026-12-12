import resstudio.core.Progress;
import resstudio.io.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Regression coverage for project concurrency and non-writing batch inspection. */
final class Review180 {
    private static void check(String label, boolean pass) { Regression.check(label, pass, ""); }
    interface Read { void open() throws IOException; }
    private static boolean rejected(Read r) {
        try { r.open(); return false; }
        catch (IOException expected) { return true; }
    }

    /** Two independent JVMs read exactly the same revision before either one is released. */
    public static void main(String[] args) throws Exception {
        File project = new File(args[0]);
        ProjectIO.Document opened = ProjectIO.open(project);
        opened.data.put("saved", args[1]);
        Files.createFile(project.toPath().resolveSibling(args[1] + ".ready"));
        if (System.in.read() != 1) throw new IOException("Writer cancelled");
        try {
            ProjectIO.writeChecked(project, opened.data, opened.revision);
        } catch (ProjectIO.Conflict expected) {
            System.exit(11);
        }
    }

    private static void twoProcesses(File tmp, Map<String,Object> root) throws Exception {
        Path dir = Files.createTempDirectory(tmp.toPath(), "writers-");
        File project = dir.resolve("shared.rsproj").toFile();
        ProjectIO.write(project, root);
        File launcher = new File(System.getProperty("java.home"), "bin/" + (File.separatorChar == '\\' ? "java.exe" : "java"));
        Process[] p = new Process[2];
        try {
            for (int i = 0; i < p.length; i++) {
                p[i] = new ProcessBuilder(launcher.getAbsolutePath(), "-Djava.awt.headless=true", "-cp",
                        System.getProperty("java.class.path"), Review180.class.getName(),
                        project.getAbsolutePath(), "writer" + i)
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            }
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            for (int i = 0; i < p.length; i++) {
                while (!Files.exists(dir.resolve("writer" + i + ".ready"))) {
                    if (!p[i].isAlive() || System.nanoTime() >= deadline) throw new AssertionError("writer did not start");
                    Thread.sleep(10);
                }
            }
            for (Process writer : p) {
                writer.getOutputStream().write(1);
                writer.getOutputStream().flush();
            }
            for (Process writer : p) if (!writer.waitFor(20, java.util.concurrent.TimeUnit.SECONDS))
                throw new AssertionError("writer timed out");
            int winner = p[0].exitValue() == 0 ? 0 : 1;
            check("两个独立进程竞争保存时只写入成功一方的内容", p[winner].exitValue()==0 &&
                    p[1-winner].exitValue()==11 && ("writer"+winner).equals(Json.str(ProjectIO.read(project),"saved")));
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                check("跨进程写入后释放保存标记", files.noneMatch(f->f.getFileName().toString().startsWith(".rs-save-")));
            }
        } finally {
            for (Process writer : p) if (writer != null && writer.isAlive()) writer.destroyForcibly();
        }
    }

    static void run(File tmp, File samples) throws Exception {
        File project = new File(tmp, "版本核对.rsproj");
        Map<String,Object> root = ProjectIO.read(new File(samples, "MTF.rsproj"));
        root.put("saved", "01");
        ProjectIO.write(project, root);
        ProjectIO.Document open = ProjectIO.open(project);
        check("项目版本标识与实际文件 SHA-256 一致", open.revision.equals(ProjectIO.sha256(project)));

        long length = project.length();
        java.nio.file.attribute.FileTime when = Files.getLastModifiedTime(project.toPath());
        root.put("saved", "02");
        ProjectIO.write(project, root);
        Files.setLastModifiedTime(project.toPath(), when);
        String changed = ProjectIO.sha256(project);
        check("文件长度和修改时间相同也能发现外部更改", length==project.length() &&
                rejected(()->ProjectIO.writeChecked(project, open.data, open.revision))
                && ProjectIO.sha256(project).equals(changed));
        check("分享时不会打包其他窗口写入的版本",rejected(()->new SharePackage(project, open.revision)));

        File target = new File(tmp, "另存目标.rsproj");
        String absentRevision = ProjectIO.targetRevision(target);
        String created = ProjectIO.writeChecked(target, open.data, absentRevision);
        check("另存时记录目标不存在并可新建", absentRevision == null && created.equals(ProjectIO.sha256(target)));
        check("目标被抢先创建时不可替换", rejected(()->ProjectIO.writeChecked(target, root, absentRevision))
                && created.equals(ProjectIO.sha256(target)));
        String consent = ProjectIO.targetRevision(target);
        String replaced = ProjectIO.writeChecked(target, root, consent);
        check("另存仅能覆盖确认时的版本", !replaced.equals(consent)
                && rejected(()->ProjectIO.writeChecked(target, open.data, consent))
                && replaced.equals(ProjectIO.sha256(target)));

        File renamed = new File(tmp, "已移走.rsproj");
        Files.move(project.toPath(),renamed.toPath());
        check("项目被移走时不重新创建同名文件", rejected(()->ProjectIO.writeChecked(project, root, changed))
                && !project.exists() && changed.equals(ProjectIO.sha256(renamed)));
        Files.move(renamed.toPath(), project.toPath());

        CountDownLatch start=new CountDownLatch(1);
        AtomicInteger writers=new AtomicInteger(), conflicts=new AtomicInteger();
        Thread[] threads = new Thread[2];
        for (int i=0;i<2;i++) {
            final Map<String,Object> copy=new LinkedHashMap<>(root);
            copy.put("saved","window"+i);
            threads[i]=new Thread(()->{
                try {
                    start.await();
                    ProjectIO.writeChecked(project,copy,changed);
                    writers.incrementAndGet();
                } catch (ProjectIO.Conflict expected) { conflicts.incrementAndGet(); }
                catch (Exception unexpected) { throw new AssertionError(unexpected); }
            });
            threads[i].start();
        }
        start.countDown();
        for(Thread thread:threads)thread.join(8000);
        check("两个窗口同时保存时只提交一个版本",writers.get()==1 && conflicts.get()==1
                && Json.str(ProjectIO.read(project),"saved").startsWith("window"));
        twoProcesses(tmp, root);
        File[] leftovers=tmp.listFiles(f->f.getName().startsWith(".rs-export-") || f.getName().startsWith(".rs-save-"));
        check("冲突后无遗留临时文件",leftovers!=null && leftovers.length==0);

        for (String invalid : new String[]{"{\"a\":null,\"a\":true}", "{\"f\":01}", "[.4]", "[-.3]",
                "[1.]", "[1e+]", "\"A\\Q\"", "\"A\nB\"", "\"\\u+ab0\""}) {
            if (!rejected(()->Json.parse(invalid))) throw new AssertionError("Invalid JSON accepted: "+invalid);
        }
        check("拒绝重复字段、非法数值、错误转义和嵌套过深的项目",
                rejected(()->Json.parse(String.join("", Collections.nCopies(3000, "[")))));
        Files.write(project.toPath(),new byte[]{'{','"',(byte)0xff,'"',':','1','}'});
        check("拒绝无效 UTF-8",rejected(()->ProjectIO.read(project)));
        Map<String,Object> bad = new LinkedHashMap<>(root);
        bad.put("version",1.1);
        ProjectIO.write(project,bad);
        check("不把小数格式版本误读为整数",rejected(()->ProjectIO.read(project)));
        bad = new LinkedHashMap<>(root);
        bad.put("pixel",Collections.singletonMap("aspect", -1));
        ProjectIO.write(project,bad);
        check("拒绝非正像素宽高比",rejected(()->ProjectIO.read(project)));

        bad=new LinkedHashMap<>(root);
        bad.put("lp",Collections.singletonMap("threshold",99));
        ProjectIO.write(project,bad);
        check("超限阈值不能按其他判据重新计算",rejected(()->ProjectIO.read(project)));
        bad.put("lp",Collections.singletonMap("width",7.25));
        ProjectIO.write(project,bad);
        check("项目剖面线宽不能取整后恢复",rejected(()->ProjectIO.read(project)));
        bad.remove("lp");
        bad.put("edge",Collections.singletonMap("oversample",3));
        ProjectIO.write(project,bad);
        check("不将无效过采样倍数替换为默认值",rejected(()->ProjectIO.read(project)));

        File a = new File(samples,"compare/edge-sigma-0.8px.tif");
        File b = new File(samples,"compare/edge-sigma-1.6px.tif");
        File bars = new File(samples,"示例_模拟线对卡_50um.tif");
        Map<String,Object> compare=ProjectIO.read(new File(samples,"Compare.rsproj"));
        RoiPlan plan=RoiPlan.create(ImageOpener.open(a),false,Json.obj(compare,"edge"),.139,1,0,false,false);
        File recipe=new File(tmp,"检查方案.rsroi");
        plan.write(recipe);
        String text=new String(Files.readAllBytes(recipe.toPath()),StandardCharsets.UTF_8);
        Map<String,Object> params=Json.obj(Json.parse(text));
        params.put("mask","0");
        ProjectIO.write(recipe,params);
        check("拒绝不匹配的通道掩码",rejected(()->RoiPlan.read(recipe)));
        params.remove("mask");
        params.remove("horizontal");
        ProjectIO.write(recipe,params);
        check("方案缺少方向时不使用隐式默认值",rejected(()->RoiPlan.read(recipe)));
        params=Json.obj(Json.parse(text));
        Json.obj(params,"params").put("roi",Arrays.asList(0.5,0,20,20));
        ProjectIO.write(recipe,params);
        check("方案拒绝小数矩形坐标，避免静默截断",rejected(()->RoiPlan.read(recipe)));

        File changing=new File(tmp,"检查后改动.tif");
        Files.copy(a.toPath(),changing.toPath());
        File absent=new File(tmp,"缺失.tif");
        List<File> inputs=Arrays.asList(changing,b,bars,b,absent,recipe);
        String[] before=tmp.list();
        BatchRun.Summary summary=BatchRun.inspect(inputs,plan,false,Progress.NONE);
        String[] after=tmp.list();
        Arrays.sort(before);Arrays.sort(after);
        check("检查输入不生成文件、曲线或正式结果",Arrays.equals(before,after) && summary.ok==2 && summary.skipped==4
                && summary.failed==0 && summary.rows.stream().allMatch(row->row[7].isEmpty() && row[11].isEmpty() && row[12].isEmpty()));
        check("逐图说明包含标定、帧、尺寸差异和重复原因",summary.rows.get(0)[2].equals("就绪")
                && summary.rows.get(0)[10].contains("µm") && summary.rows.get(0)[10].contains("帧")
                && summary.rows.get(2)[10].contains("尺寸") && summary.rows.get(3)[10].contains("重复")
                && summary.rows.get(4)[10].contains("不可读") && summary.rows.get(5)[10].contains("格式"));
        Files.copy(bars.toPath(),changing.toPath(),StandardCopyOption.REPLACE_EXISTING);
        File out=new File(tmp,"检查后导出.zip");
        BatchRun.Summary actual=BatchRun.run(out,inputs,plan,false,"test",Progress.NONE);
        check("正式批量分析重读并检出检查后变化的文件",actual.ok==1 && actual.skipped==5
                && actual.rows.get(0)[2].equals("跳过") && actual.rows.get(1)[11].equals(ProjectIO.sha256(b)));
        File positions=new File(tmp,"微小间距.csv");
        resstudio.core.Profile profile=resstudio.core.Profile.line(ImageOpener.open(bars),80.5,190.5,880.5,190.5,5);
        resstudio.core.LinePairAnalyzer.Result card=resstudio.core.LinePairAnalyzer.analyze(profile,1);
        Exporter.profileCsv(positions,card,2e-7,"scaled.tif");
        List<String> points=Files.readAllLines(positions.toPath(),StandardCharsets.UTF_8);
        check("CSV 小像素间距和剖面位置均保留有效数字",points.contains("# 像素尺寸 (mm),0.0000002")
                && points.stream().anyMatch(line->line.startsWith("1.00,0.0000002,"))
                && points.stream().anyMatch(line->line.startsWith("2.00,0.0000004,")));
        File excessive=new File(tmp,"单位错误.tif");
        ij.ImagePlus img=ImageOpener.open(a).imp;
        img.getCalibration().setUnit("mm");
        img.getCalibration().pixelWidth=img.getCalibration().pixelHeight=125;
        new ij.io.FileSaver(img).saveAsTiff(excessive.getPath());
        BatchRun.Summary rejected=BatchRun.inspect(Collections.singletonList(excessive),plan,false,Progress.NONE);
        check("超限的文件标定在批量检查中明确跳过",rejected.skipped==1 && rejected.rows.get(0)[10].contains("标定超出范围"));
        boolean cancelled=false;
        try { BatchRun.inspect(inputs,plan,false,(n,m)->{throw new CancellationException();}); }
        catch(CancellationException expected){cancelled=true;}
        check("检查输入可以取消",cancelled);
    }
}
