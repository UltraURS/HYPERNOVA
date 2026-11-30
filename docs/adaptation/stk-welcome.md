# USIM 卡应用欢迎弹窗拦截

更新：0.2.33-dev，2026-11-26。基于用户提供的 `apks/USIM卡应用_15.apk`（`com.android.stk` 15 / 35），沿用固定 SHA-256 和完整构建匹配。功能始于 0.2.31-dev，本版修正拦截点。

## 原生路径

`StkAppService.launchTextDialog(int slotId, boolean isRestore)` 在确认当前命令可显示后构造 `StkDialogActivity` 的 Intent，把它和 `TextMessage` 一起交给 `MiStkStub.get().launchTextDialog(intent, slotId, textMessage)`：

```java
if (MiStkStub.get().launchTextDialog(intent, i, textMessage)) {
    return;          // 已处理，不启动对话框
}
startActivity(intent);
```

`MiStkStubImpl.launchTextDialog` 内部调用 private 的 `filterDisplayText(String)`，命中时执行 `sendResponse(13, slotId, false)` 并返回 true，即“替用户回应 SIM、不弹窗”。宿主自带的正则只覆盖五种固定句式（`感谢您选择中国移动通信`、`欢迎您使用中国联通业务`、`欢迎使用小米移动`、`远特通信欢迎您`、`轻松由我神州行`），其他运营商的欢迎语仍会弹窗。

## 0.2.31 的做法与失效原因

当时 hook 的是 private 的 `filterDisplayText`，并在安装时 `deoptimizeMethod` 其调用者，希望在原方法返回 false 后改写为 true。

真机日志显示这条路不成立：`stk-welcome INSTALLED` 在开机后 12:57:32 记录，而 `StkDialogActivity` 于 12:58:52 仍被启动，全程没有 `FILTER_MATCH`。私有小方法容易被 ART 内联，deoptimize 调用者并不能保证被内联的代码重新走 invoke，hook 实际未被调用。

## 0.2.33 的拦截点

改为 hook public 的 `launchTextDialog`（方法体大、不会被内联、是所有 DisplayText 弹窗的唯一出口），在 `before` 阶段：

1. 读取 `TextMessage.text`，按句式判断是否为运营商欢迎语；
2. 命中时复刻原生抑制路径——取 `MiStkStubImpl.mStkAppService`，构造 `{"response id":13,"confirm":false}` 调用 `StkAppService.sendResponse(Bundle, int)`；
3. `setResult(true)`，宿主据此直接 return，不启动对话框。

回执必须与原生一致：只跳过弹窗而不回应 SIM 会让命令悬挂，直到 CAT 层超时。任一反射步骤失败则不改变结果，退回宿主原行为，不吞掉业务文本。

## 句式

`^(?:尊敬的…（用户|客户）…（您好）…)?(感谢您(使用|选择|订购)|欢迎您?使用)(中国移动|中国联通|中国电信|中国广电|小米移动|远特通信)`，或反向的 `(运营商)(欢迎您|感谢您)`。

- 只锚定开头，中间允许「尊敬的」与「用户/客户」之间出现不超过 12 字的修饰（如「尊敬的中国移动客户」），也允许半角与全角冒号、逗号、句号、感叹号、顿号；
- 同时命中 `验证码|密码|余额|欠费|停机|充值|扣费|扣款|收费|资费|订购|退订|授权|确认|办理成功` 任一关键词时不拦截，避免把「尊敬的用户，您的余额不足，请充值」这类真实业务提示当成问候语；
- 「此前收到的消息：欢迎使用中国移动」这类转发内容不匹配，因为开头既不是称呼也不是问候语。

句式依据运营商实际弹窗文案整理（例如移动的「尊敬的用户:感谢您使用中国移动通信」、联通的「尊敬的用户，欢迎您使用中国联通业务!」），不是按某个运营商硬编码。

## 诊断

未命中但文本含「欢迎」「感谢」「尊敬」时记一条 `stk-welcome MISS <前 48 字>`，最多 5 条。这样即使遇到新句式，日志里也能直接看到运营商原文，用来补规则，不必反复猜测。

## 本地验证与设备验收

`tools/verify-targets.py` 的 `stk` 组改为 `launchTextDialog(...)`、`mStkAppService` 字段与 `StkAppService.sendResponse(Bundle, int)` 三条声明，全量 365 条通过；新增 4 条句式用例（含无运营商称呼、反向语序）后单元测试全部通过，构建与 Lint 通过。

设备应验证：重启或重新插卡后不再出现运营商欢迎弹窗；同一张卡发送的业务提示（余额、密码、菜单）照常弹出；`StkDialogActivity` 不再被欢迎语启动。若仍有弹窗，`stk-welcome MISS` 会打印实际文案，据此补句式。
