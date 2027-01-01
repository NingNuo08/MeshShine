# MeshShine Windows

独立的 Windows 只读伴侣，和 MeshShine Android 共享标识、黑白网格与点阵数据视觉。首版 **0.1.0 本地预览（配置只读）**，目前没有公开的 Windows 下载；安卓版的版本、APK 和 Latest 发行流独立维护。

![Windows 实际 WPF 看板离屏渲染，使用虚构节点/数据](preview.png)

## 使用

- 在 Windows 11 x64 安装并登录官方 [Tailscale](https://tailscale.com/download/windows)。本版**不替换**官方客户端或 VPN 驱动，也不管理登录、启动/停止、路由、出口选择或权限。
- 本地测试 ZIP 解压后打开 MeshShine.Windows.exe，无安装器、自动启动或管理员权限请求。需要 .NET Framework 4.8.1（Windows 11 提供）。仅实测 Windows 11 x64；ARM64、其他 Windows 版本和高 DPI 实机尚未验证。
- 应用启动默认暂停，不调用官方 CLI。请先打开当前 Windows 用户的官方 Tailscale 界面并确认连接，然后点「开始查看」并阅读、确认警告。Windows LocalAPI 可能在首/末请求建立或释放活动账号；即使只读取状态也不能保证完全无连接副作用。本版每次请求验证同用户、同会话、签名有效的官方 GUI，失败/非 Running 即停止，须手动重新确认；不探测无人值守配置。
- 在看板和设备页选择设备，可查看状态、地址、最近观察到的路径、手动测试一次延迟。服务入口属于当前可信设备列表及账号：填入名称和真实 HTTP(S) 管理地址，点击打开网站才交给系统默认浏览器，或复制地址。应用不扫描、预访问或内嵌网页。
- 首版是本地自编译未签名程序（区别于必须签名有效的官方 Tailscale CLI）；不是 Microsoft/Tailscale 签名的产品。若设备策略不允许执行，请停止使用预览版，不绕过企业策略。

## 功能与口径

- 本机已安装的官方 tailscale.exe 固定位置签名验证后，只读执行 status --json。读取失败时清空当前设备、点阵和可操作入口。经用户确认且 gate 有效、Running 时约每 3 秒更新；离线/错误停止，最小化/手动暂停不轮询。
- Running 下在线数包含本机。设备在线是控制平面状态，不能证明任意服务可访问；ShareeNode 不显示。路径依据官方 Active、CurAddr、PeerRelay、Relay 字段，是本机最近观测，非全网拓扑。
- 点阵按实际单调时间和每设备 RX/TX 字节计数之差呈现最近 60 秒；首次/重置/丢失/不可比样本留空，灰点表示实际可比的零增量，lime 表示有增量，粒子不是单个数据包。上下行显示可比设备计数器的合计，不是公网测速或所有网卡字节。每 3 秒一个时间槽，同槽若多个样本取最大活动量。最多六行（标明覆盖数量）。设备列表超过 150 条时可搜索更靠后的设备。
- 手动延迟使用已验证当前 IPv4/IPv6 Tailnet 地址，最多一次、3 秒单次超时，前后重新读取账号/设备状态，避免把旧测量显示在新会话。结果最多保留 5 分钟，不自动测量、不测速吞吐。
- 仅已知设备对应用户手填的 HTTP(S) 地址，可保存/移除/复制/打开；不存用户名密码，禁止 URL 凭据、查询及片段，避免分享短期登录链接。地址可以与所选设备的 Tailscale IP 不同（如 subnet router 下的服务），用户确认目标主机，应用不验证设备与 URL 的实际关系。
- 深/浅主题、简体中文与 English（默认系统中文/其他语言回退 English），可在设置内切换，当前切换仅当次会话有效。其它六语言将分期完成后再宣布。数据/显示本地处理，无遥测或账号登录。
- 桌面导航为短促淡入与原生控件交互，遵守系统界面动画选项。目前不是 WinUI 3 或真实液态玻璃 GPU 渲染，不宣称帧率数据。

## 安全边界

详见 [SECURITY.md](SECURITY.md)。程序是非管理员原生 WPF/C#，没有第三方运行库、服务、驱动或新增网络核心。官方服务单独安装及升级。

## 本地构建

Windows 11 x64、.NET Framework 4.8.1 系统编译器、PowerShell。没有联网还原或大型 SDK 依赖。没有 WinUI 3 SDK 的机器上优先可复现 WPF 原生预览；后续 UI 框架可替换而保持状态和安全边界。

```powershell
pwsh -NoProfile -File windows\build.ps1 -Test
pwsh -NoProfile -File windows\build.ps1 -Pack
```

只生成 windows/build 下的本地文件。若同名 ZIP 已存在，构建脚本拒绝覆盖。编译只纳入 windows/src；合成数据和测试控制器仅在单独的 Tests.exe。验证包含真实离屏 WPF 生产视图、不可见原生 Window 生命周期、实际 DPAPI、受控本地子进程与 URI 规则。所有公开示意图来自合成数据，不包含真实尾网信息。无正常可见窗口或真实外部 URL、真节点 Ping 测试；需要专门由使用者确认。

生产 EXE 的 --check 是无窗口只读诊断，只被动验证同用户同会话的已签名官方 GUI 进程，不调用 CLI 或 LocalAPI。退出码 0=GUI gate 可验证，3=未验证；不代表 VPN 已连接。

---

## English

An independent, **read-only local preview** for Windows 11 x64, reusing an existing official Tailscale installation, with the same MeshShine logo and monochrome / lime dashboard. The initial preview is v0.1.0, built locally and unsigned. There is no public Windows release yet; Android uses a separate release channel.

Extract the local portable ZIP and run MeshShine.Windows.exe. It requires Windows' .NET Framework 4.8.1 and a working official Tailscale client. No admin privileges, driver, service, login or routing configuration changes. Launch is paused. Start viewing only after the official GUI is running in your current Windows session and you confirm its warning: Windows LocalAPI can select/release the active profile, even for status reads. Each request requires the verified same-user, same-session, signed official GUI; any failed verification or non-Running status stops polling. Unverified unattended mode is deliberately unsupported. Select a node to inspect its current observed state, measure one explicit latency probe, copy its address or save your own service link. Only explicit clicks open an HTTP(S) link in the system default browser; no port scans, web embedding or prefetch.

History is based on actual local peer counter deltas; unknown samples are blank rather than invented. Peer online state and recent direct/relay path are local observations, not network-wide reachability or a speed test. Raw CLI responses are not saved. User-entered links are DPAPI-encrypted and isolated per profile; credentials, query and fragment are rejected. See SECURITY.md for limitations.

Build/test/pack with the PowerShell commands above. Preview screenshots are actual production WPF views rendered offscreen with synthetic data, not screenshots from a real tailnet. The Windows service and all Android upstream networking code remain unchanged. This project's BSD-3-Clause license and upstream acknowledgments apply.
