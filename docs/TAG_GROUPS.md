# Android 设备标签分组

界面在设备页增加「全部设备 / 按标签分组」，默认继续展示熟悉的设备列表。使用既有收藏而不是新造第二份关注名单。收藏、实际标签组均可收合，设备行、测速、复制、详情入口继续使用原来的控件。折叠与展示模式保存在应用私有存储，按本地 profile ID、控制服务器、自身稳定 ID、用户与 tailnet 做作用域隔离，片段名称存哈希，不保存具体设备、标签、IP 地址。切换账号不沿用别的账号的折叠状态。

标签来自只读 LocalAPI status 的 IpnState.PeerStatus.Tags。需要当前 profile 与当前本机节点身份核验，并逐个匹配稳定节点 ID 和公钥。查询失败、缺少匹配节点或无效标签进入「标签状态未知」；匹配的有效状态项未返回标签才进入「未返回标签」。不能凭主机名、设备系统或用户字段猜标签。带多个真正标签的未收藏设备会出现在对应的每个组；设备总数应使用 visibleCount，不能累加分组数量。收藏和本机不在下方标签组重复列出。组模式仅在用户打开设备页、应用前台时读取，最多每 15 秒一个轮次，不增加后台服务。隐私模式只保留普通已授权设备行，禁止读取或展示真实标签、收藏组合及标签搜索。

## 主研接线（不修改原页面的独立模块）

1. 在 PhoneDashboard 内的原 tab 状态之后创建记忆状态：

       val profile by vm.loggedInUser.collectAsState()
       val groupUi = rememberTagGroupUi(profile, nm, groups, query, masked, active = tab == 1, tagSnapshots = tagSnapshots)

   nm 和 groups 分别是原有 netmap 及 MainViewModel.peers；后者已经过上游 PeerCategorizer。模块重新与最新 netmap 的 ID 和公钥求交集。务必保留这一输入，不要改成使用 raw status peers。

2. 设备页现有 MeshDevicePageTop 之后，用 item(...) { TagGroupControls(groupUi) }。原 device row 内容抽成可组合的 row(node)。仅 tab==1 时调用 tagGroupedRows(groupUi) { node, anchor -> row(node, anchor) }，概览和其他页保持原逻辑。已有无结果提示由 tagGroupedRows 提供，勿重复添加。设备总数用原本未去重的统计来源或 groupUi.directory.visibleCount（后者仅是当前查询可见的不同设备）。搜索结果展开，但不会修改持久化折叠选择。

3. 收藏动作可使用 FavoritePeerAction(groupUi, node, local) 放入设备更多操作/详情合适位置；不要挤进每个设备的测速按钮之间。也可由现有 dropdown 直接读取 groupUi.favoriteIds 并调用 groupUi.toggleFavorite(node)，只有 groupUi.canFavorite & 非隐私模式 & 非本机时启用。不要把没有绑定账号的旧 favorites 流作为分组数据。旧上游调用保持兼容；新调用使用 FavoritesManager.ownedFavorites，经真实 status 本机身份确认后才展示收藏，并用带 FavoriteBinding 的 toggleDevice，切换 profile / netmap 后旧 token 会失效。设备页收藏统一走此作用域入口，勿并行使用旧未绑定接口。LocalAPI pins 请求由原管理器保存；提交前再确认 profile 与真实 status 本机身份，绝不做平行写入。任何已提交的 LocalAPI 操作本身仍由上游 API 的原子性保证，UI 不修改其协议。

4. 资源在八语独立 mesh_groups.xml；无需改 dashboard.xml 或替换现有词条。上游重建复制清单新增 TagGroupsTest.kt 与默认语言 mesh_groups.xml，FavoritesManager/测试的差分追加到 zh/interface.patch，合并其他任务后仍需统一检查重建结果。

## 验收

测试 TagGroupsTest 包括多标签、隐藏设备、重复 id 去重、有效空标签/未知状态区别、跨 profile/control server/self/key、隐私、查询、折叠限额；FavoritesManagerTest 追加重叠 stable ID、异步旧加载、排队过期写入、后端本机身份变化的回归。独立任务不跑重型 Gradle、不生成或发布 APK。主研接线后请用真实账号切换测试：两个 tailnet 均有同名设备、不同收藏，切换组、退回、进后台与恢复、200% 字号、无标签账号和失败查询，验证没有旧标签或收藏闪现、折叠持久化、每条设备行的测速/复制/详情仍可正常操作。宿主截图不能代替真实设备与系统行为验收。


## 1.4.1 集成说明

生产 PhoneDashboard 只在打开设备页且未隐藏、无任何已配置 MDM 时，令既有 1.5 秒前台 status 读取额外投影 Tags/ID/公钥/用户 ID/BackendState；不再增加第二个 status 轮询。每轮标签刷新先校验当前 profile，等待该次 profile 校验之后开始的下一份正常采样，再复核 profile。状态不匹配、缺失、超时或策略变化即退化为未核实，不补造标签。正常流量采样即使标签解析失败也继续工作。多标签重复行有各自稳定菜单锚点，同一时刻只展开被长按的那一行。320dp/200% 等窄宽度使用可换行分组操作，避免横向裁掉另一个选项。

收藏的可验证写入再次经过 MDM 只读政策加载世代：排队入口、350ms 后、实时 profile/当前节点核实后以及 Client 的 IO 发送前都必须同一有效未配置政策。政策加载中即拒绝；加载后即使重新放开，也无需旧点击自动执行。含有未确认 scoped 修改的请求不与旧无绑定编辑混合；对未变更的上游旧入口不施加新的策略决定。这不是 LocalAPI 原子事务，不能声称可消除外部同时修改或发送途中策略变化。
