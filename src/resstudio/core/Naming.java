package resstudio.core;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** The analysis identity is separate from the source file and from any particular legend. */
public final class Naming {
    public static final String DEFAULT_RECORD = "{序号} · {标识} · {区域} · {方向}";
    public static final String DEFAULT_FILE = "{项目}_{标识}_{区域}_{类型}";
    public final String project, sample, condition, edgeRegion, cardRegion, recordPattern, filePattern;

    public Naming(String project, String sample, String condition, String edgeRegion, String cardRegion,
                  String recordPattern, String filePattern) {
        this.project = label(project);
        this.sample = label(sample);
        this.condition = label(condition);
        this.edgeRegion = label(edgeRegion);
        this.cardRegion = label(cardRegion);
        this.recordPattern = validate(recordPattern, Target.RECORD);
        this.filePattern = validate(filePattern, Target.FILE);
    }

    public Labels labels(boolean card) {
        return new Labels(project, sample, condition, card ? cardRegion : edgeRegion);
    }

    public static final class Labels {
        public final String project, sample, condition, region;
        public Labels(String project, String sample, String condition, String region) {
            this.project = label(project);
            this.sample = label(sample);
            this.condition = label(condition);
            this.region = label(region);
        }
        public String describe() {
            StringJoiner parts = new StringJoiner("   ·   ");
            if (!project.isEmpty()) parts.add("项目 " + project);
            if (!sample.isEmpty()) parts.add("样品 " + sample);
            if (!condition.isEmpty()) parts.add("条件 " + condition);
            if (!region.isEmpty()) parts.add("区域 " + region);
            return parts.toString();
        }
    }

    public static String label(String value) {
        if (value == null) return "";
        return value.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ").trim();
    }

    public static String key(String text) {
        return Normalizer.normalize(label(text), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    public static String stem(String image) {
        String s = label(image);
        int dot = s.lastIndexOf('.');
        return dot > 0 ? s.substring(0, dot) : s;
    }

    public enum Target { RECORD, FILE, BATCH }
    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]+)\\}");
    private static final Pattern SEP = Pattern.compile("[ _·\\-]+");
    private static final List<String> COMMON = Arrays.asList("项目", "样品", "条件", "区域", "图像", "标识", "方向", "帧", "日期", "时间");
    public static final Naming DEFAULT = new Naming("", "", "", "", "", DEFAULT_RECORD, DEFAULT_FILE);
    public static List<String> tokens(Target target) {
        List<String> names = new ArrayList<>(COMMON);
        names.add(0, target == Target.FILE ? "类型" : "序号");
        if (target == Target.BATCH) names.add(0, "原名");
        return names;
    }

    public static String validate(String pattern, Target target) {
        String p = label(pattern);
        if (p.isEmpty()) throw new IllegalArgumentException("请填写命名模板");
        if (p.length() > 180) throw new IllegalArgumentException("模板过长，请控制在 180 个字符内");
        List<String> names = tokens(target);
        Matcher m = TOKEN.matcher(p);
        while (m.find()) if (!names.contains(m.group(1)))
            throw new IllegalArgumentException("此处不支持 " + m.group() + "，请从右侧插入字段");
        if (m.replaceAll("").matches(".*[{}].*")) throw new IllegalArgumentException("请检查模板中的花括号");
        return p;
    }

    /** A render uses just one time and does not evaluate braces or replace separators inside user data. */
    public static final class Context {
        private final Map<String, String> values = new HashMap<>();

        public Context(Labels labels, String image, int frame, String direction, long time) {
            String stem = stem(image);
            values.put("图像", stem);
            values.put("项目", labels.project);
            values.put("样品", labels.sample);
            values.put("条件", labels.condition);
            values.put("区域", labels.region);
            values.put("方向", label(direction));
            values.put("帧", frame == 0 ? "平均" : frame < 0 ? "" : "F" + number(frame));
            String identity = labels.sample.isEmpty() ? stem : labels.sample;
            values.put("标识", labels.condition.isEmpty() ? identity : identity + "_" + labels.condition);
            LocalDateTime local = LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault());
            values.put("日期", local.format(DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)));
            values.put("时间", local.format(DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT)));
        }

        public static Context of(Measurement m) {
            return new Context(m.labels(), m.imageName, m.sourceFrame, direction(m.result), m.time);
        }

        public static String direction(MTFResult result) {
            if (result == null) return "";
            return (result.horizontalEdge ? "垂直向" : "水平向") + (result.rotated() ? "（旋转）" : "");
        }

        private static String number(long n) { return String.format(Locale.ROOT, "%03d", n); }

        public String record(String pattern, long index, String original) {
            values.put("序号", number(index));
            values.put("原名", label(original));
            String s = expand(validate(pattern, original == null ? Target.RECORD : Target.BATCH));
            if (s.isEmpty()) throw new IllegalArgumentException("生成的名称为空，请补全字段或插入序号");
            if (s.length() > 512) throw new IllegalArgumentException("记录名过长，请缩短模板或字段");
            return s;
        }

        public String file(String pattern, String type, String extension) {
            values.put("类型", type);
            String p = validate(pattern, Target.FILE);
            String name = expand(p.contains("{类型}") ? p : p + "_{类型}");
            return safeStem(name) + extension;
        }

        private String expand(String p) {
            Matcher m = TOKEN.matcher(p);
            StringBuilder out = new StringBuilder();
            int end = 0;
            while (m.find()) {
                String gap = p.substring(end, m.start());
                String value = values.get(m.group(1));
                if (!SEP.matcher(gap).matches() || (!value.isEmpty() && out.length() > 0)) out.append(gap);
                out.append(value);
                end = m.end();
            }
            return out.append(p.substring(end)).toString().trim();
        }
    }

    /** A name is a leaf, never a path. Keep distinguishing suffixes and the export type on long names. */
    public static String safeStem(String name) {
        String s = label(name).replaceAll("[\\\\/:*?\"<>|]", "_").replaceAll("^[. ]+|[. ]+$", "");
        if (s.isEmpty()) s = "result";
        if (s.matches("(?i)(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³]) *(\\..*)?")) s = "_" + s;
        if (s.length() > 112 || s.getBytes(StandardCharsets.UTF_8).length > 220) {
            CRC32 crc = new CRC32();
            crc.update(s.getBytes(StandardCharsets.UTF_8));
            int a = 40, b = s.length() - 24;
            if (Character.isLowSurrogate(s.charAt(a))) a--;
            if (Character.isLowSurrogate(s.charAt(b))) b++;
            s = s.substring(0, a) + "_" + Long.toHexString(crc.getValue()) + "_" + s.substring(b);
        }
        return s;
    }

    public static String unique(String name, Set<String> used) {
        String choice = name;
        for (int i = 2; !used.add(key(choice)); i++) choice = name + " (" + i + ")";
        return choice;
    }
}
