import resstudio.core.*;
import java.util.Random;

/** speed on a large image, and no false straightening on noise / smooth images */
public class StraightenPerf {
    public static void main(String[] a) {
        final int W = 3000, H = 3000;
        final float[] d = new float[W * H];
        double t = Math.toRadians(2.7), ca = Math.cos(t), sa = Math.sin(t);
        Random r = new Random(1);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            double u = (x - W / 2.0) * ca + (y - H / 2.0) * sa, v = -(x - W / 2.0) * sa + (y - H / 2.0) * ca;
            boolean bar = Math.abs(v) < 600 && Math.abs(u) < 1200 && (((int) Math.floor(u / (6 + u / 400.0 + 4))) & 1) == 0;
            d[y * W + x] = (float) ((bar ? 2000 : 12000) + 80 * r.nextGaussian());
        }
        PixelSource s = src(d, W, H);
        long t0 = System.nanoTime();
        Straightener.Result res = Straightener.detect(s, null);
        System.out.printf("3000x3000 bars at 2.70 deg: %.2f deg, coherence %.2f, %d ms%n", res.angleDeg, res.coherence, (System.nanoTime() - t0) / 1000000);
        // noise only
        float[] n = new float[1000 * 800];
        for (int i = 0; i < n.length; i++) n[i] = (float) (1000 + 50 * r.nextGaussian());
        res = Straightener.detect(src(n, 1000, 800), null);
        System.out.printf("noise only: found=%s coherence %.2f angle %.2f%n", res.found, res.coherence, res.angleDeg);
        // a smooth blob (no straight structures)
        float[] b = new float[1000 * 800];
        for (int y = 0; y < 800; y++) for (int x = 0; x < 1000; x++) b[y * 1000 + x] = (float) (1000 + 800 * Math.exp(-((x - 500) * (x - 500) + (y - 400) * (y - 400)) / 40000.0) + 20 * r.nextGaussian());
        res = Straightener.detect(src(b, 1000, 800), null);
        System.out.printf("smooth blob: found=%s coherence %.2f angle %.2f%n", res.found, res.coherence, res.angleDeg);
        // a circle (all orientations)
        float[] c = new float[1000 * 800];
        for (int y = 0; y < 800; y++) for (int x = 0; x < 1000; x++) c[y * 1000 + x] = (float) (((x - 500) * (x - 500) + (y - 400) * (y - 400) < 300 * 300 ? 3000 : 9000) + 30 * r.nextGaussian());
        res = Straightener.detect(src(c, 1000, 800), null);
        System.out.printf("disc: found=%s coherence %.2f angle %.2f%n", res.found, res.coherence, res.angleDeg);
    }
    static PixelSource src(final float[] d, final int w, final int h) {
        return new PixelSource() { public int width() { return w; } public int height() { return h; } public float getf(int x, int y) { return d[y * w + x]; } };
    }
}
