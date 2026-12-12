# 论文方法与引用 / Reporting measurements

请把方括号中的内容替换为实际测量条件。未使用的处理步骤请删去。下列文字适用于按所述方法分析的数据。若图像缺少可靠标定，请改用 cycles/pixel，省略物理像素间距和 lp/mm 换算。

Replace the square brackets with your measured values and retain only the processing steps you used. If the pixel pitch is unknown, report cycles/pixel and omit the conversion to lp/mm.

## 刃边法 / Slanted-edge MTF

使用 Resolution Studio（版本 [版本号]，Nanamiwww）分析 [图像来源与预处理]。在像素间距为 [数值] µm 的图像上，沿 [测量方向] 选取 [数量] 个 [宽 × 高] 像素的刃边区域，刃边倾角为 [范围]°。将像素值沿拟合刃边的法线投影，以 [倍数] 倍过采样得到边缘扩展函数（ESF）。对 ESF 求导得到线扩展函数（LSF），经 [窗函数与导数校正设置] 处理后计算归一化调制传递函数（MTF）。分别报告 MTF 降至 20% 和 10% 时的空间频率（lp/mm）。

We analyzed [image source and preprocessing] using Resolution Studio (version [version], Nanamiwww). At a calibrated pixel pitch of [value] µm, we selected [number] edge regions of [width × height] pixels along [measurement direction], with edge angles of [range]°. We projected pixel values onto the normal to the fitted edge and sampled the edge spread function (ESF) at [factor]× oversampling. We differentiated the ESF to obtain the line spread function, applied [window and derivative correction settings] and calculated the normalized modulation transfer function (MTF). We report the spatial frequencies at 20% and 10% modulation in lp/mm.

## 线对卡 / Line-pair CTF

使用 Resolution Studio（版本 [版本号]，Nanamiwww）分析 [线对卡型号及标称频率]。沿垂直于条纹的方向提取宽度为 [数值] 像素的灰度剖面。以 [频率] lp/mm 线组的峰谷差为参照，将各线组的峰谷差归一化得到对比度传递函数（CTF）。按 CTF ≥ [数值]% 判定，最高达标线组为 [频率] lp/mm。

We used Resolution Studio (version [version], Nanamiwww) to analyze [target and nominal frequencies]. We extracted a [width]-pixel-wide intensity profile perpendicular to the bars. We calculated the contrast transfer function (CTF) by normalizing each group’s peak-to-trough amplitude to that of the [frequency] lp/mm reference group. The highest group meeting the CTF ≥ [value]% criterion was [frequency] lp/mm.

## 结果复核 / What to retain

- 若另报线对阈值交点，请注明插值、估计、区间或下限及其假设。If you also report a crossing, retain its classification, bounds and assumptions.
- 记录每帧选区数、独立采集次数、汇总方式、质量提示和排除条件。同一帧多个选区不能计作多次曝光。Report ROI counts, independent acquisitions, aggregation, warnings and exclusions. Multiple ROIs in one frame share a single exposure.
- 保留原图、项目文件、CSV 和图表。Preserve the source images, project, CSV data and plots.

## 引用 / Citation

在 GitHub 仓库侧栏选择 **Cite this repository**，导出 APA 或 BibTeX 后核对实际版本。For an older release, use the tag and date of the version you ran.

Nanamiwww. (2026). *Resolution Studio* (Version 1.8.0) [Computer software]. GitHub. [v1.8.0](https://github.com/Nanamiwww/resolution-studio/releases/tag/v1.8.0)

[引用元数据 / Citation metadata](../CITATION.cff) · [示例参数 / Example parameters](../samples/README.md)
