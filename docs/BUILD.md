# 在 Windows 上构建

使用 Windows 10/11、PowerShell 7.2 以上版本、.NET Framework 4.7.2 以上版本和系统 Windows PowerShell 5.1。确认可用 `curl.exe` 和 `7z.exe`。构建脚本默认从 PATH 查找 7-Zip，也可指定已安装的 7-Zip 路径。

完整构建还需要 JDK 17、Android SDK Platform 35、Build Tools 35.0.0。自行安装 SDK 并按其许可配置环境。Android 界面测试另需 platform-tools 和可用的测试设备。使用与构建环境对应的实际路径替换下面的示例。

```powershell
$env:JAVA_HOME = 'C:\Tools\jdk-17'
$env:ANDROID_HOME = 'C:\Android\Sdk'
./build.ps1 -InstallerExtractor 'C:\Program Files\7-Zip\7z.exe' -Test
```

可选参数包括 `-WindowsOnly`、`-PlatformJar`、`-BuildToolsDir`、`-JdkDir` 和 `-SdkDir`。完整测试需要双端环境。Windows 单端构建也会准备共享引擎依赖。

## 构建流程

1. `build/Prepare-ArchiveEngine.ps1` 下载固定版本的 Windows 7-Zip 和上游源码，核对 SHA-256 后解包到 `.cache/engine`。Android 复用缓存中已校验的 Termux 7zip 26.06 和 libc++ 30 包。因上游已移除旧版本，缺少缓存时会下载并校验 [2.1.0 公用版 APK](https://github.com/jwz151314/DirectUnzip/releases/download/v2.1.0/DirectUnzip-2.1.0-android.apk)，仅提取各架构的两个原生库。发布测试会逐一核对这八个文件的 SHA-256。构建配方、补丁和许可随源码提供。网络受限时可以预先放入相同名称且校验值匹配的下载文件。
2. `build-windows.ps1` 编译 Windows 客户端。安卓使用 `android/build.ps1` 调用 javac、D8、AAPT2、zipalign 和 apksigner。
3. 首次构建会在不纳入 Git 的 `.android-signing` 生成本地测试签名。密码文件绑定当前 Windows 用户。发布者可用 `-SigningDirectory` 指向仓库外已有的签名目录，需包含同一账号可读取的 directunzip.p12 和 password.dpapi，别名 directunzip。请妥善保管密钥。不要提交签名文件。
4. 产物与 SHA-256 清单位于 `dist/公用版`。签名和构建时间会影响二进制摘要。
5. `-Test` 运行源码隔离、离线包、文件和视频往返、损坏数据、断点恢复、安全限制、RAR/7z 以及 Windows 窗口测试。CI 使用临时签名，不上传产物。

## 解压模式测试

`-Test` 会校验单文件和多文件的内容，检查损坏包的清理、取消和写入失败。需要对比速度时，在构建后运行下列命令。每组生成 64 MiB 随机数据，计时不含生成压缩包和事后对比文件摘要。Windows 部分在 PowerShell 进程内调用解压引擎，Android 部分在本机 JVM 测试直接写入，手机的实际速度需另行测量。

```powershell
./tests/Test-ExtractionModes.ps1 -WindowsExe ./dist/公用版/解读.exe -JdkDir $env:JAVA_HOME -Benchmark
```

## 安卓界面测试

在 Windows 完成双端构建后，可以用 Robolectric 4.14.1 运行 Android 15 模拟测试。脚本会编译当前 Java 源码，加载 APK 资源和应用清单，使用临时文档目录验证存档、文件核对、封装、恢复和界面交互。Windows 会生成 101 MiB 的测试文件，按 100 MiB 分卷，再由安卓代码校验。

```powershell
./tests/Test-AndroidFeatures.ps1 -JdkDir $env:JAVA_HOME -PlatformJar "$env:ANDROID_HOME/platforms/android-35/android.jar"
```

首次运行从 Maven Central 和 Google Maven 获取依赖并核对 `tests/robolectric.lock` 中的 SHA-256。缓存齐全后可加 `-Offline`。模拟测试不会安装 APK。要检查真实设备上的系统文件选择器和通知栏，请另行执行下面的设备测试。

使用专用模拟器。测试会在指定设备上安装构建的 APK、打开界面和切换主题。设备序列号可通过 adb devices 查询。

```powershell
./tests/Test-AndroidLayout.ps1 -ReleaseRoot ./dist -Adb "$env:ANDROID_HOME/platform-tools/adb.exe" -Serial emulator-5554
```

## 存档格式测试

两个构建脚本将根目录的 `save-formats.txt` 嵌入各自安装包。格式为引擎提示、主文件、可选配套文件、可选的同目录必需特征，使用分号分隔，按完整文件名忽略大小写匹配。修改规则时请更新 `tests/save-cases.txt` 并重新构建两端。发布测试比较源码与两个安装包中的规则。Windows 的游戏工具测试和 Android 模拟测试均读取相同的样本清单，对比备份文件的数量、路径和内容。

## 发布检查

确认工作区无未提交修改，使用 `git archive --format=zip --prefix=DirectUnzip/ -o ../DirectUnzip-source.zip HEAD` 导出已提交源码。在空目录解压并再构建一次。检查许可证、两端版本、签名、安装包离线属性与摘要，随发行物提供相应源码和许可。

将下载文件放在同一个版本目录，命名为 `DirectUnzip-版本号-windows.exe`、`DirectUnzip-版本号-android.apk`、`DirectUnzip-版本号-source.zip` 和 `SHA256SUMS.txt`。源码包顶层目录为 `DirectUnzip/`。校验清单每行写小写 SHA-256、两个空格和一个文件名。旧版本和设计预览分开归档，不随新版上传。两端版本号不同时，APK 文件名使用安卓实际版本号，校验时用 `-AndroidVersion` 单独指定。未指定时按相同版本检查。

```powershell
./tests/Test-ReleaseFolder.ps1 -Folder ./.cache/release-2.0.8 -Version 2.0.8 -AndroidVersion 2.0.7 -BuildToolsDir "$env:ANDROID_HOME/build-tools/35.0.0"
```
