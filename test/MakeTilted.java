import ij.*; import ij.process.*; import ij.io.*; import ij.measure.Calibration;

/** tilted line-pair cards for the straightening UI test: args = output folder */
public class MakeTilted {
    public static void main(String[] a) {
        for (double t : new double[]{4.0, -12.0, 0.0}) {
            CardGen c = CardGen.make(1000, 460, 0.05, 1.1, 1.0, t, 2026);
            ShortProcessor sp = new ShortProcessor(c.w, c.h);
            for (int i = 0; i < c.data.length; i++) sp.set(i % c.w, i / c.w, (int) Math.max(0, Math.min(65535, Math.round(c.data[i]))));
            String name = "lp_tilt_" + (t < 0 ? "m" : "") + (int) Math.abs(t) + ".tif";
            ImagePlus imp = new ImagePlus(name, sp);
            Calibration cal = new Calibration(); cal.pixelWidth = cal.pixelHeight = 0.05; cal.setUnit("mm"); imp.setCalibration(cal);
            new FileSaver(imp).saveAsTiff(a[0] + "/" + name);
            System.out.println(name + " bar band y: " + c.barY0mm / c.pixelMm + " .. " + c.barY1mm / c.pixelMm + " px");
        }
    }
}
