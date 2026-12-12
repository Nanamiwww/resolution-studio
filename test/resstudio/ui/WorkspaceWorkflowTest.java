package resstudio.ui;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import resstudio.core.Progress;
import resstudio.io.*;
import static resstudio.ui.ReleaseWorkflowTest.*;

/** End-to-end checks of actions that are otherwise easy to miss in arithmetic-only tests. */
final class WorkspaceWorkflowTest {
    private static void mouse(ImageViewer v, int id, int x, int y) {
        boolean drag = id == MouseEvent.MOUSE_DRAGGED;
        int modifier = id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON1_DOWN_MASK;
        v.dispatchEvent(new MouseEvent(v,id,System.currentTimeMillis(),modifier,x,y,drag?0:1,false,
                drag?MouseEvent.NOBUTTON:MouseEvent.BUTTON1));
    }

    private static void key(ImageViewer v, int code) {
        KeyEvent k=new KeyEvent(v,KeyEvent.KEY_PRESSED,System.currentTimeMillis(),0,code,KeyEvent.CHAR_UNDEFINED);
        for (KeyListener l : v.getKeyListeners()) l.keyPressed(k);
    }

    private static void history(MainFrame frame, boolean redo) {
        JComponent root=(JComponent)frame.getContentPane();
        int mod=System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT).contains("mac")
                ?InputEvent.META_DOWN_MASK:InputEvent.CTRL_DOWN_MASK;
        KeyStroke stroke=KeyStroke.getKeyStroke(redo?KeyEvent.VK_Y:KeyEvent.VK_Z,mod);
        Object target=root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(stroke);
        Action a=root.getActionMap().get(target);
        if (a==null)throw new AssertionError(stroke);
        a.actionPerformed(new ActionEvent(frame,0,"history"));
    }

    static void startup(MainFrame f) throws Exception {
        List<SampleProjects> items=SampleProjects.available();
        event(()->{
            Widgets.ToolRow toolbar=find(f,Widgets.ToolRow.class,c->"analysis.toolbar".equals(c.getName()));
            check("标题栏保留图标和名称，工具栏左侧直接切换模式",f.getTitle().startsWith(MainFrame.APP)
                    && !f.getIconImages().isEmpty() && toolbar!=null && toolbar.getComponent(0) instanceof Widgets.Segmented
                    && toolbar.getComponent(0).getX()==0 && toolbar.getComponent(0).getWidth()>0
                    && !toolbar.getComponent(0).getBounds().intersects(toolbar.getComponent(1).getBounds())
                    && find(toolbar,JLabel.class,l->l.getIcon()!=null||MainFrame.APP.equals(l.getText()))==null);
            check("启动页提供图像、项目和批量入口",find(f,StartPanel.class,Component::isShowing)!=null
                    && find(f,JButton.class,b->"start.batch".equals(b.getName())&&b.isShowing())!=null);
            if(items.isEmpty()) {
                JButton guide=find(f,JButton.class,b->"start.edge".equals(b.getName()));
                guide.doClick(0);
                for(Window w:Window.getWindows()) if(w instanceof Guide && w.isShowing()) {
                    check("无随包示例时直接打开对应帮助",((Guide)w).nav.getSelectedIndex()==0);
                    w.dispose();
                    return null;
                }
                throw new AssertionError("Guide not opened");
            }
            check("发现完整的三个随包示例",items.size()==3);
            return null;
        });
        if (items.isEmpty()) return;
        File project=items.get(0).file;
        String hash=ProjectIO.sha256(project);
        Dimension initial=event(()->{ Dimension size=f.getSize(); f.setSize(900,580); f.validate(); return size; });
        event(()->{
            find(f,JButton.class,b->"start.edge".equals(b.getName())).doClick(0);
            return null;
        });
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
        while (System.nanoTime()<end && !event(()->project.equals(f.projectFileForTest()))) Thread.sleep(40);
        event(()->{
            check("鼠标打开刃边示例并重算",project.equals(f.projectFileForTest()) && f.viewer.isShowing()
                    && f.edge.currentResult()!=null && Math.abs(f.edge.currentResult().mtf20-.25122)<1e-4);
            JSplitPane split=find(f,JSplitPane.class,p->p.getOrientation()==JSplitPane.HORIZONTAL_SPLIT
                    && SwingUtilities.isDescendingFrom(f.viewer,p));
            JSplitPane stack=(JSplitPane)split.getLeftComponent();
            ChartPanel plot=find(stack.getBottomComponent(),ChartPanel.class,Component::isShowing);
            check("启动页缩小后首次打开仍显示参数和图表",split.getRightComponent().getWidth()>=340
                    && plot!=null && plot.getHeight()>=100 && f.viewer.getHeight()>60);
            f.setSize(initial);
            f.validate();
            check("示例文件受保护",f.getTitle().contains("只读"));
            String[] err={null};
            f.writeProject(project,s->err[0]=s);
            check("拒绝原位覆盖示例",err[0]!=null && hash.equals(ProjectIO.sha256(project)));
            err[0]=null;
            File other=items.get(1).file;
            String before=ProjectIO.sha256(other);
            f.writeProject(other,s->err[0]=s);
            check("另存时也不能覆盖其他随包示例",err[0]!=null && before.equals(ProjectIO.sha256(other)));
            return null;
        });
    }

    private static void edge(MainFrame f) {
        f.validate();
        ImageViewer v=f.viewer;
        v.fit();
        Rectangle old=v.getRoi();
        double mtf=f.edge.currentResult().mtf20;
        int x=(int)Math.round(v.sx(old.getCenterX())), y=(int)Math.round(v.sy(old.getCenterY()));
        mouse(v,MouseEvent.MOUSE_PRESSED,5,5);
        mouse(v,MouseEvent.MOUSE_RELEASED,5,5);
        check("单击空白处保留选区和测量",old.equals(v.getRoi()) && mtf==f.edge.currentResult().mtf20 && !f.projectChanged());
        mouse(v,MouseEvent.MOUSE_PRESSED,x,y);
        mouse(v,MouseEvent.MOUSE_DRAGGED,x+5,y+4);
        check("拖动过程中不允许把旧曲线与新选区一起保存",v.isEditing() && !f.commitPendingEdits("保存项目"));
        key(v,KeyEvent.VK_ESCAPE);
        mouse(v,MouseEvent.MOUSE_RELEASED,x+5,y+4);
        check("Esc 取消拖动，未新增编辑",old.equals(v.getRoi()) && !f.edge.selections.available(false)
                && !f.projectChanged() && mtf==f.edge.currentResult().mtf20);
        mouse(v,MouseEvent.MOUSE_PRESSED,x,y);
        for (int i=1;i<=6;i++)mouse(v,MouseEvent.MOUSE_DRAGGED,x+i,y);
        mouse(v,MouseEvent.MOUSE_RELEASED,x+6,y);
        Rectangle moved=v.getRoi();
        check("拖动结果与分析选区一致",!old.equals(moved) && moved.equals(f.edge.roiForTest()) && f.projectChanged());
        history(f,false);
        check("一次撤销完整拖动并恢复原读数和已保存状态",old.equals(v.getRoi()) && !f.edge.selections.available(false)
                && !f.projectChanged() && mtf==f.edge.currentResult().mtf20);
        history(f,true);
        check("重做移动恢复新位置",moved.equals(v.getRoi())&&f.projectChanged());
        history(f,false);
        key(v,KeyEvent.VK_RIGHT);
        check("方向键微调后旧重做分支失效",v.getRoi().x==old.x+1 && !f.edge.selections.available(true));
        history(f,false);
        key(v,KeyEvent.VK_ESCAPE);
        check("Esc 清除无残留读数",v.getRoi()==null && f.edge.currentResult()==null);
        history(f,false);
        double scale=v.getScale();
        key(v,KeyEvent.VK_F);
        check("缩放至选区不改变测量或保存状态",v.getScale()>scale && old.equals(v.getRoi())
                && !f.projectChanged() && Math.abs(v.sx(old.getCenterX())-v.getWidth()*.5)<.01);
    }

    private static double luminance(Color c) {
        double[] v={c.getRed()/255.,c.getGreen()/255.,c.getBlue()/255.};
        for (int i=0;i<3;i++)v[i]=v[i]<=.04045?v[i]/12.92:Math.pow((v[i]+.055)/1.055,2.4);
        return .2126*v[0]+.7152*v[1]+.0722*v[2];
    }
    private static double ratio(Color a, Color b) {
        double x=luminance(a)+.05, y=luminance(b)+.05;
        return Math.max(x/y,y/x);
    }
    private static void charts() {
        boolean was=Theme.dark;
        try {
            for(boolean dark:new boolean[]{false,true}){
                Theme.dark=dark;
                boolean ok=true;
                for(boolean paper:new boolean[]{false,true}){
                    Theme.ChartColors palette=Theme.chart(paper);
                    ok &= ratio(palette.threshold,palette.bg)>=4.5;
                    for(Color col:Theme.SERIES) ok &= ratio(Theme.plotColor(col,paper),palette.bg)>=4.5;
                }
                check((dark?"深色":"浅色")+"主题与导出图中八种曲线及阈值文字对比度均不低于 4.5",ok);
            }
            ChartPanel p=new ChartPanel();
            p.setLabels("f","CTF");
            p.setRange(0,1,0,1);
            p.addSeries(new ChartPanel.Series("CTF",new double[]{0,1},new double[]{1,0},Theme.accent(),3f,false));
            java.awt.image.BufferedImage im=p.toImage(500,330,1);
            int ink=0;
            for(int x=0;x<im.getWidth();x++)for(int y=0;y<im.getHeight();y++)if(im.getRGB(x,y)==Theme.plotColor(Theme.accent(),true).getRGB())ink++;
            check("深色主题导出图实际使用白底配色",im.getRGB(2,2)==Color.WHITE.getRGB() && ink>100);
        } finally {Theme.dark=was;}
    }

    private static void calibration(MainFrame f) {
        double was=f.pixelMm();
        Rectangle roi=f.viewer.getRoi();
        f.startCalibration();
        CalibrationTool c=f.calibForTest();
        JCheckBox snap=find(c.dialogForTest(),JCheckBox.class,x->true);
        if(snap.isSelected())snap.doClick(0);
        c.lineChanged(new Line2D.Double(10,20,20,20),true);
        c.setMmForTest(100000);
        check("标定结果超过 100000 µm 时停用应用按钮",!c.hasResult() && !c.applyButtonForTest().isEnabled());
        f.endCalibration(true);
        check("超限不截断，不改变原标定",f.calibrating() && f.pixelMm()==was);
        c.setMmForTest(1000);
        check("可修正实际长度并应用上限值",c.hasResult() && c.applyButtonForTest().isEnabled() && c.pixelUm()==100000);
        c.setMmForTest(.001);
        c.lineChanged(new Line2D.Double(0,0,5000,0),true);
        check("亚纳米标定保持有效数字",c.hasResult() && MainFrame.fmtUm(c.pixelUm()/1000).equals("0.0002"));
        f.endCalibration(false);
        check("取消标定后保留原选区与读数",f.pixelMm()==was && roi.equals(f.viewer.getRoi()) && f.edge.currentResult()!=null);
        JSpinner field=f.pixelSpinner();
        f.setPixelUm(.0002,MainFrame.PX_MANUAL);
        String text=PendingInput.field(field).getText().replace(',','.');
        check("小于 0.001 µm 时输入框、来源及单位一致",text.equals("0.0002") && PendingInput.state(field)==PendingInput.CLEAN
                && f.provenance().pixelText().contains("0.0002 µm"));
        f.setPixelUm(was*1000,MainFrame.PX_FILE);
        Guide guide=new Guide(f);
        try {
            String[] topics={"edge","bars","ruler","project","batch","report","keys"};
            File manual=new File("带 空格+标记/使用手册.html").getAbsoluteFile();
            for (int i=0;i<topics.length;i++) {
                guide.nav.setSelectedIndex(i);
                java.net.URI uri=guide.manualTopic(manual);
                if (!topics[i].equals(uri.getFragment()) || !manual.getPath().replace('\\','/').equals(
                        new File(java.net.URI.create(uri.toString().split("#")[0])).getPath().replace('\\','/')))
                    throw new AssertionError(uri);
            }
            check("七个帮助主题对应离线图文手册的正确章节",(SampleProjects.manual()!=null)
                    == (find(guide,JButton.class,b->"图文手册".equals(b.getText()))!=null));
            guide.nav.setSelectedIndex(0);
            guide.search.setText("ROI");
            int ix=guide.nav.getSelectedIndex();
            KeyStroke stroke=KeyStroke.getKeyStroke(KeyEvent.VK_DOWN,0);
            Object action=guide.search.getInputMap().get(stroke);
            guide.search.getActionMap().get(action).actionPerformed(new ActionEvent(guide.search,0,"down"));
            check("帮助搜索可用方向键切换主题",guide.nav.getSelectedIndex()==ix+1);
            guide.search.setText("Ctrl+Y");
            check("帮助可检索撤销与重做",guide.model.contains(6));
            guide.search.setText("RAW");
            check("RAW 搜索定位到标定与数据",guide.model.contains(2));
            if (ManualIndex.best("RAW")!=null) {
                check("RAW 检索直接显示导入步骤","raw".equals(guide.manualTopic(manual).getFragment())
                        && find(guide,JTextPane.class,b->"help.match".equals(b.getName())&&b.getText().contains("字节序"))!=null);
                guide.nav.setSelectedValue(2,true);
                check("手动切换后图文入口回到选中主题","ruler".equals(guide.manualTopic(manual).getFragment()));
                guide.search.setText("命名预设");
                check("可通过 F1 定位专题手册，浏览器地址只含章节标识",!guide.model.isEmpty()
                        && find(guide,JTextPane.class,b->"help.match".equals(b.getName()) && b.getText().contains("存为预设")
                                && !b.getText().contains("**") && !b.getText().contains("images/manual/"))!=null
                        && "templates".equals(guide.manualTopic(manual).getFragment()) && guide.manualTopic(manual).getQuery()==null);
                for (String[] pair:new String[][]{{"命名","naming"},{"批量分析","batch"},{"Ｃｔｒｌ＋Ｓ","compare"},
                        {"Ctrl+Shift+S","project"},{"全部帧平均","frames"},{"分享项目副本","share"},
                        {"45.55% 3.85","ctf"},{"添加文件夹","batch"},{"帧间汇总","repeat"},{"ImageJ","imagej"},
                        {"未保存","project"},{"保存项目副本","project"},{"另存","project"},{"测量方案","batch"},
                        {"CNR","quality"},{"FWHM","quality"},{"Nyquist","quality"},{"pixel pitch","pitch"},
                        {"um","pitch"},{"μm","pitch"},{"PSF","checks"},{"MTF50","edge-export"},
                        {"ISO 12233","validation"},{"gamma","frames"},{"Presampled MTF","compare"},
                        {"当前图表","edge-export"},{"按长度标定","ruler"},{"使用指南","keys"}}) {
                    guide.search.setText(pair[0]);
                    if(!pair[1].equals(guide.manualTopic(manual).getFragment())) throw new AssertionError(pair[0]);
                }
                for (int i=0;i<topics.length;i++) {
                    guide.search.setText(Guide.PAGES[i][1]);
                    if (!topics[i].equals(guide.manualTopic(manual).getFragment()))
                        throw new AssertionError("Topic search: "+Guide.PAGES[i][1]);
                }
                check("手册检索优先匹配功能和七个主题，支持多词和全角快捷键",true);
                guide.search.setText("术语");
                check("术语表在 F1 中保留英文全称且无表格标记",find(guide,JTextPane.class,
                        t->t.getText().contains("Modulation Transfer Function") && !t.getText().contains("| ---"))!=null);
                guide.search.setText("示例");
                check("F1 正文保留交叉引用文字并隐藏链接标记",find(guide,JTextPane.class,
                        t->t.getText().contains("第 28 节") && !t.getText().contains("](#"))!=null);
            }
            guide.search.setText("not-found-000");
            check("帮助无匹配时手册按钮定位目录",guide.model.isEmpty()
                    && "contents".equals(guide.manualTopic(manual).getFragment()));
        } finally {guide.dispose();}
    }

    private static void card(MainFrame f) {
        f.setSize(1030,675);
        f.validate();
        f.viewer.fit();
        f.lp.setThresholdForTest(45.5);
        f.validate();
        JFormattedTextField input=((JSpinner.NumberEditor)f.lp.thresholdSpinForTest().getEditor()).getTextField();
        int available=input.getWidth()-input.getInsets().left-input.getInsets().right;
        check("小窗口完整显示小数阈值",input.getFontMetrics(input.getFont()).stringWidth(input.getText())<=available
                && input.getText().replace(',','.').equals("45.5"));
        f.lp.setThresholdForTest(45.55);
        check("输入框显示值与实际判据精度一致",input.getText().replace(',','.').equals("45.55")
                && BatchDialog.current(f).description().contains("45.55%"));
        String html=LabExports.capture(f,true,false).render(Progress.NONE);
        check("图表与报告正文均保留 45.55% 判据",html.contains("CTF ≥ 45.55%")
                && html.contains(">45.55%</text>") && !html.contains(">45.6%</text>"));
        f.lp.setThresholdForTest(45.5);
        int n=f.lp.resultForTest().groups.size();
        f.lp.toggleReferenceForTest(1);
        f.lp.deleteGroupForTest(3);
        check("线组删除不影响现有测量历史",f.lp.resultForTest().groups.size()==n-1 && f.lp.history().isEmpty());
        history(f,false);
        check("撤销删除恢复原线组与手动参照",f.lp.resultForTest().groups.size()==n && f.lp.resultForTest().reference.refLocked);
        history(f,true);
        check("重做删除恢复调整后的分组",f.lp.resultForTest().groups.size()==n-1);
        Line2D.Double line=f.viewer.getLine();
        double limit=f.lp.resultForTest().limit;
        key(f.viewer,KeyEvent.VK_ESCAPE);
        check("清除剖面后无过期结果",f.viewer.getLine()==null && f.lp.resultForTest()==null);
        history(f,false);
        check("撤销清除后恢复线宽、参照组、分组及阈值交点",line.getP1().equals(f.viewer.getLine().getP1())
                && f.lp.lineWidthForTest()==35 && f.lp.resultForTest().groups.size()==n-1
                && f.lp.resultForTest().reference.refLocked && f.lp.resultForTest().limit==limit);
        f.lp.save();
        history(f,false);
        check("撤销剖面编辑不会删除已保存测量",f.lp.history().size()==1 && f.lp.resultForTest().groups.size()==n);
        f.lp.setToolForTest(ImageViewer.TOOL_RECT);
        check("更换剖面工具后历史分离",!f.lp.selections.available(false) && !f.lp.selections.available(true));
        List<Rectangle2D> labels=new java.util.ArrayList<>();
        for (int j=0;j<20;j++)LinePairMode.placeLabel(labels,6*j,45,new double[]{0,1},6,26,15,108,70);
        boolean ok=labels.size()>1;
        for(int i=0;i<labels.size();i++) {
            ok &= new Rectangle(108,70).contains(labels.get(i));
            for(int j=0;j<i;j++)ok &= !labels.get(i).intersects(labels.get(j));
        }
        check("窄画布标签不相交且不越界",ok);
    }

    private static void batch(MainFrame f,File samples) {
        BatchDialog dialog=new BatchDialog(f);
        try {
            File edge=new File(samples,"示例_模拟钨刃边_139um.tif"), bars=new File(samples,"示例_模拟线对卡_50um.tif");
            File c=new File(samples,"compare/edge-sigma-0.8px.tif");
            check("按文件夹导入时只展开本层图像",BatchDialog.expand(Collections.singletonList(c.getParentFile()),Progress.NONE).size()==3);
            dialog.addInputs(Arrays.asList(edge,bars,c,edge));
            JTable rows=find(dialog,JTable.class,t->"batch.inputs".equals(t.getName()));
            check("批量导入去除重复路径",rows.getRowCount()==3);
            find(dialog,JButton.class,b->"检查输入".equals(b.getText())).doClick(0);
            check("兼容性检查显示就绪与跳过，读数留空","就绪".equals(rows.getValueAt(0,1))
                    && "跳过".equals(rows.getValueAt(1,1)) && "—".equals(rows.getValueAt(0,2)));
            JCheckBox filter=find(dialog,JCheckBox.class,b->b.getText().contains("仅看"));
            filter.doClick(0);
            check("仅看异常显示两条跳过项",rows.getRowCount()==2);
            rows.getRowSorter().toggleSortOrder(0);
            int index=bars.getName().equals(rows.getValueAt(0,0))?0:1;
            rows.setRowSelectionInterval(index,index);
            find(dialog,JButton.class,b->"移除所选".equals(b.getText())).doClick(0);
            check("筛选和排序后移除的是选中的文件",rows.getRowCount()==1 && c.getName().equals(rows.getValueAt(0,0)));
            filter.doClick(0);
            check("未显示的正常文件保持原状",rows.getRowCount()==2 && "就绪".equals(rows.getModel().getValueAt(0,1)));
            find(dialog,JCheckBox.class,b->b.getText().contains("统一使用")).doClick(0);
            check("切换标定方案清除过期结论","待测".equals(rows.getValueAt(0,1)) && "待测".equals(rows.getValueAt(1,1)));
        } finally { dialog.dispose(); }
    }

    private static void queued(MainFrame f, File tmp) throws Exception {
        File copy=new File(tmp,"排队保存.rsproj");
        io(done->f.writeProject(copy,done));
        CompletableFuture<String> second = new CompletableFuture<>();
        event(()->{
            f.validate();
            ImageViewer v=f.viewer; v.fit();
            Rectangle old=v.getRoi();
            int x=(int)v.sx(old.getCenterX()), y=(int)v.sy(old.getCenterY());
            f.saveProject(false);
            f.writeProject(copy,second::complete);
            mouse(v,MouseEvent.MOUSE_PRESSED,x,y);
            mouse(v,MouseEvent.MOUSE_DRAGGED,x+75,y);
            check("排队保存时可以开始下一次拖动",v.isEditing() && !old.equals(v.getRoi()));
            return null;
        });
        String blocked=second.get(15, TimeUnit.SECONDS);
        Rectangle saved=ProjectIO.rect(Json.obj(ProjectIO.read(copy),"edge"),"roi");
        event(()->{
            key(f.viewer,KeyEvent.VK_ESCAPE);
            check("排队保存拒绝未落定坐标，Esc 后读数与项目一致",blocked!=null && saved.x==350 &&
                    saved.equals(f.viewer.getRoi()) && !f.projectChanged() && !f.savingForTest());
            double originalPitch=((Number)f.pixelSpinner().getValue()).doubleValue();
            f.setPixelUm(100000,MainFrame.PX_MANUAL);
            String text=Exporter.summary(f.edge.currentResult(),"sample");
            check("摘要保留 0.01 lp/mm 以下的非零交点",text.contains("MTF20 = 0.002512 lp/mm"));
            File csv=new File(tmp,"低频.csv");
            Exporter.mtfCsv(csv,f.edge.currentResult(),f.edge.settingsForTest(),"sample",saved);
            int n=0; double last=-1;
            for (String row:Files.readAllLines(csv.toPath())) {
                if (row.isEmpty() || !Character.isDigit(row.charAt(0))) continue;
                double value=Double.parseDouble(row.split(",")[1]);
                if (value<=last) throw new AssertionError(row);
                last=value; n++;
            }
            check("大像素间距的 MTF 频率轴无重叠",n==f.edge.currentResult().freq.length);
            f.setPixelUm(originalPitch,MainFrame.PX_FILE);
            return null;
        });
    }

    private static void precision(MainFrame f,File samples,File tmp) throws Exception {
        event(()->{f.lp.setNominalForTest(0,"1.000001");return null;});
        io(done->f.writeProject(new File(tmp,"标称精度.rsproj"),done));
        event(()->{
            f.lp.setNominalForTest(0,"1.000002");
            check("标称值末位修改也触发未保存提示",f.projectChanged());
            history(f,false);
            check("撤销末位修改恢复已保存状态",!f.projectChanged());
            return null;
        });
        java.util.Map<String,Object> project=ProjectIO.read(new File(samples,"CTF.rsproj"));
        Json.obj(project,"image").put("path",new File(samples,"示例_模拟线对卡_50um.tif").getAbsolutePath());
        java.util.Map<String,Object> entry=new java.util.LinkedHashMap<>();
        entry.put("op","nominal");entry.put("a",617);entry.put("b",.52);entry.put("value",9.57);
        Json.obj(project,"lp").put("edits",Collections.singletonList(entry));
        File deferred=new File(tmp,"待匹配.rsproj");
        ProjectIO.write(deferred,project);
        io(done->f.openProject(deferred,done));
        event(()->{
            find(f.lp.side(),JButton.class,b->"重新识别".equals(b.getText())).doClick(0);
            check("清除待匹配标称值也触发未保存提示",f.projectChanged() && f.lp.editsForTest().isEmpty());
            history(f,false);
            check("撤销重新识别恢复暂未匹配的调整",!f.projectChanged() && f.lp.editsForTest().size()==1);
            f.lp.setSpec("");
            f.setPixelUm(100000,MainFrame.PX_MANUAL);
            check("低频线对下限不会舍入为零",f.lp.resultForTest().limitDisplay().contains("0.002999"));
            f.setPixelUm(0,MainFrame.PX_NONE);
            check("缺少标称值不报像素超限",!f.lp.resultForTest().allWarnings().toString().contains("超出软件可设范围"));
            f.lp.setNominalForTest(0,"1");f.lp.setNominalForTest(1,"2.5");
            check("标称值冲突时保留实际原因",f.lp.resultForTest().allWarnings().toString().contains("不一致"));
            f.resetProjectForTest();
            f.setImage(ImageOpener.open(new File(samples,"示例_模拟线对卡_50um.tif")),null,null,1);
            return null;
        });
        io(done->f.openProject(new File(samples,"CTF.rsproj"),done));
    }

    /** Keep both saves in the same event so the first worker cannot finish on the EDT between clicks. */
    private static void saveAsQueue(MainFrame f,File tmp,File original) throws Exception {
        Files.write(original.toPath(),new byte[]{'\n'},java.nio.file.StandardOpenOption.APPEND);
        String external=ProjectIO.sha256(original);
        File next=new File(tmp,"新项目.rsproj");
        io(done->{
            f.writeProject(next,done);
            f.lp.setThresholdForTest(28.25);
            f.saveProject(false);
        });
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
        while(event(f::savingForTest) && System.nanoTime()<deadline) Thread.sleep(25);
        check("另存中再次保存不改写旧项目",external.equals(ProjectIO.sha256(original))
                && event(()->next.equals(f.projectFileForTest()) && !f.savingForTest()));
        String revision=ProjectIO.sha256(next);
        check("排队保存在新文件中写入最新编辑和版本",Json.num(Json.obj(ProjectIO.read(next),"lp"),"threshold")==28.25
                && event(()->revision.equals(f.projectRevision()) && !f.projectChanged()));

        // Change the destination inside the actual confirmation dialog, before the worker starts.
        File target=new File(tmp,"已存在.rsproj");
        Files.copy(next.toPath(),target.toPath());
        CompletableFuture<String> conflict=new CompletableFuture<>();
        javax.swing.Timer timer=event(()->{
            javax.swing.Timer monitor=new javax.swing.Timer(50,null);
            monitor.addActionListener(e->{
                for(Window w:Window.getWindows()) if(w instanceof JDialog && w.isShowing()) {
                    JDialog dialog=(JDialog)w;
                    JFileChooser chooser=find(w,JFileChooser.class,c->true);
                    if(chooser!=null) { chooser.setSelectedFile(target); chooser.approveSelection(); return; }
                    if("文件已存在".equals(dialog.getTitle())) {
                        try { Files.write(target.toPath(),new byte[]{'\n'},java.nio.file.StandardOpenOption.APPEND); }
                        catch(java.io.IOException ex) { conflict.completeExceptionally(ex); dialog.dispose(); return; }
                        find(w,JOptionPane.class,p->true).setValue(JOptionPane.YES_OPTION);
                        return;
                    }
                    if("保存冲突".equals(dialog.getTitle())) {
                        monitor.stop();
                        dialog.dispose();
                        conflict.complete(f.statusForTest());
                        return;
                    }
                }
            });
            f.lp.setThresholdForTest(31.5);
            monitor.start();
            f.saveProject(true);
            f.saveProject(false);
            return monitor;
        });
        try { conflict.get(12,TimeUnit.SECONDS); }
        finally { event(()->{timer.stop();return null;}); }
        check("另存冲突取消排队保存，保留更改与原绑定",event(()->!f.savingForTest() && f.projectChanged()
                && next.equals(f.projectFileForTest()) && !f.getTitle().contains("只读") && f.lp.thresholdForTest()==31.5)
                && revision.equals(ProjectIO.sha256(next)) && target.length()==next.length()+1);
        io(done->f.writeProject(next,done));
    }

    private static void viewBounds(MainFrame f,File samples,File tmp) throws Exception {
        File turned=new File(tmp,"摆正整幅.rsproj"), plain=new File(tmp,"恢复方向.rsproj");
        Rectangle full=event(()->{
            f.setMode(f.lp);
            f.setImage(ImageOpener.open(new File(samples,"示例_倾斜线对卡_50um.tif")),null,null,1);
            if(f.view().isIdentity()) f.toggleStraighten();
            Rectangle selection=new Rectangle(4,f.viewer.imageHeight()/2-30,f.viewer.imageWidth()-8,60);
            f.lp.importRect(selection);
            check("摆正画布允许宽于原图的矩形",selection.width>f.img.width()
                    && selection.equals(f.lp.resultForTest().profile.rect));
            return selection;
        });
        io(done->f.writeProject(turned,done));
        io(done->f.openProject(turned,done));
        event(()->{
            check("摆正项目重开时按旋转后的画布恢复矩形",full.equals(f.viewer.getRoi())
                    && full.equals(f.lp.resultForTest().profile.rect) && !f.getTitle().contains("只读"));
            f.toggleStraighten();
            Rectangle box=f.viewer.getRoi();
            check("恢复原方向后显示和测量使用同一矩形",box.x==0 && box.width==f.img.width()
                    && box.equals(f.lp.resultForTest().profile.rect) && f.lp.resultForTest().groups.size()==7
                    && f.statusForTest().contains("裁至"));
            return null;
        });
        io(done->f.writeProject(plain,done));
        io(done->f.openProject(plain,done));
        check("原方向保存重开后仍为七组且重算一致",event(()->f.lp.resultForTest().groups.size()==7
                && f.viewer.getRoi().equals(f.lp.resultForTest().profile.rect)
                && f.lastProjectReport.contains("重新计算的结果与保存时一致")));
        java.util.Map<String,Object> data=ProjectIO.read(turned);
        Json.obj(data,"edge").put("roi",Arrays.asList(350,-10,160,260));
        data.put("mode","edge");
        File old=new File(tmp,"越界项目.rsproj");
        ProjectIO.write(old,data);
        io(done->f.openProject(old,done));
        event(()->{
            check("旧项目越界时仅保留有效部分，并保护原文件",new Rectangle(350,0,160,250).equals(f.edge.roiForTest())
                    && f.viewer.getRoi().equals(f.edge.roiForTest()) && f.getTitle().contains("只读")
                    && f.statusForTest().contains("选区越界") && f.lastProjectReport.contains("刃边选区超出视图"));
            f.setMode(f.lp);
            check("后台恢复的线对矩形不受刃边画布限制",full.equals(f.viewer.getRoi())
                    && full.equals(f.lp.resultForTest().profile.rect));
            return null;
        });
        Json.obj(data,"lp").put("rect",Arrays.asList(350,-900,160,260));
        ProjectIO.write(old,data);
        io(done->f.openProject(old,done));
        event(()->{
            f.setMode(f.lp);
            check("完全在视图外的矩形不会移到边缘参与测量",f.viewer.getRoi()==null && f.lp.resultForTest()==null
                    && f.lastProjectReport.contains("线对选区在视图外"));
            return null;
        });
    }

    private static void recordsTitle(File samples,File tmp) throws Exception {
        File only=new File(tmp,"仅含记录.rsproj");
        java.util.Map<String,Object> data=ProjectIO.read(new File(samples,"Compare.rsproj"));
        data.remove("image");
        ProjectIO.write(only,data);
        MainFrame frame=event(()->{MainFrame result=new MainFrame(false);result.setVisible(true);return result;});
        try {
            io(done->frame.openProject(only,done));
            event(()->{frame.edge.setRecordVisibleForTest(0,false);return null;});
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
            while(!event(()->frame.getTitle().contains("未保存")) && System.nanoTime()<deadline) Thread.sleep(60);
            check("只恢复记录时修改可见性也显示未保存",event(()->frame.img==null && frame.projectFileForTest()==null
                    && frame.recordsUnsaved() && frame.getTitle().contains("未保存")));
        } finally { event(()->{frame.dispose();return null;}); }
    }

    static void run(MainFrame f,File samples,File tmp) throws Exception {
        io(done->f.openProject(new File(samples,"MTF.rsproj"),done));
        queued(f,tmp);
        event(()->{edge(f); batch(f,samples); calibration(f); charts();return null;});
        io(done->f.openProject(new File(samples,"CTF.rsproj"),done));
        precision(f,samples,tmp);
        event(()->{
            check("新项目不继承之前的选区历史",!f.edge.selections.available(false) && !f.edge.selections.available(true));
            card(f);return null;
        });
        File project=new File(tmp,"并发保存.rsproj"),copy=new File(tmp,"另存.rsproj");
        io(done->f.writeProject(project,done));
        io(done->f.writeProject(project,done));
        String old=ProjectIO.sha256(project);
        check("保存后更新磁盘版本标识",event(()->old.equals(f.projectRevision())));
        Files.write(project.toPath(),new byte[]{'\n'},java.nio.file.StandardOpenOption.APPEND);
        String changed=ProjectIO.sha256(project);
        CompletableFuture<String> result=new CompletableFuture<>();
        event(()->{
            f.lp.setThresholdForTest(25.5);
            javax.swing.Timer monitor=new javax.swing.Timer(40,null);
            monitor.addActionListener(e->{
                for(Window window:Window.getWindows())if(window instanceof JDialog && window.isShowing()
                        && "保存冲突".equals(((JDialog)window).getTitle())){
                    monitor.stop();
                    window.dispose();
                }
            });
            monitor.start();
            f.writeProject(project,err->{monitor.stop();result.complete(err);});
            return null;
        });
        String error=result.get(12,TimeUnit.SECONDS);
        check("保存冲突时保留外部文件和未保存的编辑",error!=null && changed.equals(ProjectIO.sha256(project))
                && event(()->f.projectChanged() && f.lp.thresholdForTest()==25.5));
        io(done->f.writeProject(copy,done));
        check("另存副本后恢复可写状态",event(()->!f.projectChanged() && !f.getTitle().contains("只读"))
                && changed.equals(ProjectIO.sha256(project)) && Json.num(Json.obj(ProjectIO.read(copy),"lp"),"threshold")==25.5);
        saveAsQueue(f,tmp,copy);
        viewBounds(f,samples,tmp);
        recordsTitle(samples,tmp);
    }
}
