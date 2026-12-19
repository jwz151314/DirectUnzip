# 安全与隐私

## 报告问题

请优先使用项目托管页的私密漏洞报告入口。如果该入口尚未启用，只在公开问题区请求与维护者私下联系。请勿上传真实密码、密钥、个人文件、受保护内容或可直接造成危害的样本。说明应用版本、操作系统、格式、触发条件、预期行为和影响。复现时使用自行生成的非敏感资料。

## 本机数据处理

- 「本地密码本」默认不主动保存。手动保存时使用整包内容标识绑定记录，Windows 使用当前用户 DPAPI，Android 使用独立的 Android Keystore 密钥和 AES-GCM。本机可以匹配和填入已保存的解压码，共用设备请留意账号访问权限。密码本和历史记录需要分别清空。
- Android 前台服务只处理本机任务，未导出给其他应用。系统服务类型 [dataSync](https://developer.android.com/develop/background-work/services/fgs/service-types) 包括本地文件处理。应用不申请联网权限，任务通知可能显示正在处理的文件名，敏感场景请调整系统通知设置。
- 「整理与历史」默认在本地保存最近 30 次成功解压的时间、包名、输出位置和可能的启动程序名。Windows 存在当前用户 LocalAppData 下的 DirectUnzipPublic/history.txt，Android 使用应用私有偏好设置。不记录解压码。若文件名涉及隐私，可关闭记录并清空已有历史。
- 预览只在程序内显示文本和图片。Android 处理分卷时需要应用私有临时副本。操作异常中止可能留下缓存，建议在没有运行任务时清理。
- 程序不包含远程密码查询、遥测或自动更新。所选目录可能由系统或第三方文件提供器同步，敏感内容建议保存在受控本地目录。
- RAR 和 7z 使用独立的 7-Zip 进程，通过标准输入发送单行密码。密码不会被写进命令行。密码在操作期间会出现在进程内存中。
- Windows 断点使用 [DPAPI](https://learn.microsoft.com/en-us/dotnet/api/system.security.cryptography.protecteddata) 当前账号范围保护，保存在用户 LocalAppData 下的 DirectUnzipPublic/Resume。Android 使用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 管理 AES-GCM 密钥，断点保存在应用的 noBackupFilesDir。卸载或丢失密钥可能导致无法续传。
- 断点加密只保护新版断点。最终输出、工作目录、旧版缓存、系统临时副本和可播放的封面可能含有明文内容。应用的「高级设置」提供占用量和手动清除。删除文件无法保证物理介质上的内容不可恢复。
- 文件名、大小等元数据可能可见。请使用强密码，单独备份原件。不要把压缩包密码当成其他账号的登录密码。

## 处理不可信文件

客户端会拒绝可识别的危险路径、符号链接和异常膨胀，并对常见可执行扩展名给出提示。这些规则无法识别所有恶意文件。请保留默认容量限制，优先选择需要的内容，不要运行来源不明的程序或脚本。
