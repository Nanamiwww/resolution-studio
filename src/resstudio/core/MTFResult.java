package resstudio.core;

import java.util.ArrayList;
import java.util.List;

/** Everything one slanted-edge measurement produces. Frequencies are in cycles/pixel. */
public class MTFResult {
    /** true when the edge ran roughly horizontally and the data was transposed */
    public boolean horizontalEdge;
    /** edge tilt in degrees, relative to the pixel column (vertical edge) or row (horizontal edge) */
    public double angleDeg;
    /** rows actually used after trimming to a whole number of phase cycles */
    public int rowsUsed;
    public int roiWidth, roiHeight;
    public int missingPixels;
    public String coverageWarning() {
        int total = roiWidth * roiHeight;
        return "选区含 " + missingPixels + " 个无效像素，已跳过。有效像素 " + (total-missingPixels) + "/" + total;
    }
    /** fitted edge line in ROI coordinates: x = lineA + lineB*y (vertical edge) or y = lineA + lineB*x (horizontal edge) */
    public double lineA, lineB;

    public double binWidth;          // in pixels (perpendicular to the edge)
    public double[] esfX, esf;       // edge spread function
    public double[] lsfX, lsf;       // line spread function (normalised, peak = 1)
    public double[] freq, mtf;       // MTF curve, freq in cycles/pixel

    public double pixelSizeMm;       // 0 when unknown
    public double mtf50 = Double.NaN, mtf20 = Double.NaN, mtf10 = Double.NaN; // cycles/pixel
    public double mtfAtNyquist = Double.NaN;
    public double lsfFwhmPx = Double.NaN;
    public double lowLevel, highLevel; // ESF plateaus
    public double noiseRms = Double.NaN; // noise of the flat regions
    public double contrastToNoise = Double.NaN;

    /** how far the edge moves across the rows used, pixels; below 1 not every sub-pixel phase is sampled */
    public double edgeShiftPx = Double.NaN;
    /** share of the oversampled ESF bins that received no sample (they are filled by interpolation) */
    public double emptyBinFraction;
    /**
     * the rows only repeat this many sub-pixel phases, because the slope is (close to) a simple fraction p/q
     * (e.g. 14°, 18.4°, 26.6°, 33.7°, 45°); 0 = the phases are spread out
     */
    public int phaseRepeat;
    /** experimental option: rotation applied to the ROI before the analysis, degrees (0 = none) */
    public double rotatedDeg;
    /** tilt of the edge in the original image, when the ROI was rotated */
    public double originalAngleDeg = Double.NaN;

    public final List<String> warnings = new ArrayList<String>();
    /** neutral remarks that are not warnings (e.g. why the rotation option did not apply, non-square pixels) */
    public final List<String> infos = new ArrayList<String>();

    /** image, frame, pixel size and its origin at the time of the measurement (for exports); null in tests */
    public Provenance prov;

    public boolean rotated() { return rotatedDeg != 0; }

    /** not every sub-pixel phase is sampled (edge almost parallel to the pixel grid, or ROI too short); gaps are interpolated */
    public boolean sparsePhases() { return !(edgeShiftPx >= 0.95) || emptyBinFraction > 0.05; }

    /**
     * so few sub-pixel phases that the oversampled ESF is clearly wrong: the edge moves less than half a pixel across
     * the rows used. From there on the experimental rotation does better than the standard method (tested on
     * synthetic edges); above it the standard method with interpolated gaps is the more accurate one.
     */
    public boolean veryFewPhases() { return !(edgeShiftPx >= 0.5) || emptyBinFraction > 0.3; }

    /**
     * the sub-pixel phases bunch into a few groups (slope near p/q with q ≤ 9): the binned ESF then has a systematic
     * error that the gap filling cannot remove; on synthetic edges MTF20 / MTF10 were off by 2 % to over 15 %
     */
    public boolean clusteredPhases() { return phaseRepeat >= 1; }

    public String name = "";

    public boolean hasPixelSize() { return pixelSizeMm > 0; }

    /** converts cycles/pixel to lp/mm when a pixel size is known, otherwise returns the input */
    public double toLpMm(double cyclesPerPixel) {
        return hasPixelSize() ? cyclesPerPixel / pixelSizeMm : cyclesPerPixel;
    }

    /** MTF value at an arbitrary frequency (cycles/pixel), linear interpolation */
    public double mtfAt(double f) {
        if (freq == null || freq.length == 0) return Double.NaN;
        if (f <= freq[0]) return mtf[0];
        for (int i = 1; i < freq.length; i++) {
            if (freq[i] >= f) {
                double t = (f - freq[i - 1]) / (freq[i] - freq[i - 1]);
                return mtf[i - 1] + t * (mtf[i] - mtf[i - 1]);
            }
        }
        return Double.NaN;
    }

    public String directionLabel() {
        return horizontalEdge ? "垂直方向（水平刃边）" : "水平方向（竖直刃边）";
    }
}
