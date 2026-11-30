// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.stk;

import android.content.Intent;
import android.os.Bundle;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public final class StkWelcomeHook {
    private static final String CARRIER = "(?:中国移动|中国联通|中国电信|中国广电|小米移动|远特通信)";
    private static final String SEPARATORS = "[，、。！：,!:]";
    // The greeting may be prefixed by a salutation that does not name the carrier, so only the
    // start of the message is anchored. Forwarded history such as "此前收到的消息：…" stays out.
    private static final Pattern WELCOME = Pattern.compile(
        "^(?:尊敬的[^，。！？\\n]{0,12}(?:用户|客户)" + SEPARATORS + "*(?:您好" + SEPARATORS + "*)?)?"
        + "(?:感谢您(?:使用|选择|订购)|欢迎您?使用)" + CARRIER
        + "|^" + CARRIER + "(?:欢迎您|感谢您)");
    private static final Pattern ACTION = Pattern.compile("验证码|密码|余额|欠费|停机|充值|扣费|扣款|收费|资费|订购|退订|授权|确认|办理成功");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    // Same response the native suppression branch sends for a recognised greeting.
    private static final int RESPONSE_NO_ACTION = 13;
    private static final AtomicInteger MISSES = new AtomicInteger();

    private StkWelcomeHook() { }

    public static void install(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> stub = XposedHelpers.findClass("com.android.stk.MiStkStubImpl", loader);
        Class<?> message = XposedHelpers.findClass("com.android.internal.telephony.cat.TextMessage", loader);
        Method dialog = XposedHelpers.findMethodExact(stub, "launchTextDialog", Intent.class, int.class, message);
        // Keep the native caller on the hookable path even when ART has inlined its private filter.
        XposedBridge.class.getMethod("deoptimizeMethod", Member.class).invoke(null, dialog);

        // Every DisplayText dialog goes through this public method; a true result skips the activity.
        XposedHelpers.findAndHookMethod(stub, "launchTextDialog", Intent.class, int.class, message, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Object text = XposedHelpers.getObjectField(param.args[2], "text");
                if (!(text instanceof String)) return;
                if (!isWelcome((String) text)) {
                    if (isGreetingLike((String) text) && MISSES.getAndIncrement() < 5)
                        HookLog.info("stk-welcome MISS " + summarize((String) text));
                    return;
                }
                if (!suppress(param.thisObject, (int) param.args[1])) return;
                param.setResult(true);
                HookLog.info("stk-welcome FILTER_MATCH");
            }
        });
        HookLog.info("stk-welcome INSTALLED");
    }

    static boolean isWelcome(String message) {
        if (message == null) return false;
        String text = WHITESPACE.matcher(message).replaceAll("");
        return WELCOME.matcher(text).find() && !ACTION.matcher(text).find();
    }

    // Replays what the native branch does before returning true: answer the SIM without user action.
    private static boolean suppress(Object stub, int slot) {
        try {
            Object service = XposedHelpers.getStaticObjectField(stub.getClass(), "mStkAppService");
            if (service == null) return false;
            Bundle response = new Bundle();
            response.putInt("response id", RESPONSE_NO_ACTION);
            response.putBoolean("confirm", false);
            XposedHelpers.callMethod(service, "sendResponse", response, slot);
            return true;
        } catch (Throwable error) {
            HookLog.error("stk-welcome respond", error);
            return false;
        }
    }

    private static boolean isGreetingLike(String message) {
        String text = WHITESPACE.matcher(message).replaceAll("");
        return text.contains("欢迎") || text.contains("感谢") || text.contains("尊敬");
    }

    private static String summarize(String message) {
        String text = WHITESPACE.matcher(message).replaceAll(" ");
        return text.length() > 48 ? text.substring(0, 48) + "…" : text;
    }
}
