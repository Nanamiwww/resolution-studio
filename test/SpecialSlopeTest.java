import resstudio.core.*;
import java.awt.Rectangle;

/** edges whose slope is a simple fraction p/q repeat the same q sub-pixel phases: standard method vs turned to 4° */
public class SpecialSlopeTest {
    public static void main(String[] a) {
        int W = 520, H = 520;
        int[][] pq = {{1,12},{1,10},{1,8},{1,7},{1,6},{1,5},{1,4},{2,7},{1,3},{2,5},{1,2},{3,5},{2,3},{3,4},{1,1}};
        System.out.println("slope p/q: worst MTF20 / MTF10 error against the true MTF along the edge normal, σ = 0.6 / 0.8 / 1.1 px");
        for (int[] r : pq) {
            double deg = Math.toDegrees(Math.atan((double) r[0] / r[1]));
            StringBuilder sb = new StringBuilder();
            for (double sigma : new double[]{0.6, 0.8, 1.1}) {
                double tn = Math.tan(Math.toRadians(deg));
                int h = (int) Math.min(240, 120 / tn), w = 200;
                Rectangle roi = new Rectangle(260 - w / 2, 260 - h / 2, w, h);
                double e20 = 0, e10 = 0, r20 = 0, r10 = 0;
                for (double off : new double[]{0.3, 0.55}) {
                    float[] d = RotPhaseTest.edge(W, H, 260 + off, deg == 45 ? 44.999 : deg, sigma, 0, 1);
                    float[] reg = new float[roi.width * roi.height];
                    for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                    MTFResult std = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, new MTFSettings(), 0);
                    double n20 = LargeAngleTest.level(sigma, deg, 0.2), n10 = LargeAngleTest.level(sigma, deg, 0.1);
                    e20 = Math.max(e20, Math.abs(std.mtf20 / n20 - 1)); e10 = Math.max(e10, Double.isNaN(std.mtf10) ? 9.99 : Math.abs(std.mtf10 / n10 - 1));
                    MTFResult rt = RotatedEdge.analyze(RotEdgeTest.src(d, W, H), roi, new MTFSettings(), 0, std);
                    r20 = Math.max(r20, Math.abs(rt.mtf20 / n20 - 1)); r10 = Math.max(r10, Math.abs(rt.mtf10 / n10 - 1));
                }
                sb.append(String.format("  σ%.1f std %4.1f%%/%5.1f%% rot %3.1f%%/%3.1f%%", sigma, e20 * 100, e10 * 100, r20 * 100, r10 * 100));
            }
            System.out.printf("%d/%-2d (%6.3f°)%s%n", r[0], r[1], deg, sb);
        }
    }
}
