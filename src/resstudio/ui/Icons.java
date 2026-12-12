package resstudio.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/** Small line icons painted with Java2D so they stay sharp at any scale and follow the theme. */
public final class Icons {
    private Icons() {}

    public static Icon get(final String name) { return get(name, 16, null); }

    public static Icon get(final String name, final int size, final Color fixed) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                Theme.hq(g);
                g.translate(x, y);
                g.scale(size / 16.0, size / 16.0);
                Color col = fixed != null ? fixed : (c != null ? c.getForeground() : Theme.text());
                if (c != null && !c.isEnabled()) col = Theme.alpha(col, 110);
                g.setColor(col);
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                draw(name, g, col);
                g.dispose();
            }
        };
    }

    private static void draw(String n, Graphics2D g, Color col) {
        if ("undo".equals(n) || "redo".equals(n)) {
            if ("redo".equals(n)) { g.translate(16, 0); g.scale(-1, 1); }
            g.draw(new Line2D.Double(5, 2.5, 1.5, 6));
            g.draw(new Line2D.Double(1.5, 6, 5, 9.5));
            g.draw(new Line2D.Double(1.5, 6, 10, 6));
            g.draw(new Arc2D.Double(6, 6, 7, 7, -90, 180, Arc2D.OPEN));
            g.draw(new Line2D.Double(6.5, 13, 9.5, 13));
        } else if ("zoom".equals(n)) {
            g.draw(new Ellipse2D.Double(1.5, 1.5, 9.5, 9.5));
            g.draw(new Line2D.Double(10, 10, 14, 14));
            g.draw(new Line2D.Double(4.3, 6.3, 8.3, 6.3));
            g.draw(new Line2D.Double(6.3, 4.3, 6.3, 8.3));
        } else if ("next".equals(n)) {
            g.draw(new Line2D.Double(5.5, 3, 10.5, 8));
            g.draw(new Line2D.Double(10.5, 8, 5.5, 13));
        } else if ("batch".equals(n)) {
            g.draw(new RoundRectangle2D.Double(4, 1.5, 10.5, 10.5, 2, 2));
            g.draw(new Line2D.Double(1.5, 4.5, 1.5, 14.5));
            g.draw(new Line2D.Double(1.5, 14.5, 11.5, 14.5));
            g.draw(new Line2D.Double(7, 5, 11.5, 5));
            g.draw(new Line2D.Double(7, 8.5, 11.5, 8.5));
        } else if ("curves".equals(n)) {
            g.draw(new CubicCurve2D.Double(1.5, 3, 8, 3, 9, 10, 14.5, 10));
            g.draw(new CubicCurve2D.Double(1.5, 3, 5, 5, 5, 13, 14.5, 13));
        } else if ("open".equals(n)) {
            Path2D p = new Path2D.Double();
            p.moveTo(1.5, 4); p.lineTo(1.5, 13); p.lineTo(13, 13); p.lineTo(14.5, 7); p.lineTo(4, 7); p.lineTo(2.2, 13);
            g.draw(p);
            Path2D q = new Path2D.Double();
            q.moveTo(1.5, 4); q.lineTo(1.5, 2.8); q.lineTo(5.5, 2.8); q.lineTo(7, 4.3); q.lineTo(12, 4.3); q.lineTo(12, 7);
            g.draw(q);
        } else if ("imagej".equals(n)) {
            g.draw(new RoundRectangle2D.Double(1.5, 2.5, 13, 11, 3, 3));
            g.fill(new Ellipse2D.Double(4, 5, 3, 3));
            Path2D p = new Path2D.Double();
            p.moveTo(2, 12); p.lineTo(6, 8.5); p.lineTo(8.5, 10.5); p.lineTo(11, 7.5); p.lineTo(14, 11);
            g.draw(p);
        } else if ("tag".equals(n)) {
            Path2D p = new Path2D.Double();
            p.moveTo(2, 2); p.lineTo(8, 2); p.lineTo(14.5, 8.5); p.lineTo(8.5, 14.5); p.lineTo(2, 8);
            p.closePath(); g.draw(p); g.fill(new Ellipse2D.Double(4.2, 4.2, 2.2, 2.2));
        } else if ("plus".equals(n)) {
            g.draw(new Line2D.Double(8, 3, 8, 13)); g.draw(new Line2D.Double(3, 8, 13, 8));
        } else if ("export".equals(n)) {
            g.draw(new Line2D.Double(8, 2, 8, 10));
            Path2D p = new Path2D.Double(); p.moveTo(4.5, 6.5); p.lineTo(8, 10); p.lineTo(11.5, 6.5); g.draw(p);
            Path2D q = new Path2D.Double(); q.moveTo(2, 10.5); q.lineTo(2, 14); q.lineTo(14, 14); q.lineTo(14, 10.5); g.draw(q);
        } else if ("sun".equals(n)) {
            g.draw(new Ellipse2D.Double(5, 5, 6, 6));
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                g.draw(new Line2D.Double(8 + 4.8 * Math.cos(a), 8 + 4.8 * Math.sin(a), 8 + 6.6 * Math.cos(a), 8 + 6.6 * Math.sin(a)));
            }
        } else if ("moon".equals(n)) {
            Area a = new Area(new Ellipse2D.Double(2, 2, 12, 12));
            a.subtract(new Area(new Ellipse2D.Double(5.5, -0.5, 11, 11)));
            g.draw(a);
        } else if ("fit".equals(n)) {
            Path2D p = new Path2D.Double();
            p.moveTo(2, 6); p.lineTo(2, 2); p.lineTo(6, 2);
            p.moveTo(10, 2); p.lineTo(14, 2); p.lineTo(14, 6);
            p.moveTo(14, 10); p.lineTo(14, 14); p.lineTo(10, 14);
            p.moveTo(6, 14); p.lineTo(2, 14); p.lineTo(2, 10);
            g.draw(p);
        } else if ("one".equals(n)) {
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 8));
            FontMetrics fm = g.getFontMetrics();
            String s = "1:1";
            g.drawString(s, 8 - fm.stringWidth(s) / 2f, 11f);
            g.draw(new RoundRectangle2D.Double(1, 2.5, 14, 11, 3, 3));
        } else if ("contrast".equals(n)) {
            g.draw(new Ellipse2D.Double(2, 2, 12, 12));
            g.fill(new Arc2D.Double(2, 2, 12, 12, 90, 180, Arc2D.CHORD));
        } else if ("roicontrast".equals(n)) {
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1, new float[]{2, 2}, 0));
            g.draw(new Rectangle2D.Double(1.5, 1.5, 13, 13));
            g.setStroke(new BasicStroke(1.5f));
            g.draw(new Ellipse2D.Double(4.5, 4.5, 7, 7));
            g.fill(new Arc2D.Double(4.5, 4.5, 7, 7, 90, 180, Arc2D.CHORD));
        } else if ("help".equals(n)) {
            g.draw(new Ellipse2D.Double(1.5, 1.5, 13, 13));
            Path2D p = new Path2D.Double();
            p.moveTo(6, 6.3); p.curveTo(6, 3.8, 10.2, 3.8, 10.2, 6.3); p.curveTo(10.2, 8, 8, 8, 8, 9.8);
            g.draw(p);
            g.fill(new Ellipse2D.Double(7.2, 11.2, 1.6, 1.6));
        } else if ("close".equals(n)) {
            g.draw(new Line2D.Double(4, 4, 12, 12)); g.draw(new Line2D.Double(12, 4, 4, 12));
        } else if ("warn".equals(n)) {
            // a warning triangle with an exclamation mark
            Path2D t = new Path2D.Double(); t.moveTo(8, 1.8); t.lineTo(14.6, 13.6); t.lineTo(1.4, 13.6); t.closePath();
            g.draw(t);
            g.draw(new Line2D.Double(8, 6, 8, 9.4));
            g.fill(new Ellipse2D.Double(7.25, 10.8, 1.5, 1.5));
        } else if ("project".equals(n)) {
            // a folder with a document sheet in it: the saved analysis
            Path2D p = new Path2D.Double();
            p.moveTo(1.5, 4); p.lineTo(1.5, 13.5); p.lineTo(14.5, 13.5); p.lineTo(14.5, 5.3); p.lineTo(7.4, 5.3); p.lineTo(6, 3.6); p.lineTo(1.5, 3.6); p.closePath();
            g.draw(p);
            g.draw(new Line2D.Double(5, 8.6, 11, 8.6));
            g.draw(new Line2D.Double(5, 11, 9, 11));
        } else if ("chevron".equals(n)) {
            Path2D p = new Path2D.Double(); p.moveTo(4, 6); p.lineTo(8, 10); p.lineTo(12, 6); g.draw(p);
        } else if ("image".equals(n)) {
            g.draw(new RoundRectangle2D.Double(1.5, 2.5, 13, 11, 3, 3));
            Path2D p = new Path2D.Double(); p.moveTo(2, 12); p.lineTo(6, 8); p.lineTo(9, 11); p.lineTo(11, 9); p.lineTo(14, 12); g.draw(p);
            g.fill(new Ellipse2D.Double(9.5, 4.5, 2.6, 2.6));
        } else if ("copy".equals(n)) {
            g.draw(new RoundRectangle2D.Double(5, 5, 9, 9, 3, 3));
            Path2D p = new Path2D.Double(); p.moveTo(11, 3.5); p.lineTo(11, 2); p.lineTo(2, 2); p.lineTo(2, 11); p.lineTo(3.5, 11); g.draw(p);
        } else if ("line".equals(n)) {
            g.draw(new Line2D.Double(2.5, 13.5, 13.5, 2.5));
            g.fill(new Ellipse2D.Double(1, 12, 3, 3));
            g.fill(new Ellipse2D.Double(12, 1, 3, 3));
        } else if ("rect".equals(n)) {
            g.draw(new RoundRectangle2D.Double(2, 3.5, 12, 9, 2, 2));
        } else if ("bars".equals(n)) {
            double[] xs = {2, 5.2, 8, 10.4, 12.4, 14};
            double[] ws = {2.2, 2.0, 1.7, 1.4, 1.1, 0.9};
            for (int i = 0; i < xs.length; i++) g.fill(new Rectangle2D.Double(xs[i] - ws[i] / 2, 3, ws[i], 10));
        } else if ("rotate".equals(n)) {
            // a frame turned a little, with an arrow turning it back
            Path2D f = new Path2D.Double();
            f.moveTo(5.2, 3.6); f.lineTo(12.6, 5.1); f.lineTo(11.2, 12.4); f.lineTo(3.8, 10.9); f.closePath();
            g.draw(f);
            g.draw(new Arc2D.Double(0.8, 0.8, 14.4, 14.4, 150, 70, Arc2D.OPEN));
            Path2D ah = new Path2D.Double();
            ah.moveTo(0.6, 8.6); ah.lineTo(1.4, 11.4); ah.lineTo(4.0, 10.0);
            g.draw(ah);
        } else if ("edge".equals(n)) {
            g.fill(new Rectangle2D.Double(2, 2, 6, 12));
            g.draw(new Rectangle2D.Double(2, 2, 12, 12));
        } else if ("check".equals(n)) {
            Path2D p = new Path2D.Double(); p.moveTo(3, 8.5); p.lineTo(6.6, 12); p.lineTo(13, 4.5); g.draw(p);
        } else if ("pin".equals(n)) {
            // a reference mark: a flag on a pole
            g.draw(new Line2D.Double(4, 2.5, 4, 14));
            Path2D f = new Path2D.Double(); f.moveTo(4, 2.8); f.lineTo(12.5, 5.3); f.lineTo(4, 7.8); f.closePath();
            g.fill(f);
        } else if ("ruler".equals(n)) {
            // a ruler lying diagonally, ticks of alternating length along one side
            AffineTransform t = g.getTransform();
            g.rotate(-Math.PI / 4, 8, 8);
            g.draw(new RoundRectangle2D.Double(0.6, 5.3, 14.8, 5.4, 1.8, 1.8));
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i < 5; i++) {
                double x = 3.2 + i * 2.4;
                g.draw(new Line2D.Double(x, 5.6, x, i % 2 == 0 ? 8.4 : 7.1));
            }
            g.setTransform(t);
        }
    }

    /** the application icon: a line-pair pattern getting finer from left to right, with a falling response curve */
    public static Image appIcon(int s) {
        BufferedImage im = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = im.createGraphics();
        Theme.hq(g);
        g.setPaint(new GradientPaint(0, 0, new Color(0x4F7BFF), s, s, new Color(0x2B3FD1)));
        g.fill(new RoundRectangle2D.Double(0, 0, s, s, s * 0.45, s * 0.45));
        g.setColor(new Color(255, 255, 255, 235));
        double x = s * 0.17, top = s * 0.20, h = s * 0.42;
        double[] w = {0.085, 0.07, 0.056, 0.045, 0.036, 0.029};
        for (double ww : w) {
            double bw = Math.max(1, ww * s);
            g.fill(new Rectangle2D.Double(x, top, bw, h));
            x += 2 * bw;
        }
        Path2D p = new Path2D.Double();
        for (int i = 0; i <= 40; i++) {
            double t = i / 40.0;
            double px = s * (0.17 + 0.66 * t), py = s * (0.70 + 0.14 * (1 - Math.exp(-3.2 * t * t)));
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        g.setColor(new Color(0xFFD25A));
        g.setStroke(new BasicStroke(Math.max(1.2f, s / 13f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
        g.dispose();
        return im;
    }

    public static java.util.List<Image> appIcons() {
        java.util.List<Image> l = new java.util.ArrayList<Image>();
        for (int s : new int[]{16, 20, 24, 32, 48, 64, 128, 256}) l.add(appIcon(s));
        return l;
    }
}
