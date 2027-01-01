# 1.4.x 后续功能集成清单（本地、暂未接线）

此分支以已交付用户实机试用的 06fd528（1.4.0）为基线；不属于 P0 故障诊断候选。三个独立模块已合并到本地源码，未构建/发布、尚无新的 APK。用户当前的 DeepSeek App 网络问题优先；P0 仅数值/状态诊断和通知品牌防御，确认后才推进以下功能。

## 页面分工与接线

- 功能指南：SettingsView.kt 的 SettingsScreen() 关于条目之前添加非 TV 条件下 MeshFeatureGuideEntry() 与现有 List divider。无路由/权限变化；德语、窄屏、200% 字号、返回行为验证。
- Tag/收藏：PhoneDashboard 现有 key(journal, self...) 内，使用 vm.loggedInUser、nm、PeerCategorizer 已知 groups、query、masked、active=tab==1。TagGroupControls 紧跟 MeshDevicePageTop，tagGroupedRows 与原 device row composable 共享；看板原 3 节点保持。按 stableId + publicKey 与当前 netmap 交集，设备总数按去重 roster，不能累加跨多个 Tag 重复行。FavoritePeerAction 放统一节点详情/原有下拉，不新塞每行操作；保留原三种回调/测延迟/复制、空集显示及隐私。收藏使用 owner-stamped FavoritesManager 的绑定方法，绝不从旧无归属 pins 池展示/操作。当前模块只在已进入设备页、前台、未隐藏时每15s查 profile/status/profile，后续评估复用现有1.5s sample（需增加同一 status 的 self key/user + tag 数据并维持 profile 绑定，不牺牲验证、不要把缺数据解释成未标记）。
- 告警：宿主放 MainActivity 的 AppTheme 内、NavHost 上方（不是 MainView 内），同一个 Activity 级 MainViewModel；非 TV，ON_START/STOP 管理会话，复用 vm.netmap/peers/ipnState/loggedInUser/DetailPrivacy。当前 roster 先以 stableId + key 和 current netmap 交集，过滤不可见/本机，Online 保持 nullable，未授权或 MDM 默认关闭。DetailPrivacy 当前为 pulse/hide SharedPreferences，需一份持续观察函数，监听且及时卸载，不能在 route 切换后暴露真实名字。SettingsView 通过可选 DeviceAlertsUi/嵌入 content lambda 传到主设置的独立弹窗/入口，保留全部现有 callback/AndroidTV/Preview 参数默认值。若 MainView banner 需要，可同一 UI 状态传递，绝不另启第二个 controller。UserSwitcherView.kt 既有 switchProfile/logout 回调仅成功时调用 clearDeviceAlertScope(context)（主线程，勿新增 LocalAPI/改用户登录流程）；普通断开/后台不删除配置。系统通知默认关闭、用户主动开才请求权限，ID7140/tag/channel 均独立，不能误取消 VPN/升级/文件通知。失败或无样本是未知，前台局部观察非实时；不新增扫描/轮询/VPN服务。

## 资源与源码重建

已合并组模块、指南与告警基础及六语补丁。zh/rebuild.ps1 复制清单已取并集，包括 docs 提到的新增测试与基础 resources（其余地区资源由 locale overlay）。当前统一 zh/check.py：29 图标、FileProvider、8语言×558键/563文本通过。接线改动的上游文件（MainActivity、SettingsView、UserSwitcherView 等）必须在统一 zh/interface.patch 从固定官方 tag 重新生成，而非重复应用旧模块接口补丁；PhoneDashboard 和 dashboard 子包按现有 overlay。固定上游逐文件对比、实际Android编译/JUnit/Compose图、签名/4 ABI 必须等 P0 诊断后整合完成再统一跑。

## 验收边界

仅在内部本地分支工作，不更改当前候选、主仓库 latest、内核/Go/JNI/协议/路由/MDM/权限决策/签名/包名。用户实机反馈处理优先。若某项功能不能安全收到现有权限/状态证据，保持未知/不操作；真实图与数据均使用虚构节点。未执行任何设备网络探测或真机通知发送。未接线的模块不能宣传为已提供功能。
