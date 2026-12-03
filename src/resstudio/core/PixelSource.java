package resstudio.core;

/** Read access to one image plane. Pixel (x, y) covers [x, x+1) × [y, y+1) in image coordinates. */
public interface PixelSource {
    int width();
    int height();
    float getf(int x, int y);
    /** Analysis value; unsigned 32-bit RAW images override this to retain every count. */
    default double value(int x, int y) { return getf(x, y); }
}
