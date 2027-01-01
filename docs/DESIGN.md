# MeshShine 设计规范

MeshShine 是个人网络状态看板，附带少量直接控制，不是堆满运维功能的工作台。所有示意数据在截图测试中独立生成，真实客户端仅显示实际状态、连接与测量。

## 八项原则

1. **Monochrome Minimalism · 黑白极简主义**：以中性黑白灰作为界面主体；深色采用近荧光黄绿作为唯一常用强调，告警仅使用必要的状态色。浅色使用具备可读对比度的深橄榄色，不照搬高亮 lime 字色。
2. **Swiss Grid System · 瑞士网格排版**：24dp 内容边距、8dp 节奏、数字和单位基线对齐，避免页面之间重复标题、随意留白或密集控件。
3. **OLED True Black · OLED 纯黑视觉**：深色主背景 #000000，表面 #111111 / #151515 / #1E1E1E，非蓝底；浅色主背景为白。
4. **Dot Matrix Visualization · 点阵数据可视化**：按真实 elapsedRealtime 记录60秒 per-peer 有效采样。每页最多5个设备槽，在线设备按稳定 ID 排序（在线集合变化时根据当前ID重排，历史帧仍按原ID匹配）；每颗颗粒表示实际采样的收发增量，不代表网络包。亮粒代表有收发、灰粒代表实测零增量、缺样留空。每次采样后最多180ms短移动，不在空闲或减动效场景持续重绘。
5. **High Contrast Typography · 高对比字体排版**：在线设备数作为主要视觉焦点，小字正文/操作目标4.5:1，数字采用等宽数字特性，单位对齐；字号增大时自然换行、分组或滚动。
6. **Liquid Glass Navigation · 液态玻璃导航**：底栏仅一层光学材质，Android支持RenderEffect时从独立的真实滚动内容层采样，利用Backdrop的模糊、透镜等效果；选中项轻量填充非双层边框。独立的遮罩隐藏底栏周围裸露文字，滚动尾部预留可达空间。宿主预览和旧机使用独占布局空间的可读回退，不能作为真实GPU光学效果的证据。
7. **Motion Design System · 系统化动效**：标准Android系统开屏160ms图标动画（支持版本上），无强制等待；看板页切换150ms短淡入、子页180ms轻滑移、底栏170ms短过渡、手指拖动即时跟手、颗粒180ms时间位移。遵守系统禁用动画；拓扑只在存在有效非零流量样本时运行活动指示，非模拟包或吞吐。
8. **Borderless Dashboard · 弱边界看板**：用留白和细线组织设备、出口和日志，重点数据不塞入大片重复卡片；必要按钮用少量弱边界表面。设置页面保留官方参数、权限和组织管控逻辑。

## 视觉参考与自身资产

OKX 官方[偏好设置说明](https://www.okx.com/en-us/help/preferences-faq)与[公开账户模式说明第24页的深色界面截图](https://static.okx.com/cdn/assets/plugins/announcements/contentful/tofttmniq0qv/6sCVFvQzgr02ubiRnzA6c9/363552d6422983ba2163f4bad94dda95/Account_Mode_Comparison_-_Multi_currency_margin_vs_Portfolio_margin.pdf#page=24)提供了黑灰背景、高对比数字、少量强调色的视觉参考。MeshShine 使用自己的色值、原创几何M标识及排版；不使用OKX标志、素材或金融功能，也不宣称采用其内部设计参数。

[实际宿主渲染与验收边界](VISUAL_TESTING.md) · [原创图标资源](icon-system-splice.png)
