package resstudio.io;

import resstudio.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.CancellationException;

/** One image in memory at a time. A cancelled analysis never replaces an earlier result. */
public final class BatchRun {
    private BatchRun(){}
    private static final Naming.Labels BLANK=Naming.DEFAULT.labels(false);
    public static final class Summary {
        public final List<String[]> rows=new ArrayList<>();
        public int ok,skipped,failed;
        private boolean inspection;
        public String counts(){return (inspection?"就绪 ":"完成 ")+ok+"    跳过 "+skipped+"    失败 "+failed;}
    }
    private static class Skip extends Exception {Skip(String why){super(why);}}
    private static void check(boolean b,String why)throws Skip {if(!b)throw new Skip(why);}
    private static String n(double v){return Double.isFinite(v)?String.format(Locale.ROOT,"%.8g",v):"";}
    public static boolean supports(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        switch (name.substring(dot+1).toLowerCase(Locale.ROOT)) {
            case "tif": case "tiff": case "png": case "bmp":
            case "jpg": case "jpeg": case "dcm": case "dicom": return true;
            default: return false;
        }
    }

    private static void validate(List<File> files, RoiPlan plan, boolean common) throws IOException {
        if (files.isEmpty()) throw new IOException("请选择图像");
        if (plan == null) throw new IOException("请载入 ROI 方案");
        if (common && !(plan.pitch > 0)) throw new IOException("方案缺少已确认的标定");
    }

    /** Decode images and check compatibility without measuring or writing. The actual run reads each input again. */
    public static Summary inspect(List<File> files, RoiPlan plan, boolean common, Progress progress) throws IOException {
        validate(files, plan, common);
        Summary summary = new Summary();
        summary.inspection = true;
        process(files, plan, common, null, progress, null, summary);
        progress.step(100, "检查完成");
        return summary;
    }

    public static Summary run(File target,List<File> files,RoiPlan plan,boolean common,String version,Progress progress) throws IOException {
        validate(files, plan, common);
        File output = target.getCanonicalFile();
        for (File file : files) {
            Progress.check();
            if (output.equals(file.getCanonicalFile())) throw new IOException("输出不能覆盖输入图像");
        }
        Summary summary=new Summary();
        ExportFiles.write(target,out->{
            try(ZipOutputStream zip=new ZipOutputStream(out,StandardCharsets.UTF_8)){
                zip.putNextEntry(new ZipEntry("测量方案.rsroi"));zip.write(plan.bytes());zip.closeEntry();
                process(files, plan, common, version, progress, zip, summary);
                Progress.check();progress.step(99,"写入批量清单");
                Exporter.entry(zip,"批量清单.csv",w->{
                    Exporter.repeatRow(w,new String[]{"编号","图像","状态","帧","标定来源","像素宽度 (µm)","单位",
                        plan.card?"判据":"MTF20",plan.card?"判定结果":"MTF10",plan.card?"最高达标组":"质量状态",
                        "原因或提示","SHA-256","结果文件","剖面文件"});
                    for(String[] row:summary.rows)Exporter.repeatRow(w,row);
                });
            }
            progress.step(100,"完成写入");
        });
        return summary;
    }

    private static void process(List<File> files, RoiPlan plan, boolean common, String version, Progress progress,
                                ZipOutputStream zip, Summary summary) throws IOException {
        Set<File> seen = new HashSet<>();
        for (int i=0; i<files.size(); i++) {
            File f = files.get(i);
            final int index = i;
            String id = String.format(Locale.ROOT, "%03d", i+1);
            String name = f.getName();
            Progress nested = (pct, msg) -> progress.step((int)(98.0*(index + Math.max(0,pct)/100.)/files.size()),
                    (index+1)+" / "+files.size()+"   "+name+"   ·   "+msg);
            nested.step(0, "检查文件");
            Progress.check();
            String[] row = {id,name,"","","","","","","","","","","",""};
            try {
                processFile(f, seen, plan, common, version, nested, zip, row);
                row[2] = zip == null ? "就绪" : "完成";
                summary.ok++;
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (Skip skip) {
                row[2] = "跳过";
                row[10] = skip.getMessage();
                summary.skipped++;
            } catch (RuntimeException failed) {
                Progress.check();
                row[2] = "失败";
                row[10] = failed instanceof IllegalArgumentException && failed.getMessage() != null
                        ? failed.getMessage() : "读取或计算失败";
                summary.failed++;
            }
            summary.rows.add(row);
        }
        Progress.check();
    }

    private static void processFile(File f, Set<File> seen, RoiPlan plan, boolean common, String version,
                                    Progress nested, ZipOutputStream zip, String[] row) throws Skip, IOException {
        String name = row[1];
        check(f.isFile()&&f.canRead(),"文件不可读");
        try { check(seen.add(f.getCanonicalFile()),"重复文件"); }
        catch(IOException e){throw new Skip("无法解析文件路径");}
        check(supports(f),"不支持的格式");
        check(f.length()>0,"空文件");
        long stamp=f.lastModified(),bytes=f.length();
        if(zip!=null)try{row[11]=ProjectIO.sha256(f,()->{Progress.check();return false;});}
        catch(IOException ex){Progress.check();throw new Skip("无法校验图像");}
        Progress.check();
        ij.io.Opener reader=new ij.io.Opener();reader.setSilentMode(true);
        ij.ImagePlus raw=reader.openImage(f.getAbsolutePath());
        Progress.check();
        if(raw==null)throw new IllegalArgumentException("图像解码失败");
        check(f.length()==bytes && f.lastModified()==stamp,"读取期间文件已变化");
        check(raw.getWidth()==plan.width && raw.getHeight()==plan.height,"尺寸 "+raw.getWidth()+" × "+raw.getHeight()+"，方案要求 "+plan.width+" × "+plan.height);
        check(raw.getBitDepth()==plan.depth,"原始位深与方案不符");
        check(raw.getNChannels()==plan.channels && LoadedImage.kindOf(raw)==plan.kind,"颜色或通道数与方案不符");
        check(raw.getNSlices()==plan.slices && raw.getNFrames()==plan.times,"Z / T 帧结构与方案不符");
        LoadedImage img=new LoadedImage(raw,f,plan.autoColor?-1:plan.color,plan.mask);
        check(img.colorMode==plan.color,"自动颜色处理与方案不符");
        check(plan.frame==0 ? img.frames()==plan.frames : img.frames()>=plan.frame,"帧数不符");

        double calibration=img.calibratedPixelSizeMm();
        check(calibration<=resstudio.core.PixelPitch.MAX_UM/1000,"文件标定超出范围，请核对长度单位");
        double nativePitch=img.pixelSizeFromDensityTag()?0:calibration;
        double pitch=common?plan.pitch:nativePitch;
        double aspect=common?plan.aspect:nativePitch>0?img.pixelAspect():1;
        if(common && nativePitch>0)check(Math.abs(nativePitch/plan.pitch-1)<.001 &&
                Math.abs(img.pixelAspect()-plan.aspect)<.002,"文件标定与统一标定冲突");
        check(pitch>0 || plan.pitch==0,"缺少可靠标定。请核对放大倍率，再选择统一标定");
        String source=common?"批量方案（已确认）":pitch>0?"文件标定":"未标定";
        String frame=plan.frame==0?img.frames()+" 帧平均":"第 "+plan.frame+" 帧";
        row[3]=frame; row[4]=source;row[5]=n(pitch*1000);
        row[6]=pitch>0?"lp/mm":"cycles/pixel";
        if (zip == null) {
            row[10] = source + (pitch>0 ? " · "+Provenance.um(pitch)+" µm" : " · cycles/pixel")
                    + " · " + frame;
            return;
        }
        Progress.check();
        img.setAverage(plan.frame==0);
        img.setFrame(Math.max(1,plan.frame));
        Provenance prov = new Provenance(version,name,frame,img.colorNote,img.valueNote,pitch,aspect,source,false,img.colorAssumption());
        String prefix = "数据/"+row[0]+"_"+Naming.safeStem(Naming.stem(name));
        if (plan.card) card(img,plan,prov,prefix,row,zip,nested);
        else edge(img,plan,prov,prefix,row,zip,nested);
    }

    private static void edge(LoadedImage img,RoiPlan plan,Provenance prov,String prefix,String[] row,ZipOutputStream zip,Progress progress) throws IOException,Skip {
        MTFSettings s=new MTFSettings();
        s.oversample=Json.integer(plan.params,"oversample",4);
        s.hammingWindow=Json.bool(plan.params,"hamming",true);
        s.derivativeCorrection=Json.bool(plan.params,"derivative",true);
        s.pixelSizeMm=prov.pixelMm;
        MTFResult r=Analysis.edge(img,plan.box,s,Json.bool(plan.params,"rotate",false),prov.pixelAspect,progress);
        check(r.horizontalEdge==plan.horizontal,"刃边方向与方案不符");
        r.prov=prov;
        if(img.colorAssumptionNote()!=null)r.infos.add(img.colorAssumptionNote());
        row[7]=n(r.hasPixelSize()?r.toLpMm(r.mtf20):r.mtf20);
        row[8]=n(r.hasPixelSize()?r.toLpMm(r.mtf10):r.mtf10);
        row[9]=Exporter.edgeStatus(r);row[10]=String.join("。",r.warnings);
        row[12]=prefix+"_MTF.csv";row[13]=prefix+"_ESF_LSF.csv";
        Exporter.entry(zip,row[12],w->Exporter.mtfCsv(w,r,s,prov.image,plan.box,BLANK));
        Exporter.entry(zip,row[13],w->Exporter.esfLsfCsv(w,r,s,prov.image,plan.box,BLANK));
    }
    private static void card(LoadedImage img,RoiPlan plan,Provenance prov,String prefix,String[] row,ZipOutputStream zip,Progress progress) throws IOException,Skip {
        Map<String,Object> p=plan.params;
        double sens=new double[]{3,4.5,7}[Json.integer(p,"sensitivity",1)];
        boolean ctf="ctf".equals(p.get("criterion"));
        double threshold=Json.num(p,"threshold");
        LinePairAnalyzer.Result r=Analysis.card(img,plan.view(),plan.line,plan.box,Json.integer(p,"width",1),sens,prov.pixelMm,progress);
        check(!r.groups.isEmpty(),"未识别线组");
        Profile pr=r.profile;
        if(plan.box!=null)check(pr.alongX==plan.alongX,"剖面方向与方案不符");
        double across=PixelPitch.acrossBars(prov.pixelMm,prov.pixelAspect,pr.ix1-pr.ix0,pr.iy1-pr.iy0);
        double[] spec=LinePairAnalyzer.readSpec(Json.str(p,"spec")).values;
        if(across>0)LinePairAnalyzer.assignNominal(r,spec,across);
        LinePairAnalyzer.evaluate(r,across,ctf,threshold/100);
        r.spec=spec;r.prov=prov;
        row[6]=r.lpUnits?"lp/mm":"cycles/pixel";
        row[7]=plan.criterion();
        row[8]=r.limitDisplay();row[9]=n(r.highestPassing);
        String ref=r.reference!=null && Double.isFinite(r.reference.freq)
                ?java.math.BigDecimal.valueOf(r.reference.freq).setScale(5,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+" "+row[6]:"—";
        row[10]=(Exporter.lpStatus(r)+" · 自动参照 "+ref+"  "+String.join("。",r.allWarnings())).trim();
        row[12]=prefix+"_groups.csv";row[13]=prefix+"_profile.csv";
        Exporter.entry(zip,row[12],w->Exporter.groupsCsv(w,r,across,prov.image,row[7],BLANK));
        Exporter.entry(zip,row[13],w->Exporter.profileCsv(w,r,across,prov.image,BLANK));
    }
}
