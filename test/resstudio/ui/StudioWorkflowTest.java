package resstudio.ui;

import resstudio.core.*;
import resstudio.io.*;
import java.awt.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.*;
import static resstudio.ui.ReleaseWorkflowTest.*;

final class StudioWorkflowTest {
    static void run(MainFrame f,File samples,File tmp)throws Exception {
        io(done->f.openProject(new File(samples,"CTF.rsproj"),done));
        event(()->{
            check("旧项目未继承线对历史",f.lp.history().isEmpty());
            Guide guide=new Guide(f);guide.setVisible(true);
            check("F1 定位当前模式且允许对照操作",guide.nav.getSelectedIndex()==1 && !guide.isModal());
            guide.search.setText("ROI");check("按帮助正文筛选主题",guide.model.contains(4));
            guide.search.setText("abc123xyz");check("检索无结果可清空",guide.model.isEmpty());
            guide.search.setText("");check("清除搜索恢复所有主题",guide.model.size()==Guide.PAGES.length);
            guide.dispose();
            f.lp.save();
            f.lp.setThresholdForTest(45.5);f.lp.save();
            check("批量预览直接展示当前判据",BatchDialog.current(f).description().contains("CTF ≥ 45.5%"));
            String[] row={"001","sample.tif","完成","","","","cycles/pixel","","0.75","MTF10 ≥ 奈奎斯特频率",""};
            check("批量表保留奈奎斯特提示，缺失交点不附单位",BatchDialog.explanation(false,row).equals(row[9])
                    && "未找到 MTF20 交点".equals(BatchDialog.reading(false,row)));
            check("不同阈值各自保留判定结果",f.lp.history().size()==2 && f.lp.history().get(0).passing==6 &&
                    f.lp.history().get(1).passing==3.5 && "3.86".equals(f.lp.history().get(1).limit) && f.projectChanged());
            check("工程改动提示线对历史",f.changeSummary().contains("线对历史"));
            f.lp.toggleReferenceForTest(1);
            f.lp.setNominalForTest(0,"1");
            f.lp.save();
            check("手动参照和标称值存入快照",f.lp.history().get(2).reference.startsWith("手动")
                    && f.lp.history().get(2).setupText().contains("nominal"));
            f.lp.setCriterionForTest(1);
            check("不同指标的历史不叠加",!f.lp.chartCaption().toString().contains(f.lp.history().get(0).legend()));
            f.lp.setCriterionForTest(0);
            check("切回 CTF 恢复已选叠加",f.lp.chartCaption().toString().contains(f.lp.history().get(0).legend()));
            CardHistoryDialog d=new CardHistoryDialog(f,f.lp.history(),f.lp::setHistory);
            JTable grid=find(d,JTable.class,t->"history".equals(t.getName()));
            grid.setValueAt(false,0,0);
            NamingWorkflowTest.button(d,"移除所选").doClick();
            NamingWorkflowTest.button(d,"取消").doClick();
            check("取消历史编辑保留全部选择",f.lp.history().size()==3&&f.lp.history().get(0).visible);
            String html=LabExports.capture(f,true,true).render(Progress.NONE);
            check("报告含阈值和逐组判定依据",html.contains("45.5%") && html.contains("峰值 / 谷值")&&!html.contains("[目录已隐藏]"));
            return null;
        });
        File dest=new File(tmp,"历史.rsproj");
        io(done->f.writeProject(dest,done));
        io(done->f.openProject(dest,done));
        event(()->{
            check("线对历史重开后保持手动设置与两个阈值",!f.projectChanged()&&f.lp.history().size()==3&&f.lp.history().get(2).reference.startsWith("手动")
                    && f.lp.history().get(1).threshold==.455 && f.lp.history().get(0).threshold==.10);
            check("大任务运行在后台、进度窗口保持响应",WorkDialog.run(f,"测试",p->{
                if(SwingUtilities.isEventDispatchThread())return false;
                p.step(50,"校验");SwingUtilities.invokeAndWait(()->{});return true;
            }));
            javax.swing.Timer stop=new javax.swing.Timer(20,null);
            stop.addActionListener(e->{for(Window w:Window.getWindows())if(w instanceof WorkDialog && w.isShowing()){
                JButton b=find(w,JButton.class,t->"取消".equals(t.getText()));stop.stop();b.doClick();return;
            }});
            stop.start();
            try{
                WorkDialog.run(f,"测试取消",p->{long start=System.nanoTime();while(System.nanoTime()-start<3_000_000_000L){
                    Progress.check();java.util.concurrent.locks.LockSupport.parkNanos(3_000_000);
                }return 0;});
                check("后台任务收到取消",false);
            }catch(CancellationException expected){check("后台任务收到取消",true);}
            finally {stop.stop();}
            return null;
        });
    }
}
