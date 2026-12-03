import ij.ImagePlus;
import ij.io.FileSaver;
import ij.process.FloatProcessor;
import resstudio.core.*;
import resstudio.io.*;
import java.awt.Color;
import java.awt.Rectangle;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

final class Review160 {
    private static final double[] SPEC = {1,1.5,2,2.5,3,3.5,4,5,6,7,8,9,10};

    static void run(File tmp, String samples) throws Exception {
        if (samples != null) {
            phases(new File(samples, "示例_模拟线对卡_50um.tif"));
            photograph(new File(samples, "实拍参考"));
        }
        calibration();
        missing(tmp);
        integerRaw(tmp);
        repeats(tmp);
    }

    static void phases(File card) {
        LoadedImage im = ImageOpener.open(card);
        double ctf = Double.NaN;
        int type = -1;
        for (double phase : new double[]{0,.25,.5,.75,1}) for (boolean reverse : new boolean[]{false,true}) {
            double x = 53 + phase, end = x + 676;
            Profile p = Profile.line(im, reverse ? end : x, 286.5, reverse ? x : end, 286.5, 35);
            LinePairAnalyzer.Result r = LinePairAnalyzer.analyze(p,4.5);
            LinePairAnalyzer.addSides(r,im,null,.05);
            LinePairAnalyzer.assignNominal(r,SPEC,.05);
            LinePairAnalyzer.evaluate(r,.05,true,.10);
            double got = r.groups.stream().filter(g -> g.nominalLpMm == 6).findFirst().get().ctf;
            if (type < 0) { ctf = got; type = r.limitType; }
            Regression.check("随包线对卡 6 lp/mm 达标及判定类型不随端点平移/反向改变",
                    got >= .10 && Math.abs(got-ctf)<.0001 && r.limitType==type, "CTF=" + got + ", type=" + type);
        }
        float[] v = new float[48*64];
        for (int y=0;y<64;y++) for (int x=0;x<48;x++) v[y*48+x]=10*y+x;
        LoadedImage ramp=new LoadedImage(new ImagePlus("ramp",new FloatProcessor(48,64,v)),null);
        Profile p=Profile.line(ramp, 5.25,8,5.25,49,1);
        Regression.near("竖向剖面只沿横向按覆盖面积加权",p.val[0],84.75,0);
    }

    static void photograph(File folder) {
        for (boolean smooth:new boolean[]{false,true}) {
            LoadedImage im=ImageOpener.open(new File(folder,smooth ? "camera-edge-blur.tif" : "camera-edge.tif"));
            int w=im.width(),h=im.height();
            MTFResult r=SlantedEdgeMTF.analyze(im.measurementRegion(new Rectangle(0,0,w,h)),w,h,new MTFSettings(),0);
            if (smooth) {
                Regression.near("平滑实拍 ROI 对照独立实现的 MTF20",r.mtf20,.18484422,.01);
                Regression.near("平滑实拍 ROI 对照独立实现的 MTF10",r.mtf10,.22201567,.01);
            } else {
                Regression.check("实拍原始窄选区保留倾角警告、未观察到的 MTF10 及实测 MTF20",
                        r.warnings.toString().contains("偏大") && Double.isNaN(r.mtf10) && Math.abs(r.mtf20-.44487)<.003,"");
            }
        }
    }

    static void calibration() {
        int w=512,h=40;
        float[] v=new float[w*h]; Arrays.fill(v,200);
        int[] start={30,278,402}, period={32,16,8};
        for(int g=0;g<3;g++) for(int bar=0;bar<5;bar++) for(int y=0;y<h;y++)
            for(int dx=0;dx<period[g]/2;dx++) v[y*w+start[g]+bar*period[g]+dx]=30;
        LoadedImage im=new LoadedImage(new ImagePlus("scale",new FloatProcessor(w,h,v)),null);
        LinePairAnalyzer.Result r=LinePairAnalyzer.analyze(Profile.line(im,2.5,20.5,510.5,20.5,15),4.5);
        double[] spec={1,2,4,8};
        LinePairAnalyzer.PixelEstimate amb=LinePairAnalyzer.pixelEstimate(r,spec);
        Regression.check("相同拟合的两个标定解均列出对应线组，禁止自动采用",Double.isNaN(amb.pitch)
                && amb.note.contains("15.625") && amb.note.contains("31.250") && amb.note.contains("2.0 / 4.0 / 8.0"),amb.note);
        Regression.near("唯一完整匹配的标定",LinePairAnalyzer.estimatePixelMm(r,new double[]{1,2,4}),.03125,1e-8);
        String rectangular=LinePairAnalyzer.pixelEstimate(r,spec,2).note;
        Regression.check("非方形像素分别报告宽度和测量方向的间距",rectangular.contains("像素宽 7.8125") && rectangular.contains("测量方向间距 15.625"),rectangular);
        r.groups.get(0).nominalByUser=true; r.groups.get(0).nominalLpMm=2;
        Regression.near("第一组锚定为 2 lp/mm",LinePairAnalyzer.estimatePixelMm(r,spec),.015625,1e-8);
        Regression.near("无整卡清单也可使用已确认的线组",LinePairAnalyzer.estimatePixelMm(r,new double[0]),.015625,1e-8);
        r.groups.get(1).nominalByUser=true; r.groups.get(1).nominalLpMm=2;
        Regression.check("矛盾锚点禁止采用", Double.isNaN(LinePairAnalyzer.estimatePixelMm(r,spec)),"");
    }

    static void missing(File tmp) {
        int n=224;
        for(boolean horizontal:new boolean[]{true,false}) {
            float[] a=AlgoTest.edge(n,n,3,1,200,3000,0,horizontal,42);
            MTFResult clean=SlantedEdgeMTF.analyze(a,n,n,new MTFSettings(),0);
            a[8*n+8]=Float.NaN; a[16*n+18]=Float.NEGATIVE_INFINITY; a[100*n+113]=Float.POSITIVE_INFINITY;
            File tif=new File(tmp,"missing-"+horizontal+".tif");
            if(!new FileSaver(new ImagePlus("masked",new FloatProcessor(n,n,a))).saveAsTiff(tif.toString())) throw new AssertionError("TIFF");
            LoadedImage im=ImageOpener.open(tif);
            double[] region=im.measurementRegion(new Rectangle(0,0,n,n));
            MTFResult m=SlantedEdgeMTF.analyze(region,n,n,new MTFSettings(),0);
            Regression.check("浮点 TIFF 有效像素、方向与质量报告",m.horizontalEdge==horizontal && m.warnings.toString().contains("3 个无效像素"),m.warnings.toString());
            Regression.near("带缺失像素的 MTF20",m.mtf20,clean.mtf20,.002);
            Regression.near("带缺失像素的 MTF10",m.mtf10,clean.mtf10,.002);
            Arrays.fill(region,Double.NaN);
            try { SlantedEdgeMTF.analyze(region,n,n,new MTFSettings(),0); Regression.check("缺失覆盖不足时拒绝计算",false,""); }
            catch (IllegalArgumentException expected) { Regression.check("缺失覆盖不足时拒绝计算",expected.getMessage().contains("有效"),expected.getMessage()); }
        }
        int w=224,h=228;
        float[] rows=AlgoTest.edge(w,h,3,1,200,3000,0,false,7);
        for (int y=0;y<h;y+=3) Arrays.fill(rows,y*w,(y+1)*w,Float.NaN);
        MTFResult partial=SlantedEdgeMTF.analyze(rows,w,h,new MTFSettings(),0);
        Regression.check("整行无效不计入实际使用行数",partial.rowsUsed<=152 && partial.rowsUsed>=130,"rows="+partial.rowsUsed);
        float[] aligned=AlgoTest.edge(w,h,0,1,200,3000,0,false,7); aligned[8*w+8]=Float.NaN;
        LoadedImage im=new LoadedImage(new ImagePlus("zero",new FloatProcessor(w,h,aligned)),null);
        MTFResult plain=SlantedEdgeMTF.analyze(aligned,w,h,new MTFSettings(),0);
        MTFResult turned=RotatedEdge.analyze(im,new Rectangle(0,0,w,h),new MTFSettings(),0,plain);
        Regression.check("实验性旋转保留原始和重采样后缺失报告",
                turned.warnings.toString().contains("原始选区含 1 个无效像素") && turned.warnings.toString().contains("旋转后选区含")
                && Exporter.edgeStatus(turned).contains("无效像素"),turned.warnings.toString());
        try { SlantedEdgeMTF.analyze(new double[w*h+1],w,h,new MTFSettings(),0); Regression.check("错误像素长度须被拒绝",false,""); }
        catch(IllegalArgumentException e) { Regression.check("错误像素长度须被拒绝",e.getMessage().contains("长度"),e.getMessage()); }
    }

    static void integerRaw(File tmp) throws Exception {
        int w=128,h=96,offset=7;
        float[] contrast=AlgoTest.edge(w,h,4,1.25,0,15,0,false,42);
        double[] expected=new double[w*h];
        for(int i=0;i<expected.length;i++) expected[i]=Math.round(contrast[i]);
        for(boolean little:new boolean[]{true,false}) {
            ByteBuffer b=ByteBuffer.allocate(offset+8*w*h).order(little ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
            b.position(offset);
            long base=0xffffffe0L;
            for(int frame=0;frame<2;frame++) for(int i=0;i<w*h;i++) b.putInt((int)(base+frame+(long)expected[i]));
            File f=new File(tmp,"uint32-"+little+".raw"); Files.write(f.toPath(),b.array());
            LoadedImage im=ImageOpener.openRaw(f,w,h,4,little,offset,2);
            im.setFrame(2);
            double[] values=im.measurementRegion(new Rectangle(0,0,w,h));
            boolean exact=true; for(int i=0;i<values.length;i++) if(values[i]!=base+1+expected[i]) exact=false;
            Regression.check("UINT32 在高基线保留各个位、帧和端序",exact,"little="+little);
            im.setAverage(true);
            Regression.near("UINT32 平均帧保留半整数",im.value(63,48),base+.5+expected[48*w+63],0);
            Profile p=Profile.line(im,.5,48.5,w-.5,48.5,1);
            Regression.near("线对剖面保留整数动态范围",p.val[64]-p.val[0],expected[48*w+64]-expected[48*w],0);
            MTFResult actual=SlantedEdgeMTF.analyze(values,w,h,new MTFSettings(),0);
            MTFResult reference=SlantedEdgeMTF.analyze(expected,w,h,new MTFSettings(),0);
            Regression.near("UINT32 刃边 MTF 对灰度直流偏移不敏感",actual.mtf20,reference.mtf20,.0002);
        }
    }

    static Measurement record(String sample, boolean horizontal, double pitch, boolean confirmed, double ten, double twenty) {
        MTFResult r=new MTFResult(); r.horizontalEdge=horizontal; r.pixelSizeMm=pitch; r.mtf10=ten; r.mtf20=twenty;
        r.edgeShiftPx=5;
        r.prov=new Provenance("1.6.0","test","第 2/3 帧",null,null,pitch,1,"手动",!confirmed);
        Measurement m=new Measurement("record",r,"image",new Rectangle(1,2,3,4),new MTFSettings(),Color.BLUE);
        m.sample=sample; m.sourceFrame=1; return m;
    }

    static void repeats(File tmp) throws Exception {
        Measurement a=record("A,1",false,.05,true,.30,.20), b=record("A,1",false,.05,true,.40,Double.NaN);
        List<Measurement> all=Arrays.asList(a,b,record("A,1",true,.05,true,.3,.2),
                record("A,1",false,.05,false,.3,.2),record("B",false,.05,true,.3,.2));
        List<String[]> rows=Repeatability.summary(all); String[] group=rows.get(0);
        Regression.check("重复测量按样品、方向及已确认的单位分组",rows.size()==4 && "cycles/pixel".equals(rows.get(2)[2]),"");
        Regression.check("每个阈值单独计数，单例标准差留空",group[4].equals("2") && group[7].equals("1") && group[9].isEmpty(),"");
        Regression.near("lp/mm 均值",Double.parseDouble(group[5]),7,1e-8);
        Regression.near("n−1 样本标准差",Double.parseDouble(group[6]),Math.sqrt(2),1e-7);
        a.source=ImageSource.fromProject("image-a","image-a",null,1,null,"0101"); a.sourceFrame=1;
        b.source=a.source; b.sourceFrame=1;
        Measurement c=record("A,1",false,.05,true,.2,.1);
        c.source=a.source; c.sourceFrame=2;
        Measurement weak=record("A,1",false,.05,true,.4,.3); weak.result.edgeShiftPx=.1;
        Measurement turned=record("A,1",false,.05,true,.4,.3); turned.result.rotatedDeg=4;
        Repeatability.Tables repeated=Repeatability.tables(Arrays.asList(a,b,c,weak,turned));
        Regression.check("方法分开，标准法严重缺相位和旋转高频读数只留明细",repeated.rois.size()==2
                && repeated.rois.get(0)[4].equals("3") && repeated.rois.get(1)[4].equals("0") && repeated.rois.get(1)[7].equals("1"),"");
        Regression.check("同来源同帧先合并 ROI，按帧间均值等权统计",repeated.frames.size()==2 && repeated.betweenFrames.get(0)[4].equals("2"),"");
        Regression.near("帧间均值，多个 ROI 不会给一帧增加权重",Double.parseDouble(repeated.betweenFrames.get(0)[5]),5.5,1e-8);
        Measurement replacement=record("A,1",false,.05,true,.4,.2);
        replacement.source=ImageSource.fromProject("image-a","image-a",null,1,null,"0202");
        Measurement average=record("A,1",false,.05,true,.3,.15);
        average.source=a.source; average.sourceFrame=0;
        Repeatability.Tables kinds=Repeatability.tables(Arrays.asList(a,replacement,average));
        Regression.check("文件路径相同而内容不同的两次采集能区分，整栈均值与单帧分别汇总",
                kinds.frames.size()==3 && kinds.betweenFrames.size()==2 && kinds.betweenFrames.get(0)[4].equals("2")
                && kinds.betweenFrames.get(1)[4].equals("1"),"");
        File csv=new File(tmp,"repeat.csv"); Exporter.repeatCsv(csv,all);
        String content=new String(Files.readAllBytes(csv.toPath()),StandardCharsets.UTF_8);
        Regression.check("CSV 包含带引号的样品、原图帧、选区和汇总",content.contains("\"A,1\"") && content.contains("第 2/3 帧") && content.contains("1 2 3 4") && content.contains("样本标准差"),"");
        MTFResult full=SlantedEdgeMTF.analyze(AlgoTest.edge(96,96,3,1,5,200,0,false,42),96,96,new MTFSettings(),0);
        Measurement saved=new Measurement("ROI 1",full,"image",a.roi,a.settings,a.color); saved.sample=a.sample;
        Map<String,Object> stored=Json.obj(Json.parse(Json.write(ProjectIO.measurement(saved))));
        Regression.check("样品标签随对比记录写入和恢复",ProjectIO.measurement(stored,a.color).sample.equals(a.sample),"");
    }
}
