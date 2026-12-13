package io.github.hypernova.feature.sidebar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Shared pure-Java codec and ordering helpers for pinned corner-wheel favorites,
 * used by both com.miui.home (CornerAppCatalog) and HYPERNOVA UI (CornerFavoritesActivity).
 */
public final class CornerFavoritesCodec {
    public static final String FAVORITES_KEY = "corner_wheel_favorites";
    public static final String FAVORITES_TS_KEY = "corner_wheel_favorites_ts";
    public static final String SECURE_FAVORITES_SETTING = "hypernova_corner_wheel_favorites";

    public static final class Snapshot {
        public final long timestamp;
        public final List<String> packages;

        public Snapshot(long timestamp, List<String> packages) {
            this.timestamp = Math.max(0L, timestamp);
            this.packages = packages != null ? Collections.unmodifiableList(new ArrayList<>(packages)) : List.of();
        }
    }

    private CornerFavoritesCodec() { }

    public static String encodeJsonArray(List<String> packages) {
        JSONArray array = new JSONArray();
        if (packages != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (String pkg : packages) {
                if (pkg != null && !pkg.isEmpty() && seen.add(pkg)) {
                    array.put(pkg);
                }
            }
        }
        return array.toString();
    }

    public static List<String> decodeJsonArray(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray array = new JSONArray(raw);
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < array.length(); i++) {
                String pkg = array.optString(i, "");
                if (!pkg.isEmpty() && seen.add(pkg)) out.add(pkg);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static String encodeTimestampedPayload(long timestamp, List<String> packages) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("ts", Math.max(0L, timestamp));
            obj.put("apps", new JSONArray(encodeJsonArray(packages)));
            return obj.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static Snapshot decodeTimestampedPayload(String raw) {
        if (raw == null || raw.isEmpty()) return new Snapshot(0L, List.of());
        try {
            JSONObject obj = new JSONObject(raw);
            long ts = Math.max(0L, obj.optLong("ts", 0L));
            JSONArray array = obj.optJSONArray("apps");
            List<String> out = new ArrayList<>();
            if (array != null) {
                Set<String> seen = new LinkedHashSet<>();
                for (int i = 0; i < array.length(); i++) {
                    String pkg = array.optString(i, "");
                    if (!pkg.isEmpty() && seen.add(pkg)) out.add(pkg);
                }
            }
            return new Snapshot(ts, out);
        } catch (Throwable ignored) {
            return new Snapshot(0L, List.of());
        }
    }

    public static Snapshot chooseLatest(
            long firstTs, List<String> firstList, long secondTs, List<String> secondList) {
        if (secondTs > firstTs) {
            return new Snapshot(secondTs, secondList);
        }
        if (firstTs > 0L) {
            return new Snapshot(firstTs, firstList);
        }
        return (secondList != null && !secondList.isEmpty())
            ? new Snapshot(secondTs, secondList)
            : new Snapshot(firstTs, firstList);
    }

    /** Appends at tail when added so earlier favorites stay on top/front, and removes when unfavorited. */
    public static boolean toggleInList(List<String> favorites, String packageName) {
        if (favorites == null || packageName == null || packageName.isEmpty()) return false;
        if (favorites.remove(packageName)) {
            return false;
        }
        favorites.add(packageName);
        return true;
    }

    public static void moveInList(List<String> favorites, int fromIndex, int toIndex) {
        if (favorites == null || fromIndex < 0 || toIndex < 0
                || fromIndex >= favorites.size() || toIndex >= favorites.size()
                || fromIndex == toIndex) {
            return;
        }
        String item = favorites.remove(fromIndex);
        favorites.add(toIndex, item);
    }
}
