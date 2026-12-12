package resstudio.core;

/**
 * Pixel pitch along a measurement direction, for square and non-square pixels.
 * The analyses work in pixel units; these turn their cycles/pixel into lp/mm.
 */
public final class PixelPitch {
    private PixelPitch() {}

    /** Shared input bound for the UI, saved projects and batch calibration. */
    public static final double MAX_UM = 100000.0;

    /**
     * physical length of one pixel step along the image direction (ux, uy) (need not be normalised)
     * @param widthMm pixel width; 0 = unknown (returned as is)
     * @param aspect  pixel height / width
     */
    public static double along(double widthMm, double aspect, double ux, double uy) {
        double n = Math.hypot(ux, uy);
        if (!(widthMm > 0) || n == 0) return widthMm;
        return widthMm * Math.hypot(ux / n, aspect * uy / n);
    }

    /**
     * pitch that turns a bar period measured along the image direction (ux, uy) into mm, for a profile drawn
     * perpendicular to the bars as the image is shown (square screen pixels, also in the straightened view).
     * Bars with physical normal N vary with N·X = n'·x in pixel coordinates, n' = (Nx·pw, Ny·ph); the profile runs
     * along u = n'/|n'|, so one pixel step along it is 1/|n'| = 1/hypot(ux/pw, uy/ph) mm across the bars.
     * Equal to along() for profiles parallel to a pixel axis.
     */
    public static double acrossBars(double widthMm, double aspect, double ux, double uy) {
        double n = Math.hypot(ux, uy);
        if (!(widthMm > 0) || n == 0) return widthMm;
        return 1 / Math.hypot(ux / n / widthMm, uy / n / (widthMm * aspect));
    }

    /**
     * pitch that turns a slanted-edge result from cycles/pixel into lp/mm. The analysis projects on the edge
     * normal in pixel units, (x − a − b·y)·cos θpix for a vertical edge x = a + b·y; the physical distance is
     * pw·(x − a − b·y)·cos θphys with tan θphys = b·pw/ph. So the pitch is pw · cos θphys / cos θpix, and for
     * a horizontal edge y = a + b·x it is ph · cos θphys / cos θpix with tan θphys = b·ph/pw.
     */
    public static double alongEdgeNormal(double widthMm, double aspect, boolean horizontalEdge, double slope) {
        if (!(widthMm > 0)) return widthMm;
        double cpix = Math.cos(Math.atan(slope));
        if (!horizontalEdge) return widthMm * Math.cos(Math.atan(slope / aspect)) / cpix;
        return widthMm * aspect * Math.cos(Math.atan(slope * aspect)) / cpix;
    }
}
