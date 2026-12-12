package resstudio.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.Locale;

/**
 * Zoomable image view with two selection tools: a rectangle (move / resize with handles) and a straight
 * line with an adjustable averaging width (endpoints snap to pixel centres; Shift keeps 0°/45°/90°).
 * Modes draw their own results on top through an {@link Overlay}.
 */
public class ImageViewer extends JComponent {

    public static final int TOOL_RECT = 0, TOOL_LINE = 1;

    public interface Listener {
        void roiChanged(Rectangle roi, boolean finished);
        void lineChanged(Line2D.Double line, boolean finished);
        void cursorMoved(int x, int y); // -1,-1 when outside
        void zoomChanged(double scale);
        default void beginSelection() {}
        default void cancelSelection() {}
        default void selectionUpdated() {}
    }

    public interface Overlay { void paint(Graphics2D g, ImageViewer v); }

    private BufferedImage image;
    private int iw, ih;
    private boolean fitOnResize = true;
    private double scale = 1, ox = 0, oy = 0; // screen = (img - o) * scale
    private int tool = TOOL_RECT;
    private Rectangle roi;
    private Line2D.Double line;
    private int lineWidth = 1;
    private boolean lineArrow = true;   // arrowhead at the end of the line (direction of a profile)
    private Overlay overlay;
    private Listener listener;
    private Shape outline;   // where the image really is on a straightened canvas (null = the whole canvas)
    private String emptyTitle = "拖入图像或项目";
    private String emptyHint = "TIFF · DICOM · PNG · JPEG · BMP · FITS · RAW · .rsproj";

    // interaction
    private static final int NONE = -1, NEW = 0, MOVE = 1, PAN = 2, L_NEW = 3, L_P1 = 4, L_P2 = 5, L_MOVE = 6;
    private int mode = NONE, handle = -1;
    private Point pressScreen;
    private Point2D pressImg;
    private Rectangle pressRoi;
    private Line2D.Double pressLine;
    private double pressOx, pressOy;
    private boolean spaceDown, editing;
    boolean isEditing() { return editing; }

    public ImageViewer() {
        setFocusable(true);
        setOpaque(true);
        MouseAdapter ma = new MouseAdapter() {
            public void mousePressed(MouseEvent e) { press(e); }
            public void mouseDragged(MouseEvent e) { drag(e); }
            public void mouseReleased(MouseEvent e) { release(e); }
            public void mouseMoved(MouseEvent e) { moved(e); }
            public void mouseExited(MouseEvent e) { if (listener != null) listener.cursorMoved(-1, -1); }
            public void mouseWheelMoved(MouseWheelEvent e) { wheel(e); }
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && image != null && !overSelection(e.getPoint())) fit();
            }
        };
        addMouseListener(ma);
        addMouseMotionListener(ma);
        addMouseWheelListener(ma);
        addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) { key(e); }
            public void keyReleased(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_SPACE) { spaceDown = false; setCursor(Cursor.getDefaultCursor()); }
            }
        });
        addComponentListener(new ComponentAdapter() {
            public void componentResized(ComponentEvent e) {
                if (fitOnResize && mode == NONE && image != null) fit();
            }
        });
    }

    // ------------------------------------------------------------------ public API

    public void setListener(Listener l) { listener = l; }
    public void setOverlay(Overlay o) { overlay = o; repaint(); }

    public void setImage(BufferedImage img, boolean refit) {
        boolean sizeChanged = img == null || image == null || img.getWidth() != iw || img.getHeight() != ih;
        image = img;
        if (img != null) { iw = img.getWidth(); ih = img.getHeight(); }
        if (img == null) { roi = null; line = null; }
        if (refit || sizeChanged) fit();
        repaint();
    }

    /** outline of the actual image in canvas coordinates, drawn instead of the canvas border */
    public void setImageOutline(Shape s) { outline = s; repaint(); }

    public boolean hasImage() { return image != null; }
    public int imageWidth() { return iw; }
    public int imageHeight() { return ih; }

    public void setTool(int t) { tool = t; mode = NONE; editing = false; selectionUpdated(); repaint(); }
    public int getTool() { return tool; }

    public Rectangle getRoi() { return roi == null ? null : new Rectangle(roi); }
    /** Imported rectangles keep only the selected pixels. Dragging still translates the whole box. */
    static Rectangle clipRoi(Rectangle r, int width, int height) {
        if (r == null) return null;
        Rectangle visible = r.intersection(new Rectangle(0, 0, width, height));
        return visible.isEmpty() ? null : visible;
    }

    public void setRoi(Rectangle r) {
        roi = image == null ? null : clipRoi(r, iw, ih);
        selectionUpdated();
        repaint();
    }

    public Line2D.Double getLine() { return line == null ? null : new Line2D.Double(line.x1, line.y1, line.x2, line.y2); }
    public void setLine(Line2D l) { line = l == null ? null : new Line2D.Double(l.getX1(), l.getY1(), l.getX2(), l.getY2()); selectionUpdated(); repaint(); }
    public void setLineWidth(int w) { lineWidth = Math.max(1, w); repaint(); }
    public void setLineArrow(boolean b) { lineArrow = b; repaint(); }
    public int getLineWidth() { return lineWidth; }

    public double getScale() { return scale; }

    public void fit() {
        fitOnResize = true;
        if (image == null || getWidth() <= 0 || getHeight() <= 0) return;
        double s = Math.min((getWidth() - 40.0) / iw, (getHeight() - 40.0) / ih);
        s = Math.max(0.01, s);
        setScaleAround(s, iw / 2.0, ih / 2.0, getWidth() / 2.0, getHeight() / 2.0);
        fitOnResize = true;
    }

    public void actualSize() {
        if (image == null) return;
        Point2D c = toImage(getWidth() / 2.0, getHeight() / 2.0);
        setScaleAround(1, c.getX(), c.getY(), getWidth() / 2.0, getHeight() / 2.0);
    }

    private void selectionUpdated() { if (listener != null) listener.selectionUpdated(); }

    boolean hasSelection() { return image != null && (tool == TOOL_RECT ? roi != null : line != null); }

    void fitSelection() {
        if (!hasSelection() || getWidth() < 70 || getHeight() < 70) return;
        Rectangle2D bounds = tool == TOOL_RECT ? roi : line.getBounds2D();
        double padding = tool == TOOL_RECT ? 0 : lineWidth;
        double zoom = Math.min((getWidth() - 64.0) / Math.max(1, bounds.getWidth() + padding),
                (getHeight() - 64.0) / Math.max(1, bounds.getHeight() + padding));
        setScaleAround(zoom, bounds.getCenterX(), bounds.getCenterY(), getWidth() / 2.0, getHeight() / 2.0);
    }

    /** image → screen */
    public double sx(double ix) { return (ix - ox) * scale; }
    public double sy(double iy) { return (iy - oy) * scale; }
    public Point2D toImage(double sx, double sy) { return new Point2D.Double(sx / scale + ox, sy / scale + oy); }

    public void setEmptyText(String title, String hint) { emptyTitle = title; emptyHint = hint; repaint(); }

    // ------------------------------------------------------------------ geometry helpers

    private void setScaleAround(double s, double imgX, double imgY, double sxp, double syp) {
        fitOnResize = false;
        scale = Math.max(0.01, Math.min(64, s));
        ox = imgX - sxp / scale;
        oy = imgY - syp / scale;
        if (listener != null) listener.zoomChanged(scale);
        repaint();
    }

    private Rectangle2D roiScreen() {
        return new Rectangle2D.Double(sx(roi.x), sy(roi.y), roi.width * scale, roi.height * scale);
    }

    private Rectangle clamp(Rectangle r) {
        if (image == null) return r;
        Rectangle c = new Rectangle(r);
        if (c.width < 0) { c.x += c.width; c.width = -c.width; }
        if (c.height < 0) { c.y += c.height; c.height = -c.height; }
        c.width = Math.max(1, Math.min(c.width, iw));
        c.height = Math.max(1, Math.min(c.height, ih));
        c.x = Math.max(0, Math.min(c.x, iw - c.width));
        c.y = Math.max(0, Math.min(c.y, ih - c.height));
        return c;
    }

    /** snap to the nearest pixel centre inside the image */
    private static double snap(double v, int max) {
        double s = Math.floor(v) + 0.5;
        return Math.max(0.5, Math.min(max - 0.5, s));
    }

    private Point2D.Double snapPoint(Point2D p) { return new Point2D.Double(snap(p.getX(), iw), snap(p.getY(), ih)); }

    /** keeps the direction from `a` to `b` at a multiple of 45°, landing on pixel centres */
    private static Point2D.Double constrain(Point2D a, Point2D b) {
        double dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
        double q = Math.round(Math.atan2(dy, dx) / (Math.PI / 4)) * (Math.PI / 4);
        double len = Math.hypot(dx, dy);
        double ux = Math.cos(q), uy = Math.sin(q);
        if (Math.abs(ux) > 0.1 && Math.abs(uy) > 0.1) {
            double d = Math.round(len / Math.sqrt(2));
            return new Point2D.Double(a.getX() + Math.signum(ux) * d, a.getY() + Math.signum(uy) * d);
        }
        return new Point2D.Double(a.getX() + Math.round(ux * len), a.getY() + Math.round(uy * len));
    }

    private Point2D[] handles() {
        Rectangle2D s = roiScreen();
        double x0 = s.getX(), y0 = s.getY(), x1 = s.getMaxX(), y1 = s.getMaxY(), cx = s.getCenterX(), cy = s.getCenterY();
        return new Point2D[]{new Point2D.Double(x0, y0), new Point2D.Double(cx, y0), new Point2D.Double(x1, y0), new Point2D.Double(x1, cy),
                new Point2D.Double(x1, y1), new Point2D.Double(cx, y1), new Point2D.Double(x0, y1), new Point2D.Double(x0, cy)};
    }

    private int hitHandle(Point p) {
        if (roi == null) return -1;
        Point2D[] h = handles();
        for (int i = 0; i < h.length; i++) if (h[i].distance(p) <= 7) return i;
        return -1;
    }

    private Point2D lineP1s() { return new Point2D.Double(sx(line.x1), sy(line.y1)); }
    private Point2D lineP2s() { return new Point2D.Double(sx(line.x2), sy(line.y2)); }

    private boolean nearLine(Point p) {
        if (line == null) return false;
        double d = new Line2D.Double(lineP1s(), lineP2s()).ptSegDist(p);
        return d <= Math.max(6, lineWidth * scale / 2 + 2);
    }

    private boolean overSelection(Point p) {
        if (tool == TOOL_RECT) return roi != null && roiScreen().contains(p);
        return nearLine(p) || (line != null && (lineP1s().distance(p) <= 9 || lineP2s().distance(p) <= 9));
    }

    private static final int[] HANDLE_CURSORS = {Cursor.NW_RESIZE_CURSOR, Cursor.N_RESIZE_CURSOR, Cursor.NE_RESIZE_CURSOR, Cursor.E_RESIZE_CURSOR,
            Cursor.SE_RESIZE_CURSOR, Cursor.S_RESIZE_CURSOR, Cursor.SW_RESIZE_CURSOR, Cursor.W_RESIZE_CURSOR};

    // ------------------------------------------------------------------ mouse & keys

    private void moved(MouseEvent e) {
        if (image == null) return;
        Point2D ip = toImage(e.getX(), e.getY());
        int x = (int) Math.floor(ip.getX()), y = (int) Math.floor(ip.getY());
        boolean in = x >= 0 && y >= 0 && x < iw && y < ih;
        if (listener != null) listener.cursorMoved(in ? x : -1, in ? y : -1);
        if (spaceDown) return;
        if (tool == TOOL_RECT) {
            int h = hitHandle(e.getPoint());
            if (h >= 0) setCursor(Cursor.getPredefinedCursor(HANDLE_CURSORS[h]));
            else if (roi != null && roiScreen().contains(e.getPoint())) setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            else setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        } else {
            if (line != null && (lineP1s().distance(e.getPoint()) <= 9 || lineP2s().distance(e.getPoint()) <= 9)) setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            else if (nearLine(e.getPoint())) setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            else setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        }
    }

    private void press(MouseEvent e) {
        requestFocusInWindow();
        if (image == null || mode != NONE) return;
        pressScreen = e.getPoint();
        pressImg = toImage(e.getX(), e.getY());
        pressOx = ox; pressOy = oy;
        pressRoi = roi == null ? null : new Rectangle(roi);
        pressLine = getLine();
        if (SwingUtilities.isMiddleMouseButton(e) || SwingUtilities.isRightMouseButton(e) || spaceDown) { mode = PAN; return; }
        if (tool == TOOL_RECT) {
            handle = hitHandle(e.getPoint());
            if (handle >= 0) mode = MOVE;
            else if (roi != null && roiScreen().contains(e.getPoint())) { mode = MOVE; handle = 8; }
            else mode = NEW;
        } else {
            if (line != null && lineP1s().distance(e.getPoint()) <= 9) mode = L_P1;
            else if (line != null && lineP2s().distance(e.getPoint()) <= 9) mode = L_P2;
            else if (nearLine(e.getPoint())) mode = L_MOVE;
            else mode = L_NEW;
        }
    }

    private void drag(MouseEvent e) {
        if (image == null || mode == NONE) return;
        if (mode == PAN) {
            fitOnResize = false;
            ox = pressOx - (e.getX() - pressScreen.x) / scale;
            oy = pressOy - (e.getY() - pressScreen.y) / scale;
            repaint();
            return;
        }
        if (!editing) {
            editing = true;
            if (listener != null) listener.beginSelection();
        }
        Point2D ip = toImage(e.getX(), e.getY());
        if (mode == L_NEW || mode == L_P1 || mode == L_P2 || mode == L_MOVE) {
            dragLine(ip, e.isShiftDown());
            if (listener != null && line != null) listener.lineChanged(getLine(), false);
            repaint();
            return;
        }
        double ix = Math.max(0, Math.min(iw, ip.getX())), iy = Math.max(0, Math.min(ih, ip.getY()));
        if (mode == NEW) {
            double px = Math.max(0, Math.min(iw, pressImg.getX())), py = Math.max(0, Math.min(ih, pressImg.getY()));
            int x0 = (int) Math.round(Math.min(px, ix)), y0 = (int) Math.round(Math.min(py, iy));
            int x1 = (int) Math.round(Math.max(px, ix)), y1 = (int) Math.round(Math.max(py, iy));
            roi = x1 > x0 && y1 > y0 ? new Rectangle(x0, y0, x1 - x0, y1 - y0) : null;
        } else if (mode == MOVE && pressRoi != null) {
            int dx = (int) Math.round(ip.getX() - pressImg.getX()), dy = (int) Math.round(ip.getY() - pressImg.getY());
            Rectangle r = new Rectangle(pressRoi);
            if (handle == 8) r.translate(dx, dy);
            else {
                int x0 = r.x, y0 = r.y, x1 = r.x + r.width, y1 = r.y + r.height;
                if (handle == 0 || handle == 6 || handle == 7) x0 += dx;
                if (handle == 2 || handle == 3 || handle == 4) x1 += dx;
                if (handle == 0 || handle == 1 || handle == 2) y0 += dy;
                if (handle == 4 || handle == 5 || handle == 6) y1 += dy;
                r = new Rectangle(Math.min(x0, x1), Math.min(y0, y1), Math.max(1, Math.abs(x1 - x0)), Math.max(1, Math.abs(y1 - y0)));
            }
            roi = clamp(r);
        }
        if (listener != null) listener.roiChanged(getRoi(), false);
        repaint();
    }

    private void dragLine(Point2D ip, boolean shift) {
        if (mode == L_NEW) {
            Point2D.Double a = snapPoint(pressImg), b = snapPoint(ip);
            if (shift) b = clampPoint(constrain(a, b));
            line = new Line2D.Double(a.x, a.y, b.x, b.y);
        } else if (mode == L_P1 || mode == L_P2) {
            Point2D.Double fixed = mode == L_P1 ? new Point2D.Double(pressLine.x2, pressLine.y2) : new Point2D.Double(pressLine.x1, pressLine.y1);
            Point2D.Double moving = snapPoint(ip);
            if (shift) moving = clampPoint(constrain(fixed, moving));
            line = mode == L_P1 ? new Line2D.Double(moving.x, moving.y, fixed.x, fixed.y) : new Line2D.Double(fixed.x, fixed.y, moving.x, moving.y);
        } else if (mode == L_MOVE && pressLine != null) {
            double dx = Math.round(ip.getX() - pressImg.getX()), dy = Math.round(ip.getY() - pressImg.getY());
            double minX = Math.min(pressLine.x1, pressLine.x2), maxX = Math.max(pressLine.x1, pressLine.x2);
            double minY = Math.min(pressLine.y1, pressLine.y2), maxY = Math.max(pressLine.y1, pressLine.y2);
            dx = Math.max(0.5 - minX, Math.min(iw - 0.5 - maxX, dx));
            dy = Math.max(0.5 - minY, Math.min(ih - 0.5 - maxY, dy));
            line = new Line2D.Double(pressLine.x1 + dx, pressLine.y1 + dy, pressLine.x2 + dx, pressLine.y2 + dy);
        }
    }

    private Point2D.Double clampPoint(Point2D p) {
        return new Point2D.Double(Math.max(0.5, Math.min(iw - 0.5, p.getX())), Math.max(0.5, Math.min(ih - 0.5, p.getY())));
    }

    void cancelGesture() {
        mode = NONE;
        if (!editing) return;
        editing = false;
        roi = pressRoi;
        line = pressLine;
        if (listener != null) listener.cancelSelection();
        repaint();
    }

    private void release(MouseEvent e) {
        if (mode == NONE) return;
        if (!editing) { mode = NONE; return; } // a click or a pan keeps the current selection
        boolean rectangle = mode == MOVE || mode == NEW;
        boolean revert = rectangle
                ? roi == null || roi.width < 3 || roi.height < 3 || roi.equals(pressRoi)
                : line == null || line.getP1().distance(line.getP2()) < 3
                    || pressLine != null && line.getP1().equals(pressLine.getP1()) && line.getP2().equals(pressLine.getP2());
        if (revert) { cancelGesture(); return; }
        editing = false;
        mode = NONE;
        if (listener != null) {
            if (rectangle) listener.roiChanged(getRoi(), true);
            else listener.lineChanged(getLine(), true);
        }
        repaint();
    }

    private void key(KeyEvent e) {
        if (mode != NONE) {
            if (e.getKeyCode() == KeyEvent.VK_ESCAPE) { cancelGesture(); e.consume(); }
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F && e.getModifiersEx() == 0) { fitSelection(); e.consume(); return; }
        if (e.getKeyCode() == KeyEvent.VK_SPACE) { spaceDown = true; setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)); return; }
        int step = e.isShiftDown() ? 10 : 1;
        int dx = 0, dy = 0;
        switch (e.getKeyCode()) {
            case KeyEvent.VK_LEFT: dx = -step; break;
            case KeyEvent.VK_RIGHT: dx = step; break;
            case KeyEvent.VK_UP: dy = -step; break;
            case KeyEvent.VK_DOWN: dy = step; break;
            case KeyEvent.VK_ESCAPE:
                if (!hasSelection()) return;
                if (listener != null) listener.beginSelection();
                e.consume();
                if (tool == TOOL_RECT) { roi = null; if (listener != null) listener.roiChanged(null, true); }
                else { line = null; if (listener != null) listener.lineChanged(null, true); }
                repaint();
                return;
            default: return;
        }
        if (tool == TOOL_RECT && roi != null) {
            Rectangle r = new Rectangle(roi);
            if (e.isAltDown()) { r.width += dx; r.height += dy; } else r.translate(dx, dy);
            r.width = Math.max(3, r.width);
            r.height = Math.max(3, r.height);
            Rectangle next = clamp(r);
            if (next.equals(roi)) return;
            if (listener != null) listener.beginSelection();
            roi = next;
            if (listener != null) listener.roiChanged(getRoi(), true);
        } else if (tool == TOOL_LINE && line != null) {
            double minX = Math.min(line.x1, line.x2), maxX = Math.max(line.x1, line.x2);
            double minY = Math.min(line.y1, line.y2), maxY = Math.max(line.y1, line.y2);
            double ddx = Math.max(0.5 - minX, Math.min(iw - 0.5 - maxX, dx));
            double ddy = Math.max(0.5 - minY, Math.min(ih - 0.5 - maxY, dy));
            if (ddx == 0 && ddy == 0) return;
            if (listener != null) listener.beginSelection();
            line = new Line2D.Double(line.x1 + ddx, line.y1 + ddy, line.x2 + ddx, line.y2 + ddy);
            if (listener != null) listener.lineChanged(getLine(), true);
        }
        repaint();
        e.consume();
    }

    private void wheel(MouseWheelEvent e) {
        if (image == null || mode != NONE) return;
        double f = Math.pow(1.18, -e.getPreciseWheelRotation());
        Point2D ip = toImage(e.getX(), e.getY());
        setScaleAround(scale * f, ip.getX(), ip.getY(), e.getX(), e.getY());
    }

    // ------------------------------------------------------------------ painting

    @Override protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        Theme.hq(g);
        g.setColor(Theme.viewerBg());
        g.fillRect(0, 0, getWidth(), getHeight());
        if (image == null) { paintEmpty(g); g.dispose(); return; }

        AffineTransform at = new AffineTransform();
        at.scale(scale, scale);
        at.translate(-ox, -oy);
        Object interp = scale >= 1.5 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interp);
        g.drawImage(image, at, null);
        g.setColor(new Color(255, 255, 255, 30));
        if (outline != null) g.draw(screenOutline());
        else g.draw(new Rectangle2D.Double(sx(0) - 0.5, sy(0) - 0.5, iw * scale + 1, ih * scale + 1));

        if (tool == TOOL_RECT && roi != null) paintRoi(g);
        if (tool == TOOL_LINE && line != null) paintLine(g);
        if (overlay != null) {
            Graphics2D o = (Graphics2D) g.create();
            overlay.paint(o, this);
            o.dispose();
        }
        if (tool == TOOL_RECT && roi != null) paintHandles(g);
        if (tool == TOOL_LINE && line != null) paintLineHandles(g);
        g.dispose();
    }

    private static final Color ACC = new Color(0x4F8CFF);

    /** the real image area on screen (a turned rectangle on a straightened canvas) */
    private Shape screenOutline() {
        if (outline == null) return new Rectangle2D.Double(sx(0), sy(0), iw * scale, ih * scale);
        AffineTransform os = new AffineTransform();
        os.scale(scale, scale);
        os.translate(-ox, -oy);
        return os.createTransformedShape(outline);
    }

    private void paintRoi(Graphics2D g) {
        Rectangle2D s = roiScreen();
        Area outside = new Area(screenOutline());
        outside.subtract(new Area(s));
        g.setColor(new Color(0, 0, 0, 95));
        g.fill(outside);
        g.setStroke(new BasicStroke(1.6f));
        g.setColor(ACC);
        g.draw(s);
    }

    private void paintHandles(Graphics2D g) {
        Rectangle2D s = roiScreen();
        g.setStroke(new BasicStroke(1.3f));
        for (Point2D p : handles()) {
            Rectangle2D h = new Rectangle2D.Double(p.getX() - 3.5, p.getY() - 3.5, 7, 7);
            g.setColor(Color.WHITE); g.fill(h);
            g.setColor(ACC); g.draw(h);
        }
        label(g, roi.width + " × " + roi.height + " px", s.getX(), s.getY(), s.getMaxY());
    }

    private void paintLine(Graphics2D g) {
        Point2D a = lineP1s(), b = lineP2s();
        double len = a.distance(b);
        if (lineWidth > 1 && len > 0) {
            double hw = lineWidth * scale / 2;
            double ux = (b.getX() - a.getX()) / len, uy = (b.getY() - a.getY()) / len;
            Path2D band = new Path2D.Double();
            band.moveTo(a.getX() - uy * hw, a.getY() + ux * hw);
            band.lineTo(b.getX() - uy * hw, b.getY() + ux * hw);
            band.lineTo(b.getX() + uy * hw, b.getY() - ux * hw);
            band.lineTo(a.getX() + uy * hw, a.getY() - ux * hw);
            band.closePath();
            g.setColor(new Color(79, 140, 255, 40));
            g.fill(band);
            g.setColor(new Color(79, 140, 255, 150));
            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1, new float[]{5, 4}, 0));
            g.draw(band);
        }
        Line2D l = new Line2D.Double(a, b);
        g.setStroke(new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0, 0, 0, 110));
        g.draw(l);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ACC);
        g.draw(l);
        // arrowhead: the profile runs from the start point to the end point
        if (lineArrow && len > 12) {
            double ux = (b.getX() - a.getX()) / len, uy = (b.getY() - a.getY()) / len;
            Path2D ah = new Path2D.Double();
            ah.moveTo(b.getX() + ux * 2, b.getY() + uy * 2);
            ah.lineTo(b.getX() - ux * 11 - uy * 5.5, b.getY() - uy * 11 + ux * 5.5);
            ah.lineTo(b.getX() - ux * 11 + uy * 5.5, b.getY() - uy * 11 - ux * 5.5);
            ah.closePath();
            g.setColor(ACC);
            g.fill(ah);
        }
    }

    private void paintLineHandles(Graphics2D g) {
        Point2D a = lineP1s(), b = lineP2s();
        g.setStroke(new BasicStroke(1.4f));
        Ellipse2D h = new Ellipse2D.Double(a.getX() - 4.5, a.getY() - 4.5, 9, 9);
        g.setColor(Color.WHITE); g.fill(h);
        g.setColor(ACC); g.draw(h);
        double L = line.getP1().distance(line.getP2());
        double ang = Math.toDegrees(Math.atan2(-(line.y2 - line.y1), line.x2 - line.x1));
        if (Math.abs(ang) < 0.05) ang = 0;
        String s = String.format(Locale.US, "%.0f px · %.1f°%s", L, ang, lineWidth > 1 ? " · 线宽 " + lineWidth : "");
        double top = Math.min(a.getY(), b.getY()), bottom = Math.max(a.getY(), b.getY());
        // below the line: the modes put their own labels above it
        labelBelow(g, s, Math.min(a.getX(), b.getX()), top - lineWidth * scale / 2, bottom + lineWidth * scale / 2);
    }

    private void labelBelow(Graphics2D g, String s, double x, double top, double bottom) {
        g.setFont(Theme.font(Font.PLAIN, 11.5f));
        FontMetrics fm = g.getFontMetrics();
        int th = fm.getHeight() + 2;
        double ly = bottom + 8;
        if (ly + th > getHeight() - 4) { label(g, s, x, top, bottom); return; }
        x = Math.max(4, Math.min(x, getWidth() - fm.stringWidth(s) - 16));
        RoundRectangle2D box = new RoundRectangle2D.Double(x, ly, fm.stringWidth(s) + 12, th, 8, 8);
        g.setColor(new Color(20, 22, 26, 210)); g.fill(box);
        g.setColor(Color.WHITE);
        g.drawString(s, (float) x + 6, (float) (ly + fm.getAscent() + 1));
    }

    private void label(Graphics2D g, String s, double x, double top, double bottom) {
        g.setFont(Theme.font(Font.PLAIN, 11.5f));
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(s) + 12, th = fm.getHeight() + 2;
        double ly = top - th - 6;
        if (ly < 4) ly = bottom + 6;
        x = Math.max(4, Math.min(x, getWidth()-tw-4));
        ly = Math.max(4, Math.min(ly, getHeight()-th-4));
        RoundRectangle2D box = new RoundRectangle2D.Double(x, ly, tw, th, 8, 8);
        g.setColor(new Color(20, 22, 26, 210)); g.fill(box);
        g.setColor(Color.WHITE);
        g.drawString(s, (float) x + 6, (float) (ly + fm.getAscent() + 1));
    }

    private void paintEmpty(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        int bw = Math.min(460, w - 60), bh = Math.min(220, h - 60);
        if (bw < 100 || bh < 80) return;
        RoundRectangle2D box = new RoundRectangle2D.Double((w - bw) / 2.0, (h - bh) / 2.0, bw, bh, 18, 18);
        g.setColor(new Color(255, 255, 255, 10)); g.fill(box);
        g.setColor(new Color(255, 255, 255, 60));
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1, new float[]{7, 6}, 0));
        g.draw(box);
        Icons.get("image", 40, new Color(255, 255, 255, 150)).paintIcon(null, g, w / 2 - 20, (int) box.getY() + 40);
        g.setColor(new Color(255, 255, 255, 220));
        g.setFont(Theme.font(Font.BOLD, 15f));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(emptyTitle, (w - fm.stringWidth(emptyTitle)) / 2f, (float) box.getY() + 118);
        g.setColor(new Color(255, 255, 255, 130));
        g.setFont(Theme.font(Font.PLAIN, 12f));
        fm = g.getFontMetrics();
        g.drawString(emptyHint, (w - fm.stringWidth(emptyHint)) / 2f, (float) box.getY() + 146);
    }
}
