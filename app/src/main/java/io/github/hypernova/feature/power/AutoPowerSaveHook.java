// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import io.github.hypernova.config.Feature;
import io.github.hypernova.hook.HookLog;
import java.util.function.Supplier;

/** Runs only in the verified power center's existing remote process. */
public final class AutoPowerSaveHook {
    public static final String ACTION_CONFIG_CHANGED = "io.github.hypernova.action.POWER_SAVE_CONFIG_CHANGED";
    @android.annotation.SuppressLint("StaticFieldLeak")
    private static AutoPowerSaveHook instance;
    private static final Uri POWER_URI = Uri.parse("content://com.miui.powercenter.powersaver");
    private final Context context;
    private final Supplier<SharedPreferences> preferences;
    private PowerSaveConfig current;
    private final HandlerThread worker = new HandlerThread("HYPERNOVA-Power");
    private final Handler handler;
    private final PowerSaveRule rule = new PowerSaveRule();
    private final Runnable configChanged = () -> { rule.reset(); check(); };
    private final IntentFilter batteryFilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    private final BroadcastReceiver receiver;
    private final ContentObserver observer;
    private volatile boolean active;
    private boolean registered, observing, listening;

    public static void install(Context context) {
        install(context, null);
    }

    public static void install(Context context, Supplier<SharedPreferences> preferences) {
        if (instance != null) return;
        AutoPowerSaveHook created = null;
        try {
            if (preferences == null
                    && context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("Power saver configuration permission unavailable in host");
            }
            created = new AutoPowerSaveHook(context, preferences);
            created.start();
            instance = created;
            HookLog.info("power-auto INSTALLED in securitycenter.remote");
        } catch (Throwable error) {
            if (created != null) try { created.stop(); } catch (Throwable cleanup) { HookLog.error("power-auto cleanup", cleanup); }
            HookLog.error("power-auto install", error);
        }
    }

    private AutoPowerSaveHook(Context context, Supplier<SharedPreferences> preferences) {
        this.context = context;
        this.preferences = preferences;
        worker.start();
        handler = new Handler(worker.getLooper());
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) check(intent);
            }
        };
        observer = preferences != null ? null : new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange, Uri uri) {
                if (PowerSaveConfig.isConfigChange(uri)) {
                    handler.removeCallbacks(configChanged);
                    handler.post(configChanged);
                }
            }
        };
    }

    private final BroadcastReceiver reload = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            // Only re-read the module's own settings. Keep manual dismissal for this battery cycle.
            current = null;
            check();
        }
    };

    private void start() {
        if (observer != null) {
            context.getContentResolver().registerContentObserver(PowerSaveConfig.URI, false, observer);
            observing = true;
        } else {
            context.registerReceiver(reload, new IntentFilter(ACTION_CONFIG_CHANGED), null, handler, Context.RECEIVER_EXPORTED);
            listening = true;
        }
        context.registerReceiver(receiver, batteryFilter, null, handler, Context.RECEIVER_NOT_EXPORTED);
        registered = true;
        active = true;
        handler.post(this::check);
    }

    private void stop() {
        active = false;
        try {
            handler.removeCallbacksAndMessages(null);
            if (observing && observer != null) context.getContentResolver().unregisterContentObserver(observer);
            if (registered) context.unregisterReceiver(receiver);
            if (listening) context.unregisterReceiver(reload);
        } finally { worker.quitSafely(); }
    }

    private void check() {
        check(null);
    }

    private void check(Intent event) {
        if (!active) return;
        try {
            if (preferences != null && current == null) {
                SharedPreferences prefs = preferences.get();
                current = new PowerSaveConfig(prefs.getBoolean(Feature.AUTO_POWER_SAVE.key, false),
                        PowerSaveRule.clampThreshold(prefs.getInt(PowerSaveRule.THRESHOLD_KEY, PowerSaveRule.DEFAULT_THRESHOLD)));
            }
            PowerSaveConfig config = preferences == null ? PowerSaveConfig.read(context) : current;
            // Preserve a queued charging/recovery transition even if the latest sample is already low again.
            if (event != null) rule.observeRecovery(config.threshold(),
                    event.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), event.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                    event.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1));
            // Query the latest sticky state, rather than act on an older queued battery event.
            Intent battery = context.registerReceiver(null, batteryFilter);
            if (battery == null) return;
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            boolean saving = Settings.System.getInt(context.getContentResolver(), "POWER_SAVE_MODE_OPEN", 0) != 0
                    || Settings.System.getInt(context.getContentResolver(), "power_supersave_mode_open", 0) != 0;
            if (!rule.shouldEnable(config.enabled(), config.threshold(), level, scale, plugged, saving)) return;
            Bundle args = new Bundle();
            args.putBoolean("POWER_SAVE_MODE_OPEN", true);
            args.putBoolean("POWER_DEVICE_NOTICE", false);
            context.getContentResolver().call(POWER_URI, "changePowerMode", null, args);
            HookLog.info("power-auto REQUESTED level=" + level + "/" + scale + " threshold=" + config.threshold());
        } catch (Throwable error) { HookLog.error("power-auto evaluate", error); }
    }
}
