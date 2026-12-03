package resstudio.ui;

import resstudio.core.EdgeSnap;
import resstudio.core.ViewTransform;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Locale;

/**
 * 按已知长度标定像素尺寸: the user draws a line along a distance whose real length is known (a plate width,
 * a ruler), types that length, and the pixel size follows. Optionally both ends are moved onto the nearest
 * light/dark boundary (half-height crossing), which makes the reading sub-pixel accurate.
 */
final class CalibrationTool {
    private final MainFrame app;
    private final JDialog dlg;
    private final JLabel lenLabel, resultLabel, currentLabel;
    private final JCheckBox snapBox;
    private final JSpinner mmSpin;
    private final JButton applyBtn;
    private double lengthPx = Double.NaN;
    private boolean snapA, snapB;
    private Line2D.Double raw;           // the line as the user drew it, before the ends were snapped

    CalibrationTool(MainFrame app) {
        this.app = app;
        dlg = new JDialog(app, "按已知长度标定像素尺寸", false);
        dlg.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dlg.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) { app.endCalibration(false); }
        });

        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(new EmptyBorder(16, 18, 14, 18));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = 0; c.gridwidth = 3; c.anchor = GridBagConstraints.WEST; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        JLabel how = new JLabel("<html><div style='width:330px; line-height:1.45'>在图像上沿一段<b>实际长度已知</b>的距离画一条线，"
                + "例如刃边板的宽度或全长、尺子上两条刻度之间，线越长越准。可以拖动端点微调，滚轮放大后更准。"
                + "<div style='margin-top:6px; color:" + Theme.hex(Theme.muted()) + "'>被测物体不贴着探测器时有几何放大，"
                + "得到的是物体所在平面的像素尺寸。</div></div></html>");
        p.add(how, c);

        c.gridy++; c.insets = new Insets(8, 0, 2, 0);
        snapBox = new JCheckBox("端点自动对齐到明暗边界（半灰度处）", app.prefs.getBoolean("calibSnap", true));
        snapBox.setFocusable(false);
        snapBox.setToolTipText("<html>测量物体边界之间的距离（如板宽）时打开：两端各自落在边缘的半灰度处，精度可达亚像素。<br>"
                + "量刻度线中心之类的细线时请关掉。</html>");
        snapBox.addActionListener(e -> { app.prefs.putBoolean("calibSnap", snapBox.isSelected()); remeasure(); });
        p.add(snapBox, c);

        c.gridwidth = 1; c.weightx = 0; c.fill = GridBagConstraints.NONE; c.insets = new Insets(8, 0, 0, 10);
        c.gridy++; c.gridx = 0;
        p.add(new JLabel("测得长度"), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        lenLabel = new JLabel("— 还没有画线");
        p.add(lenLabel, c);

        c.gridy++; c.gridx = 0; c.gridwidth = 1; c.weightx = 0; c.fill = GridBagConstraints.NONE;
        p.add(new JLabel("实际长度"), c);
        c.gridx = 1;
        double mm0 = app.prefs.getDouble("calibMm", 10);
        if (!(mm0 >= 0.001 && mm0 <= 100000)) mm0 = 10;
        mmSpin = new JSpinner(new SpinnerNumberModel(mm0, 0.001, 100000.0, 1.0));
        mmSpin.setEditor(new JSpinner.NumberEditor(mmSpin, "0.###"));
        mmSpin.setPreferredSize(new Dimension(130, mmSpin.getPreferredSize().height));
        // the result follows every keystroke, not only Enter
        JFormattedTextField tf = ((JSpinner.DefaultEditor) mmSpin.getEditor()).getTextField();
        if (tf.getFormatter() instanceof javax.swing.text.DefaultFormatter)
            ((javax.swing.text.DefaultFormatter) tf.getFormatter()).setCommitsOnValidEdit(true);
        PendingInput.watch(mmSpin, "实际长度", "mm");     // keeps applying while typing; text that is no number shows red
        mmSpin.addChangeListener(e -> update());
        p.add(mmSpin, c);
        c.gridx = 2; c.weightx = 1; c.insets = new Insets(8, 6, 0, 0);
        p.add(Widgets.muted("mm"), c);
        c.weightx = 0;

        c.gridy++; c.gridx = 0; c.insets = new Insets(10, 0, 0, 10);
        p.add(new JLabel("像素尺寸"), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        resultLabel = new JLabel("—");
        resultLabel.setFont(Theme.font(Font.BOLD, 16f));
        p.add(resultLabel, c);

        c.gridy++; c.gridx = 1; c.gridwidth = 2; c.insets = new Insets(2, 0, 0, 0);
        double now = app.pixelModel.getNumber().doubleValue();
        currentLabel = Widgets.muted(now > 0 ? "当前设置 " + new java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(now) + " µm（" + app.pixelSourceLabel() + "）" : "当前未设置像素尺寸");
        p.add(currentLabel, c);

        c.gridy++; c.gridx = 0; c.gridwidth = 3; c.insets = new Insets(16, 0, 0, 0); c.anchor = GridBagConstraints.EAST; c.fill = GridBagConstraints.NONE;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Widgets.button("取消", null);
        cancel.addActionListener(e -> app.endCalibration(false));
        applyBtn = Widgets.primary("应用到像素尺寸", null);
        applyBtn.setEnabled(false);
        applyBtn.addActionListener(e -> apply());
        buttons.add(cancel);
        buttons.add(applyBtn);
        p.add(buttons, c);

        dlg.setContentPane(p);
        dlg.getRootPane().setDefaultButton(applyBtn);
        dlg.getRootPane().registerKeyboardAction(e -> app.endCalibration(false),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dlg.setResizable(false);    // before pack(): on Windows a fixed-size frame has different insets
        dlg.pack();
        // over the side panel, so the image stays free for drawing
        Rectangle f = app.getBounds();
        dlg.setLocation(f.x + f.width - dlg.getWidth() - 28, f.y + 110);
    }

    /**
     * 应用到像素尺寸 with the length the field shows. The length applies itself while it is typed; text that is no
     * number (or out of range) never does, and the old length would be used: the button stops and says so instead.
     */
    private void apply() {
        if (!PendingInput.commit(mmSpin)) {
            app.setStatus(PendingInput.message(mmSpin, "应用"));
            PendingInput.complain(dlg, mmSpin, "应用");
            return;
        }
        app.endCalibration(true);
    }

    void show() { dlg.setVisible(true); }
    void dispose() { dlg.dispose(); }
    void toFront() { dlg.toFront(); }

    /** the measured length is valid */
    boolean hasResult() { return !Double.isNaN(lengthPx) && lengthPx > 0; }

    /** pixel size in µm from the current reading */
    double pixelUm() { return ((Number) mmSpin.getValue()).doubleValue() * 1000.0 / lengthPx; }

    String summary() {
        String mm = new java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(((Number) mmSpin.getValue()).doubleValue());
        if (Math.abs(app.imageAspect() - 1) > 0.002)
            return String.format(Locale.US, "像素宽度已设为 %.3f µm，高度按文件的宽高比为 %.3f µm（%s mm ÷ %.2f 个像素宽度）", pixelUm(), pixelUm() * app.imageAspect(), mm, lengthPx);
        return String.format(Locale.US, "像素尺寸已设为 %.3f µm（%s mm ÷ %.2f 像素）", pixelUm(), mm, lengthPx);
    }

    double lengthForTest() { return lengthPx; }
    void setMmForTest(double mm) { mmSpin.setValue(mm); }
    JDialog dialogForTest() { return dlg; }
    JSpinner mmSpinForTest() { return mmSpin; }
    JButton applyButtonForTest() { return applyBtn; }

    void rememberLength() { app.prefs.putDouble("calibMm", ((Number) mmSpin.getValue()).doubleValue()); }

    /** the viewer's line changed (view coordinates): drawn, an end dragged, moved, or cleared */
    void lineChanged(Line2D.Double l, boolean finished) {
        raw = l;
        measure(finished);
    }

    private void measure(boolean finished) {
        Line2D.Double l = raw;
        if (l == null) { lengthPx = Double.NaN; snapA = snapB = false; update(); return; }
        if (finished && snapBox.isSelected()) l = snap(l);
        else {
            snapA = snapB = false;
            if (finished) app.viewer.setLine(l);       // back to the drawn ends if snapping was just switched off
        }
        // in units of the pixel width: the vertical part counts with height / width (1 for square pixels);
        // measured in image coordinates, a straightened view only turns the line
        ViewTransform v = app.view();
        Point2D.Double a = v.toImage(l.x1, l.y1), b = v.toImage(l.x2, l.y2);
        lengthPx = Math.hypot(b.x - a.x, app.imageAspect() * (b.y - a.y));   // the shape the result will be used with
        update();
    }

    /** the snapping option changed: measure the drawn line again */
    private void remeasure() { if (raw != null) measure(true); }

    /** moves both ends onto the nearest boundary along the line, updates the viewer's line */
    private Line2D.Double snap(Line2D.Double l) {
        ViewTransform v = app.view();
        Point2D.Double a = v.toImage(l.x1, l.y1), b = v.toImage(l.x2, l.y2);
        double len = a.distance(b);
        snapA = snapB = false;
        if (len < 4) return l;
        double ux = (b.x - a.x) / len, uy = (b.y - a.y) / len;
        // search range: generous when zoomed out (the click is less precise), never more than a third of the line
        double radius = Math.min(len / 3, Math.max(10, Math.min(40, 10 / app.viewer.getScale())));
        double ta = snapOffset(a, ux, uy, radius, len);
        double tb = snapOffset(b, ux, uy, radius, len);
        if (!Double.isNaN(ta)) { a = new Point2D.Double(a.x + ux * ta, a.y + uy * ta); snapA = true; }
        if (!Double.isNaN(tb)) { b = new Point2D.Double(b.x + ux * tb, b.y + uy * tb); snapB = true; }
        Point2D.Double va = v.toView(a.x, a.y), vb = v.toView(b.x, b.y);
        Line2D.Double out = new Line2D.Double(va, vb);
        app.viewer.setLine(out);
        return out;
    }

    /** boundary offset along the line; a wider search when the step is too blurred for the first range */
    private double snapOffset(Point2D.Double p, double ux, double uy, double radius, double len) {
        if (radius < 3) return Double.NaN;
        double o = EdgeSnap.offset(app.img, p.x, p.y, ux, uy, radius);
        if (Double.isNaN(o) && 2 * radius <= len / 3) o = EdgeSnap.offset(app.img, p.x, p.y, ux, uy, 2 * radius);
        return o;
    }

    private void update() {
        if (!hasResult()) {
            lenLabel.setText("— 还没有画线");
            resultLabel.setText("—");
            applyBtn.setEnabled(false);
            app.viewer.repaint();
            return;
        }
        String how = !snapBox.isSelected() ? "" : snapA && snapB ? "（两端已对齐边界）"
                : snapA ? "（终点没找到明显边界）" : snapB ? "（起点没找到明显边界）" : "（两端都没找到明显边界）";
        lenLabel.setText(String.format(Locale.US, Math.abs(app.imageAspect() - 1) > 0.002 ? "%.2f 个像素宽度" : "%.2f 像素", lengthPx) + how);
        resultLabel.setText(String.format(Locale.US, "%.3f µm", pixelUm()));
        resultLabel.setForeground(Theme.accent());
        applyBtn.setEnabled(true);
        app.viewer.repaint();      // the length label on the line
    }

    /** end marks and the real length next to the line */
    void paint(Graphics2D g, ImageViewer v) {
        Line2D.Double l = v.getLine();
        if (l == null || !hasResult()) return;
        Theme.hq(g);
        double ax = v.sx(l.x1), ay = v.sy(l.y1), bx = v.sx(l.x2), by = v.sy(l.y2);
        double len = Math.hypot(bx - ax, by - ay);
        if (len < 1) return;
        double nx = -(by - ay) / len, ny = (bx - ax) / len;
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0xFFB020));
        for (double[] p : new double[][]{{ax, ay}, {bx, by}})
            g.draw(new Line2D.Double(p[0] - nx * 9, p[1] - ny * 9, p[0] + nx * 9, p[1] + ny * 9));
        String s = new java.text.DecimalFormat("0.###").format(((Number) mmSpin.getValue()).doubleValue()) + " mm";
        g.setFont(Theme.font(Font.BOLD, 12f));
        FontMetrics fm = g.getFontMetrics();
        double cx = (ax + bx) / 2 - nx * 22, cy = (ay + by) / 2 - ny * 22;
        RoundRectangle2D box = new RoundRectangle2D.Double(cx - fm.stringWidth(s) / 2.0 - 7, cy - fm.getHeight() / 2.0 - 2, fm.stringWidth(s) + 14, fm.getHeight() + 4, 8, 8);
        g.setColor(new Color(0xFFB020)); g.fill(box);
        g.setColor(new Color(0x1F2328));
        g.drawString(s, (float) (cx - fm.stringWidth(s) / 2.0), (float) (cy + fm.getAscent() / 2.0 - 1));
    }
}
