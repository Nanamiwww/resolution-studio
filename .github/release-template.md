## 下载 / Download

| 文件 | 用途 |
| --- | --- |
| **[应用完整包 · Application bundle](${asset_root}/${app})** | Windows 独立版和 ImageJ / Fiji 插件，含示例和手册。 |
| [源码包 · Build from source](${asset_root}/${source}) | 源代码、构建脚本和测试。 |
| [SHA-256 校验清单 · Checksums](${asset_root}/SHA256SUMS.txt) | 核对以上两个 ZIP。 |

<details>
<summary>启动与校验 / Installation and verification</summary>

- **Windows** — 全部解压，双击 `启动 Resolution Studio.bat`。启动器可使用本机或 ImageJ / Fiji 附带的 Java 8+。完整包内含 ImageJ 内核，Java 运行时需另备。
- **ImageJ / Fiji** — 将 `插件版/Resolution_Studio.jar` 复制到 `plugins` 目录，重启后选择 **Plugins → Resolution Studio**。
- **PowerShell** — 下载后在文件所在目录运行以下命令，与 `SHA256SUMS.txt` 中同名文件的值逐位核对。

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath '.\${app}'
```

</details>

${notes}
