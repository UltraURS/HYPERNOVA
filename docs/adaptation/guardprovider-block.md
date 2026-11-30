# 系统安全组件的录屏与上传拦截

更新：0.2.32-dev，2026-11-26。基于用户提供的 `apks/系统安全组件.apk`（`com.miui.guardprovider` 2.5.6-20251106.0 / 256），沿用固定 SHA-256 和完整构建匹配。当前只有静态分析、构建与打包检查，尚未在设备上验证。

## 原生行为

该组件是 HyperOS 的 AI 反诈（AIalert）实现，签名与小包裹名均为小米官方。视频反诈由手机管家通过签名权限启动 `com.miui.guardprovider.aiguard.AiGuardService`（进程 `:ai`），命令 `COMMAND` 为 1 时检测电话语音，2 时检测视频通话。

视频场景的循环位于 `AiGuardService$p.A`：创建 `l1.a`，调用其 `c()` 开始录制，等待约 3 秒，再调用 `d()` 取回临时文件，交给 `AiGuardService.C` 上传，然后继续下一轮。

`l1.a.c()` 内的 `l1.d.a(Context)` 通过 `MethodHandles.privateLookupIn` 读取 `MediaProjectionManager.mService`，直接调用隐藏方法 `createProjection(uid, packageName, 0, false, 0)` 并按构造器新建 `MediaProjection`，因此不会出现系统的屏幕录制授权对话框。随后以整屏宽高创建 `VirtualDisplay`（`AUTO_MIRROR`）并输出到 `MediaRecorder`：H.264 / MPEG_4 / 720×1280 / 24fps / 1 Mbps，文件落在 `cacheDir/clip_*`。

`AiGuardService.C(Path)` 读出整个文件，转成 `Base64` 写入 `{"streamName":"clip.mp4","fileBase64":…,"requestId":…}`，再交给 `m1.h.a(byte[], c.b, p, Continuation)`。后者先用机密计算会话（`com.miui.securitycenter.confidentialcomputing.c`）加密，经 Retrofit 发往 `https://detection-aigc.engine.miui.com` 的 `/aiVideo/pcc/detection`，解密响应后由调用方读取 `checkRes`。电话场景走的 `AiGuardService.B(String)` 只上传识别出的文字，端点 `/ai/audio/text/pcc/detection`，同样经过 `m1.h.a`。

## 拦截实现

两个开关都只在 `com.miui.guardprovider:ai` 进程安装，其他进程（含主进程的 `GuardProvider`）不注入。安装前先解析全部目标类与方法，任一失败则不安装任何 Hook，避免留下半套。

“阻止屏幕与语音采集”替换两处入口。视频侧替换 `l1.a.c()`：安装前抛出 `IllegalStateException`，原方法不执行；`AiGuardService$p.A` 的 `catch (Exception)` 分支记录 “Detection loop quit unexpectedly”，随后释放 `MediaRecorder` 并结束本轮检测，因此不会留下每 3 秒空转的循环。电话侧替换 `AiGuardService.L(int)` 并直接返回：麦克风、语音识别与通话上下文都不再创建。销毁路径对 `asr` 字段有判空保护，字段为 null 不会抛异常。

“阻止检测上传”替换 `m1.h.a(byte[], c.b, p, Continuation)`：直接返回 `{"checkRes":false}`，不建立会话、不发出请求。视频分支据此判定未命中，随即删除 `clip_*` 临时文件；电话分支同样不再上传识别文字。返回新对象而非共享实例，避免并发调用互相影响。

两个开关独立：只开上传拦截时仍会发生本地录制与语音识别，但内容不会离开设备，临时文件在判定后被删除；只开采集拦截时视频与电话检测都被中止，上传层不再被调用。两者同时开启即等于关闭该组件的 AI 反诈检测。

安装前按 `DeviceProfile` 校验目标 APK 的 versionCode 与完整 SHA-256，未知版本不注入并保留系统原行为。Hook 在 `Application.attach` 后同步安装，早于服务收到 `onStartCommand`。

## 边界

不修改 `AiGuardService` 的通知与前台服务类型，不阻止手机管家拉起服务，也不改动应用内隐私协议、开关状态或云端配置。录制被拦截时服务会记录一条宿主日志并自行结束，不向手机管家回报“已保护”。

不覆盖语音识别 SDK（`com.xiaomi.ai.vision.sdk`）自身的音频上行；该 SDK 由 CTA 授权流程控制，属于另一条链路。

## 本地验证与设备验收

`tools/verify-targets.py` 新增 `Ll1/a;->c()V`、`Lcom/miui/guardprovider/aiguard/AiGuardService;->L(I)V` 与 `Lm1/h;->a([BLcom/miui/securitycenter/confidentialcomputing/c$b;Lt2/p;Lj2/e;)Ljava/lang/Object;` 三条声明，连同新样本的 SHA-256 一并登记，全量 364 条通过。构建、119 项单元测试、Lint 与打包检查通过。

设备应验证：开启两个开关并重启后，微信/QQ 视频通话期间不再出现录屏（可观察 `clip_*` 不再生成、`https://detection-aigc.engine.miui.com` 无请求），语音通话期间不再占用麦克风、通知栏不再出现“正在检测”以外的持续采集；关闭采集拦截、仅开上传拦截时本地仍生成片段但请求不发出；关闭开关并重启后恢复原生行为；确认手机管家的反诈入口与系统通知不受影响。
