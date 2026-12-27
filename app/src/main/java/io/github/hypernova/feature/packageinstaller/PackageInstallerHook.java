// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.packageinstaller;

import android.content.Context;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;

/** Skip the risk lookup while retaining the installer's normal confirmation screen. */
public final class PackageInstallerHook {
    public static final String PACKAGE = "com.miui.packageinstaller";
    private static final String PREPARE_ACTIVITY = "com.miui.packageInstaller.NewInstallerPrepareActivity";
    private static final String INSTALL_TASK = "o2.h";
    private static final int PARAMS_READY = 4;
    private static final int QUICK_INSTALL = 2;
    private static final int NORMAL_INSTALL = 0;
    private static final String FULL_SAFE_FRAGMENT = "x2.p";
    private static final String APK_INFO = "com.miui.packageInstaller.model.ApkInfo";
    private static final String ACTION_DELEGATE_FACTORY = "J2.d";
    private static final String ACTION_CALLBACK = "K2.c";
    private static final String PERMISSIONS_ITEM = "com.miui.packageInstaller.ui.listcomponets.AppPermissionsInfoViewObject";

    private PackageInstallerHook() { }

    public static void install(ClassLoader loader) {
        try {
            Class<?> installTask = XposedHelpers.findClass(INSTALL_TASK, loader);
            Field mode = XposedHelpers.findField(installTask, "r");
            if (mode.getType() != int.class) throw new IllegalStateException("Unexpected install mode type");
            Class<?> detailFragment = XposedHelpers.findClass(FULL_SAFE_FRAGMENT, loader);
            Class<?> apkInfoClass = XposedHelpers.findClass(APK_INFO, loader);
            Class<?> permissionsClass = XposedHelpers.findClass(PERMISSIONS_ITEM, loader);
            Class<?> actionDelegateFactory = XposedHelpers.findClass(ACTION_DELEGATE_FACTORY, loader);
            Class<?> actionCallback = XposedHelpers.findClass(ACTION_CALLBACK, loader);
            Constructor<?> permissionsCtor = XposedHelpers.findConstructorExact(
                permissionsClass, Context.class, apkInfoClass, actionDelegateFactory, actionCallback);

            // Register this first. Loading local params via InstallTask.X also sets r = 2.
            // Reset it before the activity routes to t1(), which starts installation for mode 2.
            XposedHelpers.findAndHookMethod(PREPARE_ACTIVITY, loader, "v", installTask, int.class,
                int.class, String.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) throws IllegalAccessException {
                        requireConfirmation(mode, param.args[0], (int) param.args[1]);
                    }
                });
            XposedHelpers.findAndHookMethod(installTask, "j0", XC_MethodReplacement.returnConstant(true));
            XposedHelpers.findAndHookMethod(installTask, "S", XC_MethodReplacement.returnConstant(false));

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

    static void requireConfirmation(Field mode, Object task, int status) throws IllegalAccessException {
        if (status == PARAMS_READY && mode.getInt(task) == QUICK_INSTALL) {
            mode.setInt(task, NORMAL_INSTALL);
        }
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
