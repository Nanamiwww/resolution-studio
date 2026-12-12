package resstudio.ui;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.Locale;

/** A modeless field guide. All diagrams are rendered at the user's display scale. */
final class Guide extends JDialog {
    static final String[][] PAGES={
        {"edge","刃边 MTF","从斜边测量空间频率","打开图像","Ctrl+O","加入对比","Ctrl+S",
            "选择刃边","框选倾角为 2°–5° 的刃边，两侧各留 10–20 像素平坦区。测量方向与刃边垂直。",
            "读取曲线","MTF20 和 MTF10 对应响应降至 0.2 和 0.1 时的频率。未找到交点时显示 —。曲线页可切换 ESF 和 LSF。",
            "核查质量","打开「质量详情」检查饱和、噪声和亚像素采样。旋转计算为实验功能，接近奈奎斯特频率时需谨慎。"},
        {"bars","线对卡 CTF","识别线组并核对判定依据","切换线对卡","Ctrl+2","加入对比","Ctrl+S",
            "绘制剖面","垂直于条纹画线，完整穿过线组。按住 Shift 约束方向，增加线宽可沿条纹平均。摆正视图保留原始采样。",
            "核对参照","CTF 等于本组峰谷差除以参照组峰谷差。对比度为 (Imax − Imin) / (Imax + Imin)。在数据表中核对标称频率。",
            "区分三种读数","最高识别组通过分组检查，最高达标组还须满足判据。交点可由相邻组插值。区间或下限请查「判定依据」。"},
        {"ruler","标定与数据","让每个读数都有明确单位","切换刃边","Ctrl+1","确认输入","Enter",
            "标定像素尺寸","点击尺子，沿已知距离画线并填写实际长度（mm）。若有几何放大，标定应对应被测物所在平面。",
            "核对单位","输入像素宽度（µm），以 lp/mm 显示。填 0 使用 cycles/pixel。非方形像素按方向换算。黄色提示表示标定待确认。",
            "核对原始数据","优先选择线性灰度图。核查 DICOM 数值校准、彩色通道、索引色与查找表。印刷 DPI 需要独立确认。"},
        {"project","项目与记录","保存可复核的测量过程","保存项目","Ctrl+Shift+S","打开项目","Ctrl+Shift+O",
            "加入对比","在任一模式按 Ctrl+S 保存当前测量。刃边记录可用 Ctrl+Shift+R 管理。线对历史可查看原判据、参照组、分组结果及曲线。",
            "保存与重开","项目保存选区、参数、模板与两类记录。一起移动原图与 ImageJ 快照。重开后查看「项目核对报告」，确认来源和重算结果。",
            "区分名称与分组","F2 设置当前标签和模板。换图会清空标签。重复测量按项目、样品、条件等分组，记录名和区域不参与分组。"},
        {"rect","批量分析","将同一测量方案用于多张图像","打开批量分析","Ctrl+Shift+B","取消任务","Esc",
            "准备方案","在刃边或线对卡模式完成一次有效测量。打开「项目 → 批量分析」，沿用当前 ROI 或加载已保存的方案。",
            "检查输入","选择同尺寸、同方向和同通道的图像。确认标定来源和帧号。线对批处理逐图识别，需复核参照组及异常结果。",
            "核对输出","先看清单中的成功、跳过和失败原因，再检查逐图 CSV。批处理不修改原图。取消会放弃本轮尚未完成的输出。"},
        {"export","报告与分享","整理结果，保留测量依据","生成报告","Ctrl+Shift+P","命名设置","F2",
            "实验报告","从「导出」生成离线 HTML。填写实验信息，在浏览器中查看或打印为 PDF。报告区分当前测量和已保存记录。",
            "数据与图表","CSV 保留数值和警告。图表 PNG 按可见曲线导出。刃边 ZIP 包含隐藏记录，线对历史可独立导出 CSV。",
            "分享副本","先保存项目，再导出分享包。程序替换本机来源路径。请自行核对文件名、样品名、实验记录及图像内嵌信息。"},
        {"one","快捷操作","键盘与鼠标","搜索帮助","Ctrl+F","关闭帮助","Esc",
            "浏览图像","滚轮缩放，右键拖动平移。方向键微调选区，按住 Shift 增大步长。Ctrl+1 / Ctrl+2 切换分析模式。",
            "编辑与确认","Enter 应用输入，Esc 放弃当前输入。F2 打开命名设置。Ctrl+Shift+R 批量编辑刃边记录，Ctrl+Z 撤销预览。",
            "文件与测量","Ctrl+O 打开图像，Ctrl+S 加入对比。Ctrl+Shift+O 打开项目，Ctrl+Shift+S 保存项目。可将图像或项目拖入窗口。"}
    };
    final JTextField search=new JTextField();
    final DefaultListModel<Integer> model=new DefaultListModel<>();
    final JList<Integer> nav=new JList<>(model);
    private final JPanel body=new JPanel(new BorderLayout());
    private int selected;
    private final Color tint=Theme.dark?new Color(0x253953):new Color(0xE8F0FF);
    private final Color paper=Theme.card();
    private JLabel label(String text,int size,boolean bold,Color color) {
        JLabel l=new JLabel(text); l.setFont(Theme.font(bold?Font.BOLD:Font.PLAIN,size));l.setForeground(color);return l;
    }
    private static JPanel panel(LayoutManager layout) {
        JPanel p=new JPanel(layout);p.setOpaque(false);return p;
    }
    Guide(MainFrame f) {
        super(f,"Resolution Studio  ·  使用指南",false);
        selected=f.activeMode()==f.lp?1:0;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel root=new JPanel(new BorderLayout());
        root.setBackground(paper);
        JPanel rail=new JPanel(new BorderLayout(0,16));
        rail.setPreferredSize(new Dimension(212,500));
        rail.setBackground(Theme.bg());
        rail.setBorder(new CompoundBorder(new MatteBorder(0,0,0,1,Theme.cardBorder()), new EmptyBorder(23,14,16,14)));
        JPanel top=panel(new BorderLayout(0,20));
        JLabel head=label("使用指南",18,true,Theme.text());
        head.setIcon(new ImageIcon(Icons.appIcon(28)));head.setIconTextGap(10);
        head.setBorder(new EmptyBorder(0,6,0,0));top.add(head,BorderLayout.NORTH);
        search.setName("helpSearch");search.setToolTipText("搜索主题或内容  Ctrl+F");
        search.putClientProperty("JTextField.placeholderText","搜索帮助    Ctrl+F");
        search.setPreferredSize(new Dimension(150,32));top.add(search);rail.add(top,BorderLayout.NORTH);
        nav.setFixedCellHeight(43);nav.setBackground(rail.getBackground());
        nav.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        nav.setCellRenderer((list,id,index,sel,focus)->{
            JLabel item=label(PAGES[id][1],14,sel,sel?Theme.accent():Theme.text());
            item.setIcon(Icons.get(PAGES[id][0],17,sel?Theme.accent():Theme.muted()));
            item.setIconTextGap(12);item.setBorder(new EmptyBorder(0,13,0,0));
            JPanel cell=new JPanel(new BorderLayout()){
                protected void paintComponent(Graphics g) {
                    if(sel){Graphics2D v=(Graphics2D)g.create();Theme.hq(v);v.setColor(tint);v.fillRoundRect(0,2,getWidth(),getHeight()-4,12,12);v.dispose();}
                }
            };
            cell.setOpaque(false);cell.add(item);return cell;
        });
        JScrollPane left=new JScrollPane(nav); left.setBorder(null);left.getViewport().setBackground(Theme.bg());
        rail.add(left);rail.add(label("  版本  "+MainFrame.VERSION,11,false,Theme.muted()),BorderLayout.SOUTH);
        root.add(rail,BorderLayout.WEST);root.add(body);setContentPane(root);
        nav.addListSelectionListener(e->{if(!e.getValueIsAdjusting() && nav.getSelectedValue()!=null) showPage(nav.getSelectedValue());});
        search.getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){filter();}
            public void insertUpdate(DocumentEvent e){filter();}
            public void removeUpdate(DocumentEvent e){filter();}
        });
        search.addActionListener(e->nav.requestFocusInWindow());
        getRootPane().registerKeyboardAction(e->{search.requestFocusInWindow();search.selectAll();},
                KeyStroke.getKeyStroke(KeyEvent.VK_F,InputEvent.CTRL_DOWN_MASK),JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        filter();
        Rectangle screen=f.getGraphicsConfiguration().getBounds();
        Insets i=Toolkit.getDefaultToolkit().getScreenInsets(f.getGraphicsConfiguration());
        int w=Math.min(870,screen.width-i.left-i.right-32),h=Math.min(610,screen.height-i.top-i.bottom-32);
        setMinimumSize(new Dimension(Math.min(682,w),Math.min(460,h)));
        setSize(w,h);setLocationRelativeTo(f);validate();
    }
    private void filter(){
        String q=search.getText().trim().toLowerCase(Locale.ROOT);
        int target=selected;
        model.clear();
        for(int i=0;i<PAGES.length;i++) if(String.join(" ",PAGES[i]).toLowerCase(Locale.ROOT).contains(q)) model.addElement(i);
        if(model.isEmpty()){
            body.removeAll();JLabel empty=label("未找到匹配项，请尝试其他关键词",15,false,Theme.muted());
            empty.setHorizontalAlignment(SwingConstants.CENTER);body.add(empty);body.revalidate();body.repaint();
        } else nav.setSelectedIndex(Math.max(0,model.indexOf(target)));
    }
    private void showPage(int id){
        selected=id;String[] page=PAGES[id];body.removeAll();
        JPanel outer=panel(new BorderLayout(0,19));outer.setBorder(new EmptyBorder(24,30,16,30));
        JPanel header=panel(new BorderLayout());
        header.add(label(page[1],23,true,Theme.text()),BorderLayout.WEST);
        header.add(label(page[2],13,false,Theme.muted()),BorderLayout.EAST);
        outer.add(header,BorderLayout.NORTH);
        JPanel content=panel(new BorderLayout(0,14));
        if(id<3)content.add(new Diagram(id),BorderLayout.NORTH);
        JPanel steps=panel(new GridBagLayout());
        int n=0;
        for(int offset=7;offset<page.length;offset+=2){
            GridBagConstraints c=new GridBagConstraints();c.gridx=0;c.gridy=n*2;
            c.anchor=GridBagConstraints.NORTHWEST;c.insets=new Insets(7,0,0,14);
            steps.add(label("0"+(n+1),15,true,Theme.accent()),c);
            c.gridx=1;c.weightx=1;c.fill=GridBagConstraints.HORIZONTAL;c.insets=new Insets(6,0,0,0);
            steps.add(label(page[offset],15,true,Theme.text()),c);
            JTextArea line=new JTextArea(page[offset+1]);line.setFont(Theme.font(Font.PLAIN,14));
            line.setEditable(false);line.setOpaque(false);line.setLineWrap(true);line.setWrapStyleWord(true);
            line.setRows(3);line.setBorder(null);line.setForeground(Theme.muted());
            c.gridy++;c.insets=new Insets(4,0,0,0);steps.add(line,c);n++;
        }
        JPanel stack=panel(new BorderLayout());stack.add(steps,BorderLayout.NORTH);
        if(id>=3) {
            String[] examples={"选择 ROI    →    加入对比    →    保存项目","载入方案    →    选择图像    →    检查清单","生成报告    →    核查来源    →    导出副本","Ctrl+O    打开        Ctrl+S    记录        Ctrl+Shift+S    保存"};
            JLabel flow=label(examples[id-3],13,true,Theme.accent());flow.setHorizontalAlignment(SwingConstants.CENTER);
            flow.setOpaque(true);flow.setBackground(tint);flow.setPreferredSize(new Dimension(1,72));content.add(flow,BorderLayout.NORTH);
        }
        content.add(stack);outer.add(content);
        JPanel keys=panel(new FlowLayout(FlowLayout.LEFT,10,1));
        keys.setBorder(new CompoundBorder(new MatteBorder(1,0,0,0,Theme.cardBorder()),new EmptyBorder(12,0,0,0)));
        for(int k=3;k<7;k+=2) {
            JLabel key=label(page[k+1],12,true,Theme.text());key.setOpaque(true);key.setBackground(Theme.tileBg());
            key.setBorder(new CompoundBorder(new LineBorder(Theme.cardBorder(),1,true),new EmptyBorder(4,8,4,8)));
            keys.add(key);JLabel a=label(page[k],13,false,Theme.muted());a.setBorder(new EmptyBorder(0,0,0,12));keys.add(a);
        }
        outer.add(keys,BorderLayout.SOUTH);
        JScrollPane scroll=new JScrollPane(outer,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().setBackground(paper);scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setBorder(null);body.add(scroll);body.revalidate();body.repaint();
    }

    private final class Diagram extends JPanel {
        final int page;
        Diagram(int page){this.page=page;setOpaque(false);setPreferredSize(new Dimension(1,144));}
        protected void paintComponent(Graphics canvas) {
            Graphics2D g=(Graphics2D)canvas.create();Theme.hq(g);
            int w=getWidth(),h=getHeight();
            g.setColor(Theme.tileBg());g.fillRoundRect(0,0,w,h,18,18);
            g.translate(w/2.,h/2.);
            double scale=Math.min(1,w/540.);
            g.scale(scale,scale);g.translate(-270,-72);
            Color accent=Theme.accent(),orange=Theme.dark?new Color(0xFFA862):new Color(0xC15412);
            g.setColor(new Color(0x26374F));g.fillRoundRect(10,14,212,116,12,12);
            g.setStroke(new BasicStroke(2f));g.setFont(Theme.font(Font.BOLD,12));
            if(page==0) {
                Shape old=g.getClip();g.clip(new RoundRectangle2D.Double(10,14,212,116,12,12));
                g.setPaint(new GradientPaint(107,73,new Color(0x283951),125,74,new Color(0xD5E0EF)));
                g.fillRect(10,14,212,116);g.setClip(old);
                g.setColor(new Color(0x5595FF));g.drawRect(68,28,98,87);
                for(int x:new int[]{68,166}) for(int y:new int[]{28,115})g.fillRect(x-3,y-3,7,7);
                g.setColor(Color.WHITE);g.drawString("ROI",25,42);
            } else {
                g.setColor(new Color(0xE4EAF2));
                if(page==1) {
                    int x=25;
                    for(int b:new int[]{10,8,6,4}){for(int j=0;j<3;j++){g.fillRect(x,36,b,72);x+=b*2;}x+=6;}
                } else for(int i=0;i<=16;i++)g.fillRect(34+i*10,77,2,i%4==0?27:12);
                g.setColor(new Color(0xFFAB5A));int y=page==1?72:53;
                g.drawLine(26,y,207,y);g.fillOval(22,y-4,8,8);g.fillOval(203,y-4,8,8);
                if(page==1){g.drawLine(197,64,206,72);g.drawLine(197,80,206,72);}
            }
            g.setColor(Theme.muted());g.drawLine(236,72,256,72);g.drawLine(250,66,256,72);g.drawLine(250,78,256,72);
            if(page==2){
                g.setColor(Theme.text());g.setFont(Theme.font(Font.BOLD,16));g.drawString("像素尺寸 = 已知长度 / 像素数",277,64);
                g.setColor(Theme.muted());g.setFont(Theme.font(Font.PLAIN,14));g.drawString("示例    5 mm / 100 px = 50 µm/px",277,92);
            }else{
                g.setColor(Theme.muted());g.drawString(page==0?"MTF":"CTF",276,23);g.drawString("空间频率",468,135);
                g.setStroke(new BasicStroke(1));g.drawLine(280,30,280,116);g.drawLine(280,116,522,116);
                g.setColor(orange);g.drawLine(281,99,521,99);g.drawString("20%",491,93);
                Path2D path=new Path2D.Double();
                int steps=page==0?200:7;
                double x0=0,y0=0;boolean crossed=false;
                for(int i=0;i<=steps;i++){
                    double t=(double)i/steps,x=281+234*t,y=116-85*Math.exp(-3.2*t*t);
                    if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
                    if(page==1){g.setColor(accent);g.fillOval((int)x-3,(int)y-3,7,7);}
                    if(!crossed && y>=99){
                        int xx=(int)Math.round(x0+(99-y0)*(x-x0)/(y-y0));g.setColor(orange);g.drawLine(xx,99,xx,116);
                        g.fillOval(xx-4,95,8,8);g.drawString(page==0?"MTF20":"插值",xx-6,79);crossed=true;
                    }
                    x0=x;y0=y;
                }
                g.setColor(accent);g.setStroke(new BasicStroke(2.4f));g.draw(path);
            }
            g.dispose();
        }
    }
}
