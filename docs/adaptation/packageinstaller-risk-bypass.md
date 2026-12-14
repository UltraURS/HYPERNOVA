# 应用包管理组件的风险检测与授权拦截

更新：0.3.6-dev，2026-12-14。基于用户提供的 `apks/应用包管理组件_5.3.7.0.0-20250916..apk`（`com.miui.packageinstaller` `5.3.7.0.0-20250916` / `53700`），沿用固定 SHA-256 与整包构建匹配。当前仅有静态分析、单元测试与打包检查，尚未在真机上验证。

## 原生行为

安装本地第三方 APK 时，单进程 `com.miui.packageinstaller` 经 `o2.h` 发起解析、云端参数查询（`com.miui.packageInstaller.e$a.a`）以及本地安全/病毒扫描。在断网或网络不佳（`CloudParams` 为空）、或包信息未命中白名单策略时，`k2.b.g(CloudParams, Virus)` 会返回非白名单策略，`x2.p`（`FullSafeAppDetailFragment`）随之把底部主按钮切换到风险拦截路径：弹出“风险提示：当前网络环境不佳，无法进行联网检测……请前往右上角‘⋮ > 单次安装授权’”等提示框，并要求经过“⋮ > 单次安装授权”及生物识别/密码确认才能继续安装。

同时，在风险或纯安全详情布局 `x2.p.C(List, List)` 构建阶段，原生界面可能隐藏或延后显示应用权限条目，并受扫描任务 `o2.h.S()` 状态影响阻塞“继续安装”按钮。

## 拦截实现

开关 `Feature.PACKAGEINSTALLER_SKIP_RISK_CHECK`（默认关闭）仅对 `com.miui.packageinstaller` 主进程生效。由于安装器冷启动即开始准备解析任务，`ModuleEntry` 会在通过 `DeviceProfile` 校验后同步安装 `PackageInstallerHook`：

1. **跳过有效安装源校验与限制**：Hook `C2.h.c(Context, Uri)` 恒返回 `true`，`C2.h.b(String)` 在包名非空时返回 `true`。
2. **启用快速安装任务路径**：Hook `o2.h.<init>(String, g, Uri)`，在构造完成后调用 `g0(1)`；Hook `o2.h.j0()` 恒返回 `true`；Hook `o2.h.S()` 恒返回 `false`，避免安全扫描等待拖慢或阻塞“继续安装”按钮。
3. **收敛云端规则与广告标志**：Hook `com.miui.packageInstaller.e$a.a(String)`，当返回 `CloudParams` 非空时强制将 `useSystemAppRules` 设为 `TRUE`，并将 `showAdsBefore` 与 `showAdsAfter` 设为 `FALSE`。
4. **固定详情页安全策略为白名单**：安装阶段通过 `PackageInstallerHook.resolveWhitelistStrategy(k2.b$a)` 按枚举运行时 `.name()` 动态定位 `"WHITELIST"`（对应混淆字段 `a`），Hook `k2.b.g(CloudParams, Virus)` 直接返回该策略，绕过断网/未知来源风险弹窗与单次安装授权认证。
5. **保留应用信息与权限展示**：Hook `x2.p.C(List, List)` 前置检查列表内容，调用父类 `u0()` / `ApkInfo.getPackageInfo()` 与 `t0()`，在列表尚未包含 `com.miui.packageInstaller.ui.listcomponets.AppPermissionsInfoViewObject` 时补插该权限条目（第 2 项或首项），保证版本信息与“应用权限”入口可正常查看。

安装前通过 `DeviceProfile` 校验 `com.miui.packageinstaller` 的 `versionCode`（`53700`）与完整 SHA-256；目标声明若未解析完整（含找不到 `WHITELIST` 枚举常量）则提前中止安装，不留下半套 Hook。

## 边界

不屏蔽应用包管理组件的“应用详情（版本号/包体大小）”与“应用权限”查看功能，也不修改安装完成后的安装结果页与系统应用商店本身的权限。本适配仅针对单进程 `com.miui.packageinstaller` 的 `53700` 构建，未知版本回退系统原行为。

## 本地验证与设备验收

- `docs/adaptation/redmi-note-12t-pro-os3.0.3.0-evidence.json` 与 `tools/verify-targets.py` 已登记 `packageinstaller` 的 17 条目标成员声明，全量声明通过核对。
- `app/src/test/java/io/github/hypernova/feature/packageinstaller/PackageInstallerHookTest.java` 覆盖 `resolveWhitelistStrategy` 对混淆枚举名 `"WHITELIST"`、缺失情况及空/非枚举输入的处理，`FeatureSubmenuTest` 覆盖单作用域归属断言。

设备应验证：勾选 `com.miui.packageinstaller` 作用域并开启开关、重启或重启包管理组件进程后，断网及联网状态下安装第三方 APK：界面仍保留应用图标、版本信息与“应用权限”列表，直接点击底部“继续安装”即可直接进入安装进度页，不再弹出风险提示弹窗或要求点击“⋮ > 单次安装授权”；关闭开关后恢复原生风险拦截行为。
