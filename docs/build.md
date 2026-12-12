# 从源码构建

在仓库根目录或已解压的源码包中运行。需要 JDK 17 和 Python 3.8 或更新版本。将 `JAVA_HOME` 指向 JDK，或将其 `bin` 目录加入 `PATH`。

```bash
python build.py --ui
```

Windows 和带图形桌面的 Linux 可直接运行。无桌面的 Linux 可运行 `xvfb-run -a python build.py --ui`。仅运行算法回归时使用 `python build.py`。`build.sh` 也接受相同参数。

构建会从固定提交取得 ImageJ 和 FlatLaf 源码，核对 SHA-256 后编译。离线时，把已校验的 `imagej.zip` 和 `flatlaf.zip` 放在 `RESSTUDIO_DEPS` 指向的目录。上游提交、散列值和构建选项见 [build.py](../build.py)。

`dist/` 中的完整包包含独立版、插件、示例、离线文本手册、许可及源码。单独发布的源码包与完整包中的 `源码.zip` 内容相同。`SHA256SUMS.txt` 记录两个 ZIP 的哈希。要复建已发布版本，请检出对应标签。

## 发布说明

Windows 和 Ubuntu 的 GitHub Actions 会分别构建并测试。推送与程序版本一致的 `v` 标签后，发布任务从已通过检查的构建取包，复核清单的 SHA-256，再创建 Release。

每版的中英文更新及升级提示放在 `docs/releases/v<版本>.md`。下载链接根据该次构建的 `SHA256SUMS.txt` 生成。使用新版本的 `-app.zip` 和历史完整包的原文件名均可生成直链。预览时运行以下命令，将版本替换为要核对的标签。

```bash
python scripts/release_notes.py v1.6.0 dist/SHA256SUMS.txt
```

发布新版本时，同步更新 `CITATION.cff` 的版本、发布日期及发布页，补充[更新记录](../CHANGELOG.md)，检查中英文 README 与手册。标签构建会核对程序版本、手册、引用信息、更新记录与中英文发布说明。历史样本和实拍对照应保留取得读数时的版本。

## 更新示例

把示例及对应导出文件放在 `samples/`。项目中的图像引用要保留相对路径，清除本机路径信息。更新后运行 `python scripts/examples.py --write` 重建下载包，再将 ZIP 解压至其他目录，打开每个项目核对图像与重算结果。提交示例和 ZIP 前运行 `python scripts/examples.py`，构建也会检查项目指向的 TIFF、SHA-256 和下载包的文件内容。
