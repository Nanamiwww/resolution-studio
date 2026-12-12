package resstudio.ui;

import resstudio.io.*;
import resstudio.core.MTFResult;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.*;
import java.awt.*;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;

final class BatchDialog extends JDialog {
    final MainFrame app;
    RoiPlan plan;
    private final JTextArea description=new JTextArea(3,30);
    private final JLabel status=Widgets.muted("");
    private final JCheckBox common=new JCheckBox("已核对放大倍率，统一使用方案标定");
    private final JButton save=new JButton("保存方案…"), run=Widgets.primary("分析并导出 ZIP…", "export");
    private final List<File> files=new ArrayList<>();
    private final DefaultTableModel model=new DefaultTableModel(new String[]{"图像","状态","读数","说明"},0){
        public boolean isCellEditable(int r,int c){return false;}
    };
    private final JTable table=new JTable(model);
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
        super(app,"批量分析",true);this.app=app;
        JPanel root=new JPanel(new BorderLayout(0,12));root.setBorder(new EmptyBorder(18,20,16,20));
        JPanel top=new JPanel(new BorderLayout(0,12));
        JPanel head=new JPanel(new BorderLayout());
        head.add(NamingDialog.heading("批量分析"),BorderLayout.WEST);
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        JButton open=new JButton("载入方案…");open.addActionListener(e->openPlan());
        save.addActionListener(e->savePlan());buttons.add(open);buttons.add(save);
        head.add(buttons,BorderLayout.EAST);top.add(head,BorderLayout.NORTH);
        Widgets.Card info=new Widgets.Card(new BorderLayout(0,7));
        description.setEditable(false);description.setOpaque(false);description.setFont(Theme.font(Font.PLAIN,14));
        description.setBorder(null);description.setLineWrap(true);
        info.add(description,BorderLayout.NORTH);
        common.setOpaque(false);common.addActionListener(e->invalidateResults());info.add(common);
        info.add(Widgets.muted("默认按文件读取标定。线对卡逐图自动识别，不沿用手动分组和参照。"),BorderLayout.SOUTH);
        top.add(info);
        JPanel tools=new JPanel(new FlowLayout(FlowLayout.LEFT,6,0));
        JButton add=new JButton("添加图像…"),folder=new JButton("添加文件夹…"),remove=new JButton("移除所选");
        add.addActionListener(e->choose(false));folder.addActionListener(e->choose(true));
        remove.addActionListener(e->{int[] sel=table.getSelectedRows();for(int i=sel.length-1;i>=0;i--){
            int idx=sel[i];files.remove(idx);model.removeRow(idx);}update();});
        tools.add(add);tools.add(folder);tools.add(remove);
        status.setPreferredSize(new Dimension(238,24));tools.add(status);
        top.add(tools,BorderLayout.SOUTH);root.add(top,BorderLayout.NORTH);
        table.getTableHeader().setReorderingAllowed(false);table.setRowHeight(29);
        int[] widths={235,70,160,275};
        for(int i=0;i<4;i++)table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.setDefaultRenderer(Object.class,new DefaultTableCellRenderer(){
            {putClientProperty("html.disable",true);}
            public Component getTableCellRendererComponent(JTable t,Object v,boolean s,boolean f,int r,int c){
                super.getTableCellRendererComponent(t,v,s,f,r,c);
                setToolTipText("<html>"+MainFrame.esc(c==0?files.get(r).getPath():String.valueOf(v))+"</html>");return this;
            }
        });
        JScrollPane scroll=new JScrollPane(table);scroll.setPreferredSize(new Dimension(760,222));root.add(scroll);
        JPanel bottom=new JPanel(new BorderLayout());
        bottom.add(Widgets.muted("每张图像独立计算，清单包含未完成项。"));
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        JButton close=new JButton("关闭");close.addActionListener(e->dispose());
        actions.add(close);actions.add(run);run.addActionListener(e->runBatch());
        bottom.add(actions,BorderLayout.EAST);root.add(bottom,BorderLayout.SOUTH);
        try{setPlan(current(app));}catch(IllegalArgumentException ex){setPlan(null);description.setText(ex.getMessage());}
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);NamingDialog.present(this,root,858);
    }
    private void setPlan(RoiPlan p){
        plan=p;description.setText(p==null?"请载入 ROI 方案，或先在主窗口完成一次测量。":p.description());
        common.setSelected(false);common.setEnabled(p!=null && p.pitch>0);save.setEnabled(p!=null);invalidateResults();
    }
    private void invalidateResults(){
        for(int row=0;row<model.getRowCount();row++){
            model.setValueAt("待测",row,1);model.setValueAt("—",row,2);model.setValueAt("",row,3);
        }
        update();
    }
    private void update(){
        status.setText(files.size()+" 张图像");run.setEnabled(plan!=null&&!files.isEmpty());
    }
    private JFileChooser chooser(){return new JFileChooser(app.prefs.get("lastDir",System.getProperty("user.home")));}
    private void openPlan(){
        JFileChooser fc=chooser();fc.setFileFilter(new FileNameExtensionFilter("ROI 方案 (*.rsroi)","rsroi"));
        if(fc.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)try{setPlan(RoiPlan.read(fc.getSelectedFile()));}
        catch(Exception ex){error(ex);}
    }
    private void savePlan(){
        File f=app.chooseSave("保存 ROI 方案",plan.card?"线对测量.rsroi":"刃边测量.rsroi",".rsroi");
        if(f!=null)try{plan.write(f);status.setText("已保存方案");}catch(IOException ex){error(ex);}
    }
    private void choose(boolean directory){
        JFileChooser fc=chooser();
        FileNameExtensionFilter filter=new FileNameExtensionFilter("图像文件","tif","tiff","png","bmp","jpg","jpeg","dcm","dicom");
        if(directory)fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        else{fc.setMultiSelectionEnabled(true);fc.setFileFilter(filter);}
        if(fc.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        File[] selected=directory?fc.getSelectedFile().listFiles(f->f.isFile()&&filter.accept(f)):fc.getSelectedFiles();
        if(selected==null || selected.length==0){status.setText("未找到支持的图像");return;}
        Arrays.sort(selected);for(File f:selected)addFile(f);update();
    }
    void addFile(File file){
        if(!files.contains(file)){files.add(file);model.addRow(new Object[]{file.getName(),"待测","—",""});update();}
    }
    private void error(Exception e){JOptionPane.showMessageDialog(this,e.getMessage(),"批量分析",JOptionPane.WARNING_MESSAGE);}
    static String reading(boolean card,String[] row){
        if(!"完成".equals(row[2]))return "—";
        if(card)return row[8].isEmpty() || "—".equals(row[8]) ? "—" : row[8]+" "+row[6];
        return row[7].isEmpty()?"未找到 MTF20 交点":"MTF20 "+row[7]+" "+row[6];
    }
    static String explanation(boolean card,String[] row){
        if(card || !"完成".equals(row[2]) || "直接测量".equals(row[9]))return row[10];
        return row[10].isEmpty()?row[9]:row[9]+" · "+row[10];
    }
    private void runBatch(){
        File target=app.chooseSave("保存批量结果","批量测量.zip",".zip");if(target==null)return;
        final boolean use=common.isSelected();
        List<File> inputs=new ArrayList<>(files);
        invalidateResults();
        try {
            BatchRun.Summary s=WorkDialog.run(this,"批量分析",p->BatchRun.run(target,inputs,plan,use,
                    MainFrame.APP+" "+MainFrame.VERSION,p));
            for(int i=0;i<s.rows.size();i++){
                String[] r=s.rows.get(i);
                model.setValueAt(r[2],i,1);
                model.setValueAt(reading(plan.card,r),i,2);
                model.setValueAt(explanation(plan.card,r),i,3);
            }
            status.setText(s.counts());app.setStatus(s.counts()+"   |   "+target.getName());
        }catch(CancellationException ex){status.setText("已取消，未替换输出");}
        catch(Exception ex){error(ex);}
    }
}
