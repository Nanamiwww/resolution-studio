package resstudio.ui;

import resstudio.core.Naming;
import resstudio.io.Json;
import java.io.IOException;
import java.util.*;
import java.util.prefs.Preferences;

/** A per-dialog draft. Only the two patterns are retained, never current sample identities. */
final class NamingPresets {
    private static final String KEY = "namingPresets.v1";
    private final Preferences prefs;
    private final String initial;
    private final Map<String, Naming> items = new LinkedHashMap<>();
    private boolean damaged, changed;

    NamingPresets(Preferences prefs) {
        this.prefs = prefs;
        initial = prefs.get(KEY, "{}");
        try {
            Map<String,Object> root = Json.obj(Json.parse(initial));
            if (root == null) throw new IOException();
            for (String name : root.keySet()) {
                Map<String,Object> p = Json.obj(root,name);
                if (p == null || name.isEmpty() || !name.equals(normalize(name))) throw new IOException();
                items.put(name, patterns(Json.str(p,"record"), Json.str(p,"file")));
            }
        } catch (IOException | IllegalArgumentException invalid) {
            // Keep the original preference intact. Built-in choices and project rules still work.
            items.clear();
            damaged = true;
        }
    }

    private static Naming patterns(String record, String file) {
        return new Naming("", "", "", "", "", record, file);
    }

    static String normalize(String name) {
        String text = Naming.label(name);
        if (text.isEmpty()) throw new IllegalArgumentException("请输入预设名称");
        if (text.codePointCount(0,text.length()) > 40) throw new IllegalArgumentException("预设名称最多 40 字");
        return text;
    }

    Set<String> names() { return Collections.unmodifiableSet(items.keySet()); }
    Naming get(String name) { return items.get(name); }
    String existing(String name) {
        String key = Naming.key(name);
        for (String n : names()) if (Naming.key(n).equals(key)) return n;
        return null;
    }
    boolean damaged() { return damaged; }
    boolean changed() { return changed; }

    private static String encode(Map<String,Naming> source) {
        Map<String,Object> root = new LinkedHashMap<>();
        source.forEach((name, n) -> {
            Map<String,Object> p = new LinkedHashMap<>();
            p.put("record",n.recordPattern);
            p.put("file",n.filePattern);
            root.put(name,p);
        });
        return Json.write(root);
    }

    void put(String name, Naming n) {
        if (damaged) throw new IllegalArgumentException("预设读取失败，已保留原数据");
        String label = normalize(name), previous = existing(label);
        String key = previous == null ? label : previous;
        Naming pair = patterns(n.recordPattern, n.filePattern);
        Map<String,Naming> proposed = new LinkedHashMap<>(items);
        proposed.put(key, pair);
        if (encode(proposed).length() > Preferences.MAX_VALUE_LENGTH)
            throw new IllegalArgumentException("预设空间不足，请先移除闲置预设");
        items.put(key, pair);
        changed = true;
    }

    void remove(String name) {
        if (items.remove(name) != null) changed = true;
    }

    void apply() {
        if (!changed) return;
        if (!initial.equals(prefs.get(KEY, "{}")))
            throw new IllegalArgumentException("其他窗口已修改预设，请重新打开命名设置");
        prefs.put(KEY,encode(items));
        changed = false;
    }
}
