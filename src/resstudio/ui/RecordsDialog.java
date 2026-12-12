package resstudio.ui;

import resstudio.core.Measurement;
import resstudio.core.Naming;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import static resstudio.ui.NamingDialog.*;

/** One edit transaction for a comparison. A row keeps its model index across sorting and filtering. */
final class RecordsDialog extends JDialog {
    private final List<Measurement> original;
    private final List<Measurement> draft = new ArrayList<>();
    private final Deque<List<Measurement>> history = new ArrayDeque<>();
    private final JTextField search = field("filter", ""), template, find = field("find", ""),
            replace = field("replace", ""), value = field("value", "");
    private final JSpinner number = new JSpinner(new SpinnerNumberModel(1, 0, 999999, 1));
    private final JComboBox<String> operation = new JComboBox<>(new String[]{
            "按模板命名", "查找替换", "设置项目", "设置样品", "设置条件", "设置区域"});
    private final JLabel counts = Widgets.muted(" "), state = Widgets.muted(" ");
    private final JButton undo = new JButton("撤销"), apply = new JButton("应用更改"), preview = new JButton("生成预览");
    private final Data model = new Data();
    private final JTable table = new JTable(model);
    private final TableRowSorter<Data> sorter;
    boolean applied;

    RecordsDialog(MainFrame app, List<Measurement> saved, Measurement focus) {
        super(app, "管理对比记录", true);
        original = new ArrayList<>(saved);
        for (Measurement m : original) draft.add(m.snapshot());
        sorter = new TableRowSorter<>(model);
        sorter.setComparator(8, Comparator.comparingInt(v -> frameOrder(v.toString())));
        template = field("batchPattern", app.naming.recordPattern);
        search.putClientProperty("JTextField.placeholderText", "搜索名称、样品、区域或来源");
        value.putClientProperty("JTextField.placeholderText", "填写新值，留空可清除");
        find.putClientProperty("JTextField.placeholderText", "查找文字");
        replace.putClientProperty("JTextField.placeholderText", "替换为");
        JPanel root = new JPanel(new BorderLayout(0,12));
        root.setBorder(new EmptyBorder(16,18,16,18));
        root.setBackground(Theme.bg());
        JPanel top = panel(new BorderLayout(16,0));
        top.add(heading("对比记录"), BorderLayout.WEST);
        top.add(search);
        JButton all = new JButton("全选当前结果");
        all.addActionListener(e -> table.selectAll());
        JPanel selection = panel(new FlowLayout(FlowLayout.RIGHT,10,0));
        selection.add(counts);
        selection.add(all);
        top.add(selection, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);

        table.setName("records");
        table.setRowHeight(30);
        table.setRowSorter(sorter);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getTableHeader().setReorderingAllowed(false);
        int[] widths = {262,92,86,68,84,126,128,62,46};
        for (int i=0; i<widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            { putClientProperty("html.disable", true); }
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean selected,
                                                                     boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, v, selected, focus, row, col);
                int i = table.convertRowIndexToModel(row);
                boolean changed = col < 5 && !Objects.equals(v, get(original.get(i), col));
                setForeground(selected ? t.getSelectionForeground() : changed ? Theme.accent() :
                        col >= 5 ? Theme.muted() : Theme.text());
                setFont(Theme.font(changed ? Font.BOLD : Font.PLAIN, 13));
                setToolTipText("<html>" + MainFrame.esc(String.valueOf(v)) + "</html>");
                return this;
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) refresh(); });
        // A click on Apply must commit the very first in-place edit as well.
        table.addPropertyChangeListener("tableCellEditor", e -> {
            if (table.isEditing()) apply.setEnabled(true);
            else refresh();
        });
        watch(search, () -> {
            finishEditing();
            String term = Naming.key(search.getText());
            table.clearSelection();
            sorter.setRowFilter(new RowFilter<Data,Integer>() {
                public boolean include(Entry<? extends Data,? extends Integer> e) {
                    for (int c = 0; c < e.getValueCount(); c++)
                        if (Naming.key(e.getStringValue(c)).contains(term)) return true;
                    return false;
                }
            });
            refresh();
        });
        JPanel center = panel(new BorderLayout(0,8));
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(860,254));
        center.add(scroll);
        center.add(selectionHint, BorderLayout.SOUTH);
        root.add(center);
        JPanel bottom = panel(new BorderLayout(0,12));
        Widgets.Card batch = new Widgets.Card(new BorderLayout(10,0));
        batch.add(operation, BorderLayout.WEST);
        CardLayout layout = new CardLayout();
        JPanel modes = panel(layout);
        JPanel pattern = panel(new BorderLayout(8,0));
        pattern.add(pattern(template, Naming.Target.BATCH));
        JPanel start = panel(new FlowLayout(FlowLayout.RIGHT,5,0));
        start.add(new JLabel("起始序号"));
        start.add(number);
        pattern.add(start, BorderLayout.EAST);
        JPanel change = panel(new GridLayout(1,2,8,0));
        change.add(find);
        change.add(replace);
        modes.add(pattern, "pattern");
        modes.add(change, "replace");
        modes.add(value, "field");
        batch.add(modes);
        operation.addActionListener(e -> {
            int code = operation.getSelectedIndex();
            layout.show(modes, code == 0 ? "pattern" : code == 1 ? "replace" : "field");
            value.setText("");
        });
        preview.addActionListener(e -> preview());
        batch.add(preview, BorderLayout.EAST);
        bottom.add(batch, BorderLayout.NORTH);
        JPanel footer = panel(new BorderLayout(10,0));
        undo.addActionListener(e -> undo());
        footer.add(undo, BorderLayout.WEST);
        footer.add(state);
        footer.add(actions(this, apply), BorderLayout.EAST);
        apply.addActionListener(e -> commit());
        bottom.add(footer, BorderLayout.SOUTH);
        root.add(bottom, BorderLayout.SOUTH);
        getRootPane().registerKeyboardAction(e -> undo(), KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Enter in a batch field previews, never commits a stale set of rows.
        getRootPane().setDefaultButton(null);
        apply.putClientProperty("JButton.buttonType", "roundRect");
        for (JTextField t : new JTextField[]{template, find, replace, value}) t.addActionListener(e -> preview());
        if (focus != null && saved.contains(focus)) {
            int row = saved.indexOf(focus);
            table.setRowSelectionInterval(row,row);
            SwingUtilities.invokeLater(() -> {
                table.scrollRectToVisible(table.getCellRect(row,0,true));
                if (table.editCellAt(row,0) && table.getEditorComponent() instanceof JTextField) {
                    JTextField t = (JTextField)table.getEditorComponent();
                    t.requestFocusInWindow();
                    t.selectAll();
                }
            });
        }
        refresh();
        present(this, root, 1010);
    }

    private static String get(Measurement m, int col) {
        switch (col) {
            case 0: return m.name;
            case 1: return m.sample;
            case 2: return m.condition;
            case 3: return m.region;
            case 4: return m.project;
            case 5: return m.name;
            case 6: return m.imageName == null ? "" : m.imageName;
            case 7: return Naming.Context.direction(m.result);
            default: return m.sourceFrame == 0 ? "平均" : m.sourceFrame < 0 ? "—" : String.valueOf(m.sourceFrame);
        }
    }

    private static void set(Measurement m, int col, String s) {
        switch (col) {
            case 0: m.name = s; break;
            case 1: m.sample = s; break;
            case 2: m.condition = s; break;
            case 3: m.region = s; break;
            case 4: m.project = s; break;
            default: throw new IllegalArgumentException();
        }
    }

    private final class Data extends AbstractTableModel {
        final String[] headers = {"记录名称", "样品", "条件", "区域", "项目", "原始记录名", "来源图像", "方向", "帧"};
        public int getColumnCount() { return headers.length; }
        public String getColumnName(int col) { return headers[col]; }
        public int getRowCount() { return draft.size(); }
        public Object getValueAt(int row, int col) { return get((col == 5 ? original : draft).get(row), col); }
        public boolean isCellEditable(int row, int col) { return col < 5; }
        public void setValueAt(Object v, int row, int col) {
            String s = Naming.label(Objects.toString(v, ""));
            if (Objects.equals(s, getValueAt(row, col))) return;
            remember();
            set(draft.get(row), col, s);
            fireTableCellUpdated(row, col);
            refresh();
        }
    }

    private void finishEditing() {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
    }

    private static int frameOrder(String text) {
        if ("平均".equals(text)) return 0;
        if ("—".equals(text)) return -1;
        return Integer.parseInt(text);
    }

    private void remember() {
        List<Measurement> previous = new ArrayList<>();
        for (Measurement m : draft) previous.add(m.snapshot());
        history.push(previous);
        if (history.size() > 30) history.removeLast();
    }

    private void undo() {
        finishEditing();
        if (history.isEmpty()) return;
        draft.clear();
        draft.addAll(history.pop());
        model.fireTableRowsUpdated(0, draft.size()-1);
        refresh();
    }

    private void error(String message) {
        state.setForeground(Theme.errFg());
        state.setText(message);
        apply.setEnabled(false);
    }

    private void preview() {
        finishEditing();
        int[] visible = table.getSelectedRows();
        if (visible.length == 0) return;
        int op = operation.getSelectedIndex();
        int column = new int[]{0,0,4,1,2,3}[op];
        try {
            if (op == 0) number.commitEdit();
            if (op == 1 && find.getText().isEmpty()) throw new IllegalArgumentException("请输入要查找的文字");
            long start = ((Number)number.getValue()).longValue();
            Map<Integer,String> changes = new LinkedHashMap<>();
            for (int row : visible) {
                int i = table.convertRowIndexToModel(row);
                Measurement m = draft.get(i);
                String s = op == 0 ? Naming.Context.of(m).record(template.getText(), start++, m.name)
                        : op == 1 ? Naming.label(m.name.replace(find.getText(), replace.getText())) : Naming.label(value.getText());
                if (!get(m, column).equals(s)) changes.put(i, s);
            }
            if (!changes.isEmpty()) {
                remember();
                changes.forEach((i,s) -> set(draft.get(i), column, s));
                model.fireTableRowsUpdated(0,draft.size()-1);
            }
            refresh();
        } catch (java.text.ParseException ex) { error("请输入有效的起始序号"); }
        catch (IllegalArgumentException ex) { error(ex.getMessage()); }
    }

    private final JLabel selectionHint = Widgets.muted(" ");

    private void refresh() {
        counts.setText("已选 " + table.getSelectedRowCount() + " / " + table.getRowCount());
        String hint = "双击前五列编辑 · 按显示顺序编号 · 粗体表示待应用的更改";
        if (table.getSelectedRowCount() == 1) {
            int row = table.convertRowIndexToModel(table.getSelectedRow());
            String before = original.get(row).name, after = draft.get(row).name;
            hint = before.equals(after) ? "记录名  " + after : "名称预览  " + before + "   →   " + after;
        }
        selectionHint.setText(hint);
        selectionHint.setToolTipText("<html>" + MainFrame.esc(hint) + "</html>");
        preview.setEnabled(table.getSelectedRowCount() > 0);
        undo.setEnabled(!history.isEmpty());
        int count = 0;
        Set<String> names = new HashSet<>();
        for (int i = 0; i < draft.size(); i++) {
            Measurement row = draft.get(i);
            if (row.name.trim().isEmpty()) { error("第 " + (i+1) + " 条记录缺少名称"); return; }
            if (!names.add(Naming.key(row.name))) { error("名称重复，请修改或在模板中加入 {序号}"); return; }
            boolean edited = false;
            for (int col = 0; col < 5; col++) {
                if (!Objects.equals(get(row,col), get(original.get(i),col))) {
                    if (get(row,col).length() > 512) { error("字段过长，请缩短至 512 个字符内"); return; }
                    edited = true;
                }
            }
            if (edited) count++;
        }
        state.setText(count == 0 ? "尚未修改" : count + " 条记录待应用");
        state.setForeground(count == 0 ? Theme.muted() : Theme.accent());
        apply.setEnabled(count > 0);
    }

    private void commit() {
        finishEditing();
        refresh();
        if (!apply.isEnabled()) return;
        for (int i = 0; i < draft.size(); i++) {
            Measurement m = original.get(i);
            m.name = draft.get(i).name;
            m.setLabels(draft.get(i).labels());
        }
        applied = true;
        dispose();
    }
}
