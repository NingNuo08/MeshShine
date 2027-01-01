<div align="center">
  <img src="metadata/en-US/images/icon.png" width="100" alt="MeshShine 图标">
  <h1>MeshShine</h1>
  <p><strong>看见你的网络。</strong></p>
  <p>基于 Tailscale 的非官方网络客户端与可视化伴侣。<br>让手机、NAS、电脑、云服务器之间的连接、设备与链路状态一目了然。</p>
  <p>
    <a href="https://github.com/NingNuo08/MeshShine/releases/latest"><strong>下载 Android 正式版</strong></a>
    &nbsp;·&nbsp;
    <a href="docs/FEATURES.md">功能与使用指南</a>
    &nbsp;·&nbsp;
    <a href="CHANGELOG.md">更新记录</a>
    &nbsp;·&nbsp;
    <a href="docs/BUILD.md">构建指南</a>
  </p>
  <p>Android 8.0+ · Windows 11 x64 源码预览 · BSD-3-Clause · 保留官方 Tailscale 网络核心</p>
</div>

## 当前版本

| 平台 | 公开正式版 | 本分支源码预览 |
| :--- | :--- | :--- |
| Android | [1.3.2 · 最新正式 APK](https://github.com/NingNuo08/MeshShine/releases/tag/v1.3.2) | 1.4.2：快开、八种语言、设备详情、事件时间线、接力标志 |
| Windows | 尚无正式发行 | 0.4.0-local：桌面看板、拓扑、设备与服务入口、托盘和窗口记忆、有条件的连接／出口与已有登录链接控制 |

此分支仅公开源码预览，不上传预览 APK、EXE 或 ZIP，不改变 GitHub Releases 的正式 Latest；Android 最新正式发行仍为 1.3.2。预览源码可供审阅及自行构建，但不代表真机、GPU、实际 VPN 或系统环境的验收已经完成。

Windows 0.4.0-local 是源码预览，依赖已安装并运行的官方签名 Tailscale 后台服务，不要求官方 GUI 常驻。仅对唯一、已核实且非受管的已有配置提供另行确认的连接／断开、明确选择／停用出口；若存在新近观测、身份与权限核实通过的官方登录链接，可以确认后交给系统浏览器一次。首次注册、新配置登录、其他账号切换仍需官方客户端。首个／最后一个官方前台会话可能激活／断开已有连接；托盘的显式隐藏会结束会话，恢复窗口不自动重连。拓扑只显示本机观测到的路径。真实 VPN、登录、出口路径、系统托盘与多屏使用未实机验证；本地 Windows 预览 EXE 未签名，尚无公开二进制发行。它不是新内核或驱动，也不使用 Android APK 更新渠道。详见 [Windows 源码预览说明](windows/README.md)。

<div align="center">
  <img src="android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt/HomeTwoActiveDark_ba5edd58_0.png" width="230" alt="Android 1.4.2 看板">
  <img src="android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/StartupVisualTestKt/StartupUnknownDark_ba5edd58_0.png" width="230" alt="Android 1.4.2 本地快开">
  <p><sub>Android 1.4.2：真实生产 Compose 组件的 Layoutlib 宿主渲染，使用虚构节点。设备状态尚未确认时保留本地页面，不伪造连接或设备信息。</sub></p>
  <img src="windows/preview.png" width="100%" alt="Windows 0.4.0-local 桌面看板">
  <p><sub>Windows 0.4.0-local：真实 WPF 组件合成数据渲染；系统 DWM 按钮区留空。以上均非实机网络、GPU 或启动耗时的证明。</sub></p>
</div>

Android 1.3.2 正式版的界面参见 [1.3.1 看板](docs/visual-preview-1.3.1.png)及[安全更新流程](docs/update-preview-1.3.2.png)。

## 功能

MeshShine 不是重新实现 Tailscale 协议。沿用原有账号、Tailnet、访问权限和官方网络核心，把日常操作集中在容易理解的界面上。

| 功能 | 怎样使用 |
| :--- | :--- |
| **网络看板** | 首页查看在线设备、近 60 秒真实节点颗粒、前台收发速率与已测平均延迟，控制连接和已批准的出口节点。 |
| **设备目录** | 搜索名称或 IP，复制地址，长按置顶或查看更多操作；对符合条件的在线设备测延迟，对比可用的自建出口。 |
| **拓扑** | 从本机视角了解已观测的设备路径；点选在线节点，按需连续测 6 次延迟。不是远端设备间的全网拓扑。 |
| **日志** | 查看前台会话内有限的事件与流量统计，并非后台长期审计记录。 |
| **Taildrop** | 从其他 Android 应用使用系统分享菜单，将文件发送给符合上游权限的设备。 |
| **网络脉搏小组件** | 在桌面添加小组件，查看置顶设备与当前出口；刷新受系统约束。 |
| **隐藏模式** | 点按眼睛图标隐藏可见标识，也遮盖相关通知及小组件。不会改变访问权限或擦除已保存的历史。 |
| **应用内更新** | 设置 → 关于 MeshShine → 检查更新；手动下载、校验并由 Android 确认安装。 |

**Android 1.4.2 源码预览（包含 1.4.0–1.4.1 的改进）：**

- 界面语言扩展至简体中文、繁体中文、英语、日语、韩语、西班牙语、巴西葡萄牙语、德语；Android 13 起支持系统提供的应用语言选择。
- 设备目录与拓扑共用链路详情；前台事件明确区分连接、出口、路径、设备变化与探测结果。
- 节点间真实 TCP 速率测试（预览）：从在线设备详情进入，Android 13+、所选 Linux／受支持 NAS 上手动运行接收助手、一次性配对、已确认直连。不会自动探测或测速，目前不支持 Windows 接收端。
- 新的分层玻璃导航与显示层动效，以及应用内功能指南。真实设备性能、系统通知与 VPN 兼容性仍需通过试用验收。

- 设备 Tag 分组与收藏、前台关注提醒、脱敏诊断和导航改进；快开页面先提供可用的本地信息，后台状态、当前账户及管理策略核实后才显示相应的设备和私有数据。连接操作仍受原有权限及策略约束。
- Android 与 Windows 使用同一原创「接力」标识。真实手机冷启动时间、实际 VPN、OEM 通知、GPU 动效及 Windows 多屏／系统窗口仍需实际设备验证。

[逐步使用指南与准确的测量口径 →](docs/FEATURES.md)

## 下载与开始使用

1. 打开 [GitHub Releases](https://github.com/NingNuo08/MeshShine/releases/latest)，下载最新 Android 正式版的 APK 资产，并按发布说明核对 SHA-256。
2. 在 Android 8.0 及以上设备安装，打开 MeshShine，使用现有 Tailscale 账号登录，按系统提示授权 VPN。
3. 连接后即可看到 Tailnet 中的设备。需要通过其他设备上网时，选择已获批准的出口节点；它必须在线且提供出口。组织策略仍然有效。

包名为 com.tailscale.ipn.zh，可与官方应用共存，但同一时间只能启用一个 Android VPN。同一签名的旧版可覆盖升级；不同签名的本地构建不能直接覆盖安装。不要为了试用预览而卸载日常使用的已签名版本。

在设置的「关于」页面可检查正式发行。自 1.3.2 起可主动下载 APK，核对大小、SHA-256、包名、版本与当前签名，校验通过后再由你点击安装并通过系统确认。后台更新提醒（默认开启）只约每 12 小时检查，系统可能延迟任务，并非实时推送，绝不自动下载或安装。[更新安全说明](docs/UPDATE_SECURITY.md)

仓库已更名为 MeshShine。1.2.3 及之前的版本需从新发布页手动覆盖升级一次，后续版本才会使用新更新地址。公开安装包与更新说明以 Releases 为准，不以提交次数或开发分支代替正式发行。

手机、平板为主要设计及测试目标；Android TV 保留兼容上游的电视布局，不代表全部手机功能已移植。

## 设计与安全

- OLED 纯黑、黑白极简、lime 强调色、统一原创标识。导航点按或横拖，再点当前标签回到顶部；老旧系统使用可读材质回退。
- 隐藏模式属于展示层，不清除历史通知、系统记录或代替访问控制。
- 构建时核验官方 APK 签名，逐架构比较原生 libgojni.so，不改动官方网络协议与 Go/JNI 核心。上游升级需经过补丁复现及兼容检查。
- [查看自动兼容检查](https://github.com/NingNuo08/MeshShine/actions/workflows/upstream.yml)。公开版本在 Releases 列出变更、APK 哈希、核心版本与已完成验证。宿主截图不等于真机 GPU、VPN 或 OEM 实测。

## 构建与参与

欢迎提交实际使用问题、设计建议及 Pull Request。报告问题时，请附系统版本、客户端版本、复现步骤及脱敏截图，不要上传配对码、密钥、完整设备名称或真实地址。

- [从源码构建](docs/BUILD.md)
- [报告问题](https://github.com/NingNuo08/MeshShine/issues)
- [更新记录](CHANGELOG.md)
- [设计规范与实际视觉验收](docs/DESIGN.md)
- [上游项目与构建说明](docs/UPSTREAM.md)

## 致谢与许可证

MeshShine 由 [NingNuo08](https://github.com/NingNuo08) 维护，Codex 协助开发及验证。项目基于 [Tailscale Android](https://github.com/tailscale/tailscale-android)，保留原作者版权与 [BSD-3-Clause 许可证](LICENSE)、[专利声明](PATENTS) 和[第三方许可](android/src/main/assets/kyant)。

网络可视化的设计灵感来自飞牛 fnOS 应用中心的 Tailscale 客户端（1.106.6-2），感谢发布者徐大大及参与设计开发的朋友们。液态玻璃导航采用 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 相关组件。

MeshShine 是独立的非官方客户端，与 Tailscale Inc. 无隶属关系，也未获官方背书。
