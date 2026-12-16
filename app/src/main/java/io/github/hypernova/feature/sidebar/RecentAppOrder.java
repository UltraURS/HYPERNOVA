// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.sidebar;

import android.app.ActivityManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Recent tasks first, then usage history. Call only on a worker thread. */
final class RecentAppOrder {
    private RecentAppOrder() { }

    static int currentUserId(Context context) {
        return context.getApplicationInfo().uid / 100000;
    }

    @SuppressWarnings("deprecation")
    static List<AppKey> load(Context appContext, List<AppKey> fallback) {
        List<AppKey> out = new ArrayList<>();
        Set<AppKey> seen = new HashSet<>();
        try {
            ActivityManager am = appContext.getSystemService(ActivityManager.class);
            if (am != null) {
                List<ActivityManager.RecentTaskInfo> tasks = am.getRecentTasks(
                    32, ActivityManager.RECENT_IGNORE_UNAVAILABLE | ActivityManager.RECENT_WITH_EXCLUDED);
                if (tasks != null) {
                    for (ActivityManager.RecentTaskInfo task : tasks) {
                        if (task == null || task.baseIntent == null) continue;
                        ComponentName cn = task.baseIntent.getComponent();
                        String pkg = cn != null ? cn.getPackageName() : task.baseIntent.getPackage();
                        if (pkg == null || pkg.isEmpty()) continue;
                        int userId = currentUserId(appContext);
                        try {
                            userId = XposedHelpers.getIntField(task, "userId");
                        } catch (Throwable ignored) {
                        }
                        AppKey key = new AppKey(pkg, userId);
                        if (seen.add(key)) out.add(key);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // Some hosts only see their own tasks. In that case refresh usage history on every open.
        if (fallback != null && out.stream().anyMatch(key -> !key.packageName.equals(appContext.getPackageName()))) {
            for (AppKey key : fallback) if (seen.add(key)) out.add(key);
            return out;
        }

        try {
            UsageStatsManager usm = appContext.getSystemService(UsageStatsManager.class);
            if (usm != null) {
                long now = System.currentTimeMillis();
                List<UsageStats> stats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, now - 7L * 24L * 3600L * 1000L, now);
                if (stats != null && !stats.isEmpty()) {
                    stats = new ArrayList<>(stats);
                    stats.removeIf(stat -> stat == null || stat.getLastTimeUsed() <= 0L);
                    stats.sort(Comparator.comparingLong(UsageStats::getLastTimeUsed).reversed());
                    for (UsageStats stat : stats) {
                        String pkg = stat.getPackageName();
                        if (pkg == null || pkg.isEmpty()) continue;
                        AppKey key = new AppKey(pkg, currentUserId(appContext));
                        if (seen.add(key)) out.add(key);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }
}
