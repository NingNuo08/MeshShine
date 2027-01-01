<div align="center">
  <img src="metadata/en-US/images/icon.png" width="100" alt="MeshShine 图标">
  <h1>MeshShine</h1>
  <p><strong>看见你的网络。</strong></p>
  <p>为 Android 打造的非官方 Tailscale 客户端。<br>把手机、NAS、电脑和云服务器连接起来，让网络状态、流量与路径一目了然。</p>
  <p>
    <a href="https://github.com/NingNuo08/MeshShine/releases/latest"><strong>下载 Android APK</strong></a>
    &nbsp;·&nbsp;
    <a href="CHANGELOG.md">更新记录</a>
    &nbsp;·&nbsp;
    <a href="docs/BUILD.md">构建指南</a>
    &nbsp;·&nbsp;
    <a href="https://github.com/NingNuo08/MeshShine/issues">问题反馈</a>
  </p>
  <p>中文界面 · Android 8.0+ · BSD-3-Clause · 官方 Tailscale 内核</p>
  <img src="docs/visual-preview-1.2.5.png" width="100%" alt="MeshShine 设备页与日志页的真实 Compose 明暗主题宿主渲染">
  <p><sub>1.2.5 生产 Compose 组件在 Android 官方 Layoutlib 中的实际宿主渲染，使用虚构数据及无硬件特效的材质回退。并非手机截图。</sub></p>
</div>

## 不只是中文翻译

MeshShine 保留 Tailscale 的组网与 VPN 能力，将常用网络操作集中在四个页面：仪表盘、设备、拓扑和日志。你不需要重新搭建一套控制服务器或迁移现有 Tailscale 网络。

| 功能 | 体验 |
| :--- | :--- |
| **网络仪表盘** | 查看连接状态、当前出口与节点收发速率。蓝色和绿色波纹对应接收与发送，点选节点即可查看单台设备。 |
| **设备与延迟** | 按名称或 IP 搜索设备、查看在线状态、直连或中继路径，对比在线自建出口延迟。 |
| **拓扑与日志** | 直观展示设备关系与通信路径，记录本次前台会话的流量、上下线和测速事件。 |
| **连接控制** | 快速切换连接与已批准的出口节点，向下浏览时仍可使用紧凑连接栏。 |
| **视觉与隐私** | 明暗主题、液态玻璃导航、系统图标、桌面小组件及隐藏模式。 |

<p align="center"><img src="docs/pulse.svg" width="520" alt="MeshShine 网络脉搏桌面小组件设计示意"></p>
<p align="center"><sub>桌面网络脉搏：将常用设备置顶，添加小组件后可直接查看状态与手动测延迟。示例数据，非实机截图。</sub></p>

[了解详细功能、流量与延迟口径 →](docs/FEATURES.md)

## 下载与开始使用

1. 前往 [GitHub Releases](https://github.com/NingNuo08/MeshShine/releases/latest)，下载最新正式版的 APK 资产，并按发布说明核对 SHA-256。
2. 在 Android 8.0 及以上设备安装，打开 MeshShine，使用现有 Tailscale 账号登录，按系统提示授权 VPN。
3. 连接后即可看到 Tailnet 中的设备。需要通过其他节点上网时，在出口节点中选择已获批准的设备。

MeshShine 的包名为 com.tailscale.ipn.zh，可与官方应用共存，但同一时间只能启用一个 Android VPN。同一签名的旧版可覆盖升级；自行构建的不同签名版本不能直接覆盖安装，卸载前请留意本地数据可能丢失。

在设置的「关于」页面可以手动检查更新，也可以开启或关闭后台更新提醒（默认开启）。新的正式版 APK 就绪后，在具备系统通知权限与网络时约每 12 小时检查一次，点击通知可查看 Release；Android 可能延迟任务，并非实时推送。不会在后台下载或安装 APK。

仓库已更名为 MeshShine。1.2.3 及之前的版本需从新发布页手动覆盖升级一次，后续版本才会使用新的更新地址。公开安装包与更新说明以 Releases 为准，不以提交次数或开发分支代替正式发行。

主要可视化界面面向手机和平板。Android TV 保留兼容上游的电视布局，不代表手机四标签功能全部移植到电视端。

## 设计与安全

- **视觉体验**：统一蓝绿品牌、明暗主题与自适应图标。导航可点按或横拖，再点当前标签回到顶部；旧 Android 版本的玻璃效果使用兼容回退。
- **隐私隐藏**：隐藏界面中的网络和设备标识，并同步至桌面小组件、VPN 状态通知与出口节点错误通知。它是展示层的遮盖功能，不会清除系统历史、日志或替代访问控制。
- **网络核心**：构建时核验官方 APK 签名，逐架构比较原生 libgojni.so，不改动官方网络协议与 Go/JNI 核心。上游升级需经过补丁复现与兼容检查。
- **开放维护**：[查看自动兼容检查](https://github.com/NingNuo08/MeshShine/actions/workflows/upstream.yml)。每个公开版本在 Releases 中列出变更、APK 哈希、核心版本及已完成的验证。真实 Android 设备行为以实际测试为准。

## 构建与参与

欢迎提交实际使用问题、设计建议及 Pull Request。报告问题时，请附上系统版本、客户端版本、复现步骤和已遮盖私人信息的截图。

- [从源码构建](docs/BUILD.md)
- [报告问题](https://github.com/NingNuo08/MeshShine/issues)
- [更新记录](CHANGELOG.md)
- [上游项目与构建说明](docs/UPSTREAM.md)

## 致谢与许可证

MeshShine 由 [NingNuo08](https://github.com/NingNuo08) 维护，Codex 协助开发及验证。项目基于 [Tailscale Android](https://github.com/tailscale/tailscale-android)，保留原作者版权与 [BSD-3-Clause 许可证](LICENSE)、[专利声明](PATENTS) 和[第三方许可](android/src/main/assets/kyant)。

网络可视化的设计灵感来自飞牛 fnOS 应用中心的 Tailscale 客户端（1.106.6-2），感谢发布者徐大大及参与设计开发的朋友们。液态玻璃导航采用 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 相关组件。

MeshShine 是独立的非官方客户端，与 Tailscale Inc. 无隶属关系，也未获官方背书。
