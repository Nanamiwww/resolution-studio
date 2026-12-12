package resstudio.core;

import java.awt.Color;
import java.awt.Rectangle;

/** A saved measurement shown in the comparison list. */
public class Measurement {
    public String name;
    public String project = "", sample = "", condition = "", region = "";

    public Naming.Labels labels() { return new Naming.Labels(project, sample, condition, region); }

    public void setLabels(Naming.Labels labels) {
        project = labels.project;
        sample = labels.sample;
        condition = labels.condition;
        region = labels.region;
    }

    /** Freeze mutable presentation fields before background I/O. Measured arrays are never edited. */
    public Measurement snapshot() {
        Measurement copy = new Measurement(name, result, imageName, roi, settings, color, time);
        copy.setLabels(labels());
        copy.source = source;
        copy.sourceFrame = sourceFrame;
        copy.sourceColorMode = sourceColorMode;
        copy.visible = visible;
        return copy;
    }
    public String sampleName() {
        if (!sample.isEmpty()) return sample;
        if (source != null && source.hasFile() && !source.imagejSnapshot) return source.pathToSave();
        return imageName == null ? "未命名图像" : imageName;
    }
    public final MTFResult result;
    public final String imageName;
    public final Rectangle roi;
    public final MTFSettings settings;
    public Color color;
    public boolean visible = true;
    /** when it was added to the comparison (ms since 1970); kept when a project is saved and opened again */
    public final long time;
    /** pixel size along the measured direction when saved (0 = none): later changes of the setting do not touch it */
    public final double pixelMm;
    /**
     * the image file it was measured on (1.5.3): kept in a project and checked when the project is opened; null for a
     * record of an older project, which kept only the image's name
     */
    public ImageSource source;
    /** frame of that image (1-based), 0 = the average of all frames, -1 unknown */
    public int sourceFrame = -1;
    /** colour handling of that image: index into its choices, -1 = chosen automatically, -2 unknown */
    public int sourceColorMode = -2;
    /** tells this record from every other one in this run (not saved): unsaved changes are found by comparing ids */
    public final long serial = SERIALS.incrementAndGet();
    private static final java.util.concurrent.atomic.AtomicLong SERIALS = new java.util.concurrent.atomic.AtomicLong();

    public Measurement(String name, MTFResult result, String imageName, Rectangle roi, MTFSettings settings, Color color) {
        this(name, result, imageName, roi, settings, color, System.currentTimeMillis());
    }

    public Measurement(String name, MTFResult result, String imageName, Rectangle roi, MTFSettings settings, Color color, long time) {
        this.name = name;
        this.result = result;
        this.imageName = imageName;
        this.roi = new Rectangle(roi);
        this.settings = settings.copy();
        this.color = color;
        this.time = time;
        this.pixelMm = result.pixelSizeMm;
    }

    public boolean hasPixelSize() { return pixelMm > 0; }
}
