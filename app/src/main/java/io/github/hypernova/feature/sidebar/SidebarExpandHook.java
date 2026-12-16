package io.github.hypernova.feature.sidebar;

import android.content.Context;
import android.view.ViewGroup;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.hook.HookLog;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Installs the native sidebar bottom expansion toggle and 3-column All-Apps / Quick-Function overlay
 * inside com.miui.securitycenter:ui.
 */
public final class SidebarExpandHook {
    private static final Map<ViewGroup, WeakReference<SidebarAllAppsController>> CONTROLLERS =
        Collections.synchronizedMap(new WeakHashMap<>());
    private static boolean installed;
    private static volatile SidebarAllAppsCatalog sharedCatalog;

    private SidebarExpandHook() { }

    public static void install(Context context, ClassLoader loader) {
        if (installed || loader == null) return;

        Class<?> turboCls = XposedHelpers.findClassIfExists(
            "com.miui.gamebooster.windowmanager.newbox.TurboLayout", loader);
        Class<?> managerCls = XposedHelpers.findClassIfExists("A4.n", loader);
        Class<?> holderCls = XposedHelpers.findClassIfExists("com.miui.dock.sidebar.j", loader);
        Class<?> animCls = XposedHelpers.findClassIfExists("com.miui.dock.sidebar.a", loader);
        if (turboCls == null || managerCls == null || holderCls == null) {
            HookLog.info("sidebarExpand skipped missing target classes");
            return;
        }

        boolean hooked = false;
        try {
            XposedHelpers.findAndHookMethod(turboCls, "v", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof ViewGroup turbo)) return;
                    try {
                        SidebarAllAppsController controller = obtainController(turbo, loader);
                        controller.attachToTurboLayout(turbo);
                    } catch (Throwable t) {
                        HookLog.error("sidebarExpandTurbo", t);
                    }
                }
            });
            hooked = true;
        } catch (Throwable t) {
            HookLog.error("sidebarExpandHookTurbo", t);
        }

        if (!hooked) return;

        try {
            XposedHelpers.findAndHookMethod(managerCls, "O", holderCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object holder = param.args != null && param.args.length > 0 ? param.args[0] : null;
                    SidebarAllAppsController controller = controllerForHolder(holder, loader);
                    if (controller != null) {
                        try {
                            controller.onWindowCreated(holder);
                        } catch (Throwable t) {
                            HookLog.error("sidebarExpandOpen", t);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            HookLog.error("sidebarExpandHookO", t);
        }

        hookDismissMethod(managerCls, "i1", holderCls, true);
        hookDismissMethod(managerCls, "k1", holderCls, false);

        if (animCls != null) {
            try {
                XposedHelpers.findAndHookMethod(animCls, "l", holderCls, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object holder = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        SidebarAllAppsController controller = controllerForHolder(holder, loader);
                        if (controller == null) return;
                        try {
                            Object animParams = XposedHelpers.getStaticObjectField(animCls, "f");
                            Object r = animParams != null ? XposedHelpers.callMethod(animParams, "getRadius") : null;
                            if (r instanceof Number n) {
                                controller.syncCornerRadius(n.floatValue());
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable t) {
                HookLog.error("sidebarExpandHookAnim", t);
            }
        }

        installed = true;
        obtainCatalog(context, loader).loadAsync(null);
        HookLog.info("sidebarExpand hooked in :ui");
    }

    private static void hookDismissMethod(
            Class<?> managerCls, String methodName, Class<?> holderCls, boolean animated) {
        try {
            XposedHelpers.findAndHookMethod(managerCls, methodName, holderCls, boolean.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object holder = param.args != null && param.args.length > 0 ? param.args[0] : null;
                    SidebarAllAppsController controller = controllerForHolder(holder, null);
                    if (controller != null) {
                        try {
                            controller.onWindowDismissing(animated);
                        } catch (Throwable t) {
                            HookLog.error("sidebarExpandDismiss:" + methodName, t);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            HookLog.error("sidebarExpandHookDismiss:" + methodName, t);
        }
    }

    private static SidebarAllAppsController obtainController(ViewGroup turbo, ClassLoader loader) {
        WeakReference<SidebarAllAppsController> ref = CONTROLLERS.get(turbo);
        SidebarAllAppsController existing = ref != null ? ref.get() : null;
        if (existing != null) return existing;
        SidebarAllAppsCatalog catalog = obtainCatalog(turbo.getContext(), loader);
        SidebarAllAppsController created = new SidebarAllAppsController(turbo.getContext(), loader, catalog);
        CONTROLLERS.put(turbo, new WeakReference<>(created));
        return created;
    }

    private static SidebarAllAppsController controllerForHolder(Object holder, ClassLoader loader) {
        if (holder == null) return null;
        try {
            Object rawTurbo = XposedHelpers.callMethod(holder, "A");
            if (!(rawTurbo instanceof ViewGroup turbo)) return null;
            WeakReference<SidebarAllAppsController> ref = CONTROLLERS.get(turbo);
            SidebarAllAppsController existing = ref != null ? ref.get() : null;
            if (existing == null && loader != null) {
                existing = obtainController(turbo, loader);
                existing.attachToTurboLayout(turbo);
            }
            return existing;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static SidebarAllAppsCatalog obtainCatalog(Context context, ClassLoader loader) {
        SidebarAllAppsCatalog local = sharedCatalog;
        if (local != null) return local;
        synchronized (SidebarExpandHook.class) {
            if (sharedCatalog == null) {
                sharedCatalog = new SidebarAllAppsCatalog(context, loader);
            }
            return sharedCatalog;
        }
    }
}
