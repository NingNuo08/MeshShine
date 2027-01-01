# Windows 阶段 2：独立控制合同（尚未接入发布程序）

当前可交给安全审查的 Windows 0.2.0 固定提交为 b8270044c9196f2fdb7c2e903a491ec2c691dd23。它使用签名官方后台服务与普通 Windows 用户的持续 WatchIPNBus，不需要官方 GUI；仍然只读。该版本的实际前台会话尚未在用户明确知情的隔离条件下验证。

本方案和独立 controlplan Go 包仅描述下一阶段的最小请求合同，并用合成输入单测。生产 bridge 没有导入 controlplan、没有增加写命令、没有调用真实 LocalAPI，不改变 0.2.0 ZIP。

## 1. 官方接口、确认的副作用和权限

对照固定官方 v1.106.7 源码：

- 已存在、曾登录、非 LoggedOut 的 Stopped 配置：PATCH /localapi/v0/prefs，唯一掩码 WantRunningSet=true，值 WantRunning=true。官方 CLI simpleUp 同样使用 EditPrefs。不要调用 start/reset-config、自定义完整 prefs 或 CLI up 的默认选项。
- Running 的断开：同一个掩码，WantRunning=false。不要注销、切 profile 或关闭后台服务。官方 EditPrefsAs 在 daemon 锁内校验 actor.CheckProfileAccess(profile, Disconnect)，结合 AlwaysOn 与允许原因的策略，以及审计。初期不实现任何 MDM 原因覆盖，更不伪造 reason。
- Running 的出口节点：PATCH /prefs 只设置 ExitNodeID / ExitNodeIP / AutoExitNode 对应 masks。显式选中已从同一最新可见 roster 获取的唯一在线 ExitNodeOption 稳定 ID；不按显示名猜测，不采用户输入 IP，不改 LAN 访问、DNS、路由、广告或其他字段。清除出口必须用户主动确认。官方 adjustEditPrefsLocked 对互斥字段做实际清理；再次读回 prefs，区分已请求的选择和运行中的退出路由。禁止在退出路由不可用时自动改回其他出口。
- 登录：POST /localapi/v0/login-interactive，无请求 body。PermitWrite 是官方访问控制，授权 URL 不是 HTTP 返回，而是后续 IPN Notify.BrowseToURL。完成登录可能自动设置 WantRunning=true；认证身份还可能匹配并选择另一既存 profile。若 backend 尚无 control client，该接口会 panic；因此先只规划已有受控配置、明确 NeedsLogin 的再认证，不对 NoState 盲调，不自动创建空 profile、不调用 /start、不送 auth key、不自动切账户。第一次新安装没有已存在 profile 的独立登录要再核实官方初始化与 GUI 流程，而不是用未知参数试。
- GET /localapi/v0/profiles/current（当前配置）和 GET /profiles/（配置清单）自身需要 PermitWrite；读取成功可作为初期写权限先决条件，但不能替代 daemon 对实际写操作的授权。LoginProfile.ID、NodeID、LocalUserID 来源官方；仅内部辨别同用户、同配置，绝不记录完整对象。GET /prefs 只读同一会话的限定字段。
- 该接口没有给 PATCH /prefs 提供原子条件更新/compare-and-swap profile ID 的参数。任意外部 GUI/CLI 在核对与写入之间同时切换 profile 的微小竞态不能声称消除。预览先限制一个已确认的当前 Windows 用户自有 profile、已由用户手动关闭竞争 GUI，不代用户关闭；同一持久 Watch 的 SessionID、观察 revision、policy stamp、profile 和 owner 前后匹配。减少窗口、明确披露。任何变化或证据不足拒绝写入。不建议在多配置、管理设备或并发管理场景开放早期控制能力。

## 2. 可用版本与 MDM

0.2.0 只读兼容 1.104.6 / 1.106.7。阶段 2 初期写合同仅规划 1.106.7：该版本有 daemon-side NotifySysPolicyChanges 及 NodeGUIVisibility；1.104.6 的旧权限/政策协议尚需独立审核，保持只读。用户设备不会被自动升级、安装或提权；如确需新官方服务，则让用户自行通过官方渠道完成签名升级。

同一普通 Windows 用户的授权 token；只连接原有受保护官方管道，持续 Watch，严格 SCM/pipe PID/liveness，禁止系统账户、提升权限、服务重配、环境切换或 dev pipe 回退。控制前后重新从官方权威状态取得有效 machine+user policy。

最初保守地将任何管理配置、无法确定、GUI 隐藏/节点限制、AlwaysOn/原因覆盖、强制出口/出口选择可见性、ACL 或策略拒绝均视为仅只读。即使官方允许有原因的覆盖，也不代用户提供理由；不修改 ForceDaemon / Unattended、ACL、用户配置、注册表。HTTP403、策略错误或签名版本变化须清除 pending 控制，不自动重试。

## 3. UI 和会话状态

明确区分「建立 MeshShine 前台会话」「连接 Tailscale VPN」「断开 VPN」「结束本应用会话」。显示当前 profile 的简短本地标签，不持久化敏感身份；控制不可用时说明原因。阶段 2 的观察者需要在 Stopped / NeedsLogin / NeedsMachineAuth 时保留同一合规 Watch，而不是像 0.2.0 一律关闭；只在已知合法会话中显示不可操作状态。禁止把 Starting 短暂态误为断线或无限等待。切用户、退出程序、错误、策略拒绝及 watch EOF 即失效。

确认动作冻结身份、会话 generation、policy stamp、明确目标；执行前重新读取不超过 2s 的 profile/状态/policy，确认有效期最多 30s。只发一次固定 method/path/body，然后读回同一 scope 以及后续 Watch 状态；成功状态需要实际 Running/Stopped 或确切当前配置。超时/请求丢失显示「结果未知，请重新查看状态」，绝不自动重复 PATCH、回滚、断开或切换其他 profile。出口说明明确网络流量会经选择节点及已有 LAN/DNS 设置，并仅确认偏好与运行状态，不作外网连通性保证。

## 4. 认证 URL 安全

只接收同一 live Watch、显式 login 请求开始后的新事件序号；丢弃初始或历史 BrowseToURL、并发登录、profile/policy 变化、失效与重复。2 分钟内有效、进 UI 后立即提供单次「打开官方登录页」按钮，用户主动打开系统默认浏览器（非 WebView、不过代理、不预访问、不取 Cookie/令牌），显示经过验证的主机。依据官方 v1.106.7 TestValidPopBrowserURL，初期仅接受 HTTPS 且精确 login.tailscale.com 或 controlplane.tailscale.com 的 /a/<token>（标准端口、无凭据/片段/隐藏路径）。未知域名/路径和自托管控制面暂不支持，不能绕过。认证 URL 只做一次短暂内存转交，不出日志、剪贴板、通知、DPAPI、报告、不公开。若登陆成功后服务按明确认证账号切换配置，清空旧设备、历史、服务入口及 pending 动作，并提示真实状态；不会自动切 profile。登录成功可能启动网络是确认文案必须包含的风险。

## 5. 验收与后续

先审查并在用户明确知情、允许连接可能受影响的条件下，用隔离环境验证 0.2.0 持久 Watch（同用户、有/无官方 GUI、普通/多用户、Unattended、服务重启、策略限制、防并发与清理）。用户正在排查 Android VPN 网络问题，暂不干扰真实网络。

controlplan 已提供纯合成 payload/目标/显式确认/代次/MDM/旧daemon/不一致结果/URL一次性验证。它没有传输层，无法执行任何请求。生产待办：实现严格 whitelist IPC 的动作与原子本地串行，按上述只读预检，安全暂存一次性事件、实际标准浏览器点击，以及围绕控制按钮的 WPF 状态机和模拟 IPC 测试。新安装流程、账号切换、Headscale、多 profile、注销/删除、管理策略 reason 暂不实现。实机授权验收成功才面向用户交付可控制的 0.3.0；不称 0.2.0 为完全替代。

源代码证据：

- https://github.com/tailscale/tailscale/blob/v1.106.7/client/local/local.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/localapi/localapi.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnlocal/local.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnlocal/local_test.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/ipnauth/policy.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/ipn/prefs.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/cmd/tailscale/cli/up.go
- https://github.com/tailscale/tailscale/blob/v1.106.7/util/syspolicy/pkey/pkey.go
