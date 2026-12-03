import resstudio.core.*;
import java.awt.Rectangle;

/** which selections the rotation option now turns, what the warnings say, and the result with and without turning */
public class ClusterRuleTest {
    public static void main(String[] a) {
        int W = 560, H = 560;
        double[] degs = {0, 0.1, 0.2, 0.4, 3, 7.125, 9.462, 10, 14.036, 15, 18.435, 20, 26.565, 26.0, 30, 33.690, 36.87, 40, 44.5, 45};
        for (double off : new double[]{0}) {                 // edge centred, and 35 px off the centre of the selection
            System.out.println(off == 0 ? "edge through the selection centre:" : "edge 35 px to the right of the selection centre:");
            for (double deg : degs) {
                double sigma = 0.8;
                double tn = Math.tan(Math.toRadians(Math.max(deg, 1)));
                int h = (int) Math.min(240, 110 / tn), w = 220;
                Rectangle roi = new Rectangle(280 - w / 2, 280 - h / 2, w, h);
                float[] d = RotPhaseTest.edge(W, H, 280.3 + off, deg == 45 ? 44.9999 : deg, sigma, 0, 1);
                float[] reg = new float[roi.width * roi.height];
                for (int y = 0; y < roi.height; y++) for (int x = 0; x < roi.width; x++) reg[y * roi.width + x] = d[(roi.y + y) * W + roi.x + x];
                MTFResult std = SlantedEdgeMTF.analyze(reg, roi.width, roi.height, new MTFSettings(), 0);
                double n20 = LargeAngleTest.level(sigma, deg, 0.2), n10 = LargeAngleTest.level(sigma, deg, 0.1);
                String rot = "-";
                if (RotatedEdge.applies(std)) {
                    try {
                        MTFResult r = RotatedEdge.analyze(RotEdgeTest.src(d, W, H), roi, new MTFSettings(), 0, std);
                        rot = String.format("turned %+.1f°: %s %s (%d rows)", r.rotatedDeg, LargeAngleTest.pct(r.mtf20, n20), LargeAngleTest.pct(r.mtf10, n10), r.rowsUsed);
                    } catch (IllegalArgumentException e) { rot = "turn failed: " + e.getMessage(); }
                }
                String warn = "";
                for (String s : std.warnings) if (s.contains("亚像素") || s.contains("偏大")) warn += " [" + s.substring(0, Math.min(26, s.length())) + "…]";
                System.out.printf("  θ=%6.3f° groups %d applies %-5b | standard %s %s | %s%s%n", deg, std.phaseRepeat, RotatedEdge.applies(std),
                        LargeAngleTest.pct(std.mtf20, n20), LargeAngleTest.pct(std.mtf10, n10), rot, warn);
            }
        }
    }
}
