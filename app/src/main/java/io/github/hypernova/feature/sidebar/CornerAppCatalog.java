package io.github.hypernova.feature.sidebar;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import io.github.hypernova.feature.sidebar.CornerFavoritesCodec.Snapshot;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppKey;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Method;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loads launchable freeform apps rapidly in two phases, syncs ordered favorites between
 * com.miui.home and module RemotePreferences off the UI thread, and launches freeform windows.
 */
public final class CornerAppCatalog {
    private static final String PREFS_NAME = "hypernova_corner_wheel";
    private static final String KEY_FAVORITES = "favorites_json";
    private static final String KEY_FAVORITES_TS = "favorites_ts";
    private static final String SELF_PACKAGE = "io.github.hypernova";
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static final int MIUI_FLAG_FREEFORM = 4;
    private static final float ICON_RENDER_DP = 52f;
    private static final int PRIORITY_ICON_BATCH = 26;

    private final Context appContext;
    private final SharedPreferences localPrefs;
    private final SharedPreferences remotePrefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hypernova-corner-wheel");
        t.setDaemon(true);
        return t;
    });
    private final ConcurrentHashMap<String, Bitmap> iconBitmaps = new ConcurrentHashMap<>();
    private final Set<String> inFlightIcons = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();

    private final List<String> favoritePackages = new ArrayList<>();
    private long favoritesTs;
    private final List<Runnable> pendingCallbacks = new ArrayList<>();
    private final ExecutorService recentExecutor = Executors.newSingleThreadExecutor(r ->
        new Thread(r, "hypernova-corner-recent"));
    private final int userId;
    private List<AppEntry> appsByName = List.of();
    private List<AppKey> recentOrder = List.of();
    private long lastHistoryMs;
    private boolean refreshingRecent;
    private Runnable onRecentReady;
    private volatile List<AppEntry> cachedEntries = new ArrayList<>();
    private volatile boolean loading;
    private volatile boolean loadedOnce;
    private volatile boolean receiverRegistered;
    private final SharedPreferences.OnSharedPreferenceChangeListener remoteListener =
        (sp, key) -> {
            if (CornerFavoritesCodec.FAVORITES_KEY.equals(key)
                    || CornerFavoritesCodec.FAVORITES_TS_KEY.equals(key)) {
                executor.execute(this::syncFromRemoteIfNewer);
            }
        };

    public CornerAppCatalog(Context context) {
        this(context, null);
    }

    public CornerAppCatalog(Context context, SharedPreferences remotePrefs) {
        this.appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.userId = RecentAppOrder.currentUserId(appContext);
        this.localPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.remotePrefs = remotePrefs;
        synchronized (lock) {
            loadInitialFavoritesLocked();
        }
        if (this.remotePrefs != null) {
            try {
                this.remotePrefs.registerOnSharedPreferenceChangeListener(remoteListener);
            } catch (Throwable ignored) {
            }
        }
        registerPackageWatcher();
    }

    public void preloadAsync() {
        refreshRecentAsync();
        refreshAsync(null);
    }

    // Start while the finger is still in the corner. Icon decoding must not delay this query.
    void refreshRecentAsync() {
        synchronized (lock) {
            if (refreshingRecent) return;
            refreshingRecent = true;
        }
        recentExecutor.execute(() -> {
            try {
                long now = SystemClock.uptimeMillis();
                boolean full = recentOrder.isEmpty() || now - lastHistoryMs >= 30_000L;
                List<AppKey> next = RecentAppOrder.load(appContext, full ? null : recentOrder);
                if (full) lastHistoryMs = now;
                synchronized (lock) {
                    if (!next.equals(recentOrder)) {
                        recentOrder = next;
                        rebuildCachedOrderingFastLocked();
                    }
                }
            } finally {
                Runnable callback;
                synchronized (lock) {
                    refreshingRecent = false;
                    callback = onRecentReady;
                    onRecentReady = null;
                }
                if (callback != null) appContext.getMainExecutor().execute(callback);
            }
        });
    }

    public void refreshAsync(Runnable onReadyUi) {
        boolean shouldStart;
        synchronized (lock) {
            if (onReadyUi != null) pendingCallbacks.add(onReadyUi);
            shouldStart = !loading;
            if (shouldStart) loading = true;
        }
        if (!shouldStart) return;

        executor.execute(() -> {
            try {
                syncFromRemoteIfNewer();
                loadEntriesAndIcons();
            } catch (Throwable t) {
                HookLog.error("cornerWheelCatalog", t);
            } finally {
                synchronized (lock) {
                    loading = false;
                }
                notifyUiCallbacks();
            }
        });
    }

    public List<AppEntry> snapshotOrTriggerLoad(Runnable onReadyUi) {
        syncFromRemoteFastCheck();
        List<AppEntry> current;
        synchronized (lock) {
            if (refreshingRecent && onReadyUi != null) onRecentReady = onReadyUi;
            current = cachedEntries;
        }
        if (!loadedOnce || current.isEmpty()) {
            refreshAsync(onReadyUi);
        }
        return current;
    }

    public Bitmap iconFor(AppEntry entry) {
        if (entry == null) return null;
        return iconBitmaps.get(iconKey(entry.packageName, entry.activityName));
    }

    public void requestIconIfMissing(AppEntry entry, Runnable onDecodedUi) {
        if (entry == null) return;
        String key = iconKey(entry.packageName, entry.activityName);
        if (iconBitmaps.containsKey(key) || !inFlightIcons.add(key)) return;
        executor.execute(() -> {
            try {
                PackageManager pm = appContext.getPackageManager();
                ComponentName cn = new ComponentName(entry.packageName, entry.activityName);
                Drawable drawable = null;
                try {
                    drawable = pm.getActivityIcon(cn);
                } catch (Throwable ignored) {
                }
                if (drawable == null) {
                    try {
                        drawable = pm.getApplicationIcon(entry.packageName);
                    } catch (Throwable ignored) {
                    }
                }
                Bitmap bmp = renderBitmap(drawable, targetIconSizePx());
                if (bmp != null) {
                    iconBitmaps.put(key, bmp);
                    if (onDecodedUi != null) {
                        appContext.getMainExecutor().execute(onDecodedUi);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                inFlightIcons.remove(key);
            }
        });
    }

    /** Updates favorite ordering immediately in memory (<1ms) and persists I/O + IPC off the UI thread. */
    public boolean toggleFavorite(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        boolean nowFavorited;
        final List<String> snapshotFavs;
        final long snapshotTs;
        synchronized (lock) {
            nowFavorited = CornerFavoritesCodec.toggleInList(favoritePackages, packageName);
            favoritesTs = Math.max(favoritesTs + 1L, System.currentTimeMillis());
            snapshotFavs = new ArrayList<>(favoritePackages);
            snapshotTs = favoritesTs;
            rebuildCachedOrderingFastLocked();
        }
        executor.execute(() -> persistFavoritesBackground(snapshotTs, snapshotFavs));
        return nowFavorited;
    }

    public void launchFreeform(AppEntry entry, CornerWheelModel wheel) {
        if (entry == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            ComponentName component = new ComponentName(entry.packageName, entry.activityName);
            intent.setComponent(component);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

            Bundle optionsBundle = buildFreeformOptionsBundle(appContext, component, wheel);
            if (optionsBundle != null) {
                appContext.startActivity(intent, optionsBundle);
            } else {
                appContext.startActivity(intent);
            }
        } catch (Throwable t) {
            HookLog.error("cornerWheelLaunch", t);
        }
    }

    private void loadInitialFavoritesLocked() {
        long localTs = localPrefs.getLong(KEY_FAVORITES_TS, 0L);
        List<String> localList = CornerFavoritesCodec.decodeJsonArray(localPrefs.getString(KEY_FAVORITES, "[]"));
        Snapshot chosen = new Snapshot(localTs, localList);
        if (remotePrefs != null) {
            try {
                long remoteTs = remotePrefs.getLong(CornerFavoritesCodec.FAVORITES_TS_KEY, 0L);
                List<String> remoteList = CornerFavoritesCodec.decodeJsonArray(
                    remotePrefs.getString(CornerFavoritesCodec.FAVORITES_KEY, ""));
                chosen = CornerFavoritesCodec.chooseLatest(chosen.timestamp, chosen.packages, remoteTs, remoteList);
            } catch (Throwable ignored) {
            }
        }
        favoritePackages.clear();
        favoritePackages.addAll(chosen.packages);
        favoritesTs = chosen.timestamp;
    }

    private void syncFromRemoteFastCheck() {
        if (remotePrefs == null) return;
        try {
            long remoteTs = remotePrefs.getLong(CornerFavoritesCodec.FAVORITES_TS_KEY, 0L);
            if (remoteTs <= favoritesTs) return;
            List<String> remoteList = CornerFavoritesCodec.decodeJsonArray(
                remotePrefs.getString(CornerFavoritesCodec.FAVORITES_KEY, ""));
            synchronized (lock) {
                if (remoteTs > favoritesTs) {
                    favoritePackages.clear();
                    favoritePackages.addAll(remoteList);
                    favoritesTs = remoteTs;
                    rebuildCachedOrderingFastLocked();
                }
            }
            List<String> copy = new ArrayList<>(remoteList);
            executor.execute(() -> persistLocalAndSecure(remoteTs, copy));
        } catch (Throwable ignored) {
        }
    }

    private void syncFromRemoteIfNewer() {
        if (remotePrefs == null) return;
        try {
            long remoteTs = remotePrefs.getLong(CornerFavoritesCodec.FAVORITES_TS_KEY, 0L);
            if (remoteTs <= favoritesTs) return;
            List<String> remoteList = CornerFavoritesCodec.decodeJsonArray(
                remotePrefs.getString(CornerFavoritesCodec.FAVORITES_KEY, ""));
            boolean updated = false;
            synchronized (lock) {
                if (remoteTs > favoritesTs) {
                    favoritePackages.clear();
                    favoritePackages.addAll(remoteList);
                    favoritesTs = remoteTs;
                    rebuildCachedOrderingFastLocked();
                    updated = true;
                }
            }
            if (updated) {
                persistLocalAndSecure(remoteTs, remoteList);
            }
        } catch (Throwable ignored) {
        }
    }

    private void persistFavoritesBackground(long ts, List<String> favs) {
        persistLocalAndSecure(ts, favs);
    }

    private void persistLocalAndSecure(long ts, List<String> favs) {
        try {
            String json = CornerFavoritesCodec.encodeJsonArray(favs);
            localPrefs.edit()
                .putString(KEY_FAVORITES, json)
                .putLong(KEY_FAVORITES_TS, ts)
                .apply();
        } catch (Throwable ignored) {
        }
        try {
            String payload = CornerFavoritesCodec.encodeTimestampedPayload(ts, favs);
            if (!payload.isEmpty()) {
                Settings.Secure.putString(
                    appContext.getContentResolver(),
                    CornerFavoritesCodec.SECURE_FAVORITES_SETTING,
                    payload);
            }
        } catch (Throwable ignored) {
        }
    }

    private void registerPackageWatcher() {
        if (receiverRegistered) return;
        receiverRegistered = true;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
            filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addDataScheme("package");
            appContext.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    refreshAsync(null);
                }
            }, filter, Context.RECEIVER_EXPORTED);
        } catch (Throwable ignored) {
        }
    }

    private void loadEntriesAndIcons() {
        PackageManager pm = appContext.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L));

        Set<String> blacklist = queryFreeformBlacklist();
        Map<String, ResolveInfo> byPackage = new LinkedHashMap<>();
        String hostPkg = appContext.getPackageName();
        for (ResolveInfo info : resolved) {
            if (info == null || info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (pkg == null || pkg.equals(hostPkg) || pkg.equals(SELF_PACKAGE)) continue;
            if (blacklist.contains(pkg)) continue;
            if (!byPackage.containsKey(pkg)) {
                byPackage.put(pkg, info);
            }
        }

        List<AppEntry> apps = new ArrayList<>(byPackage.size());
        for (Map.Entry<String, ResolveInfo> pair : byPackage.entrySet()) {
            ResolveInfo info = pair.getValue();
            String pkg = pair.getKey();
            apps.add(new AppEntry(pkg, info.activityInfo.name, safeLabel(pm, info, pkg), false));
        }
        Collator collator = Collator.getInstance(Locale.getDefault());
        apps.sort((a, b) -> {
            int byName = collator.compare(a.label, b.label);
            return byName != 0 ? byName : a.packageName.compareTo(b.packageName);
        });
        List<AppEntry> ordered;
        synchronized (lock) {
            appsByName = apps;
            rebuildCachedOrderingFastLocked();
            ordered = cachedEntries;
        }
        loadedOnce = true;
        notifyUiCallbacksKeepRegistered();

        int iconSizePx = targetIconSizePx();
        int decodedCount = 0;
        for (AppEntry entry : ordered) {
            String key = iconKey(entry.packageName, entry.activityName);
            if (!iconBitmaps.containsKey(key)) {
                ResolveInfo info = byPackage.get(entry.packageName);
                Bitmap bmp = decodeResolveIconSafe(pm, info, entry.packageName, iconSizePx);
                if (bmp != null) iconBitmaps.put(key, bmp);
            }
            decodedCount++;
            if (decodedCount == PRIORITY_ICON_BATCH) {
                notifyUiCallbacksKeepRegistered();
            }
        }
    }

    private Bitmap decodeResolveIconSafe(PackageManager pm, ResolveInfo info, String pkg, int sizePx) {
        try {
            Drawable drawable = info != null ? info.loadIcon(pm) : null;
            if (drawable == null) drawable = pm.getApplicationIcon(pkg);
            return renderBitmap(drawable, sizePx);
        } catch (Throwable firstError) {
            try {
                return renderBitmap(pm.getApplicationIcon(pkg), sizePx);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private int targetIconSizePx() {
        return Math.max(48, Math.round(ICON_RENDER_DP * appContext.getResources().getDisplayMetrics().density));
    }

    private static String safeLabel(PackageManager pm, ResolveInfo info, String fallbackPkg) {
        try {
            CharSequence cs = info.loadLabel(pm);
            String label = cs != null ? cs.toString().trim() : "";
            return label.isEmpty() ? fallbackPkg : label;
        } catch (Throwable ignored) {
            return fallbackPkg;
        }
    }

    private void notifyUiCallbacksKeepRegistered() {
        List<Runnable> snapshot;
        synchronized (lock) {
            if (pendingCallbacks.isEmpty()) return;
            snapshot = new ArrayList<>(pendingCallbacks);
        }
        dispatchCallbacks(snapshot);
    }

    private void notifyUiCallbacks() {
        List<Runnable> snapshot;
        synchronized (lock) {
            if (pendingCallbacks.isEmpty()) return;
            snapshot = new ArrayList<>(pendingCallbacks);
            pendingCallbacks.clear();
        }
        dispatchCallbacks(snapshot);
    }

    private void dispatchCallbacks(List<Runnable> callbacks) {
        for (Runnable r : callbacks) {
            try {
                appContext.getMainExecutor().execute(r);
            } catch (Throwable ignored) {
            }
        }
    }

    private void rebuildCachedOrderingFastLocked() {
        cachedEntries = CornerWheelModel.orderApps(appsByName, favoritePackages, recentOrder, userId);
    }

    private Set<String> queryFreeformBlacklist() {
        Set<String> out = new HashSet<>();
        queryMultiWindowStrings("getFreeformBlackList", out);
        return out;
    }

    @SuppressLint("PrivateApi")
    private void queryMultiWindowStrings(String methodName, Collection<String> out) {
        try {
            Class<?> mmw = Class.forName("android.util.MiuiMultiWindowUtils");
            Method m = mmw.getMethod(methodName, Context.class);
            Object res = m.invoke(null, appContext);
            if (res instanceof Collection<?>) {
                for (Object item : (Collection<?>) res) {
                    if (item != null) out.add(item.toString());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressLint("PrivateApi")
    private static ActivityOptions landscapeOptions(
            Class<?> mmw, Context context, String pkg, CornerWheelModel wheel) throws ReflectiveOperationException {
        // Match HyperOS's sidebar: position the visible (scaled) window, leaving the top unset.
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        ResolveInfo info = context.getPackageManager().resolveActivity(launcher, 0);
        boolean wide = info != null && (boolean) mmw.getMethod("isOrientationLandscape", int.class)
            .invoke(null, info.activityInfo.screenOrientation);
        if (!wide) {
            Object forced = Class.forName("android.util.MiuiMultiWindowAdapter")
                .getMethod("getForceLandscapeApplicationInSystem").invoke(null);
            wide = forced instanceof Collection<?> apps && apps.contains(pkg);
        }
        Rect bounds = (Rect) mmw.getMethod("getCustomFreeformRect",
            Context.class, int.class, int.class, boolean.class, String.class)
            .invoke(null, context, 0, 0, wide, pkg);
        float scale = (float) mmw.getMethod("getOriFreeformScale",
            Context.class, boolean.class, boolean.class, String.class).invoke(null, context, wide, true, pkg);
        int left = wheel.freeformLaunchLeft(Math.round(bounds.width() * scale));
        if (left < 0) return null;
        return (ActivityOptions) mmw.getMethod("getActivityOptions",
            Context.class, String.class, boolean.class, int.class, int.class)
            .invoke(null, context, pkg, true, left, -1);
    }

    @SuppressLint("PrivateApi")
    private static Bundle buildFreeformOptionsBundle(Context context, ComponentName component, CornerWheelModel wheel) {
        ActivityOptions options = null;
        try {
            Class<?> mmw = Class.forName("android.util.MiuiMultiWindowUtils");
            if (wheel.isLandscape()) {
                try {
                    ActivityOptions placed = landscapeOptions(mmw, context, component.getPackageName(), wheel);
                    if (placed != null) return placed.toBundle();
                } catch (Throwable t) {
                    HookLog.error("cornerWheelLandscapePlacement", t);
                }
            }
            try {
                Method m = mmw.getMethod("getActivityOptions", Context.class, String.class, boolean.class, boolean.class);
                Object res = m.invoke(null, context, component.getPackageName(), true, false);
                if (res instanceof ActivityOptions) options = (ActivityOptions) res;
            } catch (NoSuchMethodException ignored) {
            }
            if (options == null) {
                try {
                    Method m = mmw.getMethod("getActivityOptions", Context.class, ComponentName.class);
                    Object res = m.invoke(null, context, component);
                    if (res instanceof ActivityOptions) options = (ActivityOptions) res;
                } catch (NoSuchMethodException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }

        if (options == null) {
            options = ActivityOptions.makeBasic();
            try {
                Method setMode = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
                setMode.invoke(options, WINDOWING_MODE_FREEFORM);
            } catch (Throwable ignored) {
            }
            try {
                Class<?> mmw = Class.forName("android.util.MiuiMultiWindowUtils");
                Method rectMethod = mmw.getMethod("getFreeformRect", Context.class);
                Object rectObj = rectMethod.invoke(null, context);
                if (rectObj instanceof Rect) options.setLaunchBounds((Rect) rectObj);
            } catch (Throwable ignored) {
            }
            try {
                Method setFlag = ActivityOptions.class.getMethod("setMiuiConfigFlag", int.class);
                setFlag.invoke(options, MIUI_FLAG_FREEFORM);
            } catch (Throwable ignored) {
            }
        }
        return options.toBundle();
    }

    private static Bitmap renderBitmap(Drawable drawable, int sizePx) {
        if (drawable == null || sizePx <= 0) return null;
        try {
            if (drawable instanceof BitmapDrawable bd) {
                Bitmap src = bd.getBitmap();
                if (src != null && !src.isRecycled()) {
                    if (src.getConfig() == Bitmap.Config.HARDWARE) {
                        Bitmap soft = src.copy(Bitmap.Config.ARGB_8888, false);
                        if (soft != null) {
                            if (soft.getWidth() == sizePx && soft.getHeight() == sizePx) return soft;
                            Bitmap scaled = Bitmap.createScaledBitmap(soft, sizePx, sizePx, true);
                            if (scaled != soft) soft.recycle();
                            return scaled;
                        }
                    } else if (src.getWidth() == sizePx && src.getHeight() == sizePx) {
                        return src;
                    }
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, sizePx, sizePx);
            drawable.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String iconKey(String pkg, String activity) {
        return pkg + "/" + activity;
    }

}
