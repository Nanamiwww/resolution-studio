package resstudio.ui;

import ij.IJ;
import ij.ImageJ;
import ij.ImagePlus;
import ij.WindowManager;
import ij.gui.Line;
import ij.gui.PolygonRoi;
import ij.gui.Roi;
import resstudio.core.ImageSource;
import resstudio.core.Measurement;
import resstudio.core.Straightener;
import resstudio.core.ViewTransform;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.prefs.Preferences;

/** The Resolution Studio window: header, shared image view, and one analysis mode at a time. */
public class MainFrame extends JFrame {

    public static final String APP = "Resolution Studio";
    public static final String VERSION = "1.6.0";

    final boolean pluginMode;
    final Preferences prefs = Preferences.userRoot().node("resstudio");
    final ImageViewer viewer = new ImageViewer();
    LoadedImage img;
    final SpinnerNumberModel pixelModel;

    final EdgeMode edge;
    final LinePairMode lp;
    private Mode active;

    private JLabel imageInfo, viewerHint, status, cursorInfo, zoomInfo, frameLabel;
    private JPanel frameRow, colorRow;
    private JComboBox<String> frameMode, colorBox;
    private boolean fillingColorBox;
    private JSlider frameSlider;
    private JPanel chartHost;
    private CardLayout chartCards;
    private ClearScroll sideScroll;
    private JToggleButton modeEdgeBtn, modeLpBtn;
    private Widgets.FlatButton themeBtn, straightenBtn;
    private JSplitPane mainSplit, leftSplit;

    // straightened view of the line-pair mode (null = original orientation); edge MTF always uses the original
    private ViewTransform lpView;
    private boolean lpViewChecked;
    /**
     * the line-pair view is the program's own choice (straightened automatically, or not looked at yet), not one the
     * user made with the straighten button: visiting the line-pair mode is then no unsaved change
     */
    private boolean lpViewAuto = true;
    /** the angle the automatic straightening chose for this image (0: none); NaN while it has not run */
    private double autoAngle = Double.NaN;

    private double lpAngle() { return lpView == null ? 0 : lpView.angleDeg; }

    /** after the user changed the line-pair view: a change unless it is the program's own choice again */
    private void userViewChange(double before) {
        if (lpAngle() == before) return;
        lpViewAuto = !Double.isNaN(autoAngle) && lpAngle() == autoAngle;
    }
    private String straightenNote;   // message of the last automatic straightening, for the status line

    // open while the pixel size is being calibrated from a known length (the viewer then belongs to it)
    private CalibrationTool calib;

    // where the pixel size came from: shown at the field, attached to every result and written into exports
    static final int PX_NONE = 0, PX_FILE = 1, PX_MANUAL = 2, PX_CALIB = 3, PX_CARD = 4, PX_INHERITED = 5, PX_CONFIRMED = 6, PX_BATCH = 7,
            PX_DPI = 8, PX_DPI_OK = 9;   // from the file, but given in dots per inch: usually a print / screen resolution
    private int pixelSource = PX_NONE;
    private String inheritedFrom;              // image the inherited value belonged to (null: the last session)
    private String densityNote;                // resolution tag of the current image ("300 dpi" …), null without one
    private double pixelAspect = 1;            // pixel height / width; ≠ 1 only for non-square pixels from a file
    private boolean settingPixel;              // the program, not the user, is changing the value
    private double batchUm = Double.NaN;       // value the user chose for every image without calibration in this run
    private double batchAspect = 1;
    private final List<JSpinner> pixelSpinners = new java.util.ArrayList<JSpinner>();
    private final List<JComponent> pixelConfirms = new java.util.ArrayList<JComponent>();
    private int openSeq;                       // the newest file being opened: earlier ones that finish later are dropped

    /** a project is being opened: the modes do not compute until everything is in place */
    boolean restoring;
    /** the project file this analysis was last saved to or opened from (null: none) */
    private File projectFile;
    /**
     * counts the analyses the window has shown: a new image or an opened project. A project save binds the window to
     * its file only when this did not change while the file was being written
     */
    private int imageGen;

    public MainFrame(boolean pluginMode) {
        super(APP + " · 空间分辨率分析");
        this.pluginMode = pluginMode;
        setIconImages(Icons.appIcons());
        // closing asks first when comparison records would be lost (see requestClose)
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        double um = prefs.getDouble("pixelUm", Preferences.userRoot().node("mtfstudio").getDouble("pixelUm", 0));
        pixelModel = new SpinnerNumberModel(um, 0.0, 100000.0, 1.0);

        edge = new EdgeMode(this);
        lp = new LinePairMode(this);

        JPanel root = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.bg()); g.fillRect(0, 0, getWidth(), getHeight()); }
        };
        root.add(buildHeader(), BorderLayout.NORTH);
        root.add(buildCenter(), BorderLayout.CENTER);
        root.add(buildStatusBar(), BorderLayout.SOUTH);
        setContentPane(root);

        if (um > 0) pixelSource = PX_MANUAL;
        pixelModel.addChangeListener(e -> {
            prefs.putDouble("pixelUm", pixelModel.getNumber().doubleValue());
            if (!settingPixel) {             // typed or stepped by the user: a value for this image, with its own shape
                pixelSource = pixelMm() > 0 ? PX_MANUAL : PX_NONE;
                pixelAspect = imageAspect();
                batchUm = Double.NaN;
            }
            updatePixelState();
            edge.pixelSizeChanged();
            lp.pixelSizeChanged();
        });

        viewer.setListener(new ImageViewer.Listener() {
            public void roiChanged(Rectangle roi, boolean finished) { if (calib == null) active.roiChanged(roi, finished); }
            public void lineChanged(Line2D.Double line, boolean finished) {
                if (calib != null) calib.lineChanged(line, finished); else active.lineChanged(line, finished);
            }
            public void cursorMoved(int x, int y) {
                if (x < 0 || img == null) { cursorInfo.setText(" "); return; }
                ViewTransform v = view();
                if (!v.isIdentity()) {
                    Point2D.Double ip = v.toImage(x + 0.5, y + 0.5);
                    x = (int) Math.floor(ip.x); y = (int) Math.floor(ip.y);
                    if (x < 0 || y < 0 || x >= img.width() || y >= img.height()) { cursorInfo.setText(" "); return; }
                }
                cursorInfo.setText(String.format(Locale.US, "x %d   y %d   值 %s", x, y, fmtValue(img.value(x, y))));
            }
            public void zoomChanged(double s) { zoomInfo.setText(String.format(Locale.US, "缩放 %.0f%%", s * 100)); }
        });
        viewer.setOverlay((g, v) -> { if (calib != null) calib.paint(g, v); else active.paintOverlay(g, v); });

        addWindowListener(new WindowAdapter() {
            public void windowOpened(WindowEvent e) {
                mainSplit.setDividerLocation(Math.max(500, mainSplit.getWidth() - 410));
                leftSplit.setDividerLocation((int) (leftSplit.getHeight() * 0.54));
            }
            public void windowClosing(WindowEvent e) { requestClose(); }
        });
        // "（未保存）" in the title: the analysis is compared with its project file (a few kB, cheap) now and then
        titleTimer = new javax.swing.Timer(700, e -> { if (img != null || projectFile != null) updateTitle(); });
        titleTimer.start();
        installDragAndDrop(root);
        installShortcuts(root);

        setSize(1440, 900);
        setMinimumSize(new Dimension(1080, 680));
        setLocationRelativeTo(null);
        setMode("lp".equals(prefs.get("mode", "edge")) ? lp : edge);
        setStatus("打开一张刃边或线对卡图像开始分析，也可以把文件直接拖进窗口。");
    }

    // ------------------------------------------------------------------ shared helpers for the modes

    /** pixel width in mm (the value in the field); 0 = unknown */
    double pixelMm() { return pixelModel.getNumber().doubleValue() / 1000.0; }

    /** pixel height / width: 1 for square pixels (the usual case); other values only come from a file's calibration */
    double pixelAspect() { return pixelAspect; }

    /** the current image's own pixel shape from its file (1 when the file says nothing) */
    double imageAspect() { return img != null && img.calibratedPixelSizeMm() > 0 ? img.pixelAspect() : 1; }
    boolean nonSquare() { return Math.abs(pixelAspect - 1) > 0.002; }

    /** physical length of one pixel step along the image direction (ux, uy), mm; 0 when the pixel size is unknown */
    double pixelMmAlong(double ux, double uy) { return resstudio.core.PixelPitch.along(pixelMm(), pixelAspect, ux, uy); }

    /** mm across the bars per pixel step of a profile along (ux, uy) drawn perpendicular to the bars on screen */
    double pixelMmAcross(double ux, double uy) { return resstudio.core.PixelPitch.acrossBars(pixelMm(), pixelAspect, ux, uy); }

    /** pixel pitch that turns an edge result from cycles/pixel into lp/mm (along the edge normal; see PixelPitch) */
    double edgePixelMm(boolean horizontalEdge, double slope) {
        return nonSquare() ? resstudio.core.PixelPitch.alongEdgeNormal(pixelMm(), pixelAspect, horizontalEdge, slope) : pixelMm();
    }

    JSpinner pixelSpinner() {
        JSpinner sp = new JSpinner(pixelModel);
        sp.setEditor(new JSpinner.NumberEditor(sp, "0.###"));
        PendingInput.watch(sp, "像素尺寸", "µm");
        pixelSpinners.add(sp);
        updatePixelState();
        return sp;
    }

    /** the unit after the pixel-size spinner, the ruler button of the calibration tool and (for an inherited value) a confirm button */
    JComponent pixelUnit() {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        JLabel u = Widgets.muted("µm");
        u.setAlignmentY(0.5f);
        p.add(u);
        p.add(Box.createHorizontalStrut(4));
        Widgets.FlatButton ruler = Widgets.toolButton("ruler", "按已知长度标定像素尺寸：在图像上沿一段实际长度已知的距离画线，程序算出像素尺寸", 26);
        ruler.setAlignmentY(0.5f);
        ruler.addActionListener(e -> startCalibration());
        p.add(ruler);
        final Widgets.FlatButton ok = Widgets.toolButton("check", "确认沿用这个像素尺寸（本图文件里没有像素尺寸信息，数值来自上一张图像）", 26);
        ok.setAlignmentY(0.5f);
        ok.addActionListener(e -> {
            // a number typed into the field is the user's own value: applied, it needs no confirmation
            if (!commitPendingEdits("确认像素尺寸")) return;
            if (!pixelUnconfirmed()) { setStatus("已采用输入的像素尺寸 " + pixelValueText() + "（" + pixelSourceLabel() + "）"); return; }
            JPopupMenu m = new JPopupMenu();
            String v = fmtUm(pixelMm()) + " µm";
            JMenuItem one = new JMenuItem("确认：这张图像用 " + v);
            one.addActionListener(ev -> confirmPixel(false));
            JMenuItem all = new JMenuItem("确认，并让本次运行中之后打开的无标定图像都用 " + v);
            all.setToolTipText("适合同一台设备、同一放大倍数的一批图像；手动改值、重新标定或关闭软件后恢复逐张确认");
            all.addActionListener(ev -> confirmPixel(true));
            m.add(one); m.add(all);
            m.show(ok, 0, ok.getHeight() + 2);
        });
        p.add(ok);
        pixelConfirms.add(ok);
        updatePixelState();
        return p;
    }

    /** sets the pixel size from the program (file, calibration, card estimate) together with its origin */
    void setPixelUm(double um, int source) {
        double before = pixelModel.getNumber().doubleValue();
        if (source == PX_CALIB || source == PX_CARD) {   // measured on this image: its own shape, and a new decision
            pixelAspect = imageAspect();
            batchUm = Double.NaN;
        }
        settingPixel = true;
        try {
            pixelSource = um > 0 ? source : PX_NONE;
            pixelModel.setValue(Math.max(0, Math.min(100000.0, um)));
        } finally { settingPixel = false; }
        for (JSpinner s : pixelSpinners) PendingInput.discard(s);   // the program's value replaces a number typed without Enter
        if (before == pixelModel.getNumber().doubleValue()) {   // same number: no change event, but the origin changed
            updatePixelState();
            edge.pixelSizeChanged();
            lp.pixelSizeChanged();
        }
    }

    /** the inherited value is right: keep it and stop warning; batch = also for the next images without calibration */
    void confirmPixel(boolean batch) {
        if (pixelSource != PX_INHERITED && pixelSource != PX_DPI) return;
        pixelSource = pixelSource == PX_DPI ? PX_DPI_OK : PX_CONFIRMED;
        batchUm = batch ? pixelModel.getNumber().doubleValue() : Double.NaN;
        batchAspect = pixelAspect;
        updatePixelState();
        edge.pixelSizeChanged();
        lp.pixelSizeChanged();
        setStatus(String.format(Locale.US, batch ? "已确认像素尺寸 %s µm；本次运行中之后打开的无标定图像都用这个值（改动像素尺寸后恢复逐张确认）"
                : "已确认沿用像素尺寸 %s µm", fmtUm(pixelMm())));
    }

    /** the value comes from another image (or the last session, or a dpi tag) and has not been confirmed for this one */
    boolean pixelUnconfirmed() { return (pixelSource == PX_INHERITED || pixelSource == PX_DPI) && pixelMm() > 0; }

    /** the resolution tag the pixel size was taken from: "300 dpi", "每厘米 118.11 像素（相当于 300 dpi）" */
    private String dpiText() {
        if (densityNote != null) return densityNote;
        return new java.text.DecimalFormat("0.#", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(25.4 / pixelMm()) + " dpi";
    }

    /** "139 µm", or "宽 100 × 高 200 µm" for non-square pixels */
    private String pixelValueText() {
        return nonSquare() ? "宽 " + fmtUm(pixelMm()) + " × 高 " + fmtUm(pixelMm() * pixelAspect) + " µm" : fmtUm(pixelMm()) + " µm";
    }

    String pixelSourceLabel() {
        if (!(pixelMm() > 0)) return "未设置";
        switch (pixelSource) {
            case PX_FILE: return "从文件读取";
            case PX_CALIB: return "按已知长度标定";
            case PX_CARD: return "按线对卡标称值反推";
            case PX_INHERITED: return (inheritedFrom != null ? "沿用上一张图像「" + inheritedFrom + "」" : "沿用上次使用的值") + "，未确认";
            case PX_CONFIRMED: return inheritedFrom != null ? "沿用上一张图像，已确认" : "沿用上次使用的值，已确认";
            case PX_BATCH: return Double.isNaN(batchUm) ? "项目保存时已统一确认的值" : "沿用本次运行统一确认的值";   // NaN: restored from a project
            case PX_DPI: return "由文件的分辨率标签 " + dpiText() + " 换算，未确认";
            case PX_DPI_OK: return "由文件的分辨率标签 " + dpiText() + " 换算，已确认";
            default: return "手动输入";
        }
    }

    /** warning attached to results while the pixel size is inherited and unconfirmed (null otherwise) */
    String pixelWarning() {
        if (!pixelUnconfirmed()) return null;
        if (pixelSource == PX_DPI)
            return "像素尺寸 " + pixelValueText() + " 是由文件里的分辨率标签（" + dpiText() + "）换算来的；这类标签通常是打印或屏幕分辨率，不一定是探测器的像素间距。"
                    + "确认无误请点像素尺寸旁的对勾（确认）按钮，否则请改成正确的值";
        return "像素尺寸 " + pixelValueText() + (nonSquare() ? "（非方形像素）" : "") + " 沿用自"
                + (inheritedFrom != null ? "上一张图像「" + inheritedFrom + "」" : "上次使用的设置")
                + "，本图文件里没有像素尺寸信息，还没有确认。换了探测器或放大倍数时 lp/mm 会整体按错误比例换算；确认无误请点像素尺寸旁的对勾（确认）按钮，否则请改成正确的值";
    }

    static String fmtUm(double mm) { return new java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(mm * 1000); }

    /** outline, tooltip and confirm button of every pixel-size field */
    private void updatePixelState() {
        boolean warn = pixelUnconfirmed();
        String tip = "<html>探测器（或成像系统）的像素间距。填 0 时频率以 cycles/pixel 表示。不知道时可以点右边的尺子，按已知长度标定。"
                + "<br>当前来源：" + pixelSourceLabel()
                + (nonSquare() ? String.format(Locale.US, "<br>非方形像素：这里填的是像素宽度，高度 = 宽度 × %.4g（来自文件）。刃边、线对按测量方向换算", pixelAspect) : "")
                + (warn ? "<br><b>本图文件里没有像素尺寸信息，这个值沿用自上一张图像，请确认或改正</b>" : "") + "</html>";
        for (JSpinner s : pixelSpinners) PendingInput.setBase(s, warn ? "warning" : null, tip);   // a typed number adds its own line
        for (JComponent c : pixelConfirms) c.setVisible(warn);
    }

    /** "第 3/10 帧", "10 帧平均", null for a single image */
    String frameNote() {
        if (img == null || img.frames() <= 1) return null;
        return img.isAverage() ? img.frames() + " 帧平均" : "第 " + img.getFrame() + "/" + img.frames() + " 帧";
    }

    /** snapshot of image, frame, value conversion and pixel size for a result */
    resstudio.core.Provenance provenance() {
        return new resstudio.core.Provenance(APP + " " + VERSION, img == null ? null : img.name, frameNote(),
                img == null ? null : img.colorNote, img == null ? null : img.valueNote,
                pixelMm(), pixelAspect, pixelSourceLabel(), pixelUnconfirmed(), img == null ? null : img.colorAssumption());
    }

    // ------------------------------------------------------------------ pixel size from a known length

    boolean calibrating() { return calib != null; }

    void startCalibration() {
        if (img == null) { setStatus("先打开一张图像，再按已知长度标定像素尺寸"); return; }
        if (calib != null) { calib.toFront(); return; }
        CalibrationTool c = new CalibrationTool(this);   // first, so a failure leaves the mode untouched
        active.deactivate();
        viewer.setTool(ImageViewer.TOOL_LINE);
        viewer.setLineWidth(1);
        viewer.setLineArrow(false);
        viewer.setLine(null);
        calib = c;
        viewerHint.setText("标定像素尺寸：沿已知长度画一条线 · 拖动端点微调 · 滚轮放大 · Shift 保持水平 / 垂直 · Esc 清除");
        setStatus("标定像素尺寸：在图像上沿一段实际长度已知的距离画线，再在对话框里填入实际长度");
        calib.show();
        viewer.repaint();
    }

    /** closes the calibration tool; with apply the measured pixel size is taken over */
    void endCalibration(boolean apply) {
        if (calib == null) return;
        CalibrationTool c = calib;
        calib = null;
        boolean take = apply && c.hasResult();
        double um = take ? c.pixelUm() : 0;
        String msg = take ? c.summary() : "已关闭标定，像素尺寸没有改动";
        if (take) c.rememberLength();
        c.dispose();
        viewer.setLineArrow(true);
        viewer.setLine(null);    // the edge mode does not set a line: none of the calibration line may stay behind
        active.activate();       // gives the viewer back to the mode, with its own selection
        refreshHint();
        if (take) setPixelUm(um, PX_CALIB);
        setStatus(msg);
        viewer.repaint();
    }

    void setStatus(String s) {
        status.setText(s);
        status.setToolTipText(s == null || s.trim().isEmpty() ? null : "<html><div style='width:520px'>" + s.replace("<", "&lt;") + "</div></html>");   // the whole text when the line is cut off
    }
    String statusForTest() { return status.getText(); }
    JComboBox<String> colorBoxForTest() { return colorBox; }
    void setFrameForTest(int frame, boolean average) { frameMode.setSelectedIndex(average ? 1 : 0); frameSlider.setValue(frame); frameChanged(); }
    int pixelSourceForTest() { return pixelSource; }
    List<JComponent> pixelConfirmsForTest() { return pixelConfirms; }
    List<JSpinner> pixelSpinnersForTest() { return pixelSpinners; }
    CalibrationTool calibForTest() { return calib; }

    String imageName() { return img == null ? null : img.name; }

    static String fmtValue(double v) {
        if (Double.isNaN(v)) return "—";
        if (v == Math.rint(v) && Math.abs(v) < 1e9) return String.valueOf((long) v);
        return String.format(Locale.US, "%.4g", v);
    }

    static String shortName(String s) {
        if (s == null) return "";
        int dot = s.lastIndexOf('.');
        if (dot > 0) s = s.substring(0, dot);
        return s.length() > 18 ? s.substring(0, 17) + "…" : s;
    }

    String baseName() { return img == null ? "result" : shortName(img.name).replace("…", ""); }

    File chooseSave(String title, String defName, String ext) {
        JFileChooser fc = new JFileChooser(prefs.get("lastSaveDir", prefs.get("lastDir", System.getProperty("user.home"))));
        fc.setDialogTitle(title);
        fc.setSelectedFile(new File(fc.getCurrentDirectory(), defName));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return null;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase().endsWith(ext)) f = new File(f.getParentFile(), f.getName() + ext);
        if (f.exists()) {
            int a = JOptionPane.showConfirmDialog(this, f.getName() + " 已存在，要覆盖吗？", "文件已存在", JOptionPane.YES_NO_OPTION);
            if (a != JOptionPane.YES_OPTION) return null;
        }
        prefs.put("lastSaveDir", f.getParent());
        return f;
    }

    /** amber (warning) or red (error) note box */
    static JComponent note(String text, final boolean error) {
        JLabel l = new JLabel("<html><div style='line-height:1.35'>" + text.replace("<", "&lt;") + "</div></html>");
        l.setFont(Theme.font(Font.PLAIN, 12f));
        l.setForeground(error ? Theme.errFg() : Theme.warnFg());
        JPanel p = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                Theme.hq(g);
                g.setColor(error ? Theme.errBg() : Theme.warnBg());
                g.fill(new java.awt.geom.RoundRectangle2D.Double(0, 0, getWidth(), getHeight() - 6, 10, 10));
                g.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(8, 10, 14, 10));
        p.add(l);
        p.setAlignmentX(0);
        return p;
    }

    /** a neutral (blue) note for information that is not a warning */
    static JComponent info(String text) {
        JLabel l = new JLabel("<html><div style='line-height:1.35'>" + text.replace("<", "&lt;") + "</div></html>") {
            @Override public void updateUI() { super.updateUI(); setForeground(Theme.text()); }
        };
        l.setFont(Theme.font(Font.PLAIN, 12f));
        l.setForeground(Theme.text());
        JPanel p = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                Theme.hq(g);
                g.setColor(Theme.alpha(Theme.accent(), Theme.dark ? 40 : 22));
                g.fill(new java.awt.geom.RoundRectangle2D.Double(0, 0, getWidth(), getHeight() - 6, 10, 10));
                g.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(8, 10, 14, 10));
        p.add(l);
        p.setAlignmentX(0);
        return p;
    }

    /** scroll pane without border or background, also after a theme switch */
    static class ClearScroll extends JScrollPane {
        ClearScroll(Component view) { super(view); clear(); }
        @Override public void updateUI() { super.updateUI(); clear(); }
        private void clear() { setBorder(null); setViewportBorder(null); setOpaque(false); if (getViewport() != null) getViewport().setOpaque(false); }
    }

    static class ClearSplit extends JSplitPane {
        ClearSplit(int orientation, Component a, Component b) { super(orientation, a, b); clear(); }
        @Override public void updateUI() { super.updateUI(); clear(); }
        private void clear() { setBorder(null); setOpaque(false); }
    }

    /** a column that always matches the scroll viewport width */
    static class SideColumn extends JPanel implements Scrollable {
        SideColumn() {
            setOpaque(false);
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(new EmptyBorder(12, 6, 12, 12));
        }
        void addCard(JComponent c) {
            if (getComponentCount() > 0) add(Box.createVerticalStrut(12));
            c.setAlignmentX(0);
            c.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
            add(c);
        }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 16; }
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return r.height; }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }

    static JComponent pad(JComponent c, int t, int l, int b, int r) {
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(t, l, b, r));
        p.add(c);
        return p;
    }

    // ------------------------------------------------------------------ layout

    /**
     * Header bar: name on the left, the mode switch centred in the window, actions on the right.
     * Every control is 32 px high and centred on the same line; one accent button (打开图像),
     * outlined buttons for the two menus, borderless icon buttons behind a divider.
     */
    private JComponent buildHeader() {
        // left: logo + name + one-line description
        JPanel brand = new JPanel();
        brand.setOpaque(false);
        brand.setLayout(new BoxLayout(brand, BoxLayout.X_AXIS));
        brand.add(new JLabel(new ImageIcon(Icons.appIcon(30))));
        brand.add(Box.createHorizontalStrut(10));
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(APP);
        name.setFont(Theme.font(Font.BOLD, 15f));
        JLabel sub = Widgets.muted("空间分辨率分析");
        sub.setFont(Theme.font(Font.PLAIN, 11.5f));
        titles.add(name);
        titles.add(sub);
        brand.add(titles);

        // centre: the two measurement modes
        Widgets.Segmented modes = new Widgets.Segmented(32);
        modeEdgeBtn = modes.add("刃边 MTF", "edge", true);
        modeLpBtn = modes.add("线对卡", "bars", false);
        modeEdgeBtn.setToolTipText("刃边法计算 MTF（Ctrl+1）");
        modeLpBtn.setToolTipText("线对卡：灰度剖面、各组对比度与极限分辨率（Ctrl+2）");
        modeEdgeBtn.addActionListener(e -> setMode(edge));
        modeLpBtn.addActionListener(e -> setMode(lp));

        // right: actions | help, theme
        JPanel actions = new JPanel();
        actions.setOpaque(false);
        actions.setLayout(new BoxLayout(actions, BoxLayout.X_AXIS));
        Widgets.FlatButton open = new Widgets.FlatButton("打开图像", "open", Widgets.FlatButton.PRIMARY, false, 32);
        open.setToolTipText("打开图像或项目（Ctrl+O），也可以把文件直接拖进窗口");
        open.addActionListener(e -> chooseFile());
        final Widgets.FlatButton proj = new Widgets.FlatButton("项目", "project", Widgets.FlatButton.SECONDARY, true, 32);
        proj.setToolTipText("把整个分析（图像、像素尺寸、选区、参数、手动修改、对比记录）保存为项目文件，以后打开即可恢复");
        proj.addActionListener(e -> projectMenu().show(proj, 0, proj.getHeight() + 4));
        final Widgets.FlatButton ijBtn = new Widgets.FlatButton("ImageJ", "imagej", Widgets.FlatButton.SECONDARY, true, 32);
        ijBtn.setToolTipText("与经典 ImageJ 互通：预处理后再导入分析");
        ijBtn.addActionListener(e -> imageJMenu().show(ijBtn, 0, ijBtn.getHeight() + 4));
        final Widgets.FlatButton exp = new Widgets.FlatButton("导出", "export", Widgets.FlatButton.SECONDARY, true, 32);
        exp.setToolTipText("导出数据、图表或结果摘要");
        exp.addActionListener(e -> {
            if (!commitPendingEdits("导出")) return;    // the menu then offers what the applied numbers give
            JPopupMenu m = new JPopupMenu();
            active.fillExportMenu(m);
            m.show(exp, 0, exp.getHeight() + 4);
        });
        Widgets.FlatButton help = Widgets.toolButton("help", "使用说明", 32);
        help.addActionListener(e -> showHelp());
        themeBtn = Widgets.toolButton(Theme.dark ? "sun" : "moon", "切换深色 / 浅色主题", 32);
        themeBtn.addActionListener(e -> toggleTheme());
        actions.add(open);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(proj);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(ijBtn);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(exp);
        actions.add(Box.createHorizontalStrut(12));
        actions.add(Widgets.vDivider(20));
        actions.add(Box.createHorizontalStrut(8));
        actions.add(help);
        actions.add(Box.createHorizontalStrut(2));
        actions.add(themeBtn);

        JPanel h = new JPanel(new HeaderLayout(brand, modes, actions)) {
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.card()); g.fillRect(0, 0, getWidth(), getHeight()); }
            @Override public void updateUI() { super.updateUI(); setBorder(new HeaderBorder()); }
        };
        h.setBorder(new HeaderBorder());
        h.add(brand);
        h.add(modes);
        h.add(actions);
        return h;
    }

    private static class HeaderBorder extends javax.swing.border.CompoundBorder {
        HeaderBorder() { super(new MatteBorder(0, 0, 1, 0, Theme.cardBorder()), new EmptyBorder(10, 14, 10, 12)); }
    }

    /** left block, a middle block centred in the window (pushed aside if space runs out), right block; all vertically centred */
    private static class HeaderLayout implements LayoutManager {
        private final Component left, center, right;
        HeaderLayout(Component left, Component center, Component right) { this.left = left; this.center = center; this.right = right; }
        public void addLayoutComponent(String name, Component c) {}
        public void removeLayoutComponent(Component c) {}
        public Dimension preferredLayoutSize(Container p) {
            Insets in = p.getInsets();
            Dimension l = left.getPreferredSize(), c = center.getPreferredSize(), r = right.getPreferredSize();
            return new Dimension(in.left + l.width + 24 + c.width + 24 + r.width + in.right,
                    in.top + Math.max(l.height, Math.max(c.height, r.height)) + in.bottom);
        }
        public Dimension minimumLayoutSize(Container p) { return preferredLayoutSize(p); }
        public void layoutContainer(Container p) {
            Insets in = p.getInsets();
            int h = p.getHeight() - in.top - in.bottom;
            Dimension l = left.getPreferredSize(), c = center.getPreferredSize(), r = right.getPreferredSize();
            left.setBounds(in.left, in.top + (h - l.height) / 2, l.width, l.height);
            int rx = p.getWidth() - in.right - r.width;
            right.setBounds(rx, in.top + (h - r.height) / 2, r.width, r.height);
            int cx = (p.getWidth() - c.width) / 2;
            cx = Math.max(in.left + l.width + 24, Math.min(cx, rx - 24 - c.width));
            center.setBounds(cx, in.top + (h - c.height) / 2, c.width, c.height);
        }
    }

    private JComponent buildCenter() {
        Widgets.Card imageCard = new Widgets.Card(new BorderLayout(0, 10));
        imageCard.setBorder(new EmptyBorder(12, 14, 14, 14));
        JPanel ih = new JPanel(new BorderLayout());
        ih.setOpaque(false);
        JPanel il = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        il.setOpaque(false);
        il.add(Widgets.title("图像"));
        imageInfo = Widgets.muted("未打开图像");
        il.add(imageInfo);
        frameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        frameRow.setOpaque(false);
        frameMode = new JComboBox<String>(new String[]{"单帧", "全部帧平均"});
        frameMode.setFocusable(false);
        frameMode.setToolTipText("多帧平均可以显著降低噪声");
        frameSlider = new JSlider(1, 2, 1);
        frameSlider.setFocusable(false);
        frameSlider.setPreferredSize(new Dimension(140, 24));
        frameLabel = Widgets.muted("1/1");
        frameMode.addActionListener(e -> frameChanged());
        frameSlider.addChangeListener(e -> { if (!frameSlider.getValueIsAdjusting()) frameChanged(); else frameLabel.setText(frameSlider.getValue() + "/" + frameSlider.getMaximum()); });
        frameRow.add(Box.createHorizontalStrut(8));
        frameRow.add(frameMode); frameRow.add(frameSlider); frameRow.add(frameLabel);
        frameRow.setVisible(false);
        il.add(frameRow);
        // colour input: how it becomes the gray values that are analysed (only shown when there is a choice)
        colorRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        colorRow.setOpaque(false);
        colorBox = new JComboBox<String>();
        colorBox.setFocusable(false);
        colorBox.setToolTipText("<html>彩色图像怎样变成用于分析的灰度：<br>"
                + "• 按亮度合成：0.299R + 0.587G + 0.114B（ISO 12233 对彩色图像的做法）；多通道图像按各通道的显示颜色合成<br>"
                + "• 只用某个通道：例如多通道的科学图像，只分析其中一个通道<br>"
                + "• 调色板图像按原始数值：颜色序号本身就是数据（灰度数据配了伪彩色显示）<br>"
                + "• 调色板图像按颜色亮度：普通的索引色图片，颜色才是内容<br>"
                + "• 反转灰度查找表：ImageJ 的反转查找表、DICOM MONOCHROME1 按文件里存的原始数值；GIF / PNG / BMP 这类普通图片按显示的灰度<br>"
                + "程序会先自动判断；判断不对时在这里改，选择会写进导出文件</html>");
        colorBox.addActionListener(e -> { if (!fillingColorBox && img != null && colorBox.getSelectedIndex() >= 0) applyColorMode(colorBox.getSelectedIndex()); });
        colorRow.add(Box.createHorizontalStrut(8));
        colorRow.add(Widgets.muted("颜色"));
        colorRow.add(colorBox);
        colorRow.setVisible(false);
        il.add(colorRow);
        ih.add(il, BorderLayout.WEST);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        tools.setOpaque(false);
        JButton fit = Widgets.toolButton("fit", "适应窗口（双击图像空白处）");
        fit.addActionListener(e -> viewer.fit());
        JButton one = Widgets.toolButton("one", "原始大小 1:1");
        one.addActionListener(e -> viewer.actualSize());
        straightenBtn = Widgets.toolButton("rotate", "");
        straightenBtn.addActionListener(e -> toggleStraighten());
        JButton ac = Widgets.toolButton("contrast", "自动对比度（整幅图像）");
        ac.addActionListener(e -> { if (img != null) { img.autoContrast(null); refreshDisplay(false); } });
        JButton rc = Widgets.toolButton("roicontrast", "按选区自动对比度");
        rc.addActionListener(e -> { if (img != null) { img.autoContrast(contrastRegion()); refreshDisplay(false); } });
        tools.add(fit); tools.add(one); tools.add(straightenBtn); tools.add(ac); tools.add(rc);
        updateStraightenButton();
        ih.add(tools, BorderLayout.EAST);
        imageCard.add(ih, BorderLayout.NORTH);
        JPanel vwrap = new JPanel(new BorderLayout()) {
            @Override protected void paintChildren(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                Theme.hq(g2);
                g2.setClip(new java.awt.geom.RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 10, 10));
                super.paintChildren(g2);
                g2.dispose();
            }
        };
        vwrap.setOpaque(false);
        vwrap.add(viewer);
        imageCard.add(vwrap, BorderLayout.CENTER);
        viewerHint = Widgets.muted(" ");
        viewerHint.setFont(Theme.font(Font.PLAIN, 11.5f));
        imageCard.add(viewerHint, BorderLayout.SOUTH);

        chartCards = new CardLayout();
        chartHost = new JPanel(chartCards);
        chartHost.setOpaque(false);
        chartHost.add(edge.chartCard(), "edge");
        chartHost.add(lp.chartCard(), "lp");

        chartHost.setPreferredSize(new Dimension(600, 320));
        chartHost.setMinimumSize(new Dimension(300, 200));
        leftSplit = new ClearSplit(JSplitPane.VERTICAL_SPLIT, pad(imageCard, 12, 12, 6, 6), pad(chartHost, 6, 12, 12, 6));
        leftSplit.setResizeWeight(0.58);
        leftSplit.setContinuousLayout(true);

        sideScroll = new ClearScroll(edge.side());
        sideScroll.getVerticalScrollBar().setUnitIncrement(16);
        sideScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sideScroll.setPreferredSize(new Dimension(392, 200));
        sideScroll.setMinimumSize(new Dimension(340, 200));

        mainSplit = new ClearSplit(JSplitPane.HORIZONTAL_SPLIT, leftSplit, sideScroll);
        mainSplit.setResizeWeight(1.0);
        mainSplit.setContinuousLayout(true);
        return mainSplit;
    }

    /** the region used by "contrast from selection": the rectangle, or the line's bounding box */
    private Rectangle contrastRegion() {
        Rectangle r;
        if (viewer.getTool() == ImageViewer.TOOL_RECT) r = viewer.getRoi();
        else {
            Line2D.Double l = viewer.getLine();
            if (l == null) return null;
            int hw = Math.max(4, viewer.getLineWidth() / 2 + 4);
            r = l.getBounds();
            r.grow(hw, hw);
        }
        if (r == null) return null;
        return view().imageBounds(r);
    }

    private JComponent buildStatusBar() {
        JPanel s = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.card()); g.fillRect(0, 0, getWidth(), getHeight()); g.setColor(Theme.cardBorder()); g.drawLine(0, 0, getWidth(), 0); }
        };
        s.setBorder(new EmptyBorder(5, 16, 5, 16));
        status = Widgets.muted(" ");
        s.add(status, BorderLayout.CENTER);
        JPanel r = new JPanel(new FlowLayout(FlowLayout.RIGHT, 16, 0));
        r.setOpaque(false);
        cursorInfo = Widgets.muted(" ");
        zoomInfo = Widgets.muted(" ");
        r.add(cursorInfo); r.add(zoomInfo);
        s.add(r, BorderLayout.EAST);
        return s;
    }

    // ------------------------------------------------------------------ modes

    void setMode(Mode m) {
        if (active == m) return;
        endCalibration(false);
        // the fields of the mode left behind: a number typed without Enter is applied, text that is no number dropped
        String dropped = active == null ? null : settlePendingEdits(active);
        ViewTransform before = img == null ? null : view();
        if (active != null) active.deactivate();
        active = m;
        prefs.put("mode", m == lp ? "lp" : "edge");
        modeEdgeBtn.setSelected(m == edge);
        modeLpBtn.setSelected(m == lp);
        chartCards.show(chartHost, m == lp ? "lp" : "edge");
        sideScroll.setViewportView(m.side());
        viewerHint.setText(m.viewerHint());
        String note = null;
        if (img != null) {
            if (m == lp && !lpViewChecked) note = autoStraighten();
            if (before == null || before.angleDeg != view().angleDeg) {
                refreshDisplay(true);
                if (note == null) note = m == lp
                        ? String.format(Locale.US, "线对卡：画面已摆正 %.2f°（只转显示，测量用原始像素）", Math.abs(view().angleDeg))
                        : "刃边 MTF 使用原始方向的图像：刃边法需要刃边相对像素倾斜，旋转图像会插值、改变 MTF";
            }
        }
        if (dropped != null) note = "切换模式时，" + dropped + (note == null ? "" : "。" + note);
        if (note != null) setStatus(note);
        updateStraightenButton();
        m.activate();
        viewer.repaint();
        revalidate();
        repaint();
    }

    public Mode activeMode() { return active; }

    void refreshHint() { if (active != null) viewerHint.setText(active.viewerHint()); }

    // ------------------------------------------------------------------ images

    public void chooseFile() {
        if (!commitPendingEdits("打开新图像")) return;    // before the file dialog: a typed number belongs to this image
        JFileChooser fc = new JFileChooser(prefs.get("lastDir", System.getProperty("user.home")));
        fc.setDialogTitle("打开图像");
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        openFile(fc.getSelectedFile());
    }

    public void openFile(final File f) {
        if (resstudio.io.ProjectIO.isProject(f)) { openProject(f); return; }
        whenSaved("打开新图像", false, () -> loadFile(f), null);
    }

    private void loadFile(final File f) {
        prefs.put("lastDir", f.getParent() == null ? "" : f.getParent());
        final int seq = ++openSeq;          // a file opened later wins, even if this one takes longer to load
        if (ImageOpener.looksRaw(f)) { openRaw(f); return; }
        setStatus("正在打开 " + f.getName() + " …");
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        final String state0 = loadToken();
        new SwingWorker<LoadedImage, Void>() {
            protected LoadedImage doInBackground() { return ImageOpener.open(f); }
            protected void done() {
                if (seq != openSeq) return;  // superseded by a newer open
                setCursor(Cursor.getDefaultCursor());
                LoadedImage loaded = null;
                try { loaded = get(); } catch (Exception ex) { /* handled below */ }
                if (loaded == null) {
                    int a = JOptionPane.showConfirmDialog(MainFrame.this, "ImageJ 无法识别「" + f.getName() + "」的格式。\n要按无文件头的 RAW 数据导入吗？", "无法打开", JOptionPane.YES_NO_OPTION);
                    // the RAW image replaces the analysis as well: changes made while the file was read are asked about
                    if (a == JOptionPane.YES_OPTION) afterLoading(state0, "打开新图像", false, () -> { if (seq == openSeq) openRaw(f); }, null);
                    else setStatus("未能打开 " + f.getName());
                    return;
                }
                final LoadedImage li = loaded;
                afterLoading(state0, "打开新图像", false, () -> { if (seq == openSeq) setImage(li, null, null, 1); }, null);
            }
        }.execute();
    }

    private void openRaw(File f) {
        RawImportDialog d = new RawImportDialog(this, f);
        d.setVisible(true);
        if (!d.isOk()) return;
        LoadedImage li;
        try {
            li = ImageOpener.openRaw(f, d.w(), d.h(), d.typeIndex(), d.littleEndian(), d.offset(), d.frames());
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this, "<html><div style='width:420px'>" + ex.getMessage().replace("<", "&lt;") + "</div></html>", "导入失败", JOptionPane.ERROR_MESSAGE);
            setStatus("未能导入 " + f.getName() + "：" + ex.getMessage());
            return;
        }
        setImage(li, null, null, 1);
    }

    public void setImage(LoadedImage li, Rectangle rect, Line2D line, int lineWidth) {
        setImage(li, rect, line, lineWidth, 1);
    }

    private void setImage(LoadedImage li, Rectangle rect, Line2D line, int lineWidth, int initialFrame) {
        if (!restoring && projectFile != null) { projectFile = null; savedSnapshot = null; updateTitle(); }   // a new image starts a new analysis
        endCalibration(false);
        openSeq++;                          // files still loading in the background no longer replace this one
        imageGen++;
        setCursor(Cursor.getDefaultCursor());
        String previous = img == null ? null : img.name;
        if (img != null && img != li) img.cancelBackgroundHash();
        img = li;
        li.setFrame(initialFrame);
        if (initialFrame != 1) li.autoContrast(null);
        li.hashInBackground();              // ready by the time the analysis is saved as a project
        lpView = null;
        lpViewChecked = restoring;          // a project brings its own view: no automatic straightening
        lpViewAuto = true;
        autoAngle = Double.NaN;
        refreshDisplay(true);
        viewer.setRoi(null);
        viewer.setLine(null);
        imageInfo.setText(li.describe());
        updateColorBox();
        String extra = "";
        double cal = li.calibratedPixelSizeMm();
        boolean stack = li.frames() > 1;
        frameRow.setVisible(stack);
        if (stack) {
            frameSlider.setMaximum(li.frames());
            frameMode.setSelectedIndex(0);
            frameSlider.setValue(initialFrame);
            li.setFrame(initialFrame);
            frameSlider.setEnabled(true);
            frameLabel.setText(li.getFrame() + "/" + li.frames());
        }
        edge.imageChanged();
        lp.imageChanged();
        // the pixel size belongs to the image: from the file, or the previous value marked as inherited until confirmed
        String pixelNote = "";
        densityNote = li.densityText();
        if (cal > 0 && li.pixelSizeFromDensityTag() && !Double.isNaN(batchUm) && Math.abs(cal * 1000.0 - batchUm) <= 0.001 * batchUm) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_DPI_OK);   // the same value the user confirmed for this run
            pixelNote = "。文件里的像素尺寸按分辨率标签 " + dpiText() + " 给出，与本次运行统一确认的 " + pixelValueText() + " 一致";
        } else if (cal > 0 && li.pixelSizeFromDensityTag()) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_DPI);
            pixelNote = "。文件里的像素尺寸来自分辨率标签 " + dpiText() + "（通常是打印或屏幕分辨率）：暂按 " + pixelValueText()
                    + " 计算（未确认），是探测器像素间距就点像素尺寸旁的对勾（确认）按钮，否则请改成正确的值";
        } else if (cal > 0) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_FILE);
            extra = nonSquare()
                    ? String.format(Locale.US, "，已从文件读取像素尺寸：宽 %s × 高 %s µm（非方形像素）", fmtUm(cal), fmtUm(cal * pixelAspect))
                    : String.format(Locale.US, "，已从文件读取像素尺寸 %s µm", fmtUm(cal));
        } else if (!Double.isNaN(batchUm)) {
            pixelAspect = batchAspect;
            setPixelUm(batchUm, PX_BATCH);   // the user confirmed this value for every image without calibration
            pixelNote = "。本图没有像素尺寸信息，按本次运行统一确认的值用 " + pixelValueText();
        } else if (pixelMm() > 0) {
            inheritedFrom = previous;
            setPixelUm(pixelModel.getNumber().doubleValue(), PX_INHERITED);
            pixelNote = "。本图没有像素尺寸信息，暂时沿用" + (previous != null ? "上一张图像" : "上次使用") + "的 " + pixelValueText()
                    + "（未确认）：如果没换探测器和放大倍数，点像素尺寸旁的对勾（确认）按钮，否则请改成正确的值";
        } else {
            pixelAspect = 1;
            pixelSource = PX_NONE;
            updatePixelState();
        }
        straightenNote = null;
        if (line != null) setMode(lp);
        if (active == lp && !lpViewChecked) autoStraighten();
        String turned = straightenNote;
        updateStraightenButton();
        if (line != null) lp.importLine(toView(line), lineWidth);
        else if (rect != null) active.importRect(active == lp ? toView(rect) : rect);
        else active.activate();
        String colour = li.colorNote == null ? "" : "（" + li.colorNote + "）";
        String warn = !li.wasColor ? "" : li.grayInColor ? "。注意：导出的 8 位图像常经过窗宽窗位或伽马处理，结果仅供参考"
                : "。注意：彩色 / JPEG 图像通常经过伽马校正，伪彩色图像转成灰度后数值不是线性的，结果仅供参考";
        setStatus("已打开 " + li.name + colour + extra + pixelNote + "。" + (turned != null ? turned + "。" : "")
                + (active == lp ? (viewer.getTool() == ImageViewer.TOOL_RECT ? "框选要分析的线对区域" : "沿线对方向画一条线，横穿要分析的线对组")
                                : "拖动鼠标框选刃边区域") + warn
                + (li.valueNote != null ? "。" + li.valueNote : "")
                + (pixelModel.getNumber().doubleValue() <= 0 ? "。不知道像素尺寸时，可点「像素尺寸」旁的尺子按钮按已知长度标定" : ""));
        if (!restoring) draftBaseline = draftSnapshot();
        viewer.requestFocusInWindow();
    }

    private void frameChanged() {
        if (img == null) return;
        boolean avg = frameMode.getSelectedIndex() == 1;
        frameSlider.setEnabled(!avg);
        img.setAverage(avg);
        img.setFrame(frameSlider.getValue());
        frameLabel.setText(avg ? "平均" : frameSlider.getValue() + "/" + img.frames());
        refreshDisplay(false);
        edge.frameChanged();
        lp.frameChanged();
    }

    private void updateColorBox() {
        String[] modes = img == null ? null : img.colorModes();
        fillingColorBox = true;
        colorBox.removeAllItems();
        if (modes != null) {
            for (String m : modes) colorBox.addItem(m);
            colorBox.setSelectedIndex(Math.max(0, Math.min(modes.length - 1, img.colorMode)));
        }
        fillingColorBox = false;
        colorRow.setVisible(modes != null);
        colorRow.revalidate();
    }

    /** another way of turning the colour into gray: same selections, results computed again */
    void applyColorMode(int mode) { applyColorMode(mode, false); }

    /**
     * @param manual the mode becomes the user's choice also when it is the one the program chose (restoring a project
     *               keeps a manual choice manual, so the next save records it as such)
     */
    void applyColorMode(int mode, boolean manual) {
        if (img == null || mode == img.colorMode && !(manual && img.colorModeAuto)) return;
        endCalibration(false);
        img = img.withColorMode(mode);
        imageInfo.setText(img.describe());
        updateColorBox();
        refreshDisplay(false);
        edge.frameChanged();
        lp.frameChanged();
        setStatus("颜色处理已改为：" + img.colorNote);
    }

    // ------------------------------------------------------------------ projects

    private JPopupMenu projectMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem save = new JMenuItem(projectFile != null ? "保存项目（" + projectFile.getName() + "）" : "保存项目…");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuMask() | InputEvent.SHIFT_DOWN_MASK));
        save.addActionListener(e -> saveProject(false));
        JMenuItem saveAs = new JMenuItem("项目另存为…");
        saveAs.addActionListener(e -> saveProject(true));
        boolean any = img != null || edge.savedCount() > 0;
        save.setEnabled(any);
        saveAs.setEnabled(any && projectFile != null);
        JMenuItem open = new JMenuItem("打开项目…");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuMask() | InputEvent.SHIFT_DOWN_MASK));
        open.addActionListener(e -> chooseProject());
        m.add(save);
        if (projectFile != null) m.add(saveAs);
        m.add(open);
        m.addSeparator();
        JMenuItem about = new JMenuItem("<html><span style='color:" + Theme.hex(Theme.muted()) + "'>项目保存图像的位置和校验值、像素尺寸及来源、选区、参数、<br>"
                + "手动修改和对比记录；图像本身不复制，请和项目放在一起保管</span></html>");
        about.setEnabled(false);
        m.add(about);
        return m;
    }

    private static int menuMask() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac") ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
    }

    private void updateTitle() {
        boolean changed = !restoring && !saving && (projectChanged() || draftChanged());
        String t = APP + (projectFile != null ? " · " + projectFile.getName() : "") + (changed ? "（未保存）" : "") + " · 空间分辨率分析";
        if (!t.equals(getTitle())) setTitle(t);
    }

    void chooseProject() {
        if (!commitPendingEdits("打开项目")) return;
        JFileChooser fc = new JFileChooser(prefs.get("lastProjectDir", prefs.get("lastDir", System.getProperty("user.home"))));
        fc.setDialogTitle("打开项目");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Resolution Studio 项目（*" + resstudio.io.ProjectIO.EXT + "）", resstudio.io.ProjectIO.EXT.substring(1)));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        openProject(fc.getSelectedFile());
    }

    /** saves the analysis as a project: to the project it came from, or (asAnother / none yet) to a file the user picks */
    void saveProject(boolean asAnother) {
        if (img == null && edge.savedCount() == 0) { setStatus("没有可保存的内容：先打开图像"); return; }
        if (!commitPendingEdits("保存项目")) return;      // what the fields show is what gets saved
        endCalibration(false);
        File f = projectFile;
        if (f == null || asAnother) {
            String dir = img != null && img.file != null && img.file.getParent() != null ? img.file.getParent() : prefs.get("lastProjectDir", prefs.get("lastSaveDir", System.getProperty("user.home")));
            String keep = prefs.get("lastSaveDir", null);
            prefs.put("lastSaveDir", dir);       // projects default to the image's folder: the relative path stays short
            f = chooseSave("保存项目", (projectFile != null ? shortName(projectFile.getName()).replace("…", "") : baseName()) + resstudio.io.ProjectIO.EXT, resstudio.io.ProjectIO.EXT);
            if (f == null) { if (keep != null) prefs.put("lastSaveDir", keep); return; }
        }
        writeProject(f, null);
    }

    /** a project is being written: a second save waits for it (the latest request), closing the window too */
    private boolean saving;
    private File queuedSave;
    private java.util.function.Consumer<String> queuedDone;

    /**
     * captures the state now and writes it once the image's checksum is known (normally already computed in the
     * background when the image was opened). Only when the window still shows the same analysis afterwards is it bound
     * to the project file and are the comparison records marked as saved — a record added or an image opened while
     * the file was being written is not in it. done (tests) runs on the event thread with null or the error message.
     */
    void writeProject(final File f, final java.util.function.Consumer<String> done) {
        if (saving) {
            if (queuedDone != null) queuedDone.accept("busy");   // an earlier waiting request is replaced by this one
            queuedSave = f;
            queuedDone = done;
            setStatus("正在保存项目，保存完后接着保存到 " + f.getName());
            return;
        }
        saving = true;
        final java.util.Map<String, Object> root = captureProject();
        final String snapshot = contentSnapshot();   // the same moment: what this file will hold
        final String records = recordsDigest();
        final List<Measurement> recs = edge.records();   // in the order of root's edge.saved
        final LoadedImage li = img;
        final int gen = imageGen, rv = edge.recordsVersion;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        setStatus("正在保存项目 " + f.getName() + " …");
        new SwingWorker<String[], Void>() {
            protected String[] doInBackground() throws Exception {
                String shaProblem = null;
                java.util.Set<String> unavailableSnapshots = new java.util.LinkedHashSet<>();
                java.util.Map<resstudio.core.ImageSource, java.util.Map<String, Object>> snapshots = new java.util.IdentityHashMap<>();
                if (li != null && li.file != null && !li.imagejSnapshot) {
                    String sha = null;
                    try { sha = li.sha256(); } catch (java.io.IOException ex) { shaProblem = ex.getMessage(); }
                    java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
                    java.util.Map<String, Object> ref = resstudio.io.ProjectIO.imageRef(li.file, li.loadSize(), f, sha, li.raw);
                    ref.putAll(im);                 // frame, colour handling … captured on the event thread
                    root.put("image", ref);
                } else if (li != null) {
                    java.util.Map<String,Object> snapshotRef;
                    String expected=li.imagejSnapshot && li.file!=null ? li.source().sha256() : null;
                    if (expected!=null) {
                        try { snapshotRef=resstudio.io.ProjectIO.copySnapshot(li.file,f,expected); }
                        catch (resstudio.io.ProjectIO.SnapshotUnavailable ex) { snapshotRef=resstudio.io.ProjectIO.snapshot(li.original,f); }
                    } else snapshotRef = resstudio.io.ProjectIO.snapshot(li.original, f);
                    snapshots.put(li.source(),snapshotRef);
                    java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
                    im.putAll(snapshotRef);
                    im.put("name", li.name);
                    im.remove("note");
                }
                // each record's image file: its path relative to the project, and its checksum if not known yet
                List<String> noSha = new java.util.ArrayList<String>();
                List<Object> sl = resstudio.io.Json.list(resstudio.io.Json.obj(root, "edge"), "saved");
                if (sl != null) for (int i = 0; i < sl.size() && i < recs.size(); i++) {
                    Measurement ms = recs.get(i);
                    java.util.Map<String, Object> sr = resstudio.io.Json.obj(resstudio.io.Json.obj(sl.get(i)), "source");
                    if (sr != null && ms.source != null && (!ms.source.hasFile() || ms.source.imagejSnapshot)) {
                        java.util.Map<String,Object> ref = snapshots.get(ms.source);
                        if (ref == null) {
                            if (ms.source.imagejSnapshot) {
                                try { ref = resstudio.io.ProjectIO.copySnapshot(new File(ms.source.relativeTarget()),f,ms.source.sha256()); }
                                catch (resstudio.io.ProjectIO.SnapshotUnavailable ex) { unavailableSnapshots.add(ms.source.name+"（"+ex.getMessage()+"）"); }
                            }
                            else {
                                ImagePlus pixels = LoadedImage.memoryImage(ms.source);
                                if (pixels != null) ref = resstudio.io.ProjectIO.snapshot(pixels, f);
                            }
                            if (ref != null) snapshots.put(ms.source,ref);
                        }
                        if (ref != null) {
                            sr.putAll(ref);
                            sr.put("name", ms.source.name);
                            sr.remove("note");
                            if (ms.sample.isEmpty()) resstudio.io.Json.obj(sl.get(i)).put("sample", ms.sampleName());
                            continue;
                        }
                    }
                    String p = resstudio.io.ProjectIO.completeSource(sr, ms.source, f);
                    if (p != null && ms.source != null && !noSha.contains(ms.source.name)) noSha.add(ms.source.name);
                }
                resstudio.io.ProjectIO.write(f, root);
                return new String[]{shaProblem, noSha.isEmpty() ? null : String.join("、", noSha),
                        unavailableSnapshots.isEmpty() ? null : String.join("、",unavailableSnapshots)};
            }
            protected void done() {
                saving = false;
                setCursor(Cursor.getDefaultCursor());
                String err = null, shaProblem = null, recordsNoSha = null, missingSnapshots=null;
                try { String[] r = get(); shaProblem = r[0]; recordsNoSha = r[1]; missingSnapshots=r[2]; } catch (Exception ex) { err = ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage(); }
                if (err == null) {
                    prefs.put("lastProjectDir", f.getAbsoluteFile().getParent());
                    savedRecords = records;               // these records are in a file now, whatever the window shows
                    boolean sameImage = imageGen == gen;   // another colour handling is the same image
                    StringBuilder msg = new StringBuilder("已保存项目 ").append(f.getAbsolutePath());
                    if (sameImage) {
                        projectFile = f;
                        savedSnapshot = snapshot;    // changes made meanwhile still count as unsaved
                        if (edge.recordsVersion == rv) edge.recordsChanged = false;
                        else msg.append("。保存期间对比记录有改动，这些改动不在项目里（关闭前会提醒）");
                        if (projectChanged() && edge.recordsVersion == rv) msg.append("。保存期间分析有改动，这些改动不在项目里（关闭前会提醒）");
                        updateTitle();
                    } else msg.append("。保存期间换了图像：当前窗口的分析没有关联到这个项目");
                    if (li != null && li.file == null)
                        msg.append("。已在项目旁保存 ImageJ 图像快照，移动项目时请一并复制");
                    if (shaProblem != null)
                        msg.append("。注意：").append(shaProblem).append("，项目里没有记录图像的校验值，打开项目时无法核对是不是同一个文件");
                    if (recordsNoSha != null)
                        msg.append("。注意：对比记录用到的图像 ").append(recordsNoSha).append(" 在加入记录后被改动或移走，项目里没有它的校验值，打开项目时只能按大小核对");
                    if (missingSnapshots!=null) msg.append("。以下历史图像快照未能复制，曲线和原有来源信息已保留：").append(missingSnapshots);
                    setStatus(msg.toString());
                } else {
                    JOptionPane.showMessageDialog(MainFrame.this, "保存项目失败：" + err, "保存失败", JOptionPane.ERROR_MESSAGE);
                    setStatus("保存项目失败：" + err);
                }
                if (done != null) done.accept(err);
                if (queuedSave != null) {                 // the save asked for meanwhile, with the state as it is now
                    File q = queuedSave;
                    java.util.function.Consumer<String> qd = queuedDone;
                    queuedSave = null;
                    queuedDone = null;
                    writeProject(q, qd);
                } else if (!afterSave.isEmpty()) {         // each asks again; one that starts a save queues the rest
                    List<Runnable> waiting = new java.util.ArrayList<Runnable>(afterSave);
                    afterSave.clear();
                    for (Runnable r : waiting) {
                        if (saving) afterSave.add(r); else r.run();
                    }
                }
            }
        }.execute();
    }

    /** the whole analysis as a project tree (the image's identity is added by writeProject) */
    java.util.Map<String, Object> captureProject() { return captureProject(false); }

    /**
     * @param light what decides whether there are unsaved changes: the same tree without the time, the mode shown,
     *              chart choices and computed results, and the comparison records by id, name, visibility and colour
     */
    java.util.Map<String, Object> captureProject(boolean light) {
        java.util.Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        if (!light) {
            root.put("format", resstudio.io.ProjectIO.FORMAT);
            root.put("version", resstudio.io.ProjectIO.VERSION);
            root.put("app", APP + " " + VERSION);
            root.put("saved", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));
            root.put("mode", active == lp ? "lp" : "edge");
        }
        if (img != null) {
            java.util.Map<String, Object> im = new java.util.LinkedHashMap<String, Object>();
            im.put("name", img.name);
            if (img.imagejSnapshot) im.put("imagejSnapshot", true);
            if (img.visibleChannels!=null) im.put("visibleChannels",img.visibleChannels);
            if (!light && (img.file==null || img.imagejSnapshot)) im.put("acquisitionId",img.source().acquisitionId);
            if (img.file == null) im.put("note", "图像来自 ImageJ，没有对应的文件");
            im.put("frame", img.getFrame());
            im.put("average", img.isAverage());
            im.put("colorMode", img.colorModeAuto ? -1 : img.colorMode);
            im.put("colorNote", img.colorNote);
            root.put("image", im);
            java.util.Map<String, Object> px = new java.util.LinkedHashMap<String, Object>();
            px.put("um", pixelModel.getNumber().doubleValue());
            px.put("aspect", pixelAspect);
            px.put("source", pixelSource);
            px.put("label", pixelSourceLabel());
            px.put("inheritedFrom", inheritedFrom);
            px.put("density", densityNote);
            px.put("unconfirmed", pixelUnconfirmed());
            root.put("pixel", px);
            java.util.Map<String, Object> vw = new java.util.LinkedHashMap<String, Object>();
            if (light && lpViewAuto) vw.put("lpAngle", "auto");             // the program's choice: no user change
            else vw.put("lpAngle", !lpViewChecked ? null : lpView == null ? 0.0 : lpView.angleDeg);
            root.put("view", vw);
        }
        root.put("edge", edge.captureState(light));
        if (img != null) root.put("lp", lp.captureState(light));
        return root;
    }

    // ------------------------------------------------------------------ numbers typed without Enter

    /**
     * Before saving, closing, opening another image or project, importing, exporting or adding to the comparison:
     * numbers typed into a field without Enter are applied as Enter would. Buttons, menus and shortcuts do not take
     * the focus, so Swing alone left such a number unapplied and the old value was used (1.5.1 saved the old pixel
     * size, closed without asking, added the record with the old value). Every such action comes through here; the
     * calibration and RAW dialogs check their own fields the same way.
     * <p>
     * Text that cannot be applied (no number, out of range) stops the action: a message names the field, the text
     * stays, and the field gets the focus. A nominal value being typed into the data table is applied first (it
     * belongs to the groups shown now; a new line width would detect the groups again).
     * @param action what was about to happen, for the message: "保存项目", "关闭", "导出" …
     * @return false when the action has to stop
     */
    boolean commitPendingEdits(String action) {
        commitBlocked = null;
        List<JSpinner> shown = new java.util.ArrayList<JSpinner>(), other = new java.util.ArrayList<JSpinner>();
        for (JSpinner s : inputs()) (s.isShowing() && s.isEnabled() && active != null && SwingUtilities.isDescendingFrom(s, active.side()) ? shown : other).add(s);
        for (JSpinner s : shown) {
            if (PendingInput.state(s) == PendingInput.INVALID) {
                setStatus(PendingInput.message(s, action));
                commitBlocked = status.getText();
                PendingInput.complain(this, s, action);
                return false;
            }
        }
        if (active == lp && (!lp.checkNominalEdit(action) || !lp.checkSpec(action))) {   // the card's list with an item that is no number
            commitBlocked = status.getText();
            return false;
        }
        lp.takeWidthNote();                                // from here on: what applying these numbers causes
        lp.settleNominalEdit();
        for (JSpinner s : other) PendingInput.settle(s);   // out of sight (not expected): applied if possible, else dropped
        for (JSpinner s : shown) PendingInput.commit(s);
        if (active == lp) lp.commitSpec();                 // the card's list typed without Enter
        else lp.settleSpec();
        // a typed line width whose new groups do not fit every manual edit: the action's own message would hide that
        String note = lp.takeWidthNote();
        if (note != null) {
            setStatus(note);
            Object[] opts = {"继续" + action, "取消"};
            int a = JOptionPane.showOptionDialog(this, "<html><div style='width:420px'>" + esc(note) + "。<br><br>要继续" + esc(action) + "吗？</div></html>",
                    action, JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, opts, opts[0]);
            if (a != 0) return false;
        }
        return true;
    }

    /** the number fields of both modes (pixel size, line width, threshold) */
    private List<JSpinner> inputs() {
        List<JSpinner> l = PendingInput.spinnersIn(edge.side());
        l.addAll(PendingInput.spinnersIn(lp.side()));
        return l;
    }

    /**
     * leaving a mode: its numbers typed without Enter are applied when they can be, text that cannot be applied is
     * dropped (the field goes out of sight). Returns what was dropped, for the status line, or null.
     */
    private String settlePendingEdits(Mode m) {
        List<String> notes = new java.util.ArrayList<String>();
        lp.takeWidthNote();
        if (m == lp) {
            String d = lp.settleNominalEdit();
            if (d != null) notes.add(d);
            String s = lp.settleSpec();
            if (s != null) notes.add(s);
        }
        for (JSpinner s : PendingInput.spinnersIn(m.side())) { String d = PendingInput.settle(s); if (d != null) notes.add(d + "，框里恢复为原来的值"); }
        String w = lp.takeWidthNote();                     // a typed width applied here: what it could not keep
        if (w != null) notes.add(w);
        return notes.isEmpty() ? null : String.join("；", notes);
    }

    /** the analysis is replaced (a project is opened): numbers typed without Enter are dropped */
    private void discardPendingEdits() {
        for (JSpinner s : inputs()) PendingInput.discard(s);
        lp.cancelNominalEdit();
        lp.discardSpec();
    }

    // ------------------------------------------------------------------ unsaved changes

    /**
     * the analysis as the project file the window belongs to holds it (light capture, see captureProject): set when
     * the project is saved or opened, null while the window belongs to no project
     */
    private String savedSnapshot;
    private String draftBaseline;

    private String draftSnapshot() {
        java.util.Map<String, Object> state = captureProject(true);
        java.util.Map<String,Object> edgeState = resstudio.io.Json.obj(state,"edge"), lpState = resstudio.io.Json.obj(state,"lp");
        boolean lpSelected = lpState.get("rect") != null || lpState.get("line") != null;
        if (!lpSelected) state.remove("view");
        if (!lpSelected && edgeState.get("roi") == null) state.remove("image");
        edgeState.remove("saved"); // records survive opening another image
        return resstudio.io.Json.write(state);
    }

    private boolean draftChanged() {
        return projectFile == null && img != null && draftBaseline != null && !draftBaseline.equals(draftSnapshot());
    }

    String contentSnapshot() { return resstudio.io.Json.write(captureProject(true)); }

    /** the analysis differs from the project file it belongs to (false without a project) */
    boolean projectChanged() {
        return projectFile != null && savedSnapshot != null && !savedSnapshot.equals(contentSnapshot());
    }

    /** what differs from the project file, in a few words: "像素尺寸、刃边选区" */
    String changeSummary() {
        java.util.Map<String, Object> was, now = captureProject(true);
        try { was = resstudio.io.Json.obj(resstudio.io.Json.parse(savedSnapshot)); } catch (Exception ex) { return "分析设置"; }
        java.util.List<String> l = new java.util.ArrayList<String>();
        String[][] parts = {
                {"image", "frame average", "帧"}, {"image", "colorMode", "颜色处理"},
                {"pixel", null, "像素尺寸"}, {"view", null, "线对卡画面方向"},
                {"edge", "roi", "刃边选区"}, {"edge", "oversample hamming derivative rotate", "刃边参数"}, {"edge", "saved", "对比记录"},
                {"lp", "tool line rect width", "线对剖面"}, {"lp", "sensitivity criterion threshold spec", "线对参数"},
                {"lp", "refLock groups", "线对手动修改"}};
        for (String[] p : parts) {
            java.util.Map<String, Object> a = resstudio.io.Json.obj(was, p[0]), b = resstudio.io.Json.obj(now, p[0]);
            boolean differs;
            if (p[1] == null) differs = !String.valueOf(resstudio.io.Json.write(a)).equals(resstudio.io.Json.write(b));
            else {
                differs = false;
                for (String k : p[1].split(" "))
                    differs |= !resstudio.io.Json.write(a == null ? null : a.get(k)).equals(resstudio.io.Json.write(b == null ? null : b.get(k)));
            }
            if (differs && !l.contains(p[2])) l.add(p[2]);
        }
        return l.isEmpty() ? "分析设置" : String.join("、", l);
    }

    /** what waits for the project being written: closing the window, opening another image …, in the order asked */
    private final List<Runnable> afterSave = new java.util.ArrayList<Runnable>();

    /** the comparison records as last saved in or opened from a project (id, name, visibility, colour of each) */
    private String savedRecords = "[]";

    private String recordsDigest() { return resstudio.io.Json.write(edge.captureState(true).get("saved")); }

    /** comparison records not in any project file: added, deleted, renamed … since the last save or open */
    boolean recordsUnsaved() { return edge.savedCount() > 0 && !savedRecords.equals(recordsDigest()); }

    /**
     * The analysis is about to be replaced, or the window closes. When that loses unsaved work, ask first: save,
     * don't save, or cancel. Unsaved work is a change since the project the window belongs to was saved or opened;
     * before the first project, ROI, calibration and analysis edits are compared with the image's initial state.
     * Unsaved comparison records also trigger the prompt when the next action discards them.
     * @param action what follows, for the question: "关闭", "打开新图像", "打开项目" …
     * @param recordsGo the comparison records are dropped as well
     * @param proceed runs (event thread) right away when nothing is lost, after "don't save", or after the save
     * @param cancelled runs when the user cancels or the save fails (may be null)
     */
    void whenSaved(final String action, final boolean recordsGo, final Runnable proceed, final Runnable cancelled) {
        // a number typed without Enter is applied first: it then counts as a change, and the question comes
        if (!commitPendingEdits(action)) { if (cancelled != null) cancelled.run(); return; }
        if (saving) {                             // a project is being written: ask again when it is done
            afterSave.add(() -> whenSaved(action, recordsGo, proceed, cancelled));
            setStatus("正在保存项目，保存完后再" + action);
            return;
        }
        boolean changed = projectChanged();
        boolean draft = draftChanged();
        boolean records = projectFile == null && recordsGo && recordsUnsaved();
        if (!changed && !draft && !records) { proceed.run(); return; }
        String q = changed
                ? "项目「" + projectFile.getName() + "」有未保存的改动（" + changeSummary() + "），" + action + "后会丢失。要先保存吗？"
                : draft ? "当前分析有尚未保存的选区、标定或测量设置。" + action + "后会丢失，要先保存为项目吗？"
                : "有 " + edge.savedCount() + " 条对比记录还没有保存到项目，" + action + "后会丢失。要先保存吗？";
        Object[] opts = {changed ? "保存" : "保存项目…", "不保存，直接" + action, "取消"};
        int a = JOptionPane.showOptionDialog(this, "<html><div style='width:400px'>" + esc(q) + "</div></html>",
                action, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
        if (a == 1) { proceed.run(); return; }
        if (a != 0) { if (cancelled != null) cancelled.run(); return; }
        File f = projectFile;
        if (f == null) {
            f = chooseSave("保存项目", baseName() + resstudio.io.ProjectIO.EXT, resstudio.io.ProjectIO.EXT);
            if (f == null) { if (cancelled != null) cancelled.run(); return; }
        }
        // changes made while the file was being written are not in it: then the question comes again
        writeProject(f, err -> { if (err == null) whenSaved(action, recordsGo, proceed, cancelled); else if (cancelled != null) cancelled.run(); });
    }

    /** opens a project: finds and checks its image, loads it in the background, then restores the analysis */
    void openProject(final File pf) { openProject(pf, null); }

    void openProject(final File pf, final java.util.function.Consumer<String> done) {
        endCalibration(false);
        whenSaved("打开项目", true, () -> loadProject(pf, done), () -> { if (done != null) done.accept("cancel"); });
    }

    private void loadProject(final File pf, final java.util.function.Consumer<String> done) {
        final java.util.Map<String, Object> root;
        try {
            root = resstudio.io.ProjectIO.read(pf);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "无法打开项目：" + ex.getMessage(), "打开项目", JOptionPane.ERROR_MESSAGE);
            setStatus("无法打开项目 " + pf.getName() + "：" + ex.getMessage());
            if (done != null) done.accept(ex.getMessage());
            return;
        }
        prefs.put("lastProjectDir", pf.getAbsoluteFile().getParent());
        final java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
        final List<File> candidates = new java.util.ArrayList<File>();
        boolean hasFile = im != null && resstudio.io.Json.str(im, "path") != null;
        if (hasFile) {
            for (File c : resstudio.io.ProjectIO.imageCandidates(im, pf)) if (c.isFile() && !candidates.contains(c.getAbsoluteFile())) candidates.add(c.getAbsoluteFile());
            if (candidates.isEmpty()) {
                Object[] opts = {"找到图像…", "只恢复对比记录", "取消"};
                int a = JOptionPane.showOptionDialog(this, "<html><div style='width:420px'>找不到项目里的图像「" + esc(resstudio.io.Json.str(im, "name")) + "」。<br>原来的位置："
                        + esc(resstudio.io.Json.str(im, "path")) + "<br><br>可以手动找到它（程序会核对文件是否相同），或只恢复项目里保存的对比记录。</div></html>",
                        "找不到图像", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, opts, opts[0]);
                if (a == 0) {
                    JFileChooser fc = new JFileChooser(pf.getAbsoluteFile().getParentFile());
                    fc.setDialogTitle("找到图像「" + resstudio.io.Json.str(im, "name") + "」");
                    if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) { if (done != null) done.accept("cancel"); return; }
                    candidates.add(fc.getSelectedFile().getAbsoluteFile());
                } else if (a != 1) { if (done != null) done.accept("cancel"); return; }
            }
        }
        final String state0 = loadToken();
        final int seq = ++openSeq;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        setStatus("正在打开项目 " + pf.getName() + " …");
        new SwingWorker<Object[], Void>() {
            protected Object[] doInBackground() throws Exception {
                // the image files of the comparison records (1.5.3): each checked once, the project's image too
                java.util.Map<String, String> known = new java.util.HashMap<String, String>();
                Object[] r = openImage(known);
                r[3] = resstudio.io.ProjectIO.checkSources(resstudio.io.Json.list(resstudio.io.Json.obj(root, "edge"), "saved"), pf, known);
                return r;
            }

            private Object[] openImage(java.util.Map<String, String> known) throws Exception {
                if (candidates.isEmpty()) return new Object[]{null, null, null, null};
                // which file is the project's image? the first candidate with the saved size and checksum; otherwise
                // the first one there is, marked as different (or as not checkable without a saved checksum)
                long size = (long) resstudio.io.Json.num(im, "size", -1);
                String savedSha = resstudio.io.Json.str(im, "sha256");
                File chosen = null;
                String sha = null;
                Boolean same = null;
                if (savedSha != null) {
                    for (File c : candidates) {
                        if (size >= 0 && c.length() != size) continue;
                        String h = resstudio.io.ProjectIO.sha256(c);
                        known.put(c.getAbsolutePath(), h);
                        if (h.equals(savedSha)) { chosen = c; sha = h; same = Boolean.TRUE; break; }
                    }
                } else if (size >= 0) {                 // no checksum saved: the size can still tell a different file
                    for (File c : candidates) if (c.length() == size) { chosen = c; break; }
                }
                if (chosen == null) {
                    chosen = candidates.get(0);
                    same = savedSha != null || size >= 0 ? Boolean.FALSE : null;
                }
                ImageOpener.RawLayout raw = resstudio.io.ProjectIO.rawLayout(im);
                LoadedImage li = raw != null ? ImageOpener.openRaw(chosen, raw) : ImageOpener.open(chosen,
                        resstudio.io.Json.bool(im, "imagejSnapshot", false) ? resstudio.io.Json.str(im, "name") : null,
                        resstudio.io.Json.str(im,"visibleChannels"));
                if (li == null) throw new java.io.IOException("ImageJ 无法识别「" + chosen.getName() + "」的格式");
                if (li.imagejSnapshot) li.acquisitionId = resstudio.io.Json.str(im,"acquisitionId");
                if (sha != null) li.rememberSha256(sha);
                return new Object[]{li, same, chosen, null};
            }
            protected void done() {
                if (seq != openSeq) return;     // something else was opened meanwhile
                setCursor(Cursor.getDefaultCursor());
                Object[] r;
                try { r = get(); } catch (Exception ex) {
                    String msg = ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage();
                    JOptionPane.showMessageDialog(MainFrame.this, "无法打开项目里的图像：" + msg, "打开项目", JOptionPane.ERROR_MESSAGE);
                    setStatus("无法打开项目里的图像：" + msg);
                    if (done != null) done.accept(msg);
                    return;
                }
                final LoadedImage li = (LoadedImage) r[0];
                final Boolean same = (Boolean) r[1];
                final File imageFile = (File) r[2];
                @SuppressWarnings("unchecked") final List<Object[]> checks = (List<Object[]>) r[3];
                Runnable go = () -> {
                    if (seq != openSeq) return;     // something else was opened while the question was open or a save ran
                    if (li != null && Boolean.FALSE.equals(same)) {
                        Object[] opts = {"仍要打开", "取消"};
                        int a = JOptionPane.showOptionDialog(MainFrame.this, "<html><div style='width:420px'>「" + esc(imageFile.getName()) + "」与保存项目时的图像不同"
                                + "（文件大小或校验值不一致）。<br>可能是同名的另一张图像，或文件被改过：按项目里的参数重新计算的结果会与保存时不同。</div></html>",
                                "图像已改变", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, opts, opts[1]);
                        if (a != 0) { setStatus("已取消打开项目"); if (done != null) done.accept("cancel"); return; }
                    }
                    String err = applyProject(root, li, pf, same, imageFile, checks);
                    if (done != null) done.accept(err);
                };
                afterLoading(state0, "打开项目", true, go, () -> { if (done != null) done.accept("cancel"); });
            }
        }.execute();
    }

    /**
     * the analysis now, for telling whether it changed while an image or a project was being read in the background:
     * everything a project keeps (records included) and the project the window belongs to
     */
    private String loadToken() { return contentSnapshot() + "\n" + recordsDigest() + "\n" + (projectFile == null ? "" : projectFile.getPath()); }

    /** a number typed into a field and not applied yet: spinners, the data table, the card's list */
    boolean anyPendingInput() {
        for (JSpinner s : inputs()) if (PendingInput.state(s) != PendingInput.CLEAN) return true;
        return lp.nominalEditPending() || lp.specPending();
    }

    /**
     * An image or project read in the background is about to replace the analysis. The question about unsaved
     * changes came before the reading started; when the analysis changed meanwhile (a number typed, a new selection,
     * a record added …), it comes again, with the same rules (save / don't save / cancel; typed numbers are applied
     * first, text that cannot be applied stops it). 1.5.2 asked only about records added meanwhile and replaced
     * every other change without a word. Without changes, go runs right away.
     * @param cancelled runs when the user cancels: the analysis stays as it is, the image or project read is dropped
     */
    private void afterLoading(final String state0, final String action, final boolean recordsGo, final Runnable go, final Runnable cancelled) {
        // a dialog is open (the file dialog of a save or an export, a question …): it works on the analysis shown, which
        // must not be replaced under it (1.5.2: saving then wrote the project just opened into the file chosen for the
        // old analysis). Done when the dialog is closed.
        if (modalShowing()) {
            final javax.swing.Timer t = new javax.swing.Timer(200, null);
            t.addActionListener(e -> { if (!modalShowing()) { t.stop(); afterLoading(state0, action, recordsGo, go, cancelled); } });
            t.start();
            return;
        }
        if (saving) { afterSave.add(() -> afterLoading(state0, action, recordsGo, go, cancelled)); return; }   // a save started meanwhile
        if (loadToken().equals(state0) && !anyPendingInput()) { go.run(); return; }
        whenSaved(action, recordsGo, go, () -> {
            // text that could not be applied stopped it: say that, not only "changes meanwhile"
            setStatus(commitBlocked != null ? "已取消" + action + "：" + commitBlocked
                    : "已取消" + action + "：加载期间当前分析有改动，当前分析保持不变");
            if (cancelled != null) cancelled.run();
        });
    }

    /** a modal dialog of the program is showing */
    private static boolean modalShowing() {
        for (Window w : Window.getWindows())
            if (w instanceof Dialog && w.isShowing() && ((Dialog) w).isModal()) return true;
        return false;
    }

    /** why the last {@link #commitPendingEdits} stopped: its message about text that cannot be applied; null otherwise */
    private String commitBlocked;

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    /**
     * puts a project's state in place, computes once, and reports whether the results match the saved ones. The window
     * is bound to the project only when this succeeds completely.
     * @param same true / false: the image is / is not the saved file; null: the project has no checksum to compare with
     * @return null, or the error that stopped the restore
     */
    private String applyProject(java.util.Map<String, Object> root, LoadedImage li, File pf, Boolean same, File imageFile, List<Object[]> checks) {
        projectFile = null;                       // bound again below, only after a complete restore
        savedSnapshot = null;
        imageGen++;                               // also a records-only restore: a save still running is not this analysis
        updateTitle();
        try {
            return applyProjectState(root, li, pf, same, imageFile, checks);
        } catch (RuntimeException ex) {
            restoring = false;
            edge.markRecordsChanged();            // whatever was restored is not saved anywhere
            String msg = "打开项目时出错，项目没有完整恢复：" + ex;
            JOptionPane.showMessageDialog(this, msg, "打开项目", JOptionPane.ERROR_MESSAGE);
            setStatus(msg);
            lastProjectReport = msg;
            return msg;
        }
    }

    /** @param checks the comparison records' image files as checked ({@link resstudio.io.ProjectIO#checkSources}) */
    private String applyProjectState(java.util.Map<String, Object> root, LoadedImage li, File pf, Boolean same, File imageFile, List<Object[]> checks) {
        java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
        java.util.Map<String, Object> px = resstudio.io.Json.obj(root, "pixel");
        java.util.Map<String, Object> em = resstudio.io.Json.obj(root, "edge"), lm = resstudio.io.Json.obj(root, "lp");
        List<String> notes = new java.util.ArrayList<String>();
        int badRecords, badEdits = 0;
        discardPendingEdits();       // typed while the project was loading: it belonged to the analysis replaced now
        restoring = true;
        try {
            if (li != null) {
                setImage(li, null, null, 1);
                int cm = resstudio.io.Json.integer(im, "colorMode", -1);
                // a manual choice stays manual, also when it is the one the program would take
                if (cm >= 0 && img.colorModes() != null && cm < img.colorModes().length) applyColorMode(cm, true);
                else if (cm >= 0) notes.add("项目里手动选择的颜色处理方式在这张图像上不适用，已按自动方式");
                if (img.frames() > 1) {
                    frameMode.setSelectedIndex(resstudio.io.Json.bool(im, "average", false) ? 1 : 0);
                    frameSlider.setValue(Math.max(1, Math.min(img.frames(), resstudio.io.Json.integer(im, "frame", 1))));
                    frameChanged();
                }
                restorePixel(px);
                java.util.Map<String, Object> vw = resstudio.io.Json.obj(root, "view");
                // null: the line-pair view had not been looked at when the project was saved; it is straightened
                // automatically when the line-pair mode first shows it, as it would have been then (1.5 saved 0)
                boolean explicit = vw == null || vw.get("lpAngle") != null;
                double ang = resstudio.io.Json.num(vw, "lpAngle");        // NaN: missing, null or not a finite number
                if (vw != null && vw.get("lpAngle") != null && !(Math.abs(ang) <= 90)) { notes.add("项目里的摆正角度无效，已按原始方向"); ang = 0; }
                if (Double.isNaN(ang)) ang = 0;
                lpView = ang != 0 ? ViewTransform.straightened(img.width(), img.height(), ang) : null;
                lpViewChecked = explicit;
                lpViewAuto = !explicit;
                autoAngle = Double.NaN;
                badRecords = edge.restoreState(em, true);
                lp.restoreState(lm, true);
                String sn = lm == null ? null : lp.specRestoreNote(resstudio.io.Json.str(root, "app"));
                if (sn != null) notes.add(sn);
                Mode want = "lp".equals(resstudio.io.Json.str(root, "mode")) ? lp : edge;
                if (active != want) setMode(want);
            } else badRecords = edge.restoreRecords(em);   // only the records: the image now shown keeps its analysis
        } finally {
            restoring = false;
        }
        if (li != null) {
            refreshDisplay(true);
            updateStraightenButton();
            active.activate();
            edge.compute();
            badEdits = lp.recomputeAfterRestore();
        }
        // only a complete restore belongs to the project file: saving after a records-only restore would put another
        // image into it, so then the next save asks for a file name
        projectFile = li != null ? pf : null;
        savedSnapshot = li != null ? contentSnapshot() : null;   // the analysis as restored is what the project holds
        if (img != null) draftBaseline = draftSnapshot();
        savedRecords = recordsDigest();
        updateTitle();
        // does the analysis come out as it was saved?
        String diff = "";
        if (li != null) {
            String de = edge.compareWithSaved(em), dl = lp.compareWithSaved(lm);
            diff = de + (!de.isEmpty() && !dl.isEmpty() ? "；" : "") + dl;
        }
        if (badRecords > 0) notes.add(badRecords + " 条对比记录无法读取");
        edge.applySourceChecks(checks);                      // each record's image file: the same, changed, missing …
        String src = edge.sourceSummary(im);
        if (src != null) notes.add(src);
        if (badEdits > 0) notes.add(badEdits + " 处线对手动修改没能恢复（套不上现在的分组；仍保留在项目里，分组对得上时会重新套用）");
        if (li != null && lp.refLockLost) notes.add("手动指定的 CTF 参照组没能恢复，已改回自动选择");
        if (li != null && resstudio.io.Json.bool(em, "rotate", false)) notes.add("项目开启了实验性的旋转计算，已按项目恢复");
        StringBuilder s = new StringBuilder("已打开项目 ").append(pf.getName());
        if (li == null) s.append(resstudio.io.Json.str(im, "path") == null && im != null
                ? "：项目里的图像来自 ImageJ、没有对应的文件，只恢复了 " : "：没有找到图像，只恢复了 ").append(edge.savedCount()).append(" 条对比记录");
        else {
            s.append("（图像 ").append(imageFile.getName()).append(same == null ? "，项目里没有校验值，无法核对是不是保存时的文件"
                    : same ? "，与保存时相同" : "，与保存时不同").append("）");
            s.append(diff.isEmpty() ? "。重新计算的结果与保存时一致" : "。注意，重新计算的结果与保存时不同：" + diff);
        }
        for (String n : notes) s.append("。").append(n);
        setStatus(s.toString());
        lastProjectReport = s.toString();
        return null;
    }

    /** status line of the last opened project (tests) */
    String lastProjectReport;

    /** takes over the pixel size of a project exactly: value, shape, origin (also "inherited, not confirmed") */
    private void restorePixel(java.util.Map<String, Object> px) {
        if (px == null) return;
        double um = resstudio.io.Json.num(px, "um", 0);
        int src = resstudio.io.Json.integer(px, "source", PX_MANUAL);
        settingPixel = true;
        try {
            pixelAspect = resstudio.io.Json.num(px, "aspect", 1);
            inheritedFrom = resstudio.io.Json.str(px, "inheritedFrom");
            String d = resstudio.io.Json.str(px, "density");
            if (d != null) densityNote = d;
            batchUm = Double.NaN;
            pixelSource = um > 0 && src >= PX_NONE && src <= PX_DPI_OK ? src : PX_NONE;
            pixelModel.setValue(Math.max(0, Math.min(100000.0, um)));
        } finally { settingPixel = false; }
        updatePixelState();
    }

    File projectFileForTest() { return projectFile; }
    boolean savingForTest() { return saving; }

    /**
     * the window's close button: unsaved changes of the project, or comparison records never saved in one, would be
     * lost, so ask first (save, close without saving, or stay)
     */
    void requestClose() { whenSaved("关闭", true, this::closeNow, null); }

    private void closeNow() {
        if (closeHook != null) { closeHook.run(); return; }
        dispose();
        if (!pluginMode) System.exit(0);
    }

    /** tests: replaces closing (the window stays) */
    Runnable closeHook;

    /** tests: forget the project and the comparison records, as at start (nothing unsaved) */
    void resetProjectForTest() {
        edge.savedForTest().clear();
        edge.recordsChanged = false;
        projectFile = null;
        savedSnapshot = null;
        savedRecords = recordsDigest();
        updateTitle();
    }

    private javax.swing.Timer titleTimer;

    @Override public void dispose() {
        if (titleTimer != null) titleTimer.stop();
        super.dispose();
    }

    // ------------------------------------------------------------------ ImageJ bridge

    private JPopupMenu imageJMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem open = new JMenuItem(IJ.getInstance() == null ? "打开经典 ImageJ 工具栏" : "切换到经典 ImageJ 工具栏");
        open.addActionListener(e -> showImageJ());
        JMenuItem imp = new JMenuItem("导入 ImageJ 中的当前图像（含选区）");
        imp.addActionListener(e -> importFromImageJ());
        imp.setEnabled(WindowManager.getCurrentImage() != null);
        JMenuItem send = new JMenuItem("把当前图像发送到 ImageJ（含选区）");
        send.addActionListener(e -> sendToImageJ());
        send.setEnabled(img != null);
        m.add(open); m.addSeparator(); m.add(imp); m.add(send);
        return m;
    }

    private void showImageJ() {
        ImageJ ij = IJ.getInstance();
        if (ij == null) ij = new ImageJ(ImageJ.EMBEDDED);
        ij.setVisible(true);
        ij.toFront();
        setStatus("已打开经典 ImageJ。可以在那里做平场校正、滤波等预处理，再用「ImageJ → 导入当前图像」回到这里分析");
    }

    public void importFromImageJ() {
        if (WindowManager.getCurrentImage() == null) { JOptionPane.showMessageDialog(this, "ImageJ 中没有打开的图像。"); return; }
        whenSaved("导入新图像", false, this::importNow, null);
    }

    private void importNow() {
        ImagePlus imp = WindowManager.getCurrentImage();
        if (imp == null) { JOptionPane.showMessageDialog(this, "ImageJ 中没有打开的图像。"); return; }
        Rectangle rect = null;
        Line2D line = null;
        int width = 1;
        Roi r = imp.getRoi();
        if (r != null && r.getType() == Roi.LINE && r instanceof Line) {
            Line l = (Line) r;
            // ImageJ line coordinates are pixel-centred integers; our image canvas uses half-integers.
            line = new Line2D.Double(l.x1d + 0.5, l.y1d + 0.5, l.x2d + 0.5, l.y2d + 0.5);
            width = Math.max(1, Math.round(l.getStrokeWidth()));
        } else if (r != null && r.isArea()) rect = r.getBounds();
        int z = imp.getZ(), t = imp.getT(), nz = imp.getNSlices(), slice = imp.getCurrentSlice();
        int channel = -1;
        String visible = null;
        if (imp instanceof ij.CompositeImage) {
            ij.CompositeImage composite=(ij.CompositeImage)imp;
            if (composite.getMode()!=ij.CompositeImage.COMPOSITE) channel=imp.getC();
            else {
                boolean[] active=composite.getActiveChannels();
                StringBuilder mask=new StringBuilder();
                for (int c=0;c<imp.getNChannels();c++) mask.append(c<active.length && active[c] ? '1' : '0');
                if (mask.indexOf("1")<0) { setStatus("ImageJ 当前没有可见通道，请先显示要测量的通道"); return; }
                if (mask.indexOf("0")>=0) visible=mask.toString();
            }
        }
        ImagePlus copy = imp.duplicate();
        copy.setTitle(imp.getTitle());
        copy.setCalibration(imp.getCalibration());
        copy.deleteRoi();
        LoadedImage imported = new LoadedImage(copy, null, channel, visible);
        int frame = imported.colorKind == LoadedImage.KIND_CHANNELS ? (t - 1) * nz + z : slice;
        setImage(imported, rect, line, width, frame);
        toFront();
    }

    private void sendToImageJ() {
        if (img == null) return;
        if (!commitPendingEdits("发送到 ImageJ")) return;   // the line goes with the width shown in the field
        if (IJ.getInstance() == null) new ImageJ(ImageJ.EMBEDDED);
        ImagePlus copy = img.imp.duplicate();
        copy.setTitle(img.name);
        if (copy.getStackSize() > 1) copy.setSlice(img.getFrame());
        ViewTransform v = view();
        if (viewer.getTool() == ImageViewer.TOOL_LINE && viewer.getLine() != null) {
            Line2D.Double l = viewer.getLine();
            Point2D.Double a = v.toImage(l.x1, l.y1), b = v.toImage(l.x2, l.y2);
            Line roi = new Line(a.x - 0.5, a.y - 0.5, b.x - 0.5, b.y - 0.5);
            roi.setStrokeWidth(viewer.getLineWidth());
            copy.setRoi(roi);
        } else if (viewer.getRoi() != null) {
            Rectangle r = viewer.getRoi();
            if (v.isIdentity()) copy.setRoi(r);
            else {   // the rectangle of the straightened view is turned in the image
                float[] xs = new float[4], ys = new float[4];
                double[][] c = {{r.x, r.y}, {r.x + r.width, r.y}, {r.x + r.width, r.y + r.height}, {r.x, r.y + r.height}};
                for (int i = 0; i < 4; i++) { Point2D.Double q = v.toImage(c[i][0], c[i][1]); xs[i] = (float) q.x; ys[i] = (float) q.y; }
                copy.setRoi(new PolygonRoi(xs, ys, 4, Roi.POLYGON));
            }
        }
        copy.show();
        if (img.raw != null && img.raw.typeIndex == 4)
            setStatus("已发送到 ImageJ。其浮点图像在 2²⁴ 以上可能舍入；Studio 的测量使用原始无符号整数");
    }

    // ------------------------------------------------------------------ straightened view (line-pair mode)

    /** how the viewer's canvas relates to the image: straightened in the line-pair mode, original otherwise */
    public ViewTransform view() {
        if (img == null) return null;
        if (active == lp && lpView != null) return lpView;
        return ViewTransform.identity(img.width(), img.height());
    }

    /** the line-pair mode's view, whichever mode is shown: its line and rectangle are in these coordinates */
    ViewTransform lpViewTransform() {
        if (img == null) return null;
        return lpView != null ? lpView : ViewTransform.identity(img.width(), img.height());
    }

    /** puts the current frame (with the current contrast) on the canvas of the current view */
    void refreshDisplay(boolean refit) {
        if (img == null) return;
        ViewTransform v = view();
        if (v.isIdentity()) {
            viewer.setImageOutline(null);
            viewer.setImage(img.displayImage(), refit);
            return;
        }
        viewer.setImageOutline(v.imageOutline());
        viewer.setImage(turnedDisplay(v), refit);
    }

    /** display image turned onto the larger canvas (bilinear, display only); outside the image stays transparent */
    private BufferedImage turnedDisplay(ViewTransform v) {
        int w = img.width(), h = img.height(), vw = v.viewW, vh = v.viewH;
        byte[] src = img.displayBytes(), dst = new byte[vw * vh];
        Point2D.Double o = v.toImage(0.5, 0.5), ex = v.toImage(1.5, 0.5), ey = v.toImage(0.5, 1.5);
        double dxx = ex.x - o.x, dxy = ex.y - o.y, dyx = ey.x - o.x, dyy = ey.y - o.y;
        for (int y = 0; y < vh; y++) {
            double ix = o.x + dyx * y - 0.5, iy = o.y + dyy * y - 0.5;
            for (int x = 0; x < vw; x++, ix += dxx, iy += dxy) {
                if (ix < -0.5 || iy < -0.5 || ix > w - 0.5 || iy > h - 0.5) continue;
                int i0 = (int) Math.floor(ix), j0 = (int) Math.floor(iy);
                double fx = ix - i0, fy = iy - j0;
                int i1 = Math.min(w - 1, i0 + 1), j1 = Math.min(h - 1, j0 + 1);
                if (i0 < 0) { i0 = 0; fx = 0; }
                if (j0 < 0) { j0 = 0; fy = 0; }
                double a = src[j0 * w + i0] & 0xff, b = src[j0 * w + i1] & 0xff, c = src[j1 * w + i0] & 0xff, d = src[j1 * w + i1] & 0xff;
                double g = (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
                dst[y * vw + x] = (byte) (1 + (int) Math.round(g * 254 / 255.0));
            }
        }
        byte[] r = new byte[256], a = new byte[256];
        for (int i = 1; i < 256; i++) { r[i] = (byte) Math.round((i - 1) * 255 / 254.0); a[i] = (byte) 255; }
        IndexColorModel cm = new IndexColorModel(8, 256, r, r, r, a);
        BufferedImage bi = new BufferedImage(vw, vh, BufferedImage.TYPE_BYTE_INDEXED, cm);
        bi.getRaster().setDataElements(0, 0, vw, vh, dst);
        return bi;
    }

    /** once per image, when the line-pair mode first shows it: detect the tilt and straighten if wanted */
    private String autoStraighten() {
        if (img == null || lpViewChecked) return null;
        lpViewChecked = true;
        autoAngle = 0;
        if (!prefs.getBoolean("lpAutoStraighten", true)) return null;
        Straightener.Result d = Straightener.detect(img, null);
        if (!d.found || Math.abs(d.angleDeg) < 0.2) return null;
        applyLpView(ViewTransform.straightened(img.width(), img.height(), d.angleDeg));
        autoAngle = lpAngle();
        straightenNote = String.format(Locale.US, "检测到线对卡倾斜 %.2f°，已自动摆正（只转显示，测量仍用原始像素）", Math.abs(d.angleDeg));
        return straightenNote;
    }

    /** the toolbar toggle: straighten now, or go back to the original orientation */
    void toggleStraighten() {
        if (img == null || active != lp) return;
        endCalibration(false);
        double before = lpAngle();
        if (lpView != null) {
            applyLpView(null);
            userViewChange(before);
            setStatus("已恢复原始方向");
            return;
        }
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        Straightener.Result d = Straightener.detect(img, null);
        setCursor(Cursor.getDefaultCursor());
        if (!d.found) { setStatus("没有找到明显的直线条纹，无法判断倾斜角度"); return; }
        if (Math.abs(d.angleDeg) < 0.2) {
            setStatus(String.format(Locale.US, "图像几乎没有倾斜（%.2f°），不需要摆正", Math.abs(d.angleDeg)));
            return;
        }
        applyLpView(ViewTransform.straightened(img.width(), img.height(), d.angleDeg));
        userViewChange(before);
        setStatus(String.format(Locale.US, "已摆正：图像旋转 %.2f°（只转显示，测量仍用原始像素，不插值）", Math.abs(d.angleDeg)));
    }

    void straightenNowIfWanted() {
        if (img != null && active == lp && lpView == null && prefs.getBoolean("lpAutoStraighten", true)) {
            endCalibration(false);
            double before = lpAngle();
            lpViewChecked = false;
            String s = autoStraighten();
            if (lpAngle() != before) lpViewAuto = false;   // the user's checkbox changed the view
            setStatus(s != null ? s : "图像没有明显倾斜，保持原始方向");
        }
    }

    private void applyLpView(ViewTransform v) {
        ViewTransform from = view();
        lpView = v;
        refreshDisplay(true);
        updateStraightenButton();
        if (active == lp) lp.viewChanged(from, view());
    }

    private void updateStraightenButton() {
        if (straightenBtn == null) return;
        boolean on = active == lp && lpView != null;
        straightenBtn.setEnabled(img != null && active == lp);
        straightenBtn.setActive(on);
        straightenBtn.setToolTipText(active != lp
                ? "摆正只用于线对卡。刃边法需要刃边相对像素倾斜 2°～5°，旋转图像会插值、改变 MTF，所以不旋转（无法重拍时可在测量参数里开启实验性的旋转计算）"
                : on ? String.format(Locale.US, "已摆正：旋转了 %.2f°。点击恢复原始方向", Math.abs(lpView.angleDeg))
                     : "自动摆正：检测线对卡的倾斜角并把画面转正（只转显示，测量用原始像素，不插值）");
    }

    private Line2D toView(Line2D l) {
        ViewTransform v = view();
        Point2D.Double a = v.toView(l.getX1(), l.getY1()), b = v.toView(l.getX2(), l.getY2());
        return new Line2D.Double(a, b);
    }

    private Rectangle toView(Rectangle r) {
        ViewTransform v = view();
        if (v.isIdentity()) return r;
        Point2D.Double c = v.toView(r.getCenterX(), r.getCenterY());
        return new Rectangle((int) Math.round(c.x - r.width / 2.0), (int) Math.round(c.y - r.height / 2.0), r.width, r.height);
    }

    // ------------------------------------------------------------------ misc

    public void toggleTheme() {
        // the new look rebuilds the fields, which takes the focus out of them: Swing would apply a typed number then,
        // and drop text that is no number without a word. Done here instead, saying what could not be applied.
        String dropped = active == null ? null : settlePendingEdits(active);
        Theme.toggle();
        // only the shown mode's side panel is in the window: the other one gets the new look too (it kept the old one)
        for (Mode m : new Mode[]{edge, lp}) if (m != active) SwingUtilities.updateComponentTreeUI(m.side());
        prefs.putBoolean("dark", Theme.dark);
        themeBtn.setIconName(Theme.dark ? "sun" : "moon");
        edge.themeChanged();
        lp.themeChanged();
        if (dropped != null) setStatus("切换主题时，" + dropped);
        repaint();
    }

    private void showHelp() {
        String html = "<html><body style='width:560px; font-size:12.5pt; line-height:1.5'>"
                + "<h2 style='margin:0 0 6px 0'>刃边 MTF</h2>"
                + "<b>拍刃边</b>：常用 1 mm 厚钨板紧贴探测器或闪烁屏，让边缘相对像素列或行<b>倾斜约 2°～5°</b>（IEC 62220-1 推荐约 1.5°～3°）；曝光落在线性区、不饱和，可多帧平均。<br>"
                + "<b>框选</b>：选区横跨刃边，两侧各留 10～20 像素平坦区，沿刃边方向越长越好。竖直刃边测水平方向 MTF，水平刃边测垂直方向 MTF，软件自动判断。<br>"
                + "<b>算法</b>：逐行导数质心定位刃边并拟合直线 → 沿法线投影按 4 倍过采样得 ESF → 差分得 LSF → 加窗傅里叶变换并归一化（ISO 12233 / IEC 62220-1）。<br>"
                + "<b>倾角与旋转</b>：过采样靠的正是刃边相对像素的真实倾斜，倾角要在拍摄时摆出来；事后旋转图像要插值，会把插值的模糊算进 MTF，所以默认不旋转。"
                + "刃边几乎与像素行 / 列平行（选区内横移不到半个像素），或倾角正好落在 14°、18.4°、26.6°、33.7°、45° 这类“整齐”的斜率附近"
                + "（各行只重复几种亚像素位置）又无法重拍时，可以在「测量参数」里开启实验性的<b>旋转计算</b>："
                + "程序把选区旋转到约 4° 再计算，并按插值核的频率响应补偿。缺失的亚像素信息和混叠无法恢复，系统越锐利误差越大，"
                + "接近奈奎斯特频率的部分尤其不准，结果只作粗略参考；开启时会先弹出提示。"
                + "倾角大（10°～45°）但不在这类斜率上时不旋转：程序按到刃边的垂直距离投影，测得的就是刃边法线方向的 MTF，旋转改变不了这个方向。"
                + "<h2 style='margin:12px 0 6px 0'>像素尺寸</h2>"
                + "像素尺寸属于每一张图像：文件里有标定（TIFF、DICOM 等）就自动读取；文件里没有时暂时<b>沿用上一张图像的值</b>，"
                + "输入框会标黄并在结果里提示“未确认”——没换探测器和放大倍数就点输入框旁的<b>对勾（确认）按钮</b>（也可以选本次运行中都用这个值），否则改成正确的值。"
                + "文件里只有普通的分辨率标签（每英寸或每厘米多少像素，例如 300 dpi）时多半是打印 / 屏幕分辨率，同样标为未确认。"
                + "像素尺寸的来源（文件、手动、标定、沿用）会写进导出文件；已加入对比的记录保留自己当时的像素尺寸。"
                + "文件里像素宽、高不等（非方形像素）时，输入框里是宽度，刃边和线对按测量方向自动换算。<br>"
                + "不知道像素尺寸时，点「像素尺寸」右边的<b>尺子</b>按钮，在图像上沿一段<b>实际长度已知</b>的距离画线（例如刃边板的宽度或全长），"
                + "再填入实际长度（mm），程序就算出像素尺寸。勾选「端点自动对齐到明暗边界」时，两端会落在边缘的半灰度处，精度可达亚像素；线越长越准。"
                + "被测物体不贴着探测器时有几何放大，得到的是物体所在平面的像素尺寸。"
                + "<h2 style='margin:12px 0 6px 0'>线对卡</h2>"
                + "<b>画线</b>：沿线对卡画一条线，横穿要分析的线对组，并尽量<b>与线条垂直</b>（按住 Shift 保持水平 / 垂直 / 45°）。"
                + "线宽表示沿线条方向平均的像素数，线条越长可以设得越宽，噪声越小；也可以改用矩形，对整块区域取平均。<br>"
                + "<b>自动摆正</b>：线对卡在图像里是斜的（例如故意斜放 45°，或摆歪了几度）时，程序打开图像就会检测倾斜角并把画面转正，"
                + "这样直接画水平线、框矩形就与线条垂直；也可以点图像上方的「摆正」按钮切换。只旋转显示，剖面直接取原始像素沿条纹法线投影计算，"
                + "<b>不插值</b>，对比度不会因此降低，倾斜时还能按 0.5 像素间隔采样。<br>"
                + "<b>识别</b>：程序按噪声自动设门限找出峰和谷，按条纹间距把它们分成组，并由间距算出实测频率。"
                + "在「标称值」里填入卡上各组的 lp/mm，程序会自动对齐，频率以标称值为准；像素尺寸未知时还能由线对卡反推。"
                + "自动分组不理想时，可以在灰度剖面图上<b>拖动鼠标框出一组</b>，或在列表里删除。<br>"
                + "<b>结果</b>：每组的峰值 / 谷值灰度均值、对比度 (Imax−Imin)/(Imax+Imin)、CTF（峰谷差相对参照组）和按 Coltman 公式换算的 MTF 估计。"
                + "参照组默认取最低频的可信组，也可以点分组列表里的<b>小旗</b>按钮手动指定。"
                + "沿卡的方向频率应当单调变化：不符合这个顺序的组标为“疑似混叠”或“疑似误识别”（例如条纹前背景里的噪声），不计入结果。<br>"
                + "<b>极限分辨率</b>取 CTF（或对比度）降到阈值处的频率。真实值一定在最后一个达标的组和第一个不达标的组之间；"
                + "两组频率相差不超过 1.3 倍时在两者之间线性插值，相差更多时 CTF 在间隔里明显不是直线、插值会偏高，只给<b>区间</b>（如 2.00～4.00）。"
                + "所有测到的组都达标时只能给<b>下限</b>（≥）。填了标称值、最高的已测组之后剖面上能看到完整的、分辨不出的下一组（灰度居中的一段灰块）时，"
                + "按该组 CTF≈0 插值给出<b>估计</b>（≈；组间隔大时同样只给区间）；看不到完整的下一组、下一组接近奈奎斯特或噪声太大时，只给下限。"
                + "单一数值（插值或估计）按约 ±7% 理解：插值略偏高，估计常略偏低；要更准，请用组间更密的卡。"
                + "这个数字来自高斯模糊、3 线组卡的模拟（条件见使用说明第八节），不是实测图像的误差保证。<br>"
                + "<b>注意</b>：灰度值应来自线性数据（原始数据、做过暗场 / 平场校正）；接近奈奎斯特频率的组读数受采样相位影响，高于奈奎斯特频率会出现混叠。"
                + "<h2 style='margin:12px 0 6px 0'>图像数值与导出</h2>"
                + "有符号 16 位数据和带线性数值校准的文件（如 DICOM 的 Rescale 截距）按文件中的实际数值分析。"
                + "彩色图像默认按亮度转成灰度；调色板图像、多通道图像可以在图像上方的「颜色」里改成按原始数值或只用某个通道。"
                + "带反转灰度查找表的 8 位图像：TIFF、DICOM 等默认按文件里存的原始数值（ImageJ 的反转查找表、MONOCHROME1 的约定），GIF、PNG、BMP 默认按显示的灰度，也可在「颜色」里改。"
                + "导出的 CSV、复制的摘要和图表 PNG 都带上软件版本、图像与帧、颜色和数值的处理方式、像素尺寸及来源、质量状态（直接测量、像素尺寸未确认、采样不足、区间 / 下限等）和全部警告；"
                + "对比图里的每条曲线都单独写明这些信息。"
                + "<h2 style='margin:12px 0 6px 0'>项目</h2>"
                + "「项目 → 保存项目」（Ctrl+Shift+S）把整个分析保存为 .rsproj 文件：图像的位置与校验值、RAW 格式参数、帧、颜色处理、像素尺寸及来源、"
                + "选区和剖面、测量参数、线对的手动分组和参照组，以及全部对比记录（含完整曲线）。打开项目（Ctrl+Shift+O，或直接拖进窗口）会重新打开图像、"
                + "按保存时的参数重新计算，并核对结果是否与保存时一致；图像改过或找不到时会先提示。图像本身不复制进项目，请和项目放在一起保管。"
                + "保存或打开项目后，改动（像素尺寸、选区、参数、手动修改、对比记录的增删改等）会在标题栏显示“（未保存）”，"
                + "关闭窗口、打开另一张图像或另一个项目前会先问要不要保存；只切换模式或图表页不算改动。"
                + "<h2 style='margin:12px 0 6px 0'>输入框</h2>"
                + "改了数字、还没按回车时，数字显示为<b>蓝色</b>：按回车应用，Esc 撤销。保存项目、关闭、打开图像或项目、从 ImageJ 导入、"
                + "导出、复制摘要、加入对比之前，会先像按了回车一样应用（快捷键、菜单和按钮都一样）。"
                + "输入的不是有效数值或超出范围时框标<b>红</b>，这些操作会停下来，说明是哪个框、为什么，输入保留，改正后按回车，或按 Esc 撤销。"
                + "全角数字（输入法的１２．５）和中文句号当小数点都可以；“1e5”“12abc”“Infinity”之类不算数值。"
                + "线对卡的「标称值」列表也一样：改完按回车采用（离开输入框、保存、导出前也会自动采用），Esc 撤销；"
                + "每一项都要是正数，有一项不能识别，整份列表就不采用（框标红，仍按正在使用的列表计算），不会只用能识别的那几项。"
                + "<p style='margin-top:10px; color:" + Theme.hex(Theme.muted()) + "'>" + APP + " " + VERSION
                + " · 基于 ImageJ " + ImageJ.VERSION + " · 界面库 FlatLaf</p>"
                + "</body></html>";
        JLabel l = new JLabel(html);
        l.setBorder(new EmptyBorder(4, 4, 4, 8));
        // taller than most screens (about 1400 px): it scrolls, so the end (projects, version) can be read (1.5.1 cut it off)
        GraphicsConfiguration gc = getGraphicsConfiguration();
        Insets si = Toolkit.getDefaultToolkit().getScreenInsets(gc);
        int maxH = Math.max(300, gc.getBounds().height - si.top - si.bottom - 190);
        Dimension pref = l.getPreferredSize();
        JScrollPane sc = new JScrollPane(l, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(18);
        if (pref.height > maxH) sc.setPreferredSize(new Dimension(pref.width + sc.getVerticalScrollBar().getPreferredSize().width + 4, maxH));
        JOptionPane.showMessageDialog(this, sc, "使用说明 · " + APP + " " + VERSION, JOptionPane.PLAIN_MESSAGE, new ImageIcon(Icons.appIcon(48)));
    }

    private void installDragAndDrop(JComponent root) {
        TransferHandler th = new TransferHandler() {
            public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor); }
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport s) {
                try {
                    List<File> files = (List<File>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (!files.isEmpty()) { final File first = files.get(0); SwingUtilities.invokeLater(() -> openFile(first)); }
                    return true;
                } catch (Exception e) { return false; }
            }
        };
        root.setTransferHandler(th);
        viewer.setTransferHandler(th);
    }

    private void installShortcuts(JComponent root) {
        // Ctrl on Windows/Linux, Cmd on macOS (avoids the deprecated Toolkit.getMenuShortcutKeyMask)
        int mod = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")
                ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        InputMap im = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = root.getActionMap();
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_O, mod), "open");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, mod), "save");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, mod | InputEvent.SHIFT_DOWN_MASK), "saveProject");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_O, mod | InputEvent.SHIFT_DOWN_MASK), "openProject");
        am.put("saveProject", new AbstractAction() { public void actionPerformed(ActionEvent e) { saveProject(false); } });
        am.put("openProject", new AbstractAction() { public void actionPerformed(ActionEvent e) { chooseProject(); } });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_1, mod), "edge");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_2, mod), "lp");
        am.put("open", new AbstractAction() { public void actionPerformed(ActionEvent e) { chooseFile(); } });
        am.put("save", new AbstractAction() { public void actionPerformed(ActionEvent e) { active.save(); } });
        am.put("edge", new AbstractAction() { public void actionPerformed(ActionEvent e) { setMode(edge); } });
        am.put("lp", new AbstractAction() { public void actionPerformed(ActionEvent e) { setMode(lp); } });
    }
}
