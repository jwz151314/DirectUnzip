# 第三方组件

[项目许可证](LICENSE)适用于解读原创代码。下列独立组件与测试资料保留各自的版权与条款。

| 组件 | 用途及来源 | 许可或说明 |
|---|---|---|
| 7-Zip 26.06，Igor Pavlov | [官方发布及源码](https://github.com/ip7z/7zip/releases/tag/26.06)，独立子进程处理 RAR 和 7z | [许可及 BSD 声明](licenses/DOC/License.txt)、[LGPL](licenses/DOC/copying.txt)、[unRAR 限制](licenses/DOC/unRarLicense.txt) |
| Termux 7zip 26.06 | [Android 包](https://packages.termux.dev/apt/termux-main/)、[构建配方](licenses/termux-7zip-build.sh) | [配方上游](https://github.com/termux/termux-packages/tree/master/packages/7zip)，配方及对应补丁随源码提供，7-Zip 条款仍适用 |
| LLVM libc++，Termux 包版本 30 | [Android 运行库来源](https://github.com/termux/termux-packages/tree/master/packages/libc%2B%2B) | [LLVM 许可和例外](licenses/LLVM-libcxx-LICENSE.txt) |
| libarchive v3.8.1 测试样本 | [上游测试](https://github.com/libarchive/libarchive/tree/v3.8.1/libarchive/test)，仅用于自动测试 | [许可说明](tests/libarchive-fixtures.LICENSE.txt) |

构建时把 7-Zip 上游源码、Termux 配方、补丁及第三方声明打入 ArchiveEngineSources.zip。Windows 资源名称为 DirectUnzip.Engine.SourceAndLicenses.zip，APK 位置为 assets/ArchiveEngineSources.zip。可用支持 ZIP 的工具读取 APK 内资源。源码与安装包需要一起保留相关许可。请注意 [7-Zip 许可](https://www.7-zip.org/license.txt) 中的 unRAR 限制。

构建时依赖本机安装的 JDK、Android SDK、.NET Framework、7-Zip 和 PowerShell。仓库不分发这些工具的安装程序。RARLAB 工具仅用于预先生成个别合成测试资料，不包含在发布包内。

## 2.0 界面背景

内置及联网手绘背景来自 [彩 雅介 · きまぐれアフター](https://gakaisozai.seesaa.net/)，按[作者条款](https://gakaisozai.seesaa.net/article/202102article_1.html)用作软件背景并在界面裁切。原图版权归作者。构建时按 scenes.txt 核验并嵌入前七张背景，源代码仓库不另行分发原画。实景图按各自许可使用，见[逐图署名及许可](design/v2-preview/credits.html)。图片不属于本项目的代码许可。
