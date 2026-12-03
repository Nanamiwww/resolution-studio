package resstudio.io;

import ij.IJ;
import ij.ImagePlus;
import ij.io.FileInfo;
import ij.io.FileOpener;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/** Opens image files through ImageJ (TIFF, DICOM, PNG, JPEG, BMP, FITS, PGM …) or as headerless raw data. */
public final class ImageOpener {
    private ImageOpener() {}

    public static boolean looksRaw(File f) {
        String n = f.getName().toLowerCase();
        return n.endsWith(".raw") || n.endsWith(".bin") || n.endsWith(".dat") || n.endsWith(".img") && !new File(f.getParentFile(), n.replace(".img", ".hdr")).exists();
    }

    /** @return the image, or null when ImageJ cannot read the format */
    public static LoadedImage open(File f) {
        return open(f, null);
    }

    public static LoadedImage open(File f, String snapshotTitle) {
        return open(f,snapshotTitle,null);
    }

    public static LoadedImage open(File f, String snapshotTitle, String visibleChannels) {
        ImagePlus imp = IJ.openImage(f.getAbsolutePath());
        if (imp == null) return null;
        if (snapshotTitle != null) imp.setTitle(snapshotTitle);
        else if (imp.getTitle() == null || imp.getTitle().isEmpty()) imp.setTitle(f.getName());
        LoadedImage image = new LoadedImage(imp, f,-1,visibleChannels);
        image.imagejSnapshot = snapshotTitle != null;
        return image;
    }

    public static final String[] RAW_TYPES = {"16 位无符号", "16 位有符号", "8 位", "32 位浮点", "32 位无符号整数"};
    private static final int[] RAW_CODES = {FileInfo.GRAY16_UNSIGNED, FileInfo.GRAY16_SIGNED, FileInfo.GRAY8, FileInfo.GRAY32_FLOAT, FileInfo.GRAY32_UNSIGNED};
    public static final int[] RAW_BYTES = {2, 2, 1, 4, 4};

    /** layout of a headerless raw file, as typed into the import dialog (kept with the image for projects) */
    public static final class RawLayout {
        public final int width, height, typeIndex, frames;
        public final boolean littleEndian;
        public final long offset;
        public RawLayout(int width, int height, int typeIndex, boolean littleEndian, long offset, int frames) {
            this.width = width; this.height = height; this.typeIndex = typeIndex; this.littleEndian = littleEndian; this.offset = offset; this.frames = frames;
        }
        /** offset + width × height × bytes per pixel × frames */
        public long bytesNeeded() { return rawBytesNeeded(width, height, typeIndex, offset, frames); }
        public String describe() {
            return String.format(Locale.US, "%d×%d，%s，%s，偏移 %,d 字节，%d 帧", width, height,
                    typeIndex >= 0 && typeIndex < RAW_TYPES.length ? RAW_TYPES[typeIndex] : "?", littleEndian ? "小端" : "大端", offset, frames);
        }
    }

    /** bytes a raw file needs for this layout: offset + width × height × bytes per pixel × frames */
    public static long rawBytesNeeded(int width, int height, int typeIndex, long offset, int frames) {
        try {
            long frameBytes = Math.multiplyExact((long) width * height, RAW_BYTES[typeIndex]);
            return Math.addExact(offset, Math.multiplyExact(frameBytes, Math.max(1, frames)));
        } catch (ArithmeticException ex) { return Long.MAX_VALUE; }
    }

    public static LoadedImage openRaw(File f, int width, int height, int typeIndex, boolean littleEndian, long offset, int frames) throws IOException {
        return openRaw(f, new RawLayout(width, height, typeIndex, littleEndian, offset, frames));
    }

    /**
     * Reads headerless raw data. A file shorter than the layout needs is refused (ImageJ would fill the missing part
     * with zeros, or quietly return fewer frames), and so is a result with fewer frames or another size than asked for.
     * Extra bytes at the end are allowed (a trailer, or frames that are not wanted).
     * @throws IOException with a message for the user when the file does not fit the layout or cannot be read
     */
    public static LoadedImage openRaw(File f, RawLayout l) throws IOException {
        if (l.width < 1 || l.height < 1 || l.offset < 0 || l.frames < 1 || l.typeIndex < 0 || l.typeIndex >= RAW_CODES.length)
            throw new IOException("RAW 格式参数无效：宽、高、帧数至少为 1，偏移不能为负");
        if (!f.isFile()) throw new IOException("找不到文件 " + f.getName());
        long need = l.bytesNeeded(), have = f.length();
        if (have < need)
            throw new IOException(String.format(Locale.US, "文件只有 %,d 字节，按所填格式（%s）需要 %,d 字节，缺 %,d 字节。"
                    + "缺的部分不能用 0 补上当作测量数据，请检查宽、高、数据类型、偏移和帧数", have, l.describe(), need, need - have));
        if ((long) l.width * l.height > Integer.MAX_VALUE - 8)
            throw new IOException("单帧像素数超出可读范围");
        if (l.typeIndex == 4) return readUnsigned32(f, l);
        FileInfo fi = new FileInfo();
        fi.fileFormat = FileInfo.RAW;
        fi.fileName = f.getName();
        fi.directory = f.getParent() + File.separator;
        fi.width = l.width;
        fi.height = l.height;
        fi.fileType = RAW_CODES[l.typeIndex];
        fi.intelByteOrder = l.littleEndian;
        fi.longOffset = l.offset;
        fi.offset = (int) Math.min(Integer.MAX_VALUE, l.offset);
        fi.nImages = l.frames;
        ImagePlus imp = new FileOpener(fi).openImage();
        if (imp == null) throw new IOException("按所填格式读取失败，请检查尺寸与偏移");
        if (imp.getStackSize() != l.frames || imp.getWidth() != l.width || imp.getHeight() != l.height)
            throw new IOException(String.format(Locale.US, "只读到 %d 帧 %d×%d，与所填的 %d 帧 %d×%d 不符，没有导入",
                    imp.getStackSize(), imp.getWidth(), imp.getHeight(), l.frames, l.width, l.height));
        imp.setTitle(f.getName());
        LoadedImage li = new LoadedImage(imp, f);
        li.raw = l;
        return li;
    }

    /** ImageJ 1.x stores 32-bit integer RAW as float. Keep the original bit patterns for measurements. */
    private static LoadedImage readUnsigned32(File file, RawLayout layout) throws IOException {
        int count = layout.width * layout.height;
        int[][] planes = new int[layout.frames][];
        ij.ImageStack preview = new ij.ImageStack(layout.width, layout.height);
        java.nio.ByteBuffer block = java.nio.ByteBuffer.allocate(64 * 1024);
        block.order(layout.littleEndian ? java.nio.ByteOrder.LITTLE_ENDIAN : java.nio.ByteOrder.BIG_ENDIAN);
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(file.toPath())) {
            channel.position(layout.offset);
            for (int frame = 0; frame < planes.length; frame++) {
                int[] values = planes[frame] = new int[count];
                float[] display = new float[count]; // ImageJ bridge representation
                for (int pos = 0; pos < count;) {
                    block.clear();
                    block.limit(4 * Math.min(count - pos, block.capacity() / 4));
                    while (block.hasRemaining()) if (channel.read(block) < 0) throw new IOException("RAW 文件读取不完整");
                    block.flip();
                    while (block.hasRemaining()) {
                        values[pos] = block.getInt();
                        display[pos] = Integer.toUnsignedLong(values[pos]);
                        pos++;
                    }
                }
                preview.addSlice(new ij.process.FloatProcessor(layout.width, layout.height, display));
            }
        }
        LoadedImage image = new LoadedImage(new ImagePlus(file.getName(), preview), file, -1, planes);
        image.raw = layout;
        return image;
    }
}
