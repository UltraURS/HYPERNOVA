// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.packageinstaller;

import android.content.Context;
import android.net.Uri;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Constructor;
import java.util.List;

/**
 * Bypasses PackageInstaller cloud/network/safe-mode risk checks and one-time authorization prompts
 * while keeping the app summary, permission list, and direct install button usable.
 */
public final class PackageInstallerHook {
    public static final String PACKAGE = "com.miui.packageinstaller";
    private static final String EFFECTIVE_UTILS = "C2.h";
    private static final String INSTALL_TASK = "o2.h";
    private static final String CALLING_PACKAGE = "com.miui.packageInstaller.g";
    private static final String APP_MARKET_COMPANION = "com.miui.packageInstaller.e$a";
    private static final String FULL_SAFE_HELPER = "k2.b";
    private static final String FULL_SAFE_STRATEGY = "k2.b$a";
    private static final String FULL_SAFE_FRAGMENT = "x2.p";
    private static final String APK_INFO = "com.miui.packageInstaller.model.ApkInfo";
    private static final String CLOUD_PARAMS = "com.miui.packageInstaller.model.CloudParams";
    private static final String VIRUS = "com.miui.packageInstaller.model.Virus";
    private static final String ACTION_DELEGATE_FACTORY = "J2.d";
    private static final String ACTION_CALLBACK = "K2.c";
    private static final String PERMISSIONS_ITEM = "com.miui.packageInstaller.ui.listcomponets.AppPermissionsInfoViewObject";

    private PackageInstallerHook() { }

    public static void install(ClassLoader loader) {
        try {
            Class<?> effectiveUtils = XposedHelpers.findClass(EFFECTIVE_UTILS, loader);
            Class<?> installTask = XposedHelpers.findClass(INSTALL_TASK, loader);
            Class<?> callingPackage = XposedHelpers.findClass(CALLING_PACKAGE, loader);
            Class<?> appMarketCompanion = XposedHelpers.findClass(APP_MARKET_COMPANION, loader);
            Class<?> fullSafeHelper = XposedHelpers.findClass(FULL_SAFE_HELPER, loader);
            Class<?> strategyEnum = XposedHelpers.findClass(FULL_SAFE_STRATEGY, loader);
            Class<?> detailFragment = XposedHelpers.findClass(FULL_SAFE_FRAGMENT, loader);
            Class<?> apkInfoClass = XposedHelpers.findClass(APK_INFO, loader);
            Class<?> cloudParamsClass = XposedHelpers.findClass(CLOUD_PARAMS, loader);
            Class<?> virusClass = XposedHelpers.findClass(VIRUS, loader);
            Class<?> permissionsClass = XposedHelpers.findClass(PERMISSIONS_ITEM, loader);
            Class<?> actionDelegateFactory = XposedHelpers.findClass(ACTION_DELEGATE_FACTORY, loader);
            Class<?> actionCallback = XposedHelpers.findClass(ACTION_CALLBACK, loader);
            Object whitelistStrategy = resolveWhitelistStrategy(strategyEnum);
            if (whitelistStrategy == null) {
                HookLog.error("packageinstaller install", new IllegalStateException("Missing WHITELIST strategy"));
                return;
            }
            Constructor<?> permissionsCtor = XposedHelpers.findConstructorExact(
                permissionsClass, Context.class, apkInfoClass, actionDelegateFactory, actionCallback);

            XposedHelpers.findAndHookMethod(effectiveUtils, "c", Context.class, Uri.class,
                XC_MethodReplacement.returnConstant(true));
            XposedHelpers.findAndHookMethod(effectiveUtils, "b", String.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args[0] != null) param.setResult(true);
                }
            });

            XposedHelpers.findAndHookConstructor(installTask, String.class, callingPackage, Uri.class,
                new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (!param.hasThrowable()) {
                            XposedHelpers.callMethod(param.thisObject, "g0", 1);
                        }
                    }
                });
            XposedHelpers.findAndHookMethod(installTask, "j0", XC_MethodReplacement.returnConstant(true));
            XposedHelpers.findAndHookMethod(installTask, "S", XC_MethodReplacement.returnConstant(false));

            XposedHelpers.findAndHookMethod(appMarketCompanion, "a", String.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Object params = param.getResult();
                    if (params == null) return;
                    XposedHelpers.setObjectField(params, "useSystemAppRules", Boolean.TRUE);
                    XposedHelpers.setObjectField(params, "showAdsBefore", Boolean.FALSE);
                    XposedHelpers.setObjectField(params, "showAdsAfter", Boolean.FALSE);
                }
            });

            XposedHelpers.findAndHookMethod(fullSafeHelper, "g", cloudParamsClass, virusClass,
                XC_MethodReplacement.returnConstant(whitelistStrategy));

            XposedHelpers.findAndHookMethod(detailFragment, "C", List.class, List.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    ensurePermissionsItem(param.thisObject, param.args[0], permissionsClass, permissionsCtor);
                }
            });

            HookLog.info("packageinstaller INSTALLED");
        } catch (Throwable error) {
            HookLog.error("packageinstaller install", error);
        }
    }

    static Object resolveWhitelistStrategy(Class<?> strategyEnum) {
        if (strategyEnum == null) return null;
        Object[] constants = strategyEnum.getEnumConstants();
        if (constants != null) {
            for (Object constant : constants) {
                if (constant instanceof Enum<?> value && "WHITELIST".equals(value.name())) {
                    return constant;
                }
            }
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void ensurePermissionsItem(Object fragment, Object rawLayout,
                                              Class<?> permissionsClass, Constructor<?> permissionsCtor) {
        try {
            if (!(rawLayout instanceof List<?> list)) return;
            for (Object item : list) {
                if (permissionsClass.isInstance(item)) return;
            }
            Object apkInfo = XposedHelpers.callMethod(fragment, "u0");
            if (apkInfo == null || XposedHelpers.callMethod(apkInfo, "getPackageInfo") == null) return;
            Object activity = XposedHelpers.callMethod(fragment, "t0");
            if (!(activity instanceof Context context)) return;
            Object permissionsItem = permissionsCtor.newInstance(context, apkInfo, null, null);
            List mutable = (List) list;
            int index = mutable.isEmpty() ? 0 : 1;
            mutable.add(index, permissionsItem);
        } catch (Throwable error) {
            HookLog.error("packageinstaller permissions row", error);
        }
    }
}
