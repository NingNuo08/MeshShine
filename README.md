# MeshShine

一个注重视觉体验和网络可视化的 Android 客户端，用中文管理手机、家里的 NAS 和云服务器。基于 [Tailscale Android](https://github.com/tailscale/tailscale-android) 的非官方客户端，沿用官方网络内核。

**[下载最新 APK](https://github.com/NingNuo08/tailscale-android-zh/releases/latest)**　·　[更新记录](https://github.com/NingNuo08/tailscale-android-zh/releases)　·　[反馈问题](https://github.com/NingNuo08/tailscale-android-zh/issues)　·　[构建指南](docs/BUILD.md)

<p align="center">
  <img src="docs/overview.svg" width="32%" alt="仪表盘，蓝色和绿色点阵显示各设备的收发流量">
  <img src="docs/devices.svg" width="32%" alt="设备列表，搜索地址并查看直连、中继和延迟">
  <img src="docs/topology.svg" width="32%" alt="拓扑图，查看手机与各台设备的在线状态">
</p>

<p align="center"><sub>1.1.x 界面设计示意图，使用虚构数据。1.2.0 已更新品牌、主题及连接与出口卡片，具体效果以实际版本为准。</sub></p>

### 1.2.2 · 统一图标系统

新版使用蓝绿渐变的 M 形网状连接标记；自适应桌面图标、系统主题单色层、五种 DPI 的传统圆形与圆角图标，以及 Android TV 横幅统一品牌。应用通知小图标使用透明背景的单色轮廓，断开时中央明确分离，不依赖颜色；系统自带 VPN 钥匙图标不受影响。快捷设置保留原有连接行为，仅替换图标与名称。

<p align="center"><img src="docs/icon-comparison.png" width="95%" alt="MeshShine 新旧图标、适配蒙版、单色和通知图标的资源渲染对比"></p>

<p align="center"><sub>以真实版本图标资源绘制的效果对比，系统遮罩及着色是示意，并非手机截图。</sub></p>

### 1.2.1 · 隐私与可读性

- 隐藏模式持续覆盖断开和重连界面，统一隐私、健康及主连接控制入口。
- 优化明暗主题的出口操作文字对比度、主 VPN 开关的辅助功能标签及较大字体下的控制布局。
- 流量等待采样时不再误显示 0 B/s；仅在确有可比样本时显示测量值，并注明部分设备样本覆盖。

### 1.2.0 · MeshShine 视觉基础

- 使用 MeshShine 品牌名称，沿用蓝绿脉搏图标；包名、签名与官方网络内核保持不变。
- 统一明暗主题、组件圆角与卡片样式；首页凸显真实连接状态及出口节点，设备地址降为辅助信息。
- 保留原有设备流量、拓扑、测速、权限与出口控制逻辑。

### 1.1.0 测试版 · 桌面小组件与延迟

[下载测试版](https://github.com/NingNuo08/tailscale-android-zh/releases/tag/v1.1.0-beta.1)　·　首次安装后先打开应用，再从桌面组件列表添加「MeshShine · 网络脉搏」（1.1.0 中为 Tailscale · 网络脉搏）。

![新图标和 4×2 桌面组件，使用示例数据](docs/pulse.svg)

- **桌面**　长按设备将其置顶。组件最多显示两台，当前出口优先。点「测延迟」刷新，时间为上次测量时刻。点卡片打开应用。组件不定时发包，系统暂停进程时显示可能滞后。隐私按钮也会遮挡组件名称。
- **延迟**　在仪表盘或拓扑点选在线 IPv4 节点，再点「连续测 6 次」。每台保留最近 20 次会话样本。平均值只计有效响应，抖动按相邻有效样本的延迟差绝对值求平均。未响应也可能是超时，不能直接视为丢包率。
- **拓扑**　直连用实线，中继用虚线，路径未知用点线。设备页可对比在线自建出口的 Ping 延迟，显示最多三个结果。出口仍需手动选择，测速不会改变路由。

### 看看谁在传输数据

- **仪表盘**　每个亮点代表一台在线设备。蓝色波纹表示接收，绿色表示发送。点一下节点看单台速率，再点一次回到总览。
- **设备**　按名称或 IP 搜索，一键测量在线设备的延迟。最近有通信时可查看直连或中继状态。
- **拓扑**　手机在中央，连线表示对端在线。光点随流量移动，方向对应发送和接收。
- **日志**　查看本次前台收发量、设备上下线和延迟记录。最多保留 150 条会话事件。

### 横拖切换页面

<p align="center"><img src="docs/navigation.svg" width="75%" alt="液态玻璃滑块在四个标签之间移动的动画示意"></p>

底部的[液态玻璃导航](https://github.com/Kyant0/AndroidLiquidGlass)支持点按和横拖，再点当前标签可回到顶部。Android 13 起支持折射，Android 12 支持模糊，较早版本使用不透明度更高的底色。

### 安装与更新

支持 Android 8.0 及以上。首次使用需登录并授权 VPN。语言和明暗主题跟随系统。选择已获批准的出口节点后，手机可通过该设备上网。

MeshShine 包名保持 `com.tailscale.ipn.zh`，可与官方版共存，登录状态各自独立。1.2.0 桌面名称改为 **MeshShine**，1.2.2 起使用新的 M 形连接图标。使用同一签名的旧版可覆盖升级。

在 **设置 → 关于 → 检查更新** 查询 GitHub 正式版。仅在点按时发出请求，GitHub 可见请求 IP，查询不附带账号、设备列表或日志。请在反馈问题前遮挡私人信息。

<details>
<summary>签名与内核校验</summary>

发布证书 SHA-256 为 `e8759b8802b9f985de6d2a1da9c8a2245f72deaf97f3c131afb87973dfe7f5b7`。

构建脚本核验官方 APK 签名，并对比各架构的 `libgojni.so` 哈希。[查看上游兼容检查](https://github.com/NingNuo08/tailscale-android-zh/actions/workflows/upstream.yml)。

</details>

### 设计致谢

仪表盘布局、点阵流量波纹和网络拓扑的设计灵感来自飞牛 fnOS 应用中心的 Tailscale 客户端（1.106.6-2）。感谢发布者 **徐大大** 和参与该版本设计与开发的朋友们。

### 项目维护

[NingNuo08](https://github.com/NingNuo08) 负责产品设计、测试与发布，[Codex](https://github.com/codex) 协助开发和维护。

[BSD-3-Clause](LICENSE) · [上游说明](docs/UPSTREAM.md) · [第三方许可](android/src/main/assets/kyant) · 本项目与 Tailscale Inc. 无隶属关系。
