# 构建与维护

## 跟进上游

GitHub Actions 每周一和提交变更时检查已固定版本的源码能否复原，并对更新的官方 Android 稳定版试应用补丁、检查翻译。结果见运行摘要。检查仅有读取权限，不自动合并、签名或发布。原版工作流保存在 .github/upstream-workflows 供参考。

版本配置在 `zh/version.properties`。客户端用独立的 X.Y.Z，主版本 1–999，次版本与修订号各 0–99。每次发包都要增加客户端版本，包括只升级内核时。内核更新后将通过验证的源码差异和 CORE_VERSION 一同提交。正式版标签用 vX.Y.Z，先上传 APK 再公开 Release。手机端只查询正式版。每个可发布的客户端版本都应同步创建 Release、上传已签名并验证的 MeshShine-X.Y.Z.apk 和简洁变更说明；标签必须指向实际构建的准确提交。先以草稿状态上传 APK，核验上传资产的文件名、状态、大小及 SHA-256 后，再将 Release 公开为正式版。客户端提醒仅接受该规范的已上传 APK 资产。纯文档修订无需重新生成 APK。

在 Windows PowerShell 7 下准备 JDK 21、Go、Git、Python 3.10+ 和 Android SDK，将 JAVA_HOME、ANDROID_HOME 及 PATH 指向相应工具。当前需要 Android 37.0 平台和 36.0.0 构建工具。自行构建首次运行会生成个人签名，后续使用同一个 Windows 账号。

```powershell
pwsh -File zh/rebuild.ps1 -Version 1.106.7 -CheckOnly
pwsh -File zh/rebuild.ps1 -Version 1.106.7
```

将版本号换成官方稳定版。脚本在 .rebuild 下创建独立目录，匹配官方源码标签、应用界面补丁并检查中文资源。完整构建还会校验官方 APK 签名、用上游 Go 绑定生成 Java 接口、直接复用各架构 libgojni.so、执行单元测试、签名和比对内核哈希。输出目录在终端显示。上游改变接口、签名或资源键时需人工检查。脚本不会提交代码或自行发布。

本地签名保存在用户目录的 .android/tailscale-zh 中，密码使用 Windows DPAPI 保护。请保留密钥并在迁移电脑前妥善备份可恢复的密钥和口令。丢失签名会影响覆盖升级。官方商店不会更新此包。原发布签名证书 SHA-256：e8759b8802b9f985de6d2a1da9c8a2245f72deaf97f3c131afb87973dfe7f5b7。

## 维护范围

- zh/interface.patch 包含原有文件的差异。修改原有界面后需要同步此补丁。
- PhoneDashboard.kt、ui/dashboard（包含 MeshStyle 品牌与样式组件）、TrafficTest.kt、UpdateTest.kt、MeshStyleTest.kt、NotificationPrivacyTest.kt、values/dashboard.xml 和 values-zh 为独立增量。
- 保留上游许可及原文说明。[上游文档](UPSTREAM.md)中的官方构建和下载说明适用于上游项目，MeshShine 按上面的流程生成。

## 品牌资源

图标由 `zh/brand_assets.py` 生成（需 Python + Pillow，仅在主动修改品牌素材时使用）。生成的 XML、WebP、PNG 均提交到仓库；日常构建和兼容性检查不需要 Pillow 或外部字体。重建时按文件覆盖启动图标、五种 DPI、主题单色、通知/快捷设置图标及 TV 横幅。资源由 `zh/check.py` 中的品牌验证校验尺寸、单色层、连接/断开形状和自适应引用。

## 视觉回归

[视觉设计和真实 Compose 截图测试](VISUAL_TESTING.md)说明如何用主机端 Layoutlib 渲染生产组件和虚构数据。截图比较与单元测试、上游兼容检查分别执行；主机截图不能代替物理 Android 设备的实时折射、动画和可达性验收。
