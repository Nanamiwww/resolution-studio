package resstudio.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Line-pair (bar pattern) analysis of a gray-value profile.
 *
 *  1. estimate the profile noise from the flattest stretches;
 *  2. find alternating peaks and valleys whose height exceeds k × noise (hysteresis peak detection);
 *  3. place every extremum at the centre of its half-height span (robust for flat-topped bars);
 *  4. split the extrema into groups of evenly spaced bars; the spacing gives the measured frequency;
 *  5. per group: mean peak and valley gray values, Michelson contrast (Imax−Imin)/(Imax+Imin),
 *     CTF = (Imax−Imin) relative to the lowest-frequency group, and an MTF estimate via Coltman's series.
 */
public final class LinePairAnalyzer {
    private LinePairAnalyzer() {}

    public static final class Extremum {
        public final int idx;        // sample index
        public final double pos;     // refined position (px)
        public final double val;     // gray value at the sample
        public final boolean max;
        public double span = Double.NaN;   // half-height width (px), NaN when not measurable
        public Extremum(int idx, double pos, double val, boolean max) { this.idx = idx; this.pos = pos; this.val = val; this.max = max; }
    }

    public static final class Group {
        public final List<Extremum> extrema = new ArrayList<Extremum>();
        public double startPos, endPos;      // band on the profile (px)
        public double halfSpacing;           // mean distance between neighbouring extrema (px)
        public double periodPx, freqCyc;     // measured
        public double nominalLpMm = Double.NaN;
        public boolean nominalByUser;        // typed into the table: never overwritten automatically
        public int lines, nMax, nMin;
        public double meanMax, meanMin, sdMax, sdMin;
        public double swing;                 // Imax − Imin
        public double contrast;              // Michelson
        public double ctf = Double.NaN;      // swing relative to the reference group
        public double mtfColtman = Double.NaN;
        public double freq = Double.NaN;     // effective frequency in display units (see Result.lpUnits)
        public boolean manual;
        /** lower frequency than groups before it on the card, where the card is near Nyquist: probably aliased */
        public boolean aliasSuspect;
        /** breaks the card's frequency order without being explained by aliasing: probably not a bar group (noise, a label, the card edge) */
        public boolean misfit;
        /** the user chose this group as the CTF reference */
        public boolean refLocked;
        /** peak-to-valley difference in multiples of the profile noise */
        public double snr = Double.NaN;
        public final List<String> notes = new ArrayList<String>();

        /** not used for CTF reference, Coltman estimate or limit */
        public boolean excluded() { return aliasSuspect || misfit; }

        public String noteText() {
            StringBuilder sb = new StringBuilder();
            for (String n : notes) { if (sb.length() > 0) sb.append("；"); sb.append(n); }
            return sb.toString();
        }
        public double centre() { return (startPos + endPos) / 2; }
    }

    // how the resolution limit was obtained
    public static final int LIMIT_NONE = 0,           // no group meets the criterion
            LIMIT_BETWEEN = 1,                         // interpolated between two measured groups
            LIMIT_LOWER = 2,                           // every measured group passes, nothing known above: ≥ highest
            LIMIT_LOWER_NOT_COVERED = 3,               // the card has a next group, but it is not seen whole on the profile
            LIMIT_LOWER_ONE_GROUP = 4,                 // fewer than two usable groups (or no frequency trend): the card's direction is unknown
            LIMIT_LOWER_NOISE = 5,                     // groups weaker than the criterion could not be told from noise
            LIMIT_ESTIMATE_NEXT = 6,                   // the next group lies on the profile but was not found: CTF ≈ 0 there
            LIMIT_LOWER_NYQUIST = 7,                   // the next group is close to Nyquist: sampling can hide its modulation
            LIMIT_LOWER_MODULATED = 8,                 // where the next group should be, the profile still shows clear peaks and valleys
            LIMIT_LOWER_UNKNOWN = 9;                   // the groups above the last passing one have no value (contrast of negative data)

    public static final class Result {
        public Profile profile;
        public double noise, delta;
        public final List<Extremum> extrema = new ArrayList<Extremum>();
        public final List<Group> groups = new ArrayList<Group>();
        public final List<String> warnings = new ArrayList<String>();
        // filled by evaluate()
        /** warnings that depend on the evaluation (pixel size, criterion …); refilled by every evaluate() */
        public final List<String> evalWarnings = new ArrayList<String>();
        public boolean lpUnits;
        /**
         * the value shown for the limit: the interpolated frequency, the highest passing group of a lower bound, or
         * the lower end of a range (see {@link #limitIsRange})
         */
        public double limit = Double.NaN;
        public int limitType = LIMIT_NONE;
        public boolean limitIsLowerBound;        // the true limit is higher than `limit`
        public double nextNominal = Double.NaN;  // first card value above the matched groups (not resolved)
        /** the card's nominal values the result was evaluated with (lp/mm, sorted); empty when none were given */
        public double[] spec = new double[0];
        public boolean limitToNextUnresolved;    // the next card group lies on the profile but is not resolved (CTF taken as 0)
        /**
         * the true limit lies between these two groups: the last one meeting the criterion and the first one that does
         * not (measured, or the unresolved next group); NaN for a lower bound or no result
         */
        public double limitLow = Double.NaN, limitHigh = Double.NaN;
        /**
         * the two groups are too far apart to interpolate (ratio above {@link #DENSE_RATIO}): the result is the range
         * limitLow … limitHigh, no single value
         */
        public boolean limitIsRange;
        public double detectFloor = Double.NaN;  // criterion value (CTF or contrast) below which a group cannot be found here
        public double highest = Double.NaN;      // highest frequency among the groups
        public Group reference;
        /** frequency rises along the profile (+1), falls (−1), or unknown (0, fewer than two usable groups) */
        public int cardDirection;
        /** image, frame, pixel size and its origin (set by the program for exports; null in tests) */
        public Provenance prov;
        /**
         * profiles parallel to this one, about a millimetre to either side (same axis coordinates): bars of a card are
         * long, a printed label or a spot is not. null = not available (the check is skipped)
         */
        public List<Profile> sides;

        public List<String> allWarnings() {
            List<String> l = new ArrayList<String>(warnings);
            l.addAll(evalWarnings);
            return l;
        }

        /** the criterion is Michelson contrast, not CTF (set by evaluate; only changes the wording) */
        public boolean byContrast;

        /** how many times higher the first failing group is than the last passing one (NaN without a range) */
        public double gapRatio() { return limitLow > 0 && limitHigh > 0 ? limitHigh / limitLow : Double.NaN; }

        /** the ratio for texts: two decimals, three where two would round onto the 1.3 boundary */
        public String gapRatioText() {
            double g = gapRatio();
            if (Double.isNaN(g)) return "—";
            return String.format(java.util.Locale.US, Math.abs(g - DENSE_RATIO) < 0.005 ? "%.3f" : "%.2f", g);
        }

        /** "2.95", "≥ 2.00", "≈ 2.57" or "2.00～4.00" (digits as in the program; empty without a result) */
        public String limitDisplay() {
            if (Double.isNaN(limit)) return "";
            if (limitIsRange) return fmt(limitLow) + "～" + fmt(limitHigh);
            return (limitIsLowerBound ? "≥ " : limitToNextUnresolved ? "≈ " : "") + fmt(limit);
        }

        /** short description of how the limit was obtained (empty when there is none) */
        public String limitText(String unit) {
            String nx = fmt(nextNominal) + " " + unit;
            String ratio = gapRatioText();
            String zero = byContrast ? "对比度≈0" : "CTF≈0";
            String wide = "CTF 在频率较高处是下凸的曲线，间隔越宽直线插值偏差越大（" + SIM + "中 1.5 倍约 +11%，2 倍可达 +34%），所以只给区间、不给单一数值";
            switch (limitType) {
                case LIMIT_BETWEEN:
                    if (limitIsRange)
                        return "区间：已测的 " + fmt(limitLow) + " 组达标、" + fmt(limitHigh) + " " + unit + " 组不达标，真实极限在两者之间。两组频率相差 "
                                + ratio + " 倍（超过 " + DENSE_RATIO + " 倍）：" + wide;
                    return "相邻两组（" + fmt(limitLow) + "、" + fmt(limitHigh) + " " + unit + "，相差 " + ratio + " 倍）之间线性插值；"
                            + "CTF 曲线下凸，直线插值略偏高（" + SIM + "中，相邻两组相差不超过 " + DENSE_RATIO + " 倍时偏差约在 ±7% 以内；"
                            + "这不是实测图像的误差保证）";
                case LIMIT_LOWER: return "下限：更高频的组未能识别";
                case LIMIT_LOWER_NOT_COVERED: return "下限：剖面上没有看到完整的下一组（" + nx + "），可能没覆盖到、被截断，或不在这条剖面上";
                case LIMIT_LOWER_ONE_GROUP: return "下限：可用的组少于两个（或各组频率相同），判断不出卡的方向，也就无法判断下一组是否在剖面内";
                case LIMIT_LOWER_NOISE: return String.format(java.util.Locale.US, "下限：噪声较大（低于约 %.0f%% 的组识别不出，离判定标准太近），无法判断下一组是否达标", detectFloor * 100);
                case LIMIT_LOWER_UNKNOWN: return "下限：更高频的组对比度无法计算（剖面含负的灰度值），不知道它们是否达标；改用 CTF 判定可以得到结果";
                case LIMIT_ESTIMATE_NEXT:
                    if (limitIsRange)
                        return "区间：最后达标的 " + fmt(limitLow) + " 组之后，剖面上有完整的、分辨不出的 " + nx + " 组，真实极限在 " + fmt(limitLow) + "～" + nx
                                + " 之间。两组频率相差 " + ratio + " 倍（超过 " + DENSE_RATIO + " 倍）：" + wide + "。前提：这段灰块就是 " + nx + " 组";
                    return "估计：最后达标的 " + fmt(limitLow) + " 组之后，剖面上有完整的、分辨不出的 " + nx + " 组，真实极限在 " + fmt(limitLow) + "～" + nx
                            + " 之间；按该组 " + zero + " 线性插值得 ≈" + fmt(limit) + "（两组相差 " + ratio + " 倍）。那一组可能还有一点没被识别出的调制，"
                            + "所以估计值往往略偏低（" + SIM + "中偏差约在 ±7% 以内；这不是实测图像的误差保证）。前提：这段灰块就是 " + nx + " 组";
                case LIMIT_LOWER_NYQUIST: return "下限：下一组（" + nx + "）接近奈奎斯特频率，采样会掩盖它的调制，识别不出不代表不达标";
                case LIMIT_LOWER_MODULATED: return "下限：下一组（" + nx + "）所在的那一段里还有明显的峰谷（可能是没能分组的线对，或文字标记），不能当作分辨不出的组";
                default: return "";
            }
        }

        /** one-word kind of the limit, for lists and file headers: 插值 / 估计 / 区间 / 下限 */
        public String limitKind() {
            if (Double.isNaN(limit)) return "";
            if (limitIsRange) return "区间";
            if (limitIsLowerBound) return "下限";
            return limitToNextUnresolved ? "估计" : "插值";
        }

        /** frequency as the program shows it: lp/mm with two decimals (one from 10 on), cycles/pixel with three */
        private String fmt(double v) {
            if (Double.isNaN(v)) return "—";
            return String.format(java.util.Locale.US, !lpUnits ? "%.3f" : v >= 10 ? "%.1f" : "%.2f", v);
        }
    }

    /**
     * Two neighbouring groups at most this far apart (higher / lower frequency) are interpolated. The CTF falls
     * along a convex curve below the criterion, so a straight line between two groups overestimates the limit, and
     * the CTF≈0 estimate towards an unresolved group tends to read low (that group may keep a little modulation).
     * In simulations (Gaussian blur σ 1 … 3.5 px in steps of 0.1, CTF 10 %, 3-bar groups, groups 1.2 … 1.3× apart and
     * the usual 1 … 10 lp/mm card, both scan directions, with and without noise) the values lay within −4 … +5 % of
     * what a lone 3-bar group measures at the limit and within −7 … +2 % of the endless-square-wave theory (3-bar
     * groups read 2 … 5 % lower than that, once 7 %); pure theory for blurrier systems or other criteria reaches about
     * +7 %. The error grows quickly beyond 1.3 (+11 % at 1.5, +34 % at 2): farther apart, the result is the range.
     */
    public static final double DENSE_RATIO = 1.3;

    /** the conditions the accuracy figures come from, for every text that quotes them */
    public static final String SIM = "高斯模糊、3 线组卡的模拟";

    /**
     * the two groups are farther apart than {@link #DENSE_RATIO}. Card values are rounded (a 1.3× card is labelled
     * 2.856, 3.713, 4.827 …, i.e. 1.29995 or 1.30007 apart), so a ratio within 0.1 % of 1.3 counts as 1.3.
     */
    public static boolean tooWide(double ratio) { return ratio > DENSE_RATIO * 1.001; }

    // ------------------------------------------------------------------ detection

    /** @param sensitivity peak/valley difference required, in multiples of the noise (3 = sensitive, 6 = strict) */
    public static Result analyze(Profile p, double sensitivity) {
        Result r = new Result();
        r.profile = p;
        double[] v = p.val;
        if (v.length < 8) { r.warnings.add("剖面太短，请画长一些"); return r; }
        r.noise = noise(v);
        double range = percentile(v, 99.5) - percentile(v, 0.5);
        if (range <= 0) { r.warnings.add("剖面上没有灰度变化"); return r; }
        r.delta = Math.max(sensitivity * r.noise, 0.004 * range);
        r.extrema.addAll(detect(p, 0, v.length - 1, r.delta));
        r.groups.addAll(pruneWeak(groupRuns(r.extrema, r.noise, range)));
        if (r.groups.isEmpty())
            r.warnings.add("没有识别到线对组。请让剖面线横穿线对并与线条垂直；线对很细时可提高识别灵敏度，或在剖面图上拖动手动框选一组");
        return r;
    }

    /**
     * adds the side profiles of {@link Result#sides}: parallel to the profile (view coordinates of a straightened view
     * are fine), beyond its strip by about 1 mm (20 px without a pixel size) on either side; sides off the image are left out
     */
    public static void addSides(Result r, PixelSource src, ViewTransform vt, double pixelMm) {
        List<Profile> l = new ArrayList<Profile>();
        Profile p = r.profile;
        double L = p.length();
        if (L > 0) {
            double nx = -(p.y1 - p.y0) / L, ny = (p.x1 - p.x0) / L;
            double o = p.width / 2.0 + (pixelMm > 0 ? 1.0 / pixelMm : 20);
            int w = Math.max(3, Math.min(p.width, 15));
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                double ax = p.x0 + sgn * nx * o, ay = p.y0 + sgn * ny * o, bx = p.x1 + sgn * nx * o, by = p.y1 + sgn * ny * o;
                if (!inImage(src, vt, ax, ay) || !inImage(src, vt, bx, by)) continue;
                try { l.add(Profile.viewLine(src, vt, ax, ay, bx, by, w)); } catch (RuntimeException ignored) { }
            }
        }
        r.sides = l;
    }

    private static boolean inImage(PixelSource src, ViewTransform vt, double x, double y) {
        java.awt.geom.Point2D.Double q = vt == null || vt.isIdentity() ? new java.awt.geom.Point2D.Double(x, y) : vt.toImage(x, y);
        return q.x >= 0 && q.y >= 0 && q.x <= src.width() && q.y <= src.height();
    }

    /** builds a group from a range the user marked on the profile; returns null when it holds too few peaks */
    public static Group groupInRange(Result r, double p0, double p1) {
        double a = Math.min(p0, p1), b = Math.max(p0, p1);
        List<Extremum> in = new ArrayList<Extremum>();
        for (Extremum e : r.extrema) if (e.pos >= a && e.pos <= b) in.add(e);
        if (!enough(in)) {
            // the user says there is a group here: look again with a lower threshold
            double[] pos = r.profile.pos;
            int i0 = 0, i1 = pos.length - 1;
            while (i0 < pos.length - 1 && pos[i0] < a) i0++;
            while (i1 > 0 && pos[i1] > b) i1--;
            if (i1 - i0 >= 3) {
                in = detect(r.profile, i0, i1, Math.max(r.delta * 0.5, 2.0 * r.noise));
            }
        }
        if (!enough(in)) return null;
        Group g = makeGroup(in);
        g.manual = true;
        // replace automatic groups that overlap the new one
        for (int i = r.groups.size() - 1; i >= 0; i--) {
            Group o = r.groups.get(i);
            if (o.endPos > g.startPos && o.startPos < g.endPos) r.groups.remove(i);
        }
        r.groups.add(g);
        Collections.sort(r.groups, new Comparator<Group>() {
            public int compare(Group x, Group y) { return Double.compare(x.startPos, y.startPos); }
        });
        return g;
    }

    private static boolean enough(List<Extremum> l) {
        if (l.size() < 3) return false;
        boolean mx = false, mn = false;
        for (Extremum e : l) { if (e.max) mx = true; else mn = true; }
        return mx && mn;
    }

    /** hysteresis peak detection (alternating maxima / minima) between sample indices i0..i1 */
    static List<Extremum> detect(Profile p, int i0, int i1, double delta) {
        double[] v = p.val, pos = p.pos;
        List<int[]> raw = new ArrayList<int[]>(); // {index, isMax}
        double mx = Double.NEGATIVE_INFINITY, mn = Double.POSITIVE_INFINITY;
        int mxI = i0, mnI = i0;
        int state = 0; // 0 = undecided, 1 = looking for a max, -1 = looking for a min
        for (int i = i0; i <= i1; i++) {
            double x = v[i];
            if (x > mx) { mx = x; mxI = i; }
            if (x < mn) { mn = x; mnI = i; }
            if (state >= 0 && x < mx - delta) {
                if (state == 1 || mxI > i0) raw.add(new int[]{mxI, 1});
                state = -1; mn = x; mnI = i;
            } else if (state <= 0 && x > mn + delta) {
                if (state == -1 || mnI > i0) raw.add(new int[]{mnI, 0});
                state = 1; mx = x; mxI = i;
            }
        }
        // drop extrema sitting on the ends of the range: they are just where the profile starts or stops
        List<int[]> keep = new ArrayList<int[]>();
        for (int[] e : raw) if (e[0] > i0 && e[0] < i1) keep.add(e);
        List<Extremum> out = new ArrayList<Extremum>();
        for (int k = 0; k < keep.size(); k++) {
            int idx = keep.get(k)[0];
            boolean isMax = keep.get(k)[1] == 1;
            // reference level: half way to the neighbouring extrema of the other kind
            double other;
            if (k > 0 && k < keep.size() - 1) other = (v[keep.get(k - 1)[0]] + v[keep.get(k + 1)[0]]) / 2;
            else if (k > 0) other = v[keep.get(k - 1)[0]];
            else if (k < keep.size() - 1) other = v[keep.get(k + 1)[0]];
            else other = isMax ? v[idx] - delta : v[idx] + delta;
            double level = (v[idx] + other) / 2;
            int lo = k > 0 ? keep.get(k - 1)[0] : i0;
            int hi = k < keep.size() - 1 ? keep.get(k + 1)[0] : i1;
            double[] cs = halfHeightCentre(v, pos, idx, level, isMax, lo, hi);
            Extremum e = new Extremum(idx, cs[0], v[idx], isMax);
            e.span = cs[1];
            out.add(e);
        }
        return out;
    }

    /** {centre, width} of the span around idx that stays above (max) or below (min) `level` */
    private static double[] halfHeightCentre(double[] v, double[] pos, int idx, double level, boolean isMax, int lo, int hi) {
        double left = pos[idx], right = pos[idx];
        boolean fl = false, fr = false;
        for (int i = idx; i > lo; i--) {
            boolean out = isMax ? v[i - 1] < level : v[i - 1] > level;
            if (out) { left = pos[i - 1] + (pos[i] - pos[i - 1]) * (v[i - 1] - level) / (v[i - 1] - v[i]); fl = true; break; }
        }
        for (int i = idx; i < hi; i++) {
            boolean out = isMax ? v[i + 1] < level : v[i + 1] > level;
            if (out) { right = pos[i] + (pos[i + 1] - pos[i]) * (v[i] - level) / (v[i] - v[i + 1]); fr = true; break; }
        }
        if (fl && fr) return new double[]{(left + right) / 2, right - left};
        // fall back to a parabola through the three samples
        if (idx > 0 && idx < v.length - 1) {
            double d = v[idx - 1] - 2 * v[idx] + v[idx + 1];
            if (d != 0) {
                double o = 0.5 * (v[idx - 1] - v[idx + 1]) / d;
                o = Math.max(-0.5, Math.min(0.5, o));
                return new double[]{pos[idx] + o * (pos[idx + 1] - pos[idx]), Double.NaN};
            }
        }
        return new double[]{pos[idx], Double.NaN};
    }

    /** split alternating extrema into runs of evenly spaced bars */
    static List<Group> groupRuns(List<Extremum> ex, double noise, double range) {
        List<Group> groups = new ArrayList<Group>();
        int m = ex.size();
        if (m < 4) return groups;
        int start = 0;
        List<Double> run = new ArrayList<Double>();
        for (int k = 0; k < m - 1; k++) {
            double h = ex.get(k + 1).pos - ex.get(k).pos;
            if (run.isEmpty()) { run.add(h); start = k; continue; }
            double med = median(run);
            boolean consistent = Math.abs(h - med) <= Math.max(0.45 * med, 0.75);
            if (consistent) { run.add(h); continue; }
            addIfGroup(groups, ex.subList(start, k + 1), noise, range);
            run.clear(); run.add(h); start = k;
        }
        addIfGroup(groups, ex.subList(start, m), noise, range);
        // a group's first spacing may really be the gap before it: trim edge extrema that break the rhythm
        return groups;
    }

    /**
     * Groups with only four extrema (two bars) are weak evidence. Keep them only when their frequency
     * fits the trend of the well-defined groups around them (line-pair cards are ordered by frequency).
     */
    static List<Group> pruneWeak(List<Group> gs) {
        List<Group> strong = new ArrayList<Group>();
        for (Group g : gs) if (g.extrema.size() >= 5) strong.add(g);
        if (strong.size() < 2) return gs;
        int up = 0, down = 0;
        for (int i = 1; i < strong.size(); i++) {
            if (strong.get(i).freqCyc > strong.get(i - 1).freqCyc) up++; else down++;
        }
        boolean increasing = up >= down;
        List<Group> out = new ArrayList<Group>();
        for (Group g : gs) {
            if (g.extrema.size() >= 5) { out.add(g); continue; }
            Group prev = null, next = null;
            for (Group s : strong) {
                if (s.centre() < g.centre()) prev = s;
                else if (next == null) next = s;
            }
            double lo = increasing ? (prev == null ? 0 : prev.freqCyc * 0.93) : (next == null ? 0 : next.freqCyc * 0.93);
            double hi = increasing ? (next == null ? Double.MAX_VALUE : next.freqCyc * 1.07) : (prev == null ? Double.MAX_VALUE : prev.freqCyc * 1.07);
            if (g.freqCyc >= lo && g.freqCyc <= hi) out.add(g);
        }
        return out;
    }

    private static void addIfGroup(List<Group> out, List<Extremum> run, double noise, double range) {
        List<Extremum> r = new ArrayList<Extremum>(run);
        if (r.size() < 4) return;
        // a peak or valley whose gray value is far from the others of its kind does not belong to the
        // bar pattern (e.g. a noise dip in the gap between two groups): split the run there
        {
            List<Double> mx = new ArrayList<Double>(), mn = new ArrayList<Double>();
            for (Extremum e : r) (e.max ? mx : mn).add(e.val);
            if (!mx.isEmpty() && !mn.isEmpty()) {
                double medMax = median(mx), medMin = median(mn), sw = Math.abs(medMax - medMin);
                for (int i = 0; i < r.size(); i++) {
                    Extremum e = r.get(i);
                    if (Math.abs(e.val - (e.max ? medMax : medMin)) > 0.4 * sw) {
                        addIfGroup(out, r.subList(0, i), noise, range);
                        addIfGroup(out, r.subList(i + 1, r.size()), noise, range);
                        return;
                    }
                }
            }
        }
        // trim the ends while the outermost spacing is irregular compared with the interior
        while (r.size() >= 5) {
            double first = r.get(1).pos - r.get(0).pos, last = r.get(r.size() - 1).pos - r.get(r.size() - 2).pos;
            List<Double> inner = new ArrayList<Double>();
            for (int i = 1; i < r.size() - 2; i++) inner.add(r.get(i + 1).pos - r.get(i).pos);
            double med = median(inner);
            boolean badF = Math.abs(first - med) > 0.3 * med + 0.5, badL = Math.abs(last - med) > 0.3 * med + 0.5;
            if (!badF && !badL) break;
            if (badF) r.remove(0);
            if (badL && r.size() >= 5) r.remove(r.size() - 1);
        }
        if (r.size() < 4 || !enough(r)) return;
        // an end extremum whose gray value does not match the others of its kind is background, not a bar
        boolean changed = true;
        while (changed && r.size() >= 5) {
            changed = false;
            for (int end = 0; end < 2 && r.size() >= 5; end++) {
                int i = end == 0 ? 0 : r.size() - 1;
                Extremum e = r.get(i);
                double sumT = 0, sumO = 0; int nT = 0, nO = 0;
                for (int j = 0; j < r.size(); j++) {
                    if (j == i) continue;
                    if (r.get(j).max == e.max) { sumT += r.get(j).val; nT++; } else { sumO += r.get(j).val; nO++; }
                }
                if (nT == 0 || nO == 0) continue;
                double mT = sumT / nT, mO = sumO / nO, sw = Math.abs(mT - mO);
                if (Math.abs(e.val - mT) > 0.4 * sw) { r.remove(i); changed = true; }
            }
        }
        if (r.size() < 4 || !enough(r)) return;
        // bars and gaps of a line-pair group are equally wide; a strongly unequal duty cycle means
        // something else (e.g. unresolved groups seen as gray blocks between wide gaps)
        double spMax = medianSpan(r, true), spMin = medianSpan(r, false);
        if (!Double.isNaN(spMax) && !Double.isNaN(spMin) && spMin > 0 && spMax > 0) {
            double ratio = spMax / spMin;
            if (ratio > 2.2 || ratio < 1 / 2.2) return;
        }
        // even spacing (peaks produced by noise are irregular)
        double[] h = new double[r.size() - 1];
        for (int i = 0; i < h.length; i++) h[i] = r.get(i + 1).pos - r.get(i).pos;
        double mean = 0; for (double x : h) mean += x; mean /= h.length;
        double var = 0; for (double x : h) var += (x - mean) * (x - mean); var /= h.length;
        if (Math.sqrt(var) > 0.25 * mean + 0.35) return;
        Group g = makeGroup(r);
        if (g.swing < 3 * noise || g.swing < 0.015 * range) return;
        out.add(g);
    }

    static Group makeGroup(List<Extremum> r) {
        Group g = new Group();
        g.extrema.addAll(r);
        int n = r.size();
        // the outermost bars sit next to the open background, which pulls their apparent centres
        // inwards; the interior extrema give an unbiased spacing when there are enough of them
        if (n >= 5) g.halfSpacing = (r.get(n - 2).pos - r.get(1).pos) / (n - 3);
        else g.halfSpacing = n > 1 ? (r.get(n - 1).pos - r.get(0).pos) / (n - 1) : 1;
        g.periodPx = 2 * g.halfSpacing;
        g.freqCyc = 1.0 / g.periodPx;
        g.startPos = r.get(0).pos - g.halfSpacing / 2;
        g.endPos = r.get(n - 1).pos + g.halfSpacing / 2;
        double sMax = 0, sMin = 0, qMax = 0, qMin = 0;
        for (Extremum e : r) {
            if (e.max) { g.nMax++; sMax += e.val; }
            else { g.nMin++; sMin += e.val; }
        }
        g.meanMax = sMax / Math.max(1, g.nMax);
        g.meanMin = sMin / Math.max(1, g.nMin);
        for (Extremum e : r) {
            double d = e.val - (e.max ? g.meanMax : g.meanMin);
            if (e.max) qMax += d*d; else qMin += d*d;
        }
        g.sdMax = g.nMax > 1 ? Math.sqrt(qMax / g.nMax) : 0;
        g.sdMin = g.nMin > 1 ? Math.sqrt(qMin / g.nMin) : 0;
        g.lines = Math.max(g.nMax, g.nMin);
        g.swing = g.meanMax - g.meanMin;
        double den = g.meanMax + g.meanMin;
        g.contrast = den > 0 && g.meanMin >= 0 ? g.swing / den : Double.NaN;
        return g;
    }

    // ------------------------------------------------------------------ evaluation

    /**
     * Fills in effective frequencies, CTF, the Coltman MTF estimate, notes and the resolution limit.
     * @param pixelMm      pixel pitch; 0 = unknown (frequencies stay in cycles/pixel and nominal values are ignored)
     * @param useCtf       criterion on CTF (true) or on Michelson contrast (false)
     * @param threshold    criterion level, e.g. 0.10
     */
    public static void evaluate(Result r, double pixelMm, boolean useCtf, double threshold) {
        r.lpUnits = pixelMm > 0;
        r.limit = Double.NaN; r.highest = Double.NaN; r.reference = null; r.limitIsLowerBound = false; r.limitToNextUnresolved = false;
        r.limitLow = Double.NaN; r.limitHigh = Double.NaN; r.limitIsRange = false;
        r.limitType = LIMIT_NONE; r.detectFloor = Double.NaN;
        r.evalWarnings.clear();
        List<Group> gs = r.groups;
        for (Group g : gs) {
            g.notes.clear();
            g.snr = r.noise > 0 ? g.swing / r.noise : Double.NaN;
            g.freq = r.lpUnits ? (Double.isNaN(g.nominalLpMm) ? g.freqCyc / pixelMm : g.nominalLpMm) : g.freqCyc;
            if (g.manual) g.notes.add("手动");
            if (g.freqCyc > 0.42) g.notes.add("接近奈奎斯特频率，读数受采样相位影响");
            if (r.lpUnits && !Double.isNaN(g.nominalLpMm)) {
                double meas = g.freqCyc / pixelMm;
                double dev = (meas - g.nominalLpMm) / g.nominalLpMm;
                if (Math.abs(dev) > 0.08) g.notes.add(String.format(java.util.Locale.US, "实测 %.2f lp/mm，与标称相差 %+.0f%%", meas, dev * 100));
            }
        }
        if (gs.isEmpty()) return;

        // the card's frequency order: groups that break it are aliased (near Nyquist) or not bar groups at all
        checkOrder(r);
        for (Group g : gs) {
            if (g.aliasSuspect) g.notes.add("频率比前面的组低，可能是混叠（不计入结果）");
            else if (g.misfit) g.notes.add("不符合卡上各组的频率顺序，疑似误识别（不计入结果）" + (weakEvidence(g)
                    ? String.format(java.util.Locale.US, "：峰谷差只有噪声的 %.1f 倍%s", g.snr, irregular(g) ? "，峰谷宽窄不一" : "") : ""));
        }

        // CTF reference: the group the user chose, otherwise the lowest frequency among the groups that fit the card
        Group ref = null;
        for (Group g : gs) if (g.refLocked) ref = g;
        if (ref == null) for (Group g : gs) if (!g.excluded() && (ref == null || g.freq < ref.freq)) ref = g;
        if (ref == null) ref = gs.get(0);
        r.reference = ref;
        for (Group g : gs) g.ctf = ref.swing != 0 ? g.swing / ref.swing : Double.NaN;
        if (ref.refLocked) ref.notes.add(0, "手动指定的 CTF 参照组");
        if (!useCtf) {
            boolean negative = false;
            for (Group g : gs) if (!g.excluded() && g.meanMin < 0) negative = true;
            if (negative) r.evalWarnings.add("剖面含负的灰度值，对比度 (Imax−Imin)/(Imax+Imin) 没有意义，这些组无法按对比度判定：请改用 CTF 判定");
        }

        // Coltman: MTF(f) = π/4 Σ_{n odd} B_n CTF(n f) / n
        List<Group> sorted = new ArrayList<Group>();
        for (Group g : gs) if (!g.excluded() && !Double.isNaN(g.ctf)) sorted.add(g);
        Collections.sort(sorted, new Comparator<Group>() { public int compare(Group a, Group b) { return Double.compare(a.freq, b.freq); } });
        double[] f = new double[sorted.size()], c = new double[sorted.size()];
        for (int i = 0; i < f.length; i++) { f[i] = sorted.get(i).freq; c[i] = sorted.get(i).ctf; }
        boolean zeroBeyond = f.length > 0 && c[c.length - 1] <= 0.15;
        for (Group g : gs) g.mtfColtman = g.excluded() ? Double.NaN : coltman(g.freq, f, c, zeroBeyond);

        // limit: the highest group that still meets the criterion, refined by interpolating
        // towards the next (failing) group above it
        double hi = Double.NaN;
        for (Group g : gs) if (!g.excluded()) hi = Double.isNaN(hi) ? g.freq : Math.max(hi, g.freq);
        r.highest = hi;
        // weakest modulation that would still have been found as a group, in units of the criterion
        if (ref.swing > 0) r.detectFloor = useCtf ? r.delta / ref.swing : (ref.meanMax + ref.meanMin > 0 ? r.delta / (ref.meanMax + ref.meanMin) : Double.NaN);
        int last = -1;
        for (int i = 0; i < sorted.size(); i++) {
            double m = useCtf ? sorted.get(i).ctf : sorted.get(i).contrast;
            if (!Double.isNaN(m) && m >= threshold) last = i;
        }
        int block;
        r.byContrast = !useCtf;
        // the first group above the last passing one whose value is known (contrast is undefined for negative data)
        int failIdx = -1;
        for (int i = last + 1; last >= 0 && i < sorted.size() && failIdx < 0; i++) if (!Double.isNaN(useCtf ? sorted.get(i).ctf : sorted.get(i).contrast)) failIdx = i;
        if (last >= 0 && last < sorted.size() - 1 && failIdx < 0) {
            // only groups without a value above: nothing is known about them, so a lower bound
            r.limit = sorted.get(last).freq;
            r.limitIsLowerBound = true;
            r.limitType = LIMIT_LOWER_UNKNOWN;
        } else if (last >= 0) {
            Group pass = sorted.get(last);
            double mp = useCtf ? pass.ctf : pass.contrast;
            if (last == sorted.size() - 1) {
                r.limit = pass.freq;
                r.limitIsLowerBound = true;
                r.limitType = LIMIT_LOWER;
                if (r.lpUnits && !Double.isNaN(r.nextNominal) && !Double.isNaN(pass.nominalLpMm) && r.nextNominal > pass.freq && mp > 0) {
                    // The card has a next group that was not found. Not finding it only means "below the criterion"
                    // when the profile actually crosses it and a group that met the criterion would have stood out
                    // from the noise; otherwise the result stays a lower bound.
                    if (r.cardDirection == 0) r.limitType = LIMIT_LOWER_ONE_GROUP;
                    else if ((block = unresolvedBlockBeyond(r, pass, pixelMm, useCtf, threshold)) == BLOCK_NONE) r.limitType = LIMIT_LOWER_NOT_COVERED;
                    else if (r.nextNominal * pixelMm > NEAR_NYQUIST + 1e-9) r.limitType = LIMIT_LOWER_NYQUIST;
                    // a group meeting the criterion must stand out clearly (twice the detection threshold), otherwise
                    // not finding it says little
                    else if (!(r.detectFloor < 0.5 * threshold)) r.limitType = LIMIT_LOWER_NOISE;
                    else if (block == BLOCK_MODULATED) r.limitType = LIMIT_LOWER_MODULATED;
                    else {
                        // the true limit lies between the last passing group and the unresolved one; a single value
                        // (CTF taken as 0 there, straight line between) only when the two are close enough
                        r.limitIsLowerBound = false;
                        r.limitToNextUnresolved = true;
                        r.limitType = LIMIT_ESTIMATE_NEXT;
                        setRange(r, pass.freq, r.nextNominal, pass.freq + (r.nextNominal - pass.freq) * (mp - threshold) / mp);
                    }
                }
            }
            else {
                // groups in between without a value only widen the gap: the range runs to the first known failing group
                Group fail = sorted.get(failIdx);
                double mf = useCtf ? fail.ctf : fail.contrast;
                r.limitType = LIMIT_BETWEEN;
                setRange(r, pass.freq, fail.freq, mp == mf ? pass.freq : pass.freq + (fail.freq - pass.freq) * (mp - threshold) / (mp - mf));
            }
        }

        // systematic mismatch with the nominal values
        if (r.lpUnits) {
            int n = 0; double sum = 0;
            for (Group g : gs) if (!Double.isNaN(g.nominalLpMm)) { n++; sum += (g.freqCyc / pixelMm - g.nominalLpMm) / g.nominalLpMm; }
            if (n >= 2 && Math.abs(sum / n) > 0.05)
                r.evalWarnings.add(String.format(java.util.Locale.US, "实测频率普遍比标称%s %.0f%%：可能剖面线没有与线条垂直，或像素尺寸不准",
                        sum < 0 ? "低" : "高", Math.abs(sum / n) * 100));
        }
    }

    /**
     * the limit lies between the groups at lo (meets the criterion) and hi (does not): interpolated when they are
     * close (ratio ≤ DENSE_RATIO), otherwise the range itself is the result (limit = its lower end)
     */
    private static void setRange(Result r, double lo, double hi, double interpolated) {
        r.limitLow = lo;
        r.limitHigh = hi;
        r.limitIsRange = lo > 0 && tooWide(hi / lo);
        r.limit = r.limitIsRange ? lo : interpolated;
    }

    /** cycles/pixel above which sampling phase can hide a bar group's modulation (0.7 × Nyquist) */
    static final double NEAR_NYQUIST = 0.35;

    /**
     * Positive evidence that the card's next group lies on the profile, whole, and is not resolved. A bar group
     * that is blurred out still shows as a block about half way between the open background and the bar level
     * (the bars cover half of it), about as long as the group. Walking from `pass` towards higher frequencies:
     * leave its last bar, cross the gap at background level, then the first block must be mid-level, have
     * roughly the next group's length and end before the profile does. Anything else — the profile ending in
     * the gap or inside the block, a solid dark stretch, something far too long or short — is no evidence.
     * Returns BLOCK_NONE then; BLOCK_MODULATED when such a block is there but still shows peaks and valleys near
     * the criterion (bars that were not grouped, a label); BLOCK_UNRESOLVED when it is one smooth dip or bump.
     */
    static final int BLOCK_NONE = 0, BLOCK_UNRESOLVED = 1, BLOCK_MODULATED = 2;

    static int unresolvedBlockBeyond(Result r, Group pass, double pixelMm, boolean useCtf, double threshold) {
        Profile p = r.profile;
        double[] pos = p.pos, v = p.val;
        int n = pos.length, dir = r.cardDirection;
        if (n < 8 || dir == 0 || r.reference == null || !(pixelMm > 0)) return BLOCK_NONE;
        // levels: open background = median outside all groups; bar level = the reference group's level further from it
        List<Double> outside = new ArrayList<Double>();
        for (int i = 0; i < n; i++) {
            boolean in = false;
            for (Group g : r.groups) if (pos[i] >= g.startPos && pos[i] <= g.endPos) { in = true; break; }
            if (!in) outside.add(v[i]);
        }
        if (outside.size() < 4) return BLOCK_NONE;
        double bg = median(outside);
        Group ref = r.reference;
        double bar = Math.abs(ref.meanMin - bg) >= Math.abs(ref.meanMax - bg) ? ref.meanMin : ref.meanMax;
        if (Math.abs(bar - bg) < 6 * r.noise || bar == bg) return BLOCK_NONE;
        double half = 0.5 / (r.nextNominal * pixelMm);              // half period of the next group, px
        double extent = (2 * Math.max(2, pass.lines) - 1) * half;    // its length, px
        double step = (pos[n - 1] - pos[0]) / (n - 1);
        int w = Math.max(0, (int) Math.round(half / step));          // average over one period: the bars cancel
        double[] t = new double[n];                                  // 0 = background, 1 = bar level
        for (int i = 0; i < n; i++) {
            double sum = 0; int c = 0;
            for (int j = Math.max(0, i - w); j <= Math.min(n - 1, i + w); j++) { sum += (v[j] - bg) / (bar - bg); c++; }
            t[i] = sum / c;
        }
        double edge = dir > 0 ? pass.endPos : pass.startPos;
        int i = dir > 0 ? 0 : n - 1;
        while (i >= 0 && i < n && (dir > 0 ? pos[i] <= edge : pos[i] >= edge)) i += dir;
        while (i >= 0 && i < n && t[i] > 0.25) i += dir;             // the rest of the last bar
        while (i >= 0 && i < n && t[i] <= 0.25) i += dir;            // the gap
        if (i < 0 || i >= n) return BLOCK_NONE;                           // the profile ends in the gap
        int b0 = i;
        double sum = 0;
        int cnt = 0;
        while (i >= 0 && i < n && t[i] > 0.25) { sum += t[i]; cnt++; i += dir; }
        if (i < 0 || i >= n) return BLOCK_NONE;                           // the block reaches the end: not seen whole
        int b1 = i - dir;
        double width = Math.abs(pos[b1] - pos[b0]) + step;
        double after = dir > 0 ? pos[n - 1] - pos[b1] : pos[b1] - pos[0];
        double depth = sum / cnt;
        if (!(depth >= 0.25 && depth <= 0.75 && width >= 0.6 * extent && width <= 1.6 * extent + 2 * w * step + 2 && after >= Math.max(2, half)))
            return BLOCK_NONE;
        // blurred-out bars never reach the full bar level (they average to about 0.6 of it); a narrow solid stroke,
        // e.g. of a printed label, does
        int lo0 = Math.min(b0, b1), hi0 = Math.max(b0, b1);
        double[] raw = new double[hi0 - lo0 + 1];
        for (int k = lo0; k <= hi0; k++) raw[k - lo0] = (v[k] - bg) / (bar - bg);
        double rawMean = 0;
        for (double x : raw) rawMean += x;
        rawMean /= raw.length;
        java.util.Arrays.sort(raw);
        if (raw[(int) Math.floor(0.95 * (raw.length - 1))] > 0.85) return BLOCK_NONE;
        // bars are long: beside the profile the block must still be there on at least one side
        if (r.sides != null) {
            double a = Math.min(pos[b0], pos[b1]), b = Math.max(pos[b0], pos[b1]), best = 0;
            for (Profile sp : r.sides) {
                double sm = 0; int sc = 0;
                for (int k = 0; k < sp.pos.length; k++) if (sp.pos[k] >= a && sp.pos[k] <= b) { sm += (sp.val[k] - bg) / (bar - bg); sc++; }
                if (sc > 0) best = Math.max(best, sm / sc);
            }
            if (best < 0.5 * rawMean) return BLOCK_NONE;
        }
        // nothing inside may modulate near the criterion: an unresolved group is one smooth dip (or bump), while
        // bars that are still resolved, or a label, give several peaks and valleys
        double crit = useCtf ? threshold * ref.swing : threshold * (ref.meanMax + ref.meanMin);
        int lo = Math.max(0, Math.min(b0, b1) - 1), hi = Math.min(n - 1, Math.max(b0, b1) + 1);
        return detect(p, lo, hi, Math.max(r.delta, 0.8 * crit)).size() <= 1 ? BLOCK_UNRESOLVED : BLOCK_MODULATED;
    }

    /**
     * Along a card the frequency changes monotonically. Groups that break this order are flagged: as possible
     * aliases when they come after groups near Nyquist with a lower frequency, otherwise as misfits (noise, a
     * label, the card border). Of conflicting groups the one in conflict with most others goes first; ties
     * remove the weaker evidence, then the one further along the card. Both directions are tried, the one
     * that keeps more is the card's. Groups whose nominal value the user typed in are kept.
     */
    static void checkOrder(Result r) {
        for (Group g : r.groups) { g.aliasSuspect = false; g.misfit = false; }
        r.cardDirection = 0;
        List<Group> gs = new ArrayList<Group>(r.groups);
        Collections.sort(gs, new Comparator<Group>() { public int compare(Group a, Group b) { return Double.compare(a.centre(), b.centre()); } });
        int n = gs.size();
        if (n == 0) return;
        boolean[] bestOut = null;
        double bestCost = Double.MAX_VALUE;
        int bestDir = 1;
        for (int dir : new int[]{1, -1}) {
            boolean[] out = new boolean[n];
            while (true) {
                int pick = -1, pickCount = 0;
                for (int i = 0; i < n; i++) {
                    if (out[i] || gs.get(i).nominalByUser) continue;
                    int cnt = 0;
                    for (int j = 0; j < n; j++) if (j != i && !out[j] && conflict(gs, i, j, dir)) cnt++;
                    if (cnt == 0) continue;
                    if (pick < 0 || cnt > pickCount) { pick = i; pickCount = cnt; continue; }
                    if (cnt < pickCount) continue;
                    double wi = evidence(gs.get(i)), wp = evidence(gs.get(pick));
                    if (wi < wp || wi == wp && (dir > 0 ? i > pick : i < pick)) { pick = i; pickCount = cnt; }
                }
                if (pick < 0) break;
                out[pick] = true;
            }
            double cost = 0;
            for (int i = 0; i < n; i++) if (out[i]) cost += evidence(gs.get(i));
            if (cost < bestCost) { bestCost = cost; bestOut = out; bestDir = dir; }
        }
        // direction of the card along the profile, from the outermost groups that fit (0 = flat or a single group)
        Group first = null, lastKept = null;
        for (int i = 0; i < n; i++) if (!bestOut[i]) { if (first == null) first = gs.get(i); lastKept = gs.get(i); }
        if (first != null && lastKept != first) {
            if (lastKept.freqCyc > first.freqCyc * 1.03) r.cardDirection = 1;
            else if (lastKept.freqCyc < first.freqCyc / 1.03) r.cardDirection = -1;
        }
        // label the removed groups, walking along the card from low to high frequency
        double maxBefore = 0;
        for (int k = 0; k < n; k++) {
            int i = bestDir > 0 ? k : n - 1 - k;
            Group g = gs.get(i);
            if (!bestOut[i]) { maxBefore = Math.max(maxBefore, g.freqCyc); continue; }
            if (g.freqCyc < maxBefore / 1.1 && maxBefore >= 0.33) g.aliasSuspect = true;
            else g.misfit = true;
        }
    }

    /** groups i and j (sorted by position) contradict a card whose frequency rises (dir +1) or falls (−1) along the profile */
    private static boolean conflict(List<Group> gs, int i, int j, int dir) {
        int a = Math.min(i, j), b = Math.max(i, j);
        double fa = gs.get(a).freqCyc, fb = gs.get(b).freqCyc;
        return dir > 0 ? fb < fa / 1.1 : fb > fa * 1.1;
    }

    /** how much a group is worth keeping: complete groups well above the noise count more */
    static double evidence(Group g) {
        double w = g.extrema.size() >= 5 ? 2 : 1;
        if (!weakEvidence(g)) w += 1;
        return w;
    }

    /** modulation close to the noise, or bars of very unequal width: such a "group" may be noise */
    static boolean weakEvidence(Group g) { return g.snr < 8 || irregular(g); }

    /** half-height widths of the peaks / valleys differ by more than a factor 2.5 (bars of a card are equally wide) */
    static boolean irregular(Group g) {
        double mn = Double.MAX_VALUE, mx = 0;
        for (Extremum e : g.extrema) if (!Double.isNaN(e.span) && e.span > 0) { mn = Math.min(mn, e.span); mx = Math.max(mx, e.span); }
        return mx > 0 && mn < Double.MAX_VALUE && mx / mn > 2.5 && g.periodPx >= 4;
    }

    /** Coltman's series with CTF interpolated linearly; returns NaN when the needed higher harmonics are unknown */
    static double coltman(double freq, double[] f, double[] c, boolean zeroBeyond) {
        if (f.length == 0 || Double.isNaN(freq) || freq <= 0) return Double.NaN;
        double fmax = f[f.length - 1];
        double sum = 0;
        for (int n = 1; n <= 41; n += 2) {
            int b = coltmanB(n);
            if (b == 0) continue;
            double x = n * freq;
            double ctf;
            if (x > fmax * 1.0001) {
                if (!zeroBeyond) return Double.NaN;
                ctf = 0;
            } else ctf = interp(x, f, c);
            sum += b * ctf / n;
        }
        return Math.PI / 4 * sum;
    }

    /** B_n = (−1)^m (−1)^((n−1)/2) for square-free n with m prime factors, 0 otherwise */
    static int coltmanB(int n) {
        int m = 0, x = n;
        for (int p = 3; p * p <= x; p += 2) {
            if (x % p == 0) {
                x /= p; m++;
                if (x % p == 0) return 0;
            }
        }
        if (x > 1) m++;
        int s1 = (m % 2 == 0) ? 1 : -1;
        int s2 = (((n - 1) / 2) % 2 == 0) ? 1 : -1;
        return s1 * s2;
    }

    private static double interp(double x, double[] f, double[] c) {
        if (x <= f[0]) return c[0] >= 1 || f[0] <= 0 ? c[0] : 1 + (c[0] - 1) * x / f[0];
        for (int i = 1; i < f.length; i++)
            if (x <= f[i]) return c[i - 1] + (c[i] - c[i - 1]) * (x - f[i - 1]) / (f[i] - f[i - 1]);
        return c[c.length - 1];
    }

    // ------------------------------------------------------------------ card specification

    /**
     * The card's nominal frequencies as typed ("1, 1.5, 2 …"): the numbers, sorted, and every item that is no positive
     * number, with its place in the text. Commas, semicolons, Chinese commas and spaces separate the items, also in
     * their full-width forms; an item must be a plain positive decimal number, as in the other number fields
     * ({@link Numbers}). 1.5.2 and earlier skipped what they could not read without a word, read nothing of
     * full-width digits, and took "Infinity", "1e309" (∞) and "2.5f" for numbers.
     */
    public static final class Spec {
        /** the positive numbers of the text, sorted (as typed: a value given twice is there twice) */
        public final double[] values;
        /** the items that are no positive number with the reason: "「2abc」不是有效的数值", "「0」不是正数" */
        public final List<String> problems = new ArrayList<String>();
        /** where those items are in the text: start, end (exclusive) of each */
        public final List<int[]> problemSpans = new ArrayList<int[]>();

        Spec(double[] values) { this.values = values; }

        public boolean ok() { return problems.isEmpty(); }

        /** "「2abc」不是有效的数值", or "有 2 项不能识别：「2abc」不是有效的数值；「0」不是正数" (the first three) */
        public String problemText() {
            if (problems.isEmpty()) return "";
            if (problems.size() == 1) return problems.get(0);
            List<String> l = new ArrayList<String>(problems.subList(0, Math.min(3, problems.size())));
            return "有 " + problems.size() + " 项不能识别：" + String.join("；", l) + (problems.size() > 3 ? "；……" : "");
        }

        /** "1, 1.5, 2" (the numbers in use), "" without any */
        public String valuesText() { return listText(values); }
    }

    /** "1, 1.5, 2.5" */
    public static String listText(double[] v) {
        StringBuilder b = new StringBuilder();
        java.text.DecimalFormat f = new java.text.DecimalFormat("0.######", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US));
        for (double x : v) { if (b.length() > 0) b.append(", "); b.append(f.format(x)); }
        return b.toString();
    }

    private static final java.util.regex.Pattern SPEC_ITEM = java.util.regex.Pattern.compile("[^,;、\\s]+");

    public static Spec readSpec(String text) {
        String t = Numbers.fold(text);             // same length as the text: the positions hold for both
        List<Double> l = new ArrayList<Double>();
        List<String> probs = new ArrayList<String>();
        List<int[]> spans = new ArrayList<int[]>();
        java.util.regex.Matcher m = SPEC_ITEM.matcher(t);
        while (m.find()) {
            String why = Numbers.notPositive(m.group());
            if (why == null) l.add(Double.parseDouble(m.group()));
            else { probs.add("「" + Numbers.shorten(text.substring(m.start(), m.end())) + "」" + why); spans.add(new int[]{m.start(), m.end()}); }
        }
        Collections.sort(l);
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        Spec s = new Spec(a);
        s.problems.addAll(probs);
        s.problemSpans.addAll(spans);
        return s;
    }

    /** the numbers of {@link #readSpec}; items that are no positive number are left out */
    public static double[] parseSpec(String text) { return readSpec(text).values; }

    /** what 1.5.2 and earlier read from the same text (told when a project saved then is opened) */
    public static double[] parseSpec152(String text) {
        if (text == null) return new double[0];
        List<Double> l = new ArrayList<Double>();
        for (String p : text.trim().split("[,，、;；\\s]+")) {
            if (p.isEmpty()) continue;
            try { double v = Double.parseDouble(p); if (v > 0) l.add(v); } catch (NumberFormatException ignored) { }
        }
        Collections.sort(l);
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /**
     * Matches groups to the card's nominal frequencies (in order, allowing missing groups) and sets
     * nominalLpMm on groups the user has not edited. Needs a pixel size.
     */
    public static void assignNominal(Result r, double[] spec, double pixelMm) {
        for (Group g : r.groups) if (!g.nominalByUser) g.nominalLpMm = Double.NaN;
        r.nextNominal = Double.NaN;
        if (spec.length == 0 || pixelMm <= 0) return;
        for (Group g : r.groups) g.snr = r.noise > 0 ? g.swing / r.noise : Double.NaN;
        checkOrder(r);
        List<Group> gs = new ArrayList<Group>();
        for (Group g : cardOrder(r)) if (!g.excluded() || g.nominalByUser) gs.add(g);
        double[] f = new double[gs.size()], tol = new double[gs.size()];
        for (int i = 0; i < f.length; i++) {
            f[i] = gs.get(i).freqCyc / pixelMm;
            tol[i] = gs.get(i).freqCyc >= NEAR_NYQUIST ? 4 : 1;   // ±15 % is common there
        }
        double[] costs = skipCosts(gs);
        int first = 0;
        double low = 0;
        for (int end = 0; end <= gs.size(); end++) {
            if (end < gs.size() && !gs.get(end).nominalByUser) continue;
            double high = end == gs.size() ? Double.POSITIVE_INFINITY : gs.get(end).nominalLpMm;
            // A manually identified group bounds both adjacent runs, including when absent from the card list.
            int from = 0, to = spec.length;
            while (from < to && spec[from] <= low) from++;
            while (to > from && spec[to-1] >= high) to--;
            if (end > first && to > from) {
                int[] m = match(Arrays.copyOfRange(f,first,end), Arrays.copyOfRange(spec,from,to),
                        Arrays.copyOfRange(tol,first,end), Arrays.copyOfRange(costs,first,end));
                for (int i = 0; i < m.length; i++) if (m[i] >= 0) {
                    double nominal = spec[from+m[i]];
                    if (Math.abs(Math.log(f[first+i]/nominal)) <= 0.25) gs.get(first+i).nominalLpMm = nominal;
                }
            }
            first = end + 1;
            if (Double.isFinite(high)) low = Math.max(low,high);
        }
        double top = Double.NaN;
        for (Group g : r.groups) if (!Double.isNaN(g.nominalLpMm) && !g.excluded()) top = Double.isNaN(top) ? g.nominalLpMm : Math.max(top, g.nominalLpMm);
        if (!Double.isNaN(top)) for (double v : spec) if (v > top * 1.0001) { r.nextNominal = v; break; }
    }

    /** the groups in the order of the card (low → high frequency), judged from their positions; needs checkOrder() first */
    static List<Group> cardOrder(Result r) {
        List<Group> gs = new ArrayList<Group>(r.groups);
        Collections.sort(gs, new Comparator<Group>() { public int compare(Group a, Group b) { return Double.compare(a.centre(), b.centre()); } });
        if (r.cardDirection < 0) Collections.reverse(gs);
        return gs;
    }

    public static final class PixelEstimate {
        public double pitch = Double.NaN;
        public String note;
    }

    /** A value is returned only when identified groups or a unique card alignment determine the scale. */
    public static double estimatePixelMm(Result r, double[] spec) {
        return pixelEstimate(r, spec).pitch;
    }

    public static PixelEstimate pixelEstimate(Result r, double[] spec) {
        return pixelEstimate(r,spec,1);
    }

    public static PixelEstimate pixelEstimate(Result r, double[] spec, double normalPerPixelWidth) {
        PixelEstimate result = new PixelEstimate();
        List<Double> fc = new ArrayList<Double>();
        List<Double> anchors = new ArrayList<Double>();
        for (Group g : r.groups) g.snr = r.noise > 0 ? g.swing / r.noise : Double.NaN;
        checkOrder(r);
        for (Group g : cardOrder(r)) {
            if (g.nominalByUser && g.nominalLpMm > 0) {
                if (g.excluded() || !(g.freqCyc > 0 && g.freqCyc < 0.42)) {
                    result.note = "已指定的线组接近采样极限或频率无效，请改用可信的低频组标定";
                    return result;
                }
                anchors.add(g.freqCyc / g.nominalLpMm);
            }
            if (!g.excluded() && g.extrema.size() >= 5 && g.freqCyc < 0.42) fc.add(g.freqCyc);
        }
        if (!anchors.isEmpty()) {
            double pitch = median(anchors);
            for (double a : anchors) if (Math.abs(Math.log(a / pitch)) > 0.04) {
                result.note = "手动指定的线组推得的像素间距不一致，请核对标称频率";
                return result;
            }
            result.pitch = pitch;
            return result;
        }
        if (fc.size() < 3 || spec.length < 3) return result;
        double[] f = new double[fc.size()];
        for (int i = 0; i < f.length; i++) f[i] = fc.get(i);
        double best = Double.POSITIVE_INFINITY;
        java.util.Map<String, double[]> fits = new java.util.LinkedHashMap<String, double[]>();
        java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
        for (int a = 0; a < f.length; a++) {
            for (double sv : spec) {
                double px = f[a] / sv;                       // mm per pixel if group a is the spec value sv
                double[] g = new double[f.length];
                for (int i = 0; i < f.length; i++) g[i] = f[i] / px;
                int[] m = match(g, spec);
                String mapping = Arrays.toString(m);
                if (fits.containsKey(mapping)) continue;
                List<Double> ratios = new ArrayList<Double>();
                List<String> frequencies = new ArrayList<String>();
                for (int i = 0; i < m.length; i++) {
                    if (m[i] >= 0) {
                        ratios.add(f[i] / spec[m[i]]);
                        frequencies.add(Double.toString(spec[m[i]]));
                    } else frequencies.add("—");
                }
                if (ratios.size() < 3) continue;
                double pitch = median(ratios), residual = 0;
                for (double ratio : ratios) residual += Math.abs(Math.log(ratio / pitch));
                if (residual / ratios.size() >= 0.04) continue;
                double cost = residual + 0.35 * (f.length - ratios.size());
                fits.put(mapping, new double[]{cost, pitch});
                labels.put(mapping, String.join(" / ", frequencies));
                best = Math.min(best, cost);
            }
        }
        double bestPitch = Double.NaN;
        for (double[] fit : fits.values()) if (fit[0] == best) { bestPitch = fit[1]; break; }
        List<String> alternatives = new ArrayList<String>();
        List<Double> pitches = new ArrayList<Double>();
        List<String> mappings = new ArrayList<String>(fits.keySet());
        mappings.sort((a, b) -> Double.compare(fits.get(a)[0], fits.get(b)[0]));
        for (String mapping : mappings) {
            double[] fit = fits.get(mapping);
            if (fit[0] > best + 0.01 * f.length) continue;
            boolean distinct = true;
            for (double pitch : pitches) if (Math.abs(Math.log(fit[1] / pitch)) <= 0.04) distinct = false;
            if (!distinct) continue;
            pitches.add(fit[1]);
            String width=String.format(java.util.Locale.US,"像素宽 %.5g µm", fit[1]*1000/normalPerPixelWidth);
            if (Math.abs(normalPerPixelWidth-1) > 1e-6)
                width+=String.format(java.util.Locale.US,"（测量方向间距 %.5g µm）",fit[1]*1000);
            alternatives.add(width+" 对应 "+labels.get(mapping)+" lp/mm");
        }
        if (alternatives.size() > 1) result.note = "标定有多种可能的像素间距（" + String.join("、", alternatives)
                + "）。请在表格中给一个已识别的线组填写标称频率";
        else result.pitch = bestPitch;
        return result;
    }

    static int[] match(double[] f, double[] spec) { return match(f, spec, null, null); }

    /**
     * cost of leaving out card values between neighbouring groups (in card order): small as a rule (a missing
     * group is unusual), nothing where the gap between the two groups is far wider than the others — the space
     * a group that was not found would take
     */
    static double[] skipCosts(List<Group> cardOrder) {
        int k = cardOrder.size();
        double[] c = new double[k];
        java.util.Arrays.fill(c, 0.06);
        if (k < 3) return c;
        double[] gap = new double[k];
        List<Double> all = new ArrayList<Double>();
        for (int i = 1; i < k; i++) {
            Group a = cardOrder.get(i - 1), b = cardOrder.get(i);
            gap[i] = Math.abs(b.centre() - a.centre()) - ((a.endPos - a.startPos) + (b.endPos - b.startPos)) / 2;
            all.add(gap[i]);
        }
        double med = median(all);
        for (int i = 1; i < k; i++) if (med > 0 && gap[i] > 1.6 * med) c[i] = 0;
        return c;
    }

    /**
     * order-preserving matching of sorted values f to sorted spec (dynamic programming); -1 = unmatched.
     * tol[i] (≥ 1) divides the frequency mismatch of f[i]: for measurements known to be uncertain.
     * skipSpec[i] is the cost of leaving out card values between f[i − 1] and f[i] (default 0.06).
     */
    static int[] match(double[] f, double[] spec, double[] tol, double[] skipSpec) {
        int k = f.length, m = spec.length;
        double skip = 0.35;                  // leaving out a group
        double[][] d = new double[k + 1][m + 1];
        int[][] how = new int[k + 1][m + 1]; // 0 = match, 1 = skip spec, 2 = skip group
        for (int i = 1; i <= k; i++) { d[i][0] = i * skip; how[i][0] = 2; }
        for (int j = 1; j <= m; j++) { d[0][j] = 0; how[0][j] = 1; }
        for (int i = 1; i <= k; i++)
            for (int j = 1; j <= m; j++) {
                double mt = d[i - 1][j - 1] + Math.abs(Math.log(f[i - 1] / spec[j - 1])) / (tol == null ? 1 : tol[i - 1]);
                // leaving out a card value is free before the first and after the last group,
                // and costs a little in between (a missing group is unusual)
                double ss = d[i][j - 1] + (i == 0 || i == k ? 0 : skipSpec == null ? 0.06 : skipSpec[i]);
                double sg = d[i - 1][j] + skip;
                if (mt <= ss && mt <= sg) { d[i][j] = mt; how[i][j] = 0; }
                else if (ss <= sg) { d[i][j] = ss; how[i][j] = 1; }
                else { d[i][j] = sg; how[i][j] = 2; }
            }
        int[] res = new int[k];
        Arrays.fill(res, -1);
        int i = k, j = m;
        while (i > 0 && j >= 0) {
            if (j == 0) { i--; continue; }
            int h = how[i][j];
            if (h == 0) { res[i - 1] = j - 1; i--; j--; }
            else if (h == 1) j--;
            else i--;
        }
        return res;
    }

    // ------------------------------------------------------------------ statistics helpers

    /** noise from the flattest parts: residual std of local straight-line fits, 20th percentile */
    static double noise(double[] v) {
        int win = 7, n = v.length;
        if (n < win + 2) return 0;
        double[] s = new double[n - win + 1];
        for (int i = 0; i + win <= n; i++) {
            double mx = (win - 1) / 2.0, sxx = 0, sy = 0, sxy = 0;
            for (int j = 0; j < win; j++) { double x = j - mx; sxx += x * x; sy += v[i + j]; sxy += x * v[i + j]; }
            double b = sxy / sxx, a = sy / win, ss = 0;
            for (int j = 0; j < win; j++) { double res = v[i + j] - (a + b * (j - mx)); ss += res * res; }
            s[i] = Math.sqrt(ss / (win - 2));
        }
        Arrays.sort(s);
        return s[(int) (0.2 * (s.length - 1))];
    }

    private static double medianSpan(List<Extremum> r, boolean max) {
        List<Double> l = new ArrayList<Double>();
        for (Extremum e : r) if (e.max == max && !Double.isNaN(e.span)) l.add(e.span);
        return l.isEmpty() ? Double.NaN : median(l);
    }

    static double percentile(double[] v, double p) {
        double[] c = v.clone();
        Arrays.sort(c);
        int i = (int) Math.round(p / 100.0 * (c.length - 1));
        return c[Math.max(0, Math.min(c.length - 1, i))];
    }

    static double median(List<Double> l) {
        double[] a = new double[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        Arrays.sort(a);
        int n = a.length;
        return n % 2 == 1 ? a[n / 2] : (a[n / 2 - 1] + a[n / 2]) / 2;
    }
}
