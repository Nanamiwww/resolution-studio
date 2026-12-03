package resstudio.core;

import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;

/**
 * Relation between the canvas the user looks at ("view") and the original pixel grid ("image").
 * A straightened view is the image turned by a small angle about its centre, on a canvas large
 * enough to hold all of it. Only the display is resampled; measurements map their geometry back
 * to image coordinates and read the original pixels.
 */
public final class ViewTransform {
    /** angle (degrees) the image is turned by for display; image direction `angleDeg` becomes the view x axis */
    public final double angleDeg;
    public final int imageW, imageH, viewW, viewH;
    private final AffineTransform toView, toImage;

    private ViewTransform(int w, int h, double angleDeg) {
        this.imageW = w; this.imageH = h;
        this.angleDeg = angleDeg;
        double a = Math.toRadians(angleDeg), c = Math.abs(Math.cos(a)), s = Math.abs(Math.sin(a));
        if (angleDeg == 0) { viewW = w; viewH = h; }
        else { viewW = (int) Math.ceil(w * c + h * s - 1e-6); viewH = (int) Math.ceil(w * s + h * c - 1e-6); }
        AffineTransform t = new AffineTransform();
        t.translate(viewW / 2.0, viewH / 2.0);
        t.rotate(-a);
        t.translate(-w / 2.0, -h / 2.0);
        toView = t;
        try { toImage = t.createInverse(); } catch (NoninvertibleTransformException e) { throw new IllegalStateException(e); }
    }

    public static ViewTransform identity(int w, int h) { return new ViewTransform(w, h, 0); }

    /** a view in which the image direction at `angleDeg` (y pointing down, as in image coordinates) runs along x */
    public static ViewTransform straightened(int w, int h, double angleDeg) { return new ViewTransform(w, h, angleDeg); }

    public boolean isIdentity() { return angleDeg == 0; }

    public Point2D.Double toImage(double vx, double vy) {
        Point2D.Double p = new Point2D.Double();
        toImage.transform(new Point2D.Double(vx, vy), p);
        return p;
    }

    public Point2D.Double toView(double ix, double iy) {
        Point2D.Double p = new Point2D.Double();
        toView.transform(new Point2D.Double(ix, iy), p);
        return p;
    }

    public AffineTransform imageToView() { return new AffineTransform(toView); }

    /** outline of the original image in view coordinates */
    public Path2D imageOutline() {
        Path2D p = new Path2D.Double();
        double[][] c = {{0, 0}, {imageW, 0}, {imageW, imageH}, {0, imageH}};
        for (int i = 0; i < 4; i++) {
            Point2D.Double v = toView(c[i][0], c[i][1]);
            if (i == 0) p.moveTo(v.x, v.y); else p.lineTo(v.x, v.y);
        }
        p.closePath();
        return p;
    }

    /** bounding box, in image pixels, of a view rectangle (clipped to the image) */
    public Rectangle imageBounds(Rectangle2D view) {
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        double[][] c = {{view.getMinX(), view.getMinY()}, {view.getMaxX(), view.getMinY()}, {view.getMaxX(), view.getMaxY()}, {view.getMinX(), view.getMaxY()}};
        for (double[] q : c) {
            Point2D.Double p = toImage(q[0], q[1]);
            x0 = Math.min(x0, p.x); y0 = Math.min(y0, p.y); x1 = Math.max(x1, p.x); y1 = Math.max(y1, p.y);
        }
        Rectangle r = new Rectangle((int) Math.floor(x0), (int) Math.floor(y0), (int) Math.ceil(x1) - (int) Math.floor(x0), (int) Math.ceil(y1) - (int) Math.floor(y0));
        return r.intersection(new Rectangle(0, 0, imageW, imageH));
    }
}
