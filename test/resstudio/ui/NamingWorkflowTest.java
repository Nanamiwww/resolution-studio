package resstudio.ui;

import java.io.File;
import java.util.List;
import javax.swing.*;
import resstudio.core.Measurement;
import resstudio.core.Naming;
import static resstudio.ui.ReleaseWorkflowTest.*;

final class NamingWorkflowTest {
    static JTextField text(JDialog d, String name) { return find(d, JTextField.class, t -> name.equals(t.getName())); }
    static JButton button(JDialog d, String name) { return find(d, JButton.class, b -> name.equals(b.getText())); }

    static void presetAction(NamingDialog dialog, String item, String input, String option) {
        boolean[] seen = {false};
        Timer timer = new Timer(40, null);
        timer.addActionListener(e -> {
            for (java.awt.Window w : java.awt.Window.getWindows()) {
                if (!(w instanceof JDialog) || !w.isShowing() || w.getOwner() != dialog) continue;
                timer.stop();
                seen[0] = true;
                if (input != null) {
                    JTextField field = find(w,JTextField.class,t -> true);
                    field.setText(input);
                    ((JDialog)w).getRootPane().getDefaultButton().doClick();
                } else button((JDialog)w, option).doClick();
                return;
            }
        });
        timer.start();
        try { find(dialog.presetMenu(), JMenuItem.class, b -> item.equals(b.getText())).doClick(); }
        finally { timer.stop(); }
        if (!seen[0]) throw new AssertionError(item);
    }

    static void run(MainFrame f, File samples, File tmp) throws Exception {
        io(done -> f.openProject(new File(samples, "MTF.rsproj"), done));
        event(() -> {
            NamingDialog d = new NamingDialog(f);
            check("预设菜单箭头使用矢量图标", button(d,"命名预设").getIcon() != null);
            text(d,"project").setText("探测器验证");
            text(d,"sample").setText("CN-01");
            text(d,"condition").setText("30 kV");
            text(d,"edgeRegion").setText("中心");
            text(d,"cardRegion").setText("边缘");
            text(d,"recordPattern").setText("{序号}_{样品}_{条件}_{区域}");
            text(d,"filePattern").setText("{未知字段}");
            check("模板无效时不允许应用", !button(d,"应用").isEnabled() && f.naming.project.isEmpty());
            text(d,"filePattern").setText("{标识}_{区域}_{类型}");
            presetAction(d,"存为预设…","常规 ROI",null);
            check("应用前不写入本机预设", new NamingPresets(f.prefs).names().isEmpty());
            button(d,"应用").doClick();
            NamingPresets saved = new NamingPresets(f.prefs);
            Naming pair = saved.get("常规 ROI");
            check("预设只保存规则，不保存样品", pair != null && pair.sample.isEmpty() && pair.project.isEmpty()
                    && pair.recordPattern.equals(f.naming.recordPattern) && pair.filePattern.equals(f.naming.filePattern));
            NamingDialog second = new NamingDialog(f);
            text(second,"sample").setText("新样品");
            text(second,"recordPattern").setText("{序号}");
            presetAction(second,"应用自定义预设…",null,"应用");
            check("选取预设不覆盖当前样品", text(second,"sample").getText().equals("新样品")
                    && text(second,"recordPattern").getText().equals(pair.recordPattern));
            presetAction(second,"删除预设…",null,"删除");
            button(second,"取消").doClick();
            check("取消不删除预设", new NamingPresets(f.prefs).get("常规 ROI") != null && f.naming.sample.equals("CN-01"));
            NamingPresets another = new NamingPresets(f.prefs);
            saved.put("常规 roi",Naming.DEFAULT);
            saved.put("按帧",new Naming("","","","","","{帧}_{序号}","{图像}_{帧}"));
            saved.apply();
            NamingPresets restored = new NamingPresets(f.prefs);
            check("多套模板可重载，忽略大小写更新同名预设", restored.names().size()==2
                    && restored.get("常规 ROI").recordPattern.equals(Naming.DEFAULT_RECORD)
                    && restored.get("按帧").filePattern.equals("{图像}_{帧}"));
            another.remove("常规 ROI");
            try { another.apply(); check("拦截过期预设", false); }
            catch (IllegalArgumentException conflict) { check("拦截过期预设",new NamingPresets(f.prefs).names().size()==2); }
            restored.remove("常规 ROI");
            restored.apply();
            check("应用后删除所选预设", new NamingPresets(f.prefs).names().size()==1 && new NamingPresets(f.prefs).get("按帧")!=null);
            check("命名进入项目变更跟踪", f.projectChanged() && f.changeSummary().contains("命名设置"));
            check("MTF、CTF 使用各自的区域", f.exportName(false,"MTF",".csv").equals("CN-01_30 kV_中心_MTF.csv")
                    && f.exportName(true,"CTF",".png").equals("CN-01_30 kV_边缘_CTF.png"));
            check("单曲线图保留区域", f.edge.chartCaption().toString().contains("中心"));
            for (int i = 0; i < 3; i++) f.edge.saveButtonForTest().doClick();
            List<Measurement> all=f.edge.records();
            check("连续编号且历史标签保留", all.size()==3 && all.get(2).name.equals("003_CN-01_30 kV_中心"));
            List<Measurement> copies = new java.util.ArrayList<>();
            for (Measurement m : all) copies.add(m.snapshot());
            copies.get(0).sourceFrame=10;
            copies.get(1).sourceFrame=2;
            copies.get(2).sourceFrame=1;
            RecordsDialog manual = new RecordsDialog(f,copies,null);
            JTable visible = find(manual,JTable.class,t -> "records".equals(t.getName()));
            visible.getRowSorter().toggleSortOrder(8);
            check("帧号按数值排序", visible.convertRowIndexToModel(0)==2 && visible.convertRowIndexToModel(2)==0);
            visible.editCellAt(0,0);
            ((JTextField)visible.getEditorComponent()).setText("新名称");
            button(manual,"应用更改").doClick();
            check("首次手动编辑后可直接应用", manual.applied && copies.get(2).name.equals("新名称"));
            manual.dispose();
            RecordsDialog records = new RecordsDialog(f, all, null);
            JTable grid = find(records, JTable.class, t -> "records".equals(t.getName()));
            text(records, "filter").setText("002_");
            button(records,"全选当前结果").doClick();
            text(records,"batchPattern").setText("001_CN-01_30 kV_中心");
            button(records,"生成预览").doClick();
            check("与隐藏行冲突会阻止应用", grid.getRowCount()==1 && !button(records,"应用更改").isEnabled());
            button(records,"撤销").doClick();
            text(records,"batchPattern").setText("复核_{原名}");
            button(records,"生成预览").doClick();
            check("预览不改变原记录", grid.getValueAt(0,0).toString().startsWith("复核_") && all.get(1).name.startsWith("002"));
            button(records,"取消").doClick();
            check("取消保留原名称", all.get(1).name.startsWith("002"));
            RecordsDialog batch = new RecordsDialog(f,all,null);
            grid = find(batch, JTable.class, t -> "records".equals(t.getName()));
            grid.getRowSorter().toggleSortOrder(0);
            grid.getRowSorter().toggleSortOrder(0);
            grid.setRowSelectionInterval(0,1);
            text(batch,"batchPattern").setText("重测_{序号}");
            button(batch,"生成预览").doClick();
            grid.setValueAt("40 kV", 0, 2);
            button(batch,"应用更改").doClick();
            check("按显示顺序只修改选中行", batch.applied && all.get(2).name.equals("重测_001")
                    && all.get(1).name.equals("重测_002") && all.get(0).name.startsWith("001_") && all.get(2).condition.equals("40 kV"));
            check("历史曲线保留原图、状态和条件", f.edge.chartCaption().toString().contains("40 kV")
                    && f.edge.chartCaption().toString().contains("139um") && all.get(0).result.mtf20==all.get(2).result.mtf20);
            return null;
        });
        File project = new File(tmp,"命名复核.rsproj");
        io(done -> f.writeProject(project,done));
        io(done -> f.openProject(project,done));
        event(() -> {
            check("重开无伪改动，回算和标签一致", !f.projectChanged() && f.naming.cardRegion.equals("边缘")
                    && f.edge.records().get(2).name.equals("重测_001") && f.lastProjectReport.contains("重新计算的结果与保存时一致"));
            check("下一编号跨保存恢复", f.edge.nextName(f.naming,System.currentTimeMillis()).startsWith("004_"));
            f.setMode(f.lp);
            f.setMode(f.edge);
            check("切换模式不改变项目",!f.projectChanged());
            return null;
        });
        io(done -> f.openProject(new File(samples,"CTF.rsproj"),done));
        event(() -> {
            check("读取旧工程不继承其他样品", f.naming.sample.isEmpty() && f.naming.project.isEmpty());
            f.lp.setThresholdForTest(45.5);
            f.setNaming(new Naming("","","","左侧","右侧", Naming.DEFAULT_RECORD, Naming.DEFAULT_FILE));
            check("小数阈值、最高达标组和线对区域进入 PNG 图注", f.lp.chartCaption().toString().contains("45.5%")
                    && f.lp.chartCaption().toString().contains("右侧") && !f.lp.chartCaption().toString().contains("左侧")
                    && f.lp.result().highestPassing==3.5 && f.lp.result().highest==6.0);
            f.setImage(resstudio.io.ImageOpener.open(new File(samples,"示例_模拟线对卡_50um.tif")),null,null,1);
            check("新图像清空区域和项目", f.naming.cardRegion.isEmpty() && f.naming.edgeRegion.isEmpty());
            return null;
        });
    }
}
