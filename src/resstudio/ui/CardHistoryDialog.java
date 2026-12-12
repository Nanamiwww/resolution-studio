package resstudio.ui;

import resstudio.io.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.*;
import java.awt.*;
import java.io.*;
import java.util.List;
import java.util.*;
import java.util.function.Consumer;

/** Selection drives the reference metric. Incompatible units are never superimposed. */
final class CardHistoryDialog extends JDialog {
    private final List<CardRecord> rows;
    private final MainFrame app;
    private final ChartPanel graph = new ChartPanel();
    private final JLabel count=Widgets.muted("");
    private final JTextArea detail=new JTextArea();
    private final HistoryTable model=new HistoryTable();
    private final JTable table;
    private final Set<CardRecord> shown=new HashSet<>();
    private final class HistoryTable extends AbstractTableModel {
        final String[] columns={"叠加","记录","判据","结果","单位","判定类型","参照组","来源","帧"};
        public int getRowCount(){return rows==null?0:rows.size();}
        public int getColumnCount(){return columns.length;}
        public String getColumnName(int c){return columns[c];}
        public Class<?> getColumnClass(int c){return c==0?Boolean.class:String.class;}
        public boolean isCellEditable(int r,int c){return c==0;}
        public Object getValueAt(int i,int c) {
            CardRecord r=rows.get(i);
            return new Object[]{shown.contains(r),r.name,r.criterion,r.limit,r.unit,r.kind,r.reference,r.image,r.frame}[c];
        }
        public void setValueAt(Object v,int i,int c) {
            if (Boolean.TRUE.equals(v)) shown.add(rows.get(i)); else shown.remove(rows.get(i));
            fireTableCellUpdated(i,0); refresh();
        }
    }
    CardHistoryDialog(MainFrame app, List<CardRecord> original, Consumer<List<CardRecord>> apply) {
        super(app,"线对测量历史",true);
        this.app=app;
        rows=new ArrayList<>(original);
        for(CardRecord c:rows) if(c.visible) shown.add(c);
        JPanel root=new JPanel(new BorderLayout(0,12));
        root.setBorder(new EmptyBorder(16,18,16,18));
        JPanel top=new JPanel(new BorderLayout());
        top.add(NamingDialog.heading("线对测量历史"),BorderLayout.WEST);
        top.add(count,BorderLayout.EAST);
        root.add(top,BorderLayout.NORTH);
        table=new JTable(model);
        table.setName("history");
        table.setRowHeight(30);
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] sizes={52,342,112,82,80,126,88,184,68};
        for(int i=0;i<sizes.length;i++) table.getColumnModel().getColumn(i).setPreferredWidth(sizes[i]);
        table.setDefaultRenderer(String.class,new DefaultTableCellRenderer(){
            {putClientProperty("html.disable",true);}
            public Component getTableCellRendererComponent(JTable t,Object v,boolean sel,boolean focus,int r,int c){
                super.getTableCellRendererComponent(t,v,sel,focus,r,c);
                setToolTipText("<html>"+MainFrame.esc(String.valueOf(v))+"</html>"); return this;
            }
        });
        table.getSelectionModel().addListSelectionListener(e->{if(!e.getValueIsAdjusting()) refresh();});
        detail.setEditable(false); detail.setLineWrap(true); detail.setWrapStyleWord(true);
        detail.setFont(Theme.font(Font.PLAIN,13)); detail.setMargin(new Insets(10,12,10,12));
        JTabbedPane tabs=new JTabbedPane();
        tabs.addTab("曲线对比",graph);
        tabs.addTab("记录详情",new JScrollPane(detail));
        JSplitPane split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(table),tabs);
        split.setResizeWeight(.36); split.setContinuousLayout(true); split.setDividerLocation(164);
        root.add(split);
        JPanel actions=new JPanel(new BorderLayout());
        JPanel tools=new JPanel(new FlowLayout(FlowLayout.LEFT,6,0));
        JButton remove=new JButton("移除所选");
        remove.addActionListener(e->{
            int row=table.getSelectedRow();
            if(row<0)return;
            int idx=table.convertRowIndexToModel(row);
            table.clearSelection(); shown.remove(rows.remove(idx)); model.fireTableDataChanged();
            if(!rows.isEmpty()) { int next=Math.min(row,rows.size()-1); table.setRowSelectionInterval(next,next); }
            refresh();
        });
        JButton csv=new JButton("导出全部 CSV…");
        csv.addActionListener(e->{if(!rows.isEmpty()) export(app,rows);});
        JButton png=new JButton("导出对比图…");
        png.addActionListener(e->{
            CardRecord sel=selected();
            if(sel==null || graph.isEmpty())return;
            File f=app.chooseSave("导出对比图","线对对比.png",".png");
            if(f==null)return;
            List<String> caption=new ArrayList<>();
            for(CardRecord c:rows) if(shown.contains(c)&&compatible(c,sel))
                caption.add(c.legend()+"   "+c.image+"   "+c.frame+"   "+c.limit+" "+c.unit+" · "+c.kind+" · 参照 "+c.reference+" "+c.unit+"   "+c.notes);
            try {ExportFiles.png(f,graph.toImage(960,540,2,caption));app.setStatus("已导出 "+f.getName());}
            catch(Exception ex){JOptionPane.showMessageDialog(this,ex.getMessage(),"导出失败",JOptionPane.ERROR_MESSAGE);}
        });
        tools.add(remove); tools.add(csv); tools.add(png);
        JButton ok=Widgets.primary("应用",null);
        ok.addActionListener(e->{
            for(CardRecord c:rows)c.visible=shown.contains(c);
            apply.accept(rows);dispose();
        });
        actions.add(tools,BorderLayout.WEST); actions.add(NamingDialog.actions(this,ok),BorderLayout.EAST);
        root.add(actions,BorderLayout.SOUTH);
        if(!rows.isEmpty())table.setRowSelectionInterval(0,0);
        root.setPreferredSize(new Dimension(1176,616));
        NamingDialog.present(this,root,1206);
    }
    private CardRecord selected() {
        int i=table.getSelectedRow();
        return i<0 || i>=table.getRowCount()?null:rows.get(table.convertRowIndexToModel(i));
    }
    private static boolean compatible(CardRecord a, CardRecord b) {return a.metric.equals(b.metric)&&a.unit.equals(b.unit);}
    private void refresh(){
        CardRecord sel=selected();graph.clear();
        graph.setEmptyText("选择一条记录，并勾选需要对比的曲线");
        detail.setText(sel==null?"":sel.details);detail.setCaretPosition(0);
        if(sel==null){count.setText(rows.size()+" 条记录");graph.repaint();return;}
        graph.setLegend(true);graph.setLabels("空间频率 ("+sel.unit+")",sel.metric);
        graph.setFormats("%.3f","%.3f");
        int n=0,ignored=0;
        double xmax=0,ymax=1.08;
        for(CardRecord r:rows)if(shown.contains(r)){
            if(!compatible(sel,r)){ignored++;continue;}
            if(r.frequency.length==0)continue;
            Color col=Theme.SERIES[n++%Theme.SERIES.length];
            graph.addSeries(new ChartPanel.Series(r.legend(),r.frequency,r.modulation,col,2.1f,false).markers(true,7));
            for(double x:r.frequency)xmax=Math.max(xmax,x);
            for(double y:r.modulation)ymax=Math.max(ymax,y*1.08);
        }
        if(shown.contains(sel))graph.addHRef(new ChartPanel.HRef(sel.threshold,"所选阈值 "+sel.criterion,true));
        graph.setRange(0,xmax*1.1,0,ymax);
        count.setText(n+" 条曲线  ·  以选中行的指标和单位为准"+(ignored==0?"":"  ·  已隐藏 "+ignored+" 条不兼容记录"));
    }
    static void export(MainFrame app,List<CardRecord> records){
        File f=app.chooseSave("线对历史数据","线对测量历史.csv",".csv");
        if(f==null)return;
        try { Exporter.historyCsv(f,records);app.setStatus("已导出 "+f.getName()); }
        catch(IOException e){JOptionPane.showMessageDialog(app,e.getMessage(),"导出失败",JOptionPane.ERROR_MESSAGE);}
    }
}
