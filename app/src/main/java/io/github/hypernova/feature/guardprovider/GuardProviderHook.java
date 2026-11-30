// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.guardprovider;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.hook.HookLog;
import org.json.JSONObject;

/**
 * Blocks the AI scam-detection capture and upload inside com.miui.guardprovider.
 * Both hooks run in the :ai process and leave the rest of the component untouched.
 */
public final class GuardProviderHook {
    private static final String SERVICE = "com.miui.guardprovider.aiguard.AiGuardService";
    private GuardProviderHook() { }

    public static void install(ClassLoader loader, boolean blockCapture, boolean blockUpload) {
        // Resolve everything before installing so a late failure cannot leave half a set behind.
        Class<?> session = null;
        Class<?> callback = null;
        Class<?> continuation = null;
        if (blockUpload) {
            session = XposedHelpers.findClass("com.miui.securitycenter.confidentialcomputing.c$b", loader);
            callback = XposedHelpers.findClass("t2.p", loader);
            continuation = XposedHelpers.findClass("j2.e", loader);
        }
        if (blockCapture) {
            // l1.a.c() creates the silent MediaProjection and starts the screen recorder.
            // The caller treats the throw as an aborted detection loop and releases the recorder.
            XposedHelpers.findAndHookMethod("l1.a", loader, "c", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    HookLog.info("guardprovider screen capture blocked");
                    param.setThrowable(new IllegalStateException("HYPERNOVA blocked screen capture"));
                }
            });
            // L(int) opens the microphone and starts speech recognition for phone-scam detection.
            XposedHelpers.findAndHookMethod(SERVICE, loader, "L", int.class, XC_MethodReplacement.returnConstant(null));
        }
        if (blockUpload) {
            // m1.h.a is the single exit for every confidential-computing request, video and text.
            XposedHelpers.findAndHookMethod("m1.h", loader, "a", byte[].class, session, callback, continuation,
                new XC_MethodReplacement() {
                    @Override protected Object replaceHookedMethod(MethodHookParam param) {
                        return blockedResult();
                    }
                });
        }
        HookLog.info("guardprovider hooks installed");
    }

    // Callers read the verdict through JSONObject.getBoolean("checkRes") on both paths.
    private static JSONObject blockedResult() {
        JSONObject result = new JSONObject();
        try { result.put("checkRes", false); } catch (Exception ignored) { }
        return result;
    }
}
