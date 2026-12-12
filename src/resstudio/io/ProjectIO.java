package resstudio.io;

import resstudio.core.Naming;

import resstudio.core.ImageSource;
import resstudio.core.MTFResult;
import resstudio.core.MTFSettings;
import resstudio.core.Measurement;
import resstudio.core.Provenance;

import java.awt.Color;
import java.awt.Rectangle;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Project files (.rsproj, JSON): which image was analysed (path, size and SHA-256, so a changed file is noticed; the
 * raw layout for headerless data), and the whole analysis — frame, colour handling, pixel size with its origin,
 * selections, parameters, manual edits — plus the comparison records with their complete results. The image itself
 * is not copied into the project.
 */
public final class ProjectIO {
    private ProjectIO() {}

    public static final String FORMAT = "resolution-studio-project";
    public static final int VERSION = 1;
    public static final String EXT = ".rsproj";

    /** ImageJ may hold edited pixels with no matching disk file. Save a content-addressed TIFF beside the project. */
    public static Map<String, Object> snapshot(ij.ImagePlus image, File project) throws IOException {
        Path parent = project.getAbsoluteFile().getParentFile().toPath();
        Path tmp = Files.createTempFile(parent, "rs-image-", ".tif");
        try {
            ij.io.FileSaver writer = new ij.io.FileSaver(image);
            boolean ok = image.getStackSize() > 1 ? writer.saveAsTiffStack(tmp.toString()) : writer.saveAsTiff(tmp.toString());
            if (!ok) throw new IOException("无法保存 ImageJ 图像快照");
            String hash = sha256(tmp.toFile());
            return storeSnapshot(tmp,project,hash);
        } finally { Files.deleteIfExists(tmp); }
    }

    /** Keep original snapshot bytes on Save As, including sources of other records. */
    public static final class SnapshotUnavailable extends IOException {
        SnapshotUnavailable(String message) { super(message); }
    }

    public static Map<String,Object> copySnapshot(File source, File project, String expected) throws IOException {
        Path dir = project.getAbsoluteFile().getParentFile().toPath();
        if (expected != null && expected.matches("[0-9a-f]{64}")) {
            Path dest = dir.resolve("rs-image-" + expected + ".tif");
            if (Files.isRegularFile(dest) && expected.equals(sha256(dest.toFile()))) return snapshotRef(dest,project,expected);
        }
        Path tmp = Files.createTempFile(dir,"rs-image-",".tmp");
        try {
            try { Files.copy(source.toPath(),tmp,StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.NoSuchFileException ex) { throw new SnapshotUnavailable("找不到图像快照：" + source.getName()); }
            String hash = sha256(tmp.toFile());
            if (expected != null && !expected.equalsIgnoreCase(hash)) throw new SnapshotUnavailable("图像快照的校验值已改变：" + source.getName());
            return storeSnapshot(tmp,project,hash);
        } finally { Files.deleteIfExists(tmp); }
    }

    private static Map<String,Object> storeSnapshot(Path tmp, File project, String hash) throws IOException {
        Path dest = project.getAbsoluteFile().getParentFile().toPath().resolve("rs-image-" + hash + ".tif");
        try { Files.move(tmp, dest); }
        catch (java.nio.file.FileAlreadyExistsException ex) {
            if (!hash.equals(sha256(dest.toFile()))) throw new IOException("已有同名图像快照的校验值不同");
        }
        return snapshotRef(dest,project,hash);
    }

    private static Map<String,Object> snapshotRef(Path dest, File project, String hash) throws IOException {
        Map<String,Object> ref = imageRef(dest.toFile(),Files.size(dest),project,hash,null);
        ref.put("imagejSnapshot",true);
        return ref;
    }

    public static boolean isProject(File f) { return f != null && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(EXT); }

    // ------------------------------------------------------------------ file

    /** Keep the digest of the bytes actually parsed, including any BOM and line endings. */
    public static final class Document {
        public final Map<String, Object> data;
        public final String revision;
        private Document(Map<String, Object> data, String revision) {
            this.data = data;
            this.revision = revision;
        }
    }

    public static final class Conflict extends IOException {
        public Conflict(String message) { super(message); }
    }

    public static void write(File f, Map<String, Object> root) throws IOException {
        writeChecked(f, root, targetRevision(f));
    }

    /** Pin an explicit Save As destination before asking for overwrite consent. */
    public static String targetRevision(File f) throws IOException {
        try { return sha256(f); }
        catch (java.nio.file.NoSuchFileException absent) { return null; }
    }

    /**
     * A JVM monitor cannot coordinate separately launched copies of the application. Claim a short-lived
     * sibling with CREATE_NEW: only one writer can compare a revision and replace this project's bytes.
     * Locking the project itself would prevent atomic replacement on Windows.
     * A null expected revision means the file must be new. It never authorizes replacement.
     */
    public static String writeChecked(File f, Map<String, Object> root, String expected) throws IOException {
        byte[] bytes = Json.write(root).getBytes(StandardCharsets.UTF_8);
        String revision = digest(bytes);
        Path target = normalized(f).toPath();
        String key = digest(f.getName().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8)).substring(0,24);
        Path guard = target.resolveSibling(".rs-save-" + key + ".lock");
        try {
            Files.createFile(guard);
        } catch (java.nio.file.FileAlreadyExistsException occupied) {
            throw new Conflict("项目正在保存，或上次写入意外中断。请另存副本。");
        }
        try {
            if (expected == null) {
                try { ExportFiles.writeNew(f, out -> out.write(bytes)); }
                catch (java.nio.file.FileAlreadyExistsException exists) {
                    throw new Conflict("目标文件已由其他窗口或程序创建。");
                }
            } else {
                ExportFiles.write(f, out -> out.write(bytes), () -> {
                    if (!f.isFile()) throw new Conflict("项目已移走或删除。");
                    if (!expected.equals(sha256(f))) throw new Conflict("项目已在其他窗口或程序中修改。");
                });
            }
        } finally {
            // Only the process that created this marker may remove it.
            Files.deleteIfExists(guard);
        }
        return revision;
    }

    private static String digest(byte[] data) throws IOException {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException unavailable) { throw new IOException(unavailable); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return result.toString();
    }

    public static Map<String, Object> read(File f) throws IOException { return open(f).data; }

    public static Document open(File f) throws IOException {
        byte[] bytes = Files.readAllBytes(f.toPath());
        final String decoded;
        try { decoded = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString(); }
        catch (java.nio.charset.CharacterCodingException invalid) { throw new IOException("项目编码无效，请使用 UTF-8。", invalid); }
        String s = decoded;
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        Map<String, Object> root = Json.obj(Json.parse(s));
        if (root == null || !FORMAT.equals(Json.str(root, "format"))) throw new IOException("「" + f.getName() + "」不是 Resolution Studio 的项目文件");
        // Some early projects omitted the version field. An explicit version must be valid.
        double version = root.containsKey("version") ? Json.num(root, "version") : 1;
        if (!Double.isFinite(version) || version < 1 || version != Math.rint(version) || version > Integer.MAX_VALUE)
            throw new IOException("项目格式版本无效");
        int v = (int) version;
        if (v > VERSION) throw new IOException("「" + f.getName() + "」是更新版本的 Resolution Studio 保存的（格式 " + v + "），请用新版本打开");
        // the parts the program relies on must have the right shape; a hand-edited file is refused rather than half read
        for (String k : new String[]{"image", "pixel", "view", "edge", "lp", "naming"})
            if (root.containsKey(k) && root.get(k) != null && Json.obj(root, k) == null) throw new IOException("项目文件里的「" + k + "」格式不对");
        CardRecord.read(root);
        try { naming(root); }
        catch (IllegalArgumentException ex) { throw new IOException("项目命名设置无效，" + ex.getMessage(), ex); }
        Map<String, Object> edge = Json.obj(root, "edge"), lp = Json.obj(root, "lp");
        if (edge != null && edge.containsKey("saved") && Json.list(edge, "saved") == null) throw new IOException("项目文件里的对比记录（edge.saved）格式不对");
        if (edge != null && Json.list(edge, "saved") != null)
            for (Object o : Json.list(edge, "saved")) if (Json.obj(o) == null) throw new IOException("项目文件里有一条对比记录格式不对");
        // Missing optional settings are compatible with older projects. Never reinterpret an explicit,
        // invalid measurement parameter by silently rounding, clamping or falling back to the current UI.
        if (edge != null) {
            if (edge.containsKey("oversample")) {
                double os = Json.num(edge,"oversample");
                if (os != 2 && os != 4 && os != 8) throw new IOException("刃边过采样倍数无效");
            }
            for (String key : new String[]{"derivative","hamming","rotate"})
                if (edge.containsKey(key) && !(edge.get(key) instanceof Boolean)) throw new IOException("刃边设置无效 · "+key);
        }
        if (lp != null) {
            double w=Json.num(lp,"width"), t=Json.num(lp,"threshold"), sens=Json.num(lp,"sensitivity");
            if (lp.containsKey("width") && !(w>=1 && w<=Integer.MAX_VALUE && w==Math.rint(w))) throw new IOException("剖面线宽无效");
            if (lp.containsKey("threshold") && !(t>=1 && t<=90)) throw new IOException("线对判定阈值超出范围（1%–90%）");
            if (lp.containsKey("sensitivity") && !(sens==0 || sens==1 || sens==2)) throw new IOException("识别灵敏度无效");
            if (lp.containsKey("criterion") && !("ctf".equals(lp.get("criterion")) || "contrast".equals(lp.get("criterion"))))
                throw new IOException("线对判定标准无效");
            if (lp.containsKey("tool") && !("rect".equals(lp.get("tool")) || "line".equals(lp.get("tool"))))
                throw new IOException("剖面工具无效");
        }
        if (edge != null && edge.get("roi") != null && rect(edge,"roi") == null)
            throw new IOException("刃边选区无效，请检查坐标和尺寸");
        if (lp != null && lp.get("rect") != null && rect(lp,"rect") == null)
            throw new IOException("线对选区无效，请检查坐标和尺寸");
        if (lp != null && lp.get("line") != null) {
            double[] line = Json.nums(lp,"line");
            if (line == null || line.length != 4) throw new IOException("剖面线端点无效");
            for (double coordinate : line) if (!Double.isFinite(coordinate) || Math.abs(coordinate) > 1e9) throw new IOException("剖面线坐标无效");
        }
        Map<String, Object> px = Json.obj(root, "pixel");
        if (px != null && (px.containsKey("aspect") && !(Json.num(px,"aspect") > 0)
                || px.containsKey("um") && !(Json.num(px,"um") >= 0 && Json.num(px,"um") <= resstudio.core.PixelPitch.MAX_UM)))
            throw new IOException("项目像素尺寸或宽高比无效");
        if (lp != null && lp.containsKey("edits") && Json.list(lp, "edits") == null) throw new IOException("项目文件里的线对手动修改（lp.edits）格式不对");
        return new Document(root, digest(bytes));
    }

    /** Older projects always get the built-in defaults, never another analysis's preferences. */
    public static Naming naming(Map<String, Object> root) {
        Map<String, Object> n = Json.obj(root, "naming");
        if (n == null) return Naming.DEFAULT;
        for (String k : new String[]{"project","sample","condition","edgeRegion","cardRegion","recordPattern","filePattern"})
            if (n.containsKey(k) && !(n.get(k) instanceof String)) throw new IllegalArgumentException(k + " 应为文本");
        return new Naming(Json.str(n, "project"), Json.str(n, "sample"), Json.str(n, "condition"),
                Json.str(n, "edgeRegion"), Json.str(n, "cardRegion"),
                n.containsKey("recordPattern") ? Json.str(n, "recordPattern") : Naming.DEFAULT_RECORD,
                n.containsKey("filePattern") ? Json.str(n, "filePattern") : Naming.DEFAULT_FILE);
    }

    public static Map<String, Object> naming(Naming n) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("project", n.project);
        v.put("sample", n.sample);
        v.put("condition", n.condition);
        v.put("edgeRegion", n.edgeRegion);
        v.put("cardRegion", n.cardRegion);
        v.put("recordPattern", n.recordPattern);
        v.put("filePattern", n.filePattern);
        return v;
    }

    // ------------------------------------------------------------------ the image

    public static String sha256(File f) throws IOException { return sha256(f, null); }

    /**
     * @param cancel asked between blocks; null: read to the end
     * @return the hex checksum, null when cancelled
     */
    public static String sha256(File f, java.util.function.BooleanSupplier cancel) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            // NIO stream: on Windows the file can still be renamed or deleted while it is read
            try (InputStream in = java.nio.file.Files.newInputStream(f.toPath())) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel != null && cancel.getAsBoolean()) return null;
                    md.update(buf, 0, n);
                }
            }
            return hex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** where the image is and how to tell it is the same file: absolute path, path relative to the project, size, SHA-256 */
    public static Map<String, Object> imageRef(File image, File project, String sha256, ImageOpener.RawLayout raw) {
        return imageRef(image, image.length(), project, sha256, raw);
    }

    /**
     * @param size    the file's size when it was read
     * @param sha256  its checksum then; null when it could not be taken (the file changed or vanished): the project
     *                then cannot check the file when it is opened, and says so
     */
    public static Map<String, Object> imageRef(File image, long size, File project, String sha256, ImageOpener.RawLayout raw) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", image.getName());
        m.put("path", image.getAbsolutePath());
        String rel = relative(project, image);
        if (rel != null) m.put("relative", rel);
        m.put("size", size);
        m.put("sha256", sha256);
        if (raw != null) {
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("width", raw.width);
            r.put("height", raw.height);
            r.put("type", raw.typeIndex);
            r.put("littleEndian", raw.littleEndian);
            r.put("offset", raw.offset);
            r.put("frames", raw.frames);
            m.put("raw", r);
        }
        return m;
    }

    public static ImageOpener.RawLayout rawLayout(Map<String, Object> imageRef) {
        Map<String, Object> r = Json.obj(imageRef, "raw");
        if (r == null) return null;
        return new ImageOpener.RawLayout(Json.integer(r, "width", 0), Json.integer(r, "height", 0), Json.integer(r, "type", 0),
                Json.bool(r, "littleEndian", true), (long) Json.num(r, "offset", 0), Json.integer(r, "frames", 1));
    }

    /** the image path relative to the project's folder ("/" separated), null when there is none (another drive) */
    static String relative(File project, File image) {
        try {
            Path base = project.getAbsoluteFile().getParentFile().toPath().normalize();
            Path rel = base.relativize(image.getAbsoluteFile().toPath().normalize());
            return rel.toString().replace(File.separatorChar, '/');
        } catch (IllegalArgumentException differentRoot) {
            return null;
        }
    }

    /** where to look for the image, in order: next to the project (as saved relative to it), then the saved absolute path */
    public static List<File> imageCandidates(Map<String, Object> imageRef, File project) {
        List<File> l = new ArrayList<File>();
        String rel = Json.str(imageRef, "relative"), abs = Json.str(imageRef, "path");
        if (rel != null && project != null) l.add(normalized(new File(project.getAbsoluteFile().getParentFile(), rel.replace('/', File.separatorChar))));
        if (abs != null) l.add(normalized(new File(abs)));
        return l;
    }

    /** the absolute path without "." and ".." steps (…/far/away/../../proj/a.tif is …/proj/a.tif); links are not resolved */
    public static File normalized(File f) {
        try { return f.getAbsoluteFile().toPath().normalize().toFile(); } catch (RuntimeException invalidPath) { return f.getAbsoluteFile(); }
    }

    // ------------------------------------------------------------------ results

    public static List<Object> rect(Rectangle r) {
        if (r == null) return null;
        List<Object> l = new ArrayList<Object>();
        l.add(r.x); l.add(r.y); l.add(r.width); l.add(r.height);
        return l;
    }

    public static Rectangle rect(Map<String, Object> m, String k) {
        double[] a = Json.nums(m, k);
        if (a == null || a.length != 4) return null;
        for (double v : a) if (!Double.isFinite(v) || Math.abs(v) > 1e9 || v != Math.rint(v)) return null;
        if (a[2] < 1 || a[3] < 1) return null;
        return new Rectangle((int) a[0], (int) a[1], (int) a[2], (int) a[3]);
    }

    public static String color(Color c) { return c == null ? null : String.format("#%06x", c.getRGB() & 0xffffff); }

    public static Color color(String s, Color def) {
        try { return s != null && s.startsWith("#") ? new Color(Integer.parseInt(s.substring(1), 16)) : def; } catch (NumberFormatException e) { return def; }
    }

    public static Map<String, Object> provenance(Provenance p) {
        if (p == null) return null;
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("version", p.version);
        m.put("image", p.image);
        m.put("frame", p.frame);
        m.put("color", p.color);
        m.put("values", p.values);
        m.put("pixelMm", p.pixelMm);
        m.put("pixelAspect", p.pixelAspect);
        m.put("pixelSource", p.pixelSource);
        m.put("pixelUnconfirmed", p.pixelUnconfirmed);
        if (p.colorAssumption != null) m.put("colorAssumption", p.colorAssumption);
        return m;
    }

    public static Provenance provenance(Map<String, Object> m) {
        if (m == null) return null;
        return new Provenance(Json.str(m, "version"), Json.str(m, "image"), Json.str(m, "frame"), Json.str(m, "color"), Json.str(m, "values"),
                Json.num(m, "pixelMm", 0), Json.num(m, "pixelAspect", 1), Json.str(m, "pixelSource"), Json.bool(m, "pixelUnconfirmed", false),
                Json.str(m, "colorAssumption"));
    }

    public static Map<String, Object> settings(MTFSettings s) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("pixelSizeMm", s.pixelSizeMm);
        m.put("oversample", s.oversample);
        m.put("hammingWindow", s.hammingWindow);
        m.put("derivativeCorrection", s.derivativeCorrection);
        m.put("maxFrequency", s.maxFrequency);
        m.put("frequencyStep", s.frequencyStep);
        return m;
    }

    public static MTFSettings settings(Map<String, Object> m) {
        MTFSettings s = new MTFSettings();
        if (m == null) return s;
        s.pixelSizeMm = Json.num(m, "pixelSizeMm", 0);
        s.oversample = Json.integer(m, "oversample", 4);
        s.hammingWindow = Json.bool(m, "hammingWindow", true);
        s.derivativeCorrection = Json.bool(m, "derivativeCorrection", true);
        s.maxFrequency = Json.num(m, "maxFrequency", 1.0);
        s.frequencyStep = Json.num(m, "frequencyStep", 0.0025);
        return s;
    }

    /** a complete slanted-edge result: curves, levels, sampling figures, remarks, warnings and provenance */
    public static Map<String, Object> result(MTFResult r) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", r.name);
        m.put("horizontalEdge", r.horizontalEdge);
        m.put("angleDeg", r.angleDeg);
        m.put("rowsUsed", r.rowsUsed);
        m.put("missingPixels", r.missingPixels);
        m.put("roiWidth", r.roiWidth);
        m.put("roiHeight", r.roiHeight);
        m.put("lineA", r.lineA);
        m.put("lineB", r.lineB);
        m.put("binWidth", r.binWidth);
        m.put("pixelSizeMm", r.pixelSizeMm);
        m.put("mtf50", r.mtf50);
        m.put("mtf20", r.mtf20);
        m.put("mtf10", r.mtf10);
        m.put("mtfAtNyquist", r.mtfAtNyquist);
        m.put("lsfFwhmPx", r.lsfFwhmPx);
        m.put("lowLevel", r.lowLevel);
        m.put("highLevel", r.highLevel);
        m.put("noiseRms", r.noiseRms);
        m.put("contrastToNoise", r.contrastToNoise);
        m.put("edgeShiftPx", r.edgeShiftPx);
        m.put("emptyBinFraction", r.emptyBinFraction);
        m.put("phaseRepeat", r.phaseRepeat);
        m.put("rotatedDeg", r.rotatedDeg);
        m.put("originalAngleDeg", r.originalAngleDeg);
        m.put("warnings", new ArrayList<Object>(r.warnings));
        m.put("infos", new ArrayList<Object>(r.infos));
        m.put("prov", provenance(r.prov));
        m.put("freq", r.freq);
        m.put("mtf", r.mtf);
        m.put("esfX", r.esfX);
        m.put("esf", r.esf);
        m.put("lsfX", r.lsfX);
        m.put("lsf", r.lsf);
        return m;
    }

    public static MTFResult result(Map<String, Object> m) throws IOException {
        MTFResult r = new MTFResult();
        String nm = Json.str(m, "name");
        r.name = nm == null ? "" : nm;
        r.horizontalEdge = Json.bool(m, "horizontalEdge", false);
        r.angleDeg = Json.num(m, "angleDeg");
        r.rowsUsed = Json.integer(m, "rowsUsed", 0);
        r.missingPixels = Json.integer(m, "missingPixels", 0);
        r.roiWidth = Json.integer(m, "roiWidth", 0);
        r.roiHeight = Json.integer(m, "roiHeight", 0);
        r.lineA = Json.num(m, "lineA");
        r.lineB = Json.num(m, "lineB");
        r.binWidth = Json.num(m, "binWidth");
        r.pixelSizeMm = Json.num(m, "pixelSizeMm", 0);
        r.mtf50 = Json.num(m, "mtf50");
        r.mtf20 = Json.num(m, "mtf20");
        r.mtf10 = Json.num(m, "mtf10");
        r.mtfAtNyquist = Json.num(m, "mtfAtNyquist");
        r.lsfFwhmPx = Json.num(m, "lsfFwhmPx");
        r.lowLevel = Json.num(m, "lowLevel");
        r.highLevel = Json.num(m, "highLevel");
        r.noiseRms = Json.num(m, "noiseRms");
        r.contrastToNoise = Json.num(m, "contrastToNoise");
        r.edgeShiftPx = Json.num(m, "edgeShiftPx");
        r.emptyBinFraction = Json.num(m, "emptyBinFraction", 0);
        r.phaseRepeat = Json.integer(m, "phaseRepeat", 0);
        r.rotatedDeg = Json.num(m, "rotatedDeg", 0);
        r.originalAngleDeg = Json.num(m, "originalAngleDeg");
        r.warnings.addAll(Json.strings(m, "warnings"));
        r.infos.addAll(Json.strings(m, "infos"));
        r.prov = provenance(Json.obj(m, "prov"));
        r.freq = Json.nums(m, "freq");
        r.mtf = Json.nums(m, "mtf");
        r.esfX = Json.nums(m, "esfX");
        r.esf = Json.nums(m, "esf");
        r.lsfX = Json.nums(m, "lsfX");
        r.lsf = Json.nums(m, "lsf");
        if (r.freq == null || r.mtf == null || r.freq.length != r.mtf.length || r.freq.length == 0)
            throw new IOException("项目里的一条 MTF 记录缺少曲线数据");
        if (r.esfX == null || r.esf == null || r.esfX.length != r.esf.length)
            r.esfX = r.esf = new double[0];
        if (r.lsfX == null || r.lsf == null || r.lsfX.length != r.lsf.length)
            r.lsfX = r.lsf = new double[0];
        return r;
    }

    public static Map<String, Object> measurement(Measurement ms) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", ms.name);
        m.put("imageName", ms.imageName);
        if (!ms.sample.isEmpty()) m.put("sample", ms.sample);
        if (!ms.project.isEmpty()) m.put("project", ms.project);
        if (!ms.condition.isEmpty()) m.put("condition", ms.condition);
        if (!ms.region.isEmpty()) m.put("region", ms.region);
        m.put("roi", rect(ms.roi));
        m.put("color", color(ms.color));
        m.put("visible", ms.visible);
        m.put("time", ms.time);
        if (ms.source != null) m.put("source", source(ms));
        m.put("settings", settings(ms.settings));
        m.put("result", result(ms.result));
        return m;
    }

    /**
     * the record's image file (1.5.3): as the project's own image is kept — name, absolute path, size, SHA-256, RAW
     * layout — and its frame and colour handling. The path relative to the project and a checksum not known yet are
     * added when the project is written ({@link #completeSource}).
     */
    static Map<String, Object> source(Measurement ms) {
        ImageSource s = ms.source;
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", s.name);
        if (s.imagejSnapshot) m.put("imagejSnapshot",true);
        if (s.acquisitionId != null) m.put("acquisitionId",s.acquisitionId);
        if (s.hasFile()) {
            m.put("path", s.pathToSave());
            if (s.relative != null) m.put("relative", s.relative);
            m.put("size", s.size);
            m.put("sha256", s.sha256());
            if (s.raw != null && s.raw.length == 6) {
                Map<String, Object> r = new LinkedHashMap<String, Object>();
                r.put("width", s.raw[0]);
                r.put("height", s.raw[1]);
                r.put("type", s.raw[2]);
                r.put("littleEndian", s.raw[3] != 0);
                r.put("offset", s.raw[4]);
                r.put("frames", s.raw[5]);
                m.put("raw", r);
            }
        } else m.put("note", "图像来自 ImageJ，没有对应的文件");
        if (ms.sourceFrame >= 0) {
            m.put("frame", Math.max(1, ms.sourceFrame));
            m.put("average", ms.sourceFrame == 0);
        }
        if (ms.sourceColorMode >= -1) m.put("colorMode", ms.sourceColorMode);
        return m;
    }

    /**
     * when the project is written (not on the event thread): the source's path relative to the project, and its
     * checksum when it was not known yet — read from the file, which must still be as it was read. Returns null, or
     * why there is no checksum ("图像文件在打开后被改动过").
     */
    public static String completeSource(Map<String, Object> m, ImageSource s, File project) {
        if (m == null || s == null || !s.hasFile()) return null;
        String rel = relative(project, new File(s.relativeTarget()));
        if (rel != null) m.put("relative", rel); else m.remove("relative");
        if (m.get("sha256") != null || !s.live()) return null;   // from a project without one: told when it was opened
        try {
            String sha = s.computeSha256();
            m.put("sha256", sha);
            return sha == null ? "校验值没能算出" : null;
        } catch (IOException ex) {
            return ex.getMessage();
        }
    }

    public static Measurement measurement(Map<String, Object> m, Color defColor) throws IOException {
        MTFResult r = result(Json.obj(m, "result"));
        Rectangle roi = rect(m, "roi");
        Measurement ms = new Measurement(Json.str(m, "name") == null ? "记录" : Json.str(m, "name"), r, Json.str(m, "imageName"),
                roi == null ? new Rectangle() : roi, settings(Json.obj(m, "settings")), color(Json.str(m, "color"), defColor),
                (long) Json.num(m, "time", System.currentTimeMillis()));
        ms.visible = Json.bool(m, "visible", true);
        ms.setLabels(new Naming.Labels(Json.str(m, "project"), Json.str(m, "sample"),
                Json.str(m, "condition"), Json.str(m, "region")));
        Map<String, Object> s = Json.obj(m, "source");
        if (s != null) {
            Map<String, Object> rw = Json.obj(s, "raw");
            long[] raw = rw == null ? null : new long[]{Json.integer(rw, "width", 0), Json.integer(rw, "height", 0), Json.integer(rw, "type", 0),
                    Json.bool(rw, "littleEndian", true) ? 1 : 0, (long) Json.num(rw, "offset", 0), Json.integer(rw, "frames", 1)};
            String nm = Json.str(s, "name");
            ms.source = ImageSource.fromProject(nm == null ? ms.imageName : nm, Json.str(s, "path"), Json.str(s, "relative"),
                    (long) Json.num(s, "size", -1), raw, Json.str(s, "sha256"));
            ms.source.imagejSnapshot = Json.bool(s,"imagejSnapshot",false);
            ms.source.acquisitionId = Json.str(s,"acquisitionId");
            if (s.get("frame") != null) ms.sourceFrame = Json.bool(s, "average", false) ? 0 : Math.max(1, Json.integer(s, "frame", 1));
            if (s.get("colorMode") != null) ms.sourceColorMode = Math.max(-1, Json.integer(s, "colorMode", -1));
        }
        return ms;
    }

    /**
     * Checks the image files of a project's comparison records (when the project is opened, not on the event thread):
     * each distinct file once — next to the project as saved first, then at its absolute path; the same file has the
     * saved size and SHA-256.
     * @param records the project's "saved" list
     * @param known checksums already read (absolute path → SHA-256), e.g. of the project's own image; filled in
     * @return for each record {state, where it was found, where the project expected it} ({@link ImageSource} states);
     *         null for a record without a source
     */
    public static List<Object[]> checkSources(List<Object> records, File project, Map<String, String> known) {
        List<Object[]> out = new ArrayList<Object[]>();
        Map<String, Object[]> done = new java.util.HashMap<String, Object[]>();
        if (records == null) return out;
        for (Object o : records) {
            Map<String, Object> s = Json.obj(Json.obj(o), "source");
            if (s == null) { out.add(null); continue; }
            if (Json.str(s, "path") == null) { out.add(new Object[]{ImageSource.NO_FILE, null, null}); continue; }
            String key = Json.str(s, "path") + "|" + Json.str(s, "relative") + "|" + Json.str(s, "sha256") + "|" + (long) Json.num(s, "size", -1);
            Object[] r = done.get(key);
            if (r == null) { r = checkSource(s, project, known); done.put(key, r); }
            out.add(r);
        }
        return out;
    }

    private static Object[] checkSource(Map<String, Object> s, File project, Map<String, String> known) {
        long size = (long) Json.num(s, "size", -1);
        String saved = Json.str(s, "sha256");
        String rel = Json.str(s, "relative");
        String expected = rel != null && project != null
                ? normalized(new File(project.getAbsoluteFile().getParentFile(), rel.replace('/', File.separatorChar))).getPath() : null;
        File differs = null, unverifiable = null;
        for (File c : imageCandidates(s, project)) {
            if (!c.isFile()) continue;
            if (size >= 0 && c.length() != size) { if (differs == null) differs = c; continue; }
            if (saved == null) { if (unverifiable == null) unverifiable = c; continue; }
            String path = c.getAbsolutePath(), h = known.get(path);
            if (h == null) {
                try { h = sha256(c); } catch (IOException ex) { continue; }
                known.put(path, h);
            }
            if (h.equals(saved)) return new Object[]{ImageSource.SAME, path, expected};
            if (differs == null) differs = c;
        }
        // read elsewhere already, with the saved checksum: the project's image found by hand in another folder
        if (saved != null) for (Map.Entry<String, String> e : known.entrySet())
            if (saved.equals(e.getValue()) && new File(e.getKey()).isFile()) return new Object[]{ImageSource.SAME, e.getKey(), expected};
        if (unverifiable != null) return new Object[]{ImageSource.UNVERIFIABLE, unverifiable.getAbsolutePath(), expected};
        if (differs != null) return new Object[]{ImageSource.CHANGED, differs.getAbsolutePath(), expected};
        return new Object[]{ImageSource.MISSING, null, expected};
    }
}
