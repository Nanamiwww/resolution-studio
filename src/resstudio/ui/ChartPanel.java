package resstudio.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Line / scatter chart with gridlines, shaded bands, reference lines, a hover read-out and an optional
 * drag-to-select range (used to mark a line-pair group by hand).
 */
public class ChartPanel extends JComponent {

    public static class Series {
        public final double[] x, y;
        public final String name;
        public final Color color;
        public final float width;
        public final boolean dashed;
        public boolean line = true;      // draw the connecting line
        public boolean markers = false;  // draw a dot at every point
        public float markerSize = 7f;
        public boolean tooltip = true;   // include in the hover read-out
        public boolean legend = true;
        public Series(String name, double[] x, double[] y, Color color, float width, boolean dashed) {
            this.name = name; this.x = x; this.y = y; this.color = color; this.width = width; this.dashed = dashed;
        }
        public Series markers(boolean withLine, float size) { this.markers = true; this.line = withLine; this.markerSize = size; return this; }
        public Series quiet() { this.tooltip = false; this.legend = false; return this; }
    }

    public static class Marker {
        public final double x; public final String label;
        public Marker(double x, String label) { this.x = x; this.label = label; }
    }

    public static class Band {
        public final double x0, x1; public final Color color; public final String label;
        public Band(double x0, double x1, Color color, String label) { this.x0 = x0; this.x1 = x1; this.color = color; this.label = label; }
    }

    public static class HRef {
        public final double y; public final String label; public final boolean strong;
        public HRef(double y, String label, boolean strong) { this.y = y; this.label = label; this.strong = strong; }
    }

    public interface RangeListener { void rangeSelected(double x0, double x1); }

    private final List<Series> series = new ArrayList<Series>();
    private final List<Marker> markers = new ArrayList<Marker>();
    private final List<Band> bands = new ArrayList<Band>();
    private final List<HRef> hRefs = new ArrayList<HRef>();
    private double xMin = 0, xMax = 1, yMin = 0, yMax = 1;
    private String xLabel = "", yLabel = "", emptyText = "暂无数据", hint = null;
    private static String formatCoordinate(String format, double value) {
        if (format.length() == 4 && format.startsWith("%.") && format.endsWith("f"))
            return resstudio.core.Numbers.decimal(value, format.charAt(2) - '0');
        return String.format(Locale.US, format, value);
    }
    private String xFormat = "%.2f", yFormat = "%.3f";
    private int hoverX = -1;
    private boolean legend = true;
    private RangeListener rangeListener;
    private int dragFrom = -1, dragTo = -1;

    // plot area insets
    private static final int L = 64, R = 18, T = 16, B = 44;

    public ChartPanel() {
        setOpaque(true);
        MouseAdapter ma = new MouseAdapter() {
            public void mouseMoved(MouseEvent e) { hoverX = e.getX(); repaint(); }
            public void mouseExited(MouseEvent e) { hoverX = -1; repaint(); }
            public void mousePressed(MouseEvent e) {
                if (rangeListener != null && SwingUtilities.isLeftMouseButton(e) && !series.isEmpty()) { dragFrom = clampX(e.getX()); dragTo = dragFrom; }
            }
            public void mouseDragged(MouseEvent e) {
                hoverX = e.getX();
                if (dragFrom >= 0) { dragTo = clampX(e.getX()); }
                repaint();
            }
            public void mouseReleased(MouseEvent e) {
                if (dragFrom >= 0 && Math.abs(dragTo - dragFrom) > 5 && rangeListener != null) {
                    int pw = getWidth() - L - R;
                    double a = xMin + (Math.min(dragFrom, dragTo) - L) / (double) pw * (xMax - xMin);
                    double b = xMin + (Math.max(dragFrom, dragTo) - L) / (double) pw * (xMax - xMin);
                    dragFrom = dragTo = -1;
                    rangeListener.rangeSelected(a, b);
                }
                dragFrom = dragTo = -1;
                repaint();
            }
        };
        addMouseListener(ma);
        addMouseMotionListener(ma);
        setMinimumSize(new Dimension(200, 160));
    }

    private int clampX(int x) { return Math.max(L, Math.min(getWidth() - R, x)); }

    public void clear() { series.clear(); markers.clear(); hRefs.clear(); bands.clear(); hint = null; repaint(); }
    public void addSeries(Series s) { series.add(s); repaint(); }
    public void addMarker(Marker m) { markers.add(m); }
    public void addBand(Band b) { bands.add(b); }
    public void addHRef(double y) { hRefs.add(new HRef(y, null, false)); }
    public void addHRef(HRef h) { hRefs.add(h); }
    public void setRange(double x0, double x1, double y0, double y1) { xMin = x0; xMax = x1 > x0 ? x1 : x0 + 1; yMin = y0; yMax = y1 > y0 ? y1 : y0 + 1; repaint(); }
    public void setLabels(String xl, String yl) { xLabel = xl; yLabel = yl; }
    public void setFormats(String xf, String yf) { xFormat = xf; yFormat = yf; }
    public void setEmptyText(String s) { emptyText = s; repaint(); }
    public void setHint(String s) { hint = s; repaint(); }
    public void setLegend(boolean b) { legend = b; }
    public void setRangeListener(RangeListener l) { rangeListener = l; }
    public boolean isEmpty() { return series.isEmpty(); }

    /** y-range that fits all series with some padding */
    public double[] autoY(double x0, double x1) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (Series s : series)
            for (int i = 0; i < s.x.length; i++)
                if (s.x[i] >= x0 && s.x[i] <= x1 && !Double.isNaN(s.y[i])) { lo = Math.min(lo, s.y[i]); hi = Math.max(hi, s.y[i]); }
        if (lo == Double.MAX_VALUE) return new double[]{0, 1};
        double pad = (hi - lo) * 0.08;
        if (pad == 0) pad = Math.abs(hi) * 0.1 + 1;
        return new double[]{lo - pad, hi + pad};
    }

    @Override protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        paintChart(g, getWidth(), getHeight(), Theme.chart(false), true);
        g.dispose();
    }

    /** renders the chart to an image (always in light colours, for reports) */
    public BufferedImage toImage(int w, int h, double s) { return toImage(w, h, s, null); }

    /**
     * the chart for export; caption lines (what was measured, under which conditions, warnings) go below it, so the
     * picture still says where it came from when it is shown without the program
     */
    public BufferedImage toImage(int w, int h, double s, java.util.List<String> caption) {
        Theme.ChartColors c = Theme.chart(true);
        Font f = Theme.font(Font.PLAIN, 11f);
        java.util.List<String> lines = new java.util.ArrayList<String>();
        if (caption != null) {
            Graphics2D mg = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
            FontMetrics fm = mg.getFontMetrics(f);
            java.awt.font.FontRenderContext frc = mg.getFontRenderContext();
            for (String t : caption) {           // wrap to the chart width; continuation lines are indented
                String rest = t;
                boolean first = true;
                while (!rest.isEmpty()) {
                    String prefix = first ? "" : "    ";
                    int avail = w - 28 - fm.stringWidth(prefix);
                    int n = Math.min(rest.length(), Math.max(1, avail));
                    if (textWidth(rest.substring(0, n), f, fm, frc) > avail) {
                        int lo = 1, hi = n;
                        while (lo < hi) {
                            int mid = (lo + hi + 1) / 2;
                            if (textWidth(rest.substring(0, mid), f, fm, frc) <= avail) lo = mid;
                            else hi = mid - 1;
                        }
                        n = lo;
                    }
                    if (n < rest.length()) n = breakAt(rest, n);
                    if (n < rest.length() && Character.isLowSurrogate(rest.charAt(n))) n += n > 1 ? -1 : 1;
                    lines.add(prefix + rest.substring(0, n));
                    rest = rest.substring(n).trim();
                    first = false;
                }
            }
            mg.dispose();
        }
        int extra = lines.isEmpty() ? 0 : 10 + 16 * lines.size();
        if ((long)(w * s) * (long)((h + extra) * s) > Math.min(60000000L, Runtime.getRuntime().maxMemory() / 12))
            throw new IllegalArgumentException("图注过长，请减少可见曲线或分批导出。");
        BufferedImage im = new BufferedImage((int) (w * s), (int) ((h + extra) * s), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.scale(s, s);
        g.setColor(c.bg);
        g.fillRect(0, 0, w, h + extra);
        paintChart(g, w, h, c, false);
        if (!lines.isEmpty()) {
            Theme.hq(g);
            g.setFont(f);
            g.setColor(c.muted);
            int y = h + 6;
            for (String t : lines) { y += 16; drawText(g, t, f, 14, y - 4); }
        }
        g.dispose();
        return im;
    }

    /**
     * the text with every run of characters the font cannot show (a symbol, a rare letter in a file name …) set in
     * the logical Dialog font, which falls back to the system's symbol and CJK fonts: a physical font alone draws
     * them as empty boxes (1.5 exported "点像素尺寸旁的 □")
     */
    public static java.text.AttributedString withFallback(String s, Font f) {
        java.text.AttributedString as = new java.text.AttributedString(s);
        as.addAttribute(java.awt.font.TextAttribute.FONT, f);
        Font fb = null;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i), n = Character.charCount(cp);
            if (!f.canDisplay(cp)) {
                if (fb == null) fb = new Font(Font.DIALOG, f.getStyle(), f.getSize()).deriveFont(f.getSize2D());
                as.addAttribute(java.awt.font.TextAttribute.FONT, fb, i, i + n);
            }
            i += n;
        }
        return as;
    }

    /** draws a caption line: as before when the font has every character, with fallback runs otherwise */
    public static void drawText(Graphics2D g, String s, Font f, float x, float y) {
        if (s.isEmpty()) return;
        if (f.canDisplayUpTo(s) < 0) { g.setFont(f); g.drawString(s, x, y); }
        else g.drawString(withFallback(s, f).getIterator(), x, y);
    }

    static double textWidth(String s, Font f, FontMetrics fm, java.awt.font.FontRenderContext frc) {
        if (s.isEmpty()) return 0;
        if (f.canDisplayUpTo(s) < 0) return fm.stringWidth(s);
        return new java.awt.font.TextLayout(withFallback(s, f).getIterator(), frc).getAdvance();
    }

    /**
     * where to end a caption line that must be cut at or before n: after punctuation or a separator in its last third,
     * otherwise not inside a number or a Latin word ("1.81 lp/mm" stays whole); n itself as the last resort
     */
    static int breakAt(String s, int n) {
        int lo = Math.max(1, n * 2 / 3);
        for (int k = n; k > lo; k--) if ("·，；。、）)".indexOf(s.charAt(k - 1)) >= 0) return k;   // between the parts of a line
        for (int k = n; k > lo; k--) if ("：:, ".indexOf(s.charAt(k - 1)) >= 0) return k;
        for (int k = n; k > lo; k--) if (!word(s.charAt(k - 1)) || !word(s.charAt(k))) return k;
        return n;
    }

    private static boolean word(char c) { return c < 128 && (Character.isLetterOrDigit(c) || c == '.' || c == '/' || c == '%' || c == '-') || c == 'µ'; }

    private double sx(double x, int pw) { return L + (x - xMin) / (xMax - xMin) * pw; }
    private double sy(double y, int ph) { return T + (1 - (y - yMin) / (yMax - yMin)) * ph; }

    private void paintChart(Graphics2D g, int w, int h, Theme.ChartColors c, boolean interactive) {
        Theme.hq(g);
        g.setColor(c.bg);
        g.fillRect(0, 0, w, h);
        int pw = w - L - R, ph = h - T - B;
        if (pw < 40 || ph < 40) return;

        Font small = Theme.font(Font.PLAIN, 11f), label = Theme.font(Font.PLAIN, 12f);

        // bands behind everything
        if (!series.isEmpty()) {
            Shape clip0 = g.getClip();
            g.clip(new Rectangle2D.Double(L, T, pw, ph));
            for (Band b : bands) {
                double x0 = sx(b.x0, pw), x1 = sx(b.x1, pw);
                g.setColor(Theme.alpha(Theme.plotColor(new Color(b.color.getRGB()),!interactive), interactive ? b.color.getAlpha() : 28));
                g.fill(new Rectangle2D.Double(x0, T, Math.max(1, x1 - x0), ph));
            }
            g.setClip(clip0);
        }

        // grid + ticks
        double[] xt = ticks(xMin, xMax, Math.max(3, pw / 90));
        double[] yt = ticks(yMin, yMax, Math.max(4, ph / 36));
        g.setStroke(new BasicStroke(1f));
        g.setFont(small);
        FontMetrics fm = g.getFontMetrics();
        for (double v : xt) {
            double x = sx(v, pw);
            g.setColor(c.grid); g.draw(new Line2D.Double(x, T, x, T + ph));
            String s = fmtTick(v, xt);
            g.setColor(c.muted); g.drawString(s, (float) (x - fm.stringWidth(s) / 2.0), T + ph + 16);
        }
        for (double v : yt) {
            double y = sy(v, ph);
            g.setColor(c.grid); g.draw(new Line2D.Double(L, y, L + pw, y));
            String s = fmtTick(v, yt);
            g.setColor(c.muted); g.drawString(s, L - 8 - fm.stringWidth(s), (float) (y + fm.getAscent() / 2.0 - 1));
        }

        // axis labels
        g.setFont(label);
        fm = g.getFontMetrics();
        g.setColor(c.text);
        g.drawString(xLabel, L + (pw - fm.stringWidth(xLabel)) / 2f, h - 8);
        AffineTransform old = g.getTransform();
        g.rotate(-Math.PI / 2);
        g.drawString(yLabel, -(T + (ph + fm.stringWidth(yLabel)) / 2f), 15);
        g.setTransform(old);

        g.setColor(c.axis);
        g.draw(new Line2D.Double(L, T + ph, L + pw, T + ph));
        g.draw(new Line2D.Double(L, T, L, T + ph));

        if (series.isEmpty()) {
            g.setFont(Theme.font(Font.PLAIN, 13f));
            fm = g.getFontMetrics();
            g.setColor(c.muted);
            g.drawString(emptyText, L + (pw - fm.stringWidth(emptyText)) / 2f, T + ph / 2f);
            return;
        }

        Shape clip = g.getClip();
        g.clip(new Rectangle2D.Double(L, T - 1, pw + 1, ph + 2));

        // reference lines
        for (HRef r : hRefs) {
            if (r.y <= yMin || r.y >= yMax) continue;
            double y = sy(r.y, ph);
            g.setStroke(r.strong ? new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{6, 4}, 0)
                    : new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{4, 4}, 0));
            g.setColor(r.strong ? Theme.alpha(c.threshold, 220) : c.refLine);
            g.draw(new Line2D.Double(L, y, L + pw, y));
            if (r.label != null) {
                g.setFont(small);
                g.setColor(r.strong ? c.threshold : c.muted);
                g.drawString(r.label, L + 6, (float) y - 4);
            }
        }
        g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{4, 4}, 0));
        for (Marker m : markers) {
            if (m.x < xMin || m.x > xMax) continue;
            double x = sx(m.x, pw);
            g.setColor(c.muted);
            g.draw(new Line2D.Double(x, T, x, T + ph));
        }

        // series
        for (Series s : series) {
            if (s.line) {
                Path2D p = new Path2D.Double();
                boolean started = false;
                for (int i = 0; i < s.x.length; i++) {
                    if (Double.isNaN(s.y[i]) || Double.isNaN(s.x[i])) { started = false; continue; }
                    double x = sx(s.x[i], pw), y = sy(s.y[i], ph);
                    if (!started) { p.moveTo(x, y); started = true; } else p.lineTo(x, y);
                }
                g.setColor(Theme.plotColor(s.color,!interactive));
                g.setStroke(s.dashed ? new BasicStroke(s.width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1, new float[]{6, 4}, 0)
                        : new BasicStroke(s.width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(p);
            }
            if (s.markers) {
                double r = s.markerSize / 2;
                for (int i = 0; i < s.x.length; i++) {
                    if (Double.isNaN(s.y[i]) || Double.isNaN(s.x[i])) continue;
                    double x = sx(s.x[i], pw), y = sy(s.y[i], ph);
                    Ellipse2D e = new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r);
                    g.setColor(c.bg); g.fill(e);
                    g.setColor(Theme.plotColor(s.color,!interactive)); g.setStroke(new BasicStroke(1.8f)); g.draw(e);
                }
            }
        }

        // drag selection
        if (dragFrom >= 0 && dragTo != dragFrom) {
            int a = Math.min(dragFrom, dragTo), b = Math.max(dragFrom, dragTo);
            g.setColor(Theme.alpha(Theme.accent(), 45));
            g.fillRect(a, T, b - a, ph);
            g.setColor(Theme.alpha(Theme.accent(), 160));
            g.setStroke(new BasicStroke(1f));
            g.drawRect(a, T, b - a, ph);
        }
        g.setClip(clip);

        // band labels (skip ones that would overlap the previous label)
        g.setFont(small);
        fm = g.getFontMetrics();
        double lastRight = -1e9;
        for (Band b : bands) {
            if (b.label == null || b.x1 < xMin || b.x0 > xMax) continue;
            double cx = (sx(b.x0, pw) + sx(b.x1, pw)) / 2;
            int tw = fm.stringWidth(b.label);
            double lx = cx - tw / 2.0;
            if (lx < lastRight + 4) continue;
            lastRight = lx + tw;
            g.setColor(c.text);
            g.drawString(b.label, (float) lx, T + 12);
        }

        // marker labels
        for (Marker m : markers) {
            if (m.x < xMin || m.x > xMax) continue;
            double x = sx(m.x, pw);
            int tw = fm.stringWidth(m.label);
            double lx = x + 5;
            if (lx + tw > L + pw) lx = x - 5 - tw;
            g.setColor(c.muted);
            g.drawString(m.label, (float) lx, T + (bands.isEmpty() ? 13 : 27));
        }

        // legend
        List<Series> leg = new ArrayList<Series>();
        for (Series s : series) if (s.legend) leg.add(s);
        if (legend && leg.size() > 1 && pw > 138 && ph > 76) {
            int max = Math.max(2, (ph - 42) / 18);
            int shown = leg.size() <= max ? leg.size() : max - 1;
            String more = "另有 " + (leg.size() - shown) + " 条曲线";
            int lw = 0;
            for (int j = 0; j < shown; j++) lw = Math.max(lw, fm.stringWidth(leg.get(j).name));
            if (shown < leg.size()) lw = Math.max(lw, fm.stringWidth(more));
            int bw = Math.min(lw + 38, pw / 2), bh = Math.min(max, leg.size()) * 18 + 10;
            double bx = L + pw - bw - 8, by = T + 22;
            g.setColor(Theme.alpha(c.tooltipBg, 235));
            g.fill(new RoundRectangle2D.Double(bx, by, bw, bh, 10, 10));
            g.setColor(c.tooltipBorder);
            g.setStroke(new BasicStroke(1f));
            g.draw(new RoundRectangle2D.Double(bx, by, bw, bh, 10, 10));
            int i = 0;
            for (Series s : leg) {
                if (i == shown) break;
                double yy = by + 14 + i * 18;
                g.setColor(Theme.plotColor(s.color,!interactive));
                if (s.line) {
                    g.setStroke(s.dashed ? new BasicStroke(2.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{4, 3}, 0)
                            : new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.draw(new Line2D.Double(bx + 9, yy - 4, bx + 25, yy - 4));
                }
                if (s.markers) { g.setStroke(new BasicStroke(1.8f)); g.draw(new Ellipse2D.Double(bx + 14, yy - 7, 6, 6)); }
                g.setColor(c.text);
                drawText(g, fitName(s.name, fm, bw - 38), g.getFont(), (float) bx + 31, (float) yy);
                i++;
            }
            if (shown < leg.size()) {
                g.setColor(c.muted);
                g.drawString(fitName(more, fm, bw - 18), (float) bx + 9, (float) by + 14 + shown * 18);
            }
        }

        if (interactive && hint != null && dragFrom < 0) {
            g.setFont(small);
            fm = g.getFontMetrics();
            g.setColor(c.muted);
            g.drawString(hint, L + pw - fm.stringWidth(hint) - 8, T + ph - 8);
        }

        // hover read-out
        if (interactive && hoverX >= L && hoverX <= L + pw && dragFrom < 0) {
            double xv = xMin + (hoverX - L) / (double) pw * (xMax - xMin);
            g.setColor(c.axis);
            g.setStroke(new BasicStroke(1f));
            g.draw(new Line2D.Double(hoverX, T, hoverX, T + ph));
            List<String> lines = new ArrayList<String>();
            List<Color> cols = new ArrayList<Color>();
            lines.add(xLabel.replaceAll("\\s*[（(].*[)）]", "") + "  " + formatCoordinate(xFormat, xv) + unitOf(xLabel));
            cols.add(null);
            int shown = 0;
            for (Series s : series) {
                if (!s.tooltip) continue;
                double yv = interp(s, xv);
                if (Double.isNaN(yv)) continue;
                double py = sy(yv, ph);
                if (py >= T && py <= T + ph) {
                    g.setColor(c.bg); g.fill(new Ellipse2D.Double(hoverX - 4.5, py - 4.5, 9, 9));
                    g.setColor(Theme.plotColor(s.color,!interactive)); g.setStroke(new BasicStroke(2f)); g.draw(new Ellipse2D.Double(hoverX - 3.5, py - 3.5, 7, 7));
                }
                lines.add((countTooltip() > 1 ? fitName(s.name, fm, Math.max(25, pw / 2 - 88)) + "  "
                        : yLabel.replaceAll("\\s*[（(].*[)）]", "") + "  ") + String.format(Locale.US, yFormat, yv));
                cols.add(Theme.plotColor(s.color,false));
                if (++shown >= Math.min(8, Math.max(1, (ph - 38) / 17))) break;
            }
            g.setFont(small);
            fm = g.getFontMetrics();
            int tw = 0;
            for (String s : lines) tw = Math.max(tw, fm.stringWidth(s));
            int bw = tw + 26, bh = lines.size() * 17 + 10;
            double bx = hoverX + 12, by = T + 8;
            if (bx + bw > L + pw) bx = hoverX - 12 - bw;
            bx = Math.max(L, bx);
            g.setColor(c.tooltipBg);
            g.fill(new RoundRectangle2D.Double(bx, by, bw, bh, 10, 10));
            g.setColor(c.tooltipBorder);
            g.draw(new RoundRectangle2D.Double(bx, by, bw, bh, 10, 10));
            for (int i = 0; i < lines.size(); i++) {
                double yy = by + 18 + i * 17;
                if (cols.get(i) != null) { g.setColor(cols.get(i)); g.fill(new Ellipse2D.Double(bx + 9, yy - 8, 7, 7)); }
                g.setColor(i == 0 ? c.muted : c.text);
                drawText(g, lines.get(i), g.getFont(), (float) bx + (cols.get(i) != null ? 21 : 9), (float) yy);
            }
        }
    }

    /** Keep the sequence number and the differentiating tail. The full name remains in the caption. */
    static String fitName(String s, FontMetrics fm, int width) {
        if (fm.stringWidth(s) <= width) return s;
        int lo = 0, hi = s.codePointCount(0, s.length());
        String best = "…";
        while (lo < hi) {
            int keep = (lo + hi + 1) / 2;
            int end = s.offsetByCodePoints(0, (keep + 1) / 2);
            int start = s.offsetByCodePoints(s.length(), -keep / 2);
            String candidate = s.substring(0, end) + "…" + s.substring(start);
            if (fm.stringWidth(candidate) <= width) { best = candidate; lo = keep; }
            else hi = keep - 1;
        }
        return best;
    }

    private int countTooltip() { int n = 0; for (Series s : series) if (s.tooltip) n++; return n; }

    private static String unitOf(String label) {
        int a = Math.max(label.indexOf('('), label.indexOf('（')), b = Math.max(label.indexOf(')'), label.indexOf('）'));
        return a >= 0 && b > a ? " " + label.substring(a + 1, b) : "";
    }

    private static double interp(Series s, double x) {
        double[] xs = s.x;
        if (xs.length == 0) return Double.NaN;
        // series may be unsorted (e.g. a few points): find the bracketing pair by scanning
        boolean sorted = true;
        for (int i = 1; i < xs.length; i++) if (xs[i] < xs[i - 1]) { sorted = false; break; }
        if (!sorted) return Double.NaN;
        if (x < xs[0] || x > xs[xs.length - 1]) return Double.NaN;
        int lo = 0, hi = xs.length - 1;
        while (hi - lo > 1) { int m = (lo + hi) / 2; if (xs[m] <= x) lo = m; else hi = m; }
        if (Double.isNaN(s.y[lo]) || Double.isNaN(s.y[hi])) return Double.NaN;
        double t = xs[hi] == xs[lo] ? 0 : (x - xs[lo]) / (xs[hi] - xs[lo]);
        return s.y[lo] + t * (s.y[hi] - s.y[lo]);
    }

    static double[] ticks(double lo, double hi, int target) {
        double span = hi - lo;
        if (span <= 0) return new double[]{lo};
        double raw = span / target;
        double mag = Math.pow(10, Math.floor(Math.log10(raw)));
        double n = raw / mag;
        double step = (n < 1.5 ? 1 : n < 3 ? 2 : n < 7 ? 5 : 10) * mag;
        double start = Math.ceil(lo / step - 1e-9) * step;
        List<Double> l = new ArrayList<Double>();
        for (double v = start; v <= hi + step * 1e-9; v += step) l.add(Math.abs(v) < step * 1e-9 ? 0 : v);
        double[] r = new double[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    private static String fmtTick(double v, double[] all) {
        double step = all.length > 1 ? Math.abs(all[1] - all[0]) : 1;
        int dec = step >= 1 ? 0 : (int) Math.ceil(-Math.log10(step) - 1e-9);
        if (dec > 5) return String.format(Locale.US, "%.3g", v);
        return resstudio.core.Numbers.decimal(v, Math.max(0, dec));
    }
}
