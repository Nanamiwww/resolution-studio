# <img src="docs/images/icon.png" width="34" alt=""> Resolution Studio

Measure **MTF** from a slanted edge or **CTF** from a line-pair target. Inspect the selected pixels, compare curves and save the analysis in Windows or ImageJ / Fiji.

**[Download the latest release](https://github.com/Nanamiwww/resolution-studio/releases/latest)** · **[Example projects ZIP](https://github.com/Nanamiwww/resolution-studio/raw/main/docs/downloads/Resolution-Studio-examples.zip)** · [简体中文](README.md) · [Manual (中文)](docs/manual.md) · [PDF](https://github.com/Nanamiwww/resolution-studio/releases/download/v1.8.0/Resolution-Studio-1.8.0-manual.pdf) · [Cite](CITATION.cff)

[![Latest release](https://img.shields.io/github/v/release/Nanamiwww/resolution-studio)](https://github.com/Nanamiwww/resolution-studio/releases/latest) [![Windows and Ubuntu builds](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/images/edge.png">
  <img src="docs/images/edge-demo.gif" alt="Drag across the simulated edge, click ESF, LSF and MTF, then add the measurement to the comparison. An orange ring marks each mouse press.">
</picture>

**Simulated tungsten edge** · 139 µm pixels, 3.20° tilt. This ROI gives **MTF20 = 1.81 lp/mm** and **MTF10 = 2.17 lp/mm**. [Full-size 17-second demo](docs/images/edge-demo.gif) · [Still image](docs/images/edge.png) · [Exported chart](samples/results/MTF.png)

## Run the example

Extract the entire **application bundle**. It includes three sample projects, an illustrated manual and two ways to run the software.

- **Windows standalone**　Run `启动 Resolution Studio.bat`. The launcher needs Java 8+ from your system or an ImageJ/Fiji installation. The ZIP includes the ImageJ core. Java is a separate requirement.
- **ImageJ / Fiji plugin**　Copy `插件版/Resolution_Studio.jar` into the host's `plugins` folder, restart and select **Plugins → Resolution Studio**. The plugin imports the active image, ROI and line width.

The interface is in Chinese. Choose **刃边 MTF** on the right of the [start screen](docs/images/start.png). Press **F** to zoom to the ROI, then switch between ESF, LSF and MTF. **Ctrl+S** adds a measurement to the comparison. **Ctrl+Shift+S** saves the project. You can also drag a separately downloaded `MTF.rsproj` into the window. [Coordinates and reference outputs](samples/README.md)

## New in 1.8.0

- **Edit selections.** Use Ctrl+Z to undo, Ctrl+Y to redo and Esc to cancel a drag. Saved measurements retain their original ROIs and settings.
- **Check batch inputs.** Press Ctrl+Shift+B, load an ROI plan, add images and select **检查输入**. Remove unsuitable files before exporting. Verify alignment, orientation and magnification separately. [Batch controls](docs/manual.md#batch)
- **Protect projects.** Bundled samples open read-only. Save a separate copy if the file has moved or another window has changed it or is writing to it. [Project recovery](docs/manual.md#project)
- **Find a command.** Press F1 to search by feature or shortcut. Choose **图文手册** to open the matching section and click an image to enlarge it. The plugin can search the text on its own. [Illustrated manual (中文)](docs/manual.md) · [Shortcuts](docs/manual.md#keys)

Use F2 to edit sample labels and naming templates, or Ctrl+Shift+P to export an offline HTML report. Keep a copy of older projects before editing. Earlier releases may discard newer fields on save. [Changelog](CHANGELOG.md)

## Which line-pair group passes?

Open **`CTF.rsproj`**. The ImageJ plugin screenshot shows a 35-pixel-wide profile across a simulated target with a 50 µm pitch. The reference group is 1.00 lp/mm and the passing criterion is CTF ≥ 10%.

![ImageJ plugin showing the line profile, nine identified groups and the CTF curve](docs/images/plugin.png)

The highest passing group is **6.00 lp/mm**. The next group at 7.00 lp/mm is unresolved. Assuming zero modulation for that group gives an **estimated crossing of ≈6.01 lp/mm**. Report the estimate with the 6–7 lp/mm interval and the criterion. [Group data](samples/results/CTF.csv) · [CTF chart](samples/results/CTF.png)

## Compare regions and samples

Open **`Compare.rsproj`**. Toggle the saved curves under **对比记录**. With the ROI and pixel pitch held fixed, increasing the Gaussian blur σ from 0.8 to 1.1 to 1.6 pixels reduces MTF20 from **2.40 to 1.80 to 1.26 lp/mm**.

![Dark theme with overlaid responses for simulated edges at three levels of Gaussian blur](docs/images/compare-dark.png)

Select **加入对比** to retain a measurement before moving to a new ROI or image. Group repeated measurements by sample, direction and method. Across-frame summaries give each frame mean equal weight.

- **Import and calibrate.** Work with TIFF, stacks, DICOM, common bitmap formats and RAW data. Check the pixel pitch or calibrate against a known distance.
- **Review quality flags.** Inspect edge angle, sampling, saturation and noise. Use cycles/pixel when the pitch is unknown.
- **Save and export.** Projects preserve ROIs, settings, image checksums and comparison records. CSV data and PNG charts include measurement conditions and quality flags. [Method diagram](docs/images/principles.png) · [Project cover](docs/images/banner.png)

## Validation and limitations

Resolution Studio 1.6.0 and IQ Analyzer processed the same 24 × 32 pixel crop from one photograph. For the smoothed input, a Gaussian filter (σ = 1.4 pixels) was applied before cropping. All frequencies below are in **cycles/pixel**.

| Input and metric | Studio | IQ Analyzer |
| --- | ---: | ---: |
| Original · MTF50 | 0.28323 | 0.24425 |
| Original · MTF20 | 0.44487 | 0.36963 |
| Original · MTF10 | Not reached | 0.49465 |
| Smoothed · MTF50 | 0.12493 | 0.12062 |
| Smoothed · MTF20 | 0.19064 | 0.18484 |
| Smoothed · MTF10 | 0.22678 | 0.22202 |

The small original ROI has an edge tilt of about 12°. The two implementations disagree on whether MTF10 is reached by Nyquist. Their results are closer after smoothing. Both crops come from a single exposure without an absolute MTF calibration. They support a software comparison only.

<details>
<summary>Reproduce the photographic comparison and inspect the tilt warning</summary>

In the application bundle, open `camera-edge.tif` and `camera-edge-blur.tif` under `示例图像/实拍参考/` in turn. Set the pixel pitch to 0, retain 4× oversampling, leave rotation off and select the full image. The screenshot shows the smoothed input.

![Photographic crop with the fitted edge, MTF curve and edge-angle warning](docs/images/standalone.png)

[Sample preparation and attribution (中文)](samples/实拍参考/参考说明.txt) · [Reference script](test/reference_camera.py)

</details>

The [Windows and Ubuntu builds](https://github.com/Nanamiwww/resolution-studio/actions/workflows/build.yml) test the packaged JARs. Version 1.8.0 includes 505 regression checks, 111 standalone UI checks and 37 plugin workflow checks. These checks test software behavior. Measurement accuracy also depends on calibration, acquisition and ROI choice.

## FAQ

<details>
<summary>What if the launcher cannot find Java?</summary>

Extract the entire application ZIP first. Drag an ImageJ/Fiji folder into the launcher prompt and press Enter, or install Java 8+ and restart the launcher.

</details>

<details>
<summary>How do I convert cycles/pixel to lp/mm?</summary>

Divide the frequency in cycles/pixel by the calibrated pitch in mm/pixel at the plane of interest. Account for magnification and resampling. A print DPI tag alone cannot establish detector pitch.

</details>

<details>
<summary>How do I move a project?</summary>

Keep the project, its TIFFs and any subfolders together. If prompted, locate the image and check the verification report. Preserve TIFF snapshots saved alongside projects for in-memory ImageJ images.

</details>

## Cite, build and contribute

Cite the version used in your work. [Citation metadata](CITATION.cff) · [Methods templates](docs/reporting.md)

Resolution Studio's own code is © Nanamiwww under the [MIT License](LICENSE). See the [third-party notices](licenses/) for FlatLaf and ImageJ and the [photographic sample attribution](samples/实拍参考/参考说明.txt).

To build from source, use JDK 17 and Python 3.8+ and run `python build.py --ui` or `xvfb-run -a python build.py --ui` on headless Linux. [Build instructions (中文)](docs/build.md) · [Release history](https://github.com/Nanamiwww/resolution-studio/releases) · [Report an issue](https://github.com/Nanamiwww/resolution-studio/issues/new/choose)
