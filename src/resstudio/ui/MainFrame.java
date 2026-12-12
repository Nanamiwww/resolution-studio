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
import resstudio.core.Naming;
import resstudio.io.ExportFiles;
import resstudio.io.ProjectIO;
import resstudio.io.CardRecord;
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
    public static final String VERSION = "1.8.0";

    final boolean pluginMode;
    final Preferences prefs = Preferences.userRoot().node("resstudio");
    Naming naming = Naming.DEFAULT;
    private JButton nameButton, undoButton, redoButton, fitSelectionButton;
    private JLabel analysisInfo;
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
    private final CardLayout pages = new CardLayout();
    private final JPanel workspace = new JPanel(pages);
    private final List<SampleProjects> samples = SampleProjects.available();
    private StartPanel start;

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
    private String projectRevision;
    /** Sample projects and incomplete restores must never replace the source by a normal save. */
    private String copyReason;
    String projectRevision() { return projectRevision; }
    private void unbindProject() {
        projectFile = null;
        projectRevision = null;
        copyReason = null;
        savedSnapshot = null;
    }
    /**
     * counts the analyses the window has shown: a new image or an opened project. A project save binds the window to
     * its file only when this did not change while the file was being written
     */
    private int imageGen;

    public MainFrame(boolean pluginMode) {
        super(APP);
        this.pluginMode = pluginMode;
        setIconImages(Icons.appIcons());
        // closing asks first when comparison records would be lost (see requestClose)
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        double um = prefs.getDouble("pixelUm", Preferences.userRoot().node("mtfstudio").getDouble("pixelUm", 0));
        if (!validPixelUm(um)) um = 0;
        pixelModel = new SpinnerNumberModel(um, 0.0, resstudio.core.PixelPitch.MAX_UM, 1.0);

        edge = new EdgeMode(this);
        lp = new LinePairMode(this);

        JPanel root = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.bg()); g.fillRect(0, 0, getWidth(), getHeight()); }
        };
        root.add(buildHeader(), BorderLayout.NORTH);
        workspace.setOpaque(false);
        start = new StartPanel(this, samples);
        workspace.add(start, "start");
        workspace.add(buildCenter(), "analysis");
        root.add(workspace, BorderLayout.CENTER);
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
            public void selectionUpdated() { updateSelectionActions(); }
            public void beginSelection() {
                if (calib == null) active.selections.begin();
                else calib.beginDrag();
                updateSelectionActions();
            }
            public void cancelSelection() {
                if (calib != null) calib.cancelDrag();
                else active.selections.cancel();
                updateSelectionActions();
            }
            public void roiChanged(Rectangle roi, boolean finished) {
                if (calib != null) return;
                if (finished) active.selections.finish();
                active.roiChanged(roi, finished);
            }
            public void lineChanged(Line2D.Double line, boolean finished) {
                if (calib != null) calib.lineChanged(line, finished);
                else {
                    if (finished) active.selections.finish();
                    active.lineChanged(line, finished);
                }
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
                if (!start.isVisible()) initialDividers();
            }
            public void windowClosing(WindowEvent e) { requestClose(); }
        });
        // "（未保存）" in the title: the analysis is compared with its project file (a few kB, cheap) now and then
        titleTimer = new javax.swing.Timer(700, e -> updateTitle());
        titleTimer.start();
        installDragAndDrop(root);
        installShortcuts(root);

        GraphicsConfiguration screen=getGraphicsConfiguration();
        Rectangle desktop=screen.getBounds();
        Insets taskbar=Toolkit.getDefaultToolkit().getScreenInsets(screen);
        int availableW=desktop.width-taskbar.left-taskbar.right;
        int availableH=desktop.height-taskbar.top-taskbar.bottom;
        setMinimumSize(new Dimension(Math.min(900,availableW),Math.min(580,availableH)));
        setSize(Math.min(1440,availableW),Math.min(900,availableH));
        setLocationRelativeTo(null);
        setMode("lp".equals(prefs.get("mode", "edge")) ? lp : edge);
        setStatus("就绪    |    F1 使用指南");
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
        Widgets.FlatButton ruler = Widgets.toolButton("ruler", "按已知长度标定像素尺寸", 26);
        ruler.setAlignmentY(0.5f);
        ruler.addActionListener(e -> startCalibration());
        p.add(ruler);
        final Widgets.FlatButton ok = Widgets.toolButton("check", "确认像素尺寸与适用范围", 26);
        ok.setAlignmentY(0.5f);
        ok.addActionListener(e -> {
            // a number typed into the field is the user's own value: applied, it needs no confirmation
            if (!commitPendingEdits("确认像素尺寸")) return;
            if (!pixelUnconfirmed()) { setStatus("已采用输入的像素尺寸 " + pixelValueText() + "（" + pixelSourceLabel() + "）"); return; }
            JPopupMenu m = new JPopupMenu();
            String v = fmtUm(pixelMm()) + " µm";
            JMenuItem one = new JMenuItem("仅当前图像  ·  " + v);
            one.addActionListener(ev -> confirmPixel(false));
            JMenuItem all = new JMenuItem("当前及后续无标定图像  ·  " + v);
            all.setToolTipText("适用于同一设备和倍率。修改标定或退出后恢复逐张确认。");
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
    static boolean validPixelUm(double um) {
        return um >= 0 && um <= resstudio.core.PixelPitch.MAX_UM && (um == 0 || um / 1000 > 0);
    }

    void setPixelUm(double um, int source) {
        if (!validPixelUm(um)) {
            setStatus("像素尺寸超出范围（0–100000 µm），未应用");
            return;
        }
        double before = pixelModel.getNumber().doubleValue();
        if (source == PX_CALIB || source == PX_CARD) {   // measured on this image: its own shape, and a new decision
            pixelAspect = imageAspect();
            batchUm = Double.NaN;
        }
        settingPixel = true;
        try {
            pixelSource = um > 0 ? source : PX_NONE;
            pixelModel.setValue(um);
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
        String message = "已确认像素尺寸 " + fmtUm(pixelMm()) + " µm";
        if (batch) setStatus(message + " · 本次运行沿用于无标定图像", message + "。仅用于后续无标定图像，修改像素尺寸后恢复逐张确认。");
        else setStatus(message);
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
            return "像素尺寸 " + pixelValueText() + " 来自分辨率标签（" + dpiText() + "），未确认。请核对像素间距和放大倍率。";
        return "像素尺寸 " + pixelValueText() + " 沿用自"
                + (inheritedFrom != null ? "上一张图像「" + inheritedFrom + "」" : "上次设置")
                + "，未确认。请核对像素间距和放大倍率。";
    }

    static String fmtUm(double mm) { return resstudio.core.Provenance.um(mm); }

    /** outline, tooltip and confirm button of every pixel-size field */
    private void updatePixelState() {
        boolean warn = pixelUnconfirmed();
        String tip = "<html>像素宽度（µm）。填 0 使用 cycles/pixel，点击尺子按已知长度标定。"
                + "<br>来源　" + esc(pixelSourceLabel())
                + (nonSquare() ? String.format(Locale.US, "<br>非方形像素，像素高度 = 宽度 × %.4g。按测量方向换算。", pixelAspect) : "")
                + (warn ? "<br><b>请核对像素间距和放大倍率。</b>" : "") + "</html>";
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
        if (img == null) { setStatus("请先打开图像"); return; }
        if (calib != null) { calib.toFront(); return; }
        CalibrationTool c = new CalibrationTool(this);   // first, so a failure leaves the mode untouched
        active.deactivate();
        viewer.setTool(ImageViewer.TOOL_LINE);
        viewer.setLineWidth(1);
        viewer.setLineArrow(false);
        viewer.setLine(null);
        calib = c;
        updateSelectionActions();
        viewerHint.setText("沿已知长度画线 · 拖动端点微调 · Shift 约束方向 · Esc 清除");
        setStatus("沿已知距离画线，输入实际长度（mm）");
        calib.show();
        viewer.repaint();
    }

    /** closes the calibration tool; with apply the measured pixel size is taken over */
    void endCalibration(boolean apply) {
        if (calib == null) return;
        CalibrationTool c = calib;
        if (apply && !c.hasResult()) {
            setStatus("请核对标定线和实际长度");
            return;
        }
        calib = null;
        boolean take = apply;
        double um = take ? c.pixelUm() : 0;
        String msg = take ? c.summary() : "已取消标定";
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
        setStatus(s, s);
    }

    private void setStatus(String s, String full) {
        status.setText(s);
        status.setToolTipText(full == null || full.trim().isEmpty() ? null : "<html><div style='width:440px'>" + esc(full).replace("\n","<br>") + "</div></html>");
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

    String baseName() {
        String s = naming.project.isEmpty() ? Naming.stem(imageName()) : naming.project;
        return Naming.safeStem(s);
    }

    Naming.Context context(Naming n, boolean card, long time) {
        return new Naming.Context(n.labels(card), imageName(), img == null ? -1 : img.isAverage() ? 0 : img.getFrame(),
                card ? lp.profileDirection() : Naming.Context.direction(edge.currentResult()), time);
    }

    String exportName(boolean card, String type, String extension) {
        return context(naming, card, System.currentTimeMillis()).file(naming.filePattern, type, extension);
    }

    // Multi-source exports must not inherit a single image's sample, frame or region.
    String collectionName(String type, String extension) {
        String project = edge.commonProject();
        return Naming.safeStem((project.isEmpty() ? "" : project + "_") + type) + extension;
    }

    void showNaming() {
        if (img == null) { setStatus("请先打开图像"); return; }
        if (commitPendingEdits("命名")) new NamingDialog(this).setVisible(true);
    }

    void setNaming(Naming n) {
        naming = n;
        refreshIdentity();
        updateTitle();
        setStatus("命名设置已更新");
    }

    private void refreshIdentity() {
        nameButton.setEnabled(img != null);
        String text = naming.labels(active == lp).describe();
        analysisInfo.setText(text);
        analysisInfo.setToolTipText("<html>" + esc(text) + "</html>");
        analysisInfo.setVisible(!text.isEmpty());
        if (img != null) {
            imageInfo.setText(img.describe());
            imageInfo.setToolTipText("<html>" + esc(img.describe()) + "</html>");
        }
    }

    private File selectDestination(String title, String defName, String ext) {
        JFileChooser fc = new JFileChooser(prefs.get("lastSaveDir", prefs.get("lastDir", System.getProperty("user.home"))));
        fc.setDialogTitle(title);
        fc.setSelectedFile(ExportFiles.available(fc.getCurrentDirectory(), defName, ext));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return null;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(ext)) f = new File(f.getParentFile(), f.getName() + ext);
        return f;
    }

    private boolean confirmOverwrite(File f) {
        return JOptionPane.showConfirmDialog(this, f.getName() + " 已存在，要覆盖吗？", "文件已存在",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
    }

    File chooseSave(String title, String defName, String ext) {
        File f = selectDestination(title, defName, ext);
        if (f == null || (f.exists() && !confirmOverwrite(f))) return null;
        prefs.put("lastSaveDir", f.getParent());
        return f;
    }

    /** amber (warning) or red (error) note box */
    static JComponent note(String text, final boolean error) {
        JLabel l = new JLabel("<html><div style='line-height:1.35'>" + esc(text) + "</div></html>");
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

    static JComponent details(String title, String text) {
        JButton button = new JButton(title + "…");
        button.setAlignmentX(0);
        button.addActionListener(e -> showDetails(button, title, text));
        return button;
    }

    private static void showDetails(Component parent, String title, String text) {
        JTextArea area = new JTextArea(text, Math.min(15, 4 + text.length() / 34), 38);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.font(Font.PLAIN, 14));
        area.setBorder(new EmptyBorder(12,12,12,12));
        area.setCaretPosition(0);
        JOptionPane.showMessageDialog(parent, new JScrollPane(area), title, JOptionPane.PLAIN_MESSAGE);
    }

    /** a neutral (blue) note for information that is not a warning */
    static JComponent info(String text) {
        JLabel l = new JLabel("<html><div style='line-height:1.35'>" + esc(text) + "</div></html>") {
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

    /** The native title bar owns the application icon, name and project status. */
    private JComponent buildHeader() {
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
        open.setToolTipText("打开图像或项目（Ctrl+O），支持拖放");
        open.addActionListener(e -> chooseFile());
        final Widgets.FlatButton proj = new Widgets.FlatButton("项目", "project", Widgets.FlatButton.SECONDARY, true, 32);
        proj.setToolTipText("保存、恢复项目及管理记录");
        proj.addActionListener(e -> projectMenu().show(proj, 0, proj.getHeight() + 4));
        final Widgets.FlatButton ijBtn = new Widgets.FlatButton("ImageJ", "imagej", Widgets.FlatButton.SECONDARY, true, 32);
        ijBtn.setToolTipText("打开 ImageJ 或传送图像与选区");
        ijBtn.addActionListener(e -> imageJMenu().show(ijBtn, 0, ijBtn.getHeight() + 4));
        final Widgets.FlatButton exp = new Widgets.FlatButton("导出", "export", Widgets.FlatButton.SECONDARY, true, 32);
        exp.setToolTipText("导出数据、图表或结果摘要");
        exp.addActionListener(e -> {
            if (!commitPendingEdits("导出")) return;    // the menu then offers what the applied numbers give
            JPopupMenu m = new JPopupMenu();
            active.fillExportMenu(m);
            m.addSeparator();
            JMenuItem report=new JMenuItem("实验报告（HTML）…");
            report.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_P,menuMask()|InputEvent.SHIFT_DOWN_MASK));
            report.addActionListener(a->LabExports.report(this));m.add(report);
            JMenuItem share=new JMenuItem("分享项目副本（ZIP）…");
            share.setEnabled(img!=null||recordCount()>0);
            share.addActionListener(a->shareProject());m.add(share);
            m.show(exp, 0, exp.getHeight() + 4);
        });
        Widgets.FlatButton help = Widgets.toolButton("help", "使用指南（F1）", 32);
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

        Widgets.ToolRow row = new Widgets.ToolRow();
        row.setName("analysis.toolbar");
        row.add(modes);
        row.add(actions);
        JPanel header = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) { g.setColor(Theme.card()); g.fillRect(0, 0, getWidth(), getHeight()); }
            @Override public void updateUI() {
                super.updateUI();
                setBorder(new javax.swing.border.CompoundBorder(new MatteBorder(0, 0, 1, 0, Theme.cardBorder()),
                        new EmptyBorder(8, 12, 8, 12)));
            }
        };
        header.add(row);
        return header;
    }

    private JComponent buildCenter() {
        Widgets.Card imageCard = new Widgets.Card(new BorderLayout(0, 10));
        imageCard.setBorder(new EmptyBorder(12, 14, 14, 14));
        JPanel ih = new JPanel(new BorderLayout(8, 0));
        ih.setOpaque(false);
        JPanel il = new JPanel(new BorderLayout(8, 0));
        il.setOpaque(false);
        il.add(Widgets.title("图像"), BorderLayout.WEST);
        imageInfo = Widgets.muted("未打开图像");
        imageInfo.putClientProperty("html.disable", true);
        il.add(imageInfo);
        analysisInfo = new JLabel();
        analysisInfo.putClientProperty("html.disable", true);
        analysisInfo.setFont(Theme.font(Font.BOLD, 12));
        analysisInfo.setVisible(false);
        il.add(analysisInfo, BorderLayout.SOUTH);
        JPanel options = new JPanel();
        options.setOpaque(false);
        options.setLayout(new BoxLayout(options, BoxLayout.X_AXIS));
        frameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        frameRow.setOpaque(false);
        frameMode = new JComboBox<String>(new String[]{"单帧", "全部帧平均"});
        frameMode.setFocusable(false);
        frameMode.setToolTipText("对齐后平均可降低随机噪声。帧间位移可能导致模糊。");
        frameSlider = new JSlider(1, 2, 1);
        frameSlider.setFocusable(false);
        frameSlider.setPreferredSize(new Dimension(140, 24));
        frameLabel = Widgets.muted("1/1");
        frameMode.addActionListener(e -> frameChanged());
        frameSlider.addChangeListener(e -> { if (!frameSlider.getValueIsAdjusting()) frameChanged(); else frameLabel.setText(frameSlider.getValue() + "/" + frameSlider.getMaximum()); });
        frameRow.add(Box.createHorizontalStrut(8));
        frameRow.add(frameMode); frameRow.add(frameSlider); frameRow.add(frameLabel);
        frameRow.setVisible(false);
        options.add(frameRow);
        // colour input: how it becomes the gray values that are analysed (only shown when there is a choice)
        colorRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        colorRow.setOpaque(false);
        colorBox = new JComboBox<String>();
        colorBox.setFocusable(false);
        colorBox.setToolTipText("<html>选择参与分析的灰度数据。设置会写入导出文件。<br>"
                + "RGB 亮度 = 0.299R + 0.587G + 0.114B，也可指定单通道。<br>"
                + "伪彩数据请核对颜色序号与显示亮度。反转查找表请核对原始灰度与显示灰度。</html>");
        colorBox.addActionListener(e -> { if (!fillingColorBox && img != null && colorBox.getSelectedIndex() >= 0) applyColorMode(colorBox.getSelectedIndex()); });
        colorRow.add(Box.createHorizontalStrut(8));
        colorRow.add(Widgets.muted("颜色"));
        colorRow.add(colorBox);
        colorRow.setVisible(false);
        options.add(colorRow);
        options.add(Box.createHorizontalGlue());
        ih.add(options, BorderLayout.SOUTH);
        ih.add(il, BorderLayout.CENTER);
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
        nameButton = new JButton("命名", Icons.get("tag"));
        nameButton.setToolTipText("设置项目、样品、条件、区域及命名模板（F2）");
        nameButton.setEnabled(false);
        nameButton.addActionListener(e -> showNaming());
        tools.add(nameButton); tools.add(Box.createHorizontalStrut(6));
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
        JPanel hintBar = new JPanel(new BorderLayout(8, 0));
        hintBar.setOpaque(false);
        hintBar.add(viewerHint);
        JPanel editing = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        editing.setOpaque(false);
        undoButton = Widgets.toolButton("undo", "撤销选区或线组编辑（Ctrl+Z）", 24);
        redoButton = Widgets.toolButton("redo", "重做选区或线组编辑（Ctrl+Y）", 24);
        fitSelectionButton = Widgets.toolButton("zoom", "缩放至选区（图像区内按 F）", 24);
        undoButton.addActionListener(e -> selectionAction(false));
        redoButton.addActionListener(e -> selectionAction(true));
        fitSelectionButton.addActionListener(e -> { viewer.fitSelection(); viewer.requestFocusInWindow(); });
        editing.add(undoButton); editing.add(redoButton); editing.add(fitSelectionButton);
        hintBar.add(editing, BorderLayout.EAST);
        imageCard.add(hintBar, BorderLayout.SOUTH);

        chartCards = new CardLayout();
        chartHost = new JPanel(chartCards);
        chartHost.setOpaque(false);
        chartHost.add(edge.chartCard(), "edge");
        chartHost.add(lp.chartCard(), "lp");

        chartHost.setPreferredSize(new Dimension(600, 320));
        // Leave the two-row chart toolbar and the plot visible at the minimum window size.
        chartHost.setMinimumSize(new Dimension(300, 224));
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

    private void showAnalysis() {
        if (!start.isVisible()) return;
        pages.show(workspace, "analysis");
        // A hidden split pane keeps its old divider positions when the start page is resized.
        if (isShowing()) {
            validate();
            initialDividers();
            mainSplit.validate();
        }
    }

    private void initialDividers() {
        int w = mainSplit.getWidth();
        int room = w - mainSplit.getDividerSize() - sideScroll.getMinimumSize().width;
        mainSplit.setDividerLocation(Math.max(0, Math.min(room, Math.max(500, w - 410))));
        int lower = leftSplit.getBottomComponent().getMinimumSize().height + leftSplit.getDividerSize();
        leftSplit.setDividerLocation(Math.max(0, Math.min((int) (leftSplit.getHeight() * 0.54),
                leftSplit.getHeight() - lower)));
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
        status.putClientProperty("html.disable", true);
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
        viewer.cancelGesture();
        endCalibration(false);
        // the fields of the mode left behind: a number typed without Enter is applied, text that is no number dropped
        String dropped = active == null ? null : settlePendingEdits(active);
        ViewTransform before = img == null ? null : view();
        if (active != null) active.deactivate();
        active = m;
        start.mode(m == lp);
        refreshIdentity();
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
                        ? String.format(Locale.US, "视图已旋转 %.2f° · 按原始像素测量", Math.abs(view().angleDeg))
                        : "刃边 MTF · 已恢复原始方向，避免旋转插值";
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
            JOptionPane.showMessageDialog(this, "<html><div style='width:420px'>" + esc(ex.getMessage()) + "</div></html>", "导入失败", JOptionPane.ERROR_MESSAGE);
            setStatus("未能导入 " + f.getName() + "：" + ex.getMessage());
            return;
        }
        setImage(li, null, null, 1);
    }

    public void setImage(LoadedImage li, Rectangle rect, Line2D line, int lineWidth) {
        setImage(li, rect, line, lineWidth, 1);
    }

    private void setImage(LoadedImage li, Rectangle rect, Line2D line, int lineWidth, int initialFrame) {
        if (!restoring && projectFile != null) { unbindProject(); updateTitle(); }   // a new image starts a new analysis
        endCalibration(false);
        openSeq++;                          // files still loading in the background no longer replace this one
        imageGen++;
        setCursor(Cursor.getDefaultCursor());
        String previous = img == null ? null : img.name;
        if (img != null && img != li) img.cancelBackgroundHash();
        img = li;
        showAnalysis();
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
        if (!restoring) { naming = NamingDialog.defaults(prefs); lastProjectReport = null; }
        refreshIdentity();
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
        boolean invalidCalibration = !validPixelUm(cal * 1000);
        if (invalidCalibration) {
            // Reject an unsupported file calibration instead of clipping it or inheriting another image's pitch.
            pixelAspect = 1;
            setPixelUm(0, PX_NONE);
            pixelNote = "。文件标定超出范围，请核对长度单位后重新标定。";
        } else if (cal > 0 && li.pixelSizeFromDensityTag() && !Double.isNaN(batchUm) && Math.abs(cal * 1000.0 - batchUm) <= 0.001 * batchUm) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_DPI_OK);   // the same value the user confirmed for this run
            pixelNote = "。按 " + dpiText() + " 换算，与已确认的 " + pixelValueText() + " 一致。";
        } else if (cal > 0 && li.pixelSizeFromDensityTag()) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_DPI);
            pixelNote = "。按 " + dpiText() + " 换算为 " + pixelValueText()
                    + "（未确认）。该标签可能仅用于打印，请核对像素间距。";
        } else if (cal > 0) {
            pixelAspect = li.pixelAspect();
            setPixelUm(cal * 1000.0, PX_FILE);
            extra = nonSquare()
                    ? String.format(Locale.US, "，已从文件读取像素尺寸：宽 %s × 高 %s µm（非方形像素）", fmtUm(cal), fmtUm(cal * pixelAspect))
                    : String.format(Locale.US, "，已从文件读取像素尺寸 %s µm", fmtUm(cal));
        } else if (!Double.isNaN(batchUm)) {
            pixelAspect = batchAspect;
            setPixelUm(batchUm, PX_BATCH);   // the user confirmed this value for every image without calibration
            pixelNote = "。图像未标定，采用已确认的 " + pixelValueText();
        } else if (pixelMm() > 0) {
            inheritedFrom = previous;
            setPixelUm(pixelModel.getNumber().doubleValue(), PX_INHERITED);
            pixelNote = "。图像未标定，暂时沿用 " + pixelValueText() + "。请核对像素间距和放大倍率。";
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
        String roiNote = "";
        if (line != null) lp.importLine(toView(line), lineWidth);
        else if (rect != null) {
            Rectangle inside = ImageViewer.clipRoi(rect, img.width(), img.height());
            if (inside == null) {
                active.activate();
                roiNote = "选区在图像外，请重新框选";
            } else {
                Rectangle mapped = active == lp ? toView(inside) : inside;
                active.importRect(mapped);
                if (!rect.equals(inside) || !mapped.equals(viewer.getRoi()))
                    roiNote = "选区已裁至图像范围";
            }
        } else active.activate();
        String colour = li.colorNote == null ? "" : "（" + li.colorNote + "）";
        String warn = !li.wasColor ? "" : li.grayInColor ? "。8 位图像可能经过窗宽窗位或伽马处理，请核对灰度线性。"
                : "。伽马校正、伪彩映射可能改变灰度响应，请核对原始数据。";
        String action = pixelUnconfirmed() ? (pixelSource == PX_DPI ? "分辨率标签 " + dpiText() : "沿用像素尺寸")
                + " · " + pixelValueText() + " 未确认" : pixelMm() > 0 ? pixelValueText() : "未标定 · cycles/pixel";
        if (invalidCalibration) action = "文件标定超出范围 · cycles/pixel";
        if (!roiNote.isEmpty()) {
            action = roiNote + " · " + action;
            warn += "。" + roiNote;
        }
        setStatus(action + (li.wasColor ? " · 请核对灰度线性" : "") + "    |    " + li.name,
                "已打开 " + li.name + colour + extra + pixelNote + (turned != null ? "。" + turned : "")
                        + warn + (li.valueNote != null ? "。" + li.valueNote : ""));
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
        refreshIdentity();
        updateColorBox();
        refreshDisplay(false);
        edge.frameChanged();
        lp.frameChanged();
        setStatus("颜色处理已改为：" + img.colorNote);
    }

    // ------------------------------------------------------------------ projects

    void showBatch() { showBatch(java.util.Collections.emptyList()); }

    private void showBatch(List<File> inputs) {
        if (!commitPendingEdits("批量分析")) return;
        BatchDialog dialog = new BatchDialog(this);
        if (!inputs.isEmpty()) SwingUtilities.invokeLater(() -> { if (dialog.isShowing()) dialog.addInputs(inputs); });
        dialog.setVisible(true);
    }

    void openDropped(List<File> files) {
        if (files.isEmpty()) return;
        if (files.size() == 1 && !files.get(0).isDirectory()) openFile(files.get(0));
        else showBatch(files);
    }

    private JPopupMenu projectMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem save = new JMenuItem(copyReason != null ? "保存项目副本…" : projectFile != null ? "保存项目（" + projectFile.getName() + "）" : "保存项目…");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuMask() | InputEvent.SHIFT_DOWN_MASK));
        save.addActionListener(e -> saveProject(false));
        JMenuItem saveAs = new JMenuItem("项目另存为…");
        saveAs.addActionListener(e -> saveProject(true));
        boolean any = img != null || recordCount() > 0;
        save.setEnabled(any);
        if (writing != null) save.setText("再次保存项目");
        saveAs.setEnabled(any && projectFile != null && writing == null);
        JMenuItem open = new JMenuItem("打开项目…");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuMask() | InputEvent.SHIFT_DOWN_MASK));
        open.addActionListener(e -> chooseProject());
        m.add(save);
        if (projectFile != null && copyReason == null) m.add(saveAs);
        m.add(open);
        if (!samples.isEmpty()) {
            JMenu examples = new JMenu("打开示例");
            for (SampleProjects sample : samples) {
                JMenuItem item = new JMenuItem(sample.title, Icons.get(sample.icon));
                item.addActionListener(e -> openProject(sample.file));
                examples.add(item);
            }
            m.add(examples);
        }
        m.addSeparator();
        JMenuItem namingItem = new JMenuItem("命名设置…", Icons.get("tag"));
        namingItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
        namingItem.setEnabled(img != null);
        namingItem.addActionListener(e -> showNaming());
        m.add(namingItem);
        JMenuItem records = new JMenuItem("刃边对比记录…");
        records.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuMask() | InputEvent.SHIFT_DOWN_MASK));
        records.setEnabled(edge.savedCount() > 0);
        records.addActionListener(e -> edge.manage(null));
        m.add(records);
        JMenuItem cards=new JMenuItem("线对测量历史…");
        cards.setEnabled(!lp.history().isEmpty());
        cards.addActionListener(e -> lp.manageHistory());
        m.add(cards);
        JMenuItem batch = new JMenuItem("批量分析…",Icons.get("rect"));
        batch.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B,menuMask()|InputEvent.SHIFT_DOWN_MASK));
        batch.addActionListener(e->showBatch());
        m.add(batch);
        if (lastProjectReport != null) {
            JMenuItem report = new JMenuItem("项目核对报告…");
            report.addActionListener(e -> showDetails(this, "项目核对报告", lastProjectReport));
            m.add(report);
        }
        m.addSeparator();
        JMenuItem about = new JMenuItem("<html><span style='color:" + Theme.hex(Theme.muted()) + "'>移动项目时请同时保留原图和 ImageJ 快照。</span></html>");
        about.setEnabled(false);
        m.add(about);
        return m;
    }

    private static int menuMask() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac") ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
    }

    private void updateTitle() {
        boolean changed = !restoring && writing == null && (projectChanged() || draftChanged() || (projectFile == null && recordsUnsaved()));
        String t = APP + (naming.project.isEmpty() ? "" : " · " + naming.project)
                + (projectFile != null ? " · " + projectFile.getName() : "") + (copyReason != null ? "（只读）" : "") + (changed ? "（未保存）" : "");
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
        saveProject(asAnother,null);
    }
    private void shareProject(){
        if(!commitPendingEdits("分享项目"))return;
        if(projectFile!=null && copyReason==null && !projectChanged() && writing == null) {LabExports.share(this,projectFile);return;}
        if(JOptionPane.showConfirmDialog(this,"先保存当前项目，再生成分享副本？","分享项目",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        saveProject(false,err->{
            if(err==null && projectFile!=null && !projectChanged())LabExports.share(this,projectFile);
            else setStatus("项目尚未完整保存，未生成分享包");
        });
    }
    private void saveProject(boolean asAnother, java.util.function.Consumer<String> onSaved) {
        if (writing != null) {
            // A shortcut during Save As follows the new file only if that write succeeds.
            if (!asAnother) queueSave(writing, onSaved);
            else {
                setStatus("请等待当前项目保存完成再另存");
                if (onSaved != null) onSaved.accept("busy");
            }
            return;
        }
        if (img == null && recordCount() == 0) { setStatus("请先打开图像"); return; }
        if (!commitPendingEdits("保存项目")) return;
        endCalibration(false);
        saveToProject(asAnother, onSaved);
    }

    private void saveToProject(boolean asAnother, java.util.function.Consumer<String> onSaved) {
        if (projectFile != null && !asAnother && copyReason == null) {
            writeProject(projectFile, onSaved);
            return;
        }
        String keep = prefs.get("lastSaveDir", null);
        String dir = copyReason != null ? prefs.get("lastSaveDir", System.getProperty("user.home"))
                : img != null && img.file != null && img.file.getParent() != null ? img.file.getParent()
                : prefs.get("lastProjectDir", prefs.get("lastSaveDir", System.getProperty("user.home")));
        prefs.put("lastSaveDir", dir);
        File f = selectDestination("保存项目", (projectFile != null && naming.project.isEmpty()
                ? Naming.safeStem(Naming.stem(projectFile.getName())) : baseName()) + ProjectIO.EXT, ProjectIO.EXT);
        if (keep != null) prefs.put("lastSaveDir", keep); else prefs.remove("lastSaveDir");
        if (f == null) { if (onSaved != null) onSaved.accept("cancel"); return; }
        SaveTarget target = prepareTarget(f, onSaved);
        if (target == null) return;
        if (target.revision != null && !confirmOverwrite(f)) {
            if (onSaved != null) onSaved.accept("cancel");
            return;
        }
        prefs.put("lastSaveDir", f.getParent());
        writeProject(target, onSaved);
    }

    private static final class SaveTarget {
        final File file;
        final String revision;
        SaveTarget(File file, String revision) { this.file = file; this.revision = revision; }
        boolean matches(File other) {
            return other != null && ProjectIO.normalized(file).equals(ProjectIO.normalized(other));
        }
    }

    private SaveTarget writing, queuedSave;
    private java.util.function.Consumer<String> queuedDone;

    private SaveTarget prepareTarget(File f, java.util.function.Consumer<String> done) {
        try {
            boolean current = projectFile != null && ProjectIO.normalized(f).equals(ProjectIO.normalized(projectFile));
            return new SaveTarget(f, current ? projectRevision : ProjectIO.targetRevision(f));
        } catch (java.io.IOException ex) {
            String error = "无法核对目标文件：" + f.getName();
            setStatus(error, ex.getMessage());
            if (done != null) done.accept(error);
            return null;
        }
    }

    private void queueSave(SaveTarget target, java.util.function.Consumer<String> done) {
        java.util.function.Consumer<String> previous = queuedDone;
        queuedSave = target;
        queuedDone = done;
        setStatus("已排队 · 待保存到 " + target.file.getName());
        if (previous != null) previous.accept("busy");
    }

    void writeProject(File f, java.util.function.Consumer<String> done) {
        if (writing != null && (writing.matches(f) || (projectFile != null &&
                ProjectIO.normalized(projectFile).equals(ProjectIO.normalized(f))))) {
            queueSave(writing, done);
            return;
        }
        SaveTarget target = prepareTarget(f, done);
        if (target != null) writeProject(target, done);
    }

    /**
     * captures the state now and writes it once the image's checksum is known (normally already computed in the
     * background when the image was opened). Only when the window still shows the same analysis afterwards is it bound
     * to the project file and are the comparison records marked as saved — a record added or an image opened while
     * the file was being written is not in it. done (tests) runs on the event thread with null or the error message.
     */
    private void writeProject(final SaveTarget target, final java.util.function.Consumer<String> done) {
        if (writing != null) { queueSave(target, done); return; }
        final File f = target.file;
        final boolean sameFile = target.matches(projectFile);
        final String expected = sameFile ? projectRevision : target.revision;
        String protectedReason = sameFile ? copyReason : null;
        if (SampleProjects.bundled(f)) protectedReason = "示例项目只读。";
        if (protectedReason != null) {
            setStatus(protectedReason + "请选择其他文件名。");
            if (done != null) done.accept(protectedReason);
            return;
        }
        writing = target;
        final java.util.Map<String, Object> root = captureProject();
        final String snapshot = contentSnapshot();   // the same moment: what this file will hold
        final String records = recordsDigest();
        final List<Measurement> recs = edge.frozenRecords();   // same labels and order as root's edge.saved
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
                String revision = ProjectIO.writeChecked(f, root, expected);
                return new String[]{shaProblem, noSha.isEmpty() ? null : String.join("、", noSha),
                        unavailableSnapshots.isEmpty() ? null : String.join("、",unavailableSnapshots), revision};
            }
            protected void done() {
                SaveTarget q = queuedSave;
                java.util.function.Consumer<String> qd = queuedDone;
                writing = queuedSave = null;
                queuedDone = null;
                setCursor(Cursor.getDefaultCursor());
                String err = null, shaProblem = null, recordsNoSha = null, missingSnapshots=null;
                String writtenRevision = null;
                boolean conflict = false;
                try {
                    String[] r = get();
                    shaProblem = r[0]; recordsNoSha = r[1]; missingSnapshots = r[2]; writtenRevision = r[3];
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    conflict = cause instanceof ProjectIO.Conflict;
                    err = cause.getMessage() != null ? cause.getMessage() : "无法写入文件";
                }
                if (err == null) {
                    prefs.put("lastProjectDir", f.getAbsoluteFile().getParent());
                    savedRecords = records;               // these records are in a file now, whatever the window shows
                    boolean sameImage = imageGen == gen;   // another colour handling is the same image
                    StringBuilder msg = new StringBuilder("已保存项目 · ").append(f.getName());
                    if (sameImage) {
                        projectFile = f;
                        projectRevision = writtenRevision;
                        copyReason = null;
                        savedSnapshot = snapshot;    // changes made meanwhile still count as unsaved
                        if (edge.recordsVersion == rv) edge.recordsChanged = false;
                        else msg.append("。保存期间对比记录有改动，请再次保存。");
                        if (projectChanged() && edge.recordsVersion == rv) msg.append("。保存期间分析有改动，请再次保存。");
                        updateTitle();
                    } else msg.append("。保存期间换了图像，当前分析未关联该项目");
                    if (li != null && li.file == null)
                        msg.append("。已在项目旁保存 ImageJ 图像快照，移动项目时请一并复制");
                    if (shaProblem != null)
                        msg.append("。").append(shaProblem).append("。未记录校验值，无法核对图像内容");
                    if (recordsNoSha != null)
                        msg.append("。注意：对比记录用到的图像 ").append(recordsNoSha).append(" 已改变或移走，仅保留文件大小供核对");
                    if (missingSnapshots!=null) msg.append("。以下历史图像快照未能复制，曲线和原有来源信息已保留：").append(missingSnapshots);
                    setStatus(msg.toString(), msg + "\n" + f.getAbsolutePath());
                } else if (conflict) {
                    if (sameFile && gen == imageGen) copyReason = err;
                    updateTitle();
                    setStatus("未覆盖文件 · 请另存副本", err);
                    JOptionPane.showMessageDialog(MainFrame.this, err + "\n当前编辑已保留。请选择其他文件名。",
                            "保存冲突", JOptionPane.WARNING_MESSAGE);
                } else {
                    JOptionPane.showMessageDialog(MainFrame.this, "保存项目失败：" + err, "保存失败", JOptionPane.ERROR_MESSAGE);
                    setStatus("保存项目失败：" + err);
                }
                if (done != null) done.accept(err);
                if (q != null) {
                    // Recheck the latest edits. A failed save or a changed image cancels the request.
                    if (err == null && gen == imageGen && writing == null && target.matches(projectFile)
                            && commitPendingEdits("保存项目")) {
                        endCalibration(false);
                        writeProject(q == target ? new SaveTarget(f, writtenRevision) : q, qd);
                    } else if (qd != null) qd.accept(err == null ? "cancel" : err);
                }
                if (writing == null && !afterSave.isEmpty()) {         // each asks again; one that starts a save queues the rest
                    List<Runnable> waiting = new java.util.ArrayList<Runnable>(afterSave);
                    afterSave.clear();
                    for (Runnable r : waiting) {
                        if (writing != null) afterSave.add(r); else r.run();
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
        root.put("naming", ProjectIO.naming(naming));
        root.put("edge", edge.captureState(light));
        root.put("cardHistory", CardRecord.state(lp.history(), light));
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
        if (viewer.isEditing()) {
            commitBlocked = "请先完成选区，或按 Esc 取消拖动";
            setStatus(commitBlocked);
            return false;
        }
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
        for (JSpinner s : PendingInput.spinnersIn(m.side())) { String d = PendingInput.settle(s); if (d != null) notes.add(d + "，已恢复原值"); }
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
        state.remove("cardHistory");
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
                {"naming", null, "命名设置"}, {"cardHistory", null, "线对历史"},
                {"image", "frame average", "帧"}, {"image", "colorMode", "颜色处理"},
                {"pixel", null, "像素尺寸"}, {"view", null, "线对卡画面方向"},
                {"edge", "roi", "刃边选区"}, {"edge", "oversample hamming derivative rotate", "刃边参数"}, {"edge", "saved", "对比记录"},
                {"lp", "tool line rect width", "线对剖面"}, {"lp", "sensitivity criterion threshold spec", "线对参数"},
                {"lp", "refLock groups unmatched", "线对手动修改"}};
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

    private int recordCount() { return edge.savedCount()+lp.history().size(); }

    private String recordsDigest() {
        return resstudio.io.Json.write(java.util.Arrays.asList(edge.captureState(true).get("saved"),CardRecord.state(lp.history(),true)));
    }

    /** comparison records not in any project file: added, deleted, renamed … since the last save or open */
    boolean recordsUnsaved() { return recordCount() > 0 && !savedRecords.equals(recordsDigest()); }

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
        if (writing != null) {                    // a project is being written: ask again when it is done
            afterSave.add(() -> whenSaved(action, recordsGo, proceed, cancelled));
            setStatus("正在保存项目，保存完后再" + action);
            return;
        }
        boolean changed = projectChanged();
        boolean draft = draftChanged();
        boolean records = projectFile == null && recordsGo && recordsUnsaved();
        if (!changed && !draft && !records) { proceed.run(); return; }
        String q = changed
                ? "项目「" + projectFile.getName() + "」有未保存的改动（" + changeSummary() + "）。" + action + "前保存吗？"
                : draft ? "选区、标定或测量设置尚未保存。" + action + "前保存为项目吗？"
                : recordCount() + " 条对比记录尚未保存。" + action + "前保存为项目吗？";
        Object[] opts = {copyReason != null ? "保存副本…" : changed ? "保存" : "保存项目…", "不保存，直接" + action, "取消"};
        int a = JOptionPane.showOptionDialog(this, "<html><div style='width:400px'>" + esc(q) + "</div></html>",
                action, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
        if (a == 1) { proceed.run(); return; }
        if (a != 0) { if (cancelled != null) cancelled.run(); return; }
        // Edits made while writing still require a decision before closing or opening another project.
        saveToProject(false, err -> {
            if (err == null) whenSaved(action, recordsGo, proceed, cancelled);
            else if (cancelled != null) cancelled.run();
        });
    }

    /** opens a project: finds and checks its image, loads it in the background, then restores the analysis */
    void openProject(final File pf) { openProject(pf, null); }

    void openProject(final File pf, final java.util.function.Consumer<String> done) {
        endCalibration(false);
        whenSaved("打开项目", true, () -> loadProject(pf, done), () -> { if (done != null) done.accept("cancel"); });
    }

    private void loadProject(final File pf, final java.util.function.Consumer<String> done) {
        final int seq = ++openSeq;
        final String state = loadToken();
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        setStatus("正在读取项目 · " + pf.getName());
        new SwingWorker<ProjectIO.Document, Void>() {
            private final List<File> candidates = new java.util.ArrayList<>();
            protected ProjectIO.Document doInBackground() throws Exception {
                ProjectIO.Document doc = ProjectIO.open(pf);
                java.util.Map<String, Object> image = resstudio.io.Json.obj(doc.data, "image");
                if (resstudio.io.Json.str(image, "path") != null) {
                    for (File candidate : ProjectIO.imageCandidates(image, pf)) {
                        File file = candidate.getAbsoluteFile();
                        if (file.isFile() && !candidates.contains(file)) candidates.add(file);
                    }
                }
                return doc;
            }
            protected void done() {
                if (seq != openSeq) { if (done != null) done.accept("cancel"); return; }
                setCursor(Cursor.getDefaultCursor());
                final ProjectIO.Document doc;
                try { doc = get(); }
                catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    String message = cause.getMessage() == null ? "读取失败" : cause.getMessage();
                    JOptionPane.showMessageDialog(MainFrame.this, message, "无法打开项目", JOptionPane.ERROR_MESSAGE);
                    setStatus("无法打开项目 · " + pf.getName(), message);
                    if (done != null) done.accept(message);
                    return;
                }
                resolveProject(pf, doc, candidates, state, seq, done);
            }
        }.execute();
    }

    private void resolveProject(final File pf, final ProjectIO.Document doc, final List<File> candidates,
                                final String state0, final int seq, final java.util.function.Consumer<String> done) {
        final java.util.Map<String, Object> root = doc.data;
        prefs.put("lastProjectDir", pf.getAbsoluteFile().getParent());
        final java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
        boolean hasFile = im != null && resstudio.io.Json.str(im, "path") != null;
        if (hasFile) {
            if (candidates.isEmpty()) {
                Object[] opts = {"找到图像…", "只恢复对比记录", "取消"};
                int a = JOptionPane.showOptionDialog(this, "<html><div style='width:420px'>找不到项目里的图像「" + esc(resstudio.io.Json.str(im, "name")) + "」。<br>原来的位置："
                        + esc(resstudio.io.Json.str(im, "path")) + "<br><br>可重新定位并核对图像，或仅恢复对比记录。</div></html>",
                        "找不到图像", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, opts, opts[0]);
                if (a == 0) {
                    JFileChooser fc = new JFileChooser(pf.getAbsoluteFile().getParentFile());
                    fc.setDialogTitle("找到图像「" + resstudio.io.Json.str(im, "name") + "」");
                    if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) { if (done != null) done.accept("cancel"); return; }
                    candidates.add(fc.getSelectedFile().getAbsoluteFile());
                } else if (a != 1) { if (done != null) done.accept("cancel"); return; }
            }
        }
        if (seq != openSeq) { if (done != null) done.accept("cancel"); return; }
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        setStatus("正在核对来源 · " + pf.getName());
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
                if (seq != openSeq) { if (done != null) done.accept("cancel"); return; }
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
                    if (seq != openSeq) { if (done != null) done.accept("cancel"); return; }
                    if (li != null && Boolean.FALSE.equals(same)) {
                        Object[] opts = {"仍要打开", "取消"};
                        int a = JOptionPane.showOptionDialog(MainFrame.this, "<html><div style='width:420px'>「" + esc(imageFile.getName()) + "」与保存项目时的图像不同"
                                + "（文件大小或校验值不同）。<br>继续打开将重新计算，并要求另存项目副本。</div></html>",
                                "图像已改变", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, opts, opts[1]);
                        if (a != 0) { setStatus("已取消打开项目"); if (done != null) done.accept("cancel"); return; }
                    }
                    String err = applyProject(root, li, pf, same, imageFile, checks);
                    if (err == null && projectFile != null) projectRevision = doc.revision;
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
        if (writing != null) { afterSave.add(() -> afterLoading(state0, action, recordsGo, go, cancelled)); return; }   // a save started meanwhile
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

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    /**
     * puts a project's state in place, computes once, and reports whether the results match the saved ones. The window
     * is bound to the project only when this succeeds completely.
     * @param same true / false: the image is / is not the saved file; null: the project has no checksum to compare with
     * @return null, or the error that stopped the restore
     */
    private String applyProject(java.util.Map<String, Object> root, LoadedImage li, File pf, Boolean same, File imageFile, List<Object[]> checks) {
        unbindProject();                         // bound again below, only after a complete restore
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

    /** Validate even the inactive tool against its own coordinate system before either mode computes. */
    private static boolean clipProjectRoi(java.util.Map<String,Object> state, String key, String label,
                                          int width, int height, List<String> notes) {
        if (state == null) return false;
        Rectangle saved = ProjectIO.rect(state, key);
        if (saved == null) return false;
        Rectangle visible = ImageViewer.clipRoi(saved, width, height);
        if (saved.equals(visible)) return false;
        state.put(key, ProjectIO.rect(visible));
        notes.add(label + (visible == null ? "在视图外，已清除，请重新框选" : "超出视图，已裁去越界部分"));
        return true;
    }

    /** @param checks the comparison records' image files as checked ({@link resstudio.io.ProjectIO#checkSources}) */
    private String applyProjectState(java.util.Map<String, Object> root, LoadedImage li, File pf, Boolean same, File imageFile, List<Object[]> checks) {
        java.util.Map<String, Object> im = resstudio.io.Json.obj(root, "image");
        java.util.Map<String, Object> px = resstudio.io.Json.obj(root, "pixel");
        java.util.Map<String, Object> em = resstudio.io.Json.obj(root, "edge"), lm = resstudio.io.Json.obj(root, "lp");
        List<String> notes = new java.util.ArrayList<String>();
        int badRecords, badEdits = 0;
        boolean adjustedRoi = false;
        List<CardRecord> cardRecords;
        try { cardRecords=CardRecord.read(root); }
        catch (java.io.IOException bad) { return bad.getMessage(); }
        discardPendingEdits();       // typed while the project was loading: it belonged to the analysis replaced now
        restoring = true;
        try {
            if (li != null) {
                naming = ProjectIO.naming(root);
                setImage(li, null, null, 1);
                int cm = resstudio.io.Json.integer(im, "colorMode", -1);
                // a manual choice stays manual, also when it is the one the program would take
                if (cm >= 0 && img.colorModes() != null && cm < img.colorModes().length) applyColorMode(cm, true);
                else if (cm >= 0) notes.add("指定的颜色处理方式不可用，已自动选择");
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
                if (vw != null && vw.get("lpAngle") != null && !(Math.abs(ang) <= 90)) { notes.add("摆正角度无效，已恢复原始方向"); ang = 0; }
                if (Double.isNaN(ang)) ang = 0;
                lpView = ang != 0 ? ViewTransform.straightened(img.width(), img.height(), ang) : null;
                lpViewChecked = explicit;
                lpViewAuto = !explicit;
                autoAngle = Double.NaN;
                ViewTransform cardView = lpViewTransform();
                adjustedRoi = clipProjectRoi(em, "roi", "刃边选区", img.width(), img.height(), notes);
                adjustedRoi |= clipProjectRoi(lm, "rect", "线对选区", cardView.viewW, cardView.viewH, notes);
                badRecords = edge.restoreState(em, true);
                lp.restoreState(lm, true);
                String sn = lm == null ? null : lp.specRestoreNote(resstudio.io.Json.str(root, "app"));
                if (sn != null) notes.add(sn);
                Mode want = "lp".equals(resstudio.io.Json.str(root, "mode")) ? lp : edge;
                if (active != want) setMode(want);
            } else badRecords = edge.restoreRecords(em);   // only the records: the image now shown keeps its analysis
            lp.setHistory(cardRecords);
            if (li == null && recordCount() > 0) showAnalysis();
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
        if (projectFile != null) {
            if (SampleProjects.bundled(pf)) copyReason = "示例项目受保护。";
            else if (badRecords > 0) copyReason = "部分记录未恢复。";
            else if (adjustedRoi) copyReason = "选区超出范围。";
            else if (Boolean.FALSE.equals(same)) copyReason = "图像与项目记录不符。";
            if (copyReason != null) notes.add(copyReason + "保存时请另存副本");
        }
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
        if (badEdits > 0) notes.add(badEdits + " 处手动调整未匹配当前线组，已保留待用");
        if (li != null && lp.refLockLost) notes.add("手动参照组未匹配，已自动选择 CTF 参照组");
        if (li != null && resstudio.io.Json.bool(em, "rotate", false)) notes.add("已恢复实验性旋转计算");
        StringBuilder s = new StringBuilder("已打开项目 ").append(pf.getName());
        if (li == null) s.append(resstudio.io.Json.str(im, "path") == null && im != null
                ? "：项目里的图像来自 ImageJ、没有对应的文件，只恢复了 " : "：没有找到图像，只恢复了 ").append(recordCount()).append(" 条对比记录");
        else {
            s.append("（图像 ").append(imageFile.getName()).append(same == null ? "，缺少校验值，无法确认图像内容"
                    : same ? "，与保存时相同" : "，与保存时不同").append("）");
            s.append(diff.isEmpty() ? "。重新计算的结果与保存时一致" : "。重新计算的结果与保存时不同，差异为 " + diff);
        }
        for (String n : notes) s.append("\n• ").append(n);
        String verdict = li == null ? "仅恢复对比记录" :
                adjustedRoi ? "选区越界 · 请核对后另存" : !diff.isEmpty() ? "重算结果不一致" : Boolean.FALSE.equals(same) ? "来源图像已变化" :
                same == null ? "来源无法核对" : "来源核对通过";
        setStatus(verdict + (notes.isEmpty() ? "" : " · " + notes.size() + " 条说明")
                + "    |    " + pf.getName(), s.toString());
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
            pixelModel.setValue(um);
        } finally { settingPixel = false; }
        updatePixelState();
    }

    File projectFileForTest() { return projectFile; }
    boolean savingForTest() { return writing != null; }

    /**
     * the window's close button: unsaved changes of the project, or comparison records never saved in one, would be
     * lost, so ask first (save, close without saving, or stay)
     */
    void requestClose() {
        if (edge.isPacking()) { setStatus("正在打包对比记录，请在导出完成后关闭"); return; }
        whenSaved("关闭", true, this::closeNow, null);
    }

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
        lp.setHistory(java.util.Collections.emptyList());
        edge.recordsChanged = false;
        unbindProject();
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
        setStatus("已打开 ImageJ · 处理后可导入当前图像");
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
        String note = applyLpView(ViewTransform.straightened(img.width(), img.height(), d.angleDeg));
        autoAngle = lpAngle();
        straightenNote = String.format(Locale.US, "检测到线对卡倾斜 %.2f°，已自动摆正（只转显示，测量仍用原始像素）", Math.abs(d.angleDeg)) + note;
        return straightenNote;
    }

    /** the toolbar toggle: straighten now, or go back to the original orientation */
    void toggleStraighten() {
        if (img == null || active != lp) return;
        endCalibration(false);
        double before = lpAngle();
        if (lpView != null) {
            String note = applyLpView(null);
            userViewChange(before);
            setStatus("已恢复原始方向" + note);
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
        String note = applyLpView(ViewTransform.straightened(img.width(), img.height(), d.angleDeg));
        userViewChange(before);
        setStatus(String.format(Locale.US, "显示旋转 %.2f° · 测量使用原始像素", Math.abs(d.angleDeg)) + note);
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

    private String applyLpView(ViewTransform v) {
        ViewTransform from = view();
        lpView = v;
        refreshDisplay(true);
        updateStraightenButton();
        String note = active == lp ? lp.viewChanged(from, view()) : null;
        return note == null ? "" : " · " + note;
    }

    private void updateStraightenButton() {
        if (straightenBtn == null) return;
        boolean on = active == lp && lpView != null;
        straightenBtn.setEnabled(img != null && active == lp);
        straightenBtn.setActive(on);
        straightenBtn.setToolTipText(active != lp
                ? "仅线对卡可摆正。刃边建议倾斜 2°～5°，旋转插值会影响 MTF。"
                : on ? String.format(Locale.US, "已摆正：旋转了 %.2f°。点击恢复原始方向", Math.abs(lpView.angleDeg))
                     : "自动摆正线对卡，仅旋转显示，测量使用原始像素。");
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
        if (guide!=null) guide.dispose();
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

    private Guide guide;
    void guideTopic(int index) {
        showHelp();
        guide.search.setText("");
        guide.nav.setSelectedValue(index, true);
    }
    void showHelp() {
        if (guide==null || !guide.isDisplayable()) guide=new Guide(this);
        guide.setVisible(true);
        guide.toFront();
    }

    private void installDragAndDrop(JComponent root) {
        TransferHandler th = new TransferHandler() {
            public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor); }
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport s) {
                try {
                    List<File> files = new java.util.ArrayList<>((List<File>)s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor));
                    if (files.isEmpty()) return false;
                    SwingUtilities.invokeLater(() -> openDropped(files));
                    return true;
                } catch (Exception e) { return false; }
            }
        };
        root.setTransferHandler(th);
        start.setTransferHandler(th);
        viewer.setTransferHandler(th);
    }

    void updateSelectionActions() {
        if (undoButton == null) return;
        boolean enabled = img != null && active != null && !calibrating() && !viewer.isEditing();
        undoButton.setEnabled(enabled && active.selections.available(false));
        redoButton.setEnabled(enabled && active.selections.available(true));
        fitSelectionButton.setEnabled(!viewer.isEditing() && viewer.hasSelection());
    }

    private void selectionAction(boolean forward) {
        if (img == null || calibrating() || viewer.isEditing() || !active.selections.available(forward)) return;
        if (!commitPendingEdits(forward ? "重做" : "撤销")) return;
        if (!active.selections.available(forward)) return;
        setStatus(forward ? "已重做编辑" : "已撤销编辑");
        active.selections.apply(forward);
        viewer.requestFocusInWindow();
    }

    private Action selectionKey(final boolean forward) {
        return new AbstractAction() {
            public boolean isEnabled() {
                Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
                return !(focus instanceof javax.swing.text.JTextComponent) && !(focus instanceof JTable)
                        && active != null && !calibrating() && active.selections.available(forward);
            }
            public void actionPerformed(ActionEvent e) { selectionAction(forward); }
        };
    }

    private void installShortcuts(JComponent root) {
        // Ctrl on Windows/Linux, Cmd on macOS (avoids the deprecated Toolkit.getMenuShortcutKeyMask)
        int mod = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")
                ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        InputMap im = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = root.getActionMap();
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, mod), "undoSelection");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, mod), "redoSelection");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, mod | InputEvent.SHIFT_DOWN_MASK), "redoSelection");
        am.put("undoSelection", selectionKey(false));
        am.put("redoSelection", selectionKey(true));
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), "help");
        am.put("help", new AbstractAction() { public void actionPerformed(ActionEvent e) { showHelp(); } });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_B, mod|InputEvent.SHIFT_DOWN_MASK), "batch");
        am.put("batch", new AbstractAction() { public void actionPerformed(ActionEvent e) { showBatch(); } });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_P, mod|InputEvent.SHIFT_DOWN_MASK), "report");
        am.put("report",new AbstractAction(){public void actionPerformed(ActionEvent e){LabExports.report(MainFrame.this);}});
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "naming");
        am.put("naming", new AbstractAction() { public void actionPerformed(ActionEvent e) { showNaming(); } });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_R, mod | InputEvent.SHIFT_DOWN_MASK), "records");
        am.put("records", new AbstractAction() { public void actionPerformed(ActionEvent e) { edge.manage(null); } });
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
