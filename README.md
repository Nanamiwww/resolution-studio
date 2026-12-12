# <img src="docs/images/icon.png" width="34" alt=""> Resolution Studio

在 Windows 或 ImageJ / Fiji 中测量刃边 **MTF** 与线对卡 **CTF**，比较曲线并保存选区和结果。

**[下载最新版](https://github.com/Nanamiwww/resolution-studio/releases/latest)** · **[示例工程 ZIP](https://github.com/Nanamiwww/resolution-studio/raw/main/docs/downloads/Resolution-Studio-examples.zip)** · [图文手册](docs/manual.md) · [PDF](https://github.com/Nanamiwww/resolution-studio/releases/download/v1.8.0/Resolution-Studio-1.8.0-manual.pdf) · [English](README.en.md) · [科研引用](CITATION.cff)

[![最新版本](https://img.shields.io/github/v/release/Nanamiwww/resolution-studio)](https://github.com/Nanamiwww/resolution-studio/releases/latest) [![Windows 和 Ubuntu 构建与测试](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml) [![自有代码 MIT 许可](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/images/edge.png">
  <img src="docs/images/edge-demo.gif" alt="拖动鼠标框选模拟钨刃边，依次点击 ESF、LSF 和 MTF，再点击加入对比。橙色圆环指示鼠标按下的位置。">
</picture>

**模拟钨刃边**　像素尺寸 139 µm，倾角 3.20°。图中选区的 MTF20 为 **1.81 lp/mm**，MTF10 为 **2.17 lp/mm**。[放大观看 17 秒演示](docs/images/edge-demo.gif) · [静态截图](docs/images/edge.png) · [查看导出图](samples/results/MTF.png)

## 开始测量

下载**应用完整包**并全部解压。包内含三套示例、图文手册和两种运行方式。

- **Windows 独立版**　双击 `启动 Resolution Studio.bat`。需要 Java 8 或更高版本，可用本机或 ImageJ / Fiji 自带的 Java。应用包未附 Java 运行时。
- **ImageJ / Fiji 插件**　将 `插件版/Resolution_Studio.jar` 复制到 `plugins` 目录并重启，选择 **Plugins → Resolution Studio**。可带入当前图像、选区和线宽。

在[启动页](docs/images/start.png)右侧选择 **刃边 MTF**，按 **F** 放大选区。切换 ESF、LSF 和 MTF 查看曲线。按 **Ctrl+S** 加入对比，按 **Ctrl+Shift+S** 保存项目副本。也可将单独下载的 `MTF.rsproj` 拖入窗口。[示例参数与预期结果](samples/README.md)

## 1.8.0 新功能

- **编辑选区**　Ctrl+Z 撤销，Ctrl+Y 重做。拖动时按 Esc 取消。已加入对比的测量保留原始选区和参数。
- **检查批量输入**　按 Ctrl+Shift+B，载入 ROI 方案并添加图像。先点「检查输入」查看异常，再移除不合适的文件。导出前请另行核对图像位置、方向与倍率。[批量操作图](docs/manual.md#batch)
- **保护项目**　随包示例默认只读。项目被移走、被其他窗口修改或正在保存时，可将当前编辑另存为副本。[项目核对与恢复](docs/manual.md#project)
- **查找操作**　按 F1 搜索功能或快捷键。点击「图文手册」查看带编号的操作图，可放大对照。单独安装插件也能检索正文。[30 节图文手册](docs/manual.md) · [快捷键](docs/manual.md#keys)

按 F2 设置标签与命名模板，Ctrl+Shift+P 导出离线实验报告。升级后请为旧项目保留副本，避免早期版本重新保存时丢失新字段。[完整更新记录](CHANGELOG.md)

## 线对卡能分辨到哪一组？

打开 **`CTF.rsproj`**。下图在 ImageJ 插件中用 35 像素宽的直线横穿模拟线对卡，以 1.00 lp/mm 组作参照，按 CTF ≥ 10% 判定。

![ImageJ 插件中的 50 µm 模拟线对卡、剖面选线、九个识别线组和 CTF 曲线](docs/images/plugin.png)

最高达标线组为 **6.00 lp/mm**。下一组 7.00 lp/mm 未分辨。假设该组 CTF 为零，程序估计阈值交点为 **约 6.01 lp/mm**。引用这个估计值时，请同时保留 6–7 lp/mm 区间和判定条件。[线组数据](samples/results/CTF.csv) · [CTF 图表](samples/results/CTF.png)

## 比较多个选区与样品

打开 **`Compare.rsproj`**，在「对比记录」中勾选或隐藏曲线。下图固定像素尺寸和选区，只改变模拟刃边的高斯模糊 σ。从 0.8 增至 1.1、1.6 像素时，MTF20 依次为 **2.40、1.80、1.26 lp/mm**。

![深色模式下叠加三条模拟刃边 MTF 曲线，橙色、蓝色和青绿色分别对应 0.8、1.1 和 1.6 像素的高斯模糊](docs/images/compare-dark.png)

在自己的图像上测量后点「加入对比」，再换选区或图像。重复测量可按样品、方向和方法分别统计，帧间汇总对各帧均值等权。

- **导入与标定**　支持 TIFF、多帧图像、DICOM、常见位图和 RAW。核对文件中的像素尺寸，或按已知长度标定。
- **质量检查**　读数时一并查看倾角、采样、饱和与噪声提示。像素尺寸未知时以 cycles/pixel 报告。
- **保存与导出**　项目保留选区、参数、图像校验值和对比记录。CSV 和 PNG 附带测量条件与质量提示。[操作手册](docs/manual.md) · [分析流程图](docs/images/principles.png) · [项目封面](docs/images/banner.png)

## 算法验证与局限

以下是 Resolution Studio 1.6.0 与 IQ Analyzer 对同一张照片、同一 24 × 32 像素选区的计算结果。单位均为 **cycles/pixel**。平滑组在裁切前经过高斯滤波（σ = 1.4 像素）。

| 输入与指标 | Studio | IQ Analyzer |
| --- | ---: | ---: |
| 原图 · MTF50 | 0.28323 | 0.24425 |
| 原图 · MTF20 | 0.44487 | 0.36963 |
| 原图 · MTF10 | 未达到 | 0.49465 |
| 平滑 · MTF50 | 0.12493 | 0.12062 |
| 平滑 · MTF20 | 0.19064 | 0.18484 |
| 平滑 · MTF10 | 0.22678 | 0.22202 |

原图选区小、刃边倾角约 12°。在奈奎斯特频率范围内，Studio 的 MTF 曲线未降至 10%，IQ Analyzer 则在接近上限处给出了交点。平滑后两者读数更接近。两组输入来自同一次拍摄，缺少绝对 MTF 标定，只能用于核对软件处理的一致性。[样本来源与复算方法](samples/实拍参考/参考说明.txt)

<details>
<summary>复算实拍选区，查看倾角警告</summary>

依次打开应用包中 `示例图像/实拍参考/` 下的 `camera-edge.tif` 和 `camera-edge-blur.tif`。像素尺寸设为 0，采用默认 4 倍过采样，保持原始方向并框选整幅图。下图为平滑后的结果。

![平滑后的实拍选区，界面同时显示曲线、读数和倾角偏大的警告](docs/images/standalone.png)

[参考计算脚本](test/reference_camera.py)

</details>

[Windows 与 Ubuntu 构建](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml)对打包后的 JAR 运行回归测试。1.8.0 包含 505 项回归检查、111 项独立版界面检查和 37 项插件工作流检查。这些测试用于检查软件行为，实际测量精度还取决于标定、采集条件与选区。

## 常见问题

<details>
<summary>双击启动脚本后找不到 Java，怎么办？</summary>

先确认已经全部解压。如果装有 ImageJ / Fiji，可将它的文件夹拖入启动提示窗口并回车。也可安装 Java 8 或更高版本后重新启动。[启动说明](docs/manual.md#files)

</details>

<details>
<summary>为什么只有 cycles/pixel，没有 lp/mm？</summary>

需要确认像素间距。以毫米表示像素间距时，空间频率（lp/mm）等于空间频率（cycles/pixel）除以像素间距（mm/pixel）。请检查测量所在平面、放大率和图像是否缩放过。打印 DPI 不能直接代替探测器标定。

</details>

<details>
<summary>移动项目后找不到图像，怎么办？</summary>

请把工程、原图和子目录一起复制，保持相对位置。也可在提示中重新选择原图，然后核对项目报告中的文件校验结果。通过 ImageJ 保存的内存图像还需一同保留 TIFF 快照。

</details>

## 科研引用与许可

引用时注明实际使用的版本。[引用信息](CITATION.cff) · [中英文论文方法模板](docs/reporting.md)

Resolution Studio 自有代码由 Nanamiwww 署名，采用 [MIT 许可](LICENSE)。FlatLaf、ImageJ 和实拍参考样本保留各自的声明。[第三方许可](licenses/) · [实拍样本来源](samples/实拍参考/参考说明.txt)

[更新记录](CHANGELOG.md) · [从源码构建](docs/build.md) · [反馈问题](https://github.com/Nanamiwww/resolution-studio/issues/new/choose)
