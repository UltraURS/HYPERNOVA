// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.Toast;
import io.github.hypernova.HypernovaApp;
import io.github.hypernova.R;
import io.github.hypernova.config.Feature;

public final class PowerWidget extends AppWidgetProvider {
    static final String ADJUST = Feature.PACKAGE + ".ADJUST_THRESHOLD";

    @Override public void onReceive(Context context, Intent intent) {
        boolean adjust = ADJUST.equals(intent.getAction());
        if (adjust) {
            // Android supplies this identity. Never accept a package name or preference key from extras.
            if (!"com.miui.home".equals(getSentFromPackage()) || !intent.hasExtra("saver")) return;
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
            int[] ids = AppWidgetManager.getInstance(context).getAppWidgetIds(component(context));
            if (java.util.Arrays.stream(ids).noneMatch(widget -> widget == id)) return;
        } else if (!AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(intent.getAction())
                && !AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED.equals(intent.getAction())) {
            super.onReceive(context, intent);
            return;
        }
        HypernovaApp app = (HypernovaApp) context.getApplicationContext();
        PendingResult pending = goAsync();
        Handler handler = new Handler(Looper.getMainLooper());
        // A widget broadcast can cold-start the module before LSPosed has bound its service.
        Runnable ready = new Runnable() {
            @Override public void run() {
                handler.removeCallbacks(this);
                app.removeConnectionListener(this);
                try {
                    if (adjust) {
                        ThresholdArc side = intent.getBooleanExtra("saver", false) ? ThresholdArc.SAVER : ThresholdArc.CUTOFF;
                        int value = intent.getIntExtra("value", -1);
                        if (value >= side.min && value <= side.max) save(app, side, value);
                    } else refresh(app);
                } finally {
                    pending.finish();
                }
            }
        };
        if (app.preferences() != null) ready.run();
        else {
            app.addConnectionListener(ready);
            handler.postDelayed(ready, 5000);
        }
    }

    static void save(HypernovaApp context, ThresholdArc side, int value) {
        SharedPreferences prefs = context.preferences();
        if (prefs == null || !PowerDial.read(context).canAdjust(side)) {
            refresh(context);
            return;
        }
        boolean saved;
        try {
            saved = prefs.edit().putInt(side.key, value).commit();
        } catch (io.github.libxposed.service.XposedService.ServiceException error) {
            saved = false;
        }
        if (saved) changed(context, side == ThresholdArc.SAVER);
        else {
            Toast.makeText(context, "阈值保存失败", Toast.LENGTH_SHORT).show();
            refresh(context);
        }
    }

    public static void changed(HypernovaApp context, boolean saver) {
        String action = saver ? AutoPowerSaveHook.ACTION_CONFIG_CHANGED : ChargeControlHook.ACTION_CONFIG_CHANGED;
        try {
            context.sendBroadcast(new Intent(action).setPackage("com.miui.securitycenter"));
        } catch (RuntimeException error) {
            Log.w("HYPERNOVA", "Unable to notify power center", error);
        }
        refresh(context);
    }

    private static ComponentName component(Context context) {
        return new ComponentName(context, PowerWidget.class);
    }

    private static RemoteViews views(Context context, PowerDial dial) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.power_widget);
        views.setImageViewBitmap(android.R.id.icon, dial.bitmap());
        views.setContentDescription(android.R.id.icon, dial.description());
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(context, PowerWidgetActivity.class), PendingIntent.FLAG_IMMUTABLE);
        views.setViewVisibility(android.R.id.button1, dial.saverEnabled ? View.VISIBLE : View.INVISIBLE);
        views.setViewVisibility(android.R.id.button2, dial.cutoffEnabled ? View.VISIBLE : View.INVISIBLE);
        views.setContentDescription(android.R.id.button1, dial.locked ? "打开小组件解锁" : "调节自动省电阈值");
        views.setContentDescription(android.R.id.button2, dial.locked ? "打开小组件解锁" : "调节自动断电阈值");
        views.setOnClickPendingIntent(android.R.id.button1, open);
        views.setOnClickPendingIntent(android.R.id.button2, open);
        return views;
    }

    public static void refresh(HypernovaApp context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int[] ids = manager.getAppWidgetIds(component(context));
            if (ids.length != 0) manager.updateAppWidget(ids, views(context, PowerDial.read(context)));
        } catch (RuntimeException error) {
            Log.w("HYPERNOVA", "Unable to refresh power widget", error);
        }
    }
}
