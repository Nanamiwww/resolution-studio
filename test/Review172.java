import resstudio.core.*;
import resstudio.io.*;
import java.io.*;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipFile;

final class Review172 {
    static void check(String name,boolean v){Regression.check(name,v,"");}
    static String text(File f)throws IOException{return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}
    static void channels(File tmp,LoadedImage image,Map<String,Object> edge)throws Exception {
        File[] inputs={new File(tmp,"3x16.tif"),new File(tmp,"2x16.tif"),new File(tmp,"3x8.tif")};
        for(int j=0;j<3;j++){
            ij.ImageStack stack=new ij.ImageStack(image.width(),image.height());
            int nc=j==1?2:3;
            for(int c=0;c<nc;c++)stack.addSlice(j==2?image.imp.getProcessor().convertToByte(true):image.imp.getProcessor().duplicate());
            ij.ImagePlus im=new ij.ImagePlus("test",stack);
            im.setDimensions(nc,1,1);im.setOpenAsHyperStack(true);
            new ij.io.FileSaver(im).saveAsTiffStack(inputs[j].getAbsolutePath());
        }
        LoadedImage source=new LoadedImage(ij.IJ.openImage(inputs[0].getAbsolutePath()),inputs[0],3);
        RoiPlan plan=RoiPlan.create(source,false,edge,0,1,0,false,false);
        BatchRun.Summary s=BatchRun.run(new File(tmp,"channels.zip"),Arrays.asList(inputs),plan,false,"Test",Progress.NONE);
        check("指定通道不可用或原始位深不同的文件跳过",s.ok==1 && s.skipped==2
                && s.rows.get(1)[10].contains("通道") && s.rows.get(2)[10].contains("位深"));
    }
    static void cancelRect(){
        final int[] reads={0};
        PixelSource source=new PixelSource(){
            public int width(){return 2000;}
            public int height(){return 2000;}
            public float getf(int x,int y){reads[0]++;return x+y;}
        };
        for(boolean rotated:new boolean[]{false,true}){
            Thread.currentThread().interrupt();
            boolean stopped=false;
            try{
                java.awt.Rectangle r=new java.awt.Rectangle(200,200,1200,1200);
                if(rotated)Profile.viewRect(source,ViewTransform.straightened(2000,2000,4),r);
                else Profile.rect(source,r);
            }catch(CancellationException e){stopped=true;}
            finally{Thread.interrupted();}
            check("矩形方向扫描在读像素前响应取消"+(rotated?"（摆正）":""),stopped && reads[0]==0);
        }
    }
    static void run(File tmp,String samples)throws Exception {
        cancelRect();
        MTFResult high=new MTFResult();
        high.edgeShiftPx=3; high.mtf20=.49;high.mtf10=.5;
        check("奈奎斯特边界仅提示受影响交点",Exporter.edgeStatus(high).contains("MTF10 ≥ 奈奎斯特频率")
                && !Exporter.edgeStatus(high).contains("MTF20"));
        high.mtf20=.79; high.mtf10=Double.NaN;
        check("超出奈奎斯特的交点保留原值，缺失项不误报",Exporter.edgeStatus(high).contains("MTF20 ≥ 奈奎斯特频率")
                && !Exporter.edgeStatus(high).contains("MTF10") && high.mtf20==.79);
        File a=new File(samples,"compare/edge-sigma-0.8px.tif"),b=new File(samples,"compare/edge-sigma-1.6px.tif");
        File bars=new File(samples,"示例_模拟线对卡_50um.tif");
        Map<String,Object> orig=ProjectIO.read(new File(samples,"Compare.rsproj"));
        LoadedImage img=ImageOpener.open(a);
        RoiPlan plan=RoiPlan.create(img,false,Json.obj(orig,"edge"),.139,1,0,false,false);
        channels(tmp,img,Json.obj(orig,"edge"));
        File pf=new File(tmp,"批量方案.rsroi");
        plan.write(pf);
        RoiPlan loaded=RoiPlan.read(pf);
        check("复用 ROI 方案，不带来源和历史",plan.box.equals(loaded.box) && !text(pf).contains("sigma")&&!text(pf).contains("saved"));
        File zip=new File(tmp,"结果.zip"),bad=new File(tmp,"空文件.tif");Files.write(bad.toPath(),new byte[0]);
        BatchRun.Summary s=BatchRun.run(zip,Arrays.asList(a,b,bars,a,bad),loaded,false,"Test",Progress.NONE);
        check("混合文件队列隔离尺寸异常、重复项和空文件",s.ok==2 && s.skipped==3 && s.failed==0);
        check("逐图 MTF20 数值与单张一致",s.ok==2 && Math.abs(Double.parseDouble(s.rows.get(0)[7])-2.40390140)<1e-6
                && Math.abs(Double.parseDouble(s.rows.get(1)[7])-1.26372084)<1e-6);
        try(ZipFile z=new ZipFile(zip)){check("批量 ZIP 清单、方案和四份数据",z.size()==6 && z.getEntry("批量清单.csv")!=null);}
        String sha=ProjectIO.sha256(zip);
        try{BatchRun.run(zip,Arrays.asList(a,b),loaded,true,"test",(n,m)->{if(n>=35)throw new CancellationException();});check("取消批处理",false);}
        catch(CancellationException stop){check("取消批量任务保留旧文件",sha.equals(ProjectIO.sha256(zip)));}
        RoiPlan mismatched=RoiPlan.create(img,false,Json.obj(orig,"edge"),.04,1,0,false,false);
        check("统一标定与文件冲突时跳过",BatchRun.run(zip,Arrays.asList(a),mismatched,true,"test",Progress.NONE).skipped==1);
        Map<String,Object> cardProject=ProjectIO.read(new File(samples,"CTF.rsproj"));
        Map<String,Object> setup=Json.obj(cardProject,"lp");
        setup.put("threshold",45.5);
        RoiPlan line=RoiPlan.create(ImageOpener.open(bars),true,setup,.05,1,0,false,false);
        s=BatchRun.run(zip,Arrays.asList(bars),line,false,"Test",Progress.NONE);
        check("线对批处理保留小数判据、插值与最高达标",s.ok==1 && s.rows.get(0)[7].equals("CTF ≥ 45.5%")
                && "3.86".equals(s.rows.get(0)[8]) && Double.parseDouble(s.rows.get(0)[9])==3.5);
        LoadedImage chart=ImageOpener.open(bars);
        setup.put("tool","rect");setup.put("rect",Arrays.asList(54,247,675,80));
        LinePairAnalyzer.Result r=Analysis.card(chart,ViewTransform.identity(chart.width(),chart.height()),null,
                new java.awt.Rectangle(54,247,675,80),35,4.5,.05,Progress.NONE);
        r.spec=LinePairAnalyzer.readSpec(Json.str(setup,"spec")).values;
        LinePairAnalyzer.assignNominal(r,r.spec,.05); LinePairAnalyzer.evaluate(r,.05,true,.455);
        CardRecord card=CardRecord.capture("样本 A",bars.getName(),"1",Naming.DEFAULT.labels(true),r,.05,"CTF ≥ 45.5%",setup,0,ProjectIO.sha256(bars));
        check("矩形历史保存实际平均宽度",card.details.contains("平均宽度 80 px")&&!card.details.contains("线宽 35"));
        StudyReport table=new StudyReport();
        table.card=card;
        String groups=table.render(Progress.NONE);
        check("线对报告附带逐组峰谷、平均宽度与判定依据",groups.contains("峰值 / 谷值") && groups.contains("平均宽度 80 px")
                && groups.contains("判定依据") && groups.split("<tr>").length==card.points().size()+2);
        Map<String,Object> malformed=Json.obj(Json.parse(text(pf)));
        Json.obj(malformed,"params").put("roi",Arrays.asList(-1,0,150,150));
        ProjectIO.write(pf,malformed);
        try{RoiPlan.read(pf);check("方案拒绝越界",false);}catch(IOException ex){check("方案拒绝越界",true);}
        File cp=new File(tmp,"copy.rsproj"),copy=new File(tmp,"original.tif");
        Files.copy(a.toPath(),copy.toPath());
        orig.put("image",ProjectIO.imageRef(copy,cp,ProjectIO.sha256(copy),null));
        for(Object row:Json.list(Json.obj(orig,"edge"),"saved")) {
            Map<String,Object> src=Json.obj(Json.obj(row),"source");
            File file=new File(samples,Json.str(src,"relative"));
            src.put("path",file.getAbsolutePath());src.put("relative",null);
        }
        ProjectIO.write(cp,orig);
        String sourceHash=ProjectIO.sha256(cp);
        SharePackage pack=new SharePackage(cp);
        pack.write(zip,true,Progress.NONE);
        try(ZipFile z=new ZipFile(zip)){
            File out=new File(tmp,"moved.rsproj");
            Files.copy(z.getInputStream(z.getEntry("analysis.rsproj")),out.toPath());
            Map<String,Object> ref=Json.obj(ProjectIO.read(out),"image");
            check("整个分享包移除本机目录并保留三份引用",!text(out).contains("Users") && !text(out).contains(tmp.getName())
                    && z.size()==6 && z.getEntry(Json.str(ref,"relative"))!=null && Json.str(ref,"sha256").equals(ProjectIO.sha256(a)));
        }
        pack.write(zip,false,Progress.NONE);
        try(ZipFile z=new ZipFile(zip)){check("不附带原图的副本仅含项目与说明",z.size()==3 && z.getEntry("analysis.rsproj")!=null);}
        sha=ProjectIO.sha256(zip);
        Files.write(copy.toPath(),new byte[]{2,0,2,6});
        try{pack.write(zip,true,Progress.NONE);check("拒绝已变更来源",false);}
        catch(IOException e){check("来源校验失败保留原分享包与项目",sha.equals(ProjectIO.sha256(zip)) && sourceHash.equals(ProjectIO.sha256(cp)));}
        StudyReport report=new StudyReport();
        check("路径清理保留分组说明和相邻行",SharePackage.safeText("峰值 / 谷值 / 对比度 / CTF\nC:\\local\\in.tif\n3.86 lp/mm")
                .equals("峰值 / 谷值 / 对比度 / CTF\n[目录已隐藏]\n3.86 lp/mm"));
        report.title="样品 A <script> & 图像";report.device="C:\\private\\run\\x.tif";report.operator="/home/lab/a.tif";
        report.edge=ProjectIO.measurement(Json.obj(Json.list(Json.obj(orig,"edge"),"saved").get(0)),Color.BLUE);
        report.edge.source.setCheck(ImageSource.CHANGED,null);
        String page=report.render(Progress.NONE);
        check("报告区分历史校验值和来源状态",page.contains("文件已改变") && page.contains("记录时 SHA-256"));
        check("报告转义文本、隐藏目录、包含实测曲线",page.contains("&lt;script&gt;")&&!page.contains("<script>")&&!page.contains("private")
                && !page.contains("/home/lab") && page.contains("<svg") && page.contains("2.4039"));
        check("缺少历史的旧项目仍可读取",CardRecord.read(orig).isEmpty());
        orig.put("cardHistory",Collections.singletonMap("version",99));ProjectIO.write(cp,orig);
        try{ProjectIO.read(cp); check("拒绝未知线对历史版本",false);}catch(IOException ex){check("拒绝未知线对历史版本",true);}
    }
    public static void main(String[] args)throws Exception{
        run(Files.createTempDirectory("review172").toFile(),args[0]);
    }
}
