# 视觉设计与验收

MeshShine 的定位是个人网络看板与少量直接控制，不是运维工作台。八项统一设计原则见 [MeshShine 设计规范](DESIGN.md)。

## 主机端真实 Compose 截图

项目使用 Android 官方 Compose Preview Screenshot Testing（插件0.0.1-alpha16，AGP 9.4.1，不为截图升级生产构建工具）。

截图 fixture 位于 android/src/screenshotTest。它调用正式 APK 同款 DashboardChrome、TrafficOverview、DashboardComponents、Field、LiquidNav 和 SettingsScreen，而不是重新手绘产品截图。不加载 AppViewModel、Go、LocalAPI，不使用真实 Tailnet、账号、设备名或 IP。参考图中的数据全部虚构，仅用于涵盖指定展示状态。

准备已有构建环境和官方原生绑定后，从仓库根目录执行：

    .\android\gradlew.bat -p android updateDebugScreenshotTest "-PmeshVisualTests=true" --max-workers=3
    .\android\gradlew.bat -p android validateDebugScreenshotTest "-PmeshVisualTests=true" --max-workers=3

第一个命令生成参考图，在人工审阅后更新；第二个执行参考图比较，报告位于 android/build/reports/tests/validateDebugScreenshotTest。普通 APK 发布构建不需要启用截图插件。官方 Layoutlib 是宿主渲染工具，不需要 Android 模拟器或系统镜像。跨操作系统、字体或 Layoutlib 版本可能造成像素差异，更新参考图前应逐张目视复核。

## 1.3.2 应用内更新

![可下载、下载中、已验证、拒绝及大字号权限提醒](update-preview-1.3.2.png)

五张新增参考图调用相同的生产 About 页面与更新面板，演示虚构的 1.3.3 发行状态。使用宿主渲染并无网络访问、设备权限变更或系统安装器调用；不能当作实际下载、系统签名验证或厂商安装器证据。当前共有43张生产组件参考图。

## 1.3.1 设备测速布局回归

![测前、测中、测后真实生产组件宿主渲染](probe-layout-1.3.1.png)

新增七组测量状态截图（360dp 深色、360dp 200% 字号以及 320dp 英文浅色），与原有空闲状态合成三组比较，共38张生产组件参考图。测量数值使用虚构数据。运行以下可选的 Pillow 检查工具可验证三组可见设备分隔线的像素坐标、普通字号状态切换后设备名称/图标区域一致，并重建对照图：

    python docs/verify_probe_layout.py

它在当前参考图中分别检查6、1、6条完整可见分隔线；稳定的像素坐标不是实际手机的点击、滚动或帧率测试。新增过渡仍须真实设备确认；通知模板已更换明确品牌资源，但厂商通知中心对应用图标的取用不由宿主渲染验证。

## 1.3.0 参考效果

![看板、设备、拓扑与日志：实际生产 Compose 宿主渲染](visual-preview-1.3.0.png)

[全部原始参考图](../android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt) 1.3.0共31张、1.3.1共38张、1.3.2共43张：连接页头、首页（0/1/2/5个活动设备、缺样、仅本机、亮色、320dp 200%字号）、设备与日志亮暗及200%、横屏、拓扑亮暗及大字、设置亮暗与200%字号、账户、出口选择亮暗、About/更新亮暗、登录、首次启动介绍。拼图由 visual_gallery.py 缩放排版生成，不重绘组件或伪造截图。

真实客户端的颗粒帧使用已有 per-peer 计数的有效增量和实际时间戳。灰粒表示有效零增量，空白表示没有可比样本。在线设备稳定排序并按页展示，颗粒说明列出实际槽位；平均延迟只统计当前已取得有效测量的节点。覆盖不足会明确标注，不能将有效零与无样本混为一谈。

## 验收边界

宿主 Layoutlib 验证文字、布局、色彩与静态组件，不表示手机 GPU 已执行实时折射、模糊或动画。预览采用与不支持硬件特效时相同的可读回退并为导航保留真实空间。支持RenderEffect时生产导航从滚动内容层采样；实际折射、触摸、滚动可达性、横竖屏迁移、TalkBack、通知栏、系统开屏、帧率和耗电仍须在真实Android设备上验证，不能由预览图代替。
