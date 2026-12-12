package resstudio.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/** Small reusable building blocks: cards, metric tiles, section titles, buttons. */
public final class Widgets {
    private Widgets() {}

    /** Preserve the controls when the chart is narrow on a scaled display. */
    static final class ChartTools extends JPanel {
        ChartTools(){super(null);setOpaque(false);}
        private boolean stack(Dimension a,Dimension b){return getWidth()>0 && getWidth()<a.width+b.width+6;}
        public Dimension getPreferredSize(){
            if(getComponentCount()<2)return new Dimension(0,30);
            Dimension a=getComponent(0).getPreferredSize(),b=getComponent(1).getPreferredSize();
            return new Dimension(a.width+b.width+6,stack(a,b)?a.height+b.height+4:Math.max(a.height,b.height));
        }
        public Dimension getMinimumSize(){return new Dimension(280,32);}
        public void doLayout(){
            if(getComponentCount()<2)return;
            Dimension a=getComponent(0).getPreferredSize(),b=getComponent(1).getPreferredSize();
            boolean two=stack(a,b);
            getComponent(0).setBounds(0,0,a.width,a.height);
            getComponent(1).setBounds(Math.max(0,getWidth()-b.width),two?a.height+4:0,b.width,b.height);
            if(getHeight()!=getPreferredSize().height)SwingUtilities.invokeLater(()->{if(getParent()!=null)getParent().revalidate();});
        }
    }

    /** Size the sidebar to the visible data, without reserving a full chart of empty result tiles. */
    static final class ResultBody extends JPanel {
        ResultBody(CardLayout layout) { super(layout); setOpaque(false); }
        @Override public Dimension getPreferredSize() {
            for (Component c : getComponents()) if (c.isVisible()) return c.getPreferredSize();
            return super.getPreferredSize();
        }
        @Override public Dimension getMinimumSize() {
            for (Component c : getComponents()) if (c.isVisible()) return c.getMinimumSize();
            return super.getMinimumSize();
        }
    }

    /** white rounded panel with a hairline border */
    public static class Card extends JPanel {
        public Card(LayoutManager lm) {
            super(lm);
            setOpaque(false);
            setBorder(new EmptyBorder(14, 16, 14, 16));
        }
        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.hq(g);
            RoundRectangle2D r = new RoundRectangle2D.Double(0.5, 0.5, getWidth() - 1, getHeight() - 1, 14, 14);
            g.setColor(Theme.card()); g.fill(r);
            g.setColor(Theme.cardBorder()); g.draw(r);
            g.dispose();
        }
    }

    /** big number with a caption */
    public static class MetricTile extends JComponent {
        private String caption, value = "—", unit = "", sub = "";
        private boolean highlight;
        public MetricTile(String caption, boolean highlight) {
            this.caption = caption; this.highlight = highlight;
            setPreferredSize(new Dimension(150, 76));
            setMinimumSize(new Dimension(110, 76));
        }
        public void set(String value, String unit, String sub) {
            this.value = value; this.unit = unit == null ? "" : unit; this.sub = sub == null ? "" : sub;
            repaint();
        }
        public void setCaption(String c) { caption = c; repaint(); }
        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.hq(g);
            RoundRectangle2D r = new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 12, 12);
            g.setColor(highlight ? Theme.alpha(Theme.accent(), Theme.dark ? 45 : 22) : Theme.tileBg());
            g.fill(r);
            g.setFont(Theme.font(Font.PLAIN, 12f));
            g.setColor(Theme.muted());
            g.drawString(caption, 12, 21);
            g.setFont(Theme.font(Font.BOLD, 21f));
            FontMetrics fm = g.getFontMetrics();
            g.setColor(highlight ? Theme.accent() : Theme.text());
            g.drawString(value, 12, 49);
            int vx = 12 + fm.stringWidth(value) + 4;
            g.setFont(Theme.font(Font.PLAIN, 11.5f));
            g.setColor(Theme.muted());
            g.drawString(unit, vx, 49);
            g.setFont(Theme.font(Font.PLAIN, 11f));
            g.drawString(sub, 12, 67);
            g.dispose();
        }
    }

    public static JLabel title(String s) {
        JLabel l = new JLabel(s);
        l.setFont(Theme.font(Font.BOLD, 14f));
        return l;
    }

    public static JLabel muted(String s) {
        JLabel l = new JLabel(s) {
            @Override public void updateUI() { super.updateUI(); setForeground(Theme.muted()); }
        };
        l.setForeground(Theme.muted());
        l.setFont(Theme.font(Font.PLAIN, 12f));
        return l;
    }

    public static JButton button(String text, String icon) {
        JButton b = new JButton(text, icon == null ? null : Icons.get(icon));
        b.setFocusable(false);
        b.setIconTextGap(6);
        return b;
    }

    public static JButton primary(String text, String icon) {
        JButton b = new JButton(text, icon == null ? null : Icons.get(icon, 16, Color.WHITE)) {
            @Override public void updateUI() {
                super.updateUI();
                setBackground(Theme.primaryFill()); setForeground(Color.WHITE);
            }
        };
        b.setBackground(Theme.primaryFill());
        b.setForeground(Color.WHITE);
        b.setFocusable(false);
        b.setIconTextGap(6);
        return b;
    }

    /** borderless square icon button (28 px) that shows a soft background on hover */
    public static FlatButton toolButton(String icon, String tip) { return toolButton(icon, tip, 28); }

    public static FlatButton toolButton(String icon, String tip, int size) {
        FlatButton b = new FlatButton(null, icon, FlatButton.GHOST, false, size);
        b.setToolTipText(tip);
        return b;
    }

    /**
     * A painted button with a fixed height so that everything in a toolbar lines up exactly.
     * PRIMARY = filled with the accent colour, SECONDARY = outlined, GHOST = no frame until hovered.
     * Without text it becomes a square icon button.
     */
    public static class FlatButton extends JButton {
        public static final int PRIMARY = 0, SECONDARY = 1, GHOST = 2;
        private final int kind, height;
        private final boolean dropdown;
        private String iconName;
        private boolean active;

        public FlatButton(String text, String iconName, int kind, boolean dropdown, int height) {
            super(text);
            this.iconName = iconName; this.kind = kind; this.dropdown = dropdown; this.height = height;
            setFocusable(false);
            setRolloverEnabled(true);
            look();
        }

        private void look() {
            setContentAreaFilled(false);
            setBorderPainted(false);
            setOpaque(false);
            setFont(Theme.font(Font.PLAIN, 13f));
        }

        @Override public void updateUI() { super.updateUI(); look(); }

        public void setIconName(String name) { iconName = name; repaint(); }

        /** shows the button as switched on (accent tint), for toggles such as 摆正 */
        public void setActive(boolean on) { active = on; repaint(); }
        public boolean isActive() { return active; }

        private boolean hasText() { return getText() != null && getText().length() > 0; }

        private int contentWidth(FontMetrics fm) {
            int w = 0;
            if (iconName != null) w += 16;
            if (hasText()) w += (iconName != null ? 6 : 0) + fm.stringWidth(getText());
            if (dropdown) w += 5 + 10;
            return w;
        }

        @Override public Dimension getPreferredSize() {
            if (!hasText()) return new Dimension(height, height);
            FontMetrics fm = getFontMetrics(getFont());
            int padL = iconName != null ? 11 : 14, padR = dropdown ? 9 : 14;
            return new Dimension(padL + contentWidth(fm) + padR, height);
        }
        @Override public Dimension getMinimumSize() { return getPreferredSize(); }
        @Override public Dimension getMaximumSize() { return getPreferredSize(); }

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.hq(g);
            ButtonModel m = getModel();
            boolean on = isEnabled();
            boolean hover = on && m.isRollover(), down = on && m.isPressed() && m.isArmed();
            Color fill = null, line = null, fg;
            if (kind == PRIMARY) {
                fill = down ? Theme.primaryPressed() : hover ? Theme.primaryHover() : Theme.primaryFill();
                fg = Color.WHITE;
            } else if (kind == SECONDARY) {
                fill = down ? Theme.controlPressed() : hover ? Theme.controlHover() : Theme.card();
                line = Theme.controlBorder();
                fg = Theme.text();
            } else if (active && on) {
                fill = Theme.alpha(Theme.accent(), down ? 70 : hover ? 52 : 36);
                fg = Theme.accent();
            } else {
                fill = down ? Theme.controlPressed() : hover ? Theme.controlHover() : null;
                fg = hover || down ? Theme.text() : Theme.iconMuted();
            }
            if (!on) fg = Theme.alpha(fg, 110);
            double arc = Math.min(8, getHeight() / 2.0);
            RoundRectangle2D r = new RoundRectangle2D.Double(0.5, 0.5, getWidth() - 1, getHeight() - 1, arc * 2, arc * 2);
            if (fill != null) { g.setColor(fill); g.fill(r); }
            if (line != null) { g.setColor(line); g.draw(r); }

            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            int cy = getHeight() / 2;
            int x = (getWidth() - 16) / 2;
            if (hasText()) {
                int padL = iconName != null ? 11 : 14, padR = dropdown ? 9 : 14;
                x = (getWidth() - contentWidth(fm) + padL - padR) / 2;
            }
            if (iconName != null) {
                Icons.get(iconName, 16, fg).paintIcon(this, g, x, cy - 8);
                x += 16 + 6;
            }
            if (hasText()) {
                g.setColor(fg);
                g.drawString(getText(), x, cy + (fm.getAscent() - fm.getDescent()) / 2);
                x += fm.stringWidth(getText());
            }
            if (dropdown) {
                Color c = kind == PRIMARY ? Theme.alpha(Color.WHITE, 200) : Theme.muted();
                Icons.get("chevron", 10, c).paintIcon(this, g, x + 5, cy - 5);
            }
            g.dispose();
        }
    }

    /** a thin vertical separator for toolbars */
    public static JComponent vDivider(final int height) {
        JComponent d = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(Theme.cardBorder());
                g.fillRect(0, (getHeight() - height) / 2, 1, height);
            }
        };
        Dimension s = new Dimension(1, height);
        d.setPreferredSize(s); d.setMinimumSize(s); d.setMaximumSize(s);
        return d;
    }

    /**
     * A segmented control: a recessed track with the selected item raised as a light pill.
     * Every item keeps the same width whether selected or not, so nothing shifts when switching.
     */
    public static class Segmented extends JPanel {
        private static final int PAD = 2;
        private final ButtonGroup group = new ButtonGroup();
        private final int height;

        public Segmented() { this(28); }

        public Segmented(int height) {
            super(null);
            this.height = height;
            setOpaque(false);
        }

        public JToggleButton add(String text, boolean selected) { return add(text, null, selected); }

        public JToggleButton add(String text, String icon, boolean selected) {
            Segment b = new Segment(text, icon, height - 2 * PAD);
            b.setSelected(selected);
            b.addItemListener(e -> repaint());
            group.add(b);
            add(b);
            return b;
        }

        @Override public Dimension getPreferredSize() {
            int w = 2 * PAD;
            for (Component c : getComponents()) w += c.getPreferredSize().width;
            return new Dimension(w, height);
        }
        @Override public Dimension getMinimumSize() { return getPreferredSize(); }
        @Override public Dimension getMaximumSize() { return getPreferredSize(); }

        @Override public void doLayout() {
            // when a layout stretches the control (e.g. a form field), share the extra width equally
            Component[] cs = getComponents();
            int extra = Math.max(0, getWidth() - getPreferredSize().width), x = PAD;
            for (int i = 0; i < cs.length; i++) {
                int w = cs[i].getPreferredSize().width + extra / cs.length + (i < extra % cs.length ? 1 : 0);
                cs[i].setBounds(x, PAD, w, height - 2 * PAD);
                x += w;
            }
        }

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.hq(g);
            g.setColor(Theme.segTrack());
            g.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 10, 10));
            for (Component c : getComponents()) {
                if (!(c instanceof AbstractButton) || !((AbstractButton) c).isSelected()) continue;
                Rectangle r = c.getBounds();
                if (!Theme.dark) {   // soft drop shadow under the raised item
                    g.setColor(new Color(16, 24, 40, 18));
                    g.fill(new RoundRectangle2D.Double(r.x, r.y + 1, r.width, r.height, 8, 8));
                }
                RoundRectangle2D pill = new RoundRectangle2D.Double(r.x + 0.5, r.y + 0.5, r.width - 1, r.height - 1, 8, 8);
                g.setColor(Theme.segSelected());
                g.fill(pill);
                g.setColor(Theme.segSelectedBorder());
                g.draw(pill);
            }
            g.dispose();
        }
    }

    /** one item of a {@link Segmented}; the track paints the selection, the item paints icon + text */
    static class Segment extends JToggleButton {
        private final String iconName;
        private final int height;

        Segment(String text, String iconName, int height) {
            super(text);
            this.iconName = iconName; this.height = height;
            setFocusable(false);
            setRolloverEnabled(true);
            look();
        }

        private void look() {
            setContentAreaFilled(false);
            setBorderPainted(false);
            setOpaque(false);
            setFont(Theme.font(Font.PLAIN, 13f));
        }

        @Override public void updateUI() { super.updateUI(); look(); }

        /** icons set with setIcon(Icons.get(name)) pick up this colour too */
        @Override public Color getForeground() {
            if (getModel() == null) return super.getForeground();
            return isSelected() || getModel().isRollover() ? Theme.text() : Theme.muted();
        }

        @Override public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            int iw = iconName != null ? 16 + 6 : (getIcon() != null ? getIcon().getIconWidth() + 6 : 0);
            return new Dimension(13 + iw + fm.stringWidth(getText()) + 13, height);
        }
        @Override public Dimension getMinimumSize() { return getPreferredSize(); }
        @Override public Dimension getMaximumSize() { return getPreferredSize(); }

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            Theme.hq(g);
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            Color fg = isEnabled() ? getForeground() : Theme.alpha(Theme.muted(), 110);
            int iw = iconName != null ? 16 + 6 : (getIcon() != null ? getIcon().getIconWidth() + 6 : 0);
            int cy = getHeight() / 2, x = (getWidth() - iw - fm.stringWidth(getText())) / 2;
            if (iconName != null) {
                Icons.get(iconName, 16, isSelected() ? Theme.accent() : fg).paintIcon(this, g, x, cy - 8);
                x += 16 + 6;
            } else if (getIcon() != null) {
                Icon ic = getIcon();
                ic.paintIcon(this, g, x, cy - ic.getIconHeight() / 2);
                x += ic.getIconWidth() + 6;
            }
            g.setColor(fg);
            g.drawString(getText(), x, cy + (fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }
    }

    /** a vertical stack that keeps children at their preferred height and full width */
    public static JPanel vstack(int gap) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.putClientProperty("gap", gap);
        return p;
    }
}
