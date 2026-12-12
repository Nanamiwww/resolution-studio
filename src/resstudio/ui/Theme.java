package resstudio.ui;

import resstudio.flatlaf.FlatDarkLaf;
import resstudio.flatlaf.FlatLaf;
import resstudio.flatlaf.FlatLightLaf;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.util.HashMap;
import java.util.Map;

/** Colours, fonts and the FlatLaf setup for light and dark mode. */
public final class Theme {
    private Theme() {}

    public static boolean dark = false;
    private static String fontFamily;

    public static final Color[] SERIES = {
            new Color(0x2563EB), new Color(0xE8590C), new Color(0x0CA678), new Color(0xAE3EC9),
            new Color(0xD6336C), new Color(0x1098AD), new Color(0xF59F00), new Color(0x5C7CFA)
    };

    // Keep the colour identifiers in saved projects stable. Screen and paper palettes differ.
    private static final Color[] ON_LIGHT = {
            new Color(0x2458D4), new Color(0xB94B09), new Color(0x008265), new Color(0x9630AD),
            new Color(0xB12256), new Color(0x037A92), new Color(0x9B6600), new Color(0x5958BC)
    };
    private static final Color[] ON_DARK = {
            new Color(0x78AEFF), new Color(0xFF9954), new Color(0x55D6AD), new Color(0xDC91FF),
            new Color(0xFF92B5), new Color(0x5ED1E2), new Color(0xFFD16C), new Color(0xA7A0FF)
    };

    static Color plotColor(Color original, boolean forExport) {
        boolean d=dark && !forExport;
        if (original.equals(accent())) return d ? ON_DARK[0] : ON_LIGHT[0];
        if (original.equals(muted())) return d ? new Color(0xADB4C1) : new Color(0x586277);
        for (int i=0;i<SERIES.length;i++) if (SERIES[i].equals(original)) return d ? ON_DARK[i] : ON_LIGHT[i];
        return original;
    }

    public static Color accent() { return dark ? new Color(0x78AEFF) : new Color(0x2458D4); }
    public static Color bg() { return dark ? new Color(0x1E1F22) : new Color(0xF4F5F7); }
    public static Color card() { return dark ? new Color(0x2A2C30) : Color.WHITE; }
    public static Color cardBorder() { return dark ? new Color(0x393B40) : new Color(0xE3E5E8); }
    public static Color text() { return dark ? new Color(0xDFE1E5) : new Color(0x1F2328); }
    public static Color muted() { return dark ? new Color(0xADB4C1) : new Color(0x586277); }
    public static Color viewerBg() { return dark ? new Color(0x141517) : new Color(0x2B2D31); }
    public static Color warnBg() { return dark ? new Color(0x3D3320) : new Color(0xFFF8E6); }
    public static Color warnFg() { return dark ? new Color(0xF2C46D) : new Color(0x8A5A00); }
    public static Color errBg() { return dark ? new Color(0x3F2426) : new Color(0xFDECEC); }
    public static Color errFg() { return dark ? new Color(0xF28B8B) : new Color(0xB42318); }
    public static Color tileBg() { return dark ? new Color(0x323439) : new Color(0xF6F8FB); }

    // toolbar controls (header buttons, segmented controls, icon buttons)
    public static Color primaryFill() { return dark ? new Color(0x3B6FE0) : new Color(0x2563EB); }
    public static Color primaryHover() { return dark ? new Color(0x4A7CEA) : new Color(0x1E55D3); }
    public static Color primaryPressed() { return dark ? new Color(0x3463CC) : new Color(0x1A4ABC); }
    public static Color controlBorder() { return dark ? new Color(0x46494F) : new Color(0xD7DBE0); }
    public static Color controlHover() { return dark ? new Color(0x35373C) : new Color(0xF1F3F5); }
    public static Color controlPressed() { return dark ? new Color(0x3C3F45) : new Color(0xE6E9ED); }
    public static Color iconMuted() { return dark ? new Color(0xA4A8B0) : new Color(0x59606B); }
    public static Color segTrack() { return dark ? new Color(0x202124) : new Color(0xEEF0F3); }
    public static Color segSelected() { return dark ? new Color(0x3D4046) : Color.WHITE; }
    public static Color segSelectedBorder() { return dark ? new Color(0x4C4F56) : new Color(0xDDE0E5); }

    /** palette used by the chart; `forExport` always uses the light palette */
    public static final class ChartColors {
        public Color bg, grid, axis, text, muted, refLine, threshold, tooltipBg, tooltipBorder;
    }

    public static ChartColors chart(boolean forExport) {
        ChartColors c = new ChartColors();
        boolean d = dark && !forExport;
        c.bg = d ? card() : Color.WHITE;
        c.grid = d ? new Color(0x3A3D42) : new Color(0xECEEF1);
        c.axis = d ? new Color(0x5A5E66) : new Color(0xB8BDC5);
        c.text = d ? new Color(0xC9CCD1) : new Color(0x374151);
        c.muted = d ? new Color(0xADB4C1) : new Color(0x586277);
        c.threshold = d ? new Color(0xFF94B8) : new Color(0xAD2455);
        c.refLine = d ? new Color(0x4C5058) : new Color(0xC9CED6);
        c.tooltipBg = d ? new Color(0x34363B) : Color.WHITE;
        c.tooltipBorder = d ? new Color(0x4A4D53) : new Color(0xD8DBE0);
        return c;
    }

    public static String fontFamily() {
        if (fontFamily != null) return fontFamily;
        String[] wanted = {"Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC", "Noto Sans SC",
                "Source Han Sans SC", "WenQuanYi Micro Hei", "Noto Sans CJK TC"};
        java.util.Set<String> have = new java.util.HashSet<String>(java.util.Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String f : wanted) if (have.contains(f)) return fontFamily = f;
        return fontFamily = Font.DIALOG;
    }

    public static Font font(int style, float size) { return new Font(fontFamily(), style, Math.round(size)).deriveFont(size); }

    /** installs (or re-installs) the look and feel */
    public static void apply(boolean darkMode) {
        dark = darkMode;
        System.setProperty("flatlaf.useNativeLibrary", "false");
        Map<String, String> ex = new HashMap<String, String>();
        ex.put("@accentColor", hex(accent()));
        ex.put("@background", hex(bg()));
        ex.put("Component.arc", "8");
        ex.put("Button.arc", "8");
        ex.put("TextComponent.arc", "6");
        ex.put("CheckBox.arc", "4");
        ex.put("Component.focusWidth", "1");
        ex.put("Component.innerFocusWidth", "0");
        ex.put("ScrollBar.thumbArc", "999");
        ex.put("ScrollBar.thumbInsets", "2,2,2,2");
        ex.put("ScrollBar.width", "10");
        ex.put("ScrollBar.showButtons", "false");
        ex.put("SplitPane.dividerSize", "6");
        ex.put("SplitPaneDivider.style", "plain");
        ex.put("PopupMenu.borderCornerRadius", "8");
        ex.put("MenuItem.selectionArc", "6");
        ex.put("ToolTip.background", dark ? "#34363B" : "#1F2328");
        ex.put("ToolTip.foreground", dark ? "#DFE1E5" : "#FFFFFF");
        ex.put("Button.default.boldText", "true");
        FlatLaf.setGlobalExtraDefaults(ex);
        UIManager.put("defaultFont", new FontUIResource(font(Font.PLAIN, 13f)));
        if (dark) FlatDarkLaf.setup(); else FlatLightLaf.setup();
        UIManager.put("defaultFont", new FontUIResource(font(Font.PLAIN, 13f)));
    }

    /** switch theme at runtime */
    public static void toggle() {
        apply(!dark);
        FlatLaf.updateUI();
    }

    public static String hex(Color c) { return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue()); }

    public static Color alpha(Color c, int a) { return new Color(c.getRed(), c.getGreen(), c.getBlue(), a); }

    public static void hq(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }
}
