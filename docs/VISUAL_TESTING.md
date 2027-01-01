# 视觉设计与验收

MeshShine 的定位是个人网络看板与少量直接控制，而不是堆满运维入口的工作台。所有设计使用真实连接、节点与采样状态，不虚构流量或网络质量。

## 设计约束

- 保留 Android 原生 Compose 布局、可达性与官方网络核心；展示组件接收状态与操作回调，不自行修改 VPN、权限、协议或路由。
- 优先让连接状态、实时流量、当前出口和常用节点一眼可读。OLED 深色主题以接近纯黑的背景和受控蓝绿强调色形成层次；亮色与深色共享语义颜色。
- 正常可操作的小文字以 4.5:1 对比度为目标。状态同时以名称、颜色和视觉标记传达，不能只依赖颜色。小屏幕及放大字体采用自然换行和可滚动布局。
- 动效服务于状态变化和手势：短促、可打断、跟手，建议 120–250ms 轻过渡或合理弹簧。启动动画不增加人为等待；无流量不做无限空转，尊重系统减少动态设置。真实 GPU 折射与帧率需实机验证。
- 液态玻璃沿用可核验的 AndroidLiquidGlass/Backdrop 库。真实背景采样、折射和光学边缘必须与布局与可读性配合，不能把半透明或叠加模糊冒充实机玻璃。较早系统与无硬件效果条件下使用可读的兼容材质。

## 主机端真实 Compose 截图

当前项目使用 Android 官方 Compose Preview Screenshot Testing 的独立插件（0.0.1-alpha16，现有 AGP 9.4.1；不为截图测试升级生产构建工具）。

截图 fixture 位于 android/src/screenshotTest。它调用与正式 APK 相同的 DashboardChrome、DashboardComponents 和 LiquidNav，不加载 AppViewModel、Go、LocalAPI，也不用真实 Tailnet、账号、设备名或 IP。任何生成参考图均为虚构数据。

在已有构建环境和官方原生绑定准备完毕后，从仓库根目录运行：

    .\android\gradlew.bat -p android updateDebugScreenshotTest "-PmeshVisualTests=true" --max-workers=3
    .\android\gradlew.bat -p android validateDebugScreenshotTest "-PmeshVisualTests=true" --max-workers=3

第一个命令生成参考图；人工审阅通过后方可更新参考图。第二个命令执行参考图比较，报告位于 android/build/reports/tests/validateDebugScreenshotTest。真实生产组件的普通发布构建不需要运行截图任务。官方 Layoutlib 相关依赖是主机渲染工具，不需要安装 Android 模拟器或系统镜像。

宿主 Layoutlib 可用于文字、布局、色彩和静态组件渲染，不表示手机 GPU 已执行实时折射、模糊或动画；预览中的材质采用与无硬件特效时相同的可读回退。实机帧率、触摸、横竖屏迁移、TalkBack、通知栏和 GPU 效果另行验证，不能由预览图替代。

## 逐阶段演进

第一阶段：建立真实视觉回归，修复品牌/账户排版、普通操作文字、列表密度与导航遮挡。

第二阶段：按个人看板定位重构首页信息层级、OLED 配色、设备与出口质量的简明呈现，不堆叠新运维功能。

第三阶段：统一启动、页面、卡片与手势动效，重新调校真实玻璃材质并比较实机效果、帧耗时和功耗。
