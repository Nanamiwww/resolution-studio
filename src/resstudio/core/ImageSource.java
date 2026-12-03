package resstudio.core;

/**
 * The image file a comparison record was measured on (1.5.3): its name, where it was, its size and SHA-256 when it
 * was read, and how it was read (RAW layout). A project keeps it with every record, so that each record can be traced
 * to its own file — also when the project holds records of several images (1.5.2 kept only the image's name, and the
 * project's own image said nothing about the others). Opening a project checks every such file again: the same, changed
 * or missing ({@link #state()}).
 */
public final class ImageSource {
    /** the checksum of the file as it was read: known already, or computed from the file when still unchanged */
    public interface Checksum {
        /** known without reading the file, else null */
        String known();
        /** reads the file; null when cancelled; an exception when it was changed or is gone since it was read */
        String compute() throws java.io.IOException;
    }

    /** not checked: a record of this run (its file was read now), or not yet */
    public static final int UNCHECKED = 0;
    /** found, and the same file (same size and SHA-256) */
    public static final int SAME = 1;
    /** found, but with another size or checksum */
    public static final int CHANGED = 2;
    /** not found where it was (next to the project as saved, nor at the absolute path) */
    public static final int MISSING = 3;
    /** found with the same size, but no checksum was saved to compare with */
    public static final int UNVERIFIABLE = 4;
    /** the image came from ImageJ without a file */
    public static final int NO_FILE = 5;

    /** file name, or the title of an image without a file */
    public final String name;
    /** absolute path when it was read; null without a file */
    public final String path;
    /** path relative to the project as saved (only for a source read from a project) */
    public final String relative;
    /** size in bytes when it was read; -1 unknown */
    public final long size;
    /** Project-managed TIFF containing the pixels imported from ImageJ. */
    public boolean imagejSnapshot;
    /** Stable acquisition identity for an imported ImageJ image, including identical pixel snapshots. */
    public String acquisitionId;
    /** RAW layout {width, height, type, little-endian 1 / 0, offset, frames}; null for a file with a header */
    public final long[] raw;
    private final Checksum checksum;
    private volatile String sha;
    private volatile int state;
    private volatile String foundAt;

    /** the file of an image read in this run (path null: an image without a file) */
    public ImageSource(String name, String path, long size, long[] raw, Checksum checksum) {
        this(name, path, null, size, raw, null, checksum);
        if (path == null) state = NO_FILE;
    }

    private ImageSource(String name, String path, String relative, long size, long[] raw, String sha, Checksum checksum) {
        this.name = name;
        this.path = path;
        this.relative = relative;
        this.size = size;
        this.raw = raw;
        this.sha = sha;
        this.checksum = checksum;
    }

    /** as a project keeps it; the check comes later ({@link #setCheck}) */
    public static ImageSource fromProject(String name, String path, String relative, long size, long[] raw, String sha) {
        ImageSource s = new ImageSource(name, path, relative, size, raw, sha, null);
        if (path == null) s.state = NO_FILE;
        return s;
    }

    public boolean hasFile() { return path != null; }

    /** the SHA-256 when known (no reading), else null */
    public String sha256() {
        String s = sha;
        if (s == null && checksum != null) s = checksum.known();
        return s;
    }

    /** the SHA-256, read from the file when not known yet (slow: not on the event thread); null when it cannot be had */
    public String computeSha256() throws java.io.IOException {
        String s = sha256();
        if (s != null || checksum == null) return s;
        s = checksum.compute();
        if (s != null) sha = s;
        return s;
    }

    public int state() { return state; }

    /** where the file was found when the project was opened (null when not found or not checked) */
    public String foundAt() { return foundAt; }

    public void setCheck(int state, String foundAt) { this.state = state; this.foundAt = foundAt; }

    private volatile String expectedAt;

    /**
     * where the project that was opened expected the file (its relative path resolved against that project's folder);
     * null without a relative path. Saving the project elsewhere keeps pointing there.
     */
    public String expectedAt() { return expectedAt; }

    public void setExpectedAt(String p) { expectedAt = p; }

    /** read in this run: the checksum can be computed from the file as it was read */
    public boolean live() { return checksum != null; }

    /**
     * the path to keep in a project saved now: where the file was found and checked the same, otherwise where it was
     * (null without a file)
     */
    public String pathToSave() { return state == SAME && foundAt != null ? foundAt : path; }

    /** the place the path relative to a project saved now should lead to */
    public String relativeTarget() {
        if (state == SAME && foundAt != null) return foundAt;
        return expectedAt != null ? expectedAt : path;
    }

    /** the check needs attention: the file is missing or not the same */
    public boolean problem() { return state == CHANGED || state == MISSING; }

    /** what is known about the file, in a few words: "与保存项目时相同", "找不到" … */
    public String stateText() {
        switch (state) {
            case SAME: return "已核对，与保存项目时相同";
            case CHANGED: return "文件已改变（大小或校验值与保存时不同）";
            case MISSING: return "找不到";
            case UNVERIFIABLE: return "找到了，但项目里没有它的校验值，无法核对";
            case NO_FILE: return "来自 ImageJ，没有对应的文件";
            default: return hasFile() ? "本次运行中读取" : "";
        }
    }

    /** "D:\data\edge.tif（已核对，与保存项目时相同）" */
    public String describe() {
        String where = path != null ? path : name;
        String st = stateText();
        String at = movedTo() != null ? "；现在在 " + movedTo() : "";
        return where + (st.isEmpty() ? "" : "（" + st + at + "）");
    }

    /** where the file was found when that is another place than where it was (else null) */
    public String movedTo() { return foundAt != null && path != null && !samePath(foundAt, path) ? foundAt : null; }

    /** the same file name, "." and ".." steps aside (links are not resolved) */
    static boolean samePath(String a, String b) {
        try {
            return new java.io.File(a).getAbsoluteFile().toPath().normalize().equals(new java.io.File(b).getAbsoluteFile().toPath().normalize());
        } catch (RuntimeException invalidPath) {
            return new java.io.File(a).getAbsoluteFile().equals(new java.io.File(b).getAbsoluteFile());
        }
    }
}
