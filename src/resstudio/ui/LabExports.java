package resstudio.ui;

import resstudio.io.*;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.util.concurrent.CancellationException;

final class LabExports {
    private LabExports(){}
    private static void field(JPanel panel,int y,String label,JComponent c){
        GridBagConstraints g=new GridBagConstraints();
        g.gridy=y;g.anchor=GridBagConstraints.NORTHWEST;g.insets=new Insets(5,3,5,13);
        panel.add(new JLabel(label),g);g.weightx=1;g.fill=GridBagConstraints.HORIZONTAL;g.insets.right=3;
        panel.add(c,g);
    }
    static StudyReport capture(MainFrame app,boolean current,boolean saved){
        StudyReport report=new StudyReport();
        report.software=MainFrame.APP+" "+MainFrame.VERSION;
        if(current && app.activeMode()==app.edge && app.edge.currentResult()!=null)report.edge=app.edge.snapshot();
        if(current && app.activeMode()==app.lp && app.lp.result()!=null && !app.lp.result().groups.isEmpty())
            report.card=app.lp.snapshot(app.imageName());
        if(saved){
            report.edges.addAll(app.edge.frozenRecords());
            report.cards.addAll(app.lp.history());
        }
        return report;
    }
    static void report(MainFrame app){
        if(!app.commitPendingEdits("生成报告"))return;
        boolean current=app.activeMode()==app.edge?app.edge.currentResult()!=null:app.lp.result()!=null&&!app.lp.result().groups.isEmpty();
        boolean saved=app.edge.savedCount()>0||!app.lp.history().isEmpty();
        if(!current&&!saved){app.setStatus("请先完成测量");return;}
        JPanel form=new JPanel(new GridBagLayout());
        JTextField title=new JTextField((app.naming.project.isEmpty()?"":app.naming.project+" · ")+"空间分辨率测试报告",28);
        JTextField operator=new JTextField(),device=new JTextField();
        JTextArea notes=new JTextArea(3,30);notes.setLineWrap(true);
        JCheckBox a=new JCheckBox("当前模式的测量",current),b=new JCheckBox("全部已保存记录（含隐藏项）",saved);
        a.setEnabled(current);b.setEnabled(saved);
        field(form,0,"报告标题",title);field(form,1,"测量人",operator);field(form,2,"仪器",device);
        field(form,3,"备注",new JScrollPane(notes));field(form,4,"范围",a);field(form,5,"",b);
        field(form,6,"",Widgets.muted("离线 HTML，可在浏览器中打印为 PDF。"));
        if(JOptionPane.showOptionDialog(app,form,"实验报告",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,
                null,new String[]{"导出 HTML…","取消"},"导出 HTML…")!=0)return;
        if(!a.isSelected()&&!b.isSelected()){app.setStatus("未选择报告内容");return;}
        StudyReport report=capture(app,a.isSelected(),b.isSelected());
        if(!title.getText().trim().isEmpty())report.title=title.getText().trim();
        report.operator=operator.getText().trim();report.device=device.getText().trim();report.note=notes.getText().trim();
        File target=app.chooseSave("保存实验报告",app.baseName()+"_实验报告.html",".html");
        if(target==null)return;
        try{
            WorkDialog.run(app,"生成报告",p->{report.write(target,p);return true;});
            app.setStatus("已生成实验报告 · "+target.getName());
        }catch(CancellationException ex){app.setStatus("已取消报告导出");}
        catch(Exception e){error(app,e);}
    }
    static void share(MainFrame app,File project){
        if(project==null)return;
        try {
            String revision=app.projectRevision();
            SharePackage pack=WorkDialog.run(app,"准备分享副本",p->new SharePackage(project,revision));
            JPanel box=new JPanel(new BorderLayout(0,10));
            box.add(Widgets.title("项目副本使用相对路径，保留校验值和当前模板。"),BorderLayout.NORTH);
            JTextArea files=new JTextArea(pack.inventory(false),5,43);files.setEditable(false);files.setFont(Theme.font(Font.PLAIN,12));
            files.setCaretPosition(0);box.add(new JScrollPane(files));
            JPanel options=new JPanel(new GridLayout(0,1,0,6));
            JCheckBox paths=new JCheckBox("显示完整路径");
            paths.setEnabled(pack.count()>0);
            paths.addActionListener(e->{files.setText(pack.inventory(paths.isSelected()));files.setCaretPosition(0);});
            options.add(paths);
            JCheckBox originals=new JCheckBox("附带清单中的 "+pack.count()+" 个原始文件或快照");
            originals.setEnabled(pack.count()>0);options.add(originals);
            options.add(Widgets.muted("默认仅分享项目。线对历史仅含记录和参数。"));
            options.add(Widgets.muted("文件名、样品标签和原图内嵌信息仍保留，分享前请核对。"));
            box.add(options,BorderLayout.SOUTH);
            if(JOptionPane.showOptionDialog(app,box,"分享项目副本",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,
                    null,new String[]{"导出 ZIP…","取消"},"导出 ZIP…")!=0)return;
            boolean include=originals.isSelected();
            File target=app.chooseSave("保存分享包",app.baseName()+"_分享.zip",".zip");if(target==null)return;
            WorkDialog.run(app,"生成分享包",p->{pack.write(target,include,p);return true;});
            app.setStatus("已导出分享包 · "+target.getName());
        }catch(CancellationException ex){app.setStatus("已取消分享包导出");}
        catch(Exception e){error(app,e);}
    }
    private static void error(MainFrame app,Exception e){
        JOptionPane.showMessageDialog(app,e.getMessage(),"导出失败",JOptionPane.ERROR_MESSAGE);
    }
}
