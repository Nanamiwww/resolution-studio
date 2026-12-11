# Resolution Studio

**[下载最新版](https://github.com/Nanamiwww/resolution-studio/releases/latest)** · [English](README.en.md) · [使用手册](docs/manual.md) · [更新记录](CHANGELOG.md) · [问题反馈](https://github.com/Nanamiwww/resolution-studio/issues/new/choose)

用刃边图测量调制传递函数（MTF），或用线对卡测量对比度传递函数（CTF）。在同一窗口核对选区、曲线、阈值读数和质量提示，可保存项目并导出 CSV 数据与 PNG 图表。

[![最新版本](https://img.shields.io/github/v/release/Nanamiwww/resolution-studio)](https://github.com/Nanamiwww/resolution-studio/releases/latest) [![Windows 和 Ubuntu 构建与测试](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml) [![自有代码 MIT 许可](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

<p align="center"><img src="docs/images/banner.png" width="650" alt="Resolution Studio 空间分辨率分析原理示意"></p>

## 下载与启动

在发布页顶部选择**应用完整包**，全部解压。Windows 独立版和 ImageJ / Fiji 插件在同一份 ZIP 中。[前往下载](https://github.com/Nanamiwww/resolution-studio/releases/latest)

| 使用方式 | 启动步骤 |
| --- | --- |
| Windows 独立版 | 双击 `启动 Resolution Studio.bat`。需要 Java 8 或更新版本。启动器会查找本机或 ImageJ / Fiji 自带的 Java。完整包内含 ImageJ 1.54u 内核，Java 运行时需另备。 |
| ImageJ / Fiji 插件 | 将 `插件版/Resolution_Studio.jar` 复制到 ImageJ 或 Fiji 的 `plugins` 目录，重启后选择 **Plugins → Resolution Studio**。已打开的图像和选区会一同导入。 |

## 用随包样本做第一次测量

1. 在刃边模式打开 `示例图像/实拍参考/camera-edge-blur.tif`。这是一张照片经平滑后裁取的 24 × 32 像素选区。像素尺寸留为 0，保留默认四倍过采样。
2. 框选整幅图像。结果卡显示 **MTF20 为 0.191、MTF10 为 0.227 cycles/pixel**。一并查看刃边倾角提示。测量有物理标定的图像时，可用 lp/mm 报告频率。
3. 点「项目」保存 `.rsproj`，或点「导出」保存曲线和图表。样本说明提供了同一选区在另一套软件中的读数、制备步骤和比较限制。[实拍参考说明](samples/实拍参考/参考说明.txt)

![Windows 独立版中的实拍刃边选区、拟合线、MTF 曲线和阈值读数](docs/images/standalone.png)

<details>
<summary>查看 ImageJ 插件中的线对卡分析</summary>

在 ImageJ 中打开随包的模拟线对卡，画一条横穿条纹的直线，再启动插件。插件沿用这条线和线宽。下图中最高可分辨线组为 6.00 lp/mm，阈值交点带有「估计」标记。解读结果时请保留标称频率、参照组和判定条件。

![ImageJ 插件导入 50 µm 模拟线对卡，显示剖面选线、线组和 CTF 曲线](docs/images/plugin.png)

</details>

## 测量与复核

| 模式 | 选区与可核对的结果 |
| --- | --- |
| 刃边 MTF | 框选矩形，查看 ESF、LSF、MTF 曲线及 MTF20、MTF10。可将多个 ROI 加入对比，按样品、方向和方法分别统计。帧间汇总对各帧均值等权。 |
| 线对卡 CTF | 横穿条纹提取灰度剖面，核对各组峰谷、标称频率及参照组。结果卡会注明插值、估计、区间或下限。 |

支持 TIFF、多帧图像、DICOM、常见位图和 RAW 导入。导出时保留像素尺寸来源、帧、处理方式和质量提示。[完整手册](docs/manual.md) · [源码构建](docs/build.md)

## 许可与科研引用

Resolution Studio 自有代码采用 MIT 许可，版权署名 Nanamiwww。FlatLaf、ImageJ 与实拍参考图像分别保留各自的声明。引用时请注明实际使用的版本。[MIT 许可证](LICENSE) · [第三方声明](licenses/) · [实拍样本来源](samples/实拍参考/参考说明.txt) · [科研引用](CITATION.cff)
