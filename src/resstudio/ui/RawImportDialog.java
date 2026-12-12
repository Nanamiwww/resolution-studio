package resstudio.ui;

import resstudio.io.ImageOpener;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeListener;
import java.awt.*;
import java.io.File;
import java.util.prefs.Preferences;

/** Asks for the layout of a headerless raw file (common for flat-panel X-ray detectors). */
public class RawImportDialog extends JDialog {
    private final JSpinner wSp, hSp, offSp, framesSp;
    private final JComboBox<String> type;
    private final JComboBox<String> order;
    private final JTextArea check;
    private final long fileSize;
    private JButton okB;
    private boolean ok;
    private static final Preferences P = Preferences.userRoot().node("resstudio/raw");

    public RawImportDialog(Window owner, File f) {
        super(owner, "导入 RAW 数据", ModalityType.APPLICATION_MODAL);
        fileSize = f.length();
        wSp = new JSpinner(new SpinnerNumberModel(P.getInt("w", 1024), 1, 100000, 1));
        hSp = new JSpinner(new SpinnerNumberModel(P.getInt("h", 1024), 1, 100000, 1));
        offSp = new JSpinner(new SpinnerNumberModel(P.getInt("off", 0), 0, Integer.MAX_VALUE, 1));
        framesSp = new JSpinner(new SpinnerNumberModel(1, 1, 100000, 1));
        PendingInput.watch(wSp, "宽度", "像素");
        PendingInput.watch(hSp, "高度", "像素");
        PendingInput.watch(offSp, "文件头偏移", "字节");
        PendingInput.watch(framesSp, "帧数", null);
        type = new JComboBox<String>(ImageOpener.RAW_TYPES);
        type.setSelectedIndex(P.getInt("type", 0));
        order = new JComboBox<String>(new String[]{"小端（Intel，Windows 常见）", "大端（Motorola）"});
        order.setSelectedIndex(P.getBoolean("le", true) ? 0 : 1);
        check = new JTextArea(2, 30);
        check.setFont(UIManager.getFont("Label.font"));
        check.setEditable(false);
        check.setOpaque(false);
        check.setFocusable(false);
        check.setLineWrap(true);
        check.setWrapStyleWord(true);
        check.setBorder(null);
        check.getAccessibleContext().setAccessibleName("文件大小核对");

        guessSquare();

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new EmptyBorder(18, 20, 6, 20));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 4, 5, 8);
        c.anchor = GridBagConstraints.WEST;
        int row = 0;
        String name = f.getName();
        String display = name.codePointCount(0,name.length()) <= 32 ? name
                : name.substring(0,name.offsetByCodePoints(0,19)) + "…" + name.substring(name.offsetByCodePoints(name.length(),-12));
        JLabel head = new JLabel("<html><b>" + esc(display) + "</b><br><span style='color:"
                + Theme.hex(Theme.muted()) + "'>" + String.format("%,d", fileSize) + " 字节 · 请核对采集尺寸和数据格式</span></html>");
        head.setToolTipText("<html>" + esc(name) + "</html>");
        c.gridx = 0; c.gridy = row++; c.gridwidth = 2; form.add(head, c);
        c.gridwidth = 1;
        row = addRow(form, c, row, "宽度（像素）", wSp);
        row = addRow(form, c, row, "高度（像素）", hSp);
        row = addRow(form, c, row, "数据类型", type);
        row = addRow(form, c, row, "字节序", order);
        row = addRow(form, c, row, "文件头偏移（字节）", offSp);
        row = addRow(form, c, row, "帧数", framesSp);
        c.gridx = 0; c.gridy = row; c.gridwidth = 2; form.add(check, c);

        okB = Widgets.primary("导入", null);
        JButton cancel = Widgets.button("取消", null);
        okB.addActionListener(e -> importNow());
        cancel.addActionListener(e -> dispose());
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setBorder(new EmptyBorder(8, 20, 16, 20));
        btns.add(cancel); btns.add(okB);
        getRootPane().setDefaultButton(okB);

        ChangeListener cl = e -> validateSize();
        wSp.addChangeListener(cl); hSp.addChangeListener(cl); offSp.addChangeListener(cl); framesSp.addChangeListener(cl);
        // the check follows the typed numbers, not only those applied with Enter
        javax.swing.event.DocumentListener dl = new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { validateSize(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { validateSize(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) {}
        };
        for (JSpinner s : spinners()) PendingInput.field(s).getDocument().addDocumentListener(dl);
        type.addActionListener(e -> { guessFrames(); validateSize(); });

        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(btns, BorderLayout.SOUTH);
        validateSize();
        pack();
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }

    private int addRow(JPanel p, GridBagConstraints c, int row, String label, JComponent comp) {
        c.gridx = 0; c.gridy = row; c.fill = GridBagConstraints.NONE; p.add(new JLabel(label), c);
        c.gridx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        if (comp instanceof JSpinner) ((JSpinner) comp).setPreferredSize(new Dimension(160, 30));
        p.add(comp, c);
        c.weightx = 0;
        return row + 1;
    }

    private int bpp() { return ImageOpener.RAW_BYTES[type.getSelectedIndex()]; }

    private JSpinner[] spinners() { return new JSpinner[]{wSp, hSp, offSp, framesSp}; }

    /** the number in a field: as typed when it can be applied (also without Enter), otherwise the applied one */
    private static long num(JSpinner s) { return PendingInput.typed(s).longValue(); }

    /** if the data fits a square image exactly, propose it */
    private void guessSquare() {
        long px = (fileSize - num(offSp)) / bpp();
        long s = Math.round(Math.sqrt(px));
        if (s * s == px && s > 16) { wSp.setValue((int) s); hSp.setValue((int) s); }
        guessFrames();
    }

    private void guessFrames() {
        long frame = num(wSp) * num(hSp) * bpp();
        long avail = fileSize - num(offSp);
        if (frame > 0 && avail >= frame) {
            PendingInput.discard(framesSp);        // the program's guess replaces a typed frame count
            framesSp.setValue((int) Math.max(1, Math.min(100000, avail / frame)));
        }
    }

    private long need() {
        return ImageOpener.rawBytesNeeded((int) num(wSp), (int) num(hSp), type.getSelectedIndex(), num(offSp), (int) num(framesSp));
    }

    /** the layout fits into the file: a shorter file would be read with zeros for the missing part */
    private boolean fits() { return need() <= fileSize; }

    /**
     * 导入 with the numbers the fields show: typed ones are applied first, as Enter would (the button does not take
     * the focus, so 1.5.1 imported with the numbers from before the typing). Text that is no number stops it.
     */
    private void importNow() {
        for (JSpinner s : spinners()) {
            if (PendingInput.state(s) == PendingInput.INVALID) { PendingInput.complain(this, s, "导入"); return; }
        }
        for (JSpinner s : spinners()) PendingInput.commit(s);
        validateSize();
        if (!fits()) return;
        ok = true;
        save();
        dispose();
    }

    private void validateSize() {
        if (okB != null) for (JSpinner s : spinners()) {
            if (PendingInput.state(s) != PendingInput.INVALID) continue;
            check.setForeground(Theme.errFg());
            check.setText(PendingInput.name(s) + PendingInput.problem(s) + "。请修正后导入，或按 Esc 撤销。");
            okB.setEnabled(true);          // the button then says which field to correct
            okB.setToolTipText(null);
            return;
        }
        long need = need();
        if (need == fileSize) { check.setForeground(Theme.dark ? new Color(0x64D6B3) : new Color(0x006849)); check.setText("文件大小与设置完全吻合"); }
        else if (need < fileSize) { check.setForeground(Theme.warnFg()); check.setText(String.format("读取 %,d 字节，剩余 %,d 字节。请核对帧数和文件尾。", need, fileSize - need)); }
        else {
            check.setForeground(Theme.errFg());
            check.setText(String.format("需 %,d 字节，缺少 %,d 字节。请核对尺寸、类型、偏移和帧数。", need, need - fileSize));
        }
        if (okB != null) {
            okB.setEnabled(need <= fileSize);
            okB.setToolTipText(need <= fileSize ? null : "文件长度不足，无法导入");
        }
    }

    // used by tests
    JButton okButtonForTest() { return okB; }
    JSpinner[] spinnersForTest() { return spinners(); }
    String checkTextForTest() { return check.getText(); }
    void setLayoutForTest(int w, int h, int typeIndex, int offset, int frames) {
        wSp.setValue(w); hSp.setValue(h); type.setSelectedIndex(typeIndex); offSp.setValue(offset); framesSp.setValue(frames);
        validateSize();
    }

    private void save() {
        P.putInt("w", ((Number) wSp.getValue()).intValue());
        P.putInt("h", ((Number) hSp.getValue()).intValue());
        P.putInt("off", ((Number) offSp.getValue()).intValue());
        P.putInt("type", type.getSelectedIndex());
        P.putBoolean("le", order.getSelectedIndex() == 0);
    }

    public boolean isOk() { return ok; }
    public int w() { return ((Number) wSp.getValue()).intValue(); }
    public int h() { return ((Number) hSp.getValue()).intValue(); }
    public long offset() { return ((Number) offSp.getValue()).longValue(); }
    public int frames() { return ((Number) framesSp.getValue()).intValue(); }
    public int typeIndex() { return type.getSelectedIndex(); }
    public boolean littleEndian() { return order.getSelectedIndex() == 0; }
}
