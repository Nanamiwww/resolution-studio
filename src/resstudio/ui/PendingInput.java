package resstudio.ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.DefaultFormatter;
import javax.swing.text.DefaultFormatterFactory;
import javax.swing.text.NumberFormatter;
import java.awt.*;
import java.text.ParseException;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;

/**
 * Numbers typed into a spinner but not applied yet. A spinner applies its text on Enter, or when the focus moves on to
 * another field; the buttons, menus and shortcuts of this program do not take the focus, so a number typed just before
 * saving, exporting or closing stayed unapplied and the old value was used (1.5.1 and earlier).
 * <p>
 * A watched spinner shows such text in the accent colour, with "按回车应用，Esc 撤销" as its tooltip, and outlines text
 * that is no valid number (or out of range) in red. The actions apply the text first ({@link #commit}), as Enter
 * would, or stop and say which field holds text that cannot be applied ({@link #complain}). Text with anything after
 * the number ("12abc", "1e5") is no number here, also for Enter (Swing would quietly take the 12 and the 1).
 */
public final class PendingInput {
    private PendingInput() {}

    /** the text shows the applied value / another valid value (Enter would apply it) / no valid value */
    public static final int CLEAN = 0, PENDING = 1, INVALID = 2;

    /** the tooltip of a field with a typed number that is not applied yet (also shown in the help and the readme) */
    public static final String PENDING_TIP = "按回车应用，Esc 撤销（保存、导出、关闭时也会自动应用）";

    private static final String NAME = "rs.input.name", UNIT = "rs.input.unit", TIP = "rs.input.tip",
            OUTLINE = "rs.input.outline", WATCHED = "rs.input.watched", OUTLINE_KEY = "JComponent.outline";

    public static JFormattedTextField field(JSpinner sp) {
        JComponent ed = sp.getEditor();
        return ed instanceof JSpinner.DefaultEditor ? ((JSpinner.DefaultEditor) ed).getTextField() : null;
    }

    static String name(JSpinner sp) {
        Object n = sp.getClientProperty(NAME);
        return n == null ? "数值" : n.toString();
    }

    /**
     * marks typed numbers that are not applied yet and makes the spinner's number parsing strict; name and unit are
     * used in the messages ("像素尺寸", "µm"). Call after the spinner's editor is set.
     */
    public static void watch(final JSpinner sp, String name, String unit) {
        sp.putClientProperty(NAME, name);
        sp.putClientProperty(UNIT, unit);
        if (sp.getClientProperty(WATCHED) != null) { refresh(sp); return; }
        final JFormattedTextField f = field(sp);
        if (f == null) return;
        sp.putClientProperty(WATCHED, Boolean.TRUE);
        sp.putClientProperty(TIP, sp.getToolTipText());
        sp.putClientProperty(OUTLINE, sp.getClientProperty(OUTLINE_KEY));
        if (sp.getEditor() instanceof JSpinner.NumberEditor && sp.getModel() instanceof SpinnerNumberModel) {
            JSpinner.NumberEditor ed = (JSpinner.NumberEditor) sp.getEditor();
            boolean live = f.getFormatter() instanceof DefaultFormatter && ((DefaultFormatter) f.getFormatter()).getCommitsOnValidEdit();
            StrictNumber strict = new StrictNumber((SpinnerNumberModel) sp.getModel(), ed.getFormat());
            strict.setCommitsOnValidEdit(live);
            f.setFormatterFactory(new DefaultFormatterFactory(strict));
        }
        f.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refresh(sp); }
            public void removeUpdate(DocumentEvent e) { refresh(sp); }
            public void changedUpdate(DocumentEvent e) {}
        });
        f.addPropertyChangeListener("value", e -> refresh(sp));
        sp.addPropertyChangeListener("UI", e -> refresh(sp));   // another theme: its colours
        refresh(sp);
    }

    /** the tooltip and outline the spinner has apart from a pending text (e.g. the pixel size's "unconfirmed" warning) */
    static void setBase(JSpinner sp, String outline, String tip) {
        sp.putClientProperty(OUTLINE, outline);
        sp.putClientProperty(TIP, tip);
        if (sp.getClientProperty(WATCHED) != null) refresh(sp);
        else { sp.putClientProperty(OUTLINE_KEY, outline); sp.setToolTipText(tip); }
    }

    public static int state(JSpinner sp) {
        JFormattedTextField f = field(sp);
        if (f == null) return CLEAN;
        JFormattedTextField.AbstractFormatter fm = f.getFormatter();
        if (fm == null) return CLEAN;
        String text = f.getText();
        Object v = f.getValue();
        try {
            if (text.equals(fm.valueToString(v))) return CLEAN;
        } catch (ParseException e) { /* compared below */ }
        Object typed;
        try { typed = fm.stringToValue(text); } catch (ParseException e) { return INVALID; }
        return same(typed, v) ? CLEAN : PENDING;
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        return a == null ? b == null : a.equals(b);
    }

    /** the number the field holds: the typed one when it can be applied, otherwise the applied one */
    public static Number typed(JSpinner sp) {
        JFormattedTextField f = field(sp);
        if (f != null && state(sp) == PENDING) {
            try { return (Number) f.getFormatter().stringToValue(f.getText()); } catch (ParseException e) { /* not reached */ }
        }
        return (Number) sp.getValue();
    }

    /** "1～90 %" */
    static String range(JSpinner sp) {
        if (!(sp.getModel() instanceof SpinnerNumberModel)) return "";
        SpinnerNumberModel m = (SpinnerNumberModel) sp.getModel();
        JFormattedTextField f = field(sp);
        String lo = String.valueOf(m.getMinimum()), hi = String.valueOf(m.getMaximum());
        if (f != null && f.getFormatter() != null) {
            try { lo = f.getFormatter().valueToString(m.getMinimum()); hi = f.getFormatter().valueToString(m.getMaximum()); }
            catch (ParseException e) { /* plain numbers */ }
        }
        Object u = sp.getClientProperty(UNIT);
        return lo + "～" + hi + (u == null ? "" : " " + u);
    }

    /** what is wrong with the text: "「95」超出范围（1～90 %）", "「abc」不是有效的数值", "不能为空" */
    public static String problem(JSpinner sp) {
        JFormattedTextField f = field(sp);
        String text = f == null ? "" : f.getText().trim();
        if (normalize(text).isEmpty()) return "不能为空";
        String why = "不是有效的数值";
        if (f.getFormatter() instanceof NumberFormatter && ((NumberFormatter) f.getFormatter()).getFormat() != null) {
            NumberFormatter nf = (NumberFormatter) f.getFormatter();
            String t = normalize(text);
            ParsePosition p = new ParsePosition(0);
            Object o = nf.getFormat().parseObject(t, p);
            if (o instanceof Number && p.getIndex() == t.length() && !Double.isNaN(((Number) o).doubleValue()) && !Double.isInfinite(((Number) o).doubleValue()))
                why = StrictNumber.fraction(nf.getValueClass(), (Number) o) ? "不是整数" : "超出范围（" + range(sp) + "）";
        }
        return "「" + resstudio.core.Numbers.shorten(text) + "」" + why;
    }

    /**
     * the typed text as the number parsers read it: full-width digits, signs and decimal points of a Chinese input
     * method (１２．５, 12。5) become 12.5, and spaces around it (also full-width and no-break ones) do not count.
     * Only these forms: superscript or circled digits ("10²", "⑫") stay what they are, no number.
     */
    public static String normalize(String s) { return resstudio.core.Numbers.normalize(s); }

    /** the sentence of the message: "判定阈值「95」超出范围（1～90 %）。请修正后再保存项目，或按 Esc 撤销。" */
    public static String message(JSpinner sp, String action) {
        return name(sp) + problem(sp) + "。请修正后再" + action + "，或按 Esc 撤销。";
    }

    /**
     * the action stops: says so in a message naming the field, then puts the focus into the field (the text stays,
     * selected). Returns the message.
     */
    static String complain(Component parent, JSpinner sp, String action) {
        String msg = message(sp, action);
        JOptionPane.showMessageDialog(parent, "<html><div style='width:380px'>" + esc(msg) + "</div></html>",
                "输入无效", JOptionPane.WARNING_MESSAGE);
        focus(sp);
        return msg;
    }

    static void focus(JSpinner sp) {
        JFormattedTextField f = field(sp);
        if (f == null) return;
        f.scrollRectToVisible(new Rectangle(0, 0, f.getWidth(), f.getHeight()));
        f.requestFocusInWindow();
        f.selectAll();
    }

    /** applies a pending text as Enter would; false (nothing changed) when it is no valid number */
    public static boolean commit(JSpinner sp) {
        int st = state(sp);
        if (st == CLEAN) return true;
        if (st == INVALID) return false;
        JFormattedTextField f = field(sp);
        try { f.commitEdit(); } catch (ParseException e) { return false; }
        f.setValue(f.getValue());       // the applied number in the field's own format
        return true;
    }

    /** the field shows the applied value again: a typed text is dropped (Esc) */
    public static void discard(JSpinner sp) {
        JFormattedTextField f = field(sp);
        if (f != null && state(sp) != CLEAN) f.setValue(f.getValue());
    }

    /**
     * without asking (switching the mode): a valid text is applied, text that cannot be applied is dropped.
     * Returns what was dropped ("判定阈值「95」超出范围（1～90 %），未应用"), or null.
     */
    public static String settle(JSpinner sp) {
        if (commit(sp)) return null;
        String note = name(sp) + problem(sp) + "，未应用";
        discard(sp);
        return note;
    }

    /** every spinner inside c (the controls of a mode) */
    static List<JSpinner> spinnersIn(Container c) {
        List<JSpinner> l = new ArrayList<JSpinner>();
        collect(c, l);
        return l;
    }

    private static void collect(Container c, List<JSpinner> l) {
        for (Component k : c.getComponents()) {
            if (k instanceof JSpinner) l.add((JSpinner) k);
            else if (k instanceof Container) collect((Container) k, l);
        }
    }

    /** colour, outline and tooltip for the current text */
    static void refresh(JSpinner sp) {
        int st = state(sp);
        Color fg = st == PENDING ? Theme.accent() : st == INVALID ? Theme.errFg() : UIManager.getColor("Spinner.foreground");
        JFormattedTextField f = field(sp);
        if (fg != null) {
            sp.setForeground(fg);                   // FlatLaf passes it on to the text, also after a theme change
            if (f != null) f.setForeground(new Color(fg.getRGB(), true));   // as FlatLaf does it (other looks do not pass it on)
        }
        Object base = sp.getClientProperty(OUTLINE);
        sp.putClientProperty(OUTLINE_KEY, st == INVALID ? "error" : base);
        String tip = (String) sp.getClientProperty(TIP);
        String t = st == PENDING ? html("<b>" + PENDING_TIP.replace("（", "</b>（"), tip)
                : st == INVALID ? html("<b>" + esc(name(sp) + problem(sp)) + "</b>。请修正后按 Enter，或按 Esc 撤销。", tip)
                : tip;
        if (t == null ? sp.getToolTipText() != null : !t.equals(sp.getToolTipText())) sp.setToolTipText(t);
        if (f != null && (t == null ? f.getToolTipText() != null : !t.equals(f.getToolTipText()))) f.setToolTipText(t);
        sp.repaint();
    }

    /** a first line in front of a tooltip that may be HTML itself */
    private static String html(String first, String tip) {
        if (tip == null || tip.isEmpty()) return "<html>" + first + "</html>";
        String body = tip.regionMatches(true, 0, "<html>", 0, 6) ? tip.substring(6) : esc(tip);
        if (body.toLowerCase(java.util.Locale.ROOT).endsWith("</html>")) body = body.substring(0, body.length() - 7);
        return "<html>" + first + "<br>" + body + "</html>";
    }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    /**
     * The spinner's own number format and range (taken from its model, like Swing's), but the whole text must be the
     * number: "12abc" or "1e5" are no number (Swing would take 12 and 1), and "2.5" is no whole number of pixels
     * (Swing would take 2).
     */
    static final class StrictNumber extends NumberFormatter {
        /** a number with a fractional part where only whole numbers are allowed */
        static boolean fraction(Class<?> valueClass, Number n) {
            boolean whole = valueClass == Integer.class || valueClass == Long.class || valueClass == Short.class || valueClass == Byte.class;
            return whole && n.doubleValue() != Math.rint(n.doubleValue());
        }

        private final SpinnerNumberModel model;

        StrictNumber(SpinnerNumberModel model, java.text.NumberFormat format) {
            super(format);
            this.model = model;
            setValueClass(model.getValue().getClass());
        }

        @Override public void setMinimum(Comparable min) { model.setMinimum(min); }
        @SuppressWarnings("rawtypes") @Override public Comparable getMinimum() { return model.getMinimum(); }
        @Override public void setMaximum(Comparable max) { model.setMaximum(max); }
        @SuppressWarnings("rawtypes") @Override public Comparable getMaximum() { return model.getMaximum(); }

        @Override public String valueToString(Object value) throws ParseException {
            // The standard 3-decimal display must never turn an actual sub-micron pitch into "0" (uncalibrated).
            if (value instanceof Double && (Double)value > 0 && (Double)value < 1
                    && getFormat() instanceof java.text.DecimalFormat) {
                java.text.DecimalFormat fmt = (java.text.DecimalFormat)getFormat().clone();
                int places = 4 - (int)Math.floor(Math.log10((Double)value));
                fmt.setMaximumFractionDigits(Math.max(places, fmt.getMaximumFractionDigits()));
                return fmt.format(value);
            }
            return super.valueToString(value);
        }

        @Override public Object stringToValue(String text) throws ParseException {
            String t = normalize(text);
            ParsePosition p = new ParsePosition(0);
            Object o = getFormat().parseObject(t, p);
            if (!(o instanceof Number) || p.getIndex() != t.length())
                throw new ParseException("not a number: " + text, p.getErrorIndex() >= 0 ? p.getErrorIndex() : p.getIndex());
            double d = ((Number) o).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) throw new ParseException("not a finite number: " + text, 0);
            if (fraction(getValueClass(), (Number) o)) throw new ParseException("not a whole number: " + text, 0);
            // the range is checked before the number becomes the field's type: 4294967297 is not 1 in a field of whole numbers
            Object lo = getMinimum(), hi = getMaximum();
            if (lo instanceof Number && d < ((Number) lo).doubleValue() || hi instanceof Number && d > ((Number) hi).doubleValue())
                throw new ParseException("out of range: " + text, 0);
            return super.stringToValue(d == 0 ? "0" : t);       // "-0" is 0
        }
    }
}
