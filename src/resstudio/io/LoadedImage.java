package resstudio.io;

import ij.CompositeImage;
import ij.ImagePlus;
import ij.ImageStack;
import ij.measure.Calibration;
import ij.plugin.ContrastEnhancer;
import ij.process.ByteProcessor;
import ij.process.FloatProcessor;
import ij.process.ImageProcessor;
import ij.process.LUT;

import resstudio.core.PixelSource;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.IndexColorModel;
import java.io.File;
import java.util.Locale;

/**
 * An image opened through ImageJ, plus what the analysis needs from it: one gray channel in physical values.
 *
 * Colour input is turned into gray (luminance by default; the user can pick another way, see {@link #colorModes()}).
 * Stored values are converted with the file's linear value calibration (signed 16-bit data, DICOM rescale
 * intercept / slope), so that contrast and gray values mean the same as in the file.
 */
public class LoadedImage implements PixelSource {
    /** the gray data the analysis reads (colour input already converted); stored values, see {@link #processor()} */
    public final ImagePlus imp;
    /** the image as opened, kept so that the colour handling can be changed */
    public final ImagePlus original;
    public final String name;
    public final File file;
    /** the file held colour (RGB, 16-bit colour TIFF, several channels or a colour palette) and it was turned into gray */
    public final boolean wasColor;
    /** the analysed values were computed from the stored ones (colour → gray, palette → display gray) */
    private final boolean converted;
    /** how the colour became gray (or that a colour lookup table is only used for display), for status and exports; null for gray images */
    public final String colorNote;
    /** every pixel had R = G = B: a gray image saved in a colour format, taken over unchanged */
    public final boolean grayInColor;
    /** what kind of colour input this is (decides the choices of {@link #colorModes()}) */
    public final int colorKind;
    /** chosen way of turning colour into gray, index into {@link #colorModes()} */
    public final int colorMode;
    /** the colour mode was chosen by the program, not by the user */
    public final boolean colorModeAuto;
    /** ImageJ composite visibility at import; null when all channels participate. */
    public final String visibleChannels;
    /** conversion of the stored values (signed data, the file's value calibration), for status and exports; null when none */
    public final String valueNote;
    /** layout typed in for a headerless raw file (null for other files), needed to open it again from a project */
    public ImageOpener.RawLayout raw;
    public boolean imagejSnapshot;
    public String acquisitionId;

    // the file as it was when the image was read (size, modification time) and its SHA-256 then: a project records
    // the identity of what was analysed, also when the file is changed, moved or unreachable by the time it is saved.
    // Shared with the copies made for another colour handling.
    private static final class FileIdentity {
        final File file;
        final long size, modified;
        volatile String sha;
        /** the background computation is no longer wanted (another image was opened) */
        volatile boolean cancelled;
        /** the file as the comparison records measured on it keep it (one for all of them) */
        resstudio.core.ImageSource source;
        FileIdentity(File f) { file = f; size = f.length(); modified = f.lastModified(); }
        boolean changed() { return file.length() != size || file.lastModified() != modified; }
    }
    private FileIdentity ident;
    private static final Object SOURCE_LOCK = new Object();
    /** the source of an image without a file (shared by its copies for another colour handling) */
    private resstudio.core.ImageSource noFileSource;
    // The captured ImageJ pixels remain available while a comparison record still refers to this source.
    private static final java.util.Map<resstudio.core.ImageSource, ImagePlus> memoryImages =
            new java.util.WeakHashMap<resstudio.core.ImageSource, ImagePlus>();

    public static ImagePlus memoryImage(resstudio.core.ImageSource source) {
        synchronized (SOURCE_LOCK) { return memoryImages.get(source); }
    }

    /**
     * the file this image was read from, for a comparison record measured on it (1.5.3): name, path, size, RAW layout
     * and the SHA-256 of the file as it was read (computed in the background, or when a project is saved)
     */
    public resstudio.core.ImageSource source() {
        final FileIdentity id = ident();
        // not the identity's own lock: a checksum being computed holds that one, for seconds with a big file
        synchronized (SOURCE_LOCK) {
            if (id == null) {
                if (noFileSource == null) {
                    noFileSource = new resstudio.core.ImageSource(name, null, -1, null, null);
                    if (acquisitionId==null) acquisitionId=java.util.UUID.randomUUID().toString();
                    noFileSource.acquisitionId=acquisitionId;
                    memoryImages.put(noFileSource,original);
                }
                return noFileSource;
            }
            if (id.source == null) {
                long[] r = raw == null ? null : new long[]{raw.width, raw.height, raw.typeIndex, raw.littleEndian ? 1 : 0, raw.offset, raw.frames};
                id.source = new resstudio.core.ImageSource(imagejSnapshot ? name : id.file.getName(), id.file.getAbsolutePath(), id.size, r, new resstudio.core.ImageSource.Checksum() {
                    public String known() { return id.sha; }
                    public String compute() throws java.io.IOException { return sha256(id, null); }
                });
                id.source.imagejSnapshot = imagejSnapshot;
                id.source.acquisitionId=acquisitionId;
            }
            return id.source;
        }
    }

    /** size of the file when it was read (-1 without a file) */
    public long loadSize() { return ident == null ? -1 : ident.size; }

    private FileIdentity ident() {
        if (ident == null && file != null) ident = new FileIdentity(file);
        return ident;
    }

    /**
     * SHA-256 of the image file as it was read (null without a file). Computed once, from the file, which must still
     * be unchanged since then (same size and modification time); slow for big files, so not on the event thread.
     * @throws java.io.IOException when the file is gone or was changed after it was read
     */
    public String sha256() throws java.io.IOException { return sha256(ident(), null); }

    /**
     * static, so that a background computation holds only the file's identity, not the image with its pixels (1.5
     * beta kept every opened image in memory until its file was read to the end)
     * @param cancel asked while reading; null: read to the end
     * @return the checksum, null when cancelled
     */
    private static String sha256(FileIdentity id, java.util.function.BooleanSupplier cancel) throws java.io.IOException {
        if (id == null) return null;
        synchronized (id) {
            if (id.sha != null) return id.sha;
            if (!id.file.isFile()) throw new java.io.IOException("图像文件已不在原处（" + id.file.getName() + "）");
            if (id.changed()) throw new java.io.IOException("图像文件在打开后被改动过");
            String s = ProjectIO.sha256(id.file, cancel);
            if (s == null) return null;
            if (id.changed()) throw new java.io.IOException("图像文件在计算校验值时被改动");
            id.sha = s;
            return s;
        }
    }

    /** a checksum computed elsewhere for this file in the state it was read (opening a project) */
    public void rememberSha256(String s) {
        FileIdentity id = ident();
        if (id != null) id.sha = s;
    }

    /**
     * starts computing the checksum in the background, so that saving a project does not wait for it. The thread
     * holds only the file's identity and stops when {@link #cancelBackgroundHash()} is called.
     */
    public void hashInBackground() {
        final FileIdentity id = ident();
        if (id == null || id.sha != null) return;
        id.cancelled = false;
        Thread t = new Thread(() -> { try { sha256(id, () -> id.cancelled); } catch (Exception ignored) { } }, "resstudio-sha256");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** another image is shown: the background checksum is not needed now (a project save computes it if it must) */
    public void cancelBackgroundHash() {
        FileIdentity id = ident;
        synchronized (SOURCE_LOCK) {
            // a comparison record measured on this image keeps its file's checksum: that one is still wanted
            if (id != null && id.source == null) id.cancelled = true;
        }
    }

    /**
     * KIND_INVERTED: 8-bit with the inverse gray table 255 … 0 — ImageJ's "inverting LUT" and DICOM MONOCHROME1 keep the
     * data in the stored values, an ordinary picture (GIF, palette PNG / BMP) shows its content through the table
     */
    public static final int KIND_GRAY = 0, KIND_RGB = 1, KIND_CHANNELS = 2, KIND_PALETTE = 3, KIND_INVERTED = 4;

    private final double colorMax;    // stored value of a fully saturated pixel after the colour conversion
    private final double c0, c1;      // physical value = c0 + c1 · stored value (linear value calibration)

    private ImageProcessor averaged;  // lazily computed average of all frames (physical values)
    private final int[][] unsignedPlanes;
    private double[] unsignedMean;
    private ImageProcessor current;   // processor of the current frame (cached: getProcessor() copies)
    private int currentKey = -1;
    private double dispMin, dispMax;
    private int frame = 1;           // 1-based
    private boolean average;

    public LoadedImage(ImagePlus imp, File file) { this(imp, file, -1); }

    /** @param mode way of turning colour into gray (index into {@link #colorModes()}), -1 = chosen automatically */
    public LoadedImage(ImagePlus imp, File file, int mode) {
        this(imp, file, mode, null, null);
    }

    LoadedImage(ImagePlus imp, File file, int mode, int[][] unsignedPlanes) {
        this(imp,file,mode,unsignedPlanes,null);
    }

    public LoadedImage(ImagePlus imp, File file, int mode, String visibleChannels) {
        this(imp,file,mode,null,visibleChannels);
    }

    private LoadedImage(ImagePlus imp, File file, int mode, int[][] unsignedPlanes, String visibleChannels) {
        this.unsignedPlanes = unsignedPlanes;
        this.original = imp;
        this.colorKind = kindOf(imp);
        if (visibleChannels!=null && (colorKind!=KIND_CHANNELS || visibleChannels.length()!=imp.getNChannels()
                || !visibleChannels.matches("[01]+") || !visibleChannels.contains("1")))
            throw new IllegalArgumentException("ImageJ 可见通道与图像不匹配");
        this.visibleChannels=visibleChannels;
        boolean auto = mode < 0;
        if (auto) mode = autoMode(imp, colorKind, file);
        Gray g = toGray(imp, colorKind, mode, auto,visibleChannels);
        this.colorMode = mode;
        this.colorModeAuto = auto;
        this.converted = g.stack != null;
        this.wasColor = converted && colorKind != KIND_INVERTED;
        // 16 / 32-bit data with a colour lookup table: the table only colours the display
        if (g.note == null && colorKind == KIND_GRAY && imp.getBitDepth() != 24 && imp.getProcessor() != null && imp.getProcessor().isColorLut())
            g.note = "伪彩色查找表只用于显示：按原始数值分析，显示改为灰度";
        // 16 / 32-bit data shown with an inverted gray table (e.g. DICOM MONOCHROME1): bright = small values
        if (g.note == null && colorKind == KIND_GRAY && imp.getBitDepth() != 8 && imp.getBitDepth() != 24 && imp.getProcessor() != null && imp.getProcessor().isInvertedLut())
            g.note = "反转的灰度查找表只改变显示（亮处数值小）：按原始数值分析";
        this.colorNote = g.note;
        this.grayInColor = g.stack != null && g.grayOnly;
        this.colorMax = g.max;
        ImagePlus im = imp;
        if (g.stack != null) {
            im = new ImagePlus(imp.getTitle(), g.stack);
            im.setCalibration(imp.getCalibration());
        }
        this.imp = im;
        this.name = imp.getTitle() != null ? imp.getTitle() : (file != null ? file.getName() : "图像");
        this.file = file;
        // the value calibration applies to the stored numbers, so not to luminance computed from RGB or a palette
        double a = 0, b = 1;
        String vn = null;
        Calibration cal = imp.getCalibration();
        boolean storedValues = g.stack == null || colorKind == KIND_CHANNELS;
        if (storedValues && cal != null && cal.calibrated() && (imp.getBitDepth() == 8 || imp.getBitDepth() == 16)) {
            double[] co = cal.getCoefficients();
            if (cal.getFunction() == Calibration.STRAIGHT_LINE && co != null && co.length >= 2 && co[1] != 0 && !Double.isNaN(co[0] + co[1])) {
                a = co[0]; b = co[1];
                if (cal.isSigned16Bit()) vn = "有符号 16 位数据：已换算为文件中的有符号数值（ImageJ 内部存储值 − 32768）";
                else vn = String.format(Locale.US, "已按文件的数值校准换算：数值 = %s + %s × 存储值%s", num(a), num(b),
                        cal.getValueUnit() != null && !cal.getValueUnit().trim().isEmpty() && !"Gray Value".equals(cal.getValueUnit()) ? "（" + cal.getValueUnit() + "）" : "");
            } else vn = "文件带非线性的数值校准，未采用：按存储的原始数值分析";
        }
        this.c0 = a; this.c1 = b;
        this.valueNote = unsignedPlanes == null ? vn : "32 位无符号 RAW：精确读取原始整数，分析及帧平均采用双精度";
        autoContrast(null);
        ident();                         // the file's size and time now, right after it was read
    }

    /** the same image with another colour handling; frame and averaging are kept */
    public LoadedImage withColorMode(int mode) {
        LoadedImage li = new LoadedImage(original, file, mode, unsignedPlanes, visibleChannels);
        li.raw = raw;
        li.imagejSnapshot = imagejSnapshot;
        li.acquisitionId=acquisitionId;
        li.ident = ident();
        li.noFileSource = noFileSource;
        li.setFrame(frame);
        li.setAverage(average);
        li.autoContrast(null);
        return li;
    }

    private static String num(double v) { return v == Math.rint(v) && Math.abs(v) < 1e9 ? String.valueOf((long) v) : String.format(Locale.US, "%.6g", v); }

    // ------------------------------------------------------------------ colour → gray

    /** luminance weights (ITU-R BT.601, as ISO 12233 uses for colour images) */
    static final double WR = 0.299, WG = 0.587, WB = 0.114;

    private static final class Gray {
        ImageStack stack;    // null: the stored values are used as they are
        String note;
        boolean grayOnly = true;
        double max;
    }

    static int kindOf(ImagePlus imp) {
        if (imp.getBitDepth() == 24) return KIND_RGB;
        if (imp.getNChannels() > 1) return KIND_CHANNELS;
        // 8-bit with any table other than the plain gray ramp: what is shown is not what is stored, so there is a choice
        if (imp.getBitDepth() == 8 && imp.getProcessor() != null && imp.getProcessor().getColorModel() instanceof IndexColorModel) {
            IndexColorModel icm = (IndexColorModel) imp.getProcessor().getColorModel();
            if (grayRamp(icm, false)) return KIND_GRAY;
            return grayRamp(icm, true) ? KIND_INVERTED : KIND_PALETTE;
        }
        return KIND_GRAY;
    }

    /** the plain gray table 0 … 255 (inverse = false) or its inverse 255 … 0 */
    static boolean grayRamp(IndexColorModel icm, boolean inverse) {
        if (icm.getMapSize() != 256) return false;
        for (int i = 0; i < 256; i++) {
            int r = icm.getRed(i);
            if (r != icm.getGreen(i) || r != icm.getBlue(i) || r != (inverse ? 255 - i : i)) return false;
        }
        return true;
    }

    /** formats for ordinary pictures: an indexed one holds its content in the colours of its table */
    static boolean pictureFormat(ImagePlus imp, File file) {
        String n = file != null ? file.getName().toLowerCase(Locale.ROOT) : "";
        if (n.endsWith(".gif") || n.endsWith(".png") || n.endsWith(".bmp")) return true;
        if (!n.isEmpty()) return false;
        ij.io.FileInfo fi = imp.getOriginalFileInfo();
        return fi != null && (fi.fileFormat == ij.io.FileInfo.GIF_OR_JPG || fi.fileFormat == ij.io.FileInfo.BMP || fi.fileFormat == ij.io.FileInfo.IMAGEIO);
    }

    /** every entry of the table is gray */
    static boolean grayTable(IndexColorModel icm) {
        for (int i = 0; i < icm.getMapSize(); i++) if (icm.getRed(i) != icm.getGreen(i) || icm.getGreen(i) != icm.getBlue(i)) return false;
        return true;
    }

    /**
     * Palette images: a smooth colour scale (Fire, Jet …) only colours gray data for display, so the stored
     * values are the data (mode 0); a palette in no particular order (GIF, palette PNG / BMP of a picture) holds
     * the colours, so their luminance is used (mode 1). Everything else: luminance (mode 0).
     */
    static int autoMode(ImagePlus imp, int kind, File file) {
        // inverse gray table: ImageJ's inverting LUT / DICOM MONOCHROME1 keep the data in the stored values (TIFF,
        // DICOM …), an ordinary picture (GIF, PNG, BMP) shows its content through the table
        if (kind == KIND_INVERTED) return pictureFormat(imp, file) ? 1 : 0;
        if (kind != KIND_PALETTE) return 0;
        IndexColorModel icm = (IndexColorModel) imp.getProcessor().getColorModel();
        int size = icm.getMapSize();
        if (size < 2) return 0;
        double step = 0;
        for (int i = 1; i < size; i++) {
            int dr = icm.getRed(i) - icm.getRed(i - 1), dg = icm.getGreen(i) - icm.getGreen(i - 1), db = icm.getBlue(i) - icm.getBlue(i - 1);
            step += Math.sqrt(dr * dr + dg * dg + db * db);
        }
        return step / (size - 1) < 20 ? 0 : 1;
    }

    /**
     * the colour handling of a palette image was chosen by the program, and the other one is just as plausible: the
     * colour index may be the data shown in false colour, or the colours may be the picture. A short label for the
     * quality status; null for other images and for a choice the user made.
     */
    public String colorAssumption() {
        if (!colorModeAuto || colorKind != KIND_PALETTE) return null;
        if (grayPalette()) return colorMode == 0 ? "灰度查找表按原始数值（自动判断）" : "灰度查找表按表里的灰度（自动判断）";
        return colorMode == 0 ? "调色板按颜色序号（自动判断）" : "调色板按颜色亮度（自动判断）";
    }

    private boolean grayPalette() {
        ImageProcessor op = original.getProcessor();
        return op != null && op.getColorModel() instanceof IndexColorModel && grayTable((IndexColorModel) op.getColorModel());
    }

    /** the same as a sentence for the result notes (null when there is no such assumption) */
    public String colorAssumptionNote() {
        if (colorAssumption() == null) return null;
        if (grayPalette()) return colorMode == 0
                ? "颜色：程序自动判断按原始数值分析（灰度查找表只改变显示）。如果查找表里的灰度才是要分析的数值，请在图像上方的「颜色」里改为「按调色板颜色的亮度」（即表里的灰度）"
                : "颜色：程序自动判断按查找表里的灰度分析（灰度排列杂乱，像普通图片）。如果原始数值本身就是数据，请在图像上方的「颜色」里改为「按原始数值（颜色序号）」";
        return colorMode == 0
                ? "颜色：程序自动判断按颜色序号分析（调色板颜色平滑过渡，像伪彩色显示）。如果这是普通的彩色图片，请在图像上方的「颜色」里改为「按调色板颜色的亮度」"
                : "颜色：程序自动判断按调色板颜色的亮度分析（调色板颜色排列杂乱，像普通图片）。如果颜色序号本身就是数据（伪彩色），请在图像上方的「颜色」里改为「按原始数值（颜色序号）」";
    }

    /** the ways this image's colour can become gray (labels for a choice box); null when there is nothing to choose */
    public String[] colorModes() {
        switch (colorKind) {
            case KIND_PALETTE: return new String[]{"按原始数值（颜色序号）", "按调色板颜色的亮度"};
            case KIND_INVERTED: return new String[]{"按原始数值（文件里存的数，亮处数值小）", "按显示的灰度（255 − 原始数值）"};
            case KIND_RGB: return grayInColor && colorMode == 0 ? null : new String[]{"按亮度合成", "只用 R 通道", "只用 G 通道", "只用 B 通道"};
            case KIND_CHANNELS: {
                int n = original.getNChannels();
                String[] s = new String[n + 1];
                s[0] = visibleChannels==null ? "按显示颜色合成亮度" : "按 ImageJ 导入时可见通道合成亮度";
                for (int c = 1; c <= n; c++) s[c] = "只用通道 " + c;
                return s;
            }
            default: return null;
        }
    }

    static Gray toGray(ImagePlus imp, int kind, int mode, boolean auto, String visible) {
        int w = imp.getWidth(), h = imp.getHeight(), n = w * h;
        Gray g = new Gray();
        String manual = auto ? "" : "（手动选择）";
        if (kind == KIND_RGB) {                       // RGB (JPEG, PNG, BMP, ordinary colour TIFF …)
            g.stack = new ImageStack(w, h);
            int ch = mode >= 1 && mode <= 3 ? mode : 0;
            for (int i = 1; i <= imp.getStackSize(); i++) {
                int[] px = (int[]) imp.getStack().getProcessor(i).getPixels();
                float[] y = new float[n];
                for (int k = 0; k < n; k++) {
                    int c = px[k], r = (c >> 16) & 0xff, gr = (c >> 8) & 0xff, b = c & 0xff;
                    if (!(r == gr && gr == b)) g.grayOnly = false;
                    y[k] = ch == 1 ? r : ch == 2 ? gr : ch == 3 ? b : r == gr && gr == b ? r : (float) (WR * r + WG * gr + WB * b);
                }
                g.stack.addSlice(new FloatProcessor(w, h, y));
            }
            g.max = 255;
            if (ch > 0) g.note = "彩色图像只取 " + "RGB".charAt(ch - 1) + " 通道分析" + manual;
            else g.note = g.grayOnly ? "彩色格式的灰度图，已直接取灰度" : "彩色已按亮度 0.299R+0.587G+0.114B 转为灰度" + manual;
            return g;
        }
        if (kind == KIND_CHANNELS) {                  // several channels: 16-bit colour TIFF, composite images
            int nc = imp.getNChannels();
            double[] wt = new double[nc];
            boolean rgbWeights = false;
            if (mode >= 1 && mode <= nc) wt[mode - 1] = 1;
            else {
                // each channel counts with the luminance of the colour it is shown in (red / green / blue for a colour
                // TIFF, i.e. 0.299 / 0.587 / 0.114); without channel colours: the first three as R, G, B, or the mean
                double sum = 0;
                if (imp instanceof CompositeImage && ((CompositeImage) imp).getLuts() != null && ((CompositeImage) imp).getLuts().length >= nc) {
                    LUT[] luts = ((CompositeImage) imp).getLuts();
                    for (int c = 0; c < nc; c++) {
                        wt[c] = (WR * luts[c].getRed(255) + WG * luts[c].getGreen(255) + WB * luts[c].getBlue(255)) / 255.0;
                        sum += wt[c];
                    }
                }
                if (!(sum > 0)) {
                    java.util.Arrays.fill(wt, 0);
                    if (nc >= 3) { wt[0] = WR; wt[1] = WG; wt[2] = WB; } else java.util.Arrays.fill(wt, 1.0 / nc);
                    sum = 1;
                }
                if (visible!=null) {
                    sum=0;
                    for (int c=0;c<nc;c++) { if (visible.charAt(c)=='0') wt[c]=0; sum+=wt[c]; }
                    if (!(sum>0)) for (int c=0;c<nc;c++) if (visible.charAt(c)=='1') { wt[c]=1; sum++; }
                }
                for (int c = 0; c < nc; c++) wt[c] /= sum;
                rgbWeights = nc == 3 && Math.abs(wt[0] - WR) < 1e-6 && Math.abs(wt[1] - WG) < 1e-6 && Math.abs(wt[2] - WB) < 1e-6;
            }
            g.stack = new ImageStack(w, h);
            int nz = imp.getNSlices(), nt = imp.getNFrames();
            for (int t = 1; t <= nt; t++)
                for (int z = 1; z <= nz; z++) {
                    float[] y = new float[n];
                    for (int c = 0; c < nc; c++) {
                        if (wt[c] == 0) continue;
                        ImageProcessor ip = imp.getStack().getProcessor(imp.getStackIndex(c + 1, z, t));
                        for (int k = 0; k < n; k++) y[k] += (float) (wt[c] * ip.getf(k));
                    }
                    g.stack.addSlice(new FloatProcessor(w, h, y));
                }
            g.grayOnly = false;
            g.max = imp.getBitDepth() == 16 ? 65535 : imp.getBitDepth() == 8 ? 255 : 0;
            if (mode >= 1 && mode <= nc) g.note = nc + " 个通道中只取通道 " + mode + " 分析" + manual;
            else if (visible!=null) {
                java.util.List<String> channels=new java.util.ArrayList<>();
                for (int c=0;c<nc;c++) if (visible.charAt(c)=='1') channels.add(Integer.toString(c+1));
                g.note="按 ImageJ 导入时可见通道 "+String.join("、",channels)+" 的显示颜色合成亮度"+manual;
            } else g.note = (rgbWeights ? "3 个颜色通道已按亮度 0.299R+0.587G+0.114B 合成灰度" : nc + " 个通道已按各自显示颜色的亮度合成灰度") + manual;
            return g;
        }
        if (kind == KIND_INVERTED) {
            String hint = auto ? "（自动判断，可在「颜色」里改为" + (mode == 0 ? "按显示的灰度）" : "按原始数值）") : manual;
            if (mode == 0) {
                g.note = "反转灰度查找表（亮处数值小）：按文件里存的原始数值分析，显示与文件一致" + hint;
                return g;
            }
            g.stack = new ImageStack(w, h);
            for (int i = 1; i <= imp.getStackSize(); i++) {
                byte[] px = (byte[]) imp.getStack().getProcessor(i).getPixels();
                float[] y = new float[n];
                for (int k = 0; k < n; k++) y[k] = 255 - (px[k] & 0xff);
                g.stack.addSlice(new FloatProcessor(w, h, y));
            }
            g.max = 255;
            g.grayOnly = false;
            g.note = "反转灰度查找表：按显示的灰度（255 − 原始数值）分析" + hint;
            return g;
        }
        if (kind == KIND_PALETTE) {
            if (mode == 0) {                           // the stored values are the data; the palette only colours them
                boolean gray = grayTable((IndexColorModel) imp.getProcessor().getColorModel());
                g.note = !auto ? "调色板图像按原始数值（颜色序号）分析，显示改为灰度" + manual
                        : gray ? "灰度查找表只改变显示（非线性或不是 0～255 的直线）：按原始数值分析，显示改为线性灰度（判断不对可在「颜色」里改为按查找表的灰度）"
                        : "调色板颜色平滑过渡，判断为伪彩色显示：按原始数值分析，显示改为灰度（判断不对可在「颜色」里改为按颜色亮度）";
                return g;
            }
            IndexColorModel icm = (IndexColorModel) imp.getProcessor().getColorModel();
            int size = icm.getMapSize();
            float[] lum = new float[256];
            for (int i = 0; i < 256; i++) {
                int j = Math.min(i, size - 1), r = icm.getRed(j), gr = icm.getGreen(j), b = icm.getBlue(j);
                lum[i] = r == gr && gr == b ? r : (float) (WR * r + WG * gr + WB * b);
                g.max = Math.max(g.max, lum[i]);
            }
            g.stack = new ImageStack(w, h);
            for (int i = 1; i <= imp.getStackSize(); i++) {
                byte[] px = (byte[]) imp.getStack().getProcessor(i).getPixels();
                float[] y = new float[n];
                for (int k = 0; k < n; k++) y[k] = lum[px[k] & 0xff];
                g.stack.addSlice(new FloatProcessor(w, h, y));
            }
            g.grayOnly = false;
            g.note = "调色板图像已按各颜色的亮度转为灰度" + (auto ? "（自动判断，可在「颜色」里改为按原始数值）" : manual);
            return g;
        }
        return g;                                      // gray: nothing to do
    }

    public int width() { return imp.getWidth(); }
    public int height() { return imp.getHeight(); }
    public int frames() { return imp.getStackSize(); }
    /** 24 for colour input; 8 for an inverse-gray-table image analysed as displayed (values 0 … 255); else the image's */
    public int bitDepth() { return wasColor ? 24 : converted ? 8 : imp.getBitDepth(); }

    public int getFrame() { return frame; }
    public void setFrame(int f) { frame = Math.max(1, Math.min(frames(), f)); }
    public boolean isAverage() { return average && frames() > 1; }
    public void setAverage(boolean a) { average = a; }

    /** stored values are converted (c0 + c1 · stored) before analysis and display */
    public boolean valuesConverted() { return c0 != 0 || c1 != 1; }

    /** the processor that feeds both display and analysis, in physical values */
    public ImageProcessor processor() {
        int key = isAverage() ? 0 : frame;
        if (current != null && key == currentKey) return current;
        if (isAverage()) {
            if (averaged == null) averaged = physical(average(imp));
            current = averaged;
        } else current = physical(imp.getStack().getProcessor(frame));
        currentKey = key;
        return current;
    }

    /** mean of all frames in floating point (ImageJ's projection rounds 8 / 16-bit data back to integers) */
    private static ImageProcessor average(ImagePlus imp) {
        ImageStack st = imp.getStack();
        int w = imp.getWidth(), h = imp.getHeight(), n = w * h, frames = st.getSize();
        double[] acc = new double[n];
        for (int k = 1; k <= frames; k++) {
            ImageProcessor ip = st.getProcessor(k);
            for (int i = 0; i < n; i++) acc[i] += ip.getf(i);
        }
        float[] out = new float[n];
        for (int i = 0; i < n; i++) out[i] = (float) (acc[i] / frames);
        return new FloatProcessor(w, h, out);
    }

    private ImageProcessor physical(ImageProcessor ip) {
        if (!valuesConverted()) return ip;
        int n = ip.getWidth() * ip.getHeight();
        float[] v = new float[n];
        for (int k = 0; k < n; k++) v[k] = (float) (c0 + c1 * ip.getf(k));
        return new FloatProcessor(ip.getWidth(), ip.getHeight(), v);
    }

    public float getf(int x, int y) { return processor().getf(x, y); }

    /**
     * The file's pixel size comes from a resolution tag in pixels per inch or per centimetre: usually a print or screen
     * resolution, not the detector pitch. Inches always count as such a tag; centimetres only when they come from a
     * TIFF's tag (see {@link #cmFromTiffTag}). Both spellings of 300 dpi are treated alike (1.4 only looked at inches).
     */
    public boolean pixelSizeFromDensityTag() {
        Calibration c = imp.getCalibration();
        if (c == null || !c.scaled()) return false;
        String u = c.getUnit() == null ? "" : c.getUnit().trim().toLowerCase(Locale.ROOT);
        if (u.equals("inch") || u.equals("inches") || u.equals("in")) return true;
        if (isCm(u)) return cmFromTiffTag();
        return false;
    }

    private static boolean isCm(String u) {
        return u.equals("cm") || u.equals("centimeter") || u.equals("centimetre") || u.equals("centimeters") || u.equals("centimetres");
    }

    /**
     * the calibration in centimetres is the one of a TIFF resolution tag: the image was read from a TIFF whose tag gave
     * this unit and pixel width, and ImageJ's own description ("unit=…") did not declare the unit. A scale set in
     * ImageJ ("Set Scale" changes the width; images made in ImageJ or read from other formats have no such tag) or
     * written by ImageJ is the user's calibration.
     */
    private boolean cmFromTiffTag() {
        ij.io.FileInfo fi = original.getOriginalFileInfo();
        if (fi == null || fi.fileFormat != ij.io.FileInfo.TIFF || fi.unit == null || !isCm(fi.unit.trim().toLowerCase(Locale.ROOT))) return false;
        String d = fi.description;
        if (d != null && d.startsWith("ImageJ") && d.contains("\nunit=")) return false;
        Calibration c = original.getCalibration();
        return fi.pixelWidth > 0 && c != null && Math.abs(c.pixelWidth - fi.pixelWidth) <= 1e-9 * fi.pixelWidth;
    }

    /** "300 dpi", or "每厘米 118.11 像素（相当于 300 dpi）" for a resolution tag in centimetres; null without such a tag */
    public String densityText() {
        if (!pixelSizeFromDensityTag()) return null;
        double mm = calibratedPixelSizeMm();
        if (!(mm > 0)) return null;
        java.text.DecimalFormat f = new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(Locale.US));
        String u = imp.getCalibration().getUnit().trim().toLowerCase(Locale.ROOT);
        if (u.startsWith("in")) return f.format(25.4 / mm) + " dpi";
        return "每厘米 " + f.format(10 / mm) + " 像素（相当于 " + f.format(25.4 / mm) + " dpi）";
    }

    /** pixel width in mm from the file's calibration, 0 if none */
    public double calibratedPixelSizeMm() {
        Calibration c = imp.getCalibration();
        if (c == null || !c.scaled()) return 0;
        return toMm(c.pixelWidth, c.getUnit());
    }

    /** pixel height / width from the file's calibration; 1 for square pixels or when unknown */
    public double pixelAspect() {
        Calibration c = imp.getCalibration();
        if (c == null || !c.scaled()) return 1;
        double w = toMm(c.pixelWidth, c.getUnit()), h = toMm(c.pixelHeight, c.getYUnit());
        if (!(w > 0) || !(h > 0)) return 1;
        double a = h / w;
        return Math.abs(a - 1) <= 0.002 ? 1 : a;
    }

    static double toMm(double v, String unit) {
        String u = unit == null ? "" : unit.trim().toLowerCase(Locale.ROOT);
        if (!(v > 0)) return 0;
        if (u.equals("mm") || u.equals("millimeter") || u.equals("millimetre") || u.equals("millimeters") || u.equals("millimetres")) return v;
        if (u.equals("um") || u.equals("µm") || u.equals("μm") || u.equals("micron") || u.equals("microns") || u.equals("micrometer") || u.equals("micrometre")) return v / 1000.0;
        if (u.equals("cm")) return v * 10;
        if (u.equals("nm")) return v / 1e6;
        if (u.equals("inch") || u.equals("inches") || u.equals("in")) return v * 25.4;
        return 0;
    }

    /** value of a saturated pixel (0 = not checked), in the same physical values as {@link #processor()} */
    public double saturationLevel() {
        if (converted && colorKind == KIND_INVERTED) return 255;   // as displayed: pure white
        double stored;
        if (wasColor) stored = colorMax;
        else switch (imp.getBitDepth()) {
            case 8: stored = 255; break;
            case 16: stored = 65535; break;
            default: return 0;
        }
        if (!(stored > 0)) return 0;
        if (colorKind == KIND_RGB || colorKind == KIND_PALETTE && colorMode == 1) return stored;
        return c1 > 0 ? c0 + c1 * stored : 0;
    }

    public float[] region(Rectangle r) {
        ImageProcessor ip = processor();
        float[] out = new float[r.width * r.height];
        for (int y = 0; y < r.height; y++)
            for (int x = 0; x < r.width; x++)
                out[y * r.width + x] = ip.getf(r.x + x, r.y + y);
        return out;
    }

    public double value(int x, int y) {
        if (x < 0 || y < 0 || x >= width() || y >= height()) return Double.NaN;
        if (unsignedPlanes != null) return unsignedValue(y * width() + x);
        return processor().getf(x, y);
    }

    private double unsignedValue(int i) {
        if (!isAverage()) return Integer.toUnsignedLong(unsignedPlanes[frame - 1][i]);
        if (unsignedMean == null) {
            unsignedMean = new double[unsignedPlanes[0].length];
            for (int[] plane : unsignedPlanes)
                for (int k = 0; k < plane.length; k++) unsignedMean[k] += Integer.toUnsignedLong(plane[k]);
            for (int k = 0; k < unsignedMean.length; k++) unsignedMean[k] /= unsignedPlanes.length;
        }
        return unsignedMean[i];
    }

    public double[] measurementRegion(Rectangle r) {
        double[] values = new double[r.width * r.height];
        for (int y = 0; y < r.height; y++) {
            if ((y & 31) == 0) resstudio.core.Progress.check();
            for (int x = 0; x < r.width; x++) values[y * r.width + x] = value(r.x + x, r.y + y);
        }
        return values;
    }

    /** A temporary origin keeps high-count detail when ImageJ computes the display histogram. */
    private void unsignedRange(Rectangle region, boolean stretch) {
        Rectangle bounds = new Rectangle(0, 0, width(), height());
        Rectangle box = region == null ? bounds : bounds.intersection(region);
        if (box.isEmpty()) box = bounds;
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int y = box.y; y < box.y + box.height; y++) for (int x = box.x; x < box.x + box.width; x++) {
            double v = unsignedValue(y * width() + x);
            low = Math.min(low, v); high = Math.max(high, v);
        }
        dispMin = low; dispMax = high > low ? high : low + 1;
        if (!stretch || high <= low) return;
        float[] centered = new float[box.width * box.height];
        for (int y = 0; y < box.height; y++) for (int x = 0; x < box.width; x++)
            centered[y * box.width + x] = (float) (unsignedValue((y + box.y) * width() + x + box.x) - low);
        FloatProcessor fp = new FloatProcessor(box.width, box.height, centered);
        new ContrastEnhancer().stretchHistogram(fp, 0.35);
        if (fp.getMax() > fp.getMin()) { dispMin = low + fp.getMin(); dispMax = low + fp.getMax(); }
    }

    /** sets the display range by saturating 0.35% of pixels, over the whole image or one region */
    public void autoContrast(Rectangle r) {
        if (unsignedPlanes != null) { unsignedRange(r, true); return; }
        ImageProcessor ip = processor().duplicate();
        if (r != null && r.width > 1 && r.height > 1) { ip.setRoi(r); ip = ip.crop(); }
        ImageProcessor work = ip;
        new ContrastEnhancer().stretchHistogram(work, 0.35);
        dispMin = work.getMin(); dispMax = work.getMax();
        if (dispMax <= dispMin) { dispMin = work.getStatistics().min; dispMax = work.getStatistics().max; }
        if (dispMax <= dispMin) dispMax = dispMin + 1;
    }

    public void fullRange() {
        if (unsignedPlanes != null) { unsignedRange(null, false); return; }
        ImageProcessor ip = processor();
        ip.resetMinAndMax();
        dispMin = ip.getStatistics().min; dispMax = ip.getStatistics().max;
        if (dispMax <= dispMin) dispMax = dispMin + 1;
    }

    /** the picture of the main view: exactly {@link #displayBytes()} in gray */
    public BufferedImage displayImage() {
        int w = width(), h = height();
        BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        byte[] dst = ((java.awt.image.DataBufferByte) bi.getRaster().getDataBuffer()).getData();
        System.arraycopy(displayBytes(), 0, dst, 0, w * h);
        return bi;
    }

    /**
     * 8-bit display values, row-major: the analysed values of the current frame (or the average) mapped linearly from
     * the display range to 0 … 255, for every bit depth alike. A colour or palette table of the file is not used (the
     * image is shown in gray as analysed); an inverted gray table is (see {@link #invertedDisplay}). The main view and
     * the straightened line-pair view both use these values (1.4 / 1.5 beta showed 8-bit images and inverted tables
     * differently in the straightened view).
     */
    public byte[] displayBytes() {
        ImageProcessor ip = unsignedPlanes == null ? processor() : null;
        int n = width() * height();
        byte[] out = new byte[n];
        double lo = dispMin, scale = 255.0 / (dispMax - dispMin);
        // ImageJ shows the stored values: a value calibration with negative slope (value = 255 − stored …) turns the
        // analysed values the other way round, so the picture is turned back
        boolean inv = invertedDisplay() ^ (valuesConverted() && c1 < 0);
        for (int k = 0; k < n; k++) {
            double t = ((ip == null ? unsignedValue(k) : ip.getf(k)) - lo) * scale;
            int g = t <= 0 ? 0 : t >= 255 ? 255 : (int) (t + 0.5);   // NaN (32-bit) → 0
            out[k] = (byte) (inv ? 255 - g : g);
        }
        return out;
    }

    /**
     * shown as the file shows it with its inverted gray table: small values bright (8-bit analysed by the stored values,
     * 16 / 32-bit e.g. DICOM MONOCHROME1). Not for gray made from colour or from 255 − value, nor for colour tables.
     */
    boolean invertedDisplay() {
        if (converted) return false;
        if (colorKind == KIND_INVERTED) return true;
        ImageProcessor op = original.getProcessor();
        return colorKind == KIND_GRAY && original.getBitDepth() != 24 && op != null && !op.isColorLut() && op.isInvertedLut();
    }

    public String describe() {
        ImageProcessor op = original.getProcessor();
        // shown in gray instead of the file's table: a colour table (16 / 32-bit data, or a palette analysed by its
        // stored values), or a gray table that is not the straight 0 … 255 ramp
        boolean palette = colorKind == KIND_PALETTE && !converted && op != null && op.getColorModel() instanceof IndexColorModel;
        boolean grayPalette = palette && grayTable((IndexColorModel) op.getColorModel());
        boolean pseudo = palette ? !grayPalette : colorKind == KIND_GRAY && original.getBitDepth() != 24 && op != null && op.isColorLut();
        String depth = wasColor ? "彩色→灰度"
                : colorKind == KIND_INVERTED ? "8 位（反转灰度查找表）"
                : (imp.getBitDepth() == 32 ? "32 位浮点" : imp.getBitDepth() + " 位" + (imp.getCalibration() != null && imp.getCalibration().isSigned16Bit() ? "有符号" : ""))
                  + (pseudo ? "（伪彩色→灰度显示）" : grayPalette ? "（查找表→线性灰度显示）" : "");
        String s = name + " · " + width() + "×" + height() + " · " + (unsignedPlanes == null ? depth : "32 位无符号整数");
        if (frames() > 1) s += " · " + frames() + " 帧";
        return s;
    }
}
