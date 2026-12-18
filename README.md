# 直读解压 · DirectUnzip

Windows 和 Android 上的离线解压工具。galgame解压，可以预览、选择和解压 ZIP、ZIP64、单卷 RAR、7z，也可以把文件或文件夹加密后封装到 MP4。所有处理都在本机完成，Android 应用不申请网络权限。

**1.15.0 开源准备版** · [构建与测试](docs/BUILD.md) · [使用指南](docs/GUIDE.md) · [安全说明](SECURITY.md) · [更新记录](CHANGELOG.md)

![Windows 主界面](screenshots/windows-public.png)

<p>
<img src="screenshots/android-public.png" width="31%" alt="安卓解压界面">
<img src="screenshots/android-theme.png" width="31%" alt="安卓另一种配色">
<img src="screenshots/android-video.png" width="31%" alt="安卓封装界面">
</p>

## 开始使用

- **Windows** 使用 Windows 10/11 和 .NET Framework 4.7.2 或更高版本，启动 EXE 后选择文件或拖入窗口。
- **Android** 使用 Android 8.0 或更高版本，安装 APK 后通过系统文件选择器授权访问文件和输出目录。
- **选择解压** 可以只提取勾选的目录和文件。勾选「自动解压内层包」后，同密码的加密 MP4 会沿用本次输入。未解开的分支会保留原包。
- **封装视频** 选择一个或多个文件、文件夹和带视频轨道的 MP4，设置解压码，另存为新 MP4。生成后可验证完整性。载体视频可播放，包内文件名等元数据可能可见。转码、剪辑或平台压缩可能破坏附加数据，请保留原件。

## 从源码构建

按[构建指南](docs/BUILD.md)准备 PowerShell 7、7-Zip、JDK 17 和 Android SDK。在 Windows 仓库根目录执行以下命令。

```powershell
./build.ps1 -Test
```

首次构建联网下载并核验引擎。输出位于 `dist/公用版`。也可以执行 `./build.ps1 -WindowsOnly`。自行编译的 Android 包默认使用本地新签名，不能直接覆盖其他签名的安装包。

## 限制与隐私

常见格式仍可能因分卷、特殊加密方式、损坏、路径或设备限制无法读取。软件需要正确的解压码，不提供密码恢复服务。续传要重新读取并校验已有数据，磁盘需同时容纳断点和导出文件。详见[使用指南](docs/GUIDE.md)。

## 授权与贡献

原创代码采用 [GNU GPL 第 3 版](LICENSE)（SPDX 标识 `GPL-3.0-only`）。独立运行的 7-Zip、LLVM libc++、构建配方及测试样本保留各自条款。参见[第三方说明](THIRD_PARTY.md)和[贡献指南](CONTRIBUTING.md)。
