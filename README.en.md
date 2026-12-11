# Resolution Studio

**[Download the latest release](https://github.com/Nanamiwww/resolution-studio/releases/latest)** · [简体中文](README.md) · [Manual (中文)](docs/manual.md) · [Release history](https://github.com/Nanamiwww/resolution-studio/releases) · [Report an issue](https://github.com/Nanamiwww/resolution-studio/issues/new/choose)

Measure spatial resolution from a slanted edge or a line-pair target. Inspect the selected pixels, the response curve and its quality flags in one window. Save the analysis as a project or export the data as CSV and the chart as PNG.

[![Latest release](https://img.shields.io/github/v/release/Nanamiwww/resolution-studio)](https://github.com/Nanamiwww/resolution-studio/releases/latest) [![Build and test](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

## Install

Choose **Application bundle** at the top of the release page, then extract the entire ZIP. The bundle contains both editions.

| Edition | How to start |
| --- | --- |
| Windows standalone | Run `启动 Resolution Studio.bat`. The launcher looks for Java 8+ on the system or in an ImageJ/Fiji installation. ImageJ 1.54u is bundled. Java is a separate requirement. |
| ImageJ / Fiji plugin | Copy `插件版/Resolution_Studio.jar` to your installation’s `plugins` folder, restart ImageJ/Fiji, then choose **Plugins → Resolution Studio**. The plugin imports the current image and its selection. |

The application interface is in Chinese. In the toolbar, **打开图像** opens a file, **刃边 MTF** selects slanted-edge analysis, **线对卡** selects line-pair analysis and **导出** opens the export menu.

## Try a measurement

1. Open `示例图像/实拍参考/camera-edge-blur.tif` from the application bundle. This is a smoothed 24 × 32 pixel crop from a photograph. Leave pixel size at zero and use the default fourfold oversampling.
2. Select the entire crop in **刃边 MTF**. The standalone application displays MTF20 at **0.191 cycles/pixel** and MTF10 at **0.227 cycles/pixel**. The edge-angle warning is part of the result. Use a known pixel pitch for measurements in lp/mm.
3. Save the ROI and settings in a `.rsproj` project. Use **导出** to save the curve data or chart. The sample notes describe preparation, the independent comparison and the limits of this reference. [Reference data (中文)](samples/实拍参考/参考说明.txt)

![Standalone application with the photographic crop, fitted edge, MTF curve and threshold frequencies](docs/images/standalone.png)

<details>
<summary>Line-pair analysis in the ImageJ plugin</summary>

Open the bundled simulated line-pair target in ImageJ and draw a line across the bars. The plugin imports the line and its width. Review the nominal frequencies and reference group before interpreting the CTF threshold. Here the highest resolved group is 6.00 lp/mm and the program reports an estimated threshold crossing.

![ImageJ plugin with the simulated 50 µm target, imported line and CTF curve](docs/images/plugin.png)

</details>

Repeated edge measurements can be grouped by sample, direction and method. The report preserves per-ROI values and gives each frame mean equal weight in the across-frame summary. Physical calibration and source-frame identity matter when comparing acquisitions.

## Build and cite

Use JDK 17 and Python 3.8+. Run `python build.py --ui` from the repository root. On headless Linux, use `xvfb-run -a python build.py --ui`. The build verifies pinned dependency sources, tests the packaged JARs and writes the archives and SHA-256 manifest to `dist/`. [Build instructions](docs/build.md)

Resolution Studio’s own code uses the MIT License. FlatLaf and ImageJ have separate terms, and the photographic samples have their own attribution. [MIT License](LICENSE) · [Third-party notices](licenses/) · [Sample provenance](samples/实拍参考/参考说明.txt) · [Cite this software](CITATION.cff)
