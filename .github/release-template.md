## 下载 / Download

**[应用完整包 · Application bundle${size}](${asset_root}/${app})**　[示例工程 ZIP · Example projects](${examples})

两种用法任选其一。应用包需全部解压，Windows 独立版需要 **Java 8+**。

- **Windows**　双击 `启动 Resolution Studio.bat`。可用本机或 ImageJ / Fiji 自带的 Java。应用包内含 ImageJ 内核，Java 运行时需另备。
- **ImageJ / Fiji**　把 `插件版/Resolution_Studio.jar` 复制到 `plugins` 目录，重启后选择 **Plugins → Resolution Studio**。

**首次试用**　全部解压示例工程，把 `MTF.rsproj` 拖入窗口。也可打开 `CTF.rsproj` 查看线对卡，或用 `Compare.rsproj` 对比三条曲线。[参数与预期结果](${docs}/samples/README.md)

[使用手册](${docs}/docs/manual.md) · [自有代码 MIT 许可](${docs}/LICENSE) · [FlatLaf 声明](${docs}/licenses/FlatLaf-LICENSE.txt) · [ImageJ 声明](${docs}/licenses/ImageJ-LICENSE.txt) · [科研引用](${docs}/CITATION.cff)

[源码包 · Build from source](${asset_root}/${source}) · [SHA-256 校验清单 · Checksums](${asset_root}/SHA256SUMS.txt)

<details>
<summary>核对应用包与源码包 / Verify the application and source archives</summary>

校验清单对应应用包 `${app}` 与源码包 `${source}`。独立下载的示例工程 ZIP 不在这份清单中。

在文件所在目录打开 PowerShell，运行以下命令，将结果与清单中的同名文件逐位核对。

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath '.\${app}'
```

</details>

<p align="center"><img src="${banner}" width="640" alt="Resolution Studio · 刃边 MTF 与线对卡 CTF 原理示意"></p>

${notes}
