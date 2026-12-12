package resstudio.io;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON for project files: objects become {@code Map<String, Object>} (insertion order kept), arrays
 * {@code List<Object>}, numbers {@code Double}, plus String, Boolean and null. NaN and infinities are written as
 * null (JSON has no such numbers) and read back as NaN by {@link #num}.
 */
public final class Json {
    private Json() {}

    // ------------------------------------------------------------------ writing

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v, 0);
        sb.append('\n');
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v, int indent) {
        if (v == null) sb.append("null");
        else if (v instanceof String) str(sb, (String) v);
        else if (v instanceof Boolean) sb.append(v.toString());
        else if (v instanceof Number) number(sb, ((Number) v).doubleValue(), v instanceof Integer || v instanceof Long);
        else if (v instanceof double[]) {
            double[] a = (double[]) v;
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); number(sb, a[i], false); }
            sb.append(']');
        } else if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            if (m.isEmpty()) { sb.append("{}"); return; }
            sb.append("{\n");
            int k = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                pad(sb, indent + 1);
                str(sb, String.valueOf(e.getKey()));
                sb.append(": ");
                write(sb, e.getValue(), indent + 1);
                if (++k < m.size()) sb.append(',');
                sb.append('\n');
            }
            pad(sb, indent);
            sb.append('}');
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            boolean flat = true;
            for (Object o : l) if (o instanceof Map || o instanceof List || o instanceof double[]) { flat = false; break; }
            if (flat) {
                sb.append('[');
                for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append(", "); write(sb, l.get(i), indent); }
                sb.append(']');
                return;
            }
            sb.append("[\n");
            for (int i = 0; i < l.size(); i++) {
                pad(sb, indent + 1);
                write(sb, l.get(i), indent + 1);
                if (i < l.size() - 1) sb.append(',');
                sb.append('\n');
            }
            pad(sb, indent);
            sb.append(']');
        } else str(sb, v.toString());
    }

    private static void pad(StringBuilder sb, int n) { for (int i = 0; i < n; i++) sb.append("  "); }

    private static void number(StringBuilder sb, double d, boolean integer) {
        if (Double.isNaN(d) || Double.isInfinite(d)) { sb.append("null"); return; }
        if (integer || d == Math.rint(d) && Math.abs(d) < 1e15) sb.append((long) d);
        else sb.append(Double.toString(d));                  // shortest text that reads back to the same double
    }

    private static void str(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ reading

    public static Object parse(String s) throws IOException {
        Parser p = new Parser(s);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i < s.length()) throw p.err("多余的内容");
        return v;
    }

    private static final class Parser {
        final String s;
        int i, depth;
        Parser(String s) { this.s = s; }

        IOException err(String what) { return new IOException("项目文件格式不对（第 " + (i + 1) + " 个字符：" + what + "）"); }

        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        Object value() throws IOException {
            if (i >= s.length()) throw err("意外结束");
            char c = s.charAt(i);
            if (c == '{' || c == '[') {
                if (++depth > 64) throw err("嵌套层数超出限制");
                try { return c == '{' ? object() : array(); }
                finally { depth--; }
            }
            if (c == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            if (c == '-' || c >= '0' && c <= '9') return number();
            throw err("无法识别的字符 " + c);
        }

        Map<String, Object> object() throws IOException {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            i++;
            ws();
            if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
            while (true) {
                ws();
                if (i >= s.length() || s.charAt(i) != '"') throw err("缺少名称");
                String k = string();
                if (m.containsKey(k)) throw err("字段重复");
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw err("缺少冒号");
                i++;
                ws();
                m.put(k, value());
                ws();
                if (i >= s.length()) throw err("意外结束");
                if (s.charAt(i) == ',') { i++; continue; }
                if (s.charAt(i) == '}') { i++; return m; }
                throw err("缺少逗号");
            }
        }

        List<Object> array() throws IOException {
            List<Object> l = new ArrayList<Object>();
            i++;
            ws();
            if (i < s.length() && s.charAt(i) == ']') { i++; return l; }
            while (true) {
                ws();
                l.add(value());
                ws();
                if (i >= s.length()) throw err("意外结束");
                if (s.charAt(i) == ',') { i++; continue; }
                if (s.charAt(i) == ']') { i++; return l; }
                throw err("缺少逗号");
            }
        }

        String string() throws IOException {
            StringBuilder sb = new StringBuilder();
            i++;
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw err("字符串包含未转义的控制字符");
                if (c != '\\') { sb.append(c); continue; }
                if (i >= s.length()) break;
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw err("转义不完整");
                        int code = 0;
                        for (int j = 0; j < 4; j++) {
                            char ch = s.charAt(i + j);
                            int digit = Character.digit(ch, 16);
                            if (digit < 0 || ch > 127) throw err("无效的 Unicode 转义");
                            code = code * 16 + digit;
                        }
                        sb.append((char) code);
                        i += 4;
                        break;
                    case '"': case '/': case '\\': sb.append(e); break;
                    default: throw err("无效的转义字符");
                }
            }
            throw err("字符串没有结束");
        }

        void digits() throws IOException {
            int start = i;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
            if (i == start) throw err("数字格式无效");
        }

        Double number() throws IOException {
            int st = i;
            if (s.charAt(i) == '-') i++;
            if (i < s.length() && s.charAt(i) == '0') i++;
            else digits();
            if (i < s.length() && s.charAt(i) == '.') { i++; digits(); }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                digits();
            }
            try { return Double.valueOf(s.substring(st, i)); } catch (NumberFormatException ex) { throw err("数字不对"); }
        }
    }

    // ------------------------------------------------------------------ typed access

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object o) { return o instanceof Map ? (Map<String, Object>) o : null; }

    public static Map<String, Object> obj(Map<String, Object> m, String k) { return m == null ? null : obj(m.get(k)); }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return o instanceof List ? (List<Object>) o : null;
    }

    /** the number under k; NaN when it is missing, null (written for NaN) or not finite (e.g. a hand-edited 1e999) */
    public static double num(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return finite(o);
    }

    private static double finite(Object o) {
        if (!(o instanceof Number)) return Double.NaN;
        double d = ((Number) o).doubleValue();
        return Double.isInfinite(d) ? Double.NaN : d;
    }

    public static double num(Map<String, Object> m, String k, double def) {
        double v = num(m, k);
        return Double.isNaN(v) ? def : v;
    }

    public static int integer(Map<String, Object> m, String k, int def) {
        double v = num(m, k);
        return Double.isNaN(v) ? def : (int) Math.round(v);
    }

    public static boolean bool(Map<String, Object> m, String k, boolean def) {
        Object o = m == null ? null : m.get(k);
        return o instanceof Boolean ? (Boolean) o : def;
    }

    public static String str(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return o instanceof String ? (String) o : null;
    }

    /** numbers of an array; null entries become NaN; null when there is no array */
    public static double[] nums(Map<String, Object> m, String k) {
        List<Object> l = list(m, k);
        if (l == null) return null;
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = finite(l.get(i));
        return a;
    }

    public static List<String> strings(Map<String, Object> m, String k) {
        List<Object> l = list(m, k);
        List<String> out = new ArrayList<String>();
        if (l != null) for (Object o : l) if (o instanceof String) out.add((String) o);
        return out;
    }
}
