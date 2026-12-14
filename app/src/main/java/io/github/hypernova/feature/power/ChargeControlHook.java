// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.config.Feature;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Supplier;

/** Runs in com.miui.securitycenter:remote to suspend charging at the configured threshold. */
public final class ChargeControlHook {
    public static final String ACTION_CONFIG_CHANGED = "io.github.hypernova.action.CHARGE_CONTROL_CONFIG_CHANGED";
    private static final String ACTION_USB_PORT_CHANGED = "android.hardware.usb.action.USB_PORT_CHANGED";
    private static final int USB_POWER_ROLE_SOURCE = 1;
    private static final String LOCAL_PREFS = "hypernova_charge_control_state";
    private static final String KEY_SUSPENDED_BACKEND = "suspended_backend";
    private static final String BACKEND_INPUT_SUSPEND = "input_suspend";
    private static final String BACKEND_NIGHT_CHARGING = "night_charging";
    private static final String BACKEND_HANDLE_STOP = "handle_stop_charging";

    @android.annotation.SuppressLint("StaticFieldLeak")
    private static ChargeControlHook instance;

    private final Context context;
    private final SharedPreferences initialPrefs;
    private final Supplier<SharedPreferences> configSupplier;
    private final SharedPreferences localPrefs;
    private final MiChargeBackend backend;
    private final HandlerThread worker = new HandlerThread("HYPERNOVA-ChargeControl");
    private final Handler handler;
    private final ChargeControlRule rule = new ChargeControlRule();
    private final IntentFilter batteryFilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    private final BroadcastReceiver systemReceiver;
    private final BroadcastReceiver configReceiver;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener;
    private final Runnable configChangedTask = () -> {
        forceReloadPreferences();
        check(null);
    };

    private volatile SharedPreferences currentPrefs;

    private volatile boolean active;
    private boolean systemRegistered;
    private boolean configRegistered;
    private boolean prefListening;
    private boolean usbPortWarningLogged;
    private String activeBackend = "";

    public static void install(Context context, SharedPreferences prefs) {
        install(context, prefs, null);
    }

    public static void install(Context context, SharedPreferences prefs, Supplier<SharedPreferences> configSupplier) {
        if (instance != null || prefs == null) return;
        ChargeControlHook created = null;
        try {
            MiChargeBackend backend = MiChargeBackend.create();
            created = new ChargeControlHook(context, prefs, configSupplier, backend);
            created.start();
            instance = created;
            HookLog.info("charge-control INSTALLED in securitycenter.remote");
        } catch (Throwable error) {
            if (created != null) {
                try { created.stop(); } catch (Throwable cleanup) { HookLog.error("charge-control cleanup", cleanup); }
            }
            HookLog.error("charge-control install", error);
        }
    }

    private ChargeControlHook(Context context, SharedPreferences prefs,
                              Supplier<SharedPreferences> configSupplier, MiChargeBackend backend) {
        this.context = context;
        this.initialPrefs = prefs;
        this.currentPrefs = prefs;
        this.configSupplier = configSupplier;
        this.localPrefs = context.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
        this.backend = backend;
        this.activeBackend = localPrefs.getString(KEY_SUSPENDED_BACKEND, "");
        worker.start();
        handler = new Handler(worker.getLooper());
        systemReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (intent == null) return;
                String action = intent.getAction();
                if (Intent.ACTION_SHUTDOWN.equals(action)) {
                    rule.reset();
                    resumeIfSuspended("shutdown");
                } else if (Intent.ACTION_BATTERY_CHANGED.equals(action)
                        || ACTION_USB_PORT_CHANGED.equals(action)
                        || Intent.ACTION_POWER_DISCONNECTED.equals(action)
                        || Intent.ACTION_POWER_CONNECTED.equals(action)) {
                    check(Intent.ACTION_BATTERY_CHANGED.equals(action) ? intent : null);
                }
            }
        };
        configReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                handler.removeCallbacks(configChangedTask);
                handler.post(configChangedTask);
            }
        };
        prefListener = (sp, key) -> {
            if (key == null || Feature.CHARGE_CONTROL.key.equals(key)
                    || ChargeControlRule.THRESHOLD_KEY.equals(key)) {
                handler.removeCallbacks(configChangedTask);
                handler.post(configChangedTask);
            }
        };
    }

    private void start() {
        IntentFilter systemFilter = new IntentFilter();
        systemFilter.addAction(Intent.ACTION_BATTERY_CHANGED);
        systemFilter.addAction(ACTION_USB_PORT_CHANGED);
        systemFilter.addAction(Intent.ACTION_POWER_CONNECTED);
        systemFilter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        systemFilter.addAction(Intent.ACTION_SHUTDOWN);
        context.registerReceiver(systemReceiver, systemFilter, null, handler, Context.RECEIVER_NOT_EXPORTED);
        systemRegistered = true;

        IntentFilter configFilter = new IntentFilter(ACTION_CONFIG_CHANGED);
        context.registerReceiver(configReceiver, configFilter, null, handler, Context.RECEIVER_EXPORTED);
        configRegistered = true;

        try {
            initialPrefs.registerOnSharedPreferenceChangeListener(prefListener);
            prefListening = true;
        } catch (Throwable error) {
            HookLog.error("charge-control prefListener", error);
        }

        active = true;
        handler.post(() -> {
            // If the previous worker process died while suspended, make sure stale suspend is cleared before evaluating.
            if (!activeBackend.isEmpty()) {
                resumeIfSuspended("startup-recovery");
            }
            check(null);
        });
    }

    private void stop() {
        active = false;
        try {
            handler.removeCallbacksAndMessages(null);
            if (prefListening) {
                try { initialPrefs.unregisterOnSharedPreferenceChangeListener(prefListener); } catch (Throwable ignored) { }
            }
            if (systemRegistered) context.unregisterReceiver(systemReceiver);
            if (configRegistered) context.unregisterReceiver(configReceiver);
        } finally {
            worker.quitSafely();
        }
    }

    private void reloadPreferences() {
        SharedPreferences snapshot = currentPrefs;
        if (snapshot instanceof XSharedPreferences xPrefs) {
            try { xPrefs.reload(); } catch (Throwable error) { HookLog.error("charge-control reload", error); }
        }
    }

    private void forceReloadPreferences() {
        if (configSupplier != null) {
            try {
                SharedPreferences fresh = configSupplier.get();
                if (fresh != null) {
                    currentPrefs = fresh;
                    return;
                }
            } catch (Throwable error) {
                HookLog.error("charge-control freshPrefs", error);
            }
        }
        reloadPreferences();
    }

    private void check(Intent event) {
        if (!active) return;
        try {
            reloadPreferences();
            SharedPreferences activePrefs = currentPrefs;
            boolean enabled = activePrefs.getBoolean(Feature.CHARGE_CONTROL.key, false);
            int threshold = ChargeControlRule.clampThreshold(
                    activePrefs.getInt(ChargeControlRule.THRESHOLD_KEY, ChargeControlRule.DEFAULT_THRESHOLD));
            boolean usbConnected = isUsbPortConnected();

            if (event != null) {
                rule.evaluate(
                        enabled,
                        threshold,
                        event.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                        event.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                        event.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1),
                        usbConnected);
            }

            Intent battery = context.registerReceiver(null, batteryFilter);
            if (battery == null) return;
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            boolean shouldSuspend = rule.evaluate(enabled, threshold, level, scale, plugged, usbConnected);

            if (shouldSuspend) {
                if (activeBackend.isEmpty()) {
                    suspendCharging(level, scale, threshold, plugged, usbConnected);
                } else if (BACKEND_INPUT_SUSPEND.equals(activeBackend) && "0".equals(backend.getInputSuspendState())) {
                    boolean reasserted = backend.setInputSuspend(true);
                    HookLog.info("charge-control REASSERT input_suspend=1 ok=" + reasserted);
                }
            } else if (!activeBackend.isEmpty()) {
                resumeIfSuspended("state=" + rule.state() + " enabled=" + enabled
                        + " level=" + level + "/" + scale + " threshold=" + threshold
                        + " plugged=" + plugged + " usbPort=" + usbConnected);
            }
        } catch (Throwable error) {
            HookLog.error("charge-control evaluate", error);
        }
    }

    private void suspendCharging(int level, int scale, int threshold, int plugged, boolean usbConnected) {
        String chosen = backend.suspend();
        if (chosen == null) {
            HookLog.info("charge-control SUSPEND_FAILED level=" + level + "/" + scale + " threshold=" + threshold);
            return;
        }
        activeBackend = chosen;
        localPrefs.edit().putString(KEY_SUSPENDED_BACKEND, chosen).apply();
        HookLog.info("charge-control SUSPENDED backend=" + chosen + " level=" + level + "/" + scale
                + " threshold=" + threshold + " plugged=" + plugged + " usbPort=" + usbConnected);
    }

    private void resumeIfSuspended(String reason) {
        if (activeBackend.isEmpty()) return;
        boolean ok = backend.resume(activeBackend);
        String previous = activeBackend;
        activeBackend = "";
        localPrefs.edit().remove(KEY_SUSPENDED_BACKEND).apply();
        HookLog.info("charge-control RESUMED backend=" + previous + " ok=" + ok + " reason=" + reason);
    }

    private boolean isUsbPortConnected() {
        try {
            Object usbManager = context.getSystemService(Context.USB_SERVICE);
            if (usbManager == null) return false;
            Object portsObj = XposedHelpers.callMethod(usbManager, "getPorts");
            if (!(portsObj instanceof List<?> ports)) return false;
            for (Object port : ports) {
                if (port == null) continue;
                Object status = XposedHelpers.callMethod(port, "getStatus");
                if (status == null) continue;
                boolean connected = Boolean.TRUE.equals(XposedHelpers.callMethod(status, "isConnected"));
                int powerRole = (int) XposedHelpers.callMethod(status, "getCurrentPowerRole");
                if (connected && powerRole != USB_POWER_ROLE_SOURCE) return true;
            }
            return false;
        } catch (Throwable error) {
            if (!usbPortWarningLogged) {
                usbPortWarningLogged = true;
                HookLog.error("charge-control usbPort", error);
            }
            return false;
        }
    }

    private static final class MiChargeBackend {
        private final Object instance;
        private final Method getInputSuspendState;
        private final Method setInputSuspendState;
        private final Method setNightChargingState;
        private final Method setMiChargePath;

        private MiChargeBackend(Object instance, Method getInputSuspendState, Method setInputSuspendState,
                                Method setNightChargingState, Method setMiChargePath) {
            this.instance = instance;
            this.getInputSuspendState = getInputSuspendState;
            this.setInputSuspendState = setInputSuspendState;
            this.setNightChargingState = setNightChargingState;
            this.setMiChargePath = setMiChargePath;
        }

        static MiChargeBackend create() throws Exception {
            Class<?> clazz = Class.forName("miui.util.IMiCharge");
            Object instance = clazz.getMethod("getInstance").invoke(null);
            if (instance == null) throw new IllegalStateException("IMiCharge.getInstance() returned null");
            return new MiChargeBackend(
                    instance,
                    optionalMethod(clazz, "getInputSuspendState"),
                    optionalMethod(clazz, "setInputSuspendState", String.class),
                    optionalMethod(clazz, "setNightChargingState", int.class),
                    optionalMethod(clazz, "setMiChargePath", String.class, String.class));
        }

        private static Method optionalMethod(Class<?> clazz, String name, Class<?>... params) {
            try { return clazz.getMethod(name, params); } catch (NoSuchMethodException ignored) { return null; }
        }

        String getInputSuspendState() {
            if (getInputSuspendState == null) return null;
            try {
                Object val = getInputSuspendState.invoke(instance);
                return val instanceof String s ? s : null;
            } catch (Throwable ignored) { return null; }
        }

        boolean setInputSuspend(boolean suspend) {
            if (setInputSuspendState == null) return false;
            try {
                return Boolean.TRUE.equals(setInputSuspendState.invoke(instance, suspend ? "1" : "0"));
            } catch (Throwable error) {
                HookLog.error("charge-control input_suspend=" + suspend, error);
                return false;
            }
        }

        private boolean setNightCharging(boolean suspend) {
            if (setNightChargingState == null) return false;
            try {
                return Boolean.TRUE.equals(setNightChargingState.invoke(instance, suspend ? 1 : 0));
            } catch (Throwable error) {
                HookLog.error("charge-control night_charging=" + suspend, error);
                return false;
            }
        }

        private boolean setHandleStopCharging(boolean suspend) {
            if (setMiChargePath == null) return false;
            try {
                return Boolean.TRUE.equals(setMiChargePath.invoke(instance, BACKEND_HANDLE_STOP, suspend ? "1" : "0"));
            } catch (Throwable error) {
                HookLog.error("charge-control handle_stop_charging=" + suspend, error);
                return false;
            }
        }

        String suspend() {
            if (setInputSuspend(true)) return BACKEND_INPUT_SUSPEND;
            if (setNightCharging(true)) return BACKEND_NIGHT_CHARGING;
            if (setHandleStopCharging(true)) return BACKEND_HANDLE_STOP;
            return null;
        }

        boolean resume(String backend) {
            return switch (backend) {
                case BACKEND_INPUT_SUSPEND -> setInputSuspend(false);
                case BACKEND_NIGHT_CHARGING -> setNightCharging(false);
                case BACKEND_HANDLE_STOP -> setHandleStopCharging(false);
                default -> false;
            };
        }
    }
}
