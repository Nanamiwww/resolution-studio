package resstudio.io;

import resstudio.core.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** A self-contained report. SVG paths use only finite measured coordinates. */
public final class StudyReport {
    public String title="空间分辨率测试报告",operator="",device="",note="",software="";
    public Measurement edge;
    public CardRecord card;
    public final List<Measurement> edges=new ArrayList<>();
    public final List<CardRecord> cards=new ArrayList<>();
    private final StringBuilder html=new StringBuilder();
    private static String escape(String value){
        return SharePackage.safeText(value).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                .replace("\"","&quot;").replace("'","&#39;").replace("\n","<br>");
    }
    private static String n(double x){return Double.isFinite(x)?resstudio.core.Numbers.decimal(x,4):"—";}
    private void text(String value){html.append(escape(value));}
    private void add(String content){html.append(content);}
    private void row(boolean header,String... parts) {
        String tag=header?"th":"td";add("<tr>");
        for(String s:parts){add("<"+tag+">");text(s);add("</"+tag+">");}
        add("</tr>");
    }
    private void line(String key,String value){
        if(value==null || value.trim().isEmpty())return;
        add("<p><b>");text(key);add("</b>　");text(value);add("</p>");
    }
    private void metrics(String... parts){
        add("<div class='metrics'>");
        for(int i=0;i<parts.length;i+=2){add("<div>");text(parts[i]);add("<strong>");text(parts[i+1]);add("</strong></div>");}
        add("</div>");
    }
    private void curve(String metric,String unit,double[] x,double[] y,double scale,double xmax,double thresholdPercent,boolean markers) {
        if(x==null || y==null || x.length==0 || x.length!=y.length || !(xmax>0) || !Double.isFinite(xmax))return;
        double ymax=1.0,ymin=0;
        for(int i=0;i<x.length;i++)if(x[i]*scale<=xmax && Double.isFinite(y[i])){
            if(y[i]>1)ymax=Math.max(ymax,y[i]*1.05);
            ymin=Math.min(ymin,y[i]*1.05);
        }
        add("<svg viewBox='0 0 720 228' role='img' aria-label='");text(metric);add("'><g font-size='12' fill='#415673'>");
        add("<text transform='translate(13 100) rotate(-90)' text-anchor='middle'>");text(metric);add("</text>");
        for(int i=0;i<=4;i++){
            int py=18+41*i;
            add("<path fill='none' stroke='#e0e6ef' d='M58 "+py+"H691'/><text x='50' y='"+(py+4)+"' text-anchor='end'>");
            add(String.format(Locale.ROOT,"%.2f",ymax-(ymax-ymin)*i/4));add("</text>");
            add("<text x='"+(58+158*i)+"' y='201' text-anchor='middle'>"+String.format(Locale.ROOT,"%.3f",xmax*i/4)+"</text>");
        }
        add("<text x='375' y='223' text-anchor='middle'>空间频率 (");text(unit);add(")</text>");
        double yy=18+164*(ymax-thresholdPercent/100)/(ymax-ymin);
        add("<path stroke='#ae530b' stroke-dasharray='6 4' d='M58 "+n(yy)+"H691'/><text x='687' y='"+n(yy-4)+"' text-anchor='end' fill='#9d4700'>");
        text(Exporter.percent(thresholdPercent));add("</text></g>");
        StringBuilder path=new StringBuilder();boolean gap=true;
        for(int i=0;i<x.length;i++){
            if(!Double.isFinite(x[i]) || !Double.isFinite(y[i]) || x[i]<0 || x[i]*scale>xmax){gap=true;continue;}
            String px=n(58+632*x[i]*scale/xmax),py=n(18+164*(ymax-y[i])/(ymax-ymin));
            path.append(gap?"M":"L").append(px).append(' ').append(py);gap=false;
            if(markers)add("<circle fill='#2458d4' cx='"+px+"' cy='"+py+"' r='3.6'/>");
        }
        add("<path fill='none' stroke='#2458d4' stroke-width='2.6' d='"+path+"'/></svg>");
    }
    private void edge(Measurement m,boolean current){
        MTFResult r=m.result;
        boolean physical=r.hasPixelSize();
        String unit=physical?"lp/mm":"cycles/pixel";
        double scale=physical?1/r.pixelSizeMm:1;
        add("<section><small>");text(current?"当前选区  /  刃边 MTF":"已保存  /  刃边 MTF");
        add("</small><h2>");text(m.name);add("</h2>");line("标签",m.labels().describe());
        String frame=r.prov==null?null:r.prov.frame;
        line("来源",m.imageName+(frame==null?"":"  ·  "+frame)+"  ·  ROI ("+m.roi.x+", "+m.roi.y+")  "+m.roi.width+" × "+m.roi.height+" px");
        metrics("MTF20  ("+unit+")",n(r.mtf20*scale),"MTF10  ("+unit+")",n(r.mtf10*scale),"奈奎斯特处 MTF",n(r.mtfAtNyquist),"刃边倾角",n(r.rotated()?r.originalAngleDeg:r.angleDeg)+"°");
        line("判定",Exporter.edgeStatus(r));
        if (m.settings!=null)line("计算",(r.horizontalEdge?"垂直向":"水平向")+" · "+m.settings.oversample+" 倍过采样 · Hamming 窗"+(m.settings.hammingWindow?"开启":"关闭")+" · 导数校正"+(m.settings.derivativeCorrection?"开启":"关闭"));
        line("标定",r.prov==null?(physical?Provenance.um(r.pixelSizeMm)+" µm":"未标定"):r.prov.pixelText());
        if(r.prov!=null){line("颜色处理",r.prov.color);line("数值转换",r.prov.values);}
        warning(String.join("。",r.warnings));
        line("说明",String.join("。",r.infos));
        if(m.source!=null){
            if(m.source.problem())warning("来源文件核对 · "+m.source.stateText());
            else line("来源核对",m.source.stateText());
            line("记录时 SHA-256",m.source.sha256());
        }
        if(current || edges.size()<=10){
            line("MTF 曲线","横轴显示至奈奎斯特频率");
            curve("MTF",unit,r.freq,r.mtf,scale,.5*scale,20,false);
        }
        add("</section>");
    }
    private void warning(String value){
        if(value!=null&&!value.trim().isEmpty()){add("<p class='warn'>");text(value);add("</p>");}
    }
    private void card(CardRecord c,boolean current){
        add("<section><small>");text((current?"当前剖面":"已保存")+"  /  "+c.criterion);add("</small><h2>");text(c.name);add("</h2>");
        line("标签",c.labels);
        line("来源",c.image+"  ·  "+c.frame+"  ·  "+c.text("time"));
        metrics("判定结果 ("+c.unit+")",c.limit,"最高达标 ("+c.unit+")",n(c.passing),"最高识别 ("+c.unit+")",n(c.highest),"参照组 ("+c.unit+")",c.reference);
        line("判定",c.kind);line("记录时 SHA-256",c.text("sha256"));warning(c.notes);
        if(c.frequency.length>0 && (current||cards.size()<=10))
            curve(c.metric,c.unit,c.frequency,c.modulation,1,c.frequency[c.frequency.length-1]*1.06,c.thresholdPercent,true);
        Map<String,Object> state=c.state(false);
        if(!state.containsKey("basis")){
            add("<div class='detail'>");text(c.details);add("</div></section>");
            return;
        }
        add("<div class='detail'>");
        line("判定依据",c.text("basis"));
        line("剖面",c.profileSettings);
        Provenance prov=ProjectIO.provenance(Json.obj(state,"provenance"));
        double pitch=Json.num(state,"pitch");
        if(prov!=null){
            line("标定",prov.pixelText());
            line("颜色处理",prov.color);line("数值转换",prov.values);
        }
        if(pitch>0 && (prov==null || prov.nonSquare()))line("垂直条纹方向",n(pitch*1000)+" µm/px");
        add("</div><table><thead>");
        row(true,"频率 ("+c.unit+")","峰值 / 谷值","对比度 (%)","CTF (%)","分组状态");
        add("</thead><tbody>");
        for(Object raw:c.points()){
            Map<String,Object> p=Json.obj(raw);
            String status=Json.bool(p,"excluded",false)?"未计入":Json.bool(p,"reference",false)?"参照组":"计入";
            if(Json.bool(p,"manual",false))status+=" · 手动";
            if(Json.bool(p,"anchor",false))status+=" · 已改标称";
            String note=Json.str(p,"note");
            if(note!=null && !note.trim().isEmpty())status+=" · "+note;
            row(false,n(Json.num(p,"f")),shortValue(Json.num(p,"peak"))+" / "+shortValue(Json.num(p,"valley")),
                    shortValue(Json.num(p,"contrast")*100),shortValue(Json.num(p,"ctf")*100),status);
        }
        add("</tbody></table></section>");
    }
    private static String shortValue(double v){
        return Double.isFinite(v)?String.format(Locale.ROOT,"%.2f",v):"—";
    }

    public String render(Progress job){
        if(edge==null && card==null && edges.isEmpty() && cards.isEmpty())throw new IllegalArgumentException("所选范围内没有测量结果");
        html.setLength(0);
        add("<!doctype html><html lang='zh-CN'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>");
        add("<meta http-equiv='Content-Security-Policy' content=\"default-src 'none';style-src 'unsafe-inline'\"><title>");text(title);
        add("</title><style>*{box-sizing:border-box}body{margin:0;color:#182941;background:#f1f4f8;font:14px/1.6 'Segoe UI','Microsoft YaHei',sans-serif}main{max-width:920px;margin:auto;background:white;padding:5%}h1,h2{line-height:1.35;margin:8px 0 15px;overflow-wrap:anywhere}h1{font-size:30px}h2{font-size:21px}small{color:#2458d4;letter-spacing:.8px;font-weight:700;font-size:13px}header{border-top:4px solid #2458d4;padding-top:18px}section{border-top:1px solid #cdd8e7;padding:26px 0 8px;margin-top:24px}p{margin:6px 0;overflow-wrap:anywhere}b{font-weight:600}.metrics{display:grid;grid-template-columns:repeat(4,1fr);gap:12px;margin:18px 0}.metrics div{border-radius:8px;background:#f0f4fb;color:#40526e;padding:11px;font-size:12px;overflow-wrap:anywhere}strong{font-size:18px;color:#102b54;display:block}strong,table{font-variant-numeric:tabular-nums}svg{width:100%}.warn{background:#fff6e5;padding:12px;color:#784104}.detail,footer{font-size:12px;color:#425672;overflow-wrap:anywhere}table{table-layout:fixed;border-collapse:collapse;width:100%;font-size:12px}td,th{overflow-wrap:anywhere;text-align:left;border-bottom:1px solid #dce4ef;padding:8px 4px}th{color:#425672}footer{margin-top:30px}@media(max-width:640px){.metrics{grid-template-columns:1fr 1fr}}@page{size:A4;margin:14mm}@media print{body,main{background:white;padding:0;font:9pt/1.35 'Microsoft YaHei',sans-serif}h2,section,svg,tr,.metrics{break-inside:avoid}h2{break-after:avoid;font-size:14pt;margin:4px 0 8px}footer{margin-top:8px}section{margin-top:12px;padding:14px 0 0}table,.detail,footer{font-size:8.5pt}td,th{padding:4px}p{margin:4px 0}svg{max-height:172px}.metrics{margin:10px 0}.metrics div{padding:8px;border:1px solid #dce4ef}*{print-color-adjust:exact}}</style></head><body><main><header><small>");
        text(software);add("</small><h1>");text(title);add("</h1>");
        line("报告时间",new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z").format(new Date()));
        line("测量人",operator);line("仪器",device);line("备注",note);
        line("测量范围",(edge==null && card==null?"":"当前测量 1 项    ")+"已保存刃边 "+edges.size()+" 条    已保存线对 "+cards.size()+" 条");
        add("</header>");job.step(8,"整理当前测量");
        if(edge!=null)edge(edge,true);
        if(card!=null)card(card,true);
        int total=edges.size()+cards.size(),i=0;
        if(edges.size()>1){
            add("<section><h2>刃边对比</h2><table>");row(true,"记录","方向","单位","MTF20","MTF10","质量");
            for(Measurement m:edges){
                MTFResult r=m.result;double scale=r.hasPixelSize()?1/r.pixelSizeMm:1;
                row(false,m.name,r.horizontalEdge?"垂直":"水平",r.hasPixelSize()?"lp/mm":"cycles/pixel",n(r.mtf20*scale),n(r.mtf10*scale),Exporter.edgeStatus(r));
            }
            add("</table></section>");
        }
        for(Measurement m:edges){job.step(15+80*i++/total,"整理刃边记录");edge(m,false);}
        if(cards.size()>1){
            add("<section><h2>线对对比</h2><table>");row(true,"记录","判据","单位","结果","判定类型","参照组");
            for(CardRecord r:cards)row(false,r.name,r.criterion,r.unit,r.limit,r.kind,r.reference);
            add("</table></section>");
        }
        for(CardRecord r:cards){job.step(15+80*i++/total,"整理线对记录");card(r,false);}
        add("<footer>— 表示无有效值或未找到交点。校验值来自测量记录。来源状态以最近一次核对为准，导出时未重读原图。");
        if(edges.size()>10 || cards.size()>10)add("<br>保存记录超过 10 条的模式仅显示当前曲线，仍列出全部数值与质量提示。");
        add("</footer></main></body></html>");
        return html.toString();
    }
    public void write(File target,Progress job)throws IOException{
        String result=render(job);
        ExportFiles.write(target,out->{out.write(result.getBytes(StandardCharsets.UTF_8));job.step(100,"完成报告");});
    }
}
