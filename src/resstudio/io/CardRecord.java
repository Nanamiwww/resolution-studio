package resstudio.io;

import resstudio.core.*;
import resstudio.core.LinePairAnalyzer.Group;
import resstudio.core.LinePairAnalyzer.Result;
import java.io.IOException;
import java.util.*;

/** A frozen card measurement. The mutable analyzer is never retained or re-evaluated for history. */
public final class CardRecord {
    private final Map<String,Object> data;
    public final String name, image, frame, criterion, metric, unit, limit, kind, reference, notes, details, labels, profileSettings;
    public final double[] frequency, modulation;
    public final double threshold, highest, passing;
    final double thresholdPercent;  // persisted in percent, before conversion to a fraction
    public boolean visible;

    public static CardRecord capture(String name, String image, String frame, Naming.Labels labels, Result r,
            double pitch, String criterion, Map<String,Object> setup, double angle, String sha) {
        if (r == null || r.groups.isEmpty()) throw new IllegalArgumentException("请先识别线组");
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("id",UUID.randomUUID().toString());
        m.put("time",new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        m.put("name",name); m.put("image",image); m.put("frame",frame == null ? "单帧" : frame);
        m.put("project",labels.project); m.put("sample",labels.sample); m.put("condition",labels.condition); m.put("region",labels.region);
        m.put("sha256",sha); m.put("angle",angle);
        m.put("settings",setup);
        m.put("profileWidth",r.profile.width);m.put("alongX",r.profile.alongX);
        String unit = r.lpUnits ? "lp/mm" : "cycles/pixel";
        m.put("unit",unit); m.put("metric",r.byContrast ? "对比度" : "CTF");
        m.put("criterion",criterion); m.put("pitch",pitch);
        m.put("limit",r.limitDisplay()); m.put("kind",Exporter.lpStatus(r));
        m.put("basis",r.limitText(unit));
        m.put("highest",r.highest); m.put("passing",r.highestPassing);
        m.put("reference",r.reference == null ? "—" : (r.reference.refLocked ? "手动 " : "自动 ") + num(r.reference.freq));
        m.put("notes",String.join("。",r.allWarnings()));
        m.put("summary",Exporter.lpSummary(r,pitch,image,criterion));
        m.put("provenance",r.prov == null ? null : ProjectIO.provenance(r.prov));
        List<Object> points = new ArrayList<>();
        for (Group g : r.groups) {
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("f",g.freq); row.put("ctf",g.ctf); row.put("contrast",g.contrast);
            row.put("peak",g.meanMax); row.put("valley",g.meanMin);
            row.put("excluded",g.excluded()); row.put("manual",g.manual); row.put("anchor",g.nominalByUser);
            row.put("nominal",g.nominalLpMm); row.put("note",g.noteText()); row.put("reference",g == r.reference);
            row.put("start",g.startPos); row.put("end",g.endPos); row.put("swing",g.swing);
            points.add(row);
        }
        m.put("points",points); m.put("visible",true);
        try { return new CardRecord(Json.obj(Json.parse(Json.write(m)))); }
        catch (IOException ex) { throw new IllegalArgumentException("线对记录无效",ex); }
    }

    private static String num(double n) {
        return Double.isFinite(n) ? String.format(Locale.ROOT,"%.4f",n).replaceAll("0+$","").replaceAll("\\.$","") : "—";
    }
    public String text(String k) { String v=Json.str(data,k); return v == null ? "" : v; }
    public List<Object> points() { return Collections.unmodifiableList(Json.list(data,"points")); }
    public boolean matches(boolean ctf, boolean physical) {
        return metric.equals(ctf ? "CTF" : "对比度") && unit.equals(physical ? "lp/mm" : "cycles/pixel");
    }
    public String legend() { return name + " · " + criterion; }
    public String summary() { return text("summary"); }
    public String setupText() { return Json.write(Json.obj(data,"settings")); }
    public String geometry() {
        Map<String,Object> m=Json.obj(data,"settings");
        double[] coords=Json.nums(m,"line".equals(Json.str(m,"tool")) ? "line" : "rect");
        if (coords==null || coords.length!=4) return "—";
        return ("line".equals(Json.str(m,"tool")) ? "直线 " : "矩形 ")
                + num(coords[0])+", "+num(coords[1])+" / "+num(coords[2])+", "+num(coords[3]);
    }
    private CardRecord(Map<String,Object> m) throws IOException {
        data=m;
        if (m==null || text("id").isEmpty() || text("name").isEmpty() || Json.list(m,"points")==null ||
                Json.list(m,"points").isEmpty() || Json.obj(m,"settings")==null) throw new IOException("线对记录不完整");
        name=text("name"); image=text("image"); frame=text("frame"); criterion=text("criterion");
        metric=text("metric"); unit=text("unit"); limit=text("limit"); kind=text("kind"); reference=text("reference");
        notes=text("notes"); visible=Json.bool(m,"visible",true);
        highest=Json.num(m,"highest"); passing=Json.num(m,"passing");
        labels=new Naming.Labels(text("project"),text("sample"),text("condition"),text("region")).describe();
        Map<String,Object> setup=Json.obj(m,"settings");
        thresholdPercent=Json.num(setup,"threshold");
        threshold=thresholdPercent/100;
        if (!(threshold>0 && threshold<=1) || !("CTF".equals(metric)||"对比度".equals(metric))
                || !("lp/mm".equals(unit)||"cycles/pixel".equals(unit))) throw new IOException("线对判据或单位无效");
        List<double[]> sorted=new ArrayList<>();
        for (Object raw:points()) {
            Map<String,Object> row=Json.obj(raw);
            if(row==null || !row.containsKey("ctf") || !row.containsKey("contrast") || !row.containsKey("f"))
                throw new IOException("线对分组数据不完整");
            double f=Json.num(row,"f"), v=Json.num(row,"CTF".equals(metric) ? "ctf" : "contrast");
            if (!Json.bool(row,"excluded",false) && Double.isFinite(f) && f>0 && Double.isFinite(v)) sorted.add(new double[]{f,v});
        }
        sorted.sort(Comparator.comparingDouble(p -> p[0]));
        frequency=new double[sorted.size()]; modulation=new double[frequency.length];
        for(int i=0;i<frequency.length;i++) { frequency[i]=sorted.get(i)[0]; modulation[i]=sorted.get(i)[1]; }
        List<Object> edits=Json.list(setup,"edits");
        int sens=Json.integer(setup,"sensitivity",1);
        boolean rect="rect".equals(Json.str(setup,"tool"));
        String profile=rect?(Json.bool(m,"alongX",false)?"水平":"垂直")+"剖面，平均宽度 ":"线宽 ";
        int actual=Json.integer(m,"profileWidth",rect?0:Json.integer(setup,"width",1));
        profileSettings=geometry()+"    "+(actual>0?profile+actual+" px    ":"")+"视图旋转 "+num(Json.num(m,"angle"))+"°\n"
                +"灵敏度 "+(sens==0?"高":sens==2?"低":"中")+"    手动调整 "+(edits==null?0:edits.size())+" 项\n"
                +"标称频率  "+(Json.str(setup,"spec")==null || Json.str(setup,"spec").isEmpty()?"未指定":Json.str(setup,"spec"));
        details=text("time")+"    "+frame+"\n"+(labels.isEmpty() ? "" : labels+"\n")
                +profileSettings+"\n参照组 "+reference+" "+unit+"\n"
                +(text("sha256").isEmpty()?"":"SHA-256  "+text("sha256")+"\n")+"\n"+summary();
    }

    public Map<String,Object> state(boolean light) {
        Map<String,Object> s=light ? new LinkedHashMap<>() : new LinkedHashMap<>(data);
        s.put("id",text("id")); s.put("visible",visible);
        return s;
    }
    public static List<CardRecord> read(Map<String,Object> root) throws IOException {
        List<CardRecord> out=new ArrayList<>();
        if (!root.containsKey("cardHistory")) return out;
        Map<String,Object> hist=Json.obj(root,"cardHistory");
        if (hist==null || Json.integer(hist,"version",0)!=1 || Json.list(hist,"saved")==null)
            throw new IOException("线对历史记录格式无效或版本不受支持");
        Set<String> ids=new HashSet<>();
        for (Object raw:Json.list(hist,"saved")) {
            CardRecord r=new CardRecord(Json.obj(raw));
            if (!ids.add(r.text("id"))) throw new IOException("线对记录 ID 重复");
            out.add(r);
        }
        return out;
    }
    public static Map<String,Object> state(List<CardRecord> records, boolean light) {
        Map<String,Object> h=new LinkedHashMap<>();
        List<Object> saved=new ArrayList<>();
        for(CardRecord r:records) saved.add(r.state(light));
        h.put("version",1); h.put("saved",saved);
        return h;
    }
}
