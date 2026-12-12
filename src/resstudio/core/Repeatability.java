package resstudio.core;

import java.util.*;

/** Independent means and sample SDs for the two measured edge threshold frequencies. */
public final class Repeatability {
    private Repeatability() {}
    public static final String[] DETAIL = {"样品", "记录", "来源图像", "帧", "ROI (x y w h)", "方向", "倾角 (°)", "单位", "MTF10", "MTF20", "状态","方法","颜色处理","来源文件","质量提示","项目","条件","区域"};
    public static final String[] SUMMARY = {"样品", "方向", "单位", "记录数", "MTF10 有效 n", "MTF10 均值", "MTF10 样本标准差", "MTF20 有效 n", "MTF20 均值", "MTF20 样本标准差","方法","颜色处理","采集类型","项目","条件"};
    public static final String[] PER_FRAME = Arrays.copyOf(SUMMARY,SUMMARY.length+2);
    static { PER_FRAME[SUMMARY.length]="采集来源"; PER_FRAME[SUMMARY.length+1]="帧"; }

    private static String number(double v) { return Double.isFinite(v) ? String.format(Locale.US, "%.9g", v) : ""; }
    private static boolean physical(Measurement m) { return m.hasPixelSize() && m.result.prov != null && !m.result.prov.pixelUnconfirmed; }
    private static String unit(Measurement m) { return physical(m) ? "lp/mm" : "cycles/pixel"; }
    private static double value(Measurement m, double f) { return physical(m) ? f / m.pixelMm : f; }
    private static String direction(Measurement m) { return m.result.horizontalEdge ? "垂直" : "水平"; }
    private static String method(Measurement m) { return m.result.rotated() ? "实验性旋转" : "标准刃边"; }
    private static String color(Measurement m) { return m.result.prov!=null && m.result.prov.color!=null ? m.result.prov.color : "灰度"; }
    private static String frame(Measurement m) {
        if (m.result.prov!=null && m.result.prov.frame!=null) return m.result.prov.frame;
        return m.sourceFrame==0 ? "全帧平均" : m.sourceFrame>0 ? Integer.toString(m.sourceFrame) : "未记录";
    }
    private static double usable(Measurement m,double f) {
        MTFResult r=m.result;
        if (!r.rotated() && (r.veryFewPhases() || r.clusteredPhases())) return Double.NaN;
        if (r.rotated() && f >= .35) return Double.NaN;
        return value(m,f);
    }

    public static String[] detail(Measurement m, String status) {
        return new String[]{m.sampleName(), m.name, m.imageName, frame(m),
                m.roi.x+" "+m.roi.y+" "+m.roi.width+" "+m.roi.height, direction(m),
                number(m.result.rotated() ? m.result.originalAngleDeg : m.result.angleDeg), unit(m),
                number(value(m,m.result.mtf10)), number(value(m,m.result.mtf20)), status, method(m), color(m),
                m.source!=null && m.source.hasFile() ? m.source.pathToSave() : "", String.join("。",m.result.warnings),
                m.project, m.condition, m.region};
    }

    private static class Stats {
        int n;
        double mean, m2;
        void add(double x) {
            if (!Double.isFinite(x)) return;
            n++;
            double d = x - mean;
            mean += d / n; m2 += d * (x - mean);
        }
        String mean() { return n > 0 ? number(mean) : ""; }
        String sd() { return n > 1 ? number(Math.sqrt(Math.max(0,m2) / (n-1))) : ""; }
    }
    private static class Group {
        int count;
        Stats ten = new Stats(), twenty = new Stats();
        String image, frame;
        void add(double f10, double f20) { count++; ten.add(f10); twenty.add(f20); }
        String[] row(List<String> key) {
            return new String[]{key.get(0), key.get(1), key.get(2), Integer.toString(count),Integer.toString(ten.n),ten.mean(),ten.sd(),
                    Integer.toString(twenty.n),twenty.mean(),twenty.sd(),key.get(3),key.get(4),key.get(5),key.get(6),key.get(7)};
        }
    }
    public static List<String[]> summary(List<Measurement> records) {
        return tables(records).rois;
    }
    public static final class Tables {
        public final List<String[]> rois=new ArrayList<>(), frames=new ArrayList<>(), betweenFrames=new ArrayList<>();
    }
    public static Tables tables(List<Measurement> records) {
        Map<List<String>,Group> groups = new LinkedHashMap<>();
        Map<List<String>,Map<List<Object>,Group>> frames = new LinkedHashMap<>();
        for (Measurement m : records) {
            String kind=m.sourceFrame==0 ? "全帧平均" : m.sourceFrame>0 ? "单帧" : "帧未记录";
            List<String> key = Arrays.asList(m.sampleName(), direction(m), unit(m), method(m), color(m),kind,m.project,m.condition);
            double ten=usable(m,m.result.mtf10), twenty=usable(m,m.result.mtf20);
            groups.computeIfAbsent(key, k -> new Group()).add(ten,twenty);
            if (m.source==null || m.sourceFrame<0) continue;
            String identity=m.source.acquisitionId;
            // A path can be reused by a detector. The digest distinguishes successive exposures and recognises file copies.
            if (identity==null) identity=m.source.sha256();
            if (identity==null) continue;
            List<Object> shot=Arrays.asList(identity,m.sourceFrame);
            Group frame=frames.computeIfAbsent(key,k->new LinkedHashMap<>()).computeIfAbsent(shot,k->new Group());
            frame.image=m.source.hasFile() ? m.source.pathToSave() : m.imageName;
            frame.image+=" ["+identity+"]";
            frame.frame=frame(m);
            frame.add(ten,twenty);
        }
        Tables out=new Tables();
        for (Map.Entry<List<String>,Group> e : groups.entrySet()) {
            List<String> key=e.getKey();
            out.rois.add(e.getValue().row(key));
            if (!frames.containsKey(key)) continue;
            Group between=new Group();
            for (Group frame:frames.get(key).values()) {
                String[] row=Arrays.copyOf(frame.row(key),PER_FRAME.length);
                row[SUMMARY.length]=frame.image; row[SUMMARY.length+1]=frame.frame; out.frames.add(row);
                between.add(frame.ten.n>0 ? frame.ten.mean : Double.NaN,frame.twenty.n>0 ? frame.twenty.mean : Double.NaN);
            }
            out.betweenFrames.add(between.row(key));
        }
        return out;
    }
}
