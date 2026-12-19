# 解读 · DirectUnzip

Windows 和 Android 上的离线解压工具。可解压MP4内嵌的压缩包，可以预览、选择和解压 ZIP、ZIP64、单卷 RAR、7z，也可以把文件或文件夹加密后封装到 MP4。所有处理都在本机完成，Android 应用不申请网络权限。

**1.17.0** · [构建与测试](docs/BUILD.md) · [使用指南](docs/GUIDE.md) · [安全说明](SECURITY.md) · [更新记录](CHANGELOG.md)

![Windows 主界面](screenshots/windows-public.png)

<p>
<img src="screenshots/android-public.png" width="31%" alt="安卓解压界面">
<img src="screenshots/android-theme.png" width="31%" alt="安卓另一种配色">
<img src="screenshots/android-video.png" width="31%" alt="安卓封装界面">
</p>

## 开始使用

- **Windows** 使用 Windows 10/11 和 .NET Framework 4.7.2 或更高版本，启动 EXE 后选择文件或拖入窗口。
- **Android** 使用 Android 8.0 或更高版本，安装 APK 后通过系统文件选择器授权访问文件和输出目录。
- **分卷解压** 支持 `.7z.001`、`.zip.001`、`.part1.rar` 和 `.z01` 配 `.zip`。Windows 放在同一目录，Android 在「选择文件」中长按并选齐一组。
- **包内预览** Windows 双击文件列表，或在两端「目录树与选择」中使用「预览」。支持常用文本、PNG 和 JPEG。
- **整理与历史** 可选英文结果目录、合并共同外层目录，查看或清空本地历史。解压后提示可能的启动程序，需自行确认来源。[详细用法](docs/GUIDE.md#整理与历史)
- **解压模式** 在「高级设置」中选择。极速模式直接写入，稳定模式为大文件保留加密断点，智能模式根据已有断点、文件大小和剩余空间自动选择。详见[模式说明](docs/GUIDE.md#怎么选解压模式)。
- **选择解压** 可以只提取勾选的目录和文件。勾选「自动解压内层包」后，同密码的加密 MP4 会沿用本次输入。未解开的分支会保留原包。
- **封装视频** 选择一个或多个文件、文件夹和带视频轨道的 MP4，设置解压码，另存为新 MP4。

## 注意事项

- **确认文件格式**　MP4 中需要有完整的 ZIP 或 ZIP64 压缩包才能解压。普通视频改后缀也无法解压。请保持各卷文件名和编号不变。缺卷、损坏或使用不支持的加密方式时可能无法读取。
- **传输时发送原文件**　封装后先点「验证封装」，确认无误再分享。剪辑、转码或平台自动压缩都可能破坏内嵌数据。即使视频还能播放，压缩包也可能已经损坏，请保留原件。
- **妥善保管解压码**　加密文件需要正确的解压码，应用不提供密码找回功能。封面视频仍可播放，文件名和大小等信息也可能可见。
- **预留存储空间**　封装后的 MP4 大小通常接近原视频和所选文件的总大小。解压前请查看预计展开大小，断点续传还需要额外空间。Android 建议优先选择本机目录。
- **谨慎打开未知文件**　只处理有权使用的内容。解压后先核实来源，再运行程序、脚本或安装 APK。

更多限制和断点续传说明见[使用指南](docs/GUIDE.md)。

## 从源码构建

按[构建指南](docs/BUILD.md)准备 PowerShell 7、7-Zip、JDK 17 和 Android SDK。在 Windows 仓库根目录执行以下命令。

```powershell
./build.ps1 -Test
```

首次构建联网下载并核验引擎。输出位于 `dist/公用版`。也可以执行 `./build.ps1 -WindowsOnly`。自行编译的 Android 包默认使用本地新签名，不能直接覆盖其他签名的安装包。

## 授权与贡献

原创代码采用 [GNU GPL 第 3 版](LICENSE)（SPDX 标识 `GPL-3.0-only`）。独立运行的 7-Zip、LLVM libc++、构建配方及测试样本保留各自条款。参见[第三方说明](THIRD_PARTY.md)和[贡献指南](CONTRIBUTING.md)。
