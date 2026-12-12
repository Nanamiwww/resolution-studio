# 从源码构建

在仓库根目录或已解压的源码包中运行。需要 JDK 17 和 Python 3.8 或更新版本。将 `JAVA_HOME` 指向 JDK，或将其 `bin` 目录加入 `PATH`。

```bash
python build.py --ui
```

Windows 和带图形桌面的 Linux 可直接运行。无桌面的 Linux 可运行 `xvfb-run -a python build.py --ui`。仅运行算法回归时使用 `python build.py`。`build.sh` 也接受相同参数。

构建会从固定提交取得 ImageJ 和 FlatLaf 源码，核对 SHA-256 后编译。离线时，把已校验的 `imagej.zip` 和 `flatlaf.zip` 放在 `RESSTUDIO_DEPS` 指向的目录。上游提交、散列值和构建选项见 [build.py](../build.py)。

`dist/` 中的完整包包含独立版、插件、示例、离线图文及纯文本手册、许可及源码。单独发布的源码包与完整包中的 `源码.zip` 内容相同。`SHA256SUMS.txt` 记录两个 ZIP 和当前独立 PDF 手册的哈希。要复建已发布版本，请检出对应标签。

## 单独生成图文手册

```bash
python scripts/manual.py _build/manual/使用手册.html
```

[手册正文](manual.md)同时用于源码阅读和离线打包。插图放在 `docs/images/manual/`，使用带说明的 Markdown 图片引用，图中编号与下方步骤一一对应。新增章节时同步更新页首索引、锚点和两位章节编号。构建会核对版本、目录、F1 主题链接和插图引用，并检查从源码提取的固定控件名和主窗口快捷键是否出现在正文中。动态图标、菜单和手势需另外实测。插图会内嵌到同一个 HTML 文件。F1 和 HTML 共用章节名、正文和 `scripts/manual.py` 中的优先匹配词。JAR 仅内嵌轻量文本索引，搜索内容留在本机。要生成纸质版，在浏览器打开 HTML，选择 A4 纸张，关闭浏览器页眉和页脚，打印全部章节。

### 更新 PDF 手册

在浏览器打开上一步生成的 HTML，选择 A4、默认缩放、背景图形，关闭浏览器页眉和页脚。将全部章节打印到 `docs/downloads/Resolution-Studio-manual.pdf`。核对版本、插图、分页、目录和返回链接后，运行以下命令记录这一对文件的 SHA-256。

```bash
python scripts/manual.py _build/manual/使用手册.html --record-pdf
```

将 PDF 和同目录的 `Resolution-Studio-manual.sha256` 一起提交。普通构建会跳过与当前网页不匹配的打印版。标签构建会检查两份文件的校验值，避免继续发布旧手册。已核验的 PDF 随源码归档，复建时无需安装字体或浏览器。

## 发布说明

Windows 和 Ubuntu 的 GitHub Actions 会分别构建并测试。推送与程序版本一致的 `v` 标签后，发布任务从已通过检查的构建取包，复核清单的 SHA-256，再创建 Release。

每版的中英文更新及升级提示放在 `docs/releases/v<版本>.md`。下载链接根据该次构建的 `SHA256SUMS.txt` 生成。使用新版本的 `-app.zip` 和历史完整包的原文件名均可生成直链。预览时运行以下命令，将版本替换为要核对的标签。

```bash
python scripts/release_notes.py v1.8.0 dist/SHA256SUMS.txt
```

发布新版本时，同步更新 `CITATION.cff` 的版本、发布日期及发布页，补充[更新记录](../CHANGELOG.md)，检查中英文 README 与手册。标签构建会核对程序版本、手册、引用信息、更新记录与中英文发布说明。更新在线手册、中英文首页及使用说明中的 PDF 直链，确保文件名与版本一致。历史样本和实拍对照应保留取得读数时的版本。

## 更新示例

把示例及对应导出文件放在 `samples/`。项目中的图像引用要保留相对路径，清除本机路径信息。更新后运行 `python scripts/examples.py --write` 重建下载包，再将 ZIP 解压至其他目录，打开每个项目核对图像与重算结果。提交示例和 ZIP 前运行 `python scripts/examples.py`，构建也会检查项目指向的 TIFF、SHA-256 和下载包的文件内容。
