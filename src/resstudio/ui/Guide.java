package resstudio.ui;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.*;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.Locale;

/** A modeless field guide. All diagrams are rendered at the user's display scale. */
final class Guide extends JDialog {
    static final String[][] PAGES={
        {"edge","刃边 MTF","测量垂直于刃边的频率响应","打开图像","Ctrl+O","缩放至选区","F",
            "框选刃边","选区（ROI）横跨刃边，两侧各留 10–20 px 均匀区。建议倾角 2°–5°。",
            "读取交点","MTF20、MTF10 分别对应 MTF 降至 0.20、0.10 的空间频率。未找到交点时显示 —。可切换 ESF、LSF 核对边缘。",
            "检查质量","在「质量详情」核对饱和、噪声和亚像素采样。旋转计算仅供参考，插值无法恢复缺失的采样信息。"},
        {"bars","线对卡 CTF","从灰度剖面判定线组","线对卡","Ctrl+2","加入对比","Ctrl+S",
            "绘制剖面","垂直于条纹画线，完整穿过各线组。Shift 约束方向，增加线宽可沿条纹平均。摆正视图保留原始采样。",
            "核对参照","CTF 为本组与参照组的峰谷差之比。对比度为 (Imax − Imin) / (Imax + Imin)。在数据表核对标称值，在分组列表点击小旗指定参照组。",
            "区分读数","最高识别组通过分组检查，最高达标组还须满足判据。插值、区间、估计值或下限的含义见「判定依据」。"},
        {"ruler","标定与数据","核对像素间距与灰度来源","切换刃边","Ctrl+1","应用输入","Enter",
            "按长度标定","点击尺子，沿已知距离画线并输入实际长度（mm）。几何放大时请选取同一平面的参照物。测量刻度中心距时关闭自动对齐。",
            "核对单位","输入像素宽度（µm），频率以 lp/mm 表示。填 0 使用 cycles/pixel。非方形像素按方向换算。沿用值和 DPI 换算值需核对。",
            "检查灰度","优先使用线性灰度图。RAW 需核对尺寸、位深与字节序。检查 DICOM 校准、颜色通道和查找表。多帧平均前先核对位置。"},
        {"project","项目与记录","保存测量，核对来源","保存项目","Ctrl+Shift+S","打开项目","Ctrl+Shift+O",
            "记录测量","Ctrl+S 将当前测量加入对比。Ctrl+Shift+R 管理刃边记录。线对历史保留原判据、参照组和分组结果。",
            "保存与重开","项目保存选区、参数和记录。移动时请保留原图与 ImageJ 快照的相对位置。重开后在「项目核对报告」查看来源和重算差异。",
            "保存副本","示例项目只读。若项目已在其他窗口修改、被移除或来源核对异常，请保留当前编辑并另存副本。"},
        {"rect","批量分析","复用选区和分析参数","批量分析","Ctrl+Shift+B","取消任务","Esc",
            "准备方案","用当前测量创建 ROI 方案，或载入已有方案。可拖入多张图像或文件夹，仅读取文件夹内的第一层图像。",
            "检查输入","「检查输入」核对尺寸、位深、通道、帧及标定，保留原图且不导出。请另行核对位置、方向和放大倍率。",
            "复核结果","分析时重新检查所有图像。筛选只影响列表。核对 ZIP 清单中的跳过和失败原因，逐图复核线组与参照。"},
        {"export","报告与分享","导出结果和测量依据","实验报告","Ctrl+Shift+P","命名设置","F2",
            "实验报告","从「导出」生成离线 HTML，区分当前测量和已保存记录。可在浏览器中查看或打印为 PDF。",
            "数据与图表","CSV 保留数值和警告。PNG 按可见曲线导出。刃边 ZIP 包含隐藏记录，线对历史可单独导出 CSV。",
            "分享副本","保存项目后导出分享包。程序替换本机来源路径。分享前请检查文件名、标签、实验记录及图像内嵌信息。"},
        {"one","快捷操作","在图像区使用快捷键","搜索帮助","Ctrl+F","关闭帮助","Esc",
            "浏览图像","滚轮缩放，右键、中键或空格加拖动平移。F 放大选区。方向键微调，Shift 加大步长，Alt 调整矩形宽高。Ctrl+1 / Ctrl+2 切换模式。",
            "撤销与重做","Ctrl+Z 撤销选区或线组编辑，Ctrl+Y 或 Ctrl+Shift+Z 重做。Esc 取消拖动或清除选区。编辑数值时 Enter 应用，Esc 放弃输入。",
            "文件与测量","Ctrl+O 打开图像，Ctrl+S 加入对比。Ctrl+Shift+O 打开项目，Ctrl+Shift+S 保存项目。F2 设置名称与标签。"}
    };
    final JTextField search=new JTextField();
    final DefaultListModel<Integer> model=new DefaultListModel<>();
    final JList<Integer> nav=new JList<>(model);
    private final JPanel body=new JPanel(new BorderLayout());
    private final java.io.File manual=SampleProjects.manual();
    private final JButton manualButton=new JButton("图文手册",Icons.get("help",15,Theme.accent()));
    private ManualIndex match;
    private static final int CHAPTER=-1;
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
        JLabel head=label("帮助主题",18,true,Theme.text());
        head.setPreferredSize(new Dimension(150,28));
        head.setBorder(new EmptyBorder(0,4,0,0));top.add(head,BorderLayout.NORTH);
        search.setName("helpSearch");search.setToolTipText("搜索主题或内容  Ctrl+F");
        search.putClientProperty("JTextField.placeholderText","搜索帮助    Ctrl+F");
        search.setPreferredSize(new Dimension(150,32));top.add(search);rail.add(top,BorderLayout.NORTH);
        nav.setFixedCellHeight(43);nav.setBackground(rail.getBackground());
        nav.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        nav.setCellRenderer((list,id,index,sel,focus)->{
            boolean chapter=id==CHAPTER;
            JLabel item=label(chapter?"手册  ·  第 "+match.number+" 节":PAGES[id][1],14,sel,sel?Theme.accent():Theme.text());
            item.setIcon(Icons.get(chapter?"help":PAGES[id][0],17,sel?Theme.accent():Theme.muted()));
            item.setIconTextGap(12);item.setBorder(new EmptyBorder(0,13,0,0));
            JPanel cell=new JPanel(new BorderLayout()){
                protected void paintComponent(Graphics g) {
                    if(sel){Graphics2D v=(Graphics2D)g.create();Theme.hq(v);v.setColor(tint);v.fillRoundRect(0,2,getWidth(),getHeight()-4,12,12);v.dispose();}
                }
            };
            cell.setOpaque(false);cell.add(item);return cell;
        });
        JScrollPane left=new JScrollPane(nav); left.setBorder(null);left.getViewport().setBackground(Theme.bg());
        rail.add(left);
        JPanel bottom=panel(new BorderLayout(0,10));
        if (manual!=null) {
            manualButton.setName("help.manual");
            manualButton.addActionListener(e->openManual(manual));
            bottom.add(manualButton);
            search.setToolTipText("搜索帮助主题与图文手册  Ctrl+F");
        }
        bottom.add(label("  版本  "+MainFrame.VERSION,11,false,Theme.muted()),BorderLayout.SOUTH);
        rail.add(bottom,BorderLayout.SOUTH);
        root.add(rail,BorderLayout.WEST);root.add(body);setContentPane(root);
        nav.addListSelectionListener(e->{if(!e.getValueIsAdjusting() && nav.getSelectedValue()!=null) showPage(nav.getSelectedValue());});
        search.getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){filter();}
            public void insertUpdate(DocumentEvent e){filter();}
            public void removeUpdate(DocumentEvent e){filter();}
        });
        search.getAccessibleContext().setAccessibleName("搜索帮助");
        nav.getAccessibleContext().setAccessibleName("帮助主题");
        search.addActionListener(e->{
            if (!model.isEmpty()) nav.requestFocusInWindow();
            else if (manual!=null) manualButton.requestFocusInWindow();
        });
        for (int step : new int[]{-1,1})
            search.registerKeyboardAction(e->{
                if (model.isEmpty()) return;
                int i=Math.max(0,Math.min(model.size()-1,nav.getSelectedIndex()+step));
                nav.setSelectedIndex(i);
                nav.ensureIndexIsVisible(i);
            },KeyStroke.getKeyStroke(step<0 ? KeyEvent.VK_UP : KeyEvent.VK_DOWN,0),JComponent.WHEN_FOCUSED);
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
    private static final String[] SECTIONS={"edge","bars","ruler","project","batch","report","keys"};
    java.net.URI manualTopic(java.io.File manual) {
        // Never send the user's query, paths or sample labels to the browser.
        String anchor=chapterSelected() ? match.anchor : model.isEmpty()?"contents":SECTIONS[selected];
        return java.net.URI.create(manual.toURI().toASCIIString()+"#"+anchor);
    }
    private void openManual(java.io.File manual) {
        try {
            if (!manual.isFile() || !Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
                throw new java.io.IOException("浏览器不可用");
            Desktop.getDesktop().browse(manualTopic(manual));
        } catch(java.io.IOException | RuntimeException unavailable) {
            JOptionPane.showMessageDialog(this,"无法自动打开手册。请使用浏览器打开以下文件。\n"+manual.getAbsolutePath(),
                    "图文手册",JOptionPane.INFORMATION_MESSAGE);
        }
    }
    private boolean chapterSelected() {
        return match!=null && Integer.valueOf(CHAPTER).equals(nav.getSelectedValue());
    }

    private void filter(){
        String q=search.getText().trim().toLowerCase(Locale.ROOT);
        int target=selected;
        model.clear();
        match=q.isEmpty()?null:ManualIndex.best(q);
        if (match!=null) model.addElement(CHAPTER);
        for(int i=0;i<PAGES.length;i++) {
            String[] page=PAGES[i];
            // Do not match the internal icon identifiers ("rect", "one", ...).
            String text=String.join(" ",page).substring(page[0].length()).toLowerCase(Locale.ROOT);
            if(text.contains(q)) model.addElement(i);
        }
        if(model.isEmpty()){
            body.removeAll();
            JPanel empty=panel(new GridBagLayout());
            empty.add(label(manual==null?"未找到相关内容":"未找到相关内容。可换用其他关键词或打开图文手册目录。",14,false,Theme.muted()));
            manualButton.setToolTipText("打开图文手册目录");
            body.add(empty);body.revalidate();body.repaint();
        } else {
            nav.setSelectedIndex(match!=null?0:Math.max(0,model.indexOf(target)));
            nav.ensureIndexIsVisible(nav.getSelectedIndex());
        }
    }
    /** Reflow the help to the viewport. A plain JPanel keeps the previous page width after resizing. */
    private static final class Page extends JPanel implements Scrollable {
        Page() { super(new BorderLayout(0,19)); setOpaque(false); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() {
            return getParent()!=null && getParent().getHeight()>getPreferredSize().height;
        }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r,int o,int d) { return 16; }
        public int getScrollableBlockIncrement(Rectangle r,int o,int d) { return Math.max(16,r.height-24); }
    }

    private void showPage(int id){
        manualButton.setToolTipText(id==CHAPTER?"打开「"+match.title+"」的图文手册":"打开当前主题的图文手册");
        if (id==CHAPTER) {showChapter();return;}
        selected=id;String[] page=PAGES[id];body.removeAll();
        JPanel outer=new Page();outer.setBorder(new EmptyBorder(24,30,16,30));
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
            line.setRows(2);line.setColumns(1);line.setBorder(null);line.setForeground(Theme.muted());
            c.gridy++;c.insets=new Insets(4,0,9,0);steps.add(line,c);n++;
        }
        JPanel stack=panel(new BorderLayout());stack.add(steps,BorderLayout.NORTH);
        if(id>=3) {
            String[] examples={"选择 ROI    →    加入对比    →    保存项目","载入方案    →    检查输入    →    分析并导出","生成报告    →    核查来源    →    导出副本","Ctrl+Z    撤销        Ctrl+Y    重做        F    缩放至选区"};
            JLabel flow=label(examples[id-3],12,true,Theme.accent());flow.setHorizontalAlignment(SwingConstants.CENTER);
            flow.setOpaque(true);flow.setBackground(tint);flow.setPreferredSize(new Dimension(1,72));content.add(flow,BorderLayout.NORTH);
        }
        content.add(stack);outer.add(content);
        JPanel keys=panel(new FlowLayout(FlowLayout.LEFT,6,1));
        keys.setBorder(new CompoundBorder(new MatteBorder(1,0,0,0,Theme.cardBorder()),new EmptyBorder(12,0,0,0)));
        for(int k=3;k<7;k+=2) {
            JLabel key=label(page[k+1],12,true,Theme.text());key.setOpaque(true);key.setBackground(Theme.tileBg());
            key.setBorder(new CompoundBorder(new LineBorder(Theme.cardBorder(),1,true),new EmptyBorder(4,8,4,8)));
            keys.add(key);JLabel a=label(page[k],12,false,Theme.muted());a.setBorder(new EmptyBorder(0,0,0,6));keys.add(a);
        }
        outer.add(keys,BorderLayout.SOUTH);
        JScrollPane scroll=new JScrollPane(outer,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().setBackground(paper);scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setBorder(null);body.add(scroll);body.revalidate();body.repaint();
    }

    /** Show the operating steps inside F1, including in a standalone copy of the plugin without the HTML file. */
    private void showChapter() {
        JTextPane text=new JTextPane();
        text.setName("help.match");
        text.setEditable(false);
        text.setBackground(paper);
        text.setBorder(new EmptyBorder(24,28,18,28));
        StyledDocument doc=text.getStyledDocument();
        Style normal=doc.addStyle("body",null);
        StyleConstants.setFontFamily(normal,Theme.font(Font.PLAIN,14).getFamily());
        StyleConstants.setFontSize(normal,14);
        StyleConstants.setForeground(normal,Theme.text());
        StyleConstants.setLineSpacing(normal,.38f);
        StyleConstants.setSpaceBelow(normal,12);
        Style strong=doc.addStyle("strong",normal);
        StyleConstants.setBold(strong,true);
        StyleConstants.setForeground(strong,Theme.accent());
        Style title=doc.addStyle("title",normal);
        StyleConstants.setBold(title,true);
        StyleConstants.setFontSize(title,21);
        Style heading=doc.addStyle("heading",title);
        StyleConstants.setFontSize(heading,16);
        try {
            doc.insertString(0,match.title+"\n",title);
            for (String line : match.lines) {
                if (line.startsWith("### ")) {
                    doc.insertString(doc.getLength(),line.substring(4)+"\n",heading);
                    continue;
                }
                if (line.startsWith("> ")) line=line.substring(2);
                if (line.startsWith("- ")) line="•  "+line.substring(2);
                String[] parts=line.split("\\*\\*");
                for (int n=0;n<parts.length;n++) doc.insertString(doc.getLength(),parts[n],n%2==0?normal:strong);
                doc.insertString(doc.getLength(),"\n",normal);
            }
            doc.setParagraphAttributes(0,doc.getLength(),normal,false);
        } catch (BadLocationException impossible) { throw new AssertionError(impossible); }
        text.setCaretPosition(0);
        JScrollPane scroll=new JScrollPane(text,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null); scroll.getVerticalScrollBar().setUnitIncrement(18);
        scroll.getViewport().setBackground(paper);
        body.removeAll();body.add(scroll);body.revalidate();body.repaint();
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
                int start=page==1?26:35,end=page==1?207:195;
                g.drawLine(start,y,end,y);g.fillOval(start-4,y-4,8,8);g.fillOval(end-4,y-4,8,8);
                if(page==2) {g.drawLine(start,y,start,76);g.drawLine(end,y,end,76);}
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
