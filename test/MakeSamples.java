import ij.*; import ij.process.*; import ij.io.*; import ij.measure.Calibration;
public class MakeSamples {
    public static void main(String[] a) {
        // line-pair card, 50 µm pixels, calibrated
        CardGen c = CardGen.make(1000, 460, 0.05, 1.1, 1.0, 0, 2026);
        ShortProcessor sp = new ShortProcessor(c.w, c.h);
        for (int i = 0; i < c.data.length; i++) sp.set(i % c.w, i / c.w, (int) Math.max(0, Math.min(65535, Math.round(c.data[i]))));
        ImagePlus imp = new ImagePlus("示例_模拟线对卡_50um.tif", sp);
        Calibration cal = new Calibration(); cal.pixelWidth = cal.pixelHeight = 0.05; cal.setUnit("mm"); imp.setCalibration(cal);
        new FileSaver(imp).saveAsTiff(a[0]);
        // same card without calibration (for the pixel-size estimate)
        ImagePlus imp2 = new ImagePlus("lp_nocal.tif", sp.duplicate());
        new FileSaver(imp2).saveAsTiff(a[1]);
        System.out.println("bar band y: " + c.barY0mm / c.pixelMm + " .. " + c.barY1mm / c.pixelMm + " px");
    }
}
