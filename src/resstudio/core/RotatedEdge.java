package resstudio.core;

import java.awt.Rectangle;

/**
 * Experimental: slanted-edge MTF of an edge whose tilt gives too few sub-pixel phases (almost parallel to the
 * pixel grid, or a selection that is too short). The selection is resampled turned to a {@link #TARGET_DEG}
 * tilt with cubic convolution and analysed as usual; the blur of the interpolation kernel is then divided out.
 *
 * Why the result stays approximate: rotating cannot create sub-pixel information the original sampling never
 * had. Detail above the Nyquist frequency is already folded back (aliased) into the samples and remains in the
 * result, and above 0.5 cycles/pixel the curve shows interpolation artefacts rather than the system. For blurry
 * systems (MTF small at Nyquist, typical of scintillator-based X-ray imaging) the estimate is usually close; for
 * sharp systems it is not.
 */
public final class RotatedEdge {
    private RotatedEdge() {}

    /** tilt the edge is turned to */
    public static final double TARGET_DEG = 4.0;
    /** largest factor used when dividing out the kernel response */
    private static final double MAX_GAIN = 2.0;

    /**
     * whether the rotation is worth doing for this (standard) result: only when the sub-pixel phases are very
     * few because the edge is almost parallel to the pixel grid. With a reasonable angle the cure for few phases
     * is a longer selection, and with half a pixel of edge movement or more the standard method is more accurate.
     */
    public static boolean applies(MTFResult plain) {
        return (plain.veryFewPhases() && Math.abs(plain.angleDeg) < 2.0) || plain.clusteredPhases();
    }

    /** Keys cubic convolution kernel, a = -0.5 (the usual "bicubic") */
    static double keys(double x) {
        x = Math.abs(x);
        if (x <= 1) return (1.5 * x - 2.5) * x * x + 1;
        if (x < 2) return ((-0.5 * x + 2.5) * x - 4) * x + 2;
        return 0;
    }

    /** frequency response of the cubic kernel at f cycles/pixel (its Fourier transform) */
    public static double kernelResponse(double f) {
        int n = 2000;
        double s = 0, dx = 2.0 / n;
        for (int i = 0; i < n; i++) {
            double x = (i + 0.5) * dx;
            s += keys(x) * Math.cos(2 * Math.PI * f * x);
        }
        return 2 * s * dx;
    }

    /** the selection resampled turned by psi (radians) about its centre; pixels outside the image are clamped */
    public static float[] rotatedRegion(PixelSource src, Rectangle roi, double psi) {
        double[] precise = rotatedValues(src, roi, psi);
        float[] values = new float[precise.length];
        for (int i = 0; i < values.length; i++) values[i] = (float) precise[i];
        return values;
    }

    private static double[] rotatedValues(PixelSource src, Rectangle roi, double psi) {
        int w = roi.width, h = roi.height, W = src.width(), H = src.height();
        double cx = roi.x + w / 2.0, cy = roi.y + h / 2.0, c = Math.cos(psi), s = Math.sin(psi);
        double[] out = new double[w * h];
        double[] wx = new double[4], wy = new double[4];
        for (int j = 0; j < h; j++)
            for (int i = 0; i < w; i++) {
                double px = roi.x + i + 0.5 - cx, py = roi.y + j + 0.5 - cy;
                double qx = cx + c * px - s * py - 0.5, qy = cy + s * px + c * py - 0.5;   // pixel (k, l) has its centre at (k + 0.5, l + 0.5)
                int ix = (int) Math.floor(qx), iy = (int) Math.floor(qy);
                double fx = qx - ix, fy = qy - iy;
                for (int k = 0; k < 4; k++) { wx[k] = keys(fx - (k - 1)); wy[k] = keys(fy - (k - 1)); }
                double v = 0;
                for (int l = 0; l < 4; l++) {
                    int yy = Math.max(0, Math.min(H - 1, iy + l - 1));
                    double row = 0;
                    for (int k = 0; k < 4; k++) row += wx[k] * src.value(Math.max(0, Math.min(W - 1, ix + k - 1)), yy);
                    v += wy[l] * row;
                }
                out[j * w + i] = v;
            }
        return out;
    }

    /**
     * @param plain the ordinary analysis of the same selection (gives the edge direction and tilt)
     * @return the analysis of the turned selection, frequencies on the same scale (rotation keeps distances)
     */
    public static MTFResult analyze(PixelSource src, Rectangle roi, MTFSettings s, double saturationLevel, MTFResult plain) {
        return analyze(src, roi, s, saturationLevel, plain, (plain.angleDeg >= 0 ? 1 : -1) * TARGET_DEG);
    }

    /** as above, turning the edge to the given tilt (same sign convention as {@link MTFResult#angleDeg}, |target| < 45°) */
    public static MTFResult analyze(PixelSource src, Rectangle roi, MTFSettings s, double saturationLevel, MTFResult plain, double target) {
        double theta = plain.angleDeg;
        // vertical edge: x = a + y·tanθ, turning the content by ψ gives θ + ψ; horizontal edge: θ − ψ
        double psiDeg = plain.horizontalEdge ? theta - target : target - theta;
        double[] d = rotatedValues(src, roi, Math.toRadians(psiDeg));

        // After turning, the edge drifts sideways by ±(length/2)·tan 4° across the selection (±7 px for 200 rows).
        // The ESF only covers the distances that all rows have in common, so the drift eats into it: keep the
        // rows (columns for a horizontal edge) in which the edge stays within half the room it has to the nearer
        // side. An edge that left the selection in some rows, or a long selection with a large drift, would
        // otherwise leave too little of the flat parts and cut the LSF tails.
        int rw = roi.width, rh = roi.height;
        int across = plain.horizontalEdge ? rh : rw, along = plain.horizontalEdge ? rw : rh;
        double mid = (along - 1) / 2.0;
        double slope = Math.tan(Math.toRadians(target));
        // where the turned edge crosses the middle row (across the edge): the edge point of the middle row, turned
        // with the content (rotatedRegion samples q = c + R(ψ)(p − c), so an image point q appears at c + R(−ψ)(q − c))
        double e0 = plain.lineA + plain.lineB * mid;
        double qx = (plain.horizontalEdge ? mid : e0) + 0.5, qy = (plain.horizontalEdge ? e0 : mid) + 0.5;
        double ps = Math.toRadians(psiDeg), dx = qx - rw / 2.0, dy = qy - rh / 2.0;
        double px = rw / 2.0 + Math.cos(ps) * dx + Math.sin(ps) * dy - 0.5, py = rh / 2.0 - Math.sin(ps) * dx + Math.cos(ps) * dy - 0.5;
        double pAcross = plain.horizontalEdge ? py : px, pAlong = plain.horizontalEdge ? px : py;
        double em = pAcross - (pAlong - mid) * slope;
        double fw = Double.isNaN(plain.lsfFwhmPx) ? 2 : plain.lsfFwhmPx;
        double margin = Math.max(6, Math.min(across / 4.0, 3 * fw));
        double lo = margin, hi = across - 1 - margin;
        if (!(em >= lo && em <= hi))
            throw new IllegalArgumentException("刃边离选区边缘太近，旋转后会移出选区；请让刃边位于选区中部");
        double drift = Math.min(em - lo, hi - em) / 2;               // allowed sideways movement, each way
        double halfRows = drift / Math.abs(slope);
        int k0 = (int) Math.max(0, Math.ceil(mid - halfRows)), k1 = (int) Math.min(along - 1, Math.floor(mid + halfRows));
        int n = k1 - k0 + 1, minRows = (int) Math.ceil(2 / Math.abs(slope));   // at least two phase cycles
        if (n < minRows)
            throw new IllegalArgumentException("选区太短或刃边离选区边缘太近，旋转后可用的部分不够");
        double[] c;
        int cw, ch;
        if (!plain.horizontalEdge) {
            cw = rw; ch = n;
            c = java.util.Arrays.copyOfRange(d, k0 * rw, (k1 + 1) * rw);
        } else {
            cw = n; ch = rh;
            c = new double[cw * ch];
            for (int y = 0; y < rh; y++) System.arraycopy(d, y * rw + k0, c, y * cw, n);
        }
        MTFResult r = SlantedEdgeMTF.analyze(c, cw, ch, s, saturationLevel);
        if (r.horizontalEdge != plain.horizontalEdge || Math.abs(r.angleDeg - target) > 1.0)
            throw new IllegalArgumentException("旋转后没有找到与原刃边一致的边界");

        // divide out the interpolation blur along the edge normal (the kernel acts along the original pixel axes)
        double t0 = Math.toRadians(theta), ct = Math.abs(Math.cos(t0)), st = Math.abs(Math.sin(t0));
        for (int i = 0; i < r.freq.length; i++) {
            double f = r.freq[i];
            double k = kernelResponse(f * ct) * kernelResponse(f * st);
            r.mtf[i] /= Math.max(1.0 / MAX_GAIN, k);
        }
        r.mtf50 = SlantedEdgeMTF.crossing(r.freq, r.mtf, 0.5);
        r.mtf20 = SlantedEdgeMTF.crossing(r.freq, r.mtf, 0.2);
        r.mtf10 = SlantedEdgeMTF.crossing(r.freq, r.mtf, 0.1);
        r.mtfAtNyquist = r.mtfAt(0.5);

        r.rotatedDeg = psiDeg;
        r.originalAngleDeg = theta;
        r.angleDeg = theta;                  // report the real tilt of the edge
        r.lineA = plain.lineA; r.lineB = plain.lineB; r.horizontalEdge = plain.horizontalEdge;   // the edge as found in the image
        r.edgeShiftPx = plain.edgeShiftPx;
        r.emptyBinFraction = plain.emptyBinFraction;
        r.phaseRepeat = plain.phaseRepeat;
        r.warnings.clear();
        String why = plain.clusteredPhases() ? String.format(java.util.Locale.US, "各行只重复 %d 种亚像素位置", plain.phaseRepeat) : "亚像素采样严重不足";
        r.warnings.add(String.format(java.util.Locale.US, "实验性结果：刃边原倾角 %.2f°，" + why + "，已把选区旋转 %.2f°（刃边转到约 %.0f°）后计算。"
                + "旋转用了三次卷积插值，已按插值核的频率响应补偿；原始采样里缺失的亚像素信息和混叠无法恢复，"
                + "接近奈奎斯特频率（约 0.7 倍以上）的部分误差可能很大，更高频率不可信，只作粗略参考", Math.abs(theta), Math.abs(psiDeg), TARGET_DEG));
        for (String w : plain.warnings) if (w.contains("饱和") || w.contains("对比噪声比") || w.contains("偏大")) r.warnings.add(w);
        if (plain.missingPixels > 0) r.warnings.add("原始" + plain.coverageWarning());
        if (r.missingPixels > 0) r.warnings.add("旋转后" + r.coverageWarning());
        return r;
    }
}
