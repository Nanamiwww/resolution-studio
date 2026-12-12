package resstudio.core;

import java.util.Arrays;

/**
 * Slanted-edge MTF (presampled MTF), following the method of ISO 12233 and IEC 62220-1:
 *  1. locate the edge in every row (centroid of the windowed derivative) and fit a straight line;
 *  2. project every pixel onto the edge normal and bin into 1/oversample-pixel bins (oversampled ESF);
 *  3. differentiate to get the LSF, window it, Fourier transform and normalise to 1 at zero frequency.
 *
 * Input data must be linear in exposure (raw detector values, not gamma-corrected).
 */
public final class SlantedEdgeMTF {

    private SlantedEdgeMTF() {}

    /**
     * @param data   pixel values of the ROI, row-major, length w*h
     * @param saturationLevel value treated as saturated (e.g. 65535 for 16-bit), 0 = do not check
     */
    public static MTFResult analyze(float[] data, int w, int h, MTFSettings s, double saturationLevel) {
        if (data == null) throw new IllegalArgumentException("缺少选区像素数据");
        double[] values = new double[data.length];
        for (int i = 0; i < values.length; i++) values[i] = data[i];
        return analyze(values, w, h, s, saturationLevel);
    }

    public static MTFResult analyze(double[] data, int w, int h, MTFSettings s, double saturationLevel) {
        return analyze(data,w,h,s,saturationLevel,Progress.NONE);
    }

    public static MTFResult analyze(double[] data, int w, int h, MTFSettings s, double saturationLevel, Progress progress) {
        progress.step(15,"计算刃边方向");
        if (w < 3 || h < 3) throw new IllegalArgumentException("选区太小，至少需要 3×3 像素");
        if (data == null || data.length != (long)w*h) throw new IllegalArgumentException("选区宽、高与像素数据长度不一致");
        MTFResult r = new MTFResult();
        r.roiWidth = w; r.roiHeight = h;
        r.pixelSizeMm = s.pixelSizeMm;

        // ---- saturation check (on the original data)
        int missing = 0;
        for (double value : data) if (!Double.isFinite(value)) missing++;
        if (missing > data.length / 2) throw new IllegalArgumentException("选区有效像素不足一半，无法进行刃边分析");
        r.missingPixels = missing;
        if (missing > 0) r.warnings.add(r.coverageWarning());
        if (saturationLevel > 0) {
            int sat = 0;
            for (double v : data) if (Double.isFinite(v) && v >= saturationLevel) sat++;
            if (sat > data.length * 0.005)
                r.warnings.add(String.format("选区内有 %.1f%% 的像素达到饱和值，饱和会让 MTF 偏高，建议降低曝光", 100.0 * sat / data.length));
        }

        // ---- orientation: the edge must run vertically (intensity changes along x)
        double gx = 0, gy = 0;
        int nx = 0, ny = 0;
        for (int y = 0; y < h - 1; y++)
            for (int x = 0; x < w - 1; x++) {
                double v = data[y * w + x];
                double dx = data[y * w + x + 1] - v, dy = data[(y + 1) * w + x] - v;
                if (Double.isFinite(dx)) { gx += Math.abs(dx); nx++; }
                if (Double.isFinite(dy)) { gy += Math.abs(dy); ny++; }
            }
        double[][] d;
        if (nx == 0 || ny == 0) throw new IllegalArgumentException("选区缺少有效的相邻像素，无法判断刃边方向");
        if (gy / ny > gx / nx) {             // horizontal edge → transpose
            r.horizontalEdge = true;
            d = new double[w][h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) d[x][y] = data[y * w + x];
            int t = w; w = h; h = t;
        } else {
            d = new double[h][w];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) d[y][x] = data[y * w + x];
        }
        if (w < 16) throw new IllegalArgumentException("垂直于刃边方向的选区太窄（少于 16 像素），请把选区横跨刃边拉宽一些");
        if (h < 8) throw new IllegalArgumentException("沿刃边方向的选区太短（少于 8 像素），请把选区沿刃边拉长一些");

        // ---- polarity: make the edge go from dark (left) to bright (right)
        int band = Math.max(1, w / 8);
        double left = 0, right = 0;
        int nl = 0, nr = 0;
        for (int y = 0; y < h; y++)
            for (int i = 0; i < band; i++) {
                double l = d[y][i], rr = d[y][w - 1 - i];
                if (Double.isFinite(l)) { left += l; nl++; }
                if (Double.isFinite(rr)) { right += rr; nr++; }
            }
        if (nl == 0 || nr == 0) throw new IllegalArgumentException("刃边一侧缺少有效像素，无法确定明暗平台");
        double sign = right / nr >= left / nl ? 1 : -1;

        // ---- pass 1: per-row edge location from the peak of the smoothed derivative, refined by a windowed centroid
        double[] rowDeriv = new double[w];
        double[] cent = new double[h];
        boolean[] ok = new boolean[h];
        int half = Math.max(6, Math.min(w / 4, 40));
        for (int y = 0; y < h; y++) {
            derivative(d[y], sign, rowDeriv);
            int peak = 1; double best = -Double.MAX_VALUE;
            for (int x = 2; x < w - 2; x++) {
                double sm = rowDeriv[x - 1] + 2 * rowDeriv[x] + rowDeriv[x + 1];
                if (sm > best) { best = sm; peak = x; }
            }
            double c = windowedCentroid(rowDeriv, peak, half);
            cent[y] = c; ok[y] = !Double.isNaN(c);
        }
        double[] fit = robustLineFit(cent, ok);
        if (fit == null) throw new IllegalArgumentException(missing > 0 ? "剔除无效像素后，能够定位刃边的行不足" : "没有找到清晰的刃边，请确认选区里只有一条直的明暗边界");

        // ---- pass 2: centroid with the window centred on the fitted line
        for (int y = 0; y < h; y++) {
            derivative(d[y], sign, rowDeriv);
            double c = windowedCentroid(rowDeriv, fit[0] + fit[1] * y, half);
            cent[y] = c; ok[y] = !Double.isNaN(c);
        }
        double[] fit2 = robustLineFit(cent, ok);
        if (fit2 != null) fit = fit2;
        double a = fit[0], b = fit[1];
        r.lineA = a; r.lineB = b;

        double theta = Math.atan(b);
        r.angleDeg = Math.toDegrees(theta);
        double absDeg = Math.abs(r.angleDeg);
        // the ESF is projected onto the true edge normal, so a large tilt does not distort the frequency axis; it only
        // changes the direction that is measured, which turning the image cannot change back
        if (absDeg > 10.0)
            r.warnings.add(String.format("刃边倾斜角 %.1f° 偏大（建议 2°~5°，IEC 62220-1 推荐约 1.5°~3°）：测到的是沿刃边法线方向的 MTF。"
                    + "模糊各向同性时与水平 / 垂直方向相差在 1%% 以内；行、列方向模糊不同的探测器会有差别。旋转图像也改变不了测量方向", absDeg));

        // ---- use a whole number of phase cycles so every sub-pixel bin is sampled evenly
        double shift = h * Math.abs(b);
        int y0 = 0, y1 = h;
        if (shift >= 1 && Math.abs(b) > 1e-9) {
            int n = (int) Math.floor(Math.floor(shift) / Math.abs(b));
            n = Math.max(2, Math.min(h, n));
            y0 = (h - n) / 2; y1 = y0 + n;
        }
        if (missing > 0) {
            while (y0 < y1 && !hasFinite(d[y0])) y0++;
            while (y1 > y0 && !hasFinite(d[y1-1])) y1--;
        }
        if (missing > 0 && y1-y0 < 8) throw new IllegalArgumentException("有效像素覆盖的刃边长度不足 8 行");

        // ---- project onto the edge normal and bin
        double cos = Math.cos(theta);
        double pmin = -Double.MAX_VALUE, pmax = Double.MAX_VALUE;
        for (int y = y0; y < y1; y++) {
            if ((y & 63) == 0) Progress.check();
            double c = a + b * y;
            pmin = Math.max(pmin, (0 - c) * cos);
            pmax = Math.min(pmax, (w - 1 - c) * cos);
        }
        if (pmax - pmin < 8) throw new IllegalArgumentException("刃边太靠近选区边缘，请让刃边位于选区中部，两侧各留出足够的平坦区域");
        double dx = 1.0 / Math.max(1, s.oversample);
        r.binWidth = dx;
        int kmin = (int) Math.ceil(pmin / dx), kmax = (int) Math.floor(pmax / dx);
        int nb = kmax - kmin + 1;
        double[] sum = new double[nb];
        int[] cnt = new int[nb];
        int[] geometric = missing == 0 ? null : new int[nb];
        boolean[] validPhase = missing == 0 ? null : new boolean[h];
        for (int y = y0; y < y1; y++) {
            if ((y & 63) == 0) Progress.check();
            double c = a + b * y;
            boolean contributed = false;
            for (int x = 0; x < w; x++) {
                double p = (x - c) * cos;
                int k = (int) Math.round(p / dx) - kmin;
                if (k < 0 || k >= nb) continue;
                if (geometric != null) geometric[k]++;
                if (Double.isFinite(d[y][x])) {
                    sum[k] += d[y][x]; cnt[k]++; contributed = true;
                    if (validPhase != null && Math.abs(p) <= 2) validPhase[y] = true;
                }
            }
            if (contributed) r.rowsUsed++;
        }
        if (missing > 0 && r.rowsUsed < 8) throw new IllegalArgumentException("剔除缺失数据后，实际参与刃边测量的行少于 8");
        double[] esf = new double[nb];
        double[] ex = new double[nb];
        int empty = 0;
        for (int k = 0; k < nb; k++) {
            ex[k] = (k + kmin) * dx;
            esf[k] = cnt[k] > 0 ? sum[k] / cnt[k] : Double.NaN;
            if (cnt[k] == 0) empty++;
        }
        if (geometric != null) {
            int lost = 0;
            for (int k = 0; k < nb; k++) {
                if (cnt[k] > 0) lost = 0;
                else if (geometric[k] > 0 && ++lost >= Math.max(1, s.oversample))
                    throw new IllegalArgumentException("无效像素造成 ESF 连续采样缺口，请更换选区");
            }
            int centerBin = -kmin;
            if (centerBin >= 0 && centerBin < nb && geometric[centerBin] > 0 && cnt[centerBin] == 0)
                throw new IllegalArgumentException("刃边中心的采样区间缺少有效像素，请更换选区");
        }
        fillGaps(esf);
        r.edgeShiftPx = (y1 - y0) * Math.abs(b);
        r.emptyBinFraction = (double) empty / nb;
        r.phaseRepeat = r.edgeShiftPx >= 0.5 ? phaseGroups(a, b, y0, y1, validPhase) : 0;
        // sub-pixel phases: one message, by how bad it is and what causes it
        boolean angleCause = absDeg < 2.0, shortShift = !(r.edgeShiftPx >= 0.5);
        String cause = angleCause ? String.format("刃边倾斜角只有 %.2f°", absDeg) : "沿刃边方向的选区太短";
        if (shortShift)
            r.warnings.add(String.format("%s，刃边在选区内只横移了 %.2f 像素，亚像素采样严重不足，MTF 不可靠。", cause, r.edgeShiftPx)
                    + (angleCause ? "最好把刃边转 2°~5° 重新拍摄" + ROTATION_HINT : "请沿刃边方向把选区拉长"));
        else if (r.clusteredPhases())
            r.warnings.add(String.format("刃边倾角 %.2f° 接近一个“整齐”的斜率，各行只重复 %d 种亚像素位置，过采样的 ESF 有系统误差，"
                    + "MTF 可能偏差几个百分点甚至更多。最好把刃边转动一点重新拍摄（避开 14°、18.4°、26.6°、33.7°、45° 这类角度，2°~5° 最稳妥）",
                    absDeg, r.phaseRepeat) + ROTATION_HINT);
        else if (r.veryFewPhases())
            r.warnings.add(String.format("有 %.0f%% 的亚像素区间没有采样点，过采样的 ESF 不可靠", r.emptyBinFraction * 100));
        else if (r.sparsePhases())
            r.warnings.add(String.format("%s，刃边在选区内只横移了 %.2f 像素，有 %.0f%% 的亚像素区间靠插值补齐，MTF 可能略有偏差；", cause, r.edgeShiftPx, r.emptyBinFraction * 100)
                    + (angleCause ? "更稳妥的做法是让刃边倾斜 2°~5°，或把选区沿刃边方向拉长" : "可以沿刃边方向把选区拉长"));
        else if (absDeg < 1.0)
            r.warnings.add(String.format("刃边倾斜角只有 %.2f°，好在选区够长，亚像素采样仍然够用；更稳妥的做法是让刃边倾斜 2°~5°", absDeg));
        progress.step(42,"构建线扩展函数");
        r.esfX = ex; r.esf = esf;

        // plateaus and noise
        int q = Math.max(2, nb / 5);
        double lo = 0, hi = 0;
        for (int k = 0; k < q; k++) { lo += esf[k]; hi += esf[nb - 1 - k]; }
        lo /= q; hi /= q;
        r.lowLevel = lo; r.highLevel = hi;

        // ---- LSF
        double[] lsf = new double[nb];
        for (int k = 1; k < nb - 1; k++) lsf[k] = sign * (esf[k + 1] - esf[k - 1]) / 2.0;
        lsf[0] = lsf[1]; lsf[nb - 1] = lsf[nb - 2];

        // centre of the LSF (centroid of the positive lobe around the peak)
        int pk = 0;
        for (int k = 1; k < nb; k++) if (lsf[k] > lsf[pk]) pk = k;
        if (lsf[pk] <= 0) throw new IllegalArgumentException("没有找到清晰的刃边");
        double center = ex[pk];

        r.lsfFwhmPx = fwhm(ex, lsf, pk);

        double[] wl = lsf.clone();
        if (s.hammingWindow) {
            double rad = Math.max(center - ex[0], ex[nb - 1] - center);
            for (int k = 0; k < nb; k++) {
                double u = (ex[k] - center) / rad;
                wl[k] *= 0.54 + 0.46 * Math.cos(Math.PI * u);
            }
        }

        // ---- MTF by direct Fourier sum (equivalent to a zero-padded DFT, but on any frequency grid)
        double step = s.frequencyStep, fmax = s.maxFrequency;
        int nf = (int) Math.round(fmax / step) + 1;
        double[] freq = new double[nf], mtf = new double[nf];
        double dc = 0;
        for (double v : wl) dc += v;
        for (int i = 0; i < nf; i++) {
            if ((i & 15) == 0) progress.step(48+42*i/nf,"计算频率响应");
            double f = i * step;
            double re = 0, im = 0;
            for (int k = 0; k < nb; k++) {
                double ph = -2 * Math.PI * f * (ex[k] - center);
                re += wl[k] * Math.cos(ph);
                im += wl[k] * Math.sin(ph);
            }
            double m = Math.hypot(re, im) / Math.abs(dc);
            if (s.derivativeCorrection && f > 0) {
                double u = 2 * Math.PI * f * dx;          // 3-point central difference: H(f) = sin(2πfΔ)/(2πfΔ)
                double hcorr = Math.sin(u) / u;
                if (hcorr > 0.1) m /= hcorr; else m /= 0.1;
            }
            freq[i] = f; mtf[i] = m;
        }
        r.freq = freq; r.mtf = mtf;

        // normalised LSF for display
        double[] lsfN = new double[nb];
        for (int k = 0; k < nb; k++) lsfN[k] = lsf[k] / lsf[pk];
        double[] lx = new double[nb];
        for (int k = 0; k < nb; k++) lx[k] = ex[k] - center;
        r.lsfX = lx; r.lsf = lsfN;

        r.mtf50 = crossing(freq, mtf, 0.5);
        r.mtf20 = crossing(freq, mtf, 0.2);
        r.mtf10 = crossing(freq, mtf, 0.1);
        r.mtfAtNyquist = r.mtfAt(0.5);

        // noise in the flat regions far from the edge
        double far = Math.max(4, 3 * (Double.isNaN(r.lsfFwhmPx) ? 2 : r.lsfFwhmPx));
        double ss = 0; int ns = 0;
        for (int y = y0; y < y1; y++) {
            if ((y & 63) == 0) Progress.check();
            double c = a + b * y;
            for (int x = 0; x < w; x++) {
                double p = (x - c) * cos;
                if (Math.abs(p - center) < far) continue;
                int k = (int) Math.round(p / dx) - kmin;
                if (k < 0 || k >= nb) continue;
                double res = d[y][x] - esf[k];
                if (Double.isFinite(res)) { ss += res * res; ns++; }
            }
        }
        if (Math.abs(hi - lo) < 1e-9)
            throw new IllegalArgumentException("选区里没有找到明暗分界：两侧亮度相同，请把选区移到刃边上");
        if (ns > 10) {
            r.noiseRms = Math.sqrt(ss / ns);
            if (r.noiseRms > 0) r.contrastToNoise = Math.abs(hi - lo) / r.noiseRms;
            if (r.contrastToNoise < 3)
                throw new IllegalArgumentException(String.format("选区里没有找到清晰的刃边（两侧亮度差只有噪声的 %.1f 倍），请把选区移到明暗分界线上", r.contrastToNoise));
            if (r.contrastToNoise < 10)
                r.warnings.add(String.format("刃边对比噪声比偏低（%.1f），MTF 高频部分会被噪声抬高，可多帧平均或增加剂量", r.contrastToNoise));
        }
        return r;
    }

    // ------------------------------------------------------------------ helpers

    /** appended to the sub-pixel warnings; EdgeMode removes it again while the rotation option is on */
    public static final String ROTATION_HINT = "；无法重拍时，可在「测量参数」里开启实验性的「旋转计算」作粗略参考";

    /**
     * how many groups the sub-pixel phases of the rows y0..y1 fall into, when they bunch (gaps over 0.11 pixel between
     * the groups, i.e. a slope near p/q with q ≤ 9; 1 for a slope of exactly one pixel per row, 45°). 0 when they are
     * spread out, or cover one stretch of the pixel (a nearly vertical edge, judged by the edge shift instead)
     */
    static int phaseGroups(double a, double b, int y0, int y1) {
        return phaseGroups(a,b,y0,y1,null);
    }

    private static boolean hasFinite(double[] row) {
        for (double value : row) if (Double.isFinite(value)) return true;
        return false;
    }

    private static int phaseGroups(double a, double b, int y0, int y1, boolean[] valid) {
        int n = 0;
        double[] ph = new double[y1-y0];
        for (int y = y0; y < y1; y++) if (valid == null || valid[y]) {
            double c = a + b*y; ph[n++] = c - Math.floor(c);
        }
        if (n < 2) return 0;
        Arrays.sort(ph,0,n);
        int gaps = 0;
        double maxGap = 0;
        for (int i = 0; i < n; i++) {
            double g = (i + 1 < n ? ph[i + 1] : ph[0] + 1) - ph[i];
            if (g > 0.11) gaps++;
            maxGap = Math.max(maxGap, g);
        }
        if (gaps >= 2) return gaps;
        return gaps == 1 && maxGap > 0.89 ? 1 : 0;      // every row at the same phase
    }

    private static void derivative(double[] row, double sign, double[] out) {
        int w = row.length;
        for (int x = 1; x < w - 1; x++) out[x] = sign * (row[x + 1] - row[x - 1]) / 2.0;
        out[0] = 0; out[w - 1] = 0;
    }

    /** centroid of the derivative inside a Hamming window of half-width `half` centred at c0 */
    private static double windowedCentroid(double[] g, double c0, int half) {
        int w = g.length;
        int xa = Math.max(1, (int) Math.floor(c0 - half)), xb = Math.min(w - 2, (int) Math.ceil(c0 + half));
        double sw = 0, sx = 0;
        for (int x = xa; x <= xb; x++) {
            double u = (x - c0) / half;
            if (Math.abs(u) > 1) continue;
            double win = 0.54 + 0.46 * Math.cos(Math.PI * u);
            double v = g[x] * win;
            if (!Double.isFinite(v)) continue;
            sw += v; sx += v * x;
        }
        if (sw <= 1e-12) return Double.NaN;
        return sx / sw;
    }

    /** least-squares line c = a + b*y with two rounds of outlier rejection; returns {a, b} or null */
    private static double[] robustLineFit(double[] c, boolean[] okIn) {
        int n = c.length;
        boolean[] ok = okIn.clone();
        double[] fit = null;
        for (int iter = 0; iter < 3; iter++) {
            double sy = 0, sc = 0, syy = 0, syc = 0; int m = 0;
            for (int y = 0; y < n; y++) if (ok[y]) { sy += y; sc += c[y]; syy += (double) y * y; syc += y * c[y]; m++; }
            if (m < 3) return fit;
            double den = m * syy - sy * sy;
            if (Math.abs(den) < 1e-12) return fit;
            double b = (m * syc - sy * sc) / den;
            double a = (sc - b * sy) / m;
            fit = new double[]{a, b};
            double[] res = new double[m]; int j = 0;
            for (int y = 0; y < n; y++) if (ok[y]) res[j++] = Math.abs(c[y] - (a + b * y));
            Arrays.sort(res);
            double mad = res[m / 2];
            double lim = Math.max(0.5, 4 * 1.4826 * mad);
            boolean changed = false;
            for (int y = 0; y < n; y++) if (ok[y] && Math.abs(c[y] - (a + b * y)) > lim) { ok[y] = false; changed = true; }
            if (!changed) break;
        }
        return fit;
    }

    private static void fillGaps(double[] v) {
        int n = v.length;
        int first = -1;
        for (int i = 0; i < n; i++) if (!Double.isNaN(v[i])) { first = i; break; }
        if (first < 0) return;
        for (int i = 0; i < first; i++) v[i] = v[first];
        int last = first;
        for (int i = first + 1; i < n; i++) {
            if (Double.isNaN(v[i])) continue;
            for (int j = last + 1; j < i; j++) v[j] = v[last] + (v[i] - v[last]) * (j - last) / (double) (i - last);
            last = i;
        }
        for (int i = last + 1; i < n; i++) v[i] = v[last];
    }

    /** first frequency where the curve drops below `level` */
    static double crossing(double[] f, double[] m, double level) {
        for (int i = 1; i < f.length; i++) {
            if (m[i - 1] >= level && m[i] < level) {
                double t = (m[i - 1] - level) / (m[i - 1] - m[i]);
                return f[i - 1] + t * (f[i] - f[i - 1]);
            }
        }
        return Double.NaN;
    }

    private static double fwhm(double[] x, double[] y, int pk) {
        double halfV = y[pk] / 2;
        double l = Double.NaN, rr = Double.NaN;
        for (int k = pk; k > 0; k--) if (y[k - 1] < halfV) { l = x[k - 1] + (halfV - y[k - 1]) / (y[k] - y[k - 1]) * (x[k] - x[k - 1]); break; }
        for (int k = pk; k < y.length - 1; k++) if (y[k + 1] < halfV) { rr = x[k] + (y[k] - halfV) / (y[k] - y[k + 1]) * (x[k + 1] - x[k]); break; }
        return rr - l;
    }
}
