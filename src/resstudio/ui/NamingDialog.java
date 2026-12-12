package resstudio.ui;

import resstudio.core.Naming;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.prefs.Preferences;

/** Edit the active analysis only. No preferences or project state change before Apply. */
final class NamingDialog extends JDialog {
    private final MainFrame app;
    private final NamingPresets library;
    private final JTextField project, sample, condition, edge, card, record, file;
    private final JLabel legend = value(), csv = value(), png = value(), error = Widgets.muted(" ");
    private final JCheckBox remember = new JCheckBox("将两条模板设为新图像的默认值");
    private final JButton apply = new JButton("应用");
    private final long now = System.currentTimeMillis();
    private Naming draft;

    static Naming defaults(Preferences prefs) {
        try {
            return new Naming("", "", "", "", "", prefs.get("recordPattern", Naming.DEFAULT_RECORD),
                    prefs.get("filePattern", Naming.DEFAULT_FILE));
        } catch (IllegalArgumentException invalid) { return Naming.DEFAULT; }
    }

    NamingDialog(MainFrame app) {
        super(app, "命名设置", true);
        this.app = app;
        library = new NamingPresets(app.prefs);
        Naming n = app.naming;
        project = field("project", n.project);
        sample = field("sample", n.sample);
        condition = field("condition", n.condition);
        edge = field("edgeRegion", n.edgeRegion);
        card = field("cardRegion", n.cardRegion);
        record = field("recordPattern", n.recordPattern);
        file = field("filePattern", n.filePattern);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(new EmptyBorder(16, 20, 16, 20));
        root.setBackground(Theme.bg());
        JPanel header = panel(new BorderLayout(12, 0));
        header.add(heading("当前分析"), BorderLayout.WEST);
        JLabel image = Widgets.muted(app.imageName());
        image.putClientProperty("html.disable", true);
        image.setHorizontalAlignment(SwingConstants.RIGHT);
        image.setBorder(new EmptyBorder(0,0,0,8));
        if (app.imageName() != null) image.setToolTipText("<html>" + MainFrame.esc(app.imageName()) + "</html>");
        header.add(image);
        root.add(header, BorderLayout.NORTH);
        JPanel form = panel(new GridBagLayout());
        Widgets.Card fields = new Widgets.Card(new GridBagLayout());
        row(fields, 0, "项目", project, null, null);
        row(fields, 1, "样品", sample, "条件", condition);
        row(fields, 2, "刃边区域", edge, "线对卡区域", card);
        JButton fromFile = new JButton("取图像名");
        fromFile.addActionListener(e -> sample.setText(Naming.stem(app.imageName())));
        JButton clear = new JButton("清空字段");
        clear.addActionListener(e -> {
            for (JTextField t : new JTextField[]{project,sample,condition,edge,card}) t.setText("");
        });
        JPanel tools = panel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        tools.add(fromFile);
        tools.add(clear);
        put(fields, Widgets.muted("字段可留空。已保存的记录和原图不变。"), 0, 3, 2, 1);
        put(fields, tools, 2, 3, 2, 0);
        put(form, fields, 0, 0, 1, 1);

        Widgets.Card rules = new Widgets.Card(new GridBagLayout());
        JPanel presets = panel(new BorderLayout());
        presets.add(Widgets.title("自动命名"), BorderLayout.WEST);
        JButton preset = new JButton("命名预设", Icons.get("chevron", 12, null));
        preset.setHorizontalTextPosition(SwingConstants.LEFT);
        preset.addActionListener(e -> presetMenu().show(preset, 0, preset.getHeight()));
        presets.add(preset, BorderLayout.EAST);
        put(rules, presets, 0, 0, 4, 1);
        row(rules, 1, "对比记录", pattern(record, Naming.Target.RECORD), null, null);
        row(rules, 2, "导出文件", pattern(file, Naming.Target.FILE), null, null);
        put(rules, Widgets.muted("标识 = 样品（未填时用图像名）＋ 条件。文件类型和扩展名自动补全。"), 0, 3, 4, 1);
        put(form, rules, 0, 1, 1, 1);

        Widgets.Card preview = new Widgets.Card(new GridBagLayout());
        put(preview, Widgets.title("名称预览"), 0, 0, 4, 1);
        row(preview, 1, "下条记录", legend, null, null);
        row(preview, 2, "刃边数据", csv, null, null);
        row(preview, 3, "线对卡图", png, null, null);
        put(form, preview, 0, 2, 1, 1);
        root.add(form);
        JPanel bottom = panel(new BorderLayout(8, 4));
        error.setForeground(Theme.errFg());
        bottom.add(error, BorderLayout.NORTH);
        remember.setOpaque(false);
        remember.setToolTipText("只记住命名规则。打开新图像时清空项目、样品、条件和区域。");
        bottom.add(remember, BorderLayout.WEST);
        bottom.add(actions(this, apply), BorderLayout.EAST);
        apply.addActionListener(e -> {
            preview();
            if (draft == null) return;
            try { library.apply(); }
            catch (IllegalArgumentException conflict) {
                JOptionPane.showMessageDialog(this, conflict.getMessage(), "预设未保存", JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (remember.isSelected()) {
                app.prefs.put("recordPattern", draft.recordPattern);
                app.prefs.put("filePattern", draft.filePattern);
            }
            app.setNaming(draft);
            dispose();
        });
        root.add(bottom, BorderLayout.SOUTH);
        for (JTextField t : new JTextField[]{project,sample,condition,edge,card,record,file}) watch(t, this::preview);
        preview();
        present(this, root, 690);
    }

    private void templates(String r, String f) { record.setText(r); file.setText(f); }

    private static JMenuItem action(String title, Runnable task) {
        JMenuItem item = new JMenuItem();
        item.putClientProperty("html.disable", true);
        item.setText(title);
        item.addActionListener(e -> task.run());
        return item;
    }

    private void load(Naming rule) { templates(rule.recordPattern, rule.filePattern); }

    JPopupMenu presetMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(action("标准", () -> load(Naming.DEFAULT)));
        menu.add(action("按样品与条件", () -> templates("{标识} · {方向} · {序号}", "{项目}_{标识}_{方向}_{类型}")));
        menu.add(action("按来源与帧", () -> templates("{图像} · {帧} · {序号}", "{图像}_{帧}_{类型}")));
        menu.add(action("按采集区域", () -> templates("{区域} · {方向} · {序号}", "{日期}_{标识}_{区域}_{类型}")));
        menu.add(action("我的默认模板", () -> load(defaults(app.prefs))));
        menu.addSeparator();
        if (!library.names().isEmpty()) {
            menu.add(action("应用自定义预设…", () -> choosePreset(false)));
        }
        menu.add(action("存为预设…", this::savePreset)).setEnabled(draft != null && !library.damaged());
        if (!library.names().isEmpty()) menu.add(action("删除预设…", () -> choosePreset(true)));
        return menu;
    }

    private void choosePreset(boolean remove) {
        JComboBox<String> list = new JComboBox<>(library.names().toArray(new String[0]));
        DefaultListCellRenderer plain = new DefaultListCellRenderer();
        plain.putClientProperty("html.disable", true);
        list.setRenderer(plain);
        String verb = remove ? "删除" : "应用";
        if (JOptionPane.showOptionDialog(this, list, verb + "自定义预设", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, new String[]{verb,"取消"},"取消") != 0) return;
        String name = (String) list.getSelectedItem();
        if (remove) { library.remove(name); preview(); }
        else load(library.get(name));
    }

    private void savePreset() {
        String name = JOptionPane.showInputDialog(this, "预设名称", "存为预设", JOptionPane.PLAIN_MESSAGE);
        if (name == null) return;
        try {
            name = NamingPresets.normalize(name);
            if (library.existing(name) != null && JOptionPane.showConfirmDialog(this,
                    "已有同名预设，覆盖两条模板？", "更新预设", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            library.put(name, draft);
            preview();
        } catch (IllegalArgumentException invalid) {
            JOptionPane.showMessageDialog(this, invalid.getMessage(), "预设未保存", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void preview() {
        try {
            Naming n = new Naming(project.getText(), sample.getText(), condition.getText(), edge.getText(),
                    card.getText(), record.getText(), file.getText());
            for (String field : new String[]{n.project,n.sample,n.condition,n.edgeRegion,n.cardRegion})
                if (field.length() > 512) throw new IllegalArgumentException("单个字段最多 512 个字符");
            String next = app.edge.nextName(n, now);
            show(legend, next);
            show(csv, app.context(n, false, now).file(n.filePattern, "MTF", ".csv"));
            show(png, app.context(n, true, now).file(n.filePattern, "CTF", ".png"));
            error.setForeground(library.damaged() ? Theme.errFg() : Theme.muted());
            error.setText(library.damaged() ? "本机预设读取失败，已保留原数据" :
                    library.changed() ? "点击「应用」保存预设更改，取消将放弃更改" : " ");
            draft = n;
        } catch (IllegalArgumentException ex) {
            draft = null;
            error.setForeground(Theme.errFg());
            error.setText(ex.getMessage());
            for (JLabel label : new JLabel[]{legend,csv,png}) show(label, "—");
        }
        apply.setEnabled(draft != null);
    }

    private static JLabel value() {
        JLabel v = new JLabel();
        v.putClientProperty("html.disable", true);
        v.setFont(Theme.font(Font.BOLD, 13));
        v.setPreferredSize(new Dimension(280, 18));
        v.setMinimumSize(new Dimension(30, 18));
        return v;
    }

    private static void show(JLabel label, String text) {
        label.setText(text);
        label.setToolTipText("<html>" + MainFrame.esc(text) + "</html>");
    }

    static JPanel pattern(JTextField text, Naming.Target target) {
        JPanel p = panel(new BorderLayout(6,0));
        p.add(text);
        JButton insert = new JButton("插入字段");
        insert.addActionListener(e -> {
            JPopupMenu menu = new JPopupMenu();
            for (String token : Naming.tokens(target)) {
                JMenuItem item = new JMenuItem(token);
                item.addActionListener(a -> {
                    text.replaceSelection("{" + token + "}");
                    text.requestFocusInWindow();
                });
                menu.add(item);
            }
            menu.show(insert, 0, insert.getHeight());
        });
        p.add(insert, BorderLayout.EAST);
        return p;
    }

    static JPanel panel(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    static JLabel heading(String text) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.font(Font.BOLD, 17));
        return label;
    }

    static JTextField field(String id, String text) {
        JTextField t = new JTextField(text, 12);
        t.setName(id);
        t.getAccessibleContext().setAccessibleName(id);
        return t;
    }

    static void put(JPanel p, Component c, int x, int y, int span, double weight) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = x;
        g.gridy = y;
        g.gridwidth = span;
        g.weightx = weight;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(4, x == 2 ? 12 : 0, 4, (x == 0 || x == 2) && span == 1 ? 12 : 0);
        p.add(c, g);
    }

    static void row(JPanel p, int y, String left, JComponent a, String right, JComponent b) {
        JLabel label = new JLabel(left);
        label.setLabelFor(a);
        put(p, label, 0, y, 1, 0);
        put(p, a, 1, y, b == null ? 3 : 1, 1);
        if (b != null) {
            JLabel other = new JLabel(right);
            other.setLabelFor(b);
            put(p, other, 2, y, 1, 0);
            put(p, b, 3, y, 1, 1);
        }
    }

    static JPanel actions(JDialog dialog, JButton apply) {
        JPanel buttons = panel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton cancel = new JButton("取消");
        cancel.addActionListener(e -> dialog.dispose());
        buttons.add(cancel);
        buttons.add(apply);
        dialog.getRootPane().setDefaultButton(apply);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        return buttons;
    }

    static void present(JDialog dialog, JPanel root, int width) {
        dialog.setContentPane(root);
        dialog.pack();
        Rectangle bounds = dialog.getOwner().getGraphicsConfiguration().getBounds();
        Insets in = Toolkit.getDefaultToolkit().getScreenInsets(dialog.getOwner().getGraphicsConfiguration());
        int w = Math.min(width, bounds.width - in.left - in.right - 28);
        int h = Math.min(dialog.getHeight(), bounds.height - in.top - in.bottom - 28);
        if (dialog.getHeight() > h) {
            JScrollPane scroll = new JScrollPane(root);
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            scroll.setBorder(null);
            dialog.setContentPane(scroll);
            root.setPreferredSize(new Dimension(w - 48, root.getPreferredSize().height));
        }
        dialog.setSize(w, h);
        dialog.setMinimumSize(new Dimension(Math.min(630, w), Math.min(490, h)));
        dialog.setLocationRelativeTo(dialog.getOwner());
        dialog.validate();
    }

    static void watch(JTextField text, Runnable update) {
        text.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) { update.run(); }
            public void removeUpdate(DocumentEvent e) { update.run(); }
            public void insertUpdate(DocumentEvent e) { update.run(); }
        });
    }
}
