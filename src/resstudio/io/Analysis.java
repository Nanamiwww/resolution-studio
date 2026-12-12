package resstudio.io;

import resstudio.core.*;
import java.awt.Rectangle;
import java.awt.geom.Line2D;
import java.util.Locale;

/** Numerical work shared by interactive and batch measurements. No Swing state is read here. */
public final class Analysis {
    private Analysis(){}
    public static MTFResult edge(LoadedImage img,Rectangle roi,MTFSettings settings,boolean rotate,
                                 double aspect,Progress progress) {
        boolean nonSquare=Math.abs(aspect-1)>.002;
        progress.step(4,"读取选区像素");
        double[] data = img.measurementRegion(roi);
        MTFResult r = SlantedEdgeMTF.analyze(data, roi.width, roi.height, settings, img.saturationLevel(),progress);
        String rotationSkipped = null;    // option on, but not used for this selection: why
        if (rotate) {
            if (nonSquare && RotatedEdge.applies(r))
                rotationSkipped = "非方形像素不支持旋转，已采用标准方法。";
            else if (RotatedEdge.applies(r)) {
                try {
                    r = RotatedEdge.analyze(img, roi, settings, img.saturationLevel(), r);
                } catch (IllegalArgumentException ex) {   // e.g. the turned edge comes too close to the selection border
                    rotationSkipped = "旋转计算失败（" + ex.getMessage() + "），已采用标准方法。";
                }
            }
            else if (Math.abs(r.angleDeg) >= 10 && !r.veryFewPhases())
                rotationSkipped = "倾角较大，沿刃边法线测量，未旋转。";
            else rotationSkipped = !r.veryFewPhases()
                    ? String.format(Locale.US, "采样充分（横移 %.1f 像素），未旋转。", r.edgeShiftPx)
                    : "选区过短，未旋转。请沿刃边延长选区。";
        }
        if (rotationSkipped != null) {  // the option is already on: drop the hint to switch it on
            r.warnings.replaceAll(w -> w.replace(SlantedEdgeMTF.ROTATION_HINT, ""));
            r.infos.add(rotationSkipped);
        }
        checkClipping(img, data, r);
        progress.step(96,"检查采样与曝光");
        r.pixelSizeMm = nonSquare ? PixelPitch.alongEdgeNormal(settings.pixelSizeMm,aspect,r.horizontalEdge,r.lineB) : settings.pixelSizeMm;
        return r;
    }

    private static void checkClipping(LoadedImage img, double[] d, MTFResult r) {
        int bd = img.bitDepth();
        if (bd != 8 && bd != 16) return;
        double max = Double.NEGATIVE_INFINITY;
        for (double v : d) if (Double.isFinite(v)) max = Math.max(max, v);
        int n = 0;
        for (double v : d) if (v == max) n++;
        if (n > d.length * 0.02 && max < img.saturationLevel()) {
            for (String w : r.warnings) if (w.contains("饱和")) return;
            r.warnings.add(String.format(Locale.US, "有 %.1f%% 的像素恰好等于最大值 %.0f，亮侧可能被截断（饱和），会让 MTF 偏高", 100.0 * n / d.length, max));
        }
    }

    public static LinePairAnalyzer.Result card(LoadedImage img,ViewTransform view,Line2D line,Rectangle bounds,
                int width,double sensitivity,double pitch,Progress progress){
        progress.step(8,"提取灰度剖面");
        Profile p=line!=null?Profile.viewLine(img,view,line.getX1(),line.getY1(),line.getX2(),line.getY2(),width)
                : Profile.viewRect(img,view,bounds);
        progress.step(52,"识别线组");
        LinePairAnalyzer.Result r=LinePairAnalyzer.analyze(p,sensitivity);
        progress.step(76,"检查两侧剖面");
        LinePairAnalyzer.addSides(r,img,view,pitch);
        progress.step(96,"核对参照与判据");
        return r;
    }
}
