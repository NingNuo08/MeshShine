# Windows 独立前端：后续会话架构（未实施）

Windows 0.1.0 仍是配置只读伴侣，必须验证同用户官方 GUI 才可查询。目标下一阶段是仅在后台保留已经由官方安装程序安装的 Tailscale 服务/驱动，由 MeshShine Windows 自己保持官方前台会话；不再要求官方 GUI 进程运行。这不是把 Android APK 的网络核心直接搬到 PC，也不是新建 tailnet 节点。

## 官方行为和风险

官方开源 v1.106.7 的 ipnserver 在第一个活动用户 HTTP 请求时为 daemon 设置当前 Windows 用户，在最后一个结束时释放该用户。LocalBackend.resolveBestProfileLocked 则会按活动用户选择其自己的现有/默认 profile；若没有活动用户，Windows 可按既有 Unattended/AlwaysOn 等背景策略继续，否则可能断连。只读 status 同样建立请求，所以不能靠反复短 CLI 假装无副作用。

- 官方服务及其更新由官方签名 MSI/EXE、Tailscale 更新机制或管理员已有 MDM 策略负责。正常的官方安装/UAC 是唯一预期的系统变更路径。MeshShine 不重新打包闭源 Windows GUI 或签名驱动、不重新注册 Windows 服务、不自动卸载或停止官方软件、不自动安装、不运行 LocalSystem/管理员绕过身份。官方 TS_WINUI=0 控制的是现代窗口 UI/依赖，并非保证根本不安装官方托盘客户端。
- 用户已有、已核实的 Unattended 模式使服务可在用户退出或重启后继续，所有者仍是启用该模式的 Windows 用户。不要为了探测该模式在没有会话时调用有副作用的 API，不修改注册表、不自动切换 ForceDaemon 或服务所有者。未核实状态默认不承诺保持连接。
- Windows 0.1 当前官方 GUI process gate 是保守先决条件，不等价于确认存在活动 LocalAPI 请求；这个限制已在本地预览的 warning / SECURITY 说明。

## 拟议阶段

1. 先实现用户显式「开始 MeshShine 前台会话」的独立、普通权限会话适配器。官方 client/local 包提供持续的 WatchIPNBus（公开源码 API，但标注不稳定）；官方 safesocket 提供 Windows named-pipe 连接及身份识别级别。采用不修改上游的固定版本 Go 小适配器、只允许被保护的官方默认管道，禁止其默认开发版 per-user pipe 回退、任意 socket 地址、HTTP 代理、错误后切换到其它地址。UI 和 adapter 之间只用自己的私有继承管道或窄 stdin/stdout 协议，不开放 TCP/HTTP 服务、不运行 tsnet、不新建节点，不载入官方密钥/状态文件。
2. 在用户明确确认后建立一条长生命周期 WatchIPNBus 流；先校验支持的签名核心版本和身份，限长度/结构/节流；只向 UI 传递白名单展示数据，忽略未知字段和非所需 Prefs/netmap/认证链接。官方命令行 debug watch-ipn 会输出原始通知，且不是稳定产品接口，不用于生产。不自行组合 LocalAPI 权限、不使用只适用于 daemon 进程内部的 NotifyInProcessNoDisconnect。
3. 前台 stream 存在期间由官方 daemon 的 active request/account 权限约束控制本机 profile；只在此期间刷新当前状态、明确显示活动身份，并保持跨页面/最小化的同一会话。其他用户或 MDM 拒绝、身份变更、流断裂、服务重启、注销、退出或取消时关闭、清除本地数据并暂停；初版失败后仅用户主动重试，避免循环抢用户。用户选择关闭窗口但保留本应用托盘才允许继续；真正退出释放会话并明确此时可能断连。已经受官方 Unattended/AlwaysOn 保护的背景连接归官方处理。
4. 独立会话的隔离/退出和兼容测试通过后，才增加明确授权的连接控制、登录与退出节点操作。官方 StartLoginInteractive 及 Watch 通知的 BrowseToURL 可用于系统浏览器 SSO；只向用户显示经验证的目标、明确点击才打开，不记录登录 URL、token 或密码，尊重自定义控制服务器和既有系统策略。读取有效 MDM/菜单可见性/AlwaysOn/强制出口等官方政策，不仅依赖 daemon 对写操作的强制检查；无法确认能力就保持只读。禁用/切账号/Unattended 需用户理解影响并单独确认，不以自动设置规避政策。
5. 生命周期与真实系统测试必须先在隔离辅助 VM/新建测试账号上执行（用户明确批准），覆盖两个 Windows 用户、同/异 session、已存在官方 GUI/无 GUI、已启用/未启用 Unattended、只读/拒绝策略、注销/休眠/核心升级/服务崩溃、切账号、退出与网络断开。真实用户 PC 不用于无授权 profile 试验。只有证明 official daemon/driver/hash 不变、没有残留会话、权限拒绝正确和实测回退后，才让 Windows 用户选择独立模式。

## 原始依据

- https://tailscale.com/docs/reference/tailscaled
- https://tailscale.com/docs/install/windows/msi
- https://tailscale.com/docs/how-to/run-unattended
- https://tailscale.com/docs/features/client/update
- https://tailscale.com/docs/features/tailscale-system-policies
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnserver/server.go （checkConnIdentityLocked、addActiveHTTPRequest）
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnlocal/local.go （CheckIPNConnectionAllowed、SetCurrentUser、resolveBestProfileLocked）
- https://github.com/tailscale/tailscale/blob/v1.106.7/client/local/local.go （WatchIPNBus、StartLoginInteractive）
- https://github.com/tailscale/tailscale/blob/v1.106.7/paths/paths.go （WindowsProtectedPipePrefix、DefaultTailscaledSocket）
- https://github.com/tailscale/tailscale/blob/v1.106.7/safesocket/pipe_windows.go
