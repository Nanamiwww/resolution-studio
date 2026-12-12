package resstudio.ui;

import resstudio.core.LinePairAnalyzer;
import resstudio.core.LinePairAnalyzer.Group;
import resstudio.core.LinePairAnalyzer.Result;
import resstudio.core.Profile;
import resstudio.core.ViewTransform;
import resstudio.io.Exporter;
import resstudio.io.CardRecord;
import resstudio.core.Naming;

import resstudio.io.ExportFiles;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionListener;
import java.awt.geom.*;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Line-pair card mode: gray-value profile, peaks and valleys per group, contrast / CTF, resolution limit. */
class LinePairMode extends Mode {

    private static final double[] SENS = {3.0, 4.5, 7.0};
    private static final Color[] GROUP_COLORS = {new Color(0xE8590C), new Color(0x0CA678)};

    private int tool;
    private int lineWidth;
    private Line2D.Double line;
    private Rectangle rect;
    private Result result;
    private String error;
    private double estimatedPixelMm = Double.NaN;
    private final Timer liveTimer;
    /** CTF reference chosen by the user: {centre x, y in image coordinates, frequency (cycles/pixel)}; null = automatic */
    private double[] refLock;

    private final ChartPanel profileChart = new ChartPanel();
    private final ChartPanel ctfChart = new ChartPanel();
    private JComponent sideCol, chartCard;
    private JToggleButton toolLine, toolRect, tabProfile, tabCtf, tabTable;
    private JSpinner widthSpin, thrSpin;
    private JComboBox<String> sensBox, critBox;
    private JTextField specField;
    private JCheckBox showEdge, showColtman;
    private CardLayout chartBodyCards;
    private JPanel chartBody;
    private Widgets.MetricTile tLimit, tHighest, tCount, tRef;
    private JPanel resultBody, warnBox, errPanel, groupList;
    private JCheckBox autoStraighten;
    private CardLayout resultCards;
    private JLabel groupCount, critLabel;
    private GroupTableModel tableModel;
    private JTable table;
    private final List<CardRecord> history = new ArrayList<>();
    private final JButton historyBtn = Widgets.button("测量历史", null);
    private final JButton addBtn = Widgets.primary("加入对比","plus");

    LinePairMode(MainFrame app) {
        super(app);
        tool = app.prefs.getInt("lpTool", ImageViewer.TOOL_LINE);
        lineWidth = Math.max(1, app.prefs.getInt("lpWidth", 20));
        liveTimer = new Timer(60, e -> recompute());
        liveTimer.setRepeats(false);
        build();
    }

    String title() { return "线对卡"; }
    JComponent side() { return sideCol; }
    JComponent chartCard() { return chartCard; }
    String viewerHint() {
        return tool == ImageViewer.TOOL_LINE
                ? "垂直于条纹画线 · Shift 限制方向 · F 放大选区"
                : "框选完整线组 · 滚轮缩放 · F 放大选区";
    }

    String profileDirection() {
        if (result == null || result.profile == null) return "";
        Profile p = result.profile;
        double dx = Math.abs(p.ix1 - p.ix0), dy = Math.abs(p.iy1 - p.iy0);
        if (dx < 1e-6 && dy < 1e-6) return p.alongX ? "水平向" : "垂直向";
        return dy < 1e-6 ? "水平向" : dx < 1e-6 ? "垂直向" : "斜向";
    }

    private boolean useCtf() { return critBox.getSelectedIndex() == 0; }
    private double threshold() { return ((Number) thrSpin.getValue()).doubleValue() / 100.0; }
    private String thresholdText() {
        return Exporter.percent(((Number)thrSpin.getValue()).doubleValue());
    }
    private String criterion() { return (useCtf() ? "CTF" : "对比度") + " ≥ " + thresholdText(); }

    // ------------------------------------------------------------------ layout

    private void build() {
        MainFrame.SideColumn col = new MainFrame.SideColumn();
        col.addCard(buildParamsCard());
        col.addCard(buildResultCard());
        col.addCard(buildGroupsCard());
        col.add(Box.createVerticalGlue());
        sideCol = col;
        chartCard = buildChartCard();
        profileChart.setRangeListener((a, b) -> manualGroup(a, b));
        refreshAll();
    }

    private JComponent buildParamsCard() {
        Widgets.Card card = new Widgets.Card(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0; c.gridy = 0; c.gridwidth = 3; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);
        card.add(Widgets.title("测量参数"), c);
        c.gridwidth = 1; c.weightx = 0; c.fill = GridBagConstraints.NONE; c.insets = new Insets(4, 0, 4, 8);

        EdgeMode.addRowUnit(card, c, 1, "像素尺寸", app.pixelSpinner(), app.pixelUnit());

        Widgets.Segmented seg = new Widgets.Segmented();
        toolLine = seg.add("直线", "line", tool == ImageViewer.TOOL_LINE);
        toolRect = seg.add("矩形", "rect", tool == ImageViewer.TOOL_RECT);
        toolLine.setToolTipText("沿一条线取灰度剖面，可设线宽做平均");
        toolRect.setToolTipText("框选区域，沿垂直于线条的方向对整块区域求平均");
        toolLine.addActionListener(e -> setTool(ImageViewer.TOOL_LINE));
        toolRect.addActionListener(e -> setTool(ImageViewer.TOOL_RECT));
        EdgeMode.addRow(card, c, 2, "剖面工具", seg, null);

        widthSpin = new JSpinner(new SpinnerNumberModel(lineWidth, 1, Integer.MAX_VALUE, 1));
        widthSpin.setToolTipText("垂直于剖面线的平均宽度。请在条纹范围内取样。");
        PendingInput.watch(widthSpin, "线宽", "像素");
        widthSpin.addChangeListener(e -> {
            lineWidth = ((Number) widthSpin.getValue()).intValue();
            app.prefs.putInt("lpWidth", lineWidth);
            if (!app.calibrating()) app.viewer.setLineWidth(lineWidth);
            // the same line averaged over another width: the groups stay where they are, so the manual edits and the
            // reference are applied again (1.5.1 dropped them — 1.5.2 applies a typed width before saving or closing,
            // which would have dropped them without a word)
            if (tool == ImageViewer.TOOL_LINE && !app.restoring && !importingLine) {
                String note = recomputeKeepingEdits();
                widthNote = note == null ? null : "线宽改为 " + lineWidth + " 像素后，" + note;
                if (widthNote != null) app.setStatus(widthNote);
            }
        });
        EdgeMode.addRow(card, c, 3, "线宽", widthSpin, "像素");

        sensBox = new JComboBox<String>(new String[]{"高 · 弱对比度", "中 · 默认", "低 · 高噪声"});
        sensBox.setSelectedIndex(app.prefs.getInt("lpSens", 1));
        sensBox.setFocusable(false);
        sensBox.setToolTipText("峰谷差门限为噪声标准差的 3 倍、4.5 倍或 7 倍");
        sensBox.addActionListener(e -> { app.prefs.putInt("lpSens", sensBox.getSelectedIndex()); selections.clear(); recompute(); });
        EdgeMode.addRow(card, c, 4, "识别灵敏度", sensBox, null);

        JPanel crit = new JPanel(new BorderLayout(6, 0));
        crit.setOpaque(false);
        critBox = new JComboBox<String>(new String[]{"CTF ≥", "对比度 ≥"});
        critBox.setSelectedIndex(app.prefs.getInt("lpCrit", 0));
        critBox.setFocusable(false);
        critBox.setToolTipText("<html>CTF = 各组峰谷差 / 参照组峰谷差<br>对比度：(Imax−Imin)/(Imax+Imin)，受暗电流、散射影响</html>");
        thrSpin = new JSpinner(new SpinnerNumberModel(Math.max(1.0, Math.min(90.0, app.prefs.getDouble("lpThr", 10))), 1.0, 90.0, 1.0));
        thrSpin.setEditor(new JSpinner.NumberEditor(thrSpin, "0.################"));
        thrSpin.setToolTipText("达到或超过阈值的线组判为达标");
        PendingInput.watch(thrSpin, "判定阈值", "%");
        critBox.addActionListener(e -> { app.prefs.putInt("lpCrit", critBox.getSelectedIndex()); reevaluate(); });
        thrSpin.addChangeListener(e -> { app.prefs.putDouble("lpThr", ((Number) thrSpin.getValue()).doubleValue()); reevaluate(); });
        crit.add(critBox, BorderLayout.WEST);
        crit.add(thrSpin, BorderLayout.CENTER);
        crit.add(Widgets.muted("%"), BorderLayout.EAST);
        EdgeMode.addRow(card, c, 5, "判定标准", crit, null);

        specField = new JTextField();
        specField.putClientProperty("JTextField.placeholderText", "lp/mm，例如 1, 1.5, 2, 2.5");
        specField.setToolTipText(SPEC_TIP);
        setSpecApplied(app.prefs.get("lpSpec", ""));
        specField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { specTyped(); }
            public void removeUpdate(DocumentEvent e) { specTyped(); }
            public void changedUpdate(DocumentEvent e) {}
        });
        specField.addActionListener(e -> specEnter());
        specField.addFocusListener(new java.awt.event.FocusAdapter() {
            // as the number fields: leaving the field applies a valid list; text that is not stays, in red
            @Override public void focusLost(java.awt.event.FocusEvent e) { if (!e.isTemporary()) commitSpec(); }
        });
        specField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "rs.specUndo");
        specField.getActionMap().put("rs.specUndo", new AbstractAction() {
            @Override public boolean isEnabled() { return specPending(); }     // otherwise Esc goes on to the window
            public void actionPerformed(java.awt.event.ActionEvent e) { undoSpec(); }
        });
        specField.addPropertyChangeListener("UI", e -> markSpec());            // another theme: its colours
        EdgeMode.addRow(card, c, 6, "标称值", specField, null);

        autoStraighten = new JCheckBox("自动摆正", app.prefs.getBoolean("lpAutoStraighten", true));
        autoStraighten.setOpaque(false);
        autoStraighten.setFocusable(false);
        autoStraighten.setToolTipText("<html>打开时检测并校正线对卡的显示方向。<br>"
                + "剖面使用原始像素。点击「摆正」切换视图。</html>");
        autoStraighten.addActionListener(e -> {
            app.prefs.putBoolean("lpAutoStraighten", autoStraighten.isSelected());
            if (autoStraighten.isSelected()) app.straightenNowIfWanted();
        });
        EdgeMode.addRow(card, c, 7, "画面方向", autoStraighten, null);
        return card;
    }

    private JComponent buildResultCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 10));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Widgets.title("测量结果"), BorderLayout.WEST);
        critLabel = Widgets.muted("");
        head.add(critLabel, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        resultCards = new CardLayout();
        resultBody = new Widgets.ResultBody(resultCards);
        resultBody.setOpaque(false);

        JLabel empty = Widgets.muted("垂直于条纹画线，或框选完整线组。");
        JPanel emptyP = new JPanel(new BorderLayout());
        emptyP.setOpaque(false);
        emptyP.add(empty, BorderLayout.NORTH);
        resultBody.add(emptyP, "empty");

        JPanel res = new JPanel();
        res.setOpaque(false);
        res.setLayout(new BoxLayout(res, BoxLayout.Y_AXIS));
        JPanel tiles = new JPanel(new GridLayout(2, 2, 8, 8));
        tiles.setOpaque(false);
        tLimit = new Widgets.MetricTile("极限分辨率", true);
        tHighest = new Widgets.MetricTile("最高达标组", false);
        tCount = new Widgets.MetricTile("识别线组", false);
        tRef = new Widgets.MetricTile("参照组对比度", false);
        tiles.add(tLimit); tiles.add(tHighest); tiles.add(tCount); tiles.add(tRef);
        tiles.setAlignmentX(0);
        res.add(tiles);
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
        JPanel actions = new JPanel(new GridLayout(1,2,8,0));
        actions.setOpaque(false);
        addBtn.setToolTipText("保存当前判据、分组及结果（Ctrl+S）");
        addBtn.addActionListener(e -> save());
        historyBtn.addActionListener(e -> manageHistory());
        actions.add(historyBtn); actions.add(addBtn);
        card.add(actions, BorderLayout.SOUTH);
        return card;
    }

    private JComponent buildGroupsCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 10));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Widgets.title("线对分组"), BorderLayout.WEST);
        groupCount = Widgets.muted("");
        head.add(groupCount, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);
        groupList = new JPanel();
        groupList.setOpaque(false);
        groupList.setLayout(new BoxLayout(groupList, BoxLayout.Y_AXIS));
        card.add(groupList, BorderLayout.CENTER);
        JButton redo = Widgets.button("重新识别", null);
        redo.setToolTipText("重新识别线组，清除手动分组、删除和标称调整（可撤销）");
        redo.addActionListener(e -> {
            if (!edits.isEmpty()) selections.remember(selectionSnapshot());
            recompute();
        });
        card.add(redo, BorderLayout.SOUTH);
        return card;
    }

    private JComponent buildChartCard() {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 8));
        card.setBorder(new EmptyBorder(10, 14, 12, 14));
        JPanel head = new Widgets.ToolRow();
        head.setOpaque(false);
        Widgets.Segmented seg = new Widgets.Segmented();
        tabProfile = seg.add("灰度剖面", true);
        tabCtf = seg.add("CTF 曲线", false);
        tabTable = seg.add("数据表", false);
        ActionListener tl = e -> showTab();
        tabProfile.addActionListener(tl); tabCtf.addActionListener(tl); tabTable.addActionListener(tl);
        head.add(seg, BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        showColtman = new JCheckBox("Coltman 换算 MTF", app.prefs.getBoolean("lpColtman", false));
        showColtman.setToolTipText("用 Coltman 级数把方波响应 CTF 换算成正弦响应 MTF（估计值）");
        showColtman.addActionListener(e -> { app.prefs.putBoolean("lpColtman", showColtman.isSelected()); refreshCtfChart(); });
        showEdge = new JCheckBox("叠加刃边 MTF", app.prefs.getBoolean("lpShowEdge", true));
        showEdge.setToolTipText("把「刃边 MTF」模式中当前选区和对比记录的曲线画在同一张图上");
        showEdge.addActionListener(e -> { app.prefs.putBoolean("lpShowEdge", showEdge.isSelected()); refreshCtfChart(); });
        showColtman.setFocusable(false); showEdge.setFocusable(false);
        showColtman.setOpaque(false); showEdge.setOpaque(false);
        right.add(showColtman); right.add(showEdge);
        JButton png = Widgets.toolButton("image", "把当前图表导出为 PNG 图片");
        png.addActionListener(e -> exportPng());
        right.add(png);
        JButton copy = Widgets.toolButton("copy", "复制结果摘要到剪贴板");
        copy.addActionListener(e -> copySummary());
        right.add(copy);
        head.add(right, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        tableModel = new GroupTableModel();
        table = new JTable(tableModel) {
            @Override public String getToolTipText(java.awt.event.MouseEvent event) {
                int row = rowAtPoint(event.getPoint()), col = columnAtPoint(event.getPoint());
                if (row < 0 || col < 0) return null;
                Object value = getValueAt(row, col);
                if (col == 3) return "双击编辑标称频率，留空恢复自动匹配";
                return value == null ? null : value.toString();
            }
        };
        table.setRowHeight(26);
        table.setFillsViewportHeight(true);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        DefaultTableCellRenderer num = new DefaultTableCellRenderer();
        num.setHorizontalAlignment(SwingConstants.RIGHT);
        for (int i = 1; i < tableModel.getColumnCount() - 1; i++) table.getColumnModel().getColumn(i).setCellRenderer(num);
        int[] widths = {34, 84, 120, 96, 54, 86, 86, 80, 72, 72, 80, 280};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.getColumnModel().getColumn(3).setCellEditor(new NominalEditor());
        // Leave enough space for units and full values even in a narrow split view.
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        JScrollPane ts = new JScrollPane(table);

        chartBodyCards = new CardLayout();
        chartBody = new JPanel(chartBodyCards);
        chartBody.setOpaque(false);
        chartBody.add(profileChart, "profile");
        chartBody.add(ctfChart, "ctf");
        chartBody.add(ts, "table");
        card.add(chartBody, BorderLayout.CENTER);
        return card;
    }

    private void showTab() {
        String k = tabProfile.isSelected() ? "profile" : tabCtf.isSelected() ? "ctf" : "table";
        chartBodyCards.show(chartBody, k);
        showColtman.setVisible(tabCtf.isSelected());
        showEdge.setVisible(tabCtf.isSelected());
    }

    // ------------------------------------------------------------------ mode hooks

    /** the viewer currently shows this mode's line / rectangle (between activate() and deactivate()) */
    private boolean onViewer;

    private void setTool(int t) {
        app.endCalibration(false);
        if (tool == t && onViewer) return;
        selections.clear();
        if (onViewer) { if (tool == ImageViewer.TOOL_LINE) line = app.viewer.getLine(); else rect = app.viewer.getRoi(); }
        tool = t;
        app.prefs.putInt("lpTool", t);
        toolLine.setSelected(t == ImageViewer.TOOL_LINE);
        toolRect.setSelected(t == ImageViewer.TOOL_RECT);
        widthSpin.setEnabled(t == ImageViewer.TOOL_LINE);
        activate();
        app.setStatus(t == ImageViewer.TOOL_LINE ? "剖面线应垂直于条纹" : "框选完整线组");
        recompute();
    }

    @Override void activate() {
        app.viewer.setTool(tool);
        app.viewer.setLineWidth(lineWidth);
        app.viewer.setLine(line);
        app.viewer.setRoi(rect);
        rect = app.viewer.getRoi();
        onViewer = true;
        widthSpin.setEnabled(tool == ImageViewer.TOOL_LINE);
        updateHint();
        showTab();
    }

    private void updateHint() {
        if (app.activeMode() == this) app.refreshHint();
    }

    @Override void deactivate() {
        liveTimer.stop();
        if (onViewer) { if (tool == ImageViewer.TOOL_LINE) line = app.viewer.getLine(); else rect = app.viewer.getRoi(); }
        onViewer = false;
    }

    @Override Runnable selectionSnapshot() {
        final Line2D.Double savedLine = line == null ? null : (Line2D.Double)line.clone();
        final Rectangle savedRect = rect == null ? null : new Rectangle(rect);
        final List<java.util.Map<String, Object>> annotations = new ArrayList<>(edits);
        final double[] lock = refLock == null ? null : refLock.clone();
        return () -> {
            liveTimer.stop();
            line = savedLine == null ? null : (Line2D.Double)savedLine.clone();
            rect = savedRect == null ? null : new Rectangle(savedRect);
            app.viewer.setLine(line);
            app.viewer.setRoi(rect);
            rect = app.viewer.getRoi();
            edits.clear();
            edits.addAll(annotations);
            refLock = lock == null ? null : lock.clone();
            String note = recomputeKeepingEdits();
            if (note != null) app.setStatus(note);
        };
    }

    @Override void imageChanged() {
        liveTimer.stop();
        selections.clear();
        line = null; rect = null; result = null; error = null; estimatedPixelMm = Double.NaN; refLock = null;
        edits.clear();
        unmatched.clear();
        pendingEdits = null;
        refreshAll();
    }

    /**
     * the same profile from other pixel values (another frame, the average, other colour handling): the user's edits
     * and reference lock are applied again, as when a project is opened (1.5 dropped them)
     */
    @Override void frameChanged() {
        if (app.restoring) return;
        selections.clear();
        String note = recomputeKeepingEdits();
        if (note != null) app.setStatus(note);
    }

    /**
     * computes the profile again and applies the user's edits and reference lock again (another frame, colour
     * handling, view or line width of the same line); a note on what could not be kept, or null
     */
    private String recomputeKeepingEdits() {
        String dropped = settleNominalEdit();     // a value being typed into the table is one of the edits kept
        List<Object> keep = new ArrayList<Object>(edits);
        double[] lock = refLock;
        refLock = null;                       // placed after the edits, not on the automatic groups
        recompute();
        int failed = keep.isEmpty() ? 0 : replay(keep);
        String note = null;
        refLock = lock;
        if (lock != null && result != null && !resolveRefLock()) { refLock = null; note = "手动参照组不匹配，已改为自动选择"; }
        if (failed > 0) note = (note == null ? "" : note + "；") + failed + " 处手动调整与当前分组不匹配，已保留待用";
        if (dropped != null) note = (note == null ? "" : note + "；") + dropped;
        if (!keep.isEmpty() || lock != null) reevaluate();
        return note;
    }

    @Override void pixelSizeChanged() { reevaluate(); }

    private boolean largeProfile(){
        if(tool==ImageViewer.TOOL_RECT)return rect!=null && (long)rect.width*rect.height>=400000;
        return line!=null && line.getP1().distance(line.getP2())*lineWidth>=400000;
    }

    @Override void lineChanged(Line2D.Double l, boolean finished) {
        line = l;
        if (finished) { liveTimer.stop(); recompute(); } else if(!largeProfile()) liveTimer.restart(); else liveTimer.stop();
    }

    @Override void roiChanged(Rectangle r, boolean finished) {
        rect = r;
        if (finished) { liveTimer.stop(); recompute(); } else if(!largeProfile()) liveTimer.restart(); else liveTimer.stop();
    }

    /** the view was straightened or restored: carry the selection over so it stays on the same spot of the card */
    String viewChanged(ViewTransform from, ViewTransform to) {
        selections.clear();
        // only while the viewer shows this mode's selection (not the edge ROI or a calibration line before activate())
        if (onViewer) { if (tool == ImageViewer.TOOL_LINE) line = app.viewer.getLine(); else rect = app.viewer.getRoi(); }
        if (from != null && to != null) {
            if (line != null) {
                java.awt.geom.Point2D.Double a = from.toImage(line.x1, line.y1), b = from.toImage(line.x2, line.y2);
                line = new Line2D.Double(to.toView(a.x, a.y), to.toView(b.x, b.y));
            }
            if (rect != null) {
                java.awt.geom.Point2D.Double c = from.toImage(rect.getCenterX(), rect.getCenterY());
                java.awt.geom.Point2D.Double v = to.toView(c.x, c.y);
                rect = new Rectangle((int) Math.round(v.x - rect.width / 2.0), (int) Math.round(v.y - rect.height / 2.0), rect.width, rect.height);
            }
        }
        Rectangle mapped = rect;
        if (app.activeMode() == this) activate();
        String note = recomputeKeepingEdits();
        if (tool == ImageViewer.TOOL_RECT && mapped != null && !mapped.equals(rect)) {
            String clipped = rect == null ? "选区在视图外，请重新框选" : "选区已裁至视图范围";
            note = note == null ? clipped : clipped + " · " + note;
        }
        return note;
    }

    void importLine(Line2D l, int width) {
        tool = ImageViewer.TOOL_LINE;
        toolLine.setSelected(true);
        line = new Line2D.Double(l.getX1(), l.getY1(), l.getX2(), l.getY2());
        if (width >= 1) {
            lineWidth = width;
            importingLine = true;          // a new line: its groups are detected below, nothing of the old line is kept
            try { widthSpin.setValue(lineWidth); } finally { importingLine = false; }
        }
        activate();
        recompute();
    }

    /** importLine sets the width of a new line: the width listener must not carry edits of the old line over */
    private boolean importingLine;

    /**
     * what the last width change could not keep, for the action that applied a typed width (saving, closing …: its
     * own status would hide the note); read and cleared by {@link #takeWidthNote()}
     */
    private String widthNote;

    String takeWidthNote() { String n = widthNote; widthNote = null; return n; }

    @Override void importRect(Rectangle r) {
        tool = ImageViewer.TOOL_RECT;
        toolRect.setSelected(true);
        rect = r;
        activate();
        recompute();
    }

    List<CardRecord> history() { return Collections.unmodifiableList(history); }
    void setHistory(List<CardRecord> rows) {
        history.clear(); history.addAll(rows);
        updateHistory(); refreshCtfChart();
    }
    void manageHistory() {
        if (history.isEmpty()) {app.setStatus("暂无线对测量记录");return;}
        if (!app.commitPendingEdits("管理线对历史")) return;
        new CardHistoryDialog(app,history,this::setHistory).setVisible(true);
    }
    private void updateHistory() {
        historyBtn.setText(history.isEmpty() ? "测量历史" : "测量历史  "+history.size());
        historyBtn.setEnabled(!history.isEmpty());
        addBtn.setEnabled(result!=null && !result.groups.isEmpty());
    }
    CardRecord snapshot(String name) {
        return CardRecord.capture(name,app.imageName(),app.frameNote(),app.naming.labels(true),result,
                px(),criterion(),captureState(false),app.lpViewTransform().angleDeg,app.img.source().sha256());
    }
    @Override void save() {
        if (!app.commitPendingEdits("加入对比")) return;
        if (result==null || result.groups.isEmpty()) {app.setStatus("请先识别线组");return;}
        try {
            java.util.Set<String> taken=new java.util.HashSet<>();
            for(CardRecord c:history) taken.add(Naming.key(c.name));
            String label=app.context(app.naming,true,System.currentTimeMillis()).record(app.naming.recordPattern,history.size()+1,null);
            history.add(snapshot(Naming.unique(label,taken)));
            updateHistory(); refreshCtfChart();
            app.setStatus("已加入线对历史 · "+criterion()+" · "+result.limitDisplay()+" "+unit());
        } catch(IllegalArgumentException e){app.setStatus(e.getMessage());}
    }

    @Override void themeChanged() { refreshAll(); }

    void edgeCurvesChanged() { if (ctfChart != null && critBox != null) refreshCtfChart(); }

    // ------------------------------------------------------------------ computation

    /**
     * new profile (another selection, tool or sensitivity): detect groups again; manual edits are dropped. Another
     * frame, colour handling, view or line width keeps them: {@link #recomputeKeepingEdits()}
     */
    void recompute() {
        if (app.restoring) return;           // a project is being opened: computed once at the end
        cancelNominalEdit();                 // the groups are detected again: a value typed for one of them has no group
        result = null; error = null;
        edits.clear();
        unmatched.clear();
        if (app.img != null) {
            try {
                ViewTransform vt = app.lpViewTransform();
                final resstudio.io.LoadedImage source=app.img;
                final Line2D l=tool==ImageViewer.TOOL_LINE && line!=null && line.getP1().distance(line.getP2())>=3
                        ? (Line2D)line.clone() : null;
                final Rectangle box=tool==ImageViewer.TOOL_RECT && rect!=null && rect.width>=3 && rect.height>=3
                        ? new Rectangle(rect) : null;
                final int width=lineWidth;
                final double pitch=app.pixelMm(), sensitivity=SENS[sensBox.getSelectedIndex()];
                if (l!=null || box!=null) {
                    result=WorkDialog.large(app,"线对分析",largeProfile(),
                            progress -> resstudio.io.Analysis.card(source,vt,l,box,width,sensitivity,pitch,progress));
                    if (app.img!=source) { result=null;return; }
                }
            } catch (java.util.concurrent.CancellationException ex) {
                error="已取消计算，请重新选择剖面";
            } catch (RuntimeException ex) {
                error = ex instanceof IllegalArgumentException ? ex.getMessage() : "剖面计算失败，请检查选区和线宽";
            }
        }
        if (result != null && refLock != null && !resolveRefLock()) {
            refLock = null;
            app.setStatus("手动参照组缺失，已恢复自动选择");
        }
        reevaluate();
    }

    /**
     * marks the user's reference group on the current groups: the same spot of the card (image coordinates, so moving
     * or redrawing the line does not matter) and nearly the same frequency. false when there is no such group.
     */
    private boolean resolveRefLock() {
        if (result == null || refLock == null) return false;
        for (Group g : result.groups) g.refLocked = false;
        Group best = null;
        double bestD = Double.MAX_VALUE;
        for (Group g : result.groups) {
            double[] c = imagePos(result.profile, g.centre());
            double d = Math.hypot(c[0] - refLock[0], c[1] - refLock[1]);
            if (d <= Math.max(3, 0.5 * (g.endPos - g.startPos)) && Math.abs(g.freqCyc / refLock[2] - 1) < 0.08 && d < bestD) { best = g; bestD = d; }
        }
        if (best != null) best.refLocked = true;
        return best != null;
    }

    /**
     * mm across the bars per pixel along the profile: the pixel width, except for non-square pixels and a profile
     * that is not parallel to a pixel axis (the profile is taken as perpendicular to the bars as shown on screen)
     */
    private double px() {
        if (result == null || app.pixelMm() <= 0) return app.pixelMm();
        Profile p = result.profile;
        return app.pixelMmAcross(p.ix1 - p.ix0, p.iy1 - p.iy0);
    }

    /** image coordinates of profile position s */
    private double[] imagePos(Profile p, double s) {
        double L = Math.hypot(p.ix1 - p.ix0, p.iy1 - p.iy0);
        if (L == 0) return new double[]{p.ix0, p.iy0};
        return new double[]{p.ix0 + (p.ix1 - p.ix0) * s / L, p.iy0 + (p.iy1 - p.iy0) * s / L};
    }

    /** same groups, new pixel size / card values / criterion */
    void reevaluate() {
        if (app.restoring) return;
        estimatedPixelMm = Double.NaN;
        if (result != null) {
            double[] spec = specUsed.values;
            double px = px();
            if (px > 0) LinePairAnalyzer.assignNominal(result, spec, px);
            LinePairAnalyzer.PixelEstimate scale = null;
            if (!(px > 0)) {
                Profile p = result.profile;
                double across = resstudio.core.PixelPitch.acrossBars(1, app.imageAspect(), p.ix1 - p.ix0, p.iy1 - p.iy0);
                scale = LinePairAnalyzer.pixelEstimate(result,spec,across);
                estimatedPixelMm = scale.pitch / across;
                // An unavailable estimate (NaN) already carries the reason, e.g. conflicting labels.
                if (!Double.isNaN(estimatedPixelMm) &&
                        (!MainFrame.validPixelUm(estimatedPixelMm * 1000) || estimatedPixelMm <= 0)) {
                    estimatedPixelMm = Double.NaN;
                    scale.note = "反推的像素尺寸超出软件可设范围，请核对线组单位和标称频率";
                }
            }
            LinePairAnalyzer.evaluate(result, px, useCtf(), threshold());
            if (scale != null && scale.note != null) result.evalWarnings.add(scale.note);
            result.spec = spec.clone();
            String pw = app.pixelWarning();
            if (pw != null && px > 0) result.evalWarnings.add(pw);
            if (!specUsed.ok()) result.evalWarnings.add(specIgnoredNote());
            result.prov = app.provenance();
        }
        refreshAll();
    }

    // ------------------------------------------------------------------ the card's nominal values (the whole list)

    private static final String SPEC_TIP = "<html>按顺序输入标称频率（lp/mm），用逗号、顿号、分号或空格分隔。<br>"
            + "按 Enter 匹配线组。各项须为正数。未标定时可据此估算像素尺寸。</html>";

    /**
     * The card values in use: the text they come from and what it holds. Typed text is a list being edited, as in
     * the number fields: Enter applies it, so does leaving the field, saving, exporting … (shown in the accent colour
     * until then; Esc brings back the list in use). 1.5.2 applied every keystroke, so typing “7abc” used the list up to
     * “7” on the way, and skipped items it could not read without a word.
     * <p>
     * Text with an item that is no positive number (“2abc”, “0”, “Infinity”) is never applied, not even its readable
     * part: it stays in the field, outlined in red, the analysis goes on with the list in use, and saving, exporting …
     * stop at it. Only a project or the settings of an earlier version can bring text in use that has such items: then
     * they are named in the field (outlined in yellow), in the result's warnings and in the exports.
     */
    private String specApplied = "";
    private LinePairAnalyzer.Spec specUsed = LinePairAnalyzer.readSpec("");
    private boolean settingSpec;

    /** the field holds typed text that is not in use yet (Enter would apply it, or it cannot be applied) */
    boolean specPending() { return specField != null && !specField.getText().equals(specApplied); }

    /** typed text that cannot be applied: an item of it is no positive number */
    private boolean specInvalid() { return specPending() && !LinePairAnalyzer.readSpec(specField.getText()).ok(); }

    /** puts text in use without asking (a project, the settings, tests): it shows in the field as it is */
    void setSpecApplied(String text) {
        String t = text == null ? "" : text;
        settingSpec = true;
        try { if (!specField.getText().equals(t)) specField.setText(t); } finally { settingSpec = false; }
        // as the field holds it: a line break of a hand-edited project becomes a space there (and would never match)
        specApplied = specField.getText();
        specUsed = LinePairAnalyzer.readSpec(specApplied);
        app.prefs.put("lpSpec", specApplied);
        markSpec();
    }

    private void specTyped() {
        if (!settingSpec) markSpec();
    }

    /**
     * applies the typed list when every item of it is a positive number (as Enter would); false — nothing changed —
     * when an item is not. Nothing typed: true.
     */
    boolean commitSpec() {
        if (!specPending()) return true;
        String text = specField.getText();
        LinePairAnalyzer.Spec s = LinePairAnalyzer.readSpec(text);
        if (!s.ok()) { markSpec(); return false; }
        specApplied = text;
        specUsed = s;
        app.prefs.put("lpSpec", text);
        markSpec();
        reevaluate();
        return true;
    }

    /** Enter: applies the list; text that cannot be applied stays, with the full explanation in the status line */
    private void specEnter() {
        if (commitSpec()) return;
        app.setStatus(specPendingProblem() + "。仍按" + specInUseText() + "计算。按 Esc 撤销输入。");
        UIManager.getLookAndFeel().provideErrorFeedback(specField);
    }

    /** Esc: the text in use comes back */
    private void undoSpec() {
        if (!specPending()) return;
        setSpecField(specApplied);
        app.setStatus("已撤销「标称值」里的输入，仍按" + specInUseText() + "计算");
    }

    private void setSpecField(String t) {
        settingSpec = true;
        try { specField.setText(t); } finally { settingSpec = false; }
        markSpec();
    }

    /** "「标称值」里的「2abc」不是有效的数值" for the typed text that is not in use */
    private String specPendingProblem() {
        LinePairAnalyzer.Spec s = LinePairAnalyzer.readSpec(specField.getText());
        return "「标称值」里" + (s.problems.size() == 1 ? "的" : "") + s.problemText();
    }

    /** "正在使用的列表「1, 1.5, 2」" / "正在使用的列表（空）" */
    private String specInUseText() {
        String v = specUsed.valuesText();
        return "正在使用的列表" + (v.isEmpty() ? "（空）" : "「" + v + "」");
    }

    /** the result's warning for text in use with items that are no positive number (a project of 1.5.2 …) */
    private String specIgnoredNote() {
        int n = specUsed.values.length;
        return "标称值里" + (specUsed.problems.size() == 1 ? "的" : "") + specUsed.problemText() + "，没有采用："
                + (n == 0 ? "没有可用的标称值" : "按其余 " + n + " 个值（" + specUsed.valuesText() + "）对齐");
    }

    /** colour, outline and tooltip of the field for its text */
    private void markSpec() {
        if (specField == null) return;
        boolean pending = specPending(), invalid = specInvalid();
        String outline = invalid ? "error" : !pending && !specUsed.ok() ? "warning" : null;
        specField.putClientProperty("JComponent.outline", outline);
        Color fg = invalid ? Theme.errFg() : pending ? Theme.accent() : UIManager.getColor("TextField.foreground");
        if (fg != null) specField.setForeground(pending ? new Color(fg.getRGB(), true) : fg);
        String body = SPEC_TIP.substring(6, SPEC_TIP.length() - 7);
        String tip = invalid ? "<html><b>" + PendingInput.esc(specPendingProblem() + "，没有采用") + "</b>：仍按" + PendingInput.esc(specInUseText())
                        + "计算；改正后按回车采用，或按 Esc 撤销<br>" + body + "</html>"
                : pending ? "<html><b>" + PendingInput.PENDING_TIP.replace("（", "</b>（") + "<br>" + body + "</html>"
                : !specUsed.ok() ? "<html><b>" + PendingInput.esc(specIgnoredNote()) + "</b><br>改正或删掉这些项后按回车采用<br>" + body + "</html>"
                : SPEC_TIP;
        if (!tip.equals(specField.getToolTipText())) specField.setToolTipText(tip);
        specField.repaint();
    }

    /**
     * before saving, exporting …: false when the field holds typed text that cannot be applied — the message names
     * the items, the first one is selected in the field. A valid typed list is applied afterwards ({@link #commitSpec}).
     */
    boolean checkSpec(String action) {
        if (!specInvalid()) return true;
        String msg = specPendingProblem() + "。请修正后再" + action + "，或按 Esc 恢复为" + specInUseText() + "。";
        app.setStatus(msg);
        JOptionPane.showMessageDialog(app, "<html><div style='width:380px'>" + PendingInput.esc(msg) + "</div></html>",
                "输入无效", JOptionPane.WARNING_MESSAGE);
        specField.requestFocusInWindow();
        LinePairAnalyzer.Spec s = LinePairAnalyzer.readSpec(specField.getText());
        if (!s.problemSpans.isEmpty()) specField.select(s.problemSpans.get(0)[0], s.problemSpans.get(0)[1]);
        return false;
    }

    /**
     * leaving the mode: a typed list is applied when it can be, text that cannot be is dropped (the list in use comes
     * back); what was dropped, or null
     */
    String settleSpec() {
        if (commitSpec()) return null;
        String note = specPendingProblem() + "，没有采用，框里恢复为正在使用的列表";
        setSpecField(specApplied);
        return note;
    }

    /** the analysis is replaced: typed text that is not in use is dropped */
    void discardSpec() { if (specPending()) setSpecField(specApplied); }

    /**
     * a project's list in use (just restored): what to tell about it — items that are no positive number, and when
     * 1.5.2 and earlier read the text otherwise (full-width digits, "1e1" …); null when there is nothing to tell
     */
    String specRestoreNote(String savedBy) {
        List<String> l = new ArrayList<String>();
        if (!specUsed.ok()) l.add(specIgnoredNote());
        double[] old = LinePairAnalyzer.parseSpec152(specApplied);
        if (savedBefore153(savedBy) && !java.util.Arrays.equals(old, specUsed.values)) {
            boolean folded = !resstudio.core.Numbers.fold(specApplied).equals(specApplied), lenient = false;
            for (int[] sp : specUsed.problemSpans) {           // an item 1.5.2 took for a number ("1e1", "Infinity", "2.5f")
                try { lenient |= Double.parseDouble(specApplied.substring(sp[0], sp[1]).trim()) > 0; } catch (NumberFormatException no) { /* skipped then too */ }
            }
            List<String> why = new ArrayList<String>();
            if (folded) why.add("那时不认全角数字和中文句号");
            if (lenient) why.add("那时把「1e1」「Infinity」这类写法也当成数");
            l.add("标称值按现在的规则读出 " + specUsed.values.length + " 个值（1.5.2 及以前读出 " + old.length + " 个"
                    + (why.isEmpty() ? "" : "：" + String.join("，", why)) + "），结果可能因此与保存时不同");
        }
        return l.isEmpty() ? null : String.join("。", l);
    }

    private void manualGroup(double a, double b) {
        if (result == null) return;
        String dropped = settleNominalEdit();   // the rows move: a value being typed belongs to the group it was typed for
        String dropNote = dropped == null ? "" : "；" + dropped;
        double px = px();
        double conv = px > 0 ? px : 1;
        Group g = LinePairAnalyzer.groupInRange(result, a / conv, b / conv);
        if (g == null) { app.setStatus("峰谷不足。请至少选中两峰一谷或两谷一峰" + dropNote); return; }
        selections.remember(selectionSnapshot());
        edits.add(edit("add", a / conv, b / conv, Double.NaN));
        // the new group may replace the locked reference: the lock moves to it when it is the same spot of the card
        // (as when a project replays this edit), otherwise the reference goes back to the automatic choice
        String lockNote = "";
        if (refLock != null && !resolveRefLock()) { refLock = null; lockNote = "；手动指定的 CTF 参照组被这一组替换，已改回自动选择"; }
        reevaluate();
        app.setStatus("已手动添加一组：" + fmtFreq(g.freq) + " " + unit() + "，" + g.lines + " 条线" + lockNote + dropNote);
    }

    private void deleteGroup(Group g) {
        if (result == null) return;
        String dropped = settleNominalEdit();   // the rows move: a value being typed belongs to the group it was typed for
        if (dropped != null) app.setStatus(dropped);
        if (!result.groups.contains(g)) return;
        selections.remember(selectionSnapshot());
        edits.add(edit("delete", g.centre(), g.freqCyc, Double.NaN));
        result.groups.remove(g);
        if (g.refLocked) refLock = null;
        reevaluate();
    }

    // ------------------------------------------------------------------ manual edits (kept for projects)

    /**
     * the user's changes to the automatic grouping since the profile was last computed, in order: groups marked on
     * the profile ("add": start, end in profile pixels), groups deleted and nominal values typed into the table
     * (identified by centre and measured frequency). A project replays them after computing the same profile again.
     */
    private final List<java.util.Map<String, Object>> edits = new ArrayList<java.util.Map<String, Object>>();

    // Failed matches still carry settings that can become applicable at a different width.
    private final java.util.Set<java.util.Map<String, Object>> unmatched =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private static java.util.Map<String, Object> edit(String op, double a, double b, double value) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("op", op);
        m.put("a", a);
        m.put("b", b);
        if (!Double.isNaN(value) || "nominal".equals(op)) m.put("value", value);
        return m;
    }

    /**
     * the group at centre c (profile pixels) with measured frequency f (cycles/pixel), null when there is none: first
     * the same spot and frequency (within 2 %), as when a project computes the same profile again. Failing that, the
     * group whose extent covers c with a frequency within 15 %: another width, frame … can add or drop an extremum at
     * an end of a group, and move the measured frequency of a short, weak group by several percent (the sample card's
     * 6 lp/mm group: 0.295 at 30 px, 0.327 at 200 px). Groups do not overlap, so the extent says which one it is; the
     * frequency only rules out a different structure found at the same spot.
     */
    private Group findGroup(double c, double f) {
        Group best = null;
        double bd = Double.MAX_VALUE;
        for (Group g : result.groups) {
            double d = Math.abs(g.centre() - c);
            if (d <= Math.max(1.0, 0.1 * (g.endPos - g.startPos)) && Math.abs(g.freqCyc / f - 1) < 0.02 && d < bd) { best = g; bd = d; }
        }
        if (best != null) return best;
        for (Group g : result.groups) {
            double d = Math.abs(g.centre() - c);
            if (c >= g.startPos && c <= g.endPos && Math.abs(g.freqCyc / f - 1) < 0.15 && d < bd) { best = g; bd = d; }
        }
        return best;
    }

    /** an edit recorded for group g: its spot lies in g, or it finds g (also one recorded at another width or frame) */
    private boolean editOf(java.util.Map<String, Object> e, Group g) {
        double a = resstudio.io.Json.num(e, "a"), b = resstudio.io.Json.num(e, "b");
        return a >= g.startPos && a <= g.endPos || result != null && findGroup(a, b) == g;
    }

    /**
     * applies saved edits to the freshly computed groups; returns how many could not be applied. Those stay in the
     * list all the same (and are saved with a project): another width or frame may fit them again, and nothing the
     * user did is lost by trying one (1.5.2 review)
     */
    private int replay(List<Object> saved) {
        int failed = 0;
        if (saved == null) return 0;
        List<double[]> removed = new ArrayList<double[]>();     // groups deleted so far: start, end, frequency
        for (Object o : saved) {
            java.util.Map<String, Object> e = resstudio.io.Json.obj(o);
            String op = resstudio.io.Json.str(e, "op");
            double a = resstudio.io.Json.num(e, "a"), b = resstudio.io.Json.num(e, "b");
            double v = resstudio.io.Json.num(e, "value");
            boolean ok = false;
            if ("add".equals(op)) {
                ok = result != null && LinePairAnalyzer.groupInRange(result, a, b) != null;
            } else if ("delete".equals(op)) {
                Group g = result == null ? null : findGroup(a, b);
                if (g != null) {
                    removed.add(new double[]{g.startPos, g.endPos, g.freqCyc});
                    result.groups.remove(g);
                    if (g.refLocked) refLock = null;
                    ok = true;
                } else {                                     // the same group deleted again (at another width): done already
                    for (double[] r : removed) ok |= a >= r[0] && a <= r[1];
                }
            } else if ("nominal".equals(op)) {
                Group g = result == null ? null : findGroup(a, b);
                if (g != null) {
                    g.nominalLpMm = v;
                    g.nominalByUser = !Double.isNaN(v);
                    ok = true;
                }
            } else { failed++; continue; }               // not an edit this version knows
            java.util.Map<String, Object> entry = edit(op, a, b, "nominal".equals(op) ? v : Double.NaN);
            if (!ok) { failed++; unmatched.add(entry); }
            edits.add(entry);
        }
        return failed;
    }

    /** makes g the CTF reference (or, if it already is the chosen one, goes back to the automatic choice) */
    private void toggleReference(Group g) {
        if (result == null) return;
        selections.remember(selectionSnapshot());
        boolean was = g.refLocked;
        for (Group o : result.groups) o.refLocked = false;
        if (was) { refLock = null; app.setStatus("已恢复自动选择 CTF 参照组（最低频的可信组）"); }
        else {
            g.refLocked = true;
            double[] c = imagePos(result.profile, g.centre());
            refLock = new double[]{c[0], c[1], g.freqCyc};
            app.setStatus("CTF 参照组 · " + fmtFreq(g.freq) + " " + unit());
        }
        reevaluate();
    }

    // ------------------------------------------------------------------ display

    private String unit() { return result != null && result.lpUnits ? "lp/mm" : "cycles/pixel"; }

    private String fmtFreq(double f) {
        if (Double.isNaN(f)) return "—";
        return resstudio.core.Numbers.decimal(f, result != null && result.lpUnits ? (f >= 10 ? 1 : 2) : 3);
    }

    private static String fmt(double v, int d) { return Double.isNaN(v) ? "—" : resstudio.core.Numbers.decimal(v, d); }

    private String fmtGray(double v) {
        if (Double.isNaN(v)) return "—";
        boolean integer = app.img != null && app.img.bitDepth() != 32 && app.img.bitDepth() != 24;
        return integer ? String.format(Locale.US, Math.abs(v) >= 1000 ? "%.0f" : "%.1f", v) : String.format(Locale.US, "%.4g", v);
    }

    private void refreshAll() {
        refreshResults();
        refreshGroups();
        refreshProfileChart();
        refreshCtfChart();
        if (tableModel != null) tableModel.fireTableDataChanged();
        app.viewer.repaint();
    }

    private String limitCaption() {
        if (result == null || Double.isNaN(result.limit)) return "分辨率判定";
        if (result.limitIsRange) return "分辨率区间";
        if (result.limitType == LinePairAnalyzer.LIMIT_BETWEEN) return "阈值交点";
        if (result.limitType == LinePairAnalyzer.LIMIT_ESTIMATE_NEXT) return "估计交点";
        return "分辨率下限";
    }

    private void refreshResults() {
        updateHistory();
        warnBox.removeAll();
        critLabel.setText(criterion());
        tLimit.setCaption(limitCaption());
        if (result != null && !result.groups.isEmpty()) {
            String u = unit();
            String sub;
            String ratio = result.gapRatioText();
            switch (result.limitType) {
                case LinePairAnalyzer.LIMIT_BETWEEN: sub = result.limitIsRange ? "相邻组频率比 " + ratio : "相邻组线性插值"; break;
                case LinePairAnalyzer.LIMIT_LOWER_UNKNOWN: sub = "高频组对比度不可用"; break;
                case LinePairAnalyzer.LIMIT_LOWER: sub = "未识别更高频组"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NOT_COVERED: sub = "剖面覆盖不足"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NYQUIST: sub = "下一组接近奈奎斯特"; break;
                case LinePairAnalyzer.LIMIT_LOWER_MODULATED: sub = "下一组仍有峰谷"; break;
                case LinePairAnalyzer.LIMIT_LOWER_ONE_GROUP: sub = "下一组位置未知"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NOISE: sub = "噪声过高"; break;
                case LinePairAnalyzer.LIMIT_ESTIMATE_NEXT: sub = fmtFreq(result.nextNominal) + " 组未分辨"; break;
                default: sub = "无达标组";
            }
            tLimit.set(Double.isNaN(result.limit) ? "—" : result.limitDisplay(), Double.isNaN(result.limit) ? "" : u, sub);
            tLimit.setToolTipText(result.limitText(u).isEmpty() ? null : "<html><div style='width:360px'>" + result.limitText(u) + "</div></html>");
            tHighest.set(fmtFreq(result.highestPassing), Double.isNaN(result.highestPassing) ? "" : u,
                    Double.isNaN(result.highest) ? "无有效线组" : "最高识别 " + fmtFreq(result.highest) + " " + u);
            tHighest.setToolTipText("最高达标组满足 " + criterion() + "。最高识别组仅要求通过分组检查。");
            tCount.set(String.valueOf(result.groups.size()), "组", String.format(Locale.US, "剖面噪声 σ = %s", fmtGray(result.noise)));
            Group ref = result.reference;
            tRef.set(ref == null ? "—" : fmt(ref.contrast * 100, 1), ref == null ? "" : "%", ref == null ? "" : (ref.refLocked ? "手动参照 · " : "自动参照 · ") + fmtFreq(ref.freq) + (result.lpUnits ? " lp/mm" : " c/p"));
            if (!Double.isNaN(estimatedPixelMm)) warnBox.add(estimateBox());
            String nx = fmtFreq(result.nextNominal) + " " + u;
            String detail = result.limitText(u);
            String advice = "";
            switch (result.limitType) {
                case LinePairAnalyzer.LIMIT_ESTIMATE_NEXT:
                    advice = "区间 " + fmtFreq(result.limitLow) + "–" + nx
                            + (result.limitIsRange ? "。组距过大，仅报区间。" : "。假设下一组" + (useCtf() ? " CTF" : "对比度") + " ≈ 0。")
                            + "请核对下一组位置。";
                    break;
                case LinePairAnalyzer.LIMIT_BETWEEN:
                    if (result.limitIsRange) advice = "相邻组频率比 " + ratio + " 超过 " + LinePairAnalyzer.DENSE_RATIO + "，仅报区间。";
                    break;
                case LinePairAnalyzer.LIMIT_LOWER_UNKNOWN: advice = "存在负灰度值，请改用 CTF 判定。"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NOT_COVERED: advice = "请延长剖面，使其完整覆盖 " + nx + " 组。"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NYQUIST: advice = nx + " 组接近奈奎斯特频率，采样相位可能掩盖调制。"; break;
                case LinePairAnalyzer.LIMIT_LOWER_MODULATED: advice = "下一组位置仍有峰谷，请在剖面图中核对分组。"; break;
                case LinePairAnalyzer.LIMIT_LOWER_ONE_GROUP: advice = "有效频率不足，无法定位下一组。"; break;
                case LinePairAnalyzer.LIMIT_LOWER_NOISE: advice = "识别门限接近判定阈值。请增大线宽或使用多帧平均。"; break;
                default: break;
            }
            if (!advice.isEmpty()) warnBox.add(MainFrame.info(advice));
            if (!detail.isEmpty()) warnBox.add(MainFrame.details("判定依据", detail));
            Profile pr = result.profile;
            if (pr.viewAngleDeg != 0)
                warnBox.add(MainFrame.info(String.format(Locale.US, "显示旋转 %.2f°。沿条纹法线投影原始像素，采样间隔 %s 像素，无插值。",
                        Math.abs(pr.viewAngleDeg), pr.binPx < 1 ? "0.5" : "1")));
            if (app.nonSquare() && result.lpUnits)
                warnBox.add(MainFrame.info(String.format(Locale.US, "非方形像素（宽 %s × 高 %s µm）：剖面上每个像素对应垂直于条纹方向的 %s µm，频率按这个间距换算%s",
                        MainFrame.fmtUm(app.pixelMm()), MainFrame.fmtUm(app.pixelMm() * app.pixelAspect()), MainFrame.fmtUm(px()),
                        Math.abs(Math.sin(2 * Math.atan2(pr.iy1 - pr.iy0, pr.ix1 - pr.ix0))) > 0.1 ? "（剖面斜着画时，按剖面在屏幕上与条纹垂直换算）" : "")));
            int excluded = 0;
            for (Group g : result.groups) if (g.excluded()) excluded++;
            if (excluded > 0)
                warnBox.add(MainFrame.info(excluded + " 组频率顺序异常，已排除。请检查混叠或误识别。"));
            for (String w : result.allWarnings()) warnBox.add(MainFrame.note(w, false));
            String ca = app.img == null ? null : app.img.colorAssumptionNote();
            if (ca != null) warnBox.add(MainFrame.info(ca));
            if (!result.lpUnits && Double.isNaN(estimatedPixelMm))
                warnBox.add(MainFrame.note("未标定，单位为 cycles/pixel。可输入像素尺寸或用标称值标定。", false));
            resultCards.show(resultBody, "result");
        } else if (error != null || (result != null && result.groups.isEmpty())) {
            errPanel.removeAll();
            String msg = error != null ? error : result.warnings.isEmpty() ? "未识别到线组" : result.warnings.get(0);
            errPanel.add(MainFrame.note(msg, true), BorderLayout.NORTH);
            resultCards.show(resultBody, "error");
        } else {
            resultCards.show(resultBody, "empty");
        }
        warnBox.revalidate();
        resultBody.revalidate();
        resultBody.repaint();
    }

    private JComponent estimateBox() {
        JPanel p = new JPanel(new BorderLayout(8, 0)) {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                Theme.hq(g);
                g.setColor(Theme.alpha(Theme.accent(), Theme.dark ? 50 : 24));
                g.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight() - 6, 10, 10));
                g.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(8, 10, 14, 8));
        JLabel l = new JLabel(String.format(Locale.US, "<html>按标称值反推像素宽度 ≈ <b>%.6g µm</b></html>", estimatedPixelMm * 1000));
        l.setFont(Theme.font(Font.PLAIN, 12f));
        p.add(l, BorderLayout.CENTER);
        JButton use = Widgets.button("采用", null);
        use.addActionListener(e -> app.setPixelUm(estimatedPixelMm * 1000, MainFrame.PX_CARD));
        p.add(use, BorderLayout.EAST);
        p.setAlignmentX(0);
        return p;
    }

    private Color groupColor(int i) {
        if (result != null && i < result.groups.size() && result.groups.get(i).excluded()) return Theme.muted();
        return GROUP_COLORS[i % GROUP_COLORS.length];
    }

    private void refreshGroups() {
        groupList.removeAll();
        int n = result == null ? 0 : result.groups.size();
        String indicator = useCtf() ? "CTF" : "对比度";
        groupCount.setText(n == 0 ? "" : n + " 组  ·  " + unit() + "  ·  " + indicator);
        if (n == 0) {
            groupList.add(Widgets.muted("<html><div style='line-height:1.5'>可在灰度剖面图中拖选并添加线组。</div></html>"));
        } else {
            int i = 0;
            for (final Group g : result.groups) {
                JPanel row = new JPanel(new BorderLayout(8, 0));
                row.setOpaque(false);
                row.setBorder(new EmptyBorder(2, 0, 2, 0));
                row.setAlignmentX(0);
                JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
                left.setOpaque(false);
                left.add(EdgeMode.dot(groupColor(i)));
                JLabel idx = Widgets.muted("#" + (i + 1));
                left.add(idx);
                row.add(left, BorderLayout.WEST);
                boolean nominal = !Double.isNaN(g.nominalLpMm) && result.lpUnits;
                String basis = nominal ? "标称" : "实测";
                String state = g.excluded() ? "已排除" : g.manual ? "手动" : basis;
                JLabel name = new JLabel(fmtFreq(g.freq) + "  " + state);
                if (g.excluded()) name.setForeground(Theme.warnFg());
                double level = useCtf() ? g.ctf : g.contrast;
                String decision = g.excluded() ? "已排除" : !Double.isFinite(level) ? "无法判定"
                        : level >= threshold() ? "达标" : "未达标";
                String value = Double.isFinite(level) ? fmt(level * 100, 2) + "%" : "—";
                String tip = "<html>" + basis + "频率 " + fmtFreq(g.freq) + " " + unit()
                        + (nominal ? " · 实测 " + fmtFreq(g.freqCyc / px()) + " " + unit() : "")
                        + "<br>" + indicator + " " + value + " · " + decision + "（" + criterion() + "）"
                        + "<br>" + g.lines + " 条线 · 峰值 " + fmtGray(g.meanMax) + " · 谷值 " + fmtGray(g.meanMin)
                        + (Double.isFinite(g.snr) ? String.format(Locale.US, "<br>峰谷差为噪声的 %.1f 倍", g.snr) : "")
                        + (g.noteText().isEmpty() ? "" : "<br>" + MainFrame.esc(g.noteText())) + "</html>";
                name.setToolTipText(tip);
                row.add(name, BorderLayout.CENTER);
                JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
                right.setOpaque(false);
                JLabel val = Widgets.muted(value);
                val.setToolTipText(tip);
                val.getAccessibleContext().setAccessibleDescription(indicator + " " + value + " · " + decision);
                right.add(val);
                Widgets.FlatButton pin = Widgets.toolButton("pin", g.refLocked ? "恢复自动选择 CTF 参照组"
                        : "设为 CTF 参照组（默认取最低频的有效组）", 24);
                pin.setMargin(new Insets(2, 2, 2, 2));
                pin.setActive(g.refLocked);
                pin.addActionListener(e -> toggleReference(g));
                right.add(pin);
                JButton del = Widgets.toolButton("close", "删除线组", 24);
                del.setMargin(new Insets(2, 2, 2, 2));
                del.addActionListener(e -> deleteGroup(g));
                right.add(del);
                row.add(right, BorderLayout.EAST);
                row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
                groupList.add(row);
                i++;
            }
        }
        groupList.revalidate();
        groupList.repaint();
    }

    private void refreshProfileChart() {
        ChartPanel ch = profileChart;
        ch.clear();
        double px = px();
        boolean mm = px > 0;
        ch.setLabels(mm ? "位置 (mm)" : "位置 (pixel)", "灰度值");
        ch.setFormats(mm ? "%.3f" : "%.1f", "%.1f");
        if (result == null) {
            ch.setRange(0, 1, 0, 1);
            ch.setEmptyText(app.img == null ? "等待线对卡图像" : tool == ImageViewer.TOOL_LINE ? "等待剖面线" : "等待线对选区");
            ch.repaint();
            return;
        }
        Profile p = result.profile;
        double conv = mm ? px : 1;
        double[] x = new double[p.pos.length];
        for (int i = 0; i < x.length; i++) x[i] = p.pos[i] * conv;
        int i = 0;
        for (Group g : result.groups) {
            Color c = groupColor(i);
            ch.addBand(new ChartPanel.Band(g.startPos * conv, g.endPos * conv, Theme.alpha(c, Theme.dark ? 40 : 28), fmtFreq(g.freq)));
            i++;
        }
        ch.addSeries(new ChartPanel.Series("灰度值", x, p.val, Theme.accent(), 1.6f, false));
        i = 0;
        for (Group g : result.groups) {
            List<double[]> pts = new ArrayList<double[]>();
            for (LinePairAnalyzer.Extremum e : g.extrema) pts.add(new double[]{e.idx < p.pos.length ? p.pos[e.idx] * conv : e.pos * conv, e.val});
            double[] ex = new double[pts.size()], ey = new double[pts.size()];
            for (int k = 0; k < ex.length; k++) { ex[k] = pts.get(k)[0]; ey[k] = pts.get(k)[1]; }
            ch.addSeries(new ChartPanel.Series("峰谷", ex, ey, groupColor(i), 1.5f, false).markers(false, 6.5f).quiet());
            i++;
        }
        double[] yr = ch.autoY(x[0], x[x.length - 1]);
        double pad = (yr[1] - yr[0]) * 0.10;
        ch.setRange(x[0], x[x.length - 1], yr[0], yr[1] + pad);
        ch.setHint("拖选添加线组");
        ch.setLegend(false);
        ch.repaint();
    }

    private void refreshCtfChart() {
        ChartPanel ch = ctfChart;
        if (critBox == null) return;
        ch.clear();
        boolean lp = result != null ? result.lpUnits : app.pixelMm() > 0;
        double px = px();
        String metric = useCtf() ? "CTF" : "对比度";
        tabCtf.setText(metric + " 曲线");
        List<EdgeMode.Curve> overlays = showEdge.isSelected() ? app.edge.curves() : Collections.emptyList();
        ch.setLabels(lp ? "空间频率 (lp/mm)" : "空间频率 (cycles/pixel)",
                metric + (showColtman.isSelected() || !overlays.isEmpty() ? " / MTF" : ""));
        ch.setFormats(lp ? "%.2f" : "%.3f", "%.3f");
        double xmax = 0;
        double ymax = 1.1;
        if (result != null && !result.groups.isEmpty()) {
            List<Group> gs = new ArrayList<Group>();
            List<Group> alias = new ArrayList<Group>();
            for (Group g : result.groups) (g.excluded() ? alias : gs).add(g);
            Collections.sort(gs, new Comparator<Group>() { public int compare(Group a, Group b) { return Double.compare(a.freq, b.freq); } });
            double[] f = new double[gs.size()], v = new double[gs.size()], m = new double[gs.size()];
            for (int i = 0; i < f.length; i++) {
                f[i] = gs.get(i).freq;
                v[i] = useCtf() ? gs.get(i).ctf : gs.get(i).contrast;
                m[i] = gs.get(i).mtfColtman;
                xmax = Math.max(xmax, f[i]);
                if (!Double.isNaN(v[i])) ymax = Math.max(ymax, v[i] * 1.08);
            }
            ch.addSeries(new ChartPanel.Series(useCtf() ? "线对卡 CTF" : "线对卡对比度", f, v, Theme.accent(), 2.2f, false).markers(true, 8f));
            if (showColtman.isSelected()) ch.addSeries(new ChartPanel.Series("Coltman 换算 MTF", f, m, new Color(0xAE3EC9), 1.8f, true).markers(true, 6f));
            if (!alias.isEmpty()) {
                double[] af = new double[alias.size()], av = new double[alias.size()];
                for (int i = 0; i < af.length; i++) { af[i] = alias.get(i).freq; av[i] = useCtf() ? alias.get(i).ctf : alias.get(i).contrast; }
                ChartPanel.Series s = new ChartPanel.Series("未计入（疑似混叠 / 误识别）", af, av, Theme.muted(), 1.5f, false).markers(false, 7f);
                s.tooltip = false;
                ch.addSeries(s);
            }
        }
        int index=1;
        for(CardRecord row:history) if(row.visible && row.matches(useCtf(),lp) && row.frequency.length>0) {
            ch.addSeries(new ChartPanel.Series(row.legend(),row.frequency,row.modulation,
                    Theme.SERIES[index++%Theme.SERIES.length],1.55f,false).markers(false,6));
            for(double x:row.frequency)xmax=Math.max(xmax,x);
            for(double y:row.modulation)ymax=Math.max(ymax,y*1.08);
        }
        if (!overlays.isEmpty()) {
            for (EdgeMode.Curve c : overlays) {
                double cp = c.pixelMm > 0 ? c.pixelMm : px;
                if (lp && cp <= 0) continue;
                // up to that measurement's own Nyquist frequency
                int n = 0;
                while (n < c.freqCyc.length && c.freqCyc[n] <= 0.5 + 1e-9) n++;
                double[] x = new double[n], y = new double[n];
                for (int i = 0; i < n; i++) { x[i] = lp ? c.freqCyc[i] / cp : c.freqCyc[i]; y[i] = c.mtf[i]; }
                String nm = lp && !(c.pixelMm > 0) ? c.name + "（按当前像素尺寸换算）" : c.name;
                ChartPanel.Series s = new ChartPanel.Series(nm, x, y, c.color, c.current ? 1.8f : 1.5f, c.current);
                ch.addSeries(s);
            }
        }
        double nyq = lp ? (px > 0 ? 0.5 / px : Double.NaN) : 0.5;
        if (xmax <= 0) xmax = Double.isNaN(nyq) ? 1 : nyq;
        double xr = xmax * 1.15;
        if (!Double.isNaN(nyq) && nyq < 2.2 * xmax) xr = Math.max(xr, nyq * 1.04);
        if (!Double.isNaN(nyq)) ch.addMarker(new ChartPanel.Marker(nyq, "奈奎斯特 " + resstudio.core.Numbers.decimal(nyq, 2)));
        ch.addHRef(new ChartPanel.HRef(threshold(), "阈值 " + thresholdText(), true));
        ch.setRange(0, xr, 0, Math.min(ymax, 2.0));
        ch.setEmptyText("暂无线组数据");
        ch.repaint();
    }

    // ------------------------------------------------------------------ image overlay

    @Override void paintOverlay(Graphics2D g, ImageViewer v) {
        if (result == null) return;
        Profile p = result.profile;
        Theme.hq(g);
        double[] n = p.normal();
        double half = Math.max(3, p.width * v.getScale() / 2);
        g.setFont(Theme.font(Font.BOLD, 11f));
        FontMetrics fm = g.getFontMetrics();
        int i = 0;
        List<Rectangle2D> placed = new ArrayList<Rectangle2D>();
        for (Group gr : result.groups) {
            Point2D a = p.at(gr.startPos), b = p.at(gr.endPos);
            double ax = v.sx(a.getX()), ay = v.sy(a.getY()), bx = v.sx(b.getX()), by = v.sy(b.getY());
            Path2D band = new Path2D.Double();
            band.moveTo(ax + n[0] * half, ay + n[1] * half);
            band.lineTo(bx + n[0] * half, by + n[1] * half);
            band.lineTo(bx - n[0] * half, by - n[1] * half);
            band.lineTo(ax - n[0] * half, ay - n[1] * half);
            band.closePath();
            Color c = groupColor(i);
            g.setColor(Theme.alpha(c, 70));
            g.fill(band);
            g.setColor(c);
            g.setStroke(new BasicStroke(1.4f));
            g.draw(band);
            i++;
            // The bands remain visible even when a narrow view has no room for all labels.
            String s = fmtFreq(gr.freq);
            if (s.contains(".")) s = s.replaceFirst("0+$", "").replaceFirst("\\.$", "");
            int tw = fm.stringWidth(s) + 8, th = fm.getHeight();
            Rectangle2D label = placeLabel(placed, (ax+bx)/2, (ay+by)/2, n, half, tw, th, v.getWidth(), v.getHeight());
            if (label == null) continue;
            double cx = label.getCenterX(), cy = label.getCenterY();
            RoundRectangle2D box = new RoundRectangle2D.Double(cx - tw / 2.0, cy - th / 2.0, tw, th, 6, 6);
            g.setColor(new Color(20, 22, 26, 200));
            g.fill(box);
            g.setColor(Color.WHITE);
            g.drawString(s, (float) (cx - tw / 2.0 + 4), (float) (cy - th / 2.0 + fm.getAscent()));
        }
    }

    /** Use at most two staggered rows. Never draw a final overlapping or clipped fallback label. */
    static Rectangle2D placeLabel(List<Rectangle2D> placed, double x, double y, double[] normal, double half,
                                  int tw, int th, int width, int height) {
        double nx = normal[0], ny = normal[1];
        if (ny < 0 || ny == 0 && nx < 0) { nx = -nx; ny = -ny; }
        double distance = Math.abs(nx)*tw/2 + Math.abs(ny)*th/2;
        for (int row=0; row<2; row++) {
            double off=half+5+distance+row*(2*distance+4);
            double cx=x-nx*off, cy=y-ny*off;
            Rectangle2D r = new Rectangle2D.Double(cx-tw/2.0-2, cy-th/2.0-1, tw+4, th+2);
            if (r.getMinX()<1 || r.getMaxX()>width-1 || r.getMinY()<1 || r.getMaxY()>height-1) continue;
            boolean hit = false;
            for (Rectangle2D q : placed) if (q.intersects(r)) { hit = true; break; }
            if (!hit) { placed.add(r); return r; }
        }
        return null;
    }

    // ------------------------------------------------------------------ export

    @Override void fillExportMenu(JPopupMenu m) {
        JMenuItem a = new JMenuItem("灰度剖面数据（CSV）");
        a.addActionListener(e -> exportCsv(true));
        JMenuItem b = new JMenuItem("线对分组结果（CSV）");
        b.addActionListener(e -> exportCsv(false));
        JMenuItem c = new JMenuItem("当前图表（PNG 图片）");
        c.addActionListener(e -> exportPng());
        JMenuItem s = new JMenuItem("复制结果摘要");
        s.addActionListener(e -> copySummary());
        a.setEnabled(result != null);
        b.setEnabled(result != null && !result.groups.isEmpty());
        s.setEnabled(result != null && !result.groups.isEmpty());
        m.add(a); m.add(b); m.addSeparator(); m.add(c); m.add(s);
        JMenuItem cards = new JMenuItem("线对测量历史（CSV）…");
        cards.setEnabled(!history.isEmpty());
        cards.addActionListener(e -> CardHistoryDialog.export(app,history));
        m.add(cards);
    }

    private void exportCsv(boolean profile) {
        if (!app.commitPendingEdits("导出")) return;
        if (result == null) return;
        File f = app.chooseSave(profile ? "导出灰度剖面" : "导出线对分组结果", app.exportName(true, profile ? "灰度剖面" : "线对分组", ".csv"), ".csv");
        if (f == null) return;
        try {
            if (profile) Exporter.profileCsv(f, result, px(), app.imageName(), app.naming.labels(true));
            else Exporter.groupsCsv(f, result, px(), app.imageName(), criterion(), app.naming.labels(true));
            app.setStatus("已导出 " + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(app, "导出失败：" + ex.getMessage(), "导出失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exportPng() {
        if (!app.commitPendingEdits("导出图表")) return;
        ChartPanel ch = tabCtf.isSelected() ? ctfChart : profileChart;
        if (ch.isEmpty()) { app.setStatus("暂无可导出的曲线"); return; }
        File f = app.chooseSave("导出图表", app.exportName(true, tabCtf.isSelected() ? "CTF" : "灰度剖面", ".png"), ".png");
        if (f == null) return;
        try {
            ExportFiles.png(f, ch.toImage(900, 560, 2.0, chartCaption()));
            app.setStatus("已导出 " + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(app, "导出失败：" + ex.getMessage(), "导出失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * lines under the exported chart: the line-pair result, and on the CTF chart also every slanted-edge curve drawn
     * on it, each with its own image, pixel size, status and warnings
     */
    List<String> chartCaption() {
        List<String> cap = new ArrayList<String>();
        if (result != null) {
            cap.addAll(Exporter.lpCaption(result, px(), app.imageName(), criterion()));
            String labels = app.naming.labels(true).describe();
            if (!labels.isEmpty()) cap.add(1, labels);
        }
        if (tabCtf.isSelected()) for(CardRecord r:history)
            if(r.visible && r.matches(useCtf(),result!=null?result.lpUnits:app.pixelMm()>0) && r.frequency.length>0)
                cap.add(r.legend()+" · "+r.image+" · "+r.frame+" · "+r.limit+" "+r.unit+" · "+r.kind+" · 参照 "+r.reference+" "+r.unit+"  "+r.notes);
        if (tabCtf.isSelected() && showEdge.isSelected()) {
            boolean lp = result != null ? result.lpUnits : app.pixelMm() > 0;
            List<EdgeMode.Curve> cs = new ArrayList<EdgeMode.Curve>();
            for (EdgeMode.Curve c : app.edge.curves()) if (!(lp && c.pixelMm <= 0 && px() <= 0)) cs.add(c);
            if (!cs.isEmpty()) {
                cap.add("叠加的刃边 MTF 曲线（" + cs.size() + " 条，【】里是图例名称）：");
                for (EdgeMode.Curve c : cs) {
                    boolean conv = lp && !(c.pixelMm > 0);
                    cap.addAll(Exporter.curveCaption(conv ? c.name + "（按当前像素尺寸换算）" : c.name, c.result, c.image, conv, c.source));
                    if (!c.labels.isEmpty()) cap.add("　" + c.labels);
                }
            }
        }
        return cap.isEmpty() ? null : cap;
    }

    @Override void copySummary() {
        if (!app.commitPendingEdits("复制结果摘要")) return;
        if (result == null || result.groups.isEmpty()) { app.setStatus("暂无可复制的结果"); return; }
        String names = app.naming.labels(true).describe();
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(
                (names.isEmpty() ? "" : names + "\n") + Exporter.lpSummary(result, px(), app.imageName(), criterion())), null);
        app.setStatus("已复制结果摘要");
    }

    // ------------------------------------------------------------------ table

    private class GroupTableModel extends AbstractTableModel {
        final String[] cols = {"#", "位置 (px)", "实测频率", "标称 (lp/mm)", "线条数", "峰值灰度", "谷值灰度", "峰谷差", "对比度", "CTF", "MTF 估算", "备注"};
        public int getRowCount() { return result == null ? 0 : result.groups.size(); }
        public int getColumnCount() { return cols.length; }
        public String getColumnName(int c) { return cols[c]; }
        public boolean isCellEditable(int r, int c) { return c == 3; }
        public Object getValueAt(int r, int c) {
            Group g = result.groups.get(r);
            double px = px();
            switch (c) {
                case 0: return r + 1;
                case 1: return fmt(g.startPos, 0) + "–" + fmt(g.endPos, 0);
                case 2: return result.lpUnits ? fmt(g.freqCyc / px, 3) + " lp/mm" : fmt(g.freqCyc, 4) + " c/p";
                case 3: return Double.isNaN(g.nominalLpMm) ? "" : g.nominalByUser
                        ? java.math.BigDecimal.valueOf(g.nominalLpMm).stripTrailingZeros().toPlainString()
                        : "≈ " + fmt(g.nominalLpMm, g.nominalLpMm >= 10 ? 1 : 2);
                case 4: return g.lines;
                case 5: return fmtGray(g.meanMax);
                case 6: return fmtGray(g.meanMin);
                case 7: return fmtGray(g.swing);
                case 8: return fmt(g.contrast * 100, 1) + "%";
                case 9: return fmt(g.ctf * 100, 1) + "%";
                case 10: return Double.isNaN(g.mtfColtman) ? "—" : fmt(g.mtfColtman * 100, 1) + "%";
                default: return g.noteText();
            }
        }
        public void setValueAt(Object v, int r, int c) {
            if (c != 3 || result == null) return;
            Group g = result.groups.get(r);
            String s = PendingInput.normalize(String.valueOf(v).replace("≈", ""));
            if (s.isEmpty()) { g.nominalLpMm = Double.NaN; g.nominalByUser = false; }
            else {
                double d = parseNominal(s);
                if (Double.isNaN(d)) { app.setStatus("标称值请输入正数（lp/mm），例如 2.5"); return; }
                g.nominalLpMm = d;
                g.nominalByUser = true;
            }
            // the newest edit of a group replaces older values and deletions of it (also those recorded at another
            // width that do not fit now): labelling a group that was deleted at another width keeps it
            selections.remember(selectionSnapshot());
            final Group target = g;
            edits.removeIf(e -> ("nominal".equals(e.get("op")) || "delete".equals(e.get("op"))) && editOf(e, target));
            edits.add(edit("nominal", g.centre(), g.freqCyc, g.nominalByUser ? g.nominalLpMm : Double.NaN));
            reevaluate();
        }
    }

    /**
     * Edits the nominal value of a group. Enter applies the text, Esc drops it; until then it shows in the accent
     * colour. Text that is no positive number is outlined in red and stays in the cell for correction (1.5.1 dropped
     * it on Enter with a note in the status line). Saving, exporting … apply the text first (see
     * {@link MainFrame#commitPendingEdits}).
     */
    private final class NominalEditor extends DefaultCellEditor {
        final JTextField tf;
        private String start = "";

        NominalEditor() {
            super(new JTextField());
            tf = (JTextField) getComponent();
            tf.setName("Table.editor");                 // drawn as a cell editor, like the table's own
            tf.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { mark(); }
                public void removeUpdate(DocumentEvent e) { mark(); }
                public void changedUpdate(DocumentEvent e) {}
            });
        }

        String text() { return tf.getText().trim(); }

        /** something was typed: the text is not the value the cell showed */
        boolean changed() { return !tf.getText().equals(start); }

        /** null, or why the text cannot be a nominal value ("不是有效的数值"); empty = no nominal value for the group */
        String problem() {
            String s = PendingInput.normalize(text().replace("≈", ""));
            return s.isEmpty() ? null : resstudio.core.Numbers.notPositive(s);
        }

        private void mark() {
            String p = problem();
            boolean pending = changed();
            tf.putClientProperty("JComponent.outline", p != null ? "error" : null);
            Color fg = p != null ? Theme.errFg() : pending ? Theme.accent() : UIManager.getColor("TextField.foreground");
            if (fg != null) tf.setForeground(fg);
            tf.setToolTipText(p != null ? "<html><b>" + PendingInput.esc("「" + resstudio.core.Numbers.shorten(text()) + "」" + p) + "</b>。请修正后按 Enter，或按 Esc 撤销。</html>"
                    : pending ? "<html><b>" + PendingInput.PENDING_TIP.replace("（", "</b>（") + "</html>" : null);
        }

        @Override public Component getTableCellEditorComponent(JTable t, Object value, boolean selected, int row, int column) {
            Component c = super.getTableCellEditorComponent(t, value, selected, row, column);
            start = tf.getText();
            mark();
            return c;
        }

        @Override public boolean stopCellEditing() {
            String p = changed() ? problem() : null;
            if (p != null) {                            // stays in the cell with the text, as a spinner keeps text it cannot apply
                mark();
                app.setStatus(nominalName() + "「" + resstudio.core.Numbers.shorten(text()) + "」" + p + "。请修正后按 Enter，或按 Esc 撤销。");
                UIManager.getLookAndFeel().provideErrorFeedback(tf);
                return false;
            }
            return super.stopCellEditing();
        }
    }

    /**
     * a nominal value typed into the data table (normalized text): lp/mm above 0, otherwise NaN — a plain decimal
     * number, as in the spinners and the card's list (no exponent, no Java suffixes like 2.5d)
     */
    static double parseNominal(String s) { return resstudio.core.Numbers.positive(s); }

    /** "数据表第 3 组的标称值": the cell being edited */
    private String nominalName() { return "数据表第 " + (table.getEditingRow() + 1) + " 组的标称值"; }

    private NominalEditor nominalEditor() {
        return table != null && table.isEditing() && table.getCellEditor() instanceof NominalEditor ? (NominalEditor) table.getCellEditor() : null;
    }

    /**
     * a nominal value being typed into the data table: applied when it is a number, dropped otherwise (also when
     * nothing was typed, so an estimated value does not become the user's). Returns what was dropped, or null.
     */
    String settleNominalEdit() {
        NominalEditor ne = nominalEditor();
        if (ne == null) return null;
        if (!ne.changed()) { ne.cancelCellEditing(); return null; }
        String p = ne.problem();
        if (p == null) { ne.stopCellEditing(); return null; }
        String note = nominalName() + "「" + resstudio.core.Numbers.shorten(ne.text()) + "」" + p + "，未应用";
        ne.cancelCellEditing();
        return note;
    }

    /** the project was saved by 1.5.2 or earlier ("Resolution Studio 1.5.2"; no version at all: older still) */
    static boolean savedBefore153(String app) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?").matcher(app == null ? "" : app);
        if (!m.find()) return true;
        int[] v = {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), m.group(3) == null ? 0 : Integer.parseInt(m.group(3))}, ref = {1, 5, 3};
        for (int i = 0; i < 3; i++) if (v[i] != ref[i]) return v[i] < ref[i];
        return false;
    }

    /** a nominal value typed into the data table and not applied yet */
    boolean nominalEditPending() { NominalEditor ne = nominalEditor(); return ne != null && ne.changed(); }

    /** the analysis is replaced, or the groups are detected again: a value being typed has no group any more */
    void cancelNominalEdit() {
        if (table != null && table.isEditing()) table.getCellEditor().cancelCellEditing();
    }

    /**
     * before saving, exporting …: false when the nominal value being typed cannot be applied — the message names the
     * cell, the data table is shown and the cell keeps its text and the focus
     */
    boolean checkNominalEdit(String action) {
        NominalEditor ne = nominalEditor();
        if (ne == null || !ne.changed() || ne.problem() == null) return true;
        int row = table.getEditingRow();
        String msg = nominalName() + "「" + resstudio.core.Numbers.shorten(ne.text()) + "」" + ne.problem() + "。请修正后再" + action + "，或按 Esc 撤销。";
        app.setStatus(msg);
        selectTab(2);
        table.scrollRectToVisible(table.getCellRect(row, 3, true));
        JOptionPane.showMessageDialog(app, "<html><div style='width:380px'>" + PendingInput.esc(msg) + "</div></html>",
                "输入无效", JOptionPane.WARNING_MESSAGE);
        ne.tf.requestFocusInWindow();
        ne.tf.selectAll();
        return false;
    }

    // ------------------------------------------------------------------ project

    /**
     * everything of this mode a project keeps: tool, line / rectangle (coordinates of this mode's view; the view angle
     * is kept by the main window), parameters, the CTF reference, the manual edits and the result's key figures
     */
    java.util.Map<String, Object> captureState() { return captureState(false); }

    private static double r3(double v) { return Math.round(v * 1000) / 1000.0; }

    /** @param light for finding unsaved changes: without display choices and the computed result, and no side effects */
    java.util.Map<String, Object> captureState(boolean light) {
        Line2D.Double ln = line;
        Rectangle rc = rect;
        if (onViewer && !app.calibrating()) { if (tool == ImageViewer.TOOL_LINE) ln = app.viewer.getLine(); else rc = app.viewer.getRoi(); }
        if (!light) { line = ln; rect = rc; }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("tool", tool == ImageViewer.TOOL_LINE ? "line" : "rect");
        if (ln != null) {
            List<Object> l = new ArrayList<Object>();
            if (light) { l.add(r3(ln.x1)); l.add(r3(ln.y1)); l.add(r3(ln.x2)); l.add(r3(ln.y2)); }   // a view turned and back differs in the last bits
            else { l.add(ln.x1); l.add(ln.y1); l.add(ln.x2); l.add(ln.y2); }
            m.put("line", l);
        }
        m.put("rect", resstudio.io.ProjectIO.rect(rc));
        m.put("width", lineWidth);
        m.put("sensitivity", sensBox.getSelectedIndex());
        m.put("criterion", useCtf() ? "ctf" : "contrast");
        m.put("threshold", ((Number) thrSpin.getValue()).doubleValue());
        // the list in use (typed text not in use is no part of the analysis), full-width forms as plain ASCII: 1.5.2 and
        // earlier read the same list from it (they read nothing of １，１．５)
        m.put("spec", resstudio.core.Numbers.fold(specApplied));
        if (!light) {
            m.put("coltman", showColtman.isSelected());
            m.put("showEdge", showEdge.isSelected());
            m.put("tab", tabProfile.isSelected() ? 0 : tabCtf.isSelected() ? 1 : 2);
        }
        if (refLock != null) m.put("refLock", refLock.clone());
        if (light) {
            // the groups the edits lead to, not their history: a value typed and cleared again is no change
            List<Object> gs = new ArrayList<Object>();
            if (result != null) for (Group g : result.groups)
                gs.add(String.format(Locale.US, "%.4f|%.4f|%s|%b|%b|%b", g.startPos, g.endPos, Double.isNaN(g.nominalLpMm) ? "-" : Double.toString(g.nominalLpMm),
                        g.nominalByUser, g.manual, g.refLocked));
            m.put("groups", gs);
            if (!unmatched.isEmpty()) {
                List<Object> deferred = new ArrayList<>();
                for (java.util.Map<String,Object> e : edits) if (unmatched.contains(e)) deferred.add(e);
                if (!deferred.isEmpty()) m.put("unmatched", deferred);
            }
            return m;
        }
        m.put("edits", new ArrayList<Object>(edits));   // also those that do not fit the current groups (see replay)
        if (result != null) {
            java.util.Map<String, Object> c = new java.util.LinkedHashMap<String, Object>();
            c.put("groups", result.groups.size());
            c.put("limit", result.limit);
            c.put("limitLow", result.limitLow);
            c.put("limitHigh", result.limitHigh);
            c.put("limitType", result.limitType);
            c.put("limitText", result.limitDisplay() + (result.lpUnits ? " lp/mm" : " c/p"));
            c.put("status", Exporter.lpStatus(result));
            if (result.reference != null) {
                c.put("referenceFreqCyc", result.reference.freqCyc);
                c.put("referenceLocked", result.reference.refLocked);
            }
            double[] ctf = new double[result.groups.size()];
            for (int i = 0; i < ctf.length; i++) ctf[i] = result.groups.get(i).ctf;
            c.put("ctf", ctf);
            m.put("current", c);
        }
        return m;
    }

    private List<Object> pendingEdits;

    /** takes over a project's state (the image is open when withImage); computed later by {@link #recomputeAfterRestore()} */
    void restoreState(java.util.Map<String, Object> m, boolean withImage) {
        pendingEdits = null;
        if (m == null) return;
        tool = "rect".equals(resstudio.io.Json.str(m, "tool")) ? ImageViewer.TOOL_RECT : ImageViewer.TOOL_LINE;
        app.prefs.putInt("lpTool", tool);
        toolLine.setSelected(tool == ImageViewer.TOOL_LINE);
        toolRect.setSelected(tool == ImageViewer.TOOL_RECT);
        lineWidth = Math.max(1, resstudio.io.Json.integer(m, "width", lineWidth));
        widthSpin.setValue(lineWidth);
        widthSpin.setEnabled(tool == ImageViewer.TOOL_LINE);
        int sens = resstudio.io.Json.integer(m, "sensitivity", 1);
        sensBox.setSelectedIndex(Math.max(0, Math.min(SENS.length - 1, sens)));
        critBox.setSelectedIndex("contrast".equals(resstudio.io.Json.str(m, "criterion")) ? 1 : 0);
        double thr = resstudio.io.Json.num(m, "threshold", 10);
        thrSpin.setValue(Math.max(1.0, Math.min(90.0, thr)));
        String spec = resstudio.io.Json.str(m, "spec");
        setSpecApplied(spec == null ? "" : spec);
        showColtman.setSelected(resstudio.io.Json.bool(m, "coltman", showColtman.isSelected()));
        showEdge.setSelected(resstudio.io.Json.bool(m, "showEdge", showEdge.isSelected()));
        int tab = resstudio.io.Json.integer(m, "tab", 0);
        (tab == 1 ? tabCtf : tab == 2 ? tabTable : tabProfile).setSelected(true);
        showTab();
        double[] l = resstudio.io.Json.nums(m, "line");
        line = withImage && finite(l, 4) ? new Line2D.Double(l[0], l[1], l[2], l[3]) : null;
        rect = withImage ? resstudio.io.ProjectIO.rect(m, "rect") : null;
        double[] rl = resstudio.io.Json.nums(m, "refLock");
        refLock = withImage && finite(rl, 3) && rl[2] > 0 ? rl : null;
        pendingEdits = withImage ? resstudio.io.Json.list(m, "edits") : null;
        result = null; error = null; estimatedPixelMm = Double.NaN;
        // MainFrame installs the restored, possibly rotated canvas before activating this mode.
        // Until then, neither read nor clamp the selection against the previous canvas.
        onViewer = false;
        refreshAll();
    }

    private static boolean finite(double[] a, int n) {
        if (a == null || a.length != n) return false;
        for (double v : a) if (Double.isNaN(v) || Double.isInfinite(v)) return false;
        return true;
    }

    /** the user's reference lock could not be placed on the restored groups (reported by the main window) */
    boolean refLockLost;

    /**
     * computes the restored profile, replays the manual edits and only then places the reference lock (it may sit on
     * a group that a replayed edit marked by hand); returns how many edits could not be applied
     */
    int recomputeAfterRestore() {
        List<Object> pe = pendingEdits;
        pendingEdits = null;
        double[] lock = refLock;
        refLockLost = false;
        refLock = null;                       // placed after the edits, not on the automatic groups
        recompute();
        int failed = pe == null || pe.isEmpty() ? 0 : replay(pe);
        if (lock != null && result != null) {
            refLock = lock;
            if (!resolveRefLock()) { refLock = null; refLockLost = true; }
        }
        reevaluate();
        return failed;
    }

    /** "" when the result computed again matches the one saved in the project, otherwise what differs */
    String compareWithSaved(java.util.Map<String, Object> m) {
        java.util.Map<String, Object> c = resstudio.io.Json.obj(m, "current");
        if (c == null) return "";
        if (result == null) return "线对卡：保存时有结果，现在没有算出结果" + (error != null ? "（" + error + "）" : "");
        String was = resstudio.io.Json.str(c, "limitText"), now = result.limitDisplay() + (result.lpUnits ? " lp/mm" : " c/p");
        int g0 = resstudio.io.Json.integer(c, "groups", -1);
        List<String> diff = new ArrayList<String>();
        if (!(now.equals(was) && resstudio.io.Json.integer(c, "limitType", -1) == result.limitType && sameNum(resstudio.io.Json.num(c, "limit"), result.limit)))
            diff.add("极限分辨率 " + was + " → " + now);
        if (g0 != result.groups.size()) diff.add("组数 " + g0 + " → " + result.groups.size());
        // the reference group and every group's CTF (a different reference changes them all, not always the limit)
        double rf = resstudio.io.Json.num(c, "referenceFreqCyc");
        boolean rl = resstudio.io.Json.bool(c, "referenceLocked", false);
        if (!Double.isNaN(rf) && (result.reference == null || !sameNum(rf, result.reference.freqCyc) || rl != result.reference.refLocked))
            diff.add("CTF 参照组" + (rl ? "（手动指定）" : "") + "不同");
        double[] ctf = resstudio.io.Json.nums(c, "ctf");
        if (ctf != null && ctf.length == result.groups.size()) {
            int n = 0;
            for (int i = 0; i < ctf.length; i++) if (!sameNum(ctf[i], result.groups.get(i).ctf)) n++;
            if (n > 0) diff.add(n + " 组的 CTF 不同");
        }
        if (diff.isEmpty()) return "";
        return "线对卡 " + String.join("，", diff);
    }

    private static boolean sameNum(double a, double b) { return Double.isNaN(a) && Double.isNaN(b) || Math.abs(a - b) <= 1e-6 * Math.max(1, Math.abs(a)); }

    List<java.util.Map<String, Object>> editsForTest() { return edits; }
    JSpinner thresholdSpinForTest() { return thrSpin; }
    JSpinner widthSpinForTest() { return widthSpin; }
    JTable tableForTest() { return table; }
    double thresholdForTest() { return ((Number) thrSpin.getValue()).doubleValue(); }
    void setThresholdForTest(double percent) { thrSpin.setValue(percent); }
    void setCriterionForTest(int i) { critBox.setSelectedIndex(i); }
    void setSensitivityForTest(int i) { sensBox.setSelectedIndex(i); }
    Line2D.Double lineForTest() { return line; }
    int lineWidthForTest() { return lineWidth; }
    void deleteGroupForTest(int i) { deleteGroup(result.groups.get(i)); }
    void setNominalForTest(int i, String v) { tableModel.setValueAt(v, i, 3); }

    // used by tests / automation
    void setLineForTest(Line2D l, int width) { importLine(l, width); }
    void selectTab(int i) { (i == 0 ? tabProfile : i == 1 ? tabCtf : tabTable).setSelected(true); showTab(); }
    void setSpec(String s) { specField.setText(s); commitSpec(); }   // as typed, then Enter
    JTextField specFieldForTest() { return specField; }
    String specAppliedForTest() { return specApplied; }
    Result resultForTest() { return result; }
    void setToolForTest(int t) { setTool(t); }
    Result result() { return result; }
    void toggleReferenceForTest(int i) { toggleReference(result.groups.get(i)); }
    void addManualGroupForTest(double a, double b) { manualGroup(a, b); }
}
