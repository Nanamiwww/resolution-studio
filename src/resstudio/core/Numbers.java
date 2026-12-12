package resstudio.core;

/**
 * Numbers typed by hand. Every number field of the program reads them the same way: the forms a Chinese input
 * method gives are folded first (full-width digits, signs, decimal points, commas; 12。5), then the text must be a
 * plain decimal number — no exponent ("1e5"), no "Infinity" or "NaN", no Java suffixes ("2.5d", "2.5f") or hex.
 */
public final class Numbers {
    private Numbers() {}

    /** Fixed decimals at normal scales. A small nonzero reading must not be reported as zero. */
    public static String decimal(double v, int places) {
        if (places > 0 && v != 0 && Math.abs(v) < Math.pow(10, -places))
            return java.math.BigDecimal.valueOf(v).round(new java.math.MathContext(4)).stripTrailingZeros().toString();
        return String.format(java.util.Locale.ROOT, "%." + places + "f", v);
    }

    /** a plain decimal number (folded text): digits with an optional point and sign */
    public static final String DECIMAL = "[+-]?(\\d+\\.?\\d*|\\.\\d+)";

    /**
     * the text with full-width ASCII forms (１２．５，) as ASCII, full-width / no-break spaces as spaces and the
     * Chinese full stop (。｡) as a decimal point, character by character: the result has the same length, so
     * positions in it are positions in the text as typed. Superscript or circled digits ("10²", "⑫") stay what they
     * are, no number.
     */
    public static String fold(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '！' && c <= '～') c = (char) (c - 0xFEE0);                 // full-width ASCII forms
            else if (c == '　' || c == ' ' || c == ' ' || c == ' ') c = ' ';
            else if (c == '。' || c == '｡') c = '.';                              // Chinese full stop
            b.append(c);
        }
        return b.toString();
    }

    /** {@link #fold} without the spaces around: the text as the number parsers read it */
    public static String normalize(String s) { return fold(s).trim(); }

    /**
     * why a folded item is no positive number — "不是有效的数值", "不是正数" (0, negative), "太大" (beyond the
     * range of numbers) — or null when it is one
     */
    public static String notPositive(String s) {
        if (s == null || !s.matches(DECIMAL)) return "不是有效的数值";
        double d = Double.parseDouble(s);
        if (Double.isInfinite(d)) return "太大";
        if (!(d > 0)) return "不是正数";
        return null;
    }

    /** typed text quoted in a message: long text (a pasted paragraph, 400 digits) cut to its first 20 characters */
    public static String shorten(String s) {
        if (s == null) return "";
        return s.codePointCount(0, s.length()) <= 24 ? s : s.substring(0, s.offsetByCodePoints(0, 20)) + "…";
    }

    /** a positive number typed by hand (folded or not), NaN when it is none */
    public static double positive(String s) {
        String t = normalize(s);
        return notPositive(t) == null ? Double.parseDouble(t) : Double.NaN;
    }
}
