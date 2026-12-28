package io.github.hypernova.hook;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.hypernova.config.Feature;
import io.github.hypernova.compat.DeviceProfile;
import io.github.hypernova.feature.traffic.TrafficTileHook;
import io.github.hypernova.feature.update.SettingsEntryHook;
import io.github.hypernova.feature.update.MiFitnessUpdateHook;
import io.github.hypernova.feature.notification.NotificationControlsHook;
import io.github.hypernova.feature.notification.NotificationClearAllHook;
import io.github.hypernova.feature.sidebar.CornerWheelHook;
import io.github.hypernova.feature.sidebar.CornerWheelModel;
import io.github.hypernova.feature.sidebar.SidebarGesture;
import io.github.hypernova.feature.sidebar.SidebarGestureHook;
import io.github.hypernova.feature.desktop.DesktopIconHook;
import io.github.hypernova.feature.desktop.ThemeIconEditor;
import io.github.hypernova.feature.sidebar.SidebarPanelHook;
import io.github.hypernova.feature.sidebar.SidebarTriggerHook;
import io.github.hypernova.feature.sidebar.SidebarSwipeHook;
import io.github.hypernova.feature.freeform.FreeformCloseHook;
import io.github.hypernova.feature.guardprovider.GuardProviderHook;
import io.github.hypernova.feature.ads.CalendarAdHook;
import io.github.hypernova.feature.ads.WeatherAdHook;
import io.github.hypernova.feature.bluetooth.BluetoothReconnectHook;
import io.github.hypernova.feature.bluetooth.BluetoothSettingsHook;
import io.github.hypernova.feature.market.MarketHook;
import io.github.hypernova.feature.packageinstaller.PackageInstallerHook;
import io.github.hypernova.feature.power.AutoPowerSaveHook;
import io.github.hypernova.feature.power.ChargeControlHook;
import io.github.hypernova.feature.power.PowerWidgetHook;
import io.github.hypernova.feature.privacy.PrivacyTelemetryHook;
import io.github.hypernova.feature.stk.StkWelcomeHook;
import io.github.hypernova.feature.xiaoai.XiaoAiHook;
import io.github.hypernova.feature.screenshot.ScreenshotAppHook;
import io.github.hypernova.feature.screenshot.ScreenshotTileHook;
import java.util.function.Supplier;

public final class ModuleEntry implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (Feature.PACKAGE.equals(load.packageName)) {
            XposedHelpers.findAndHookMethod("io.github.hypernova.ModuleStatus", load.classLoader,
                "frameworkApi", XC_MethodReplacement.returnConstant(XposedBridge.getXposedVersion()));
            return;
        }
        install(load.packageName, load.processName, load.classLoader,
            () -> new XSharedPreferences(Feature.PACKAGE, Feature.PREFS));
    }

    static void install(String packageName, String processName, ClassLoader loader, Supplier<SharedPreferences> config) {
        boolean systemui = "com.android.systemui".equals(packageName) && packageName.equals(processName);
        boolean settings = "com.android.settings".equals(packageName) && packageName.equals(processName);
        boolean home = "com.miui.home".equals(packageName) && packageName.equals(processName);
        boolean theme = "com.android.thememanager".equals(packageName) && packageName.equals(processName);
        boolean panel = "com.miui.securitycenter".equals(packageName) && "com.miui.securitycenter:ui".equals(processName);
        boolean calendar = "com.android.calendar".equals(packageName) && packageName.equals(processName);
        boolean weather = "com.miui.weather2".equals(packageName) && packageName.equals(processName);
        boolean health = "com.mi.health".equals(packageName) && packageName.equals(processName);
        boolean stk = "com.android.stk".equals(packageName);
        boolean systemHelper = "com.mobiletools.systemhelper".equals(packageName) && packageName.equals(processName);
        boolean regService = "com.miui.dmregservice".equals(packageName) && packageName.equals(processName);
        boolean analytics = "com.miui.analytics".equals(packageName) && packageName.equals(processName);
        boolean privacyHost = systemHelper || regService || analytics;
        boolean xiaoai = XiaoAiHook.PACKAGE.equals(packageName) && packageName.equals(processName);
        boolean screenshot = ScreenshotAppHook.PACKAGE.equals(packageName)
            && (packageName.equals(processName) || (packageName + ":photo_editor").equals(processName));
        boolean permissionHost = "com.miui.securitycenter".equals(packageName) && packageName.equals(processName);
        boolean powerWorker = "com.miui.securitycenter".equals(packageName) && "com.miui.securitycenter.remote".equals(processName);
        boolean guardProvider = "com.miui.guardprovider".equals(packageName) && "com.miui.guardprovider:ai".equals(processName);
        boolean market = MarketHook.PACKAGE.equals(packageName) && packageName.equals(processName);
        boolean packageInstaller = PackageInstallerHook.PACKAGE.equals(packageName) && packageName.equals(processName);
        if (!(systemui || settings || home || theme || panel || calendar || weather || health || stk || privacyHost || xiaoai || screenshot || permissionHost || powerWorker || guardProvider || market || packageInstaller)) return;
        HookLog.info("LOAD " + processName);
        if (!DeviceProfile.matchesBuild()) { HookLog.info("UNSUPPORTED build"); return; }
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            private boolean started;
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (started || param.hasThrowable()) return;
                Context context = (Context) param.args[0];
                if (!packageName.equals(context.getPackageName())) return;
                if (stk && !"com.android.phone".equals(Application.getProcessName())) return;
                started = true;
                // Install before Home's loader checks for missing large icons and resets their spans.
                if (home || theme) {
                    try {
                        SharedPreferences prefs = config.get();
                        if (prefs.getInt(Feature.SCHEMA, 0) == 1 && prefs.getBoolean(Feature.DESKTOP_ICONS.key, false)) {
                            if (!(home ? DeviceProfile.verifyHome(context) : DeviceProfile.verify(context, packageName))) {
                                HookLog.info(packageName + " UNSUPPORTED desktop editor APK");
                            } else if (home) DesktopIconHook.install(context, loader);
                            else ThemeIconEditor.install(loader);
                        }
                    } catch (Throwable error) {
                        StackTraceElement[] trace = error.getStackTrace();
                        HookLog.error("desktop icons install " + packageName
                            + (trace.length == 0 ? "" : " at " + trace[0]), error);
                    }
                    if (theme) return;
                }
                Runnable setup = () -> {
                    try {
                        SharedPreferences prefs = config.get();
                        if (prefs.getInt(Feature.SCHEMA, 0) != 1) {
                            HookLog.info("CONFIG_UNAVAILABLE open module and save configuration first"); return;
                        }
                        if (market) {
                            MarketHook.install(context, loader, prefs);
                            return;
                        }
                        if (permissionHost) {
                            if (!prefs.getBoolean(Feature.SKIP_PERMISSION_COUNTDOWN.key, false)) return;
                            if (!DeviceProfile.verifySecurityCenter(context)) {
                                HookLog.info("permission countdown UNSUPPORTED APK");
                                return;
                            }
                            // Only the initial duration. The host still checks acknowledgement and handles both buttons.
                            XposedHelpers.findAndHookMethod(
                                "com.miui.permcenter.privacymanager.InterceptPermissionFragment", loader,
                                "j0", XC_MethodReplacement.returnConstant(0));
                            HookLog.info("permission countdown INSTALLED");
                            return;
                        }
                        boolean traffic = prefs.getBoolean(Feature.TRAFFIC.key, false);
                        boolean ota = prefs.getBoolean(Feature.OTA_ENTRY.key, false);
                        boolean reset = prefs.getBoolean(Feature.RESET_ENTRY.key, false);
                        boolean notifications = prefs.getBoolean(Feature.NOTIFICATION_CONTROLS.key, false);
                        boolean clearAll = prefs.getBoolean(Feature.NOTIFICATION_CLEAR_ALL.key, false);
                        boolean sidebar = prefs.getBoolean(Feature.SIDEBAR_GESTURE.key, false);
                        boolean hideTrigger = prefs.getBoolean(Feature.SIDEBAR_HIDE_TRIGGER.key, false);
                        boolean calendarAds = prefs.getBoolean(Feature.CALENDAR_ADS.key, false);
                        boolean weatherAds = prefs.getBoolean(Feature.WEATHER_ADS.key, false);
                        boolean swipeClose = prefs.getBoolean(Feature.SIDEBAR_SWIPE_CLOSE.key, false);
                        boolean sidebarExpand = prefs.getBoolean(Feature.SIDEBAR_EXPAND.key, false);
                        boolean cornerWheel = prefs.getBoolean(Feature.CORNER_WHEEL.key, false);
                        boolean cornerWheelLandscape = prefs.getBoolean(Feature.CORNER_WHEEL_LANDSCAPE.key, false);
                        boolean freeformClose = prefs.getBoolean(Feature.FREEFORM_CLOSE.key, false);
                        boolean bluetooth = prefs.getBoolean(Feature.BLUETOOTH_RECONNECT.key, false);
                        boolean bluetoothPrompts = prefs.getBoolean(Feature.BLUETOOTH_PROMPTS.key, false);
                        boolean autoPower = prefs.getBoolean(Feature.AUTO_POWER_SAVE.key, false);
                        boolean chargeControl = prefs.getBoolean(Feature.CHARGE_CONTROL.key, false);
                        boolean screenshotMenu = prefs.getBoolean(Feature.SCREENSHOT_MENU.key, false);
                        boolean helperAppStats = systemHelper && prefs.getBoolean(Feature.SYSTEM_HELPER_APP_STATS.key, false);
                        boolean helperSignalStats = systemHelper && prefs.getBoolean(Feature.SYSTEM_HELPER_SIGNAL_STATS.key, false);
                        boolean regAppStats = regService && prefs.getBoolean(Feature.REG_SERVICE_APP_STATS.key, false);
                        boolean analyticsUsage = analytics && prefs.getBoolean(Feature.ANALYTICS_USAGE_STATS.key, false);
                        boolean guardCapture = guardProvider && prefs.getBoolean(Feature.GUARDPROVIDER_BLOCK_CAPTURE.key, false);
                        boolean guardUpload = guardProvider && prefs.getBoolean(Feature.GUARDPROVIDER_BLOCK_UPLOAD.key, false);
                        boolean packageInstallerSkipRisk = packageInstaller && prefs.getBoolean(Feature.PACKAGEINSTALLER_SKIP_RISK_CHECK.key, false);
                        int holdMillis = prefs.getInt(SidebarGesture.HOLD_KEY, SidebarGesture.DEFAULT_HOLD_MILLIS);
                        int cornerSpeedTenths = CornerWheelModel.clampSpeedTenths(
                            prefs.getInt(CornerWheelModel.SPEED_KEY, CornerWheelModel.DEFAULT_SPEED_TENTHS));
                        if (home && DeviceProfile.verifyHome(context)) {
                            try { PowerWidgetHook.install(loader, prefs); }
                            catch (Throwable error) { HookLog.error("power widget install", error); }
                        }
                        if (powerWorker ? !(autoPower || chargeControl) : systemui ? !(traffic || notifications || clearAll || freeformClose || bluetooth || screenshotMenu) : settings ? !(ota || reset || bluetooth)
                            : home ? !(sidebar || cornerWheel || cornerWheelLandscape)
                            : calendar ? !calendarAds : weather ? !weatherAds
                            : health ? !prefs.getBoolean(Feature.HEALTH_FORCE_UPDATE.key, false)
                            : stk ? !prefs.getBoolean(Feature.STK_WELCOME.key, false)
                            : privacyHost ? !(helperAppStats || helperSignalStats || regAppStats || analyticsUsage)
                            : xiaoai ? !prefs.getBoolean(Feature.XIAOAI_CUSTOM.key, false) : screenshot ? !screenshotMenu
                            : guardProvider ? !(guardCapture || guardUpload)
                            : packageInstaller ? !packageInstallerSkipRisk : !(sidebar || hideTrigger || swipeClose || sidebarExpand)) {
                            HookLog.info(processName + " DISABLED"); return;
                        }
                        if (!(powerWorker ? DeviceProfile.verifySecurityCenter(context) : DeviceProfile.verify(context, packageName))) {
                            HookLog.info(packageName + " UNSUPPORTED APK hash/version/splits"); return;
                        }
                        boolean bluetoothReady = bluetooth && (systemui || settings)
                            && DeviceProfile.verify(context, systemui ? "com.android.settings" : "com.android.systemui");
                        if (bluetooth && (systemui || settings) && !bluetoothReady)
                            HookLog.info("bluetooth-reconnect UNSUPPORTED peer APK hash/version/splits");
                        if (systemui) {
                            if (traffic) {
                                try { TrafficTileHook.install(loader); }
                                catch (Throwable error) { HookLog.error("traffic install", error); }
                            }
                            if (notifications) new Handler(Looper.getMainLooper()).post(
                                () -> NotificationControlsHook.install(context, loader));
                            if (clearAll) new Handler(Looper.getMainLooper()).post(
                                () -> NotificationClearAllHook.install(loader));
                            if (freeformClose) new Handler(Looper.getMainLooper()).post(
                                () -> FreeformCloseHook.install(loader));
                            if (bluetoothReady) new Handler(Looper.getMainLooper()).post(
                                () -> BluetoothReconnectHook.install(context, loader, bluetoothPrompts));
                            if (screenshotMenu) ScreenshotTileHook.install(context, loader);
                        }
                        else if (settings) {
                            if (ota || reset) SettingsEntryHook.install(loader, ota, reset);
                            if (bluetoothReady) new Handler(Looper.getMainLooper()).post(
                                () -> BluetoothSettingsHook.install(loader, context));
                        }
                        else if (home) new Handler(Looper.getMainLooper()).post(() -> {
                            if (sidebar) SidebarGestureHook.install(loader, holdMillis);
                            if (cornerWheel || cornerWheelLandscape) {
                                CornerWheelHook.install(
                                    context, loader, cornerWheel, cornerWheelLandscape, cornerSpeedTenths, prefs);
                            }
                        });
                        else if (calendar) CalendarAdHook.install(loader);
                        else if (weather) WeatherAdHook.install(loader);
                        else if (health) MiFitnessUpdateHook.install(loader);
                        else if (stk) StkWelcomeHook.install(loader);
                        else if (systemHelper) PrivacyTelemetryHook.installSystemHelper(loader, helperAppStats, helperSignalStats);
                        else if (regService) PrivacyTelemetryHook.installRegService(loader);
                        else if (analytics) PrivacyTelemetryHook.installAnalytics(loader);
                        else if (xiaoai) new Handler(Looper.getMainLooper()).post(
                            () -> XiaoAiHook.install(context, loader));
                        else if (screenshot) ScreenshotAppHook.install(loader, packageName.equals(processName));
                        else if (guardProvider) GuardProviderHook.install(loader, guardCapture, guardUpload);
                        else if (packageInstaller) PackageInstallerHook.install(loader);
                        else if (powerWorker) {
                            if (autoPower) AutoPowerSaveHook.install(context, config);
                            if (chargeControl) ChargeControlHook.install(context, prefs, config);
                        }
                        else new Handler(Looper.getMainLooper()).post(() -> {
                            if (hideTrigger) SidebarTriggerHook.install(loader);
                            if (sidebar) SidebarPanelHook.install(loader);
                            if (swipeClose) SidebarSwipeHook.install(loader);
                            if (sidebarExpand) io.github.hypernova.feature.sidebar.SidebarExpandHook.install(context, loader);
                        });
                    } catch (Throwable error) { HookLog.error(packageName, error); }
                };
                // These hooks must be ready before the target receives its first request or runs startup tasks.
                if (screenshot || health || stk || privacyHost || guardProvider || market || packageInstaller || permissionHost) setup.run();
                else new Thread(setup, "HYPERNOVA-setup").start();
            }
        });
    }
}
