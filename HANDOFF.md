# HYPERNOVA 开发交接

交接基线：源码版本 **0.4.0**，整理日期 **2026-12-16**（持续同步）。本文供后续开发模型快速理解项目、适配边界和验证要求；实现细节以当前源码和链接的专题文档为准。

## 先读这些文件

1. [README.md](README.md)：当前功能范围、用户可见行为、升级说明及未完成真机验证项。
2. [BUILDING.md](BUILDING.md)：JDK、Gradle、SDK、构建脚本与 APK 输出路径。
3. [docs/architecture.md](docs/architecture.md)：进程路由、配置模型、Hook 生命周期和安全边界。
4. [docs/adaptation/redmi-note-12t-pro-os3.0.3.0.md](docs/adaptation/redmi-note-12t-pro-os3.0.3.0.md)：首台目标设备和原始样本证据。
5. [docs/手机系统与LSPosed信息.md](docs/手机系统与LSPosed信息.md)：设备、Root、LSPosed 和采集时间点的详细记录。此文件被 `.gitignore` 排除，不要发布到公开仓库。

## 项目目标与当前边界

HYPERNOVA 是面向 HyperOS 的 LSPosed 模块，Java 实现，包名 `io.github.hypernova`，采用 GPL-3.0-only。部分代码移植或参考 Connect Colours，改动时须保留 `NOTICE` 中的来源与许可证信息。

首个适配目标严格限定为 Redmi Note 12T Pro / HyperOS 3.0.3.0.VLHCNXM / Android 15。当前 ROM 是用户确认的第三方系统包，发布来源未知。不要仅凭机型、ROM 名称、SDK 或相同 `versionName` 放宽支持范围。

用户确认的当前需求边界：

- 系统更新功能目前只隐藏已定位的 Settings 条目并显示 OTA 客户端状态；ROM 没有更新器，不能声称网络、通知或安装请求已被阻断。用户此前确认 OTA 若继续实现，只覆盖 OTA 客户端自己的检查、下载和安装请求，不做设备级防火墙。
- 恢复出厂设置只隐藏普通入口、推荐入口和已定位的搜索结果；不拦截实际重置，也不防止 Recovery、Fastboot 或刷机。
- 功能开关默认关闭；Hook 仅对登记的包、进程、APK 版本和哈希启用。验证不匹配时应跳过并保留系统原行为。
- 不把静态 DEX 匹配、编译或单元测试写成真机通过。当前开发端没有连接用户手机验证。
- 用户偏好简体中文沟通、先明确假设、最小且可审查的改动；不要擅自扩展需求、修改其他模块配置或发布内容。
- README 要保留此模块属于 Vibe Coding 项目以及不可逆后果免责声明。

## 用户设备与运行环境

| 项目 | 当前已知信息 |
| --- | --- |
| 机型 / 认证型号 | Redmi Note 12T Pro / `23054RA19C`，设备代号 `pearl` |
| 系统 | HyperOS `3.0.3.0.VLHCNXM`，Android 15 / API 35 |
| Build fingerprint | `Redmi/pearl/pearl:15/AP3A.240905.015.A2/OS3.0.3.0.VLHCNXM:user/release-keys` |
| ROM 来源 | 用户确认第三方 ROM，名称和发布来源未知 |
| 用户/蜂窝网络 | 主用户 `user_id=0`，实际单卡；系统 DSDS。流量功能按全部移动 SIM 汇总 |
| Root | SukiSU LKM；管理器 `v4.3.0 (41100-6)`；Zygisk Next `1.5.3 (880-22a1bf5-release)` |
| LSPosed | `2.2.1 (7912)`，API `102`，API 调用保护开启；分支与下载来源未知 |
| OTA | 用户确认 ROM 未安装系统更新器；尚无运行时包管理器证据 |
| 共存模块 | HyperCeiler 已启用并用于修改控制中心；版本、来源和所有有效作用域未知 |
| 蓝牙设备 | 小米手表 S3；区分系统蓝牙连接状态与配套应用的数据同步状态 |

2026-11-18 的 LSPosed 导出曾记录 7 个 HYPERNOVA 作用域：日历、设置、系统界面、系统桌面、手机管家、超级小爱和天气。它是历史快照，不包含后来新增功能的当前作用域；需要时请重新采集，不能把这份记录当作当前状态。

详细规格、安全补丁、采集日期和截图索引见上方设备信息文档。该文档记录的是采集时状态，不保证今天仍相同。

## 代码结构与运行流程

主要代码在 `app/src/main/java/io/github/hypernova/`：

| 目录 / 入口 | 职责 |
| --- | --- |
| `config/Feature.java` | 功能键、名称、描述和关联包名；新增开关应默认关闭 |
| `config/ScopeTargets.java` | 已开启功能需要的 LSPosed 作用域映射与同步请求 |
| `hook/ModernModuleEntry.java` | libxposed 入口，通过远程偏好取得配置 |
| `hook/ModuleEntry.java` | 统一包名/进程路由；验证配置、目标固件和 APK 后分发各功能 |
| `hook/HookLog.java` | LSPosed 日志辅助；错误应按功能记录，避免一个 Hook 失败阻止其他功能 |
| `compat/DeviceProfile.java` | 唯一支持的 fingerprint、目标包版本、拆分包拒绝条件和 APK SHA-256 校验 |
| `ui/MainActivity.java`、`ui/MiuixSwitch.java`、`ui/MiuixSlider.java`、`ui/ThemePage.java`、`ui/CornerFavoritesActivity.java` | 原生 View 模块界面（未引入第三方 UI 库）、仿 Miuix 胶囊开关/滑条、主页与关于页共用的持续动态背景、包名/子菜单分类、搜索与底角斜划收藏应用长按拖动排序 |
| `feature/*/` | 每个功能独立目录；纯逻辑状态机尽可能不依赖 Android/Xposed |
| `app/src/hostApi/` 与 `app/src/hostBridge/` | 通知置顶所需宿主签名 stub 和 bridge 源码；stub 不能被打进主 APK DEX |
| `app/src/modern/resources/META-INF/xposed/` | 现代入口、模块属性与默认作用域声明；常规构建才会打入 |
| `app/src/test/` | 纯策略和状态机的 JVM 单元测试 |
| `docs/adaptation/` | 按设备和功能记录证据、Hook 契约、风险与验证状态 |
| `tools/` | APK/DEX 样本核验、人格 Hook 回归等辅助脚本 |

当前主导航页保留原生 View 缓存与跟手滑动切页，`ThemePage` 通过 `postDelayed` 定时循环持续驱动首页与关于页的蓝青轨道及星光动态背景（切页动画结束后自动恢复刷新，离屏自动停止），并在保留原生轻量包体（< 1 MB）的前提下，通过自定义 `MiuixSwitch` 与 `MiuixSlider` 还原 Miuix 风格的胶囊开关与滑条控件。

模块加载顺序大致为：确认包和进程 → `Application.attach` 后读取配置快照 → 校验 API 35 与完整 fingerprint → 校验相关宿主 APK 的版本、单 APK 结构和 SHA-256 → 安装 Hook。若任何必需证据不匹配，跳过该功能。不要移除 `DeviceProfile` 门禁来“让它先跑起来”。

现代版本依赖 libxposed API/Service `101.x`；传统 Xposed API `82` 仅用于兼容入口和旧配置过渡。`0.2.30` 起正常开发包使用 LSPosed 远程偏好，`-LegacyConfigMigration` 包用于读取并备份旧版传统共享偏好。用户从 `0.2.29-dev` 或更早版本升级时，依 README 指引先安装 migration 包；已完成过渡的用户无需重复迁移。

## 功能与目标进程速查

完整开关名称和描述以 `Feature.java` 为准。以下是作用域速查，不代表真机已验收：

| 目标包 / 进程 | 主要功能 |
| --- | --- |
| `com.android.systemui` | 今日移动流量磁贴、通知锁定/置顶、一键清理、小窗关闭按钮、蓝牙重连与提示、截屏磁贴菜单 |
| `com.android.settings` | 隐藏已定位的 OTA/恢复出厂入口，蓝牙详情页重连设置 |
| `com.miui.home` 主进程 | 基于系统返回手势的左右侧边栏呼出、竖屏/横屏底角斜划四分之一圆环小窗启动器（横屏为窄边缘触发与短边等比缩放） |
| `com.miui.securitycenter` 主进程 / `:remote` | 省电模式设置注入 / 自动省电后台规则 / 控制充电（通过 `IMiCharge` 与 `UsbManager` 按阈值断充与物理拔线恢复） |
| `com.miui.securitycenter:ui` | 选择左右原生侧边栏面板、隐藏原生触发条、侧边栏外滑收回、侧边栏底部拓展按钮与三列全部小窗应用/快捷功能展开面板 |
| `com.android.calendar` / `com.miui.weather2` | 分别拦截日历 / 天气广告请求和可识别的广告卡片 |
| `com.mi.health` | 跳过特定的强制 App 更新弹窗，保留手动检查更新 |
| `com.android.stk` | USIM 欢迎弹窗；入口要求运行进程为 `com.android.phone` |
| `com.miui.voiceassist` | 超级小爱自定义模型、多个本地人格和提示词注入 |
| `com.miui.screenshot` / `:photo_editor` | 区域截屏和长截屏的系统编辑流 |
| `com.mobiletools.systemhelper`、`com.miui.dmregservice`、`com.miui.analytics` | 仅关闭文档明确列出的统计采集/补传行为 |
| `com.miui.guardprovider:ai` | 系统 AI 反诈的静默采集和检测上传开关 |
| `com.miui.packageinstaller` | 跳过第三方 APK 安装风险检测与单次安装授权限制，保留应用信息与权限详情 |

同一功能跨包时，`Feature.packages` 是 UI 分类和作用域同步的单一来源；需要多个包的功能应在每个相关分类显示同一个配置键。作用域同步只发起 LSPosed 授权请求，不静默替用户添加作用域。

## 版本与构建

当前源码 `app/build.gradle` 标注：常规包 **0.4.0 / versionCode 50**，迁移包 **0.4.0-migration / versionCode 41**。AGP `8.7.3`、Gradle `8.9`、JDK `21`、Java target `17`、compileSdk `36`、Build Tools `35.0.0`。依赖与 Wrapper 分发校验和见 `app/build.gradle`、`gradle/wrapper/gradle-wrapper.properties`。

推荐使用 [BUILDING.md](BUILDING.md) 中的 `build.ps1`。它默认依次运行单元测试、Lint 和 assemble；若只需构建开发 APK，可直接运行 `:app:assembleDebug`。当前工作区的 Gradle 8.9 位于 `.local/gradle-dist/gradle-8.9`。新环境可用 Wrapper 下载，或通过 `-GradleHome` 指定本机 Gradle 8.9。SDK、Gradle 缓存和调试密钥位于被忽略的 `.local/`。

APK 默认输出：`app/build/outputs/apk/debug/app-debug.apk`。`dist/` 中的开发版和迁移包是忽略的本地制品，发布前必须从当前源码重新构建并核验版本、签名和 SHA-256，不能仅凭文件名认定新鲜。

> 当前协作要求：除非用户要求测试或验证，不主动增加/运行测试。用户要求构建时可只运行 assemble，并明确报告是否构建成功；需要完整质量门时再运行 `build.ps1`。

## Git 与文件安全注意

- 工作区根目录已是 Git 仓库。每轮改动核验后在根目录提交，提交前检查暂存范围。发布前核对 [UltraURS/HYPERNOVA](https://github.com/UltraURS/HYPERNOVA) 远端分支，勿在旧的临时发布克隆中开发。
- `.gitignore` 排除了 `apks/`、`.local/`、`dist/`、`build/` 和 `docs/手机系统与LSPosed信息.md`。这些包含厂商二进制、调试资料、密钥/缓存或本机信息，不能通过 `git add -f` 上传。
- `docs/adaptation/*-evidence.json` 与专题文档存哈希、版本和反编译结论；通常只提交必要的文本证据，不提交用户给的原始 APK、LSPosed 导出包或个人配置备份。
- README 中的 Vibe Coding 和不可逆后果免责声明、LICENSE、NOTICE 均属于公开发布内容，未经用户要求不要删改。

## 已知验证状态与接手建议

0.4.0 的底角轮盘和侧边栏共用 `RecentAppOrder`。轮盘按收藏顺序、当前用户的近期任务、近 7 天使用记录、剩余应用名称排序，不套用侧边栏的 6 项上限。底角手势开始时异步查询，选中应用或转动轮盘后本次顺序锁定。请在目标机核对系统桌面进程能读取的实际任务范围。

0.3.9 将手机管家的应用目录、图标解码分开执行，预建拓展面板并复用可见行。搜索结束时恢复原窗口的输入法参数。桌面端按手势窗口隔离会话，限制待判定事件缓存，取消时丢弃未下发事件，横屏时保留宿主主动清空的区域。宿主成员名和作用域未变。

用户已确认偶发故障也影响竖屏应用内的系统上滑回桌面和横屏的系统侧滑返回。暂无稳定复现步骤或现场窗口记录，不能将上述改动当成根因已证实。优先按[侧边栏真机验收步骤](docs/adaptation/sidebar-expand.md)回归并采集故障当时的输入窗口状态。

代码和历史构建/静态检查不能替代目标机验收。README（2026-11-26 更新）仍将控制中心截屏菜单、横屏通知一键清理、小米运动健康更新弹窗、浏览器跳转、隐私采集和 GuardProvider 开关列为待真机验证。侧边栏曾有右侧呼出失败、调用面板后点击穿透主屏的问题；现代码含右侧路由、交互隔离及后续时序修复，仍应回归左右呼出、应用点击、普通返回、隐藏原生触发条和滑动收回。

交接后建议顺序：

1. 在可访问的 Git clone 中核对 `0.2.33-dev` 上游状态与本地差异，先不要假设 `dist/` 是当前构建。
2. 阅读对应 `docs/adaptation/*.md`，只在拿到新的目标 APK/日志/设备结果后更新版本和证据。
3. 保持默认关闭和精确 APK 门禁；扩展目标 ROM 时新增设备档案/哈希，而非放宽现有设备判断。
4. 纯逻辑改动按用户要求验证；Hook 改动优先做静态成员核对，再在目标设备检查 LSPosed 加载和实际行为。
5. 记录每个行为是“已编译”“静态核验”“LSPosed 已加载”还是“真机通过”，避免把这些状态混为一谈。

