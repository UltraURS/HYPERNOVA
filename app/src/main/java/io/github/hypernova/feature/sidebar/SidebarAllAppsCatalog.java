package io.github.hypernova.feature.sidebar;

import android.app.ActivityManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppItem;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppKey;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.PinnedSet;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ShortcutItem;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runtime catalog inside com.miui.securitycenter:ui providing unpinned freeform apps,
 * recent app recency order, unpinned native shortcuts, icons, and freeform launches.
 */
public final class SidebarAllAppsCatalog {
    public static final class Snapshot {
        public final PinnedSet pinnedSet;
        public final List<AppItem> apps;
        public final List<AppKey> recentOrder;
        public final List<ShortcutItem> shortcuts;
        public final SidebarAllAppsModel.LayoutSections sections;

        public Snapshot(
                PinnedSet pinnedSet,
                List<AppItem> apps,
                List<AppKey> recentOrder,
                List<ShortcutItem> shortcuts) {
            this.pinnedSet = pinnedSet;
            this.apps = apps;
            this.recentOrder = recentOrder;
            this.shortcuts = shortcuts;
            this.sections = SidebarAllAppsModel.buildSections(apps, recentOrder, shortcuts, pinnedSet, "");
        }
    }

    public interface LoadCallback {
        void onLoaded(Snapshot snapshot);
    }

    private final Context appContext;
    private final ClassLoader hostLoader;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hypernova-sidebar-catalog");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final ExecutorService iconExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "hypernova-sidebar-icon");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    // Callbacks, pending icon bindings and ImageViews belong to the main thread.
    private final LruCache<AppKey, Drawable> iconCache = new LruCache<>(160);
    private final LruCache<String, Drawable> shortcutIcons = new LruCache<>(32);
    private final ArrayDeque<Runnable> iconBinds = new ArrayDeque<>();
    private final Map<AppKey, List<ImageView>> pendingIcons = new HashMap<>();
    private final List<LoadCallback> callbacks = new ArrayList<>();
    private boolean loading;
    private Snapshot latestSnapshot;
    private long lastScanMs;
    private Map<Integer, List<String>> lastHidden;
    private Set<String> lastAllowed;

    public SidebarAllAppsCatalog(Context context, ClassLoader hostLoader) {
        this.appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.hostLoader = hostLoader;
    }

    public Snapshot latestSnapshot() {
        return latestSnapshot;
    }

    public void loadAsync(LoadCallback callback) {
        if (callback != null) callbacks.add(callback);
        if (loading) return;
        loading = true;
        Snapshot previous = latestSnapshot;
        executor.execute(() -> {
            try {
                Snapshot next = buildSnapshot(previous);
                mainHandler.post(() -> publish(next));
            } catch (Throwable t) {
                HookLog.error("sidebarCatalogScan", t);
                mainHandler.post(() -> publish(previous));
            }
        });
    }

    private void publish(Snapshot next) {
        loading = false;
        latestSnapshot = next;
        List<LoadCallback> waiting = new ArrayList<>(callbacks);
        callbacks.clear();
        if (next != null) {
            for (AppItem item : next.sections.recommendedApps) loadAppIconAsync(item, null);
            List<AppItem> apps = next.sections.allApps;
            for (int i = 0; i < Math.min(12, apps.size()); i++) loadAppIconAsync(apps.get(i), null);
        }
        for (LoadCallback callback : waiting) {
            try {
                callback.onLoaded(next);
            } catch (Throwable t) {
                HookLog.error("sidebarCatalogRender", t);
            }
        }
    }

    public void loadAppIconAsync(AppItem item, ImageView target) {
        AppKey key = item.key();
        Drawable cached = iconCache.get(key);
        if (target != null) {
            if (key.equals(target.getTag()) && target.getDrawable() != null) return;
            target.setTag(key);
            target.setImageDrawable(copyIcon(cached));
        }
        if (cached != null) return;
        List<ImageView> waiting = pendingIcons.get(key);
        if (waiting != null) {
            if (target != null && !waiting.contains(target)) waiting.add(target);
            return;
        }
        List<ImageView> targets = new ArrayList<>();
        if (target != null) targets.add(target);
        pendingIcons.put(key, targets);
        iconExecutor.execute(() -> {
            Drawable icon = loadAppIconSync(item);
            mainHandler.post(() -> {
                pendingIcons.remove(key);
                if (icon == null) return;
                iconCache.put(key, icon);
                for (ImageView view : targets) {
                    if (!key.equals(view.getTag())) continue;
                    iconBinds.add(() -> {
                        if (key.equals(view.getTag())) view.setImageDrawable(copyIcon(icon));
                    });
                    if (iconBinds.size() == 1) scheduleIconBinds();
                }
            });
        });
    }

    private void scheduleIconBinds() {
        android.view.Choreographer.getInstance().postFrameCallback(time -> {
            for (int i = 0; i < 4 && !iconBinds.isEmpty(); i++) iconBinds.remove().run();
            if (!iconBinds.isEmpty()) scheduleIconBinds();
        });
    }

    private Drawable copyIcon(Drawable icon) {
        Drawable.ConstantState state = icon != null ? icon.getConstantState() : null;
        return state != null ? state.newDrawable(appContext.getResources()) : icon;
    }

    public void bindShortcutIcon(ShortcutItem item, ImageView target) {
        if (item == null || target == null) return;
        Drawable fallback = copyIcon(shortcutIcons.get(item.packageName));
        boolean loadedByHost = false;
        if (!item.iconUri.isEmpty()) {
            try {
                Class<?> uCls = XposedHelpers.findClassIfExists("com.miui.common.utils.U", hostLoader);
                if (uCls != null) {
                    Object displayOpts = XposedHelpers.getStaticObjectField(uCls, "i");
                    XposedHelpers.callStaticMethod(uCls, "g", item.iconUri, target, displayOpts, fallback);
                    loadedByHost = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!loadedByHost) {
            target.setImageDrawable(fallback);
        }
        try {
            Class<?> roundCls = XposedHelpers.findClassIfExists("P5.a", hostLoader);
            if (roundCls != null) {
                XposedHelpers.callStaticMethod(roundCls, "b", target);
            }
        } catch (Throwable ignored) {
        }
    }

    public void launchApp(View anchorView, AppItem item) {
        if (anchorView == null || item == null) return;
        try {
            Class<?> dCls = XposedHelpers.findClassIfExists("com.miui.gamebooster.utils.D", hostLoader);
            if (dCls == null) {
                launchFallbackFreeform(item);
                return;
            }
            boolean isFreeformDisabled = isGlobalCommonFlag();
            if (!isFreeformDisabled) {
                boolean pinned = (boolean) XposedHelpers.callStaticMethod(dCls, "D", item.packageName, item.uid);
                if (pinned) {
                    XposedHelpers.callStaticMethod(dCls, "L", anchorView.getContext(), item.packageName, item.uid);
                    return;
                }
                boolean alreadyActive = (boolean) XposedHelpers.callStaticMethod(dCls, "A", item.packageName, item.uid);
                if (alreadyActive) {
                    return;
                }
            }
            int errResId = appContext.getResources().getIdentifier(
                "gamebox_app_not_find", "string", appContext.getPackageName());
            XposedHelpers.callStaticMethod(
                dCls, "X", anchorView, item.packageName, item.activityName, errResId, item.uid);
        } catch (Throwable t) {
            HookLog.error("sidebarExpandLaunchApp", t);
            launchFallbackFreeform(item);
        }
    }

    public void launchShortcut(View anchorView, ShortcutItem item) {
        if (anchorView == null || item == null) return;
        try {
            if ("131".equals(item.id) || "132".equals(item.id)) {
                Class<?> dHelper = XposedHelpers.findClassIfExists("U2.d", hostLoader);
                if (dHelper != null) {
                    Object instance = XposedHelpers.callStaticMethod(dHelper, "c");
                    XposedHelpers.callMethod(instance, "b", anchorView.getContext(), item.id);
                    return;
                }
            }
            Object model = item.nativeModel;
            if (model != null) {
                Class<?> dCls = XposedHelpers.findClassIfExists("com.miui.gamebooster.utils.D", hostLoader);
                if (dCls != null && !isGlobalCommonFlag() && !item.packageName.isEmpty()) {
                    int uid = ((Number) XposedHelpers.callMethod(model, "j", anchorView.getContext())).intValue();
                    boolean pinned = (boolean) XposedHelpers.callStaticMethod(dCls, "D", item.packageName, uid);
                    if (pinned) {
                        XposedHelpers.callStaticMethod(dCls, "L", anchorView.getContext(), item.packageName, uid);
                        return;
                    }
                    boolean active = (boolean) XposedHelpers.callStaticMethod(dCls, "A", item.packageName, uid);
                    if (active) return;
                }
                Method launchMethod = XposedHelpers.findMethodExact(
                    model.getClass(), "n", View.class, Context.class);
                launchMethod.setAccessible(true);
                launchMethod.invoke(model, anchorView, anchorView.getContext());
            }
        } catch (Throwable t) {
            HookLog.error("sidebarExpandLaunchShortcut", t);
        }
    }

    public boolean openEditActivity(Context context) {
        if (context == null) return false;
        try {
            Intent intent = new Intent();
            intent.setClassName(context.getPackageName(), "com.miui.dock.edit.DockAppEditActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable t) {
            HookLog.error("sidebarExpandOpenEdit", t);
            return false;
        }
    }

    private Snapshot buildSnapshot(Snapshot previous) {
        PinnedSet pinned = SidebarAllAppsModel.parsePinnedEntries(loadPinnedStrings());
        Set<String> allowed = loadFreeformAllowedPackages();
        Map<Integer, List<String>> hidden = loadHiddenPackagesMap();
        long now = android.os.SystemClock.uptimeMillis();
        if (previous != null && !previous.apps.isEmpty() && now - lastScanMs < 30_000L
                && allowed.equals(lastAllowed) && hidden.equals(lastHidden)) {
            List<AppKey> recent = loadRecentOrder(previous.recentOrder);
            if (pinned.appKeys.equals(previous.pinnedSet.appKeys)
                    && pinned.shortcutIds.equals(previous.pinnedSet.shortcutIds)
                    && pinned.shortcutTitles.equals(previous.pinnedSet.shortcutTitles)
                    && recent.equals(previous.recentOrder) && !previous.shortcuts.isEmpty()) {
                return previous;
            }
            return new Snapshot(pinned, previous.apps, recent,
                previous.shortcuts.isEmpty() ? loadQuickShortcuts() : previous.shortcuts);
        }
        Snapshot result = new Snapshot(pinned, loadLaunchableFreeformApps(allowed, hidden),
            loadRecentOrder(null), loadQuickShortcuts());
        lastScanMs = now;
        lastAllowed = allowed;
        lastHidden = new HashMap<>();
        hidden.forEach((user, packages) -> lastHidden.put(user, packages == null ? null : new ArrayList<>(packages)));
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<String> loadPinnedStrings() {
        try {
            Class<?> s2b = XposedHelpers.findClassIfExists("S2.b", hostLoader);
            if (s2b != null) {
                Object raw = XposedHelpers.callStaticMethod(s2b, "q");
                if (raw instanceof List<?> list) {
                    List<String> out = new ArrayList<>(list.size());
                    for (Object entry : list) {
                        if (entry != null) out.add(entry.toString());
                    }
                    return out;
                }
            }
        } catch (Throwable t) {
            HookLog.error("sidebarCatalogPinned", t);
        }
        return Collections.emptyList();
    }

    private Set<String> loadFreeformAllowedPackages() {
        Set<String> out = new HashSet<>();
        try {
            Class<?> n3b = XposedHelpers.findClassIfExists("N3.b", hostLoader);
            if (n3b != null) {
                Object raw = XposedHelpers.callStaticMethod(n3b, "q", appContext);
                if (raw instanceof List<?> list) {
                    for (Object item : list) {
                        if (item != null) out.add(item.toString());
                    }
                }
            }
        } catch (Throwable t) {
            HookLog.error("sidebarCatalogFreeformList", t);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<Integer, List<String>> loadHiddenPackagesMap() {
        try {
            Class<?> n2v = XposedHelpers.findClassIfExists("N2.v", hostLoader);
            if (n2v != null) {
                Object raw = XposedHelpers.callStaticMethod(n2v, "i", appContext);
                if (raw instanceof Map<?, ?> map) {
                    return (Map<Integer, List<String>>) map;
                }
            }
        } catch (Throwable ignored) {
        }
        return Collections.emptyMap();
    }

    private List<AppItem> loadLaunchableFreeformApps(
            Set<String> freeformAllowed, Map<Integer, List<String>> hiddenMap) {
        List<AppItem> result = new ArrayList<>();
        Set<AppKey> seen = new HashSet<>();
        String selfPkg = appContext.getPackageName();
        try {
            LauncherApps launcherApps = appContext.getSystemService(LauncherApps.class);
            UserManager userManager = appContext.getSystemService(UserManager.class);
            if (launcherApps != null && userManager != null) {
                List<UserHandle> profiles = userManager.getUserProfiles();
                if (profiles != null) {
                    for (UserHandle profile : profiles) {
                        int userId = extractUserId(profile);
                        List<String> hidden = hiddenMap != null ? hiddenMap.get(userId) : null;
                        List<LauncherActivityInfo> activities = launcherApps.getActivityList(null, profile);
                        if (activities == null) continue;
                        for (LauncherActivityInfo info : activities) {
                            ComponentName cn = info.getComponentName();
                            if (cn == null) continue;
                            String pkg = cn.getPackageName();
                            if (pkg.isEmpty() || pkg.equals(selfPkg)) continue;
                            if (!freeformAllowed.isEmpty() && !freeformAllowed.contains(pkg)) continue;
                            if (hidden != null && hidden.contains(pkg)) continue;
                            AppKey key = new AppKey(pkg, userId);
                            if (!seen.add(key)) continue;
                            CharSequence labelSeq = info.getLabel();
                            String label = labelSeq != null ? labelSeq.toString().trim() : pkg;
                            if (label.isEmpty()) label = pkg;
                            int uid = info.getApplicationInfo() != null ? info.getApplicationInfo().uid : userId * 100000;
                            result.add(new AppItem(pkg, cn.getClassName(), label, uid, userId));
                        }
                    }
                }
            }
        } catch (Throwable t) {
            HookLog.error("sidebarCatalogApps", t);
        }

        if (result.isEmpty()) {
            try {
                PackageManager pm = appContext.getPackageManager();
                Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolved = pm.queryIntentActivities(main, 0);
                List<String> hidden = hiddenMap != null ? hiddenMap.get(0) : null;
                for (ResolveInfo ri : resolved) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.isEmpty() || pkg.equals(selfPkg)) continue;
                    if (!freeformAllowed.isEmpty() && !freeformAllowed.contains(pkg)) continue;
                    if (hidden != null && hidden.contains(pkg)) continue;
                    AppKey key = new AppKey(pkg, 0);
                    if (!seen.add(key)) continue;
                    CharSequence labelSeq = ri.loadLabel(pm);
                    String label = labelSeq != null ? labelSeq.toString().trim() : pkg;
                    int uid = ri.activityInfo.applicationInfo != null ? ri.activityInfo.applicationInfo.uid : 0;
                    result.add(new AppItem(pkg, ri.activityInfo.name, label, uid, 0));
                }
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    @SuppressWarnings("deprecation")
    private List<AppKey> loadRecentOrder(List<AppKey> fallback) {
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
                        int userId = 0;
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

        if (fallback != null) {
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
                    stats.sort(Comparator.comparingLong(UsageStats::getLastTimeUsed).reversed());
                    for (UsageStats stat : stats) {
                        if (stat == null || stat.getLastTimeUsed() <= 0L) continue;
                        String pkg = stat.getPackageName();
                        if (pkg == null || pkg.isEmpty()) continue;
                        AppKey key = new AppKey(pkg, 0);
                        if (seen.add(key)) out.add(key);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private List<ShortcutItem> loadQuickShortcuts() {
        List<ShortcutItem> out = new ArrayList<>();
        try {
            Class<?> repoCls = XposedHelpers.findClassIfExists("L2.f", hostLoader);
            Class<?> liveDataCls = XposedHelpers.findClassIfExists("androidx.lifecycle.C", hostLoader);
            if (repoCls == null || liveDataCls == null) return out;
            Object repo = XposedHelpers.callStaticMethod(repoCls, "b");
            if (repo == null) return out;
            Object liveData = liveDataCls.getConstructor().newInstance();
            XposedHelpers.callMethod(repo, "c", liveData);
            Object rawList = XposedHelpers.getObjectField(repo, "b");
            if (!(rawList instanceof List<?> list)) return out;
            for (Object model : list) {
                if (model == null) continue;
                Object info = XposedHelpers.callMethod(model, "h");
                if (info == null) continue;
                String id = asString(XposedHelpers.getObjectField(info, "a"));
                String iconUri = asString(XposedHelpers.getObjectField(info, "b"));
                String name = asString(XposedHelpers.getObjectField(info, "c"));
                String title = asString(XposedHelpers.getObjectField(info, "d"));
                String pkg = asString(XposedHelpers.getObjectField(info, "g"));
                String displayTitle = !title.isEmpty() ? title : name;
                if (displayTitle.isEmpty()) continue;
                ShortcutItem item = new ShortcutItem(id, displayTitle, pkg, iconUri, model);
                if (shortcutIcons.get(pkg) == null) {
                    shortcutIcons.put(pkg, loadFallbackShortcutDrawable(item, 0xFF3E4450));
                }
                out.add(item);
            }
        } catch (Throwable t) {
            HookLog.error("sidebarCatalogShortcuts", t);
        }
        return out;
    }

    private Drawable loadAppIconSync(AppItem item) {
        try {
            Class<?> u2i = XposedHelpers.findClassIfExists("U2.i", hostLoader);
            if (u2i != null) {
                Object d = XposedHelpers.callStaticMethod(u2i, "d", item.packageName, item.uid);
                if (d instanceof Drawable drawable) return drawable;
            }
        } catch (Throwable ignored) {
        }
        try {
            PackageManager pm = appContext.getPackageManager();
            Drawable raw = pm.getApplicationIcon(item.packageName);
            UserHandle userHandle = UserHandle.getUserHandleForUid(item.uid);
            return pm.getUserBadgedIcon(raw, userHandle);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Drawable loadFallbackShortcutDrawable(ShortcutItem item, int defaultBgColor) {
        if (!item.packageName.isEmpty()) {
            try {
                return appContext.getPackageManager().getApplicationIcon(item.packageName);
            } catch (Throwable ignored) {
            }
        }
        int sz = 96;
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(defaultBgColor);
        return new BitmapDrawable(appContext.getResources(), bmp);
    }

    private boolean isGlobalCommonFlag() {
        try {
            Class<?> commonA = XposedHelpers.findClassIfExists("com.miui.common.a", hostLoader);
            if (commonA != null) {
                return (boolean) XposedHelpers.callStaticMethod(commonA, "d");
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void launchFallbackFreeform(AppItem item) {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            intent.setPackage(item.packageName);
            if (!item.activityName.isEmpty()) {
                intent.setComponent(new ComponentName(item.packageName, item.activityName));
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    private static int extractUserId(UserHandle profile) {
        if (profile == null) return 0;
        try {
            return ((Number) XposedHelpers.callMethod(profile, "getIdentifier")).intValue();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String asString(Object obj) {
        return obj != null ? obj.toString() : "";
    }
}
