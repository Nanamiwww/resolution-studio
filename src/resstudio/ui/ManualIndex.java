package resstudio.ui;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Generated from the same section headings, names and text as the offline manual. */
final class ManualIndex {
    private static final List<ManualIndex> pages = load();
    final String anchor, number, title;
    final String[] lines;
    private final String heading, aliases, body;

    private ManualIndex(String[] fields) {
        anchor = fields[0];
        number = fields[1];
        title = fields[2];
        heading = compact(title);
        aliases = "|" + compact(fields[3]) + "|";
        lines = java.util.Arrays.copyOfRange(fields,4,fields.length);
        body = heading + "|" + aliases + "|" + compact(String.join("|",lines).replace("**",""));
    }

    private static List<ManualIndex> load() {
        List<ManualIndex> result = new ArrayList<>();
        InputStream stream = ManualIndex.class.getResourceAsStream("manual-index.tsv");
        if (stream == null) return result;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            for (String s; (s = in.readLine()) != null; ) {
                String[] fields = s.split("\t");
                if (fields.length >= 5 && fields[0].matches("[a-z][a-z-]*"))
                    result.add(new ManualIndex(fields));
            }
        } catch (IOException unavailable) {
            result.clear(); // The normal F1 topic links still work without the search index.
        }
        return result;
    }

    private static String compact(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private boolean alias(String term) {
        return !term.contains("|") && aliases.contains("|" + term + "|");
    }

    /** Prefer the actual operation over incidental mentions. Keep chapter order on a tie. */
    static ManualIndex best(String query) {
        String key = compact(query);
        if (key.isEmpty()) return null;
        String[] terms = Normalizer.normalize(query, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT).split("\\s+");
        ManualIndex found = null;
        int highest = 0;
        for (ManualIndex page : pages) {
            if (page.heading.equals(key) || page.alias(key)) return page;
            int score = 0;
            for (String term : terms) {
                if (!page.body.contains(term)) { score = 0; break; }
                score += page.alias(term) ? 10 : page.heading.contains(term) ? 5 : 1;
            }
            if (page.heading.contains(key)) score = terms.length * 11;
            if (score > highest) { highest = score; found = page; }
        }
        return found;
    }
}
