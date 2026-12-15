# 侧边栏拓展与横屏底角斜划适配记录（0.3.8-dev）

> 状态：静态 DEX 声明核验与纯 Java 状态机/触发单元测试通过；真机运行时表现、蓝牙/手势/工具箱协同与输入法焦点体验**待真机验收**。

## 一、横屏底角斜划（`com.miui.home`）

1. **配置与子菜单拆分**：
   - 原 `Feature.CORNER_WHEEL`（`corner_freeform_wheel`）更名为**「竖屏底角斜划」**，保留既有配置键与收藏排序；
   - 新增默认关闭开关 `Feature.CORNER_WHEEL_LANDSCAPE`（`corner_freeform_wheel_landscape`），标题**「横屏底角斜划」**；
   - 两个开关均位于 `设置 → 侧边栏与小窗 → 底角斜划`，共用「管理收藏应用」与「轮盘转速（0.1x～2.0x）」。

2. **窄边缘触发区（方案 A）**：
   - 横屏时为降低对游戏虚拟摇杆及视频播放器角落控件的误触，仅响应左下/右下角外沿窄 L 形边框：`18dp` 厚度 × `52dp` 角向延伸（底部触控带在存在导航条时不超过 `24dp`）。
   - 横屏应用内全屏场景中，系统桌面 `NavStubView` 通过 `NavStubTraggeRange` 缩窄水平触摸区，而侧边 `GestureStubView.updateTouchRegion(...)` 在底部约 20% 以上截断。
   - 在 `landscapeEnabled == true` 且设备处于横屏、未锁屏、宿主未主动置空触摸区时，`CornerWheelHook` 通过 `InternalInsetsInfoCompat.info.touchableRegion` 对 `NavStubView$4.onComputeInternalInsets(...)` 与 `GestureStubView.updateTouchRegion(...)` 仅并入方案 A 窄角 L 边；`SuperDraglayer`（桌面）同步使用相同 L 边判定。

3. **短边等比几何（`CornerWheelModel`）**：
   - 轮盘外半径改为基于 `Math.min(screenWidth, screenHeight)` 计算，并额外限制不超过 `screenHeight * 0.80f`，在横屏（例如 `2460 × 1080`）保持与竖屏一致的物理尺度并避免顶出屏幕上沿；
   - 边底灰色滑动提示条规则保持不变：右侧呼出时底部逆时针、右侧边顺时针；左侧呼出时相反。

## 二、原生侧边栏拓展（`com.miui.securitycenter:ui`）

1. **开关定位**：
   - 新增独立默认关闭开关 `Feature.SIDEBAR_EXPAND`（`sidebar_expand`），标题**「侧边栏拓展」**，所属作用域 `com.miui.securitycenter`，位于「侧边栏与小窗」下并自动显示黄色作用域提示。

2. **结构与防遮挡约束**：
   - 挂钩 `TurboLayout.v()`、管理类 `A4.n` 的窗口创建/移除方法（`O` / `i1` / `k1`）以及动画同步工具 `com.miui.dock.sidebar.a.l(...)`；
   - 将原生应用列表 `newbox.e` 包裹进纵向 `LinearLayout`（`sidebarColumn`），以 `weight = 1` 严格限制在底部分隔线及自定义矢量切换按钮之上，确保滚动至最后一个常用应用时不会被底部按钮遮挡；
   - `SidebarAnimUtils`（`com.miui.dock.sidebar.a.l`）会按 `TurboLayout.getWidth()` 计算横向位移动画。隐藏工具箱 `this.s` 与间隔 `Space` 时保持 `View.INVISIBLE` 而非 `View.GONE`，既不截获窗口外点击，也保证展开/收回缩放与圆角跟随动画位置准确；
   - 自定义矢量画布按钮 `SidebarExpandButtonView` 分别为**「全部应用」**（2×2 圆角方块）、**「工具箱」**（手提工具箱轮廓）和**「收起」**（右侧 `>` / 左侧 `<`）。

3. **状态循环与展开面板**：
   - **无工具箱**：`PURE_SIDEBAR`（按钮：全部应用）↔ `ALL_APPS`（按钮：收起）；
   - **有视频/游戏/通话工具箱**：呼出默认 `TOOLBOX`（按钮：全部应用）→ 点击切换为隐藏工具箱并展开 `ALL_APPS`（按钮：收起）→ 再点击收起回到 `PURE_SIDEBAR` 纯侧边栏（按钮：工具箱）→ 再点击恢复 `TOOLBOX`；
   - 展开面板位于侧边栏旁独立子层（0.3.8-dev 对齐宿主日/夜/视频工具箱着色：普通日间/夜间复用 `TurboLayout.p` 模糊半径 `100`、`Point` 混色及 `z0.b` 阴影并配合深浅文字自适应；视频工具箱模式复用 `#FA1A1D2D` 实色），宽高同步视频工具箱（`vtb_pannel_width` = `226dp`）与原生侧栏高度，内部图标尺寸匹配 `dock_item_edge`（`40dp`），并通过窗口打开预加载与 `OnPreDrawListener` 确保展开过渡流畅；同步在 `newbox.e` 重排后恢复刷新以修复横屏侧栏图标偶现空白。顶部设「搜索应用」输入胶囊（聚焦时临时清除窗口 `FLAG_NOT_FOCUSABLE` 以支持输入法，失焦/关闭恢复）与「编辑」按钮（跳转 `DockAppEditActivity`）；主体含可点击标签折叠的**「推荐应用」**（最近打开且未固定在侧栏的前 6 项，来自近期任务与使用统计）与**「快捷功能」**（`L2.f` / `Q2.c` 未固定快捷入口），以及按本地中文排序的剩余三列**「全部小窗应用」**，点击通过 `com.miui.gamebooster.utils.D` / `Q2.c.n` 小窗启动并关闭侧边栏。
