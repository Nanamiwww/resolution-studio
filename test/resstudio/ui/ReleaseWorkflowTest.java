package resstudio.ui;

import ij.ImagePlus;
import ij.ImageStack;
import ij.WindowManager;
import ij.gui.Line;
import ij.plugin.PlugIn;
import ij.process.ByteProcessor;
import resstudio.core.LinePairAnalyzer;
import resstudio.core.Repeatability;
import resstudio.io.ImageOpener;
import resstudio.io.LoadedImage;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.prefs.*;

/** Runs the shipped entry points, using the real event thread, modal dialogs and project I/O. */
public class ReleaseWorkflowTest {
    public static class MemoryPreferences implements PreferencesFactory {
        private final Preferences root = new Node(null,"");
        public Preferences userRoot() { return root; }
        public Preferences systemRoot() { return root; }
    }
    static class Node extends AbstractPreferences {
        final Map<String,String> values=new HashMap<>();
        final Map<String,Node> nodes=new HashMap<>();
        Node(AbstractPreferences p,String n) { super(p,n); }
        protected void putSpi(String k,String v) { values.put(k,v); }
        protected String getSpi(String k) { return values.get(k); }
        protected void removeSpi(String k) { values.remove(k); }
        protected void removeNodeSpi() { values.clear(); nodes.clear(); }
        protected String[] keysSpi() { return values.keySet().toArray(new String[0]); }
        protected String[] childrenNamesSpi() { return nodes.keySet().toArray(new String[0]); }
        protected AbstractPreferences childSpi(String n) { return nodes.computeIfAbsent(n,k->new Node(this,k)); }
        protected void syncSpi() {}
        protected void flushSpi() {}
    }

    static int passed;
    static void check(String name,boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("  PASS  " + name); passed++;
    }
    static <T> T event(Callable<T> task) throws Exception {
        FutureTask<T> f=new FutureTask<>(task);
        SwingUtilities.invokeLater(f);
        return f.get(25,TimeUnit.SECONDS);
    }
    static <T extends Component> T find(Component root,Class<T> type,java.util.function.Predicate<T> accepted) {
        if (type.isInstance(root) && accepted.test(type.cast(root))) return type.cast(root);
        if (root instanceof Container) for (Component c:((Container)root).getComponents()) {
            T t=find(c,type,accepted); if(t!=null) return t;
        }
        return null;
    }
    static ImagePlus stack(boolean multi) {
        int planes=multi ? 12 : 3;
        ImageStack stack=new ImageStack(128,64);
        for(int i=1;i<=planes;i++) {
            byte[] data=new byte[128*64]; Arrays.fill(data,(byte)(10*i));
            stack.addSlice(new ByteProcessor(128,64,data));
        }
        ImagePlus image=new ImagePlus(multi?"zt.zip":"draft image",stack);
        if (multi) { image.setDimensions(2,3,2); image.setOpenAsHyperStack(true); image.setPosition(1,2,2); }
        else image.setSlice(3);
        Line line=new Line(12,21,103,21); line.setStrokeWidth(1); image.setRoi(line);
        return image;
    }
    static MainFrame window() {
        for(Window w:Window.getWindows()) if(w instanceof MainFrame && w.isShowing()) return (MainFrame)w;
        throw new AssertionError("应用入口没有打开主窗口");
    }
    static ij.CompositeImage wideComposite() {
        int n=640;
        float[] hidden=new float[n*n], active=new float[n*n];
        Arrays.fill(hidden,7);
        for (int y=0;y<n;y++) for (int x=0;x<n;x++)
            active[y*n+x]=(x%12<6?20:100)+(Math.abs(y-320)>250?1000:0);
        ImageStack stack=new ImageStack(n,n);
        stack.addSlice(new ij.process.FloatProcessor(n,n,hidden)); stack.addSlice(new ij.process.FloatProcessor(n,n,active));
        ImagePlus base=new ImagePlus("wide composite",stack); base.setDimensions(2,1,1);
        ij.CompositeImage imp=new ij.CompositeImage(base,ij.CompositeImage.COMPOSITE);
        imp.setActiveChannels("01");
        Line line=new Line(20,320,610,320); line.setStrokeWidth(600); imp.setRoi(line);
        return imp;
    }
    static void checkWide(MainFrame f) {
        check("COMPOSITE 保留可见通道，未显示的通道不参与分析","01".equals(f.img.visibleChannels) && f.img.value(20,320)==100);
        check("600 像素线宽在输入框和实际取样中一致",f.lp.lineWidthForTest()==600
                && ((Number)f.lp.widthSpinForTest().getValue()).intValue()==600
                && Math.abs(f.lp.resultForTest().profile.val[0]-265)<1e-6);
    }
    static void inspectStack(MainFrame f) {
        check("ImageJ 当前第 3 帧的灰度",f.img.getFrame()==3 && f.img.value(0,0)==30);
        Line2D.Double line=f.lp.lineForTest();
        check("导入 ImageJ 直线选区后保留剖面",line != null && f.viewer.getLine() != null);
        check("ImageJ 宽度 1 和像素中心坐标",f.lp.lineWidthForTest()==1 && line.x1==12.5 && line.y1==21.5 && line.x2==103.5);
    }
    static void answer(String label,Runnable action) {
        boolean[] clicked={false};
        javax.swing.Timer timer=new javax.swing.Timer(50,null);
        timer.addActionListener(e->{
            for(Window w:Window.getWindows()) if(w instanceof JDialog && w.isShowing()) {
                JButton button=find(w,JButton.class,b->label.equals(b.getText()));
                if(button!=null) { timer.stop(); clicked[0]=true; button.doClick(); return; }
            }
        });
        timer.start();
        try { action.run(); } finally { timer.stop(); }
        check("草稿保护显示并接受「"+label+"」",clicked[0]);
    }
    interface Io { void start(Consumer<String> done); }
    static void io(Io operation) throws Exception {
        CompletableFuture<String> finish=new CompletableFuture<>();
        event(()->{ operation.start(finish::complete); return null; });
        String err=finish.get(25,TimeUnit.SECONDS);
        if(err!=null) throw new AssertionError(err);
    }
    static void card(MainFrame f,File samples) {
        LoadedImage image=ImageOpener.open(new File(samples,"示例_模拟线对卡_50um.tif"));
        f.setImage(image,null,new Line2D.Double(53.5,286.5,729.5,286.5),35);
        f.lp.specFieldForTest().setText("1,1.5,2,2.5,3,3.5,4,5,6,7,8,9,10");
        f.lp.specFieldForTest().postActionEvent();
        int type=-1;
        for(double x:new double[]{53.5,53}) {
            f.lp.setLineForTest(new Line2D.Double(x,286.5,x+676,286.5),35);
            LinePairAnalyzer.Result r=f.lp.resultForTest();
            if(type<0) type=r.limitType;
            double ctf=r.groups.stream().filter(g->g.nominalLpMm==6).findFirst().get().ctf;
            check("线对界面平移半像素保持 6 lp/mm 达标和同一种判定",ctf>=.1 && r.limitType==type);
        }
        f.lp.setNominalForTest(0,"1.05");
        boolean[] next={false};
        answer("取消",()->f.whenSaved("打开新图像",false,()->next[0]=true,null));
        check("取消换图保留手工线组",!next[0] && !f.lp.editsForTest().isEmpty());
        answer("不保存，直接打开新图像",()->f.whenSaved("打开新图像",false,()->next[0]=true,null));
        check("明确放弃后允许换图",next[0]);
    }
    static void geometricScale(MainFrame f) {
        int w=512,h=40;
        byte[] v=new byte[w*h]; Arrays.fill(v,(byte)200);
        int[] left={30,278,402},period={32,16,8};
        for(int g=0;g<3;g++) for(int bar=0;bar<5;bar++) for(int y=0;y<h;y++)
            Arrays.fill(v,y*w+left[g]+bar*period[g],y*w+left[g]+bar*period[g]+period[g]/2,(byte)30);
        f.setImage(new LoadedImage(new ImagePlus("scale",new ByteProcessor(w,h,v)),null),null,new Line2D.Double(2.5,20.5,510.5,20.5),15);
        f.setPixelUm(0,MainFrame.PX_NONE);
        f.lp.specFieldForTest().setText("1,2,4,8"); f.lp.specFieldForTest().postActionEvent();
        check("歧义未消解时不显示可采用的标定",find(f.lp.side(),JButton.class,b->"采用".equals(b.getText()))==null);
        f.lp.setNominalForTest(0,"2");
        JButton use=find(f.lp.side(),JButton.class,b->"采用".equals(b.getText()));
        check("手动锚点使标定可用",use!=null); use.doClick();
        check("采用保留 15.625 µm 的完整精度",Math.abs(f.pixelMm()-.015625)<1e-9);
    }
    static void memoryRecords(MainFrame f, File samples) {
        f.setMode(f.edge);
        for(String name:new String[]{"camera-edge","camera-edge-blur"}) {
            LoadedImage disk=ImageOpener.open(new File(new File(samples,"实拍参考"),name+".tif"));
            ImagePlus imp=disk.original.duplicate(); imp.setTitle(name);
            f.setImage(new LoadedImage(imp,null),new Rectangle(0,0,imp.getWidth(),imp.getHeight()),null,1);
            f.edge.saveButtonForTest().doClick();
        }
        check("两个内存来源的 ROI 均可加入对比",f.edge.savedCount()==2);
        JPopupMenu menu=new JPopupMenu(); f.edge.fillExportMenu(menu);
        JMenuItem edit=find(menu,JMenuItem.class,b->b.getText().contains("汇总重复测量"));
        boolean[] edited={false}, grouped={false};
        javax.swing.Timer timer=new javax.swing.Timer(50,null);
        timer.addActionListener(e->{
            for(Window w:Window.getWindows()) if(w instanceof JDialog && w.isShowing()) {
                JTable detail=find(w,JTable.class,t->t.getColumnCount()==Repeatability.DETAIL.length);
                if(detail == null) continue;
                timer.stop();
                detail.setValueAt("同一条件",0,0); detail.setValueAt("同一条件",1,0);
                JTable sum=find(w,JTable.class,t->t.getColumnCount()==Repeatability.SUMMARY.length);
                edited[0]=sum!=null && sum.getRowCount()==1 && "2".equals(sum.getValueAt(0,sum.getColumnModel().getColumnIndex("记录数")));
                if (edited[0]) {
                    int column=sum.getColumnModel().getColumnIndex("MTF20 均值");
                    String value=(String)sum.getValueAt(0,column);
                    JLabel display=(JLabel)sum.prepareRenderer(sum.getCellRenderer(0,column),0,column);
                    grouped[0]="条件".equals(sum.getColumnName(1)) && column<7 && !value.isEmpty()
                            && resstudio.core.Numbers.decimal(Double.parseDouble(value),3).equals(display.getText())
                            && !value.equals(display.getText());
                }
                find(w,JButton.class,b->"关闭".equals(b.getText())).doClick();
            }
        });
        timer.start(); try { edit.doClick(); } finally { timer.stop(); }
        check("重复测量窗口编辑样品后实时汇总两个 ROI",edited[0]);
        check("重复测量优先显示条件和均值，显示修约不更改原数值",grouped[0]);
    }
    private static void importedBounds(File samples,File tmp) throws Exception {
        MainFrame f=event(()->{
            MainFrame frame=new MainFrame(true);
            frame.setVisible(true);
            frame.setMode(frame.edge);
            ImagePlus imp=ImageOpener.open(new File(samples,"示例_模拟钨刃边_139um.tif")).original;
            imp.setRoi(new ij.gui.Roi(350,-10,160,260));
            WindowManager.setTempCurrentImage(imp);
            frame.importFromImageJ();
            check("ImageJ 越界矩形只保留实际选择的像素并提示",new Rectangle(350,0,160,250).equals(frame.viewer.getRoi())
                    && frame.viewer.getRoi().equals(frame.edge.roiForTest()) && frame.statusForTest().contains("裁至"));
            return frame;
        });
        double measured=event(()->f.edge.currentResult().mtf10);
        File p=new File(tmp,"越界导入.rsproj");
        io(done->f.writeProject(p,done));
        io(done->f.openProject(p,done));
        event(()->{
            check("ImageJ 越界矩形保存重开后结果一致",f.edge.currentResult().mtf10==measured &&
                    f.lastProjectReport.contains("重新计算的结果与保存时一致"));
            f.dispose();
            WindowManager.setTempCurrentImage(null);
            return null;
        });
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory",MemoryPreferences.class.getName());
        Preferences.userRoot().node("resstudio").putBoolean("lpAutoStraighten",false);
        int exit=1;
        try {
            File samples=new File(args[0]), project=new File(args[1],"draft.rsproj");
            if ("standalone".equals(args[2])) {
                resstudio.App.main(new String[0]);
                event(()->{ MainFrame standalone=window(); check("独立程序入口来自发布 JAR",
                        standalone.getTitle().contains("Resolution Studio") && resstudio.App.class.getProtectionDomain().getCodeSource().getLocation().toString().endsWith("Resolution-Studio.jar"));
                    return null; });
                MainFrame standalone=event(ReleaseWorkflowTest::window);
                WorkspaceWorkflowTest.startup(standalone);
                NamingWorkflowTest.run(standalone, samples, new File(args[1]));
                StudioWorkflowTest.run(standalone,samples,new File(args[1]));
                WorkspaceWorkflowTest.run(standalone,samples,new File(args[1]));
                event(()->{ standalone.dispose(); return null; });
                System.out.println("Swing 独立程序 "+passed+" 项通过"); System.exit(0);
            }
            event(()->{
                ImagePlus source=stack(false);
                WindowManager.setTempCurrentImage(source);
                check("插件启动前 ImageJ 当前图像含直线选区",WindowManager.getCurrentImage()==source && source.getRoi() instanceof Line);
                PlugIn plugin=(PlugIn)Class.forName("Resolution_Studio").getDeclaredConstructor().newInstance();
                check("插件来自实际插件 JAR",plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toString().endsWith("Resolution_Studio.jar"));
                plugin.run(""); return null;
            });
            MainFrame f=event(ReleaseWorkflowTest::window);
            event(()->{
                inspectStack(f);
                boolean[] clean={false}; f.whenSaved("关闭",true,()->clean[0]=true,null);
                check("单纯浏览不提示保存",clean[0]);
                f.setFrameForTest(2,false); boolean[] discarded={false};
                answer("取消",()->f.whenSaved("关闭",true,()->discarded[0]=true,null));
                check("现有选区换帧会保护新测量",!discarded[0] && f.img.value(0,0)==20);
                f.setFrameForTest(3,false);
                f.setPixelUm(21.75,MainFrame.PX_MANUAL);
                f.lp.setLineForTest(new Line2D.Double(15.5,21.5,100.5,21.5),3);
                f.closeHook=()->{throw new AssertionError("意外关闭");};
                answer("取消",f::requestClose);
                return null;
            });
            CompletableFuture<Boolean> closed=new CompletableFuture<>();
            event(()->{
                f.closeHook=()->closed.complete(true);
                javax.swing.Timer target=new javax.swing.Timer(50,null);
                target.addActionListener(e->{
                    for(Window w:Window.getWindows()) if(w instanceof JDialog && w.isShowing()) {
                        JFileChooser chooser=find(w,JFileChooser.class,c->true);
                        if(chooser!=null) { target.stop(); chooser.setSelectedFile(project); chooser.approveSelection(); return; }
                    }
                });
                target.start(); try { answer("保存项目…",f::requestClose); } finally { target.stop(); }
                return null;
            });
            check("选择保存后完成写盘才继续关闭",closed.get(25,TimeUnit.SECONDS) && project.isFile());
            File[] sidecars=project.getParentFile().listFiles((d,n)->n.startsWith("rs-image-") && n.endsWith(".tif"));
            check("保存 ImageJ 内存图像快照",project.isFile() && sidecars!=null && sidecars.length==1);
            io(done->f.openProject(project,done));
            event(()->{
                check("重开项目恢复名称、灰度、帧和标定","draft image".equals(f.img.name) && f.img.value(0,0)==30
                        && f.img.getFrame()==3 && Math.abs(f.pixelMm()-.02175)<1e-10);
                check("重开项目恢复线宽和 ROI",f.lp.lineWidthForTest()==3 && f.lp.lineForTest().x1==15.5 && !f.projectChanged());
                WindowManager.setTempCurrentImage(stack(true)); f.importFromImageJ();
                check("多通道 Z/T 导入选中的第 2 层、第 2 时间点",f.img.frames()==6 && f.img.getFrame()==5
                        && f.img.value(0,0)>=90 && f.img.value(0,0)<=100);
                ij.CompositeImage single=new ij.CompositeImage(stack(true),ij.CompositeImage.GRAYSCALE);
                single.setPosition(2,2,2); WindowManager.setTempCurrentImage(single); f.importFromImageJ();
                check("ImageJ 单通道灰度显示保留实际选中的 C/Z/T",f.img.colorMode==2 && f.img.getFrame()==5 && f.img.value(0,0)==100);
                WindowManager.setTempCurrentImage(wideComposite()); f.importFromImageJ(); checkWide(f); return null;
            });
            File wide=new File(args[1],"wide.rsproj");
            io(done->f.writeProject(wide,done)); io(done->f.openProject(wide,done));
            event(()->{ checkWide(f); card(f,samples); geometricScale(f); memoryRecords(f,samples); return null; });
            File grouped=new File(args[1],"grouped.rsproj");
            io(done->f.writeProject(grouped,done)); io(done->f.openProject(grouped,done));
            File moved=new File(new File(args[1],"Save As"),"moved.rsproj");
            if(!moved.getParentFile().mkdir()) throw new AssertionError("无法创建测试目录");
            io(done->f.writeProject(moved,done));
            File[] copied=moved.getParentFile().listFiles((d,n)->n.startsWith("rs-image-") && n.endsWith(".tif"));
            check("另存时主图及其他测量的两份快照位于新目录",copied!=null && copied.length==2);
            for(File side:copied) {
                File original=new File(grouped.getParentFile(),side.getName());
                java.nio.file.Files.move(original.toPath(),new File(grouped.getParentFile(),"held-"+side.getName()).toPath());
            }
            io(done->f.openProject(moved,done));
            event(()->{
                check("原目录快照移开后仍能恢复另存项目主图",f.img!=null && f.img.file.getParentFile().equals(moved.getParentFile()));
                for(resstudio.core.Measurement record:f.edge.savedForTest()) check("换图后每个 ROI 的快照及样品标签均可恢复",
                        record.source.state()==resstudio.core.ImageSource.SAME && "同一条件".equals(record.sample));
                check("另存重开后采集标识与当前图像仍匹配",
                        f.img.source().acquisitionId!=null && f.img.source().acquisitionId.equals(f.edge.savedForTest().get(1).source.acquisitionId)
                        && Repeatability.tables(f.edge.savedForTest()).frames.size()==2);
                return null;
            });
            File historical=event(()->new File(f.edge.savedForTest().get(0).source.relativeTarget()));
            java.nio.file.Files.move(historical.toPath(),new File(args[1],"missing-history.tif").toPath());
            File kept=new File(new File(args[1],"Historical"),"available.rsproj");
            if (!kept.getParentFile().mkdir()) throw new AssertionError("无法创建历史测试目录");
            io(done->f.writeProject(kept,done));
            event(()->{
                check("历史快照缺失时新项目仍保存曲线并说明原因",kept.isFile() && f.statusForTest().contains("曲线和原有来源信息已保留"));
                f.dispose(); WindowManager.setTempCurrentImage(null); return null;
            });
            importedBounds(samples,new File(args[1]));
            System.out.println("Swing 插件工作流 "+passed+" 项通过"); exit=0;
        } catch(Throwable t) { t.printStackTrace(); }
        finally { System.exit(exit); }
    }
}
