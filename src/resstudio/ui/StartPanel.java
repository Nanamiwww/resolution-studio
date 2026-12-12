package resstudio.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.*;
import java.util.List;

/** The empty workspace. There are no placeholder axes or empty measurement tiles. */
final class StartPanel extends JPanel {
    private final JLabel instruction = Widgets.muted("");
    private final JPanel content = new JPanel(new BorderLayout(0, 24));

    StartPanel(MainFrame app, List<SampleProjects> samples) {
        super(null);
        setOpaque(false);
        content.setOpaque(false);
        JPanel intro = section(new BorderLayout(0, 7));
        JLabel title = new JLabel("开始分析");
        title.setFont(Theme.font(Font.BOLD, 24));
        intro.add(title, BorderLayout.NORTH);
        instruction.setFont(Theme.font(Font.PLAIN, 14));
        intro.add(instruction);
        content.add(intro, BorderLayout.NORTH);
        JPanel body = section(new GridLayout(1, 2, 18, 0));
        JPanel left = column(body, "文件", "支持拖放图像、项目和文件夹");
        String mod = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac") ? "⌘" : "Ctrl+";
        left.add(new Entry("打开图像", "open", mod+"O", false, app::chooseFile));
        left.add(new Entry("打开项目", "project", mod+"Shift+O", false, app::chooseProject));
        left.add(new Entry("批量分析", "batch", mod+"Shift+B", false, app::showBatch));
        if (!samples.isEmpty()) {
            JPanel right = column(body, "示例项目", "模拟数据 · 保存时另存副本");
            for (SampleProjects sample : samples)
                right.add(new Entry(sample.title, sample.icon, sample.detail, true, () -> app.openProject(sample.file)));
        } else {
            JPanel right = column(body, "使用指南", "F1 可搜索操作与判据");
            right.add(new Entry("刃边 MTF", "edge", "框选刃边与检查曲线", true, () -> app.guideTopic(0)));
            right.add(new Entry("线对卡 CTF", "bars", "绘制剖面与判断线组", true, () -> app.guideTopic(1)));
            right.add(new Entry("结果对比", "curves", "记录、报告与导出", true, () -> app.guideTopic(3)));
        }
        content.add(body);
        add(content);
    }

    private static JPanel section(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    private static JPanel column(JPanel body, String title, String note) {
        Widgets.Card card = new Widgets.Card(new BorderLayout(0, 12));
        card.setBorder(new EmptyBorder(20, 19, 15, 19));
        JPanel header = section(new BorderLayout(6, 0));
        header.setBorder(new EmptyBorder(0, 7, 0, 7));
        header.add(Widgets.title(title), BorderLayout.WEST);
        JLabel text = Widgets.muted(note);
        text.setHorizontalAlignment(SwingConstants.RIGHT);
        header.add(text);
        card.add(header, BorderLayout.NORTH);
        JPanel entries = section(new GridLayout(3, 1, 0, 4));
        card.add(entries);
        body.add(card);
        return entries;
    }

    void mode(boolean card) {
        instruction.setText(card ? "线对卡  ·  沿垂直于条纹的方向画线，查看各组 CTF。"
                : "刃边 MTF  ·  框选一段倾斜刃边，两侧保留均匀区域。");
    }

    @Override public void doLayout() {
        int w = Math.max(0, Math.min(864, getWidth() - 48));
        int h = Math.max(0, Math.min(366, getHeight() - 24));
        content.setBounds((getWidth() - w) / 2, (int)((getHeight() - h) * .42), w, h);
    }

    private static final class Entry extends JButton {
        private final boolean sample;
        private final String detail, icon;

        Entry(String text, String icon, String detail, boolean sample, Runnable action) {
            super(text);
            this.icon = icon;
            this.detail = detail;
            this.sample = sample;
            setName("start." + icon);
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            getAccessibleContext().setAccessibleDescription(detail);
            addActionListener(e -> action.run());
        }

        @Override protected void paintComponent(Graphics canvas) {
            Graphics2D g = (Graphics2D) canvas.create();
            Theme.hq(g);
            boolean over = getModel().isRollover() || isFocusOwner();
            Color accent = Theme.accent();
            int y = getHeight() / 2;
            if (over) {
                g.setColor(getModel().isPressed() ? Theme.controlPressed() : Theme.controlHover());
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 13, 13);
            }
            if (isFocusOwner()) {
                g.setColor(accent);
                g.drawRoundRect(1, 1, getWidth()-3, getHeight()-3, 13, 13);
            }
            if (sample) miniature(g, 11, y - 23, icon);
            else {
                g.setColor(Theme.alpha(accent, Theme.dark ? 46 : 21));
                g.fillRoundRect(11, y - 20, 40, 40, 12, 12);
                Icons.get(icon, 21, accent).paintIcon(this, g, 20, y - 11);
            }
            g.setFont(Theme.font(Font.BOLD, 15));
            g.setColor(over ? accent : Theme.text());
            g.drawString(getText(), sample ? 101 : 67, y + (sample ? -3 : 5));
            g.setFont(Theme.font(Font.PLAIN, sample ? 13 : 12));
            g.setColor(Theme.muted());
            g.drawString(detail, sample ? 101 : getWidth() - 14 - g.getFontMetrics().stringWidth(detail), y + (sample ? 18 : 5));
            if (sample) Icons.get("next", 14, over ? accent : Theme.muted()).paintIcon(this, g, getWidth() - 28, y - 7);
            g.dispose();
        }

        // Small schematic method icons, independent of the measured data.
        private static void miniature(Graphics2D canvas, int x, int y, String type) {
            Graphics2D g = (Graphics2D)canvas.create();
            g.translate(x, y);
            g.clip(new RoundRectangle2D.Double(0, 0, 74, 46, 11, 11));
            g.setColor(new Color(0x182842));
            g.fillRect(0, 0, 74, 46);
            if ("edge".equals(type)) {
                g.setColor(new Color(0xE6EEF9));
                g.fillPolygon(new int[]{34,74,74,39},new int[]{0,0,46,46},4);
                g.setColor(new Color(0x3378FF));
                g.setStroke(new BasicStroke(2));
                g.drawRect(23,7,27,32);
            } else if ("bars".equals(type)) {
                g.setColor(new Color(0xE6EEF9));
                int pos=6;
                for (int width=5; width>=2; width--) {
                    for (int j=0; j<2; j++,pos+=width*2) g.fillRect(pos, 8, width, 30);
                    pos+=3;
                }
                g.setColor(new Color(0xFFB35C));
                g.fillRect(4,22,66,2);
            } else {
                g.setStroke(new BasicStroke(2.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(new Color(0xFFB55E));
                g.draw(new CubicCurve2D.Double(7,8,33,8,38,31,67,34));
                g.setColor(new Color(0x84BDFF));
                g.draw(new CubicCurve2D.Double(7,8,24,9,24,38,67,38));
            }
            g.dispose();
        }
    }
}
