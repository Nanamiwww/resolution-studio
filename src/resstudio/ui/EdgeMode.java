package resstudio.ui;

import resstudio.core.*;
import resstudio.io.Exporter;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Line2D;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Slanted-edge MTF mode. */
class EdgeMode extends Mode {

    private final MTFSettings settings = new MTFSettings();
    private Rectangle roi;
    private MTFResult current;
    private String currentError;
    private final List<Measurement> saved = new ArrayList<Measurement>();
    private int measureCounter = 0;
    private final Timer liveTimer;

    private final ChartPanel chart = new ChartPanel();
    private JComponent sideCol, chartCard;
    private JComboBox<String> oversampleBox, xRangeBox;
    private JCheckBox hammingBox, derivBox, rotateBox;
    private JToggleButton tabMtf, tabEsf, tabLsf;
    private Widgets.MetricTile t20, t10, tNyq, tAngle;
    private JLabel dirLabel, dFwhm, dCnr, dRows, savedCount;
    private JPanel resultBody, warnBox, savedListPanel, errPanel;
    private CardLayout resultCards;
    private JButton saveBtn;

    EdgeMode(MainFrame app) {
        super(app);
        settings.oversample = app.prefs.getInt("oversample", 4);
        settings.hammingWindow = app.prefs.getBoolean("hamming", true);
        settings.derivativeCorrection = app.prefs.getBoolean("deriv", true);
        liveTimer = new Timer(70, e -> compute());
        liveTimer.setRepeats(false);
        build();
    }

    String title() { return "刃边 MTF"; }
    JComponent side() { return sideCol; }
    JComponent chartCard() { return chartCard; }
    String viewerHint() { return "拖动鼠标框选刃边 · 拖动边框调整 · 方向键微调（Shift ×10）· 滚轮缩放 · 右键拖动平移"; }

    // ------------------------------------------------------------------ layout

    private void build() {
        MainFrame.SideColumn col = new MainFrame.SideColumn();
        col.addCard(buildParamsCard());
        col.addCard(buildResultCard());
        col.addCard(buildSavedCard());
        col.add(Box.createVerticalGlue());
        sideCol = col;
        chartCard = buildChartCard();
        refreshResults();
        refreshSaved();
        refreshChart();
    }

    private JComponent buildChartCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 8));
        card.setBorder(new EmptyBorder(10, 14, 12, 14));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        Widgets.Segmented seg = new Widgets.Segmented();
        tabMtf = seg.add("MTF 曲线", true);
        tabLsf = seg.add("线扩展函数 LSF", false);
        tabEsf = seg.add("边缘扩展函数 ESF", false);
        ActionListener tabL = e -> { xRangeBox.setVisible(tabMtf.isSelected()); refreshChart(); };
        tabMtf.addActionListener(tabL); tabLsf.addActionListener(tabL); tabEsf.addActionListener(tabL);
        head.add(seg, BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        xRangeBox = new JComboBox<String>(new String[]{"横轴到奈奎斯特频率", "横轴到 1.5 倍奈奎斯特", "横轴到 2 倍奈奎斯特"});
        xRangeBox.setSelectedIndex(app.prefs.getInt("xrange", 0));
        xRangeBox.addActionListener(e -> { app.prefs.putInt("xrange", xRangeBox.getSelectedIndex()); refreshChart(); });
        xRangeBox.setFocusable(false);
        right.add(xRangeBox);
        JButton png = Widgets.toolButton("image", "把当前图表导出为 PNG 图片");
        png.addActionListener(e -> exportPng());
        right.add(png);
        JButton copy = Widgets.toolButton("copy", "复制结果摘要到剪贴板");
        copy.addActionListener(e -> copySummary());
        right.add(copy);
        head.add(right, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);
        card.add(chart, BorderLayout.CENTER);
        return card;
    }

    private JComponent buildParamsCard() {
        Widgets.Card card = new Widgets.Card(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0; c.gridy = 0; c.gridwidth = 3; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);
        card.add(Widgets.title("测量参数"), c);
        c.gridwidth = 1; c.weightx = 0; c.fill = GridBagConstraints.NONE; c.insets = new Insets(4, 0, 4, 8);

        addRowUnit(card, c, 1, "像素尺寸", app.pixelSpinner(), app.pixelUnit());

        oversampleBox = new JComboBox<String>(new String[]{"4 倍（ISO 12233 标准）", "8 倍", "2 倍"});
        oversampleBox.setSelectedIndex(settings.oversample == 8 ? 1 : settings.oversample == 2 ? 2 : 0);
        oversampleBox.addActionListener(e -> {
            int[] v = {4, 8, 2};
            settings.oversample = v[oversampleBox.getSelectedIndex()];
            app.prefs.putInt("oversample", settings.oversample);
            compute();
        });
        oversampleBox.setFocusable(false);
        addRow(card, c, 2, "过采样", oversampleBox, null);

        JPanel checks = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        checks.setOpaque(false);
        hammingBox = new JCheckBox("Hamming 窗", settings.hammingWindow);
        hammingBox.setToolTipText("对 LSF 加窗以压低噪声，多数标准软件默认开启");
        hammingBox.addActionListener(e -> { settings.hammingWindow = hammingBox.isSelected(); app.prefs.putBoolean("hamming", settings.hammingWindow); compute(); });
        derivBox = new JCheckBox("导数校正", settings.derivativeCorrection);
        derivBox.setToolTipText("补偿离散求导带来的高频衰减（sfrmat / ISO 12233 做法）");
        derivBox.addActionListener(e -> { settings.derivativeCorrection = derivBox.isSelected(); app.prefs.putBoolean("deriv", settings.derivativeCorrection); compute(); });
        hammingBox.setFocusable(false); derivBox.setFocusable(false);
        checks.add(hammingBox);
        checks.add(Box.createHorizontalStrut(14));
        checks.add(derivBox);
        addRow(card, c, 3, "处理", checks, null);

        // experimental: off at every start, and switching it on needs a confirmation
        rotateBox = new JCheckBox("亚像素采样不足时旋转后计算（实验性）", false);
        rotateBox.setOpaque(false);
        rotateBox.setFocusable(false);
        rotateBox.setToolTipText("<html>刃边几乎与像素行 / 列平行，或倾角正好落在 26.6°、45° 这类“整齐”的斜率上时，标准方法缺少亚像素信息。<br>"
                + "开启后，遇到这种选区程序会把它旋转到约 4° 再计算，并补偿插值的模糊；结果只作粗略参考。<br>"
                + "倾角大但不在这类斜率上时不需要旋转：标准方法测的就是刃边法线方向的 MTF。</html>");
        rotateBox.addActionListener(e -> {
            if (rotateBox.isSelected() && !confirmRotation()) rotateBox.setSelected(false);
            compute();
        });
        addRow(card, c, 4, "旋转计算", rotateBox, null);
        return card;
    }

    /** warns before the experimental rotation is switched on; true = the user still wants it */
    private boolean confirmRotation() {
        String msg = "<html><body style='width:430px; line-height:1.45'>"
                + "开启后，遇到亚像素采样严重不足的选区，程序会先把选区内的图像<b>旋转到约 4°</b>，再按刃边法计算 MTF。"
                + "这包括两种情况：刃边几乎与像素行或列平行（刃边在选区内横移不到半个像素）；"
                + "或倾角正好落在 14°、18.4°、26.6°、33.7°、45° 这类“整齐”的斜率附近（各行只重复几种亚像素位置）。<br><br>"
                + "<b>开启此选项后，结果可能不可靠：</b><br>"
                + "• 旋转要插值，插值会让图像变模糊。程序会按插值核的频率响应做补偿，但只能部分抵消；<br>"
                + "• 原始采样中缺失的亚像素信息和混叠，旋转也无法恢复：系统越锐利（奈奎斯特处 MTF 越高），误差越大；<br>"
                + "• 接近奈奎斯特频率（约 0.7 倍以上）的部分误差可能很大，奈奎斯特频率以上的曲线不可信。<br><br>"
                + "这类结果只适合粗略参考，不能代替按 2°～5° 倾斜摆放的刃边测量，也不宜与标准方法的结果直接比较。"
                + "亚像素采样够用时不会旋转，结果不受影响。</body></html>";
        Object[] options = {"仍要开启", "取消"};
        int r = JOptionPane.showOptionDialog(app, msg, "开启旋转计算？", JOptionPane.DEFAULT_OPTION,
                JOptionPane.WARNING_MESSAGE, null, options, options[1]);
        return r == 0;
    }

    static void addRow(JPanel card, GridBagConstraints c, int row, String label, JComponent comp, String unit) {
        addRowUnit(card, c, row, label, comp, unit == null ? null : Widgets.muted(unit));
    }

    /** label | component | unit (any component, e.g. a unit with a button after it) */
    static void addRowUnit(JPanel card, GridBagConstraints c, int row, String label, JComponent comp, JComponent unit) {
        c.gridx = 0; c.gridy = row; c.fill = GridBagConstraints.NONE; c.weightx = 0;
        JLabel l = new JLabel(label);
        l.setPreferredSize(new Dimension(72, l.getPreferredSize().height));
        card.add(l, c);
        c.gridx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        c.gridwidth = unit == null ? 2 : 1;
        card.add(comp, c);
        c.gridwidth = 1;
        if (unit != null) { c.gridx = 2; c.weightx = 0; c.fill = GridBagConstraints.NONE; card.add(unit, c); }
        c.weightx = 0; c.fill = GridBagConstraints.NONE;
    }

    private JComponent buildResultCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 10));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Widgets.title("测量结果"), BorderLayout.WEST);
        dirLabel = Widgets.muted("");
        head.add(dirLabel, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        resultCards = new CardLayout();
        resultBody = new JPanel(resultCards);
        resultBody.setOpaque(false);

        JLabel empty = Widgets.muted("<html><div style='line-height:1.5'>在左侧图像上拖动鼠标，框选一段<b>略微倾斜的刃边</b>（明暗分界线），结果会立即显示在这里。<br><br>选区要横跨刃边，两侧各留出一段平坦区域；沿刃边方向越长，噪声越小。</div></html>");
        JPanel emptyP = new JPanel(new BorderLayout());
        emptyP.setOpaque(false);
        emptyP.add(empty, BorderLayout.NORTH);
        resultBody.add(emptyP, "empty");

        JPanel res = new JPanel();
        res.setOpaque(false);
        res.setLayout(new BoxLayout(res, BoxLayout.Y_AXIS));
        JPanel tiles = new JPanel(new GridLayout(2, 2, 8, 8));
        tiles.setOpaque(false);
        t20 = new Widgets.MetricTile("MTF20", true);
        t10 = new Widgets.MetricTile("MTF10（极限分辨率）", false);
        tNyq = new Widgets.MetricTile("奈奎斯特处 MTF", false);
        tAngle = new Widgets.MetricTile("刃边倾角", false);
        tiles.add(t20); tiles.add(t10); tiles.add(tNyq); tiles.add(tAngle);
        tiles.setAlignmentX(0);
        res.add(tiles);
        res.add(Box.createVerticalStrut(10));
        JPanel det = new JPanel(new GridLayout(3, 2, 4, 4));
        det.setOpaque(false);
        dFwhm = new JLabel(); dCnr = new JLabel(); dRows = new JLabel();
        det.add(Widgets.muted("LSF 半高宽")); det.add(dFwhm);
        det.add(Widgets.muted("对比噪声比")); det.add(dCnr);
        det.add(Widgets.muted("参与计算")); det.add(dRows);
        det.setAlignmentX(0);
        res.add(det);
        res.add(Box.createVerticalStrut(10));
        warnBox = new JPanel();
        warnBox.setOpaque(false);
        warnBox.setLayout(new BoxLayout(warnBox, BoxLayout.Y_AXIS));
        warnBox.setAlignmentX(0);
        res.add(warnBox);
        resultBody.add(res, "result");

        errPanel = new JPanel(new BorderLayout());
        errPanel.setOpaque(false);
        resultBody.add(errPanel, "error");
        card.add(resultBody, BorderLayout.CENTER);
        return card;
    }

    private JComponent buildSavedCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 10));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Widgets.title("对比记录"), BorderLayout.WEST);
        savedCount = Widgets.muted("");
        head.add(savedCount, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);
        savedListPanel = new JPanel();
        savedListPanel.setOpaque(false);
        savedListPanel.setLayout(new BoxLayout(savedListPanel, BoxLayout.Y_AXIS));
        card.add(savedListPanel, BorderLayout.CENTER);
        saveBtn = Widgets.primary("加入对比", "plus");
        saveBtn.setToolTipText("<html>把当前选区的结果加入下面的对比列表，曲线会叠加显示（Ctrl+S）。<br>"
                + "对比列表随「项目 → 保存项目」一起保存（Ctrl+Shift+S），打开项目即可恢复；不保存项目时关闭软件后不保留</html>");
        saveBtn.addActionListener(e -> saveMeasurement());
        card.add(saveBtn, BorderLayout.SOUTH);
        return card;
    }

    // ------------------------------------------------------------------ mode hooks

    @Override void activate() {
        app.viewer.setTool(ImageViewer.TOOL_RECT);
        app.viewer.setRoi(roi);
    }

    @Override void deactivate() { roi = app.viewer.getRoi(); liveTimer.stop(); }

    @Override void imageChanged() {
        roi = null; current = null; currentError = null;
        refreshResults(); refreshChart();
    }

    @Override void frameChanged() { compute(); }

    @Override void pixelSizeChanged() { compute(); }

    @Override void roiChanged(Rectangle r, boolean finished) {
        roi = r;
        if (finished) { liveTimer.stop(); compute(); }
        else if (r != null && (long) r.width * r.height < 400000) liveTimer.restart();
    }

    @Override void importRect(Rectangle r) {
        roi = r;
        activate();
        compute();
    }

    @Override void save() { saveMeasurement(); }

    @Override void themeChanged() { refreshSaved(); refreshResults(); refreshChart(); }

    @Override void paintOverlay(Graphics2D g, ImageViewer v) {
        if (current == null || roi == null) return;
        Rectangle2D sr = new Rectangle2D(v.sx(roi.x), v.sy(roi.y), roi.width * v.getScale(), roi.height * v.getScale());
        g.clip(sr.shape());
        double x0, y0, x1, y1;
        if (!current.horizontalEdge) {
            y0 = 0; y1 = roi.height;
            x0 = current.lineA + current.lineB * y0; x1 = current.lineA + current.lineB * y1;
        } else {
            x0 = 0; x1 = roi.width;
            y0 = current.lineA + current.lineB * x0; y1 = current.lineA + current.lineB * x1;
        }
        Line2D l = new Line2D.Double(v.sx(roi.x + x0 + 0.5), v.sy(roi.y + y0 + 0.5), v.sx(roi.x + x1 + 0.5), v.sy(roi.y + y1 + 0.5));
        Theme.hq(g);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0, 0, 0, 90));
        g.draw(l);
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[]{6, 4}, 0));
        g.setColor(new Color(0xFFB020));
        g.draw(l);
    }

    /** tiny helper to avoid importing java.awt.geom.Rectangle2D everywhere */
    private static final class Rectangle2D {
        final double x, y, w, h;
        Rectangle2D(double x, double y, double w, double h) { this.x = x; this.y = y; this.w = w; this.h = h; }
        Shape shape() { return new java.awt.geom.Rectangle2D.Double(x, y, w, h); }
    }

    // ------------------------------------------------------------------ computation

    void compute() {
        if (app.restoring) return;           // a project is being opened: computed once at the end
        settings.pixelSizeMm = app.pixelMm();
        if (app.img == null || roi == null) {
            current = null; currentError = null;
            refreshResults(); refreshChart(); app.viewer.repaint();
            return;
        }
        try {
            double[] data = app.img.measurementRegion(roi);
            MTFResult r = SlantedEdgeMTF.analyze(data, roi.width, roi.height, settings, app.img.saturationLevel());
            String rotationSkipped = null;    // option on, but not used for this selection: why
            if (rotateBox != null && rotateBox.isSelected()) {
                if (app.nonSquare() && RotatedEdge.applies(r))
                    rotationSkipped = "已开启旋转计算，但这是非方形像素的图像：旋转会打乱横、纵两个方向的像素间距，所以没有旋转，下面是标准方法的结果。";
                else if (RotatedEdge.applies(r)) {
                    try {
                        r = RotatedEdge.analyze(app.img, roi, settings, app.img.saturationLevel(), r);
                    } catch (IllegalArgumentException ex) {   // e.g. the turned edge comes too close to the selection border
                        rotationSkipped = "已开启旋转计算，但旋转后的选区无法计算（" + ex.getMessage() + "），下面是标准方法的结果。";
                    }
                }
                else if (Math.abs(r.angleDeg) >= 10 && !r.veryFewPhases())
                    rotationSkipped = "已开启旋转计算，但没有旋转：倾角大本身不影响亚像素采样，旋转也改变不了测量方向，只会多一次插值。";
                else rotationSkipped = !r.veryFewPhases()
                        ? String.format(Locale.US, "已开启旋转计算，但这个选区的亚像素采样够用（刃边在选区内横移 %.1f 像素），标准方法更准，所以没有旋转。", r.edgeShiftPx)
                        : "已开启旋转计算，但这里亚像素采样不足是因为选区太短、不是角度问题，旋转帮不上忙：请沿刃边方向把选区拉长。";
            }
            if (rotationSkipped != null) {  // the option is already on: drop the hint to switch it on
                r.warnings.replaceAll(w -> w.replace(SlantedEdgeMTF.ROTATION_HINT, ""));
                r.infos.add(rotationSkipped);
            }
            checkClipping(data, r);
            // pixel pitch along the measured direction (differs from the width only for non-square pixels)
            r.pixelSizeMm = app.edgePixelMm(r.horizontalEdge, r.lineB);
            if (app.nonSquare() && r.hasPixelSize())
                r.infos.add(String.format(Locale.US, "非方形像素（宽 %s × 高 %s µm）：本次测%s，频率按这个方向的像素间距 %s µm 换算",
                        MainFrame.fmtUm(app.pixelMm()), MainFrame.fmtUm(app.pixelMm() * app.pixelAspect()),
                        r.horizontalEdge ? "垂直方向（水平刃边）" : "水平方向（竖直刃边）", MainFrame.fmtUm(r.pixelSizeMm)));
            String pw = app.pixelWarning();
            if (pw != null && r.hasPixelSize()) r.warnings.add(pw);
            String ca = app.img.colorAssumptionNote();
            if (ca != null) r.infos.add(ca);
            r.prov = app.provenance();
            current = r; currentError = null;
        } catch (IllegalArgumentException ex) {
            current = null; currentError = ex.getMessage();
        } catch (RuntimeException ex) {
            current = null; currentError = "计算出错：" + ex;
        }
        refreshResults();
        refreshChart();
        app.viewer.repaint();
    }

    private void checkClipping(double[] d, MTFResult r) {
        int bd = app.img.bitDepth();
        if (bd != 8 && bd != 16) return;
        double max = Double.NEGATIVE_INFINITY;
        for (double v : d) if (Double.isFinite(v)) max = Math.max(max, v);
        int n = 0;
        for (double v : d) if (v == max) n++;
        if (n > d.length * 0.02 && max < app.img.saturationLevel()) {
            for (String w : r.warnings) if (w.contains("饱和")) return;
            r.warnings.add(String.format(Locale.US, "有 %.1f%% 的像素恰好等于最大值 %.0f，亮侧可能被截断（饱和），会让 MTF 偏高", 100.0 * n / d.length, max));
        }
    }

    private void saveMeasurement() {
        if (!app.commitPendingEdits("加入对比")) return;    // the record keeps the pixel size shown in the field
        if (current == null) { app.setStatus("还没有可保存的结果：先在图像上框选刃边"); return; }
        measureCounter++;
        String dir = current.horizontalEdge ? "垂直向" : "水平向";
        String nm = "#" + measureCounter + " " + dir + (current.rotated() ? "（旋转）" : "") + " · " + MainFrame.shortName(app.img.name);
        Color col = Theme.SERIES[(saved.size() + 1) % Theme.SERIES.length];
        Measurement ms = new Measurement(nm, current, app.img.name, roi, settings, col);
        ms.source = app.img.source();                      // which file, as read: kept in a project and checked on opening
        ms.sourceFrame = app.img.isAverage() ? 0 : app.img.getFrame();
        ms.sourceColorMode = app.img.colorModeAuto ? -1 : app.img.colorMode;
        saved.add(ms);
        markRecordsChanged();
        refreshSaved();
        refreshChart();
        app.setStatus("已加入对比：" + nm + "。可以继续框选其他区域或打开其他样品的图像进行对比（要留下这些记录，请用「项目 → 保存项目」）");
    }

    /** curves for the line-pair mode's comparison chart */
    static final class Curve {
        final String name; final double[] freqCyc, mtf; final double pixelMm; final Color color; final boolean current;
        /** the measurement behind the curve and its image, for the caption of an exported chart */
        final MTFResult result; final String image;
        /** a record's image file with the state of its check ({@link #sourceText}); null for the current selection */
        String source;
        Curve(String name, MTFResult r, String image, double px, Color c, boolean cur) {
            this.name = name; this.result = r; this.image = image; freqCyc = r.freq; mtf = r.mtf; pixelMm = px; color = c; current = cur;
        }
    }

    List<Curve> curves() {
        List<Curve> l = new ArrayList<Curve>();
        for (Measurement m : saved) if (m.visible) {
            Curve c = new Curve("刃边 " + m.name, m.result, m.imageName, m.pixelMm, m.color, false);
            c.source = sourceText(m);
            l.add(c);
        }
        if (current != null) l.add(new Curve("刃边 MTF（当前选区）", current, app.imageName(), current.pixelSizeMm, new Color(0x7C8798), true));
        return l;
    }

    // ------------------------------------------------------------------ display

    /** pixel pitch used to show the current result in lp/mm (its own, along the measured direction) */
    private double px() { return current != null ? current.pixelSizeMm : settings.pixelSizeMm; }

    private String unitF() { return px() > 0 ? "lp/mm" : "cycles/pixel"; }

    private String fmtF(double cyc) {
        if (Double.isNaN(cyc)) return "—";
        if (px() > 0) {
            double v = cyc / px();
            return String.format(Locale.US, v >= 10 ? "%.1f" : "%.2f", v);
        }
        return String.format(Locale.US, "%.3f", cyc);
    }

    /** small line under MTF20 / MTF10: cycles/pixel, or a caution when a rotated result lands close to Nyquist */
    private String levelNote(MTFResult r, double f, String plain) {
        if (r.rotated() && !Double.isNaN(f)) {
            if (f >= 0.5) return "超过奈奎斯特，旋转后不可信";
            if (f >= 0.35) return "近奈奎斯特，旋转后可能不准";      // ≥ 0.7 × Nyquist: interpolation and aliasing dominate
        }
        return px() > 0 && !Double.isNaN(f) ? String.format(Locale.US, "%.3f cycles/pixel", f) : plain;
    }

    private void refreshResults() {
        warnBox.removeAll();
        if (current != null) {
            MTFResult r = current;
            dirLabel.setText(r.directionLabel());
            String u = unitF();
            t20.set(fmtF(r.mtf20), u, levelNote(r, r.mtf20, "对比度降到 20% 的频率"));
            t10.set(fmtF(r.mtf10), u, levelNote(r, r.mtf10, "对比度降到 10% 的频率"));
            tNyq.set(Double.isNaN(r.mtfAtNyquist) ? "—" : String.format(Locale.US, "%.3f", r.mtfAtNyquist), "",
                    r.rotated() ? "旋转计算时此值不可靠" : "奈奎斯特 " + fmtF(0.5) + " " + u);
            double ad = Math.abs(r.angleDeg);
            tAngle.set(String.format(Locale.US, "%.2f°", r.angleDeg), "",
                    r.rotated() ? String.format(Locale.US, "已旋转 %.1f° 后计算", Math.abs(r.rotatedDeg)) : ad >= 1.5 && ad <= 6 ? "角度合适" : "建议 2°~5°");
            String fw = Double.isNaN(r.lsfFwhmPx) ? "—" : String.format(Locale.US, "%.2f 像素", r.lsfFwhmPx);
            if (!Double.isNaN(r.lsfFwhmPx) && r.hasPixelSize()) fw += String.format(Locale.US, "（%.0f µm）", r.lsfFwhmPx * r.pixelSizeMm * 1000);
            if (!Double.isNaN(r.lsfFwhmPx) && r.rotated()) fw = String.format(Locale.US, "%.2f 像素（含插值展宽）", r.lsfFwhmPx);
            dFwhm.setText(fw);
            dCnr.setText(Double.isNaN(r.contrastToNoise) ? (r.noiseRms == 0 ? "无噪声" : "—") : String.format(Locale.US, "%.0f", r.contrastToNoise));
            dRows.setText(r.rowsUsed + " 行 × " + (r.horizontalEdge ? r.roiHeight : r.roiWidth) + " 列");
            for (String i : r.infos) warnBox.add(MainFrame.info(i));
            for (String w : r.warnings) warnBox.add(MainFrame.note(w, false));
            resultCards.show(resultBody, "result");
            saveBtn.setEnabled(true);
        } else if (currentError != null) {
            dirLabel.setText("");
            errPanel.removeAll();
            errPanel.add(MainFrame.note(currentError, true), BorderLayout.NORTH);
            resultCards.show(resultBody, "error");
            saveBtn.setEnabled(false);
        } else {
            dirLabel.setText("");
            resultCards.show(resultBody, "empty");
            saveBtn.setEnabled(false);
        }
        warnBox.revalidate();
        resultBody.revalidate();
        resultBody.repaint();
    }

    private void refreshSaved() {
        savedListPanel.removeAll();
        savedCount.setText(saved.isEmpty() ? "" : saved.size() + " 条");
        if (saved.isEmpty())
            savedListPanel.add(Widgets.muted("<html><div style='line-height:1.5'>保存多次测量后，曲线会叠加在 MTF 图上，方便比较不同样品、不同方向或不同成像条件。</div></html>"));
        for (final Measurement m : saved) savedListPanel.add(savedRow(m));
        savedListPanel.revalidate();
        savedListPanel.repaint();
    }

    private JComponent savedRow(final Measurement m) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setBorder(new EmptyBorder(3, 0, 3, 0));
        row.setAlignmentX(0);
        final JCheckBox vis = new JCheckBox();
        vis.setSelected(m.visible);
        vis.setFocusable(false);
        vis.setToolTipText("在图中显示 / 隐藏（线对卡的 CTF 图也会叠加显示）");
        vis.addActionListener(e -> { m.visible = vis.isSelected(); markRecordsChanged(); refreshChart(); app.lp.edgeCurvesChanged(); });
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        left.setOpaque(false);
        left.add(vis); left.add(dot(m.color));
        row.add(left, BorderLayout.WEST);
        JLabel name = new JLabel(m.name);
        name.setToolTipText("<html>" + esc(m.imageName) + (m.result.prov != null && m.result.prov.frame != null ? "（" + m.result.prov.frame + "）" : "")
                + "<br>来源文件：" + esc(sourceText(m))
                + "<br>选区 " + m.roi.width + "×" + m.roi.height + "，倾角 " + String.format(Locale.US, "%.2f°", m.result.angleDeg)
                + "<br>像素尺寸：" + (m.hasPixelSize() ? (m.result.prov != null ? m.result.prov.pixelText() : MainFrame.fmtUm(m.pixelMm) + " µm")
                                                     : "测量时未设置（图中按当前像素尺寸换算）")
                + "<br>状态：" + Exporter.edgeStatus(m.result)
                + (m.result.warnings.isEmpty() ? "" : "（" + m.result.warnings.size() + " 条警告）") + "<br>双击重命名</html>");
        name.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    String s = (String) JOptionPane.showInputDialog(app, "新名称：", "重命名", JOptionPane.PLAIN_MESSAGE, null, null, m.name);
                    if (s != null && !s.trim().isEmpty()) { m.name = s.trim(); markRecordsChanged(); refreshSaved(); refreshChart(); app.lp.edgeCurvesChanged(); }
                }
            }
        });
        row.add(name, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        // its image file is missing or not the same as when the project was saved: the record cannot be checked against it
        if (m.source != null && m.source.problem()) {
            JLabel gone = new JLabel(Icons.get("image", 14, Theme.warnFg()));
            gone.setToolTipText("<html><div style='width:360px'><b>来源图像" + esc(m.source.stateText()) + "</b><br>" + esc(sourceText(m))
                    + "<br>记录里的曲线和结果照常可以查看、导出，但无法再用原图核对或重新计算。</div></html>");
            right.add(gone);
        }
        // the record's status stays visible after the measurement: unconfirmed pixel size, poor sampling, rotation …
        if (Exporter.edgeCaution(m.result)) {
            JLabel warn = new JLabel(Icons.get("warn", 14, Theme.warnFg()));
            StringBuilder tip = new StringBuilder("<html><div style='width:360px'><b>").append(esc(Exporter.edgeStatus(m.result))).append("</b>");
            for (String w : m.result.warnings) tip.append("<br>• ").append(esc(w));
            warn.setToolTipText(tip.append("</div></html>").toString());
            right.add(warn);
        }
        // its own pixel size from the time of the measurement; without one it stays in cycles/pixel
        String v = Double.isNaN(m.result.mtf20) ? "—" : m.hasPixelSize() ? String.format(Locale.US, "%.2f lp/mm", m.result.mtf20 / m.pixelMm) : String.format(Locale.US, "%.3f c/p", m.result.mtf20);
        JLabel val = Widgets.muted(v);
        val.setToolTipText("MTF20");
        right.add(val);
        JButton del = Widgets.toolButton("close", "删除这条记录", 24);
        del.setMargin(new Insets(2, 2, 2, 2));
        del.addActionListener(e -> { saved.remove(m); markRecordsChanged(); refreshSaved(); refreshChart(); app.lp.edgeCurvesChanged(); });
        right.add(del);
        row.add(right, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    /** "D:\data\edge.tif（已核对，与保存项目时相同）"; a record of an older project has only its image's name */
    static String sourceText(Measurement m) {
        return m.source == null ? "旧版本保存的记录没有记录文件（只有名称 " + m.imageName + "）" : m.source.describe();
    }

    static JComponent dot(final Color c) {
        JComponent d = new JComponent() {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create(); Theme.hq(g);
                g.setColor(c); g.fillOval(0, (getHeight() - 11) / 2, 11, 11); g.dispose();
            }
        };
        d.setPreferredSize(new Dimension(12, 12));
        return d;
    }

    private void refreshChart() {
        chart.clear();
        boolean lp = settings.pixelSizeMm > 0;
        double px = settings.pixelSizeMm;
        if (tabMtf.isSelected()) {
            double mult = new double[]{1, 1.5, 2}[xRangeBox.getSelectedIndex()];
            double nyq = 0.5;
            double xMaxCyc = Math.min(1.0, nyq * mult);
            // the current result's own pitch (along its direction) places the Nyquist marker
            double conv = lp ? 1 / (current != null && current.hasPixelSize() ? current.pixelSizeMm : px) : 1;
            chart.setLabels(lp ? "空间频率 (lp/mm)" : "空间频率 (cycles/pixel)", "MTF");
            chart.setFormats(lp ? "%.2f" : "%.3f", "%.3f");
            double ymax = 1.05;
            for (Measurement m : saved) {
                if (!m.visible) continue;
                double mp = m.hasPixelSize() ? m.pixelMm : px;
                double[] x = new double[m.result.freq.length];
                for (int i = 0; i < x.length; i++) x[i] = lp ? m.result.freq[i] / mp : m.result.freq[i];
                chart.addSeries(new ChartPanel.Series(seriesName(m, lp), x, m.result.mtf, m.color, 1.8f, false));
                ymax = Math.max(ymax, maxIn(m.result.freq, m.result.mtf, xMaxCyc) * 1.05);
            }
            if (current != null) {
                double[] x = new double[current.freq.length];
                for (int i = 0; i < x.length; i++) x[i] = current.freq[i] * conv;
                chart.addSeries(new ChartPanel.Series(current.rotated() ? "当前选区（旋转计算）" : "当前选区", x, current.mtf, Theme.accent(), 2.6f, false));
                ymax = Math.max(ymax, maxIn(current.freq, current.mtf, xMaxCyc) * 1.05);
            }
            chart.addHRef(0.2);
            chart.addHRef(0.1);
            chart.addMarker(new ChartPanel.Marker(nyq * conv, "奈奎斯特 " + String.format(Locale.US, "%.2f", nyq * conv)));
            chart.setRange(0, xMaxCyc * conv, 0, Math.min(ymax, 2.0));
            chart.setEmptyText(app.img == null ? "打开图像并框选刃边后，这里显示 MTF 曲线" : "在图像上框选刃边区域");
        } else if (tabLsf.isSelected()) {
            chart.setLabels(lp ? "距刃边距离 (mm)" : "距刃边距离 (pixel)", "LSF（归一化）");
            chart.setFormats(lp ? "%.4f" : "%.2f", "%.3f");
            double half = 6;
            for (Measurement m : saved) {
                if (!m.visible) continue;
                double mp = m.hasPixelSize() ? m.pixelMm : px;
                chart.addSeries(new ChartPanel.Series(seriesName(m, lp), scale(m.result.lsfX, lp ? mp : 1), m.result.lsf, m.color, 1.8f, false));
                if (!Double.isNaN(m.result.lsfFwhmPx)) half = Math.max(half, m.result.lsfFwhmPx * 3);
            }
            if (current != null) {
                chart.addSeries(new ChartPanel.Series(current.rotated() ? "当前选区（旋转后，含插值模糊）" : "当前选区", scale(current.lsfX, lp ? current.pixelSizeMm : 1), current.lsf, Theme.accent(), 2.4f, false));
                if (!Double.isNaN(current.lsfFwhmPx)) half = Math.max(half, current.lsfFwhmPx * 3);
            }
            double h = lp ? half * px : half;
            double[] yr = chart.autoY(-h, h);
            chart.setRange(-h, h, Math.min(-0.05, yr[0]), Math.max(1.05, yr[1]));
            chart.setEmptyText("框选刃边后显示线扩展函数");
        } else {
            chart.setLabels(lp ? "距刃边距离 (mm)" : "距刃边距离 (pixel)", "像素值");
            chart.setFormats(lp ? "%.4f" : "%.2f", "%.1f");
            if (current != null) {
                double[] x = new double[current.esfX.length];
                for (int i = 0; i < x.length; i++) x[i] = current.lsfX[i] * (lp ? current.pixelSizeMm : 1);
                chart.addSeries(new ChartPanel.Series(current.rotated() ? "当前选区（旋转后，含插值模糊）" : "当前选区", x, current.esf, Theme.accent(), 2.2f, false));
                double[] yr = chart.autoY(x[0], x[x.length - 1]);
                chart.setRange(x[0], x[x.length - 1], yr[0], yr[1]);
            } else chart.setRange(-10, 10, 0, 1);
            chart.setEmptyText("框选刃边后显示过采样边缘扩展函数");
        }
        chart.repaint();
        if (app.lp != null) app.lp.edgeCurvesChanged();
    }

    /** a saved curve without its own pixel size is drawn with the current one: say so in the legend */
    private static String seriesName(Measurement m, boolean lp) {
        return lp && !m.hasPixelSize() ? m.name + "（按当前像素尺寸换算）" : m.name;
    }

    private static double[] scale(double[] a, double s) {
        double[] r = new double[a.length];
        for (int i = 0; i < a.length; i++) r[i] = a[i] * s;
        return r;
    }

    private static double maxIn(double[] f, double[] m, double fmax) {
        double mx = 0;
        for (int i = 0; i < f.length; i++) if (f[i] <= fmax) mx = Math.max(mx, m[i]);
        return mx;
    }

    // ------------------------------------------------------------------ export

    @Override void fillExportMenu(JPopupMenu m) {
        JMenuItem a = new JMenuItem("当前 MTF 数据（CSV）");
        a.addActionListener(e -> exportCsv(0));
        JMenuItem b = new JMenuItem("当前 ESF / LSF 数据（CSV）");
        b.addActionListener(e -> exportCsv(1));
        JMenuItem c = new JMenuItem("全部对比曲线（CSV）");
        c.addActionListener(e -> exportCsv(2));
        JMenuItem d = new JMenuItem("当前图表（PNG 图片）");
        d.addActionListener(e -> exportPng());
        JMenuItem s = new JMenuItem("复制结果摘要");
        s.addActionListener(e -> copySummary());
        a.setEnabled(current != null); b.setEnabled(current != null); c.setEnabled(!saved.isEmpty()); s.setEnabled(current != null);
        m.add(a); m.add(b); m.add(c); m.addSeparator(); m.add(d); m.add(s);
        JMenuItem repeats = new JMenuItem("按样品和方向汇总重复测量…");
        repeats.setEnabled(!saved.isEmpty());
        repeats.addActionListener(e -> { if (app.commitPendingEdits("重复测量汇总")) showRepeats(); });
        m.add(repeats);
    }

    private void showRepeats() {
        javax.swing.table.DefaultTableModel totals = repeatModel(Repeatability.SUMMARY), frames=repeatModel(Repeatability.PER_FRAME),
                between=repeatModel(Repeatability.SUMMARY);
        Runnable refresh = () -> {
            Repeatability.Tables t=Repeatability.tables(saved);
            repeatRows(totals,t.rois); repeatRows(frames,t.frames); repeatRows(between,t.betweenFrames);
        };
        refresh.run();
        javax.swing.table.AbstractTableModel details = new javax.swing.table.AbstractTableModel() {
            public int getRowCount() { return saved.size(); }
            public int getColumnCount() { return Repeatability.DETAIL.length; }
            public String getColumnName(int c) { return Repeatability.DETAIL[c]; }
            public Object getValueAt(int r,int c) {
                Measurement m = saved.get(r);
                return Repeatability.detail(m,Exporter.edgeStatus(m.result))[c];
            }
            public boolean isCellEditable(int r,int c) { return c == 0; }
            public void setValueAt(Object v,int r,int c) {
                Measurement m = saved.get(r);
                String label = v == null ? "" : v.toString().trim();
                if (!label.equals(m.sampleName())) { m.sample = label; markRecordsChanged(); refresh.run(); }
                fireTableRowsUpdated(r,r);
            }
        };
        JTable detail = new JTable(details);
        detail.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        JTable summary = new JTable(totals);
        detail.getColumnModel().getColumn(0).setPreferredWidth(235);
        summary.getColumnModel().getColumn(0).setPreferredWidth(235);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("逐条 ROI · 双击首列修改样品 / 条件", new JScrollPane(detail));
        tabs.addTab("逐 ROI 汇总",new JScrollPane(summary));
        tabs.addTab("每个来源及帧",new JScrollPane(new JTable(frames)));
        tabs.addTab("来源及帧间汇总",new JScrollPane(new JTable(between)));
        tabs.setPreferredSize(new Dimension(900,320));
        int choice = JOptionPane.showOptionDialog(app,tabs,"刃边重复测量",JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,null,new String[]{"导出 CSV…","关闭"},"关闭");
        if (detail.isEditing()) detail.getCellEditor().stopCellEditing();
        if (choice != 0) return;
        File f = app.chooseSave("导出重复测量","重复测量.csv",".csv");
        if (f != null) try { Exporter.repeatCsv(f,saved); app.setStatus("已导出 " + f.getAbsolutePath()); }
        catch (java.io.IOException ex) { JOptionPane.showMessageDialog(app,ex.getMessage(),"导出失败",JOptionPane.ERROR_MESSAGE); }
    }

    private static javax.swing.table.DefaultTableModel repeatModel(String[] headings) {
        return new javax.swing.table.DefaultTableModel(headings,0) {
            public boolean isCellEditable(int r,int c) { return false; }
        };
    }

    private static void repeatRows(javax.swing.table.DefaultTableModel model,List<String[]> rows) {
        model.setRowCount(0);
        for (String[] row:rows) model.addRow(row);
    }

    private void exportCsv(int kind) {
        if (!app.commitPendingEdits("导出")) return;
        try {
            if (kind == 2) {
                if (saved.isEmpty()) return;
                File f = app.chooseSave("导出对比曲线", "MTF对比.csv", ".csv");
                if (f == null) return;
                Exporter.compareCsv(f, new ArrayList<Measurement>(saved));
                app.setStatus("已导出 " + f.getAbsolutePath());
                return;
            }
            if (current == null) return;
            File f = app.chooseSave(kind == 0 ? "导出 MTF 数据" : "导出 ESF / LSF 数据", app.baseName() + (kind == 0 ? "_MTF.csv" : "_ESF_LSF.csv"), ".csv");
            if (f == null) return;
            if (kind == 0) Exporter.mtfCsv(f, current, settings, app.imageName(), roi);
            else Exporter.esfLsfCsv(f, current, settings, app.imageName(), roi);
            app.setStatus("已导出 " + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(app, "导出失败：" + ex.getMessage(), "导出失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exportPng() {
        if (!app.commitPendingEdits("导出图表")) return;
        if (chart.isEmpty()) { app.setStatus("图表为空，没有可导出的内容"); return; }
        String tab = tabMtf.isSelected() ? "MTF" : tabLsf.isSelected() ? "LSF" : "ESF";
        File f = app.chooseSave("导出图表", app.baseName() + "_" + tab + ".png", ".png");
        if (f == null) return;
        try {
            ImageIO.write(chart.toImage(900, 560, 2.0, chartCaption()), "png", f);
            app.setStatus("已导出 " + f.getAbsolutePath() + "（浅色背景，图下逐条写明每条曲线的图像、像素尺寸、状态和警告）");
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(app, "导出失败：" + ex.getMessage(), "导出失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * the lines under the exported chart: for the current result alone as before; with saved curves on the chart, one
     * block per curve (legend name, image, pixel size and its origin, status, every warning) — 1.4 described only the
     * current one, so a saved measurement lost its "pixel size not confirmed" in the picture
     */
    List<String> chartCaption() {
        boolean esf = tabEsf.isSelected();
        boolean lp = settings.pixelSizeMm > 0;
        List<Measurement> vis = new ArrayList<Measurement>();
        if (!esf) for (Measurement m : saved) if (m.visible) vis.add(m);
        if (vis.isEmpty() && current != null) return Exporter.caption(current, app.imageName());
        String tab = tabMtf.isSelected() ? "MTF" : tabLsf.isSelected() ? "LSF" : "ESF";
        List<String> cap = new ArrayList<String>();
        int n = vis.size() + (current != null ? 1 : 0);
        cap.add(MainFrame.APP + " " + MainFrame.VERSION + " · 刃边法 " + tab + " 对比（" + n + " 条曲线，【】里是图例名称）");
        for (Measurement m : vis) cap.addAll(Exporter.curveCaption(seriesName(m, lp), m.result, m.imageName, lp && !m.hasPixelSize(), sourceText(m)));
        if (current != null) cap.addAll(Exporter.curveCaption(currentLegend(), current, app.imageName(), false));
        return cap;
    }

    /** legend name of the current result on the chart tab shown */
    private String currentLegend() {
        if (current == null) return "";
        if (tabMtf.isSelected()) return current.rotated() ? "当前选区（旋转计算）" : "当前选区";
        return current.rotated() ? "当前选区（旋转后，含插值模糊）" : "当前选区";
    }

    @Override void copySummary() {
        if (!app.commitPendingEdits("复制结果摘要")) return;
        if (current == null) { app.setStatus("还没有结果可以复制"); return; }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(Exporter.summary(current, app.imageName())), null);
        app.setStatus("结果摘要已复制到剪贴板");
    }

    // ------------------------------------------------------------------ project

    /** everything of this mode a project keeps: selection, parameters, the current result's key figures, the comparison records */
    java.util.Map<String, Object> captureState() { return captureState(false); }

    /**
     * @param light for finding unsaved changes: without what needs no saving (chart tab and range, the computed
     *              result), the comparison records by id, name, visibility and colour instead of their curves
     */
    java.util.Map<String, Object> captureState(boolean light) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        Rectangle r = app.activeMode() == this && !app.calibrating() ? app.viewer.getRoi() : roi;
        m.put("roi", resstudio.io.ProjectIO.rect(r));
        m.put("oversample", settings.oversample);
        m.put("hamming", settings.hammingWindow);
        m.put("derivative", settings.derivativeCorrection);
        m.put("rotate", rotateBox.isSelected());
        if (light) {
            List<Object> l = new ArrayList<Object>();
            for (Measurement s : saved) l.add(java.util.Arrays.asList(s.serial, s.name, s.sample, s.visible, s.color.getRGB()));
            m.put("saved", l);
            return m;
        }
        m.put("xrange", xRangeBox.getSelectedIndex());
        m.put("tab", tabMtf.isSelected() ? 0 : tabLsf.isSelected() ? 1 : 2);
        m.put("counter", measureCounter);
        if (current != null) {
            java.util.Map<String, Object> c = new java.util.LinkedHashMap<String, Object>();
            c.put("mtf20", current.mtf20);
            c.put("mtf10", current.mtf10);
            c.put("angleDeg", current.angleDeg);
            c.put("pixelSizeMm", current.pixelSizeMm);
            c.put("status", Exporter.edgeStatus(current));
            m.put("current", c);
        }
        List<Object> l = new ArrayList<Object>();
        for (Measurement s : saved) l.add(resstudio.io.ProjectIO.measurement(s));
        m.put("saved", l);
        return m;
    }

    /**
     * takes over a project's state (the image is already open when withImage). Nothing is computed here; the main
     * window calls {@link #compute()} once everything is in place.
     * @return how many comparison records could not be read
     */
    int restoreState(java.util.Map<String, Object> m, boolean withImage) {
        if (m == null) return 0;
        int os = resstudio.io.Json.integer(m, "oversample", settings.oversample);
        settings.oversample = os == 8 || os == 2 ? os : 4;
        settings.hammingWindow = resstudio.io.Json.bool(m, "hamming", settings.hammingWindow);
        settings.derivativeCorrection = resstudio.io.Json.bool(m, "derivative", settings.derivativeCorrection);
        app.prefs.putInt("oversample", settings.oversample);
        app.prefs.putBoolean("hamming", settings.hammingWindow);
        app.prefs.putBoolean("deriv", settings.derivativeCorrection);
        oversampleBox.setSelectedIndex(settings.oversample == 8 ? 1 : settings.oversample == 2 ? 2 : 0);
        hammingBox.setSelected(settings.hammingWindow);
        derivBox.setSelected(settings.derivativeCorrection);
        rotateBox.setSelected(resstudio.io.Json.bool(m, "rotate", false));   // the user switched it on when the project was saved
        int xr = resstudio.io.Json.integer(m, "xrange", xRangeBox.getSelectedIndex());
        if (xr >= 0 && xr < xRangeBox.getItemCount()) xRangeBox.setSelectedIndex(xr);
        int tab = resstudio.io.Json.integer(m, "tab", 0);
        (tab == 1 ? tabLsf : tab == 2 ? tabEsf : tabMtf).setSelected(true);
        xRangeBox.setVisible(tabMtf.isSelected());
        measureCounter = 0;
        int bad = restoreRecords(m);
        roi = withImage ? resstudio.io.ProjectIO.rect(m, "roi") : null;
        current = null; currentError = null;
        if (app.activeMode() == this) app.viewer.setRoi(roi);
        refreshSaved();
        refreshResults();
        refreshChart();
        return bad;
    }

    /** replaces only the comparison records with a project's (its image could not be opened); returns how many could not be read */
    int restoreRecords(java.util.Map<String, Object> m) {
        if (m == null) return 0;
        saved.clear();
        restoredFrom.clear();
        int bad = 0;
        List<Object> l = resstudio.io.Json.list(m, "saved");
        if (l != null) for (int i = 0; i < l.size(); i++) {
            try {
                saved.add(resstudio.io.ProjectIO.measurement(resstudio.io.Json.obj(l.get(i)), Theme.SERIES[(saved.size() + 1) % Theme.SERIES.length]));
                restoredFrom.add(i);
            } catch (Exception ex) { bad++; }
        }
        measureCounter = Math.max(measureCounter, Math.max(resstudio.io.Json.integer(m, "counter", 0), saved.size()));
        recordsChanged = false;
        recordsVersion++;
        refreshSaved();
        refreshChart();
        return bad;
    }

    /** "" when the result computed again matches the one saved in the project, otherwise what differs */
    String compareWithSaved(java.util.Map<String, Object> m) {
        java.util.Map<String, Object> c = resstudio.io.Json.obj(m, "current");
        if (c == null) return "";                        // nothing was measured when the project was saved
        if (current == null) return "刃边：保存时有结果，现在没有算出结果" + (currentError != null ? "（" + currentError + "）" : "");
        StringBuilder sb = new StringBuilder();
        double p = current.pixelSizeMm;
        String[] keys = {"mtf20", "mtf10"};
        String[] names = {"MTF20", "MTF10"};
        double[] now = {current.mtf20, current.mtf10};
        for (int i = 0; i < 2; i++) {
            double was = resstudio.io.Json.num(c, keys[i]);
            if (Double.isNaN(was) && Double.isNaN(now[i])) continue;
            if (Double.isNaN(was) || Double.isNaN(now[i]) || Math.abs(now[i] - was) > 1e-6 * Math.max(1, Math.abs(was)))
                sb.append(sb.length() > 0 ? "，" : "刃边 ").append(names[i]).append(' ')
                  .append(fmtLevel(was, resstudio.io.Json.num(c, "pixelSizeMm", 0))).append(" → ").append(fmtLevel(now[i], p));
        }
        double wp = resstudio.io.Json.num(c, "pixelSizeMm", 0);
        if (Math.abs(wp - p) > 1e-9) sb.append(sb.length() > 0 ? "，" : "刃边 ").append("像素间距 ").append(MainFrame.fmtUm(wp)).append(" → ").append(MainFrame.fmtUm(p)).append(" µm");
        return sb.toString();
    }

    private static String fmtLevel(double cyc, double px) {
        if (Double.isNaN(cyc)) return "—";
        return px > 0 ? String.format(Locale.US, "%.3f lp/mm", cyc / px) : String.format(Locale.US, "%.4f c/p", cyc);
    }

    int savedCount() { return saved.size(); }

    /** the comparison records now, in their order (a copy) */
    List<Measurement> records() { return new ArrayList<Measurement>(saved); }

    /** for each record restored from a project: its place in the project's list (records that could not be read are left out) */
    private final List<Integer> restoredFrom = new ArrayList<Integer>();

    /**
     * the record's image file is the project's own image (as the project keeps it: the same checksum; without one the
     * same path; an image without a file: the same name)
     */
    static boolean projectImage(resstudio.core.ImageSource s, java.util.Map<String, Object> im) {
        if (im == null || s == null) return false;
        String sha = resstudio.io.Json.str(im, "sha256"), path = resstudio.io.Json.str(im, "path"), name = resstudio.io.Json.str(im, "name");
        if (!s.hasFile()) return path == null && name != null && name.equals(s.name);
        if (sha != null) return sha.equals(s.sha256());
        return path != null && path.equals(s.path);
    }

    /**
     * the check of each record's image file, made when the project was opened ({@link resstudio.io.ProjectIO#checkSources},
     * in the project's order)
     */
    void applySourceChecks(List<Object[]> checks) {
        if (checks == null) return;
        for (int k = 0; k < saved.size() && k < restoredFrom.size(); k++) {
            int i = restoredFrom.get(k);
            Measurement ms = saved.get(k);
            if (ms.source == null || i >= checks.size() || checks.get(i) == null) continue;
            Object[] c = checks.get(i);
            ms.source.setCheck((Integer) c[0], (String) c[1]);
            ms.source.setExpectedAt((String) c[2]);
        }
        refreshSaved();
    }

    /**
     * the image files of the records just restored, for the report: those other than the project's own image (found
     * at imagePath) by name and state — "edge_nocal.tif 一致；detector.raw 找不到" — and how many records of an older
     * project say nothing about their file; null when there is nothing to tell
     */
    String sourceSummary(java.util.Map<String, Object> imageRef) {
        java.util.LinkedHashMap<String, String> files = new java.util.LinkedHashMap<String, String>();
        int old = 0;
        for (Measurement ms : saved) {
            resstudio.core.ImageSource s = ms.source;
            if (s == null) { old++; continue; }
            if (projectImage(s, imageRef)) continue;   // the report already says what became of the project's image
            String st;
            switch (s.state()) {
                case resstudio.core.ImageSource.SAME: st = "一致"; break;
                case resstudio.core.ImageSource.CHANGED: st = "已改变"; break;
                case resstudio.core.ImageSource.MISSING: st = "找不到"; break;
                case resstudio.core.ImageSource.UNVERIFIABLE: st = "无法核对（项目里没有校验值）"; break;
                case resstudio.core.ImageSource.NO_FILE: st = "来自 ImageJ，没有文件"; break;
                default: st = "未核对";
            }
            files.put(s.name + "|" + s.path, s.name + " " + st);
        }
        List<String> l = new ArrayList<String>();
        if (!files.isEmpty()) {
            List<String> f = new ArrayList<String>(files.values());
            l.add("对比记录用到的其他图像：" + String.join("；", f.subList(0, Math.min(6, f.size()))) + (f.size() > 6 ? "；等 " + f.size() + " 张" : ""));
        }
        if (old > 0) l.add(old + " 条对比记录是旧版本保存的，没有记录来源图像文件（只有名称），无法核对");
        return l.isEmpty() ? null : String.join("。", l);
    }

    /** the comparison records changed since the project was last saved or opened (asked about when the window closes) */
    boolean recordsChanged;
    /**
     * counts every change of the comparison records (also replacing them from a project): a project save marks the
     * records as saved only when none happened while it was being written
     */
    int recordsVersion;

    void markRecordsChanged() { recordsChanged = true; recordsVersion++; }

    // used by tests / automation
    void selectRoi(Rectangle r) { roi = r; app.viewer.setRoi(r); compute(); }
    void selectTab(int i) { (i == 0 ? tabMtf : i == 1 ? tabLsf : tabEsf).setSelected(true); xRangeBox.setVisible(i == 0); refreshChart(); }
    void saveCurrent(String name) { saveMeasurement(); if (name != null && !saved.isEmpty()) { saved.get(saved.size() - 1).name = name; refreshSaved(); refreshChart(); } }
    MTFResult currentResult() { return current; }

    JCheckBox rotateBoxForTest() { return rotateBox; }
    void setOversampleForTest(int index) { oversampleBox.setSelectedIndex(index); }
    void setHammingForTest(boolean on) { hammingBox.setSelected(on); settings.hammingWindow = on; compute(); }
    MTFSettings settingsForTest() { return settings.copy(); }
    Rectangle roiForTest() { return roi; }
    List<Measurement> savedForTest() { return saved; }
    JButton saveButtonForTest() { return saveBtn; }
    /** what a record's delete button does */
    void deleteRecordForTest(int i) { saved.remove(i); markRecordsChanged(); refreshSaved(); refreshChart(); app.lp.edgeCurvesChanged(); }
    /** what a record's visibility box does */
    void setRecordVisibleForTest(int i, boolean v) { saved.get(i).visible = v; markRecordsChanged(); refreshChart(); app.lp.edgeCurvesChanged(); }
}
