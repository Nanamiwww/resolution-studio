package resstudio.ui;

import resstudio.core.*;
import resstudio.io.Exporter;

import resstudio.io.ExportFiles;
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
    private JButton manageBtn;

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
    String viewerHint() { return "拖动框选 · 方向键微调 · 滚轮缩放 · F 放大选区"; }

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
        JPanel head = new Widgets.ToolRow();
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
        xRangeBox = new JComboBox<String>(new String[]{"奈奎斯特频率", "1.5 × 奈奎斯特频率", "2 × 奈奎斯特频率"});
        xRangeBox.setToolTipText("横轴上限。超过奈奎斯特频率的部分需谨慎解读。");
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

        oversampleBox = new JComboBox<String>(new String[]{"4 倍（默认）", "8 倍", "2 倍"});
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
        hammingBox.setToolTipText("减小 LSF 两端对频谱的影响");
        hammingBox.addActionListener(e -> { settings.hammingWindow = hammingBox.isSelected(); app.prefs.putBoolean("hamming", settings.hammingWindow); compute(); });
        derivBox = new JCheckBox("导数校正", settings.derivativeCorrection);
        derivBox.setToolTipText("补偿离散求导引起的高频衰减");
        derivBox.addActionListener(e -> { settings.derivativeCorrection = derivBox.isSelected(); app.prefs.putBoolean("deriv", settings.derivativeCorrection); compute(); });
        hammingBox.setFocusable(false); derivBox.setFocusable(false);
        checks.add(hammingBox);
        checks.add(Box.createHorizontalStrut(14));
        checks.add(derivBox);
        addRow(card, c, 3, "处理", checks, null);

        // experimental: off at every start, and switching it on needs a confirmation
        rotateBox = new JCheckBox("采样不足时启用（实验）", false);
        rotateBox.setOpaque(false);
        rotateBox.setFocusable(false);
        rotateBox.setToolTipText("<html>仅在刃边接近平行于像素行列或采样相位集中时尝试旋转。<br>"
                + "旋转至约 4° 后补偿插值模糊。缺失的采样信息无法恢复，结果仅供参考。</html>");
        rotateBox.addActionListener(e -> {
            if (rotateBox.isSelected() && !confirmRotation()) rotateBox.setSelected(false);
            compute();
        });
        addRow(card, c, 4, "旋转计算", rotateBox, null);
        return card;
    }

    /** warns before the experimental rotation is switched on; true = the user still wants it */
    private boolean confirmRotation() {
        String msg = "<html><body style='width:350px'><b>旋转结果仅供参考。</b><br><br>"
                + "采样严重不足或相位聚集时，选区将旋转至约 4° 后计算。"
                + "插值补偿无法恢复缺失信息或消除混叠。<br><br>"
                + "频率达到奈奎斯特频率的 70% 后误差可能较大，超出奈奎斯特频率的结果不可靠。"
                + "优先重新拍摄倾斜 2°～5° 的刃边。</body></html>";
        Object[] options = {"启用旋转计算", "取消"};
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
        resultBody = new Widgets.ResultBody(resultCards);
        resultBody.setOpaque(false);

        JLabel empty = Widgets.muted("横跨刃边框选，两侧保留平坦区。建议倾角 2°～5°。");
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
        t10 = new Widgets.MetricTile("MTF10", false);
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
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        actions.add(savedCount);
        manageBtn = new JButton("管理");
        manageBtn.setToolTipText("查找、修改分组与批量命名（Ctrl+Shift+R）");
        manageBtn.addActionListener(e -> manage(null));
        actions.add(manageBtn);
        head.add(actions, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);
        savedListPanel = new JPanel();
        savedListPanel.setOpaque(false);
        savedListPanel.setLayout(new BoxLayout(savedListPanel, BoxLayout.Y_AXIS));
        card.add(savedListPanel, BorderLayout.CENTER);
        saveBtn = Widgets.primary("加入对比", "plus");
        saveBtn.setToolTipText("<html>加入对比并叠加曲线（Ctrl+S）。<br>"
                + "如需保留记录，关闭前请保存项目（Ctrl+Shift+S）。</html>");
        saveBtn.addActionListener(e -> saveMeasurement());
        card.add(saveBtn, BorderLayout.SOUTH);
        return card;
    }

    // ------------------------------------------------------------------ mode hooks

    @Override void activate() {
        app.viewer.setTool(ImageViewer.TOOL_RECT);
        app.viewer.setRoi(roi);
        roi = app.viewer.getRoi();
    }

    @Override void deactivate() { roi = app.viewer.getRoi(); liveTimer.stop(); }

    @Override Runnable selectionSnapshot() {
        final Rectangle box = roi == null ? null : new Rectangle(roi);
        return () -> {
            liveTimer.stop();
            roi = box == null ? null : new Rectangle(box);
            app.viewer.setRoi(roi);
            roi = app.viewer.getRoi();
            compute();
        };
    }

    @Override void imageChanged() {
        liveTimer.stop();
        selections.clear();
        roi = null; current = null; currentError = null;
        refreshResults(); refreshChart();
    }

    @Override void frameChanged() { selections.clear(); compute(); }

    @Override void pixelSizeChanged() { compute(); }

    @Override void roiChanged(Rectangle r, boolean finished) {
        roi = r;
        if (finished) { liveTimer.stop(); compute(); }
        else if (r != null && (long) r.width * r.height < 400000 && Math.max(r.width,r.height)<1300) liveTimer.restart();
        else liveTimer.stop();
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
            final resstudio.io.LoadedImage source=app.img;
            final Rectangle box=new Rectangle(roi);
            final MTFSettings options=settings.copy();
            final boolean rotate=rotateBox!=null && rotateBox.isSelected();
            final double aspect=app.pixelAspect();
            current=null;currentError=null;
            boolean heavy=(long)box.width*box.height>=400000 || Math.max(box.width,box.height)>=1300;
            MTFResult r=WorkDialog.large(app,"刃边分析",heavy,
                    progress -> resstudio.io.Analysis.edge(source,box,options,rotate,aspect,progress));
            if(source!=app.img || !box.equals(roi))return;
            // pixel pitch along the measured direction (differs from the width only for non-square pixels)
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
        } catch (java.util.concurrent.CancellationException ex) {
            current = null; currentError = "已取消计算，请重新选择刃边";
        } catch (IllegalArgumentException ex) {
            current = null; currentError = ex.getMessage();
        } catch (RuntimeException ex) {
            current = null; currentError = "刃边计算失败，请检查选区和图像数据";
        }
        refreshResults();
        refreshChart();
        app.viewer.repaint();
    }

    String nextName(Naming rules, long now) {
        String proposed = app.context(rules, false, now).record(rules.recordPattern, (long) measureCounter + 1, null);
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Measurement m : saved) used.add(Naming.key(m.name));
        return Naming.unique(proposed, used);
    }

    String commonProject() {
        String common = saved.isEmpty() ? "" : saved.get(0).project;
        for (Measurement m : saved) if (!m.project.equals(common)) return "";
        return common;
    }

    void manage(Measurement focus) {
        if (saved.isEmpty()) { app.setStatus("暂无对比记录"); return; }
        if (!app.commitPendingEdits("管理记录")) return;
        RecordsDialog dialog = new RecordsDialog(app, saved, focus);
        dialog.setVisible(true);
        if (dialog.applied) {
            markRecordsChanged();
            refreshSaved();
            refreshChart();
            app.setStatus("对比记录已更新");
        }
    }

    private void saveMeasurement() {
        if (!app.commitPendingEdits("加入对比")) return;    // the record keeps the pixel size shown in the field
        if (current == null) { app.setStatus("请先框选刃边"); return; }
        long now = System.currentTimeMillis();
        String nm;
        try { nm = nextName(app.naming, now); }
        catch (IllegalArgumentException ex) { app.setStatus(ex.getMessage() + "（F2 修改模板）"); return; }
        measureCounter++;
        Color col = Theme.SERIES[(saved.size() + 1) % Theme.SERIES.length];
        Measurement ms = new Measurement(nm, current, app.img.name, roi, settings, col, now);
        ms.setLabels(app.naming.labels(false));
        ms.source = app.img.source();                      // which file, as read: kept in a project and checked on opening
        ms.sourceFrame = app.img.isAverage() ? 0 : app.img.getFrame();
        ms.sourceColorMode = app.img.colorModeAuto ? -1 : app.img.colorMode;
        saved.add(ms);
        markRecordsChanged();
        refreshSaved();
        refreshChart();
        app.setStatus("已加入对比 · " + nm);
    }

    /** curves for the line-pair mode's comparison chart */
    static final class Curve {
        final String name; final double[] freqCyc, mtf; final double pixelMm; final Color color; final boolean current;
        /** the measurement behind the curve and its image, for the caption of an exported chart */
        final MTFResult result; final String image;
        /** a record's image file with the state of its check ({@link #sourceText}); null for the current selection */
        String source, labels;
        Curve(String name, MTFResult r, String image, double px, Color c, boolean cur) {
            this.name = name; this.result = r; this.image = image; freqCyc = r.freq; mtf = r.mtf; pixelMm = px; color = c; current = cur;
        }
    }

    List<Curve> curves() {
        List<Curve> l = new ArrayList<Curve>();
        for (Measurement m : saved) if (m.visible) {
            Curve c = new Curve("刃边 " + m.name, m.result, m.imageName, m.pixelMm, m.color, false);
            c.source = sourceText(m);
            c.labels = m.labels().describe();
            l.add(c);
        }
        if (current != null) {
            Curve c = new Curve("刃边 MTF（当前选区）", current, app.imageName(), current.pixelSizeMm, new Color(0x7C8798), true);
            c.labels = app.naming.labels(false).describe();
            l.add(c);
        }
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
            return resstudio.core.Numbers.decimal(v, v >= 10 ? 1 : 2);
        }
        return resstudio.core.Numbers.decimal(cyc, 3);
    }

    /** small line under MTF20 / MTF10: cycles/pixel, or a caution when a rotated result lands close to Nyquist */
    private String levelNote(MTFResult r, double f, String plain) {
        if (Double.isNaN(f)) return "未找到阈值交点";
        if (r.rotated()) {
            if (f >= 0.5) return "≥ 奈奎斯特，结果不可靠";
            if (f >= 0.35) return "近奈奎斯特，插值误差较大";      // ≥ 0.7 × Nyquist: interpolation and aliasing dominate
        }
        if (f >= 0.5) return "≥ 奈奎斯特，谨慎解读";
        return px() > 0 ? String.format(Locale.US, "%.3f cycles/pixel", f) : plain;
    }

    private void refreshResults() {
        warnBox.removeAll();
        if (current != null) {
            MTFResult r = current;
            dirLabel.setText(r.directionLabel());
            String u = unitF();
            t20.set(fmtF(r.mtf20), Double.isFinite(r.mtf20) ? u : "", levelNote(r, r.mtf20, "MTF = 0.20"));
            t10.set(fmtF(r.mtf10), Double.isFinite(r.mtf10) ? u : "", levelNote(r, r.mtf10, "MTF = 0.10"));
            tNyq.set(Double.isNaN(r.mtfAtNyquist) ? "—" : String.format(Locale.US, "%.3f", r.mtfAtNyquist), "",
                    r.rotated() ? "旋转计算时此值不可靠" : "频率 " + (px() > 0 ? fmtF(0.5) : "0.5") + " " + u);
            double ad = Math.abs(r.angleDeg);
            tAngle.set(String.format(Locale.US, "%.2f°", r.angleDeg), "",
                    r.rotated() ? String.format(Locale.US, "已旋转 %.1f° 后计算", Math.abs(r.rotatedDeg)) : ad >= 2 && ad <= 5 ? "建议范围内" : "建议 2°–5°");
            String fw = Double.isNaN(r.lsfFwhmPx) ? "—" : String.format(Locale.US, "%.2f px", r.lsfFwhmPx);
            if (!Double.isNaN(r.lsfFwhmPx) && r.hasPixelSize()) {
                double um = r.lsfFwhmPx * r.pixelSizeMm * 1000;
                fw += "  ·  " + (um >= 1 ? java.math.BigDecimal.valueOf(um).round(new java.math.MathContext(4)).stripTrailingZeros().toPlainString()
                        : MainFrame.fmtUm(um / 1000)) + " µm";
            }
            if (!Double.isNaN(r.lsfFwhmPx) && r.rotated()) fw = String.format(Locale.US, "%.2f px（含插值展宽）", r.lsfFwhmPx);
            dFwhm.setText(fw);
            dFwhm.setToolTipText(fw);
            dCnr.setText(Double.isNaN(r.contrastToNoise) ? (r.noiseRms == 0 ? "噪声估计为 0" : "—") : String.format(Locale.US, "%.0f", r.contrastToNoise));
            dRows.setText(r.horizontalEdge ? r.rowsUsed + " 列 × " + r.roiHeight + " 行" : r.rowsUsed + " 行 × " + r.roiWidth + " 列");
            if (!r.warnings.isEmpty() || !r.infos.isEmpty()) {
                if (!r.warnings.isEmpty()) {
                    String summary = Exporter.edgeStatus(r);
                    if (summary.equals("有警告")) summary = r.warnings.get(0);
                    if (!r.rotated() && (r.veryFewPhases() || r.clusteredPhases())) summary += "。建议重新拍摄或调整选区。";
                    warnBox.add(MainFrame.note(summary, false));
                }
                List<String> details = new ArrayList<>(r.warnings);
                details.addAll(r.infos);
                warnBox.add(MainFrame.details("质量详情（" + details.size() + "）", String.join("\n\n", details)));
            }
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
        manageBtn.setEnabled(!saved.isEmpty());
        savedCount.setText(saved.isEmpty() ? "" : saved.size() + " 条");
        if (saved.isEmpty())
            savedListPanel.add(Widgets.muted("加入对比可叠加曲线并按样品汇总。"));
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
        JLabel name = new JLabel();
        name.putClientProperty("html.disable", true);
        name.setText(m.name);
        name.setToolTipText("<html><div style='width:340px'><b>" + esc(m.name) + "</b><br>"
                + (m.labels().describe().isEmpty() ? "" : esc(m.labels().describe()) + "<br>")
                + esc(m.imageName) + (m.result.prov != null && m.result.prov.frame != null ? "（" + m.result.prov.frame + "）" : "")
                + "<br>来源文件：" + esc(sourceText(m))
                + "<br>选区 " + m.roi.width + "×" + m.roi.height + "，倾角 " + String.format(Locale.US, "%.2f°", m.result.angleDeg)
                + "<br>像素尺寸：" + (m.hasPixelSize() ? (m.result.prov != null ? m.result.prov.pixelText() : MainFrame.fmtUm(m.pixelMm) + " µm")
                                                     : "测量时未设置（图中按当前像素尺寸换算）")
                + "<br>状态：" + Exporter.edgeStatus(m.result)
                + (m.result.warnings.isEmpty() ? "" : "（" + m.result.warnings.size() + " 条警告）") + "<br>双击编辑记录</div></html>");
        name.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) manage(m);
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
        String v = Double.isNaN(m.result.mtf20) ? "—" : m.hasPixelSize() ? resstudio.core.Numbers.decimal(m.result.mtf20 / m.pixelMm, 2) + " lp/mm" : resstudio.core.Numbers.decimal(m.result.mtf20, 3) + " c/p";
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
                g.setColor(Theme.plotColor(c,false)); g.fillOval(0, (getHeight() - 11) / 2, 11, 11); g.dispose();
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
            chart.addMarker(new ChartPanel.Marker(nyq * conv, "奈奎斯特 " + resstudio.core.Numbers.decimal(nyq * conv, 2)));
            chart.setRange(0, xMaxCyc * conv, 0, Math.min(ymax, 2.0));
            chart.setEmptyText(app.img == null ? "框选刃边以查看 MTF 曲线" : "等待刃边选区");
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
        JMenuItem repeats = new JMenuItem("汇总重复测量…");
        repeats.setEnabled(!saved.isEmpty());
        repeats.addActionListener(e -> { if (app.commitPendingEdits("重复测量汇总")) showRepeats(); });
        m.add(repeats);
        JMenuItem bundle = new JMenuItem("打包全部对比记录（ZIP）…");
        bundle.setEnabled(!saved.isEmpty() && !packing);
        bundle.addActionListener(e -> exportBundle());
        m.add(bundle);
    }

    private boolean packing;
    private void exportBundle() {
        if (packing || saved.isEmpty()) return;
        File file = app.chooseSave("打包全部对比记录", app.collectionName("对比记录", ".zip"), ".zip");
        if (file == null) return;
        List<Measurement> records = frozenRecords();
        packing = true;
        app.setStatus("正在打包 " + records.size() + " 条记录…");
        new SwingWorker<Void,Void>() {
            protected Void doInBackground() throws Exception {
                Exporter.bundle(file, records);
                return null;
            }
            protected void done() {
                packing = false;
                try { get(); app.setStatus("已导出 " + records.size() + " 条记录 · " + file.getAbsolutePath()); }
                catch (Exception ex) {
                    app.setStatus("打包失败");
                    JOptionPane.showMessageDialog(app, ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage(),
                            "打包失败", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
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
                if (!label.equals(m.sampleName())) { m.sample = Naming.label(label); markRecordsChanged(); refreshSaved(); refresh.run(); }
                fireTableRowsUpdated(r,r);
            }
        };
        JTable detail = repeatTable(details);
        detail.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        JTable summary = repeatTable(totals);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("ROI 明细 · 双击首列修改样品", new JScrollPane(detail));
        tabs.addTab("逐 ROI 汇总",new JScrollPane(summary));
        tabs.addTab("帧内统计",new JScrollPane(repeatTable(frames)));
        tabs.addTab("帧间汇总",new JScrollPane(repeatTable(between)));
        tabs.setPreferredSize(new Dimension(900,320));
        int choice = JOptionPane.showOptionDialog(app,tabs,"刃边重复测量",JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,null,new String[]{"导出 CSV…","关闭"},"关闭");
        if (detail.isEditing()) detail.getCellEditor().stopCellEditing();
        if (choice != 0) return;
        File f = app.chooseSave("导出重复测量",app.collectionName("重复测量",".csv"),".csv");
        if (f != null) try { Exporter.repeatCsv(f,saved); app.setStatus("已导出 " + f.getAbsolutePath()); }
        catch (java.io.IOException ex) { JOptionPane.showMessageDialog(app,ex.getMessage(),"导出失败",JOptionPane.ERROR_MESSAGE); }
    }

    private static JTable repeatTable(javax.swing.table.TableModel model) {
        JTable t = new JTable(model);
        t.setRowHeight(26);
        t.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        // Only change the view. The data model and exported CSV keep the original order and precision.
        if (model.getColumnCount() != Repeatability.DETAIL.length) {
            String[] first = {"样品", "条件", "方向", "单位", "记录数", "MTF20 均值", "MTF10 均值", "MTF20 有效 n", "MTF10 有效 n"};
            for (int i=0; i<first.length; i++) t.moveColumn(t.getColumnModel().getColumnIndex(first[i]), i);
            if (model.getColumnCount() == Repeatability.PER_FRAME.length)
                t.moveColumn(t.getColumnModel().getColumnIndex("帧"), 2);
        }
        t.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            { putClientProperty("html.disable", true); }
            public Component getTableCellRendererComponent(JTable table,Object v,boolean selected,boolean focus,int row,int col) {
                super.getTableCellRendererComponent(table,v,selected,focus,row,col);
                String header = table.getColumnName(col);
                boolean decimal = header.startsWith("倾角") || header.startsWith("MTF") && !header.endsWith("有效 n");
                if (decimal) setText(v == null || v.toString().isEmpty() ? "—"
                        : resstudio.core.Numbers.decimal(Double.parseDouble(v.toString()), 3));
                setHorizontalAlignment(decimal || header.endsWith("有效 n") || header.equals("记录数")
                        || header.equals("单位") || header.equals("方向") ? CENTER : LEFT);
                setToolTipText(v == null || v.toString().isEmpty() ? null : "<html>" + MainFrame.esc(v.toString()) + "</html>");
                return this;
            }
        });
        for (int i=0; i<t.getColumnCount(); i++) {
            String header = t.getColumnName(i);
            int width = t.getFontMetrics(t.getTableHeader().getFont()).stringWidth(header) + 24;
            int min = header.equals("记录") || header.contains("来源") ? 210
                    : header.equals("样品") || header.equals("条件") ? 127 : header.startsWith("MTF") ? 104 : 72;
            t.getColumnModel().getColumn(i).setPreferredWidth(Math.max(min, width));
        }
        return t;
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
                File f = app.chooseSave("导出对比曲线", app.collectionName("MTF对比", ".csv"), ".csv");
                if (f == null) return;
                Exporter.compareCsv(f, new ArrayList<Measurement>(saved));
                app.setStatus("已导出 " + f.getAbsolutePath());
                return;
            }
            if (current == null) return;
            File f = app.chooseSave(kind == 0 ? "导出 MTF 数据" : "导出 ESF / LSF 数据", app.exportName(false, kind == 0 ? "MTF" : "ESF_LSF", ".csv"), ".csv");
            if (f == null) return;
            if (kind == 0) Exporter.mtfCsv(f, current, settings, app.imageName(), roi, app.naming.labels(false));
            else Exporter.esfLsfCsv(f, current, settings, app.imageName(), roi, app.naming.labels(false));
            app.setStatus("已导出 " + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(app, "导出失败：" + ex.getMessage(), "导出失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exportPng() {
        if (!app.commitPendingEdits("导出图表")) return;
        if (chart.isEmpty()) { app.setStatus("暂无可导出的曲线"); return; }
        String tab = tabMtf.isSelected() ? "MTF" : tabLsf.isSelected() ? "LSF" : "ESF";
        boolean comparison = !tabEsf.isSelected() && saved.stream().anyMatch(m -> m.visible);
        File f = app.chooseSave("导出图表", comparison ? app.collectionName(tab + "对比", ".png")
                : app.exportName(false, tab, ".png"), ".png");
        if (f == null) return;
        try {
            ExportFiles.png(f, chart.toImage(900, 560, 2.0, chartCaption()));
            app.setStatus("已导出 " + f.getAbsolutePath());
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
        String labels = app.naming.labels(false).describe();
        if (vis.isEmpty() && current != null) {
            List<String> single = Exporter.caption(current, app.imageName());
            if (!labels.isEmpty()) single.add(1, labels);
            return single;
        }
        String tab = tabMtf.isSelected() ? "MTF" : tabLsf.isSelected() ? "LSF" : "ESF";
        List<String> cap = new ArrayList<String>();
        int n = vis.size() + (current != null ? 1 : 0);
        cap.add(MainFrame.APP + " " + MainFrame.VERSION + " · 刃边法 " + tab + " 对比（" + n + " 条曲线，【】里是图例名称）");
        for (Measurement m : vis) {
            cap.addAll(Exporter.curveCaption(seriesName(m, lp), m.result, m.imageName, lp && !m.hasPixelSize(), sourceText(m)));
            if (!m.labels().describe().isEmpty()) cap.add("　" + m.labels().describe());
        }
        if (current != null) {
            cap.addAll(Exporter.curveCaption(currentLegend(), current, app.imageName(), false));
            if (!labels.isEmpty()) cap.add("　" + labels);
        }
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
        if (current == null) { app.setStatus("暂无可复制的结果"); return; }
        String names = app.naming.labels(false).describe();
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(
                (names.isEmpty() ? "" : names + "\n") + Exporter.summary(current, app.imageName())), null);
        app.setStatus("已复制结果摘要");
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
            for (Measurement s : saved) l.add(java.util.Arrays.asList(s.serial, s.name, s.sample, s.project, s.condition, s.region, s.visible, s.color.getRGB()));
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
        if (m == null) {
            roi = null; current = null; currentError = null;
            rotateBox.setSelected(false);
            measureCounter = 0;
            return restoreRecords(null);
        }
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
        return px > 0 ? resstudio.core.Numbers.decimal(cyc / px, 3) + " lp/mm" : resstudio.core.Numbers.decimal(cyc, 4) + " c/p";
    }

    int savedCount() { return saved.size(); }

    /** the comparison records now, in their order (a copy) */
    List<Measurement> records() { return new ArrayList<Measurement>(saved); }

    List<Measurement> frozenRecords() {
        List<Measurement> copy = new ArrayList<>();
        for (Measurement m : saved) copy.add(m.snapshot());
        return copy;
    }

    boolean isPacking() { return packing; }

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
    void selectRoi(Rectangle r) { app.viewer.setRoi(r); roi = app.viewer.getRoi(); compute(); }
    void selectTab(int i) { (i == 0 ? tabMtf : i == 1 ? tabLsf : tabEsf).setSelected(true); xRangeBox.setVisible(i == 0); refreshChart(); }
    void saveCurrent(String name) { saveMeasurement(); if (name != null && !saved.isEmpty()) { saved.get(saved.size() - 1).name = name; refreshSaved(); refreshChart(); } }
    MTFResult currentResult() { return current; }
    Measurement snapshot(){
        Measurement m=new Measurement(app.imageName(),current,app.imageName(),roi,settings,Theme.accent());
        m.source=app.img.source();m.setLabels(app.naming.labels(false));
        m.sourceFrame=app.img.isAverage()?0:app.img.getFrame();
        return m;
    }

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
