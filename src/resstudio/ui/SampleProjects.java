package resstudio.ui;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import resstudio.io.ProjectIO;

/** Only discover the sample projects shipped next to this application. Never search the user's working directory. */
final class SampleProjects {
    final String title, detail, icon;
    final File file;

    private SampleProjects(File file, String title, String detail, String icon) {
        this.file = file;
        this.title = title;
        this.detail = detail;
        this.icon = icon;
    }

    private static File bundledFile(String name) {
        try {
            URI location = MainFrame.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            if (!"file".equalsIgnoreCase(location.getScheme())) return null;
            File jar = new File(location);
            if (!jar.isFile()) return null;
            File folder = jar.getParentFile();
            if ("插件版".equals(folder.getName())) folder = folder.getParentFile();
            return folder == null ? null : new File(folder, name);
        } catch (Exception unavailable) {
            return null;
        }
    }

    static List<SampleProjects> available() { return list(bundledFile("示例图像")); }

    static File manual() {
        File f = bundledFile("使用手册.html");
        return f != null && f.isFile() ? f : null;
    }

    static List<SampleProjects> list(File dir) {
        List<SampleProjects> result = new ArrayList<>();
        if (dir == null) return result;
        for (String[] item : new String[][] {
                {"MTF", "刃边 MTF", "选区、倾角与频率响应", "edge"},
                {"CTF", "线对卡 CTF", "灰度剖面、参照组与判据", "bars"},
                {"Compare", "曲线对比", "比较三种模糊程度", "curves"}}) {
            File project = new File(dir, item[0] + ProjectIO.EXT);
            if (project.isFile()) result.add(new SampleProjects(project, item[1], item[2], item[3]));
        }
        return result;
    }

    static boolean bundled(File file) {
        for (SampleProjects sample : available()) {
            if (ProjectIO.normalized(sample.file).equals(ProjectIO.normalized(file))) return true;
            try { if (java.nio.file.Files.isSameFile(sample.file.toPath(), file.toPath())) return true; }
            catch (java.io.IOException | SecurityException ignored) {}
        }
        return false;
    }
}
