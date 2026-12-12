package resstudio.core;

/**
 * Where a measurement came from, frozen when it is computed: program version, image, frame, how colour and
 * stored values were turned into gray values, and the pixel size with its origin. Written into every export,
 * so a result can still be traced after it has left the program.
 */
public final class Provenance {
    public final String version;
    public final String image;
    /** "第 3/10 帧", "10 帧平均", or null for a single image */
    public final String frame;
    /** how colour input became gray, null for gray images */
    public final String color;
    /** conversion of the stored values (signed data, the file's value calibration), null when none */
    public final String values;
    /** pixel width in mm (0 = not set) and height / width (1 = square pixels) */
    public final double pixelMm, pixelAspect;
    /** where the pixel size came from: 从文件读取, 手动输入, 按已知长度标定 … */
    public final String pixelSource;
    /** the pixel size was taken over from another image and nobody has confirmed it */
    public final boolean pixelUnconfirmed;
    /**
     * the colour handling was chosen by the program and the other choice is just as plausible (palette images: the
     * colour index may be the data, or the colours may be the picture): "调色板按颜色序号（自动判断）"; null otherwise
     */
    public final String colorAssumption;

    public Provenance(String version, String image, String frame, String color, String values,
                      double pixelMm, double pixelAspect, String pixelSource, boolean pixelUnconfirmed) {
        this(version, image, frame, color, values, pixelMm, pixelAspect, pixelSource, pixelUnconfirmed, null);
    }

    public Provenance(String version, String image, String frame, String color, String values,
                      double pixelMm, double pixelAspect, String pixelSource, boolean pixelUnconfirmed, String colorAssumption) {
        this.colorAssumption = colorAssumption;
        this.version = version;
        this.image = image;
        this.frame = frame;
        this.color = color;
        this.values = values;
        this.pixelMm = pixelMm;
        this.pixelAspect = pixelAspect;
        this.pixelSource = pixelSource;
        this.pixelUnconfirmed = pixelUnconfirmed;
    }

    public boolean nonSquare() { return Math.abs(pixelAspect - 1) > 0.002; }

    /** "139 µm（从文件读取）", "宽 100 × 高 200 µm（从文件读取）", "未设置" */
    public String pixelText() {
        if (!(pixelMm > 0)) return "未设置";
        String v = nonSquare()
                ? String.format(java.util.Locale.US, "宽 %s × 高 %s µm", um(pixelMm), um(pixelMm * pixelAspect))
                : um(pixelMm) + " µm";
        return v + "（" + pixelSource + "）";
    }

    public static String um(double mm) {
        double u = mm * 1000;
        if (!Double.isFinite(u)) return "—";
        if (u > 0 && u < 1) return java.math.BigDecimal.valueOf(u).round(new java.math.MathContext(5))
                .stripTrailingZeros().toPlainString();
        return new java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US)).format(u);
    }
}
