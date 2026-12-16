package io.github.hypernova.feature.sidebar;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java data model, pinning filter, section builder, and cyclic mode state machine
 * for the expanded native HyperOS sidebar ("侧边栏拓展").
 */
public final class SidebarAllAppsModel {
    public static final int MAX_RECOMMENDED_APPS = 6;

    public enum Mode {
        PURE_SIDEBAR,
        TOOLBOX,
        ALL_APPS
    }

    public enum ButtonIcon {
        ALL_APPS,
        TOOLBOX,
        COLLAPSE
    }

    public static final class AppKey {
        public final String packageName;
        public final int userId;

        public AppKey(String packageName, int userId) {
            this.packageName = packageName != null ? packageName : "";
            this.userId = Math.max(0, userId);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof AppKey other)) return false;
            return userId == other.userId && Objects.equals(packageName, other.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(packageName, userId);
        }
    }

    public static final class PinnedSet {
        public final Set<AppKey> appKeys = new HashSet<>();
        public final Set<String> shortcutIds = new HashSet<>();
        public final Set<String> shortcutTitles = new HashSet<>();

        public boolean isAppPinned(String packageName, int userId) {
            return appKeys.contains(new AppKey(packageName, userId));
        }

        public boolean isShortcutPinned(String id, String packageName, String title) {
            if (id != null && !id.isEmpty() && shortcutIds.contains(id)) return true;
            if (title != null && !title.isEmpty() && packageName != null && !packageName.isEmpty()) {
                return shortcutTitles.contains(packageName + "|" + title);
            }
            return false;
        }
    }

    public static final class AppItem {
        public final String packageName;
        public final String activityName;
        public final String label;
        public final int uid;
        public final int userId;

        public AppItem(String packageName, String activityName, String label, int uid, int userId) {
            this.packageName = packageName != null ? packageName : "";
            this.activityName = activityName != null ? activityName : "";
            this.label = label != null ? label : this.packageName;
            this.uid = uid;
            this.userId = Math.max(0, userId);
        }

        public AppKey key() {
            return new AppKey(packageName, userId);
        }
    }

    public static final class ShortcutItem {
        public final String id;
        public final String title;
        public final String packageName;
        public final String iconUri;
        public final Object nativeModel;

        public ShortcutItem(
                String id, String title, String packageName, String iconUri, Object nativeModel) {
            this.id = id != null ? id : "";
            this.title = title != null ? title : "";
            this.packageName = packageName != null ? packageName : "";
            this.iconUri = iconUri != null ? iconUri : "";
            this.nativeModel = nativeModel;
        }
    }

    public static final class LayoutSections {
        public final boolean searching;
        public final List<AppItem> recommendedApps;
        public final List<ShortcutItem> quickFunctions;
        public final List<AppItem> allApps;
        private final List<AppItem> sortedApps;

        private LayoutSections(
                boolean searching,
                List<AppItem> recommendedApps,
                List<ShortcutItem> quickFunctions,
                List<AppItem> allApps,
                List<AppItem> sortedApps) {
            this.searching = searching;
            this.recommendedApps = Collections.unmodifiableList(recommendedApps);
            this.quickFunctions = Collections.unmodifiableList(quickFunctions);
            this.allApps = Collections.unmodifiableList(allApps);
            this.sortedApps = sortedApps;
        }

        public LayoutSections filter(String query) {
            String needle = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
            if (needle.isEmpty()) return this;
            List<AppItem> apps = new ArrayList<>();
            for (AppItem app : sortedApps) {
                if (matchesQuery(app.label, app.packageName, needle)) apps.add(app);
            }
            List<ShortcutItem> shortcuts = new ArrayList<>();
            for (ShortcutItem item : quickFunctions) {
                if (matchesQuery(item.title, item.packageName, needle)) shortcuts.add(item);
            }
            return new LayoutSections(true, Collections.emptyList(), shortcuts, apps, apps);
        }

        public boolean isEmpty() {
            return recommendedApps.isEmpty() && quickFunctions.isEmpty() && allApps.isEmpty();
        }
    }

    private SidebarAllAppsModel() { }

    public static Mode initialMode(boolean hasToolbox) {
        return hasToolbox ? Mode.TOOLBOX : Mode.PURE_SIDEBAR;
    }

    public static Mode nextMode(Mode current, boolean hasToolbox) {
        if (current == null) return initialMode(hasToolbox);
        if (hasToolbox) {
            return switch (current) {
                case TOOLBOX -> Mode.ALL_APPS;
                case ALL_APPS -> Mode.PURE_SIDEBAR;
                case PURE_SIDEBAR -> Mode.TOOLBOX;
            };
        }
        return current == Mode.ALL_APPS ? Mode.PURE_SIDEBAR : Mode.ALL_APPS;
    }

    public static ButtonIcon buttonIconFor(Mode mode, boolean hasToolbox) {
        if (mode == Mode.ALL_APPS) return ButtonIcon.COLLAPSE;
        if (hasToolbox && mode == Mode.PURE_SIDEBAR) return ButtonIcon.TOOLBOX;
        return ButtonIcon.ALL_APPS;
    }

    public static String buttonContentDescription(ButtonIcon icon) {
        if (icon == null) return "全部应用";
        return switch (icon) {
            case ALL_APPS -> "全部应用";
            case TOOLBOX -> "工具箱";
            case COLLAPSE -> "收起";
        };
    }

    public static PinnedSet parsePinnedEntries(List<String> rawEntries) {
        PinnedSet pinned = new PinnedSet();
        if (rawEntries == null || rawEntries.isEmpty()) return pinned;
        for (String raw : rawEntries) {
            if (raw == null) continue;
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("{")) {
                String id = extractJsonField(trimmed, "id");
                String pkg = extractJsonField(trimmed, "packageName");
                String title = extractJsonField(trimmed, "title");
                if (title.isEmpty()) title = extractJsonField(trimmed, "name");
                if (!id.isEmpty()) pinned.shortcutIds.add(id);
                if (!pkg.isEmpty() && !title.isEmpty()) {
                    pinned.shortcutTitles.add(pkg + "|" + title);
                }
                continue;
            }
            String[] parts = trimmed.split(",");
            if (parts.length == 0) continue;
            String pkg = parts[0].trim();
            if (pkg.isEmpty()) continue;
            int userId = 0;
            if (parts.length >= 2) {
                String last = parts[parts.length - 1].trim();
                try {
                    int uid = Integer.parseInt(last);
                    userId = uid >= 0 ? uid / 100000 : 0;
                } catch (NumberFormatException ignored) {
                }
            }
            pinned.appKeys.add(new AppKey(pkg, userId));
        }
        return pinned;
    }

    public static LayoutSections buildSections(
            List<AppItem> rawApps,
            List<AppKey> recentOrder,
            List<ShortcutItem> rawShortcuts,
            PinnedSet pinnedSet,
            String query) {
        PinnedSet pinned = pinnedSet != null ? pinnedSet : new PinnedSet();
        Map<AppKey, AppItem> unpinnedByKey = new HashMap<>();
        List<AppItem> unpinnedApps = new ArrayList<>();
        if (rawApps != null) {
            for (AppItem app : rawApps) {
                if (app == null || app.packageName.isEmpty()) continue;
                if (pinned.isAppPinned(app.packageName, app.userId)) continue;
                AppKey key = app.key();
                if (!unpinnedByKey.containsKey(key)) {
                    unpinnedByKey.put(key, app);
                    unpinnedApps.add(app);
                }
            }
        }

        List<ShortcutItem> shortcuts = new ArrayList<>();
        if (rawShortcuts != null) {
            Set<String> seenIds = new HashSet<>();
            for (ShortcutItem item : rawShortcuts) {
                if (item == null || item.title.isEmpty()) continue;
                if (pinned.isShortcutPinned(item.id, item.packageName, item.title)) continue;
                String dedupKey = item.id.isEmpty() ? (item.packageName + "|" + item.title) : item.id;
                if (!seenIds.add(dedupKey)) continue;
                shortcuts.add(item);
            }
        }

        Collator collator = Collator.getInstance(Locale.CHINA);
        collator.setStrength(Collator.SECONDARY);
        Comparator<AppItem> byName = (a, b) -> {
            int cmp = collator.compare(a.label, b.label);
            if (cmp != 0) return cmp;
            cmp = a.packageName.compareToIgnoreCase(b.packageName);
            return cmp != 0 ? cmp : Integer.compare(a.userId, b.userId);
        };

        unpinnedApps.sort(byName);
        List<AppItem> recommended = new ArrayList<>(MAX_RECOMMENDED_APPS);
        Set<AppKey> recommendedKeys = new HashSet<>();
        if (recentOrder != null) {
            for (AppKey key : recentOrder) {
                if (recommended.size() >= MAX_RECOMMENDED_APPS) break;
                if (key == null) continue;
                AppItem candidate = unpinnedByKey.get(key);
                if (candidate != null && recommendedKeys.add(key)) {
                    recommended.add(candidate);
                }
            }
        }

        List<AppItem> remainingApps = new ArrayList<>(unpinnedApps.size());
        for (AppItem app : unpinnedApps) {
            if (!recommendedKeys.contains(app.key())) {
                remainingApps.add(app);
            }
        }
        return new LayoutSections(false, recommended, shortcuts, remainingApps, unpinnedApps).filter(query);
    }

    private static boolean matchesQuery(String label, String packageName, String lowerNeedle) {
        if (label != null && label.toLowerCase(Locale.ROOT).contains(lowerNeedle)) return true;
        return packageName != null && packageName.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    static String extractJsonField(String json, String fieldName) {
        if (json == null || fieldName == null) return "";
        String token = "\"" + fieldName + "\"";
        int idx = json.indexOf(token);
        if (idx < 0) return "";
        int colon = json.indexOf(':', idx + token.length());
        if (colon < 0) return "";
        int len = json.length();
        int pos = colon + 1;
        while (pos < len && Character.isWhitespace(json.charAt(pos))) pos++;
        if (pos >= len || json.charAt(pos) != '"') return "";
        pos++;
        StringBuilder out = new StringBuilder();
        while (pos < len) {
            char ch = json.charAt(pos++);
            if (ch == '\\' && pos < len) {
                char esc = json.charAt(pos++);
                if (esc == 'u' && pos + 4 <= len) {
                    try {
                        out.append((char) Integer.parseInt(json.substring(pos, pos + 4), 16));
                        pos += 4;
                    } catch (NumberFormatException ignored) {
                    }
                } else {
                    out.append(esc);
                }
            } else if (ch == '"') {
                break;
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }
}
