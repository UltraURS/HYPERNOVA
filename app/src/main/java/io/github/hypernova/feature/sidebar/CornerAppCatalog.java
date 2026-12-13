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
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.hook.HookLog;
import java.lang.reflect.Method;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;

/**
 * Loads launchable freeform apps, persists pinned favorites in host preferences,
 * renders icon bitmaps off-thread, and launches selected apps into HyperOS freeform windows.
 */
public final class CornerAppCatalog {
    private static final String PREFS_NAME = "hypernova_corner_wheel";
    private static final String KEY_FAVORITES = "favorites_json";
    private static final String SELF_PACKAGE = "io.github.hypernova";
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static final int MIUI_FLAG_FREEFORM = 4;
    private static final float ICON_RENDER_DP = 52f;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hypernova-corner-wheel");
        t.setDaemon(true);
        return t;
    });
    private final ConcurrentHashMap<String, Bitmap> iconBitmaps = new ConcurrentHashMap<>();
    private final Object lock = new Object();

    private final List<String> favoritePackages = new ArrayList<>();
    private volatile List<AppEntry> cachedEntries = new ArrayList<>();
    private volatile boolean loading;
    private volatile boolean loadedOnce;
    private volatile boolean receiverRegistered;

    public CornerAppCatalog(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        synchronized (lock) {
            loadFavoritesLocked();
        }
        registerPackageWatcher();
    }

    public void preloadAsync() {
        refreshAsync(null);
    }

    public void refreshAsync(Runnable onReadyUi) {
        if (loading) return;
        loading = true;
        executor.execute(() -> {
            try {
                List<AppEntry> built = loadAndRankEntries();
                cachedEntries = built;
                loadedOnce = true;
                if (onReadyUi != null) {
                    appContext.getMainExecutor().execute(onReadyUi);
                }
            } catch (Throwable t) {
                HookLog.error("cornerWheelCatalog", t);
            } finally {
                loading = false;
            }
        });
    }

    public List<AppEntry> snapshotOrTriggerLoad(Runnable onReadyUi) {
        List<AppEntry> current = cachedEntries;
        if (!loadedOnce && !loading) {
            refreshAsync(onReadyUi);
        }
        return current;
    }

    public Bitmap iconFor(AppEntry entry) {
        if (entry == null) return null;
        return iconBitmaps.get(iconKey(entry.packageName, entry.activityName));
    }

    public boolean toggleFavorite(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        boolean nowFavorited;
        synchronized (lock) {
            if (favoritePackages.contains(packageName)) {
                favoritePackages.remove(packageName);
                nowFavorited = false;
            } else {
                favoritePackages.add(packageName);
                nowFavorited = true;
            }
            saveFavoritesLocked();
            rebuildCachedOrderingLocked();
        }
        return nowFavorited;
    }

    public void launchFreeform(AppEntry entry) {
        if (entry == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            ComponentName component = new ComponentName(entry.packageName, entry.activityName);
            intent.setComponent(component);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

            Bundle optionsBundle = buildFreeformOptionsBundle(appContext, component);
            if (optionsBundle != null) {
                appContext.startActivity(intent, optionsBundle);
            } else {
                appContext.startActivity(intent);
            }
        } catch (Throwable t) {
            HookLog.error("cornerWheelLaunch", t);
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
            }, filter, Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable ignored) {
        }
    }

    private List<AppEntry> loadAndRankEntries() {
        PackageManager pm = appContext.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L));

        Set<String> blacklist = queryFreeformBlacklist();
        Map<String, ResolveInfo> byPackage = new LinkedHashMap<>();
        String hostPkg = appContext.getPackageName();
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (pkg == null || pkg.equals(hostPkg) || pkg.equals(SELF_PACKAGE)) continue;
            if (blacklist.contains(pkg)) continue;
            if (!byPackage.containsKey(pkg)) {
                byPackage.put(pkg, info);
            }
        }

        int iconSizePx = Math.max(48, Math.round(ICON_RENDER_DP * appContext.getResources().getDisplayMetrics().density));
        Map<String, RawApp> rawByPackage = new HashMap<>(byPackage.size());
        for (Map.Entry<String, ResolveInfo> pair : byPackage.entrySet()) {
            ResolveInfo info = pair.getValue();
            String pkg = pair.getKey();
            String activity = info.activityInfo.name;
            CharSequence cs = info.loadLabel(pm);
            String label = cs != null ? cs.toString().trim() : pkg;
            if (label.isEmpty()) label = pkg;

            String key = iconKey(pkg, activity);
            if (!iconBitmaps.containsKey(key)) {
                Bitmap bmp = renderBitmap(info.loadIcon(pm), iconSizePx);
                if (bmp != null) iconBitmaps.put(key, bmp);
            }
            rawByPackage.put(pkg, new RawApp(pkg, activity, label));
        }

        List<String> suggestions = queryFreeformSuggestions();
        synchronized (lock) {
            return orderEntriesLocked(rawByPackage, suggestions);
        }
    }

    private void rebuildCachedOrderingLocked() {
        List<AppEntry> previous = cachedEntries;
        if (previous.isEmpty()) return;
        Map<String, RawApp> rawByPackage = new HashMap<>(previous.size());
        for (AppEntry entry : previous) {
            rawByPackage.put(entry.packageName, new RawApp(entry.packageName, entry.activityName, entry.label));
        }
        cachedEntries = orderEntriesLocked(rawByPackage, queryFreeformSuggestions());
    }

    private List<AppEntry> orderEntriesLocked(Map<String, RawApp> rawByPackage, List<String> suggestions) {
        List<AppEntry> ordered = new ArrayList<>(rawByPackage.size());
        Set<String> seen = new HashSet<>();

        for (String favPkg : favoritePackages) {
            RawApp raw = rawByPackage.get(favPkg);
            if (raw != null && seen.add(favPkg)) {
                ordered.add(new AppEntry(raw.packageName, raw.activityName, raw.label, true));
            }
        }
        for (String suggestedPkg : suggestions) {
            RawApp raw = rawByPackage.get(suggestedPkg);
            if (raw != null && seen.add(suggestedPkg)) {
                ordered.add(new AppEntry(raw.packageName, raw.activityName, raw.label, false));
            }
        }

        List<RawApp> remaining = new ArrayList<>();
        for (RawApp raw : rawByPackage.values()) {
            if (seen.add(raw.packageName)) remaining.add(raw);
        }
        Collator collator = Collator.getInstance(Locale.getDefault());
        remaining.sort((a, b) -> collator.compare(a.label, b.label));
        for (RawApp raw : remaining) {
            ordered.add(new AppEntry(raw.packageName, raw.activityName, raw.label, false));
        }
        return ordered;
    }

    private void loadFavoritesLocked() {
        favoritePackages.clear();
        String raw = prefs.getString(KEY_FAVORITES, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            Set<String> dedup = new LinkedHashSet<>();
            for (int i = 0; i < array.length(); i++) {
                String pkg = array.optString(i, "");
                if (!pkg.isEmpty() && dedup.add(pkg)) favoritePackages.add(pkg);
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveFavoritesLocked() {
        JSONArray array = new JSONArray();
        for (String pkg : favoritePackages) array.put(pkg);
        prefs.edit().putString(KEY_FAVORITES, array.toString()).apply();
    }

    private Set<String> queryFreeformBlacklist() {
        Set<String> out = new HashSet<>();
        queryMultiWindowStrings("getFreeformBlackList", out);
        return out;
    }

    private List<String> queryFreeformSuggestions() {
        List<String> out = new ArrayList<>();
        queryMultiWindowStrings("getFreeformSuggestionList", out);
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
    private static Bundle buildFreeformOptionsBundle(Context context, ComponentName component) {
        ActivityOptions options = null;
        try {
            Class<?> mmw = Class.forName("android.util.MiuiMultiWindowUtils");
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
        if (drawable == null) return null;
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, sizePx, sizePx);
        drawable.draw(canvas);
        return bitmap;
    }

    private static String iconKey(String pkg, String activity) {
        return pkg + "/" + activity;
    }

    private static final class RawApp {
        final String packageName;
        final String activityName;
        final String label;

        RawApp(String packageName, String activityName, String label) {
            this.packageName = packageName;
            this.activityName = activityName;
            this.label = label;
        }
    }
}
