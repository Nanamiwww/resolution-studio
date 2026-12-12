# Resolution Studio · 示例工程 / Example projects

示例工程用 1.6.0 保存，已在 1.8.0 复核。完整应用包的启动页可直接打开三套示例，保存时另存副本。单独下载示例时，请先**全部解压**，保留图像和子目录。按 **Ctrl+Shift+O** 打开项目，或将其拖入软件窗口。底部状态栏会显示图像核对与重算结果。

The projects were saved with 1.6.0 and checked in 1.8.0. The application bundle includes read-only samples on the start screen. Save a copy to keep changes. If you downloaded the examples separately, extract the whole folder and keep the TIFF files and subfolders together. Drag a project into the window or press **Ctrl+Shift+O**. The status bar shows the results of verification and recalculation.

在 1.8.0 中打开 `CTF.rsproj`，按 Ctrl+S 加入对比。将阈值从 10% 改为 45.55%，再次按 Ctrl+S。打开「测量历史」比较两次判定。相同剖面的曲线会重合。第二条记录的最高达标组为 3.50 lp/mm，插值交点为 3.85 lp/mm。

In 1.8.0, open `CTF.rsproj` and press Ctrl+S. Change the threshold from 10% to 45.55% and press Ctrl+S again. Under **测量历史**, the curves coincide because the profile is unchanged. For the second record the highest passing group is 3.50 lp/mm and the interpolated crossing is 3.85 lp/mm.

## MTF.rsproj · 模拟钨刃边 / Simulated slanted edge

在 139 µm 像素的模拟图像上，矩形选区左上角为 (350, 120)，宽 160、高 260 像素，坐标从 0 起算。刃边倾角为 3.20°。使用 4 倍过采样、Hamming 窗和导数校正，关闭旋转。切换 ESF、LSF 和 MTF 标签可查看计算的中间结果。

The image has a 139 µm pixel pitch. The zero-based ROI is (350, 120), 160 × 260 pixels. The 3.20° edge is analyzed using 4× oversampling, a Hamming window and derivative correction, with rotation off. The tabs show the edge spread, line spread and modulation transfer functions.

**MTF20 = 1.81 lp/mm · MTF10 = 2.17 lp/mm**　[CSV](results/MTF.csv) · [PNG](results/MTF.png)

## CTF.rsproj · 模拟线对卡 / Simulated line pairs

像素尺寸为 50 µm。沿横线取样，线宽 35 像素。工程中的像素中心坐标为 (53.5, 286.5) 至 (729.5, 286.5)，对应 ImageJ 直线端点 (53, 286) 至 (729, 286)。用 1.00 lp/mm 组作参照，按 CTF ≥ 10% 判定。最高达标组为 **6.00 lp/mm**。下一组 7.00 lp/mm 未分辨，假定该组 CTF 为零，线性插值得到的阈值为 **约 6.01 lp/mm**。报告时请保留估计标记和 6–7 lp/mm 的区间。

The 50 µm target uses a 35-pixel-wide profile from (53, 286) to (729, 286) in ImageJ. The project stores pixel centers, offset by 0.5 along each axis. With the 1.00 lp/mm reference and a 10% CTF threshold, **6.00 lp/mm** is the highest passing group. The program estimates **≈6.01 lp/mm** by linear interpolation assuming zero modulation at the unresolved 7.00 lp/mm group. Retain the estimate label and the 6–7 lp/mm interval.

标称频率 / Nominal frequencies (lp/mm)　`1, 1.5, 2, 2.5, 3, 3.5, 4, 5, 6, 7, 8, 9, 10`　[CSV](results/CTF.csv) · [PNG](results/CTF.png)

## Compare.rsproj · 三条刃边曲线 / Three edge responses

打开后蓝色为当前选区，橙色与绿色为两条已保存的对比记录。可在「对比记录」中分别勾选或隐藏它们。重新打开工程会重算当前选区，并核对已保存记录对应图像的 SHA-256。要独立复算其他曲线，请在 `compare/` 中打开对应 TIFF，框选 (116, 30) 起、160 × 260 像素的矩形，使用与 MTF.rsproj 相同的刃边参数。

The blue curve is the active ROI. Toggle the orange and green records under **对比记录**. Reopening the project recalculates the active ROI and verifies the source files of the saved curves. To recalculate a saved curve, open its TIFF in `compare/` and use a 160 × 260 pixel ROI at (116, 30) with the same analysis settings as MTF.rsproj.

| σ (px) | MTF20 (lp/mm) | MTF10 (lp/mm) | CSV |
| --- | ---: | ---: | --- |
| 0.8 | 2.40 | 2.87 | [橙 / Orange](results/sigma-0.8.csv) |
| 1.1 | 1.80 | 2.16 | [蓝 / Blue](results/sigma-1.1.csv) |
| 1.6 | 1.26 | 1.51 | [绿 / Green](results/sigma-1.6.csv) |

三张图用源码中 `test/AlgoTest.java` 的 `edge` 生成，分辨率为 384 × 320，倾角为 3.2°，像素间距为 139 µm。各图只改变高斯模糊 σ。所有工程均使用模拟数据，读数只供复算练习。

The three 16-bit TIFFs use `AlgoTest.edge(384, 320, 3.2, sigma, 1000, 50000, 1.0, false, 42L)` rounded to the nearest integer and calibrated to 139 µm. Only the Gaussian blur σ varies. All three projects use synthetic inputs for practice. The values do not establish the resolution or accuracy of a physical instrument.
