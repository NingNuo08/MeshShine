# MeshShine 应用内更新安全边界

## 操作方式

1. 在关于页手动点击检查更新。只识别 GitHub 最新正式发行的 vX.Y.Z 与同名 MeshShine-X.Y.Z.apk 资产。
2. 明确点击下载，选择取消或等待完成。下载不会自行启动，也不会在下载结束后自动安装。
3. 文件通过校验后，明确点击安装。应用重新核对文件及签名。若系统尚未允许此应用请求安装，只能在系统设置手动授权；返回后必须再点安装，设备管理策略或厂商拒绝均不绕过；已有 UpdateMenu=hide 管理配置时隐藏更新入口并拒绝下载安装、抑制后台更新提醒。
4. Android 安装器呈现最终确认并自行验证。也可选择发行页和浏览器手动下载。通过同一签名正常覆盖安装可保留数据；不同签名版本不应尝试覆盖。

1.3.1 及之前的客户端请先从 GitHub 手动安装 1.3.2。后续新正式版本才可使用应用内下载功能。

## 信任与限制

- 元数据源固定为 https://api.github.com/repos/NingNuo08/MeshShine/releases/latest；排除草稿、预发行、旧版本、重复匹配资产、缺失摘要及超限文件。应用根据已验证版本自行构造 GitHub 下载路径。
- TLS 使用系统信任库，关闭自动跳转，最多四次逐跳校验；仅允许原始固定 GitHub 路径或 release-assets.githubusercontent.com 的 HTTPS URL，不传认证凭据、不记录带签名的临时跳转地址。最大资产 512 MiB，连接/读取超时与30分钟总期限，64 KiB 流式缓冲，不加载完整 APK 到内存。
- 文件先放应用私有 staging 目录，准确字节数和 SHA-256 匹配后仍留在未共享目录，以 Android PackageManager 核对归档包名、versionName、严格版本号与当前已安装包的签名证书。API26–27 使用兼容归档签名接口，28+ 检查实际 APK signer，36+ 使用显式 getVerifiedSigningInfo 验证至少APK v2签名。只在全部通过后转入 ready 目录。
- 安装前再次核对大小、摘要、包及签名；FileProvider 未导出，只分享单个已验证文件的只读 content URI，绝不分享整个缓存根目录、暂存文件、账号或日志；只调用系统应用提供的安装器，不设置跳过确认或来源验证的参数。最终 Android 自行验证并决定能否安装。
- 下载和验证使用单一互斥门，拒绝重复并发；取消及错误清理临时文件。旋转保持页面 ViewModel；退回上一级取消进行中的任务，进程终止不会静默续传，下次手动检查或下载清理遗留暂存。近期已验证缓存可重试，超过24小时的专用缓存可清理，已完成文件总容量控制在1 GiB且下载前检查16 MiB额外空间，不删其他应用数据。系统可随时回收缓存，此时需要重新下载。
- 唯有用户主动的检查/下载/安装交互访问这些路径；既有 WorkManager 每约12小时的更新提醒只访问公开元数据。
- HTTPS 与发布摘要不代替包签名。即使 GitHub 发布元数据被篡改，安装包仍必须通过当前已安装签名和 Android 安装器的检查；本机制不声称抵御用户设备或签名私钥本身失陷。没有服务器端控制、自动执行或动态加载下载的代码。

## 验证与局限

JVM 测试覆盖异常元数据、资产超限、恶意 URL/跳转、截断/额外字节/错误哈希、I/O 异常、取消回收、并发、缓存空间、包名/版本/签名比较及页面状态。源与打包后的 Provider 必须指向专用 ready 子目录。真实 Compose 宿主图覆盖下载、结果、拒绝与权限文案。

宿主/JVM 测试不能替代 Android 设备上的 PackageManager 验签、FileProvider URI 交接、厂商未知来源授权/设备管理策略、实际下载网络条件、旋转及系统安装确认。使用真机测试时应检查允许与拒绝两条路径、断网取消、系统重启、不同签名及正常覆盖；不要为测试卸载现有用户配置。

官方参考：[GitHub 发布资产接口](https://docs.github.com/en/rest/releases/assets)，[Android FileProvider 安全目录](https://developer.android.com/privacy-and-security/risks/file-providers)，[Android PackageManager](https://developer.android.com/reference/android/content/pm/PackageManager)。
