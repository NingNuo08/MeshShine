# Windows 0.3.0 窄连接控制实施边界

0.2.0 b827004 仍是独立只读会话预览。0.3.0 仅在原有持久 Watch 上接入明确确认的连接/断开。官方 1.104.6 与 1.106.7 的 LocalAPI profile/偏好权限合同相同；二者均支持 NotifySysPolicyChanges=1<<17 的同 named-pipe SID 初始快照；同时强制独立当前普通用户+机器合并 policy，未知只读。控制候选必须独立终审，不能用合成测试冒称真实 VPN 已验证。

实际路径：固定官方签名服务预检 → 已显式授权且同一 pinned Watch → 当前普通 token SID 和唯一已有官方 profile → write-permission GET profile/列表、prefs/实际 Running self、一致的机器及当前用户政策（任何管理/未知策略拒绝）→ 纯随机一次性 token → WPF单独明确确认 → 所有证明重新读取，观察 revision/同一会话范围 → 唯一 WantRunning/WantRunningSet masked PATCH；失效或超时不重试。状态来自真实下一次 Watch/Status。存在外部进程并发的最后间隙，不是排他锁或 daemon CAS。

连接前不得自动启动/停止官方 GUI/服务、提权、切 profile 或开启无人值守。登录、Headscale、其他/多个用户配置、出口切换暂不提供。尤其 AutoExitNode/旧ExitNodeID未解析/旧ExitIP不明确时不得构造出口指令；之前的 controlplan 其他分支只是未来纯合成合同，不在生产 IPC 白名单，需重新审查后才能实施。登录 URL 仅未来计划，不读取/打开真实认证链接。

测试仅在合成 HTTP RoundTripper、私有假子进程、真实隐藏 WPF 窗口与合成状态；不得在未获用户单独知情同意的真实VPN中执行请求。尚未验证官方真实会话、用户授权、DPI和实际网络行为。当前 ZIP只本地候选，视觉整合与统一Logo后续独立执行。

点击冻结已显示的 Running scope/epoch，准备还校验同一实际呈现的 IPC status revision 与 Self/Tailnet；显式空 ControlURL 按官方默认归一化，缺字段、null、未知或非官方拒绝。服务确认后若失去 Watch，保留失效提示并标结果未知。
