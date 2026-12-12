package resstudio.io;

import java.awt.Rectangle;
import java.awt.geom.Line2D;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import resstudio.core.*;

/** Versioned, data-only geometry and acquisition recipe. No paths, labels or saved curves. */
public final class RoiPlan {
    public final int width,height,depth,frame,color,kind,frames,channels,slices,times;
    public final boolean autoColor;
    public final double pitch,aspect,angle;
    public final boolean card, horizontal, alongX;
    public final String mask;
    public final Rectangle box;
    public final Line2D.Double line;
    final Map<String,Object> params;
    private final Map<String,Object> root;

    public static RoiPlan create(LoadedImage img,boolean card,Map<String,Object> state,double pitch,double aspect,
                                 double angle,boolean horizontal,boolean alongX) {
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("format","ResolutionStudio.ROI");m.put("version",1);m.put("mode",card?"card":"edge");
        m.put("width",img.width());m.put("height",img.height());m.put("depth",img.original.getBitDepth());
        m.put("channels",img.original.getNChannels());m.put("slices",img.original.getNSlices());
        m.put("times",img.original.getNFrames());m.put("autoColor",img.colorModeAuto);
        m.put("frame",img.isAverage()?0:img.getFrame());m.put("frames",img.frames());
        m.put("color",img.colorMode);m.put("kind",img.colorKind);m.put("mask",img.visibleChannels);
        m.put("pitch",pitch);m.put("aspect",aspect);m.put("angle",card?angle:0);
        m.put("horizontal",horizontal);m.put("alongX",alongX);
        Map<String,Object> p=new LinkedHashMap<>();
        for(String field:(card?"tool line rect width sensitivity criterion threshold spec":"roi oversample hamming derivative rotate").split(" "))
            if(state.get(field)!=null)p.put(field,state.get(field));
        if(card)p.remove("line".equals(p.get("tool"))?"rect":"line");
        m.put("params",p);
        return new RoiPlan(m);
    }
    private static void require(boolean ok,String message){if(!ok)throw new IllegalArgumentException(message);}
    private static int integer(Map<String,Object> m,String key){
        double v=Json.num(m,key);require(v==(int)v,"方案参数无效 · "+key);return (int)v;
    }
    private RoiPlan(Map<String,Object> m){
        require(m!=null && "ResolutionStudio.ROI".equals(m.get("format")) && integer(m,"version")==1,"不支持的 ROI 方案");
        root=m; params=Json.obj(m,"params");require(params!=null,"方案缺少参数");
        card="card".equals(m.get("mode"));require(card || "edge".equals(m.get("mode")),"未知分析方法");
        width=integer(m,"width");height=integer(m,"height");depth=integer(m,"depth");
        frames=integer(m,"frames");frame=integer(m,"frame");color=integer(m,"color");kind=integer(m,"kind");
        channels=integer(m,"channels");slices=integer(m,"slices");times=integer(m,"times");
        for (String key:new String[]{"autoColor","horizontal","alongX"})
            require(m.get(key) instanceof Boolean, "方案缺少有效设置 · "+key);
        require(depth==8||depth==16||depth==24||depth==32,"方案图像位深无效");
        autoColor=Json.bool(m,"autoColor",false);
        int max=kind==LoadedImage.KIND_CHANNELS?channels:kind==LoadedImage.KIND_RGB?3:kind==LoadedImage.KIND_GRAY?0:1;
        require(channels>=1 && slices>=1 && times>=1 && (long)slices*times==frames
                && kind>=0 && kind<=LoadedImage.KIND_INVERTED && color>=0 && color<=max,"方案的通道或帧结构无效");
        mask=Json.str(m,"mask");pitch=Json.num(m,"pitch");aspect=Json.num(m,"aspect");angle=Json.num(m,"angle");
        require(m.get("mask")==null || mask!=null && kind==LoadedImage.KIND_CHANNELS && mask.length()==channels
                && mask.matches("[01]+") && mask.contains("1"),"方案可见通道无效");
        horizontal=Json.bool(m,"horizontal",false);alongX=Json.bool(m,"alongX",false);
        require(width>=3 && height>=3 && (long)width*height<Integer.MAX_VALUE && frames>=1 && frame>=0 && frame<=frames
                && (frame>0 || frames>1) && pitch>=0 && pitch<=resstudio.core.PixelPitch.MAX_UM/1000 && aspect>0 && Double.isFinite(aspect) && Math.abs(angle)<=90,
                "图像尺寸、帧号或标定无效");
        ViewTransform view=view();
        if(card){
            require("line".equals(params.get("tool")) || "rect".equals(params.get("tool")),"未知剖面工具");
            int w=integer(params,"width"),sens=integer(params,"sensitivity");
            double thr=Json.num(params,"threshold");
            require(w>=1 && w<=100000 && sens>=0 && sens<=2 && thr>=1 && thr<=90 && ("ctf".equals(params.get("criterion"))
                    || "contrast".equals(params.get("criterion"))),"线对参数无效");
            require(Json.str(params,"spec")!=null && LinePairAnalyzer.readSpec(Json.str(params,"spec")).ok(),"标称频率无效");
        }else{
            int os=integer(params,"oversample");
            require(os==2 || os==4 || os==8,"过采样倍数无效");
            for(String key:new String[]{"hamming","derivative","rotate"}) require(params.get(key) instanceof Boolean,"刃边设置不完整");
        }
        if(card && "line".equals(params.get("tool"))){
            double[] a=Json.nums(params,"line");
            require(a!=null && a.length==4,"请先绘制剖面线");
            for(int i=0;i<4;i++)require(a[i]>=0 && a[i]<=(i%2==0?view.viewW:view.viewH),"直线超出视图范围");
            line=new Line2D.Double(a[0],a[1],a[2],a[3]);box=null;
            require(line.getP1().distance(line.getP2())>=3,"剖面过短");
        } else {
            line=null;box=ProjectIO.rect(params,card?"rect":"roi");
            require(box!=null && box.width>=3 && box.height>=3 && new Rectangle(0,0,view.viewW,view.viewH).contains(box),"选区无效或超出图像范围");
        }
    }
    ViewTransform view(){return angle==0?ViewTransform.identity(width,height):ViewTransform.straightened(width,height,angle);}
    String criterion(){
        return ("ctf".equals(params.get("criterion"))?"CTF":"对比度")+" ≥ "
                +Exporter.percent(Json.num(params,"threshold"));
    }
    private String settings(){
        if(card)return criterion()+"    灵敏度 "+new String[]{"高","中","低"}[integer(params,"sensitivity")]
                +String.format(Locale.ROOT,"    视图旋转 %.2f°",angle)
                +"    标称频率 "+(Json.str(params,"spec").trim().isEmpty()?"未指定":LinePairAnalyzer.readSpec(Json.str(params,"spec")).values.length+" 组");
        return integer(params,"oversample")+" 倍过采样    Hamming 窗"+(Json.bool(params,"hamming",true)?"开":"关")
                +"    导数校正"+(Json.bool(params,"derivative",true)?"开":"关")
                +"    旋转计算"+(Json.bool(params,"rotate",false)?"开":"关");
    }
    public String description(){
        String geometry=line==null?String.format(Locale.ROOT,"ROI  (%d, %d)  %d × %d",box.x,box.y,box.width,box.height)
                : String.format(Locale.ROOT,"剖面  (%.1f, %.1f) → (%.1f, %.1f)   线宽 %d px",line.x1,line.y1,line.x2,line.y2,integer(params,"width"));
        return (card?"线对卡":"刃边 MTF")+"    "+width+" × "+height+"    "+depth+" 位    "+(frame==0?"平均 "+frames+" 帧":"第 "+frame+" 帧")
                +(channels>1?"    "+(color>0?"通道 "+color:"多通道合成"):"")
                +"\n"+geometry+"    "+(pitch>0?resstudio.core.Provenance.um(pitch)+" µm":"未标定")+"\n"+settings();
    }
    public void write(File file)throws IOException{
        ExportFiles.write(file,s->s.write(bytes()));
    }
    byte[] bytes(){return Json.write(root).getBytes(StandardCharsets.UTF_8);}
    public static RoiPlan read(File file)throws IOException{
        if(file.length()>524288)throw new IOException("方案文件过大");
        try{
            String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file.toPath()))).toString();
            return new RoiPlan(Json.obj(Json.parse(text.startsWith("\uFEFF")?text.substring(1):text)));
        } catch(java.nio.charset.CharacterCodingException ex){throw new IOException("方案编码无效，请使用 UTF-8。",ex);}
        catch(IllegalArgumentException ex){throw new IOException(ex.getMessage(),ex);}
    }
}
