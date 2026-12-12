package resstudio.ui;

import resstudio.io.*;
import resstudio.core.MTFResult;
import resstudio.core.Progress;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;

final class BatchDialog extends JDialog {
    final MainFrame app;
    RoiPlan plan;
    private final JTextArea description=new JTextArea(3,30);
    private final JLabel status=Widgets.muted("");
    private final JCheckBox common=new JCheckBox("放大倍率已核对，统一使用方案标定");
    private final JButton save=new JButton("保存方案…"), run=Widgets.primary("分析并导出 ZIP…", "export");
    private final JButton inspect=new JButton("检查输入"), remove=new JButton("移除所选");
    private final JCheckBox issues=new JCheckBox("仅看跳过和失败");
    private final List<File> files=new ArrayList<>();
    private final Set<File> paths=new HashSet<>();
    private final DefaultTableModel model=new DefaultTableModel(new String[]{"图像","状态","读数","说明"},0){
        public boolean isCellEditable(int r,int c){return false;}
    };
    private final JTable table=new JTable(model);
    private final TableRowSorter<DefaultTableModel> sorter=new TableRowSorter<>(model);

    static RoiPlan current(MainFrame app) {
        if (app.img==null) return null;
        boolean card=app.activeMode()==app.lp;
        MTFResult edge=app.edge.currentResult();
        if(card?app.lp.result()==null || app.lp.result().groups.isEmpty():edge==null)return null;
        return RoiPlan.create(app.img,card,card?app.lp.captureState(false):app.edge.captureState(true),
                app.pixelUnconfirmed()?0:app.pixelMm(),app.pixelAspect(),app.lpViewTransform().angleDeg,
                !card&&edge.horizontalEdge,card&&app.lp.result().profile.alongX);
    }

    BatchDialog(MainFrame app){
        super(app,"批量分析",true);
        this.app=app;
        JPanel root=new JPanel(new BorderLayout(0,12));
        root.setBorder(new EmptyBorder(18,20,16,20));
        JPanel top=new JPanel(new BorderLayout(0,10));
        JPanel head=new JPanel(new BorderLayout());
        head.add(NamingDialog.heading("ROI 方案"),BorderLayout.WEST);
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        JButton open=new JButton("载入方案…");
        open.addActionListener(e->openPlan());
        save.addActionListener(e->savePlan());
        buttons.add(open);buttons.add(save);
        head.add(buttons,BorderLayout.EAST);
        top.add(head,BorderLayout.NORTH);
        Widgets.Card info=new Widgets.Card(new BorderLayout(0,6));
        description.setEditable(false);
        description.setOpaque(false);
        description.setFont(Theme.font(Font.PLAIN,14));
        description.setBorder(null);
        description.setLineWrap(true);
        info.add(description,BorderLayout.NORTH);
        common.setOpaque(false);
        common.addActionListener(e->invalidateResults());
        common.setToolTipText("默认逐图读取标定。文件标定与统一值冲突时跳过该图。");
        info.add(common);
        top.add(info);
        JPanel tools=new JPanel(new BorderLayout());
        JPanel choices=new JPanel(new FlowLayout(FlowLayout.LEFT,5,0));
        JButton add=new JButton("添加图像…"),folder=new JButton("添加文件夹…");
        add.addActionListener(e->choose(false));
        folder.addActionListener(e->choose(true));
        folder.setToolTipText("仅添加该文件夹内的图像");
        remove.addActionListener(e->removeSelected());
        choices.add(add);choices.add(folder);choices.add(remove);
        issues.setToolTipText("仅筛选列表，检查和导出仍处理所有图像");
        issues.addActionListener(e->filter());
        tools.add(choices);
        tools.add(issues,BorderLayout.EAST);
        top.add(tools,BorderLayout.SOUTH);
        root.add(top,BorderLayout.NORTH);

        table.setName("batch.inputs");
        table.setRowSorter(sorter);
        sorter.setSortable(2,false); // mixed metrics and units
        table.getTableHeader().setReorderingAllowed(false);
        table.setRowHeight(30);
        table.setFillsViewportHeight(true);
        table.getSelectionModel().addListSelectionListener(e->remove.setEnabled(table.getSelectedRowCount()>0));
        int[] widths={218,69,173,300};
        for(int i=0;i<4;i++)table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.setDefaultRenderer(Object.class,new DefaultTableCellRenderer(){
            {putClientProperty("html.disable",true);}
            public Component getTableCellRendererComponent(JTable t,Object v,boolean selected,boolean focus,int r,int c){
                super.getTableCellRendererComponent(t,v,selected,focus,r,c);
                int index=t.convertRowIndexToModel(r);
                if(!selected) {
                    Color color=t.getForeground();
                    if(c==1) {
                        if ("失败".equals(v)) color=Theme.errFg();
                        else if ("跳过".equals(v)) color=Theme.warnFg();
                        else if ("待测".equals(v)) color=Theme.muted();
                        else color=Theme.accent();
                    }
                    setForeground(color);
                }
                setBorder(new EmptyBorder(0,7,0,5));
                setToolTipText("<html>"+MainFrame.esc(c==0?files.get(index).getPath():String.valueOf(v))+"</html>");
                return this;
            }
        });
        JScrollPane scroll=new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(760,224));
        root.add(scroll);
        TransferHandler drop=new TransferHandler(){
            public boolean canImport(TransferSupport s){return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor);}
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport s){
                if(!canImport(s))return false;
                try{
                    List<File> input=new ArrayList<>((List<File>)s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor));
                    SwingUtilities.invokeLater(()->{if(isShowing())addInputs(input);});
                    return true;
                }catch(Exception ex){return false;}
            }
        };
        root.setTransferHandler(drop);
        table.setTransferHandler(drop);
        scroll.setTransferHandler(drop);
        JPanel bottom=new JPanel(new BorderLayout(0,8));
        bottom.add(Widgets.muted("检查尺寸、通道、帧和标定。请另行核对图像对齐情况。线对卡逐图自动分组。"),BorderLayout.NORTH);
        bottom.add(status);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        JButton close=new JButton("关闭");
        close.addActionListener(e->dispose());
        actions.add(close);actions.add(inspect);actions.add(run);
        inspect.addActionListener(e->runBatch(true));
        inspect.setToolTipText("仅读取并核对图像，不计算曲线，不写文件");
        run.addActionListener(e->runBatch(false));
        run.setFocusable(true);
        bottom.add(actions,BorderLayout.EAST);
        root.add(bottom,BorderLayout.SOUTH);
        try{setPlan(current(app));}
        catch(IllegalArgumentException ex){setPlan(null);description.setText(ex.getMessage());}
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        NamingDialog.present(this,root,900);
    }

    void setPlan(RoiPlan p){
        plan=p;
        description.setText(p==null?"载入 ROI 方案，或先在主窗口完成一次测量。":p.description());
        common.setSelected(false);
        common.setEnabled(p!=null && p.pitch>0);
        save.setEnabled(p!=null);
        invalidateResults();
    }

    private void invalidateResults(){
        for(int row=0;row<model.getRowCount();row++){
            model.setValueAt("待测",row,1);
            model.setValueAt("—",row,2);
            model.setValueAt("",row,3);
        }
        issues.setSelected(false);
        filter();
    }

    private void filter(){
        sorter.setRowFilter(!issues.isSelected()?null:new RowFilter<DefaultTableModel,Integer>() {
            public boolean include(Entry<? extends DefaultTableModel,? extends Integer> item) {
                String value=item.getStringValue(1);
                return "跳过".equals(value)||"失败".equals(value);
            }
        });
        update();
    }

    private void update(){
        boolean ready=plan!=null&&!files.isEmpty();
        run.setEnabled(ready);
        inspect.setEnabled(ready);
        remove.setEnabled(table.getSelectedRowCount()>0);
        int ok=0,skipped=0,failed=0,checked=0;
        for(int i=0;i<model.getRowCount();i++){
            String s=(String)model.getValueAt(i,1);
            if ("完成".equals(s)) ok++;
            if ("就绪".equals(s)) checked++;
            if ("跳过".equals(s)) skipped++;
            if ("失败".equals(s)) failed++;
        }
        issues.setEnabled(skipped+failed>0);
        if(!issues.isEnabled()&&issues.isSelected()){
            issues.setSelected(false);
            sorter.setRowFilter(null);
        }
        String msg=files.isEmpty()?"可拖入图像或文件夹":"共 "+files.size()+" 张";
        if(checked>0)msg+="    就绪 "+checked;
        if(ok>0)msg+="    完成 "+ok;
        if(skipped>0)msg+="    跳过 "+skipped;
        if(failed>0)msg+="    失败 "+failed;
        status.setText(msg);
        status.setToolTipText(msg);
        run.setText(issues.isSelected()?"分析并导出全部…":"分析并导出 ZIP…");
    }

    private void removeSelected(){
        int[] sel=table.getSelectedRows();
        for(int i=0;i<sel.length;i++)sel[i]=table.convertRowIndexToModel(sel[i]);
        Arrays.sort(sel);
        table.clearSelection();
        for(int i=sel.length-1;i>=0;i--){
            paths.remove(files.remove(sel[i]));
            model.removeRow(sel[i]);
        }
        update();
    }

    private JFileChooser chooser(){return new JFileChooser(app.prefs.get("lastDir",System.getProperty("user.home")));}
    private void openPlan(){
        JFileChooser fc=chooser();
        fc.setFileFilter(new FileNameExtensionFilter("ROI 方案 (*.rsroi)","rsroi"));
        if(fc.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)try{setPlan(RoiPlan.read(fc.getSelectedFile()));}
        catch(Exception ex){error(ex);}
    }
    private void savePlan(){
        File f=app.chooseSave("保存 ROI 方案",plan.card?"线对测量.rsroi":"刃边测量.rsroi",".rsroi");
        if(f!=null)try{plan.write(f);status.setText("方案已保存");}catch(IOException ex){error(ex);}
    }
    private void choose(boolean directory){
        JFileChooser fc=chooser();
        if(directory)fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        else{
            fc.setMultiSelectionEnabled(true);
            fc.setFileFilter(new FileNameExtensionFilter("图像文件","tif","tiff","png","bmp","jpg","jpeg","dcm","dicom"));
        }
        if(fc.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        addInputs(directory?Collections.singletonList(fc.getSelectedFile()):Arrays.asList(fc.getSelectedFiles()));
    }

    static List<File> expand(List<File> inputs,Progress progress) {
        List<File> expanded=new ArrayList<>();
        for (File item:inputs) {
            progress.step(-1,"读取文件列表 · "+item.getName());
            Progress.check();
            if (!item.isDirectory()) {expanded.add(item);continue;}
            File[] images=item.listFiles(f->{Progress.check();return BatchRun.supports(f)&&f.isFile();});
            if(images==null){expanded.add(item);continue;}
            Arrays.sort(images);
            Collections.addAll(expanded,images);
        }
        return expanded;
    }

    void addInputs(List<File> input){
        try{
            List<File> items=WorkDialog.run(this,"添加图像",p->expand(input,p));
            int before=files.size();
            for(File f:items)append(f);
            issues.setSelected(false);
            filter();
            if(items.isEmpty())status.setText("未找到支持的图像");
            else if(before==files.size())status.setText("所选文件已在列表中");
        }catch(CancellationException ex){status.setText("已取消添加");}
        catch(Exception ex){error(ex);}
    }

    private void append(File file){
        File path=ProjectIO.normalized(file);
        if(paths.add(path)){
            files.add(path);
            model.addRow(new Object[]{path.getName(),"待测","—",""});
        }
    }

    private void error(Exception e){JOptionPane.showMessageDialog(this,e.getMessage(),"批量分析",JOptionPane.WARNING_MESSAGE);}

    static String reading(boolean card,String[] row){
        if(!"完成".equals(row[2]))return "—";
        if(card)return row[8].isEmpty() || "—".equals(row[8]) ? "—" : row[8]+" "+row[6];
        if(row[7].isEmpty())return "未找到 MTF20 交点";
        String value=new java.math.BigDecimal(row[7]).round(new java.math.MathContext(5)).stripTrailingZeros().toPlainString();
        return "MTF20 "+value+" "+row[6];
    }
    static String explanation(boolean card,String[] row){
        if(card || !"完成".equals(row[2]) || "直接测量".equals(row[9]))return row[10];
        return row[10].isEmpty()?row[9]:row[9]+" · "+row[10];
    }

    void presentResults(BatchRun.Summary s) {
        table.clearSelection();
        for(int i=0;i<s.rows.size();i++){
            String[] r=s.rows.get(i);
            model.setValueAt(r[2],i,1);
            model.setValueAt(reading(plan.card,r),i,2);
            model.setValueAt(explanation(plan.card,r),i,3);
        }
        issues.setSelected(false);
        filter();
    }

    private void runBatch(boolean checkOnly){
        File target=checkOnly?null:app.chooseSave("保存批量结果","批量测量.zip",".zip");
        if(!checkOnly && target==null)return;
        final boolean use=common.isSelected();
        List<File> inputs=new ArrayList<>(files);
        try {
            BatchRun.Summary s=WorkDialog.run(this,checkOnly?"检查输入":"批量分析",
                    p->checkOnly?BatchRun.inspect(inputs,plan,use,p)
                            :BatchRun.run(target,inputs,plan,use,MainFrame.APP+" "+MainFrame.VERSION,p));
            presentResults(s);
            if(!checkOnly)app.setStatus(s.counts()+"   |   "+target.getName());
        }catch(CancellationException ex){status.setText(checkOnly?"检查已取消":"已取消，未替换输出");}
        catch(Exception ex){error(ex);}
    }
}
