package io.github.hypernova.feature.sidebar;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java geometry and interaction state machine for the compact quarter-ring corner wheel.
 * Coordinates outer/inner ring tracks, closed-loop edge scrolling, 1-second popups, and hit tests.
 */
public final class CornerWheelModel {
    public static final String SPEED_KEY = "corner_wheel_speed_tenths";
    public static final int MIN_SPEED_TENTHS = 1;
    public static final int MAX_SPEED_TENTHS = 20;
    public static final int DEFAULT_SPEED_TENTHS = 10;

    public enum ScrollZone { NONE, CLOCKWISE, COUNTERCLOCKWISE }

    public enum ReleaseAction { NONE, LAUNCH_APP, TOGGLE_FAVORITE }

    public static final class AppEntry {
        public final String packageName;
        public final String activityName;
        public final String label;
        public final boolean favorited;

        public AppEntry(String packageName, String activityName, String label, boolean favorited) {
            this.packageName = packageName;
            this.activityName = activityName;
            this.label = label;
            this.favorited = favorited;
        }
    }

    /** Slot indices increase clockwise on either side. The input is already sorted by label. */
    static List<AppEntry> orderApps(List<AppEntry> byName, List<String> favorites,
            List<SidebarAllAppsModel.AppKey> recent, int userId) {
        Map<String, AppEntry> remaining = new LinkedHashMap<>();
        for (AppEntry app : byName) remaining.putIfAbsent(app.packageName, app);
        List<AppEntry> ordered = new ArrayList<>(remaining.size());
        for (String pkg : favorites) {
            AppEntry app = remaining.remove(pkg);
            if (app != null) ordered.add(new AppEntry(pkg, app.activityName, app.label, true));
        }
        for (SidebarAllAppsModel.AppKey key : recent) {
            if (key.userId != userId) continue;
            AppEntry app = remaining.remove(key.packageName);
            if (app != null) ordered.add(app);
        }
        ordered.addAll(remaining.values());
        return ordered;
    }

    public static final class RectBounds {
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public RectBounds(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public boolean contains(float x, float y, float pad) {
            return x >= left - pad && x <= right + pad && y >= top - pad && y <= bottom + pad;
        }

        public float centerX() { return (left + right) * 0.5f; }
        public float centerY() { return (top + bottom) * 0.5f; }
        public float width() { return right - left; }
        public float height() { return bottom - top; }
    }

    public static final class VisibleSlot {
        public final int virtualSlot;
        public final AppEntry entry;
        public final float x;
        public final float y;
        public final float angleDeg;
        public final boolean outerTrack;
        public final float alpha;
        public final float scale;
        public final boolean hovered;

        VisibleSlot(
                int virtualSlot,
                AppEntry entry,
                float x,
                float y,
                float angleDeg,
                boolean outerTrack,
                float alpha,
                float scale,
                boolean hovered) {
            this.virtualSlot = virtualSlot;
            this.entry = entry;
            this.x = x;
            this.y = y;
            this.angleDeg = angleDeg;
            this.outerTrack = outerTrack;
            this.alpha = alpha;
            this.scale = scale;
            this.hovered = hovered;
        }
    }

    public static final class TickResult {
        public final boolean popupJustShown;
        public final boolean animates;

        TickResult(boolean popupJustShown, boolean animates) {
            this.popupJustShown = popupJustShown;
            this.animates = animates;
        }
    }

    public static final class ReleaseResult {
        public final ReleaseAction action;
        public final AppEntry entry;

        ReleaseResult(ReleaseAction action, AppEntry entry) {
            this.action = action;
            this.entry = entry;
        }
    }

    public static final int VISIBLE_SLOTS = 13;
    public static final float ARC_INSET_DEG = 6.5f;
    public static final float SLOT_STEP_DEG = (90f - 2f * ARC_INSET_DEG) / (VISIBLE_SLOTS - 1);
    public static final long HOVER_ACTION_MILLIS = 1000L;
    /** 1.0x angular velocity in slots/second (1.5x faster than 0.3.1 baseline). */
    public static final float BASE_SCROLL_SLOTS_PER_SEC = 9.6f;
    public static final float HOVER_SCALE = 1.20f;

    private static final float EDGE_ZONE_DP = 17f;
    private static final float ICON_SIZE_DP = 37f;
    private static final float ICON_HIT_RADIUS_DP = 22f;
    private static final float HOVER_HYSTERESIS_FACTOR = 1.15f;
    private static final float PILL_HEIGHT_DP = 36f;
    private static final float PILL_FAVORITE_WIDTH_DP = 88f;
    private static final float PILL_UNFAVORITE_WIDTH_DP = 110f;
    private static final float PILL_GAP_DP = 10f;
    private static final float SCREEN_MARGIN_DP = 8f;
    private static final float LABEL_WIDTH_DP = 128f;
    private static final float LABEL_HEIGHT_DP = 28f;

    private Corner corner = Corner.RIGHT;
    private int screenWidth;
    private int screenHeight;
    private float density = 1f;
    private float pivotX;
    private float pivotY;
    private float ringOuterRadius;
    private float ringInnerRadius;
    private float outerTrackRadius;
    private float innerTrackRadius;
    private float edgeZonePx;
    private float iconSizePx;
    private float iconHitRadiusPx;
    private float arcStartDeg;
    private float arcEndDeg;
    private int speedTenths = DEFAULT_SPEED_TENTHS;

    private final List<AppEntry> entries = new ArrayList<>();
    private boolean orderLocked;
    private float scrollSlot;
    private float pointerX;
    private float pointerY;
    private boolean hasPointer;
    private ScrollZone activeZone = ScrollZone.NONE;
    private int hoveredVirtualSlot = Integer.MIN_VALUE;
    private long hoverStartedAtMs;
    private boolean hoverPopupShown;
    private boolean hoverPopupFocused;
    private long lastTickMs;

    public static int clampSpeedTenths(int value) {
        return Math.max(MIN_SPEED_TENTHS, Math.min(MAX_SPEED_TENTHS, value));
    }

    public static float effectiveSlotsPerSec(int speedTenths) {
        return BASE_SCROLL_SLOTS_PER_SEC * (clampSpeedTenths(speedTenths) / 10f);
    }

    public void open(Corner corner, int screenWidth, int screenHeight, float density, List<AppEntry> items, long nowMs) {
        open(corner, screenWidth, screenHeight, density, items, nowMs, DEFAULT_SPEED_TENTHS);
    }

    public void open(
            Corner corner,
            int screenWidth,
            int screenHeight,
            float density,
            List<AppEntry> items,
            long nowMs,
            int speedTenths) {
        this.corner = corner != null ? corner : Corner.RIGHT;
        this.screenWidth = Math.max(1, screenWidth);
        this.screenHeight = Math.max(1, screenHeight);
        this.density = Math.max(0.5f, density);
        this.speedTenths = clampSpeedTenths(speedTenths);
        this.pivotX = this.corner == Corner.RIGHT ? this.screenWidth : 0f;
        this.pivotY = this.screenHeight;

        int shortSidePx = Math.min(this.screenWidth, this.screenHeight);
        float minOuter = 255f * this.density;
        float rawOuter = Math.min(shortSidePx * 0.72f, Math.max(minOuter, shortSidePx * 0.70f));
        this.ringOuterRadius = Math.min(this.screenHeight * 0.80f, Math.min(this.screenWidth * 0.80f, rawOuter));
        this.ringInnerRadius = this.ringOuterRadius * 0.50f;
        this.outerTrackRadius = this.ringOuterRadius * 0.87f;
        this.innerTrackRadius = this.ringOuterRadius * 0.675f;
        this.edgeZonePx = EDGE_ZONE_DP * this.density;
        this.iconSizePx = ICON_SIZE_DP * this.density;
        this.iconHitRadiusPx = ICON_HIT_RADIUS_DP * this.density;

        if (this.corner == Corner.RIGHT) {
            this.arcStartDeg = 180f + ARC_INSET_DEG;
            this.arcEndDeg = 270f - ARC_INSET_DEG;
        } else {
            this.arcStartDeg = 270f + ARC_INSET_DEG;
            this.arcEndDeg = 360f - ARC_INSET_DEG;
        }

        orderLocked = false;
        replaceEntries(items, true);
        this.hasPointer = false;
        this.activeZone = ScrollZone.NONE;
        this.hoveredVirtualSlot = Integer.MIN_VALUE;
        this.hoverStartedAtMs = 0L;
        this.hoverPopupShown = false;
        this.hoverPopupFocused = false;
        this.lastTickMs = nowMs;
    }

    /** Late recency results may populate an empty wheel, but must not move an acquired target. */
    boolean acceptNewOrder() {
        return entries.isEmpty() || !orderLocked;
    }

    /** Updates the app list without resetting scroll/hover while async icons finish loading. */
    public void replaceEntries(List<AppEntry> items, boolean resetScroll) {
        this.entries.clear();
        if (items != null) this.entries.addAll(items);
        if (resetScroll || !canRotate()) {
            this.scrollSlot = 0f;
        }
    }

    public boolean canRotate() {
        return entries.size() > VISIBLE_SLOTS;
    }

    public boolean updatePointer(float x, float y, long nowMs) {
        this.pointerX = x;
        this.pointerY = y;
        this.hasPointer = true;

        if (hoveredVirtualSlot != Integer.MIN_VALUE && hoverPopupShown) {
            RectBounds pill = currentActionPillRect();
            VisibleSlot hoveredSlot = findVisibleSlot(hoveredVirtualSlot);
            if (pill != null && pill.contains(x, y, 3f * density)) {
                boolean changed = !hoverPopupFocused || activeZone != ScrollZone.NONE;
                hoverPopupFocused = true;
                activeZone = ScrollZone.NONE;
                return changed;
            }
            if (hoveredSlot != null && isInPopupKeepAliveCorridor(hoveredSlot, pill, x, y)) {
                boolean changed = hoverPopupFocused || activeZone != ScrollZone.NONE;
                hoverPopupFocused = false;
                activeZone = ScrollZone.NONE;
                return changed;
            }
        }

        ScrollZone zone = hitTestScrollZone(x, y);
        if (zone != ScrollZone.NONE && canRotate()) {
            boolean changed = activeZone != zone
                || hoveredVirtualSlot != Integer.MIN_VALUE
                || hoverPopupShown
                || hoverPopupFocused;
            orderLocked = true;
            activeZone = zone;
            clearHover();
            return changed;
        }

        int prevHover = hoveredVirtualSlot;
        boolean prevPopup = hoverPopupShown;
        boolean prevFocus = hoverPopupFocused;
        ScrollZone prevZone = activeZone;
        activeZone = ScrollZone.NONE;
        hoverPopupFocused = false;

        int matched = findHoveredSlot(x, y, prevHover);
        if (matched != prevHover) {
            orderLocked = true;
            hoveredVirtualSlot = matched;
            hoverStartedAtMs = matched != Integer.MIN_VALUE ? nowMs : 0L;
            hoverPopupShown = false;
        }
        return prevZone != activeZone
            || hoveredVirtualSlot != prevHover
            || hoverPopupShown != prevPopup
            || hoverPopupFocused != prevFocus;
    }

    public TickResult tick(long nowMs) {
        if (lastTickMs <= 0L) lastTickMs = nowMs;
        long deltaMs = Math.max(0L, Math.min(100L, nowMs - lastTickMs));
        lastTickMs = nowMs;

        boolean scrolled = false;
        if (activeZone != ScrollZone.NONE && canRotate() && deltaMs > 0L) {
            float dir = activeZone == ScrollZone.CLOCKWISE ? 1f : -1f;
            scrollSlot += dir * effectiveSlotsPerSec(speedTenths) * (deltaMs / 1000f);
            float period = 2f * entries.size();
            if (scrollSlot >= period || scrollSlot <= -period) {
                scrollSlot = ((scrollSlot % period) + period) % period;
            }
            scrolled = true;
        }

        boolean popupJustShown = false;
        if (hoveredVirtualSlot != Integer.MIN_VALUE
                && activeZone == ScrollZone.NONE
                && !hoverPopupShown
                && nowMs - hoverStartedAtMs >= HOVER_ACTION_MILLIS) {
            hoverPopupShown = true;
            popupJustShown = true;
        }

        return new TickResult(popupJustShown, scrolled || popupJustShown);
    }

    public ReleaseResult resolveRelease() {
        if (entries.isEmpty()) return new ReleaseResult(ReleaseAction.NONE, null);
        if (hoveredVirtualSlot != Integer.MIN_VALUE) {
            AppEntry target = entryForVirtualSlot(hoveredVirtualSlot);
            if (hoverPopupShown && hoverPopupFocused) {
                return new ReleaseResult(ReleaseAction.TOGGLE_FAVORITE, target);
            }
            return new ReleaseResult(ReleaseAction.LAUNCH_APP, target);
        }
        return new ReleaseResult(ReleaseAction.NONE, null);
    }

    public List<VisibleSlot> visibleSlots() {
        if (entries.isEmpty()) return Collections.emptyList();
        int count = entries.size();
        int start = (int) Math.floor(scrollSlot) - 1;
        int end = Math.min(start + VISIBLE_SLOTS + 1, canRotate() ? Integer.MAX_VALUE : count - 1);
        if (!canRotate()) start = 0;

        List<VisibleSlot> out = new ArrayList<>(VISIBLE_SLOTS + 2);
        for (int u = start; u <= end; u++) {
            float angleDeg = slotAngleDeg(u);
            float alpha = slotAlpha(angleDeg);
            if (alpha <= 0.01f) continue;
            boolean outer = Math.floorMod(u, 2) == 0;
            float r = outer ? outerTrackRadius : innerTrackRadius;
            double rad = Math.toRadians(angleDeg);
            float x = (float) (pivotX + r * Math.cos(rad));
            float y = (float) (pivotY + r * Math.sin(rad));
            boolean hovered = u == hoveredVirtualSlot;
            float scale = hovered ? HOVER_SCALE : 1f;
            out.add(new VisibleSlot(u, entryForVirtualSlot(u), x, y, angleDeg, outer, alpha, scale, hovered));
        }
        return out;
    }

    public AppEntry hoveredEntry() {
        return hoveredVirtualSlot == Integer.MIN_VALUE ? null : entryForVirtualSlot(hoveredVirtualSlot);
    }

    public RectBounds currentActionPillRect() {
        if (hoveredVirtualSlot == Integer.MIN_VALUE || !hoverPopupShown) return null;
        VisibleSlot slot = findVisibleSlot(hoveredVirtualSlot);
        if (slot == null) return null;
        float width = (slot.entry.favorited ? PILL_UNFAVORITE_WIDTH_DP : PILL_FAVORITE_WIDTH_DP) * density;
        float height = PILL_HEIGHT_DP * density;
        return anchorRectAbove(slot.x, slot.y, slot.scale, width, height);
    }

    public RectBounds currentTitlePillRect() {
        if (hoveredVirtualSlot == Integer.MIN_VALUE || hoverPopupShown) return null;
        VisibleSlot slot = findVisibleSlot(hoveredVirtualSlot);
        if (slot == null) return null;
        return anchorRectAbove(slot.x, slot.y, slot.scale, LABEL_WIDTH_DP * density, LABEL_HEIGHT_DP * density);
    }

    public ScrollZone hitTestScrollZone(float x, float y) {
        float dx = x - pivotX;
        float dy = y - pivotY;
        float r = (float) Math.hypot(dx, dy);
        if (r < ringInnerRadius * 0.85f || r > ringOuterRadius * 1.12f) return ScrollZone.NONE;

        boolean inBottom = y >= screenHeight - edgeZonePx && y <= screenHeight + 12f * density;
        boolean inSide = corner == Corner.RIGHT
            ? (x >= screenWidth - edgeZonePx && x <= screenWidth + 12f * density)
            : (x >= -12f * density && x <= edgeZonePx);
        if (inBottom && !inSide) {
            return corner == Corner.RIGHT ? ScrollZone.COUNTERCLOCKWISE : ScrollZone.CLOCKWISE;
        }
        if (inSide && !inBottom) {
            return corner == Corner.RIGHT ? ScrollZone.CLOCKWISE : ScrollZone.COUNTERCLOCKWISE;
        }
        return ScrollZone.NONE;
    }

    private RectBounds anchorRectAbove(float iconX, float iconY, float scale, float width, float height) {
        float margin = SCREEN_MARGIN_DP * density;
        float radius = (iconSizePx * scale) * 0.5f;
        float bottom = iconY - radius - PILL_GAP_DP * density;
        float top = bottom - height;
        float left = iconX - width * 0.5f;
        left = Math.max(margin, Math.min(screenWidth - margin - width, left));
        top = Math.max(margin, Math.min(screenHeight - margin - height, top));
        return new RectBounds(left, top, left + width, top + height);
    }

    private int findHoveredSlot(float x, float y, int previousSlot) {
        VisibleSlot best = null;
        float bestDistSq = Float.MAX_VALUE;
        for (VisibleSlot slot : visibleSlots()) {
            if (slot.alpha < 0.35f) continue;
            float maxR = slot.virtualSlot == previousSlot
                ? iconHitRadiusPx * HOVER_HYSTERESIS_FACTOR
                : iconHitRadiusPx;
            float dx = x - slot.x;
            float dy = y - slot.y;
            float distSq = dx * dx + dy * dy;
            if (distSq <= maxR * maxR && distSq < bestDistSq) {
                bestDistSq = distSq;
                best = slot;
            }
        }
        return best != null ? best.virtualSlot : Integer.MIN_VALUE;
    }

    private VisibleSlot findVisibleSlot(int virtualSlot) {
        for (VisibleSlot slot : visibleSlots()) {
            if (slot.virtualSlot == virtualSlot) return slot;
        }
        return null;
    }

    private float slotAngleDeg(int virtualSlot) {
        return arcStartDeg + (virtualSlot - scrollSlot) * SLOT_STEP_DEG;
    }

    private float slotAlpha(float angleDeg) {
        float fadeMargin = SLOT_STEP_DEG * 0.85f;
        if (angleDeg < arcStartDeg - fadeMargin || angleDeg > arcEndDeg + fadeMargin) return 0f;
        if (angleDeg < arcStartDeg) return clamp01((angleDeg - (arcStartDeg - fadeMargin)) / fadeMargin);
        if (angleDeg > arcEndDeg) return clamp01(((arcEndDeg + fadeMargin) - angleDeg) / fadeMargin);
        return 1f;
    }

    private AppEntry entryForVirtualSlot(int virtualSlot) {
        return entries.get(Math.floorMod(virtualSlot, entries.size()));
    }

    private boolean isInPopupKeepAliveCorridor(VisibleSlot slot, RectBounds pill, float x, float y) {
        float iconR = iconHitRadiusPx * HOVER_HYSTERESIS_FACTOR;
        float dx = x - slot.x;
        float dy = y - slot.y;
        if (dx * dx + dy * dy <= iconR * iconR) return true;
        if (pill == null) return false;
        float bridgeTop = pill.bottom - 6f * density;
        if (y < bridgeTop || y > slot.y) return false;
        float spanY = Math.max(1f, slot.y - pill.bottom);
        float t = clamp01((slot.y - y) / spanY);
        float centerX = slot.x + (pill.centerX() - slot.x) * t;
        float pillHalfW = pill.width() * 0.5f + 6f * density;
        float halfWidth = iconR + (pillHalfW - iconR) * t;
        return Math.abs(x - centerX) <= halfWidth;
    }

    private void clearHover() {
        hoveredVirtualSlot = Integer.MIN_VALUE;
        hoverStartedAtMs = 0L;
        hoverPopupShown = false;
        hoverPopupFocused = false;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    boolean isLandscape() { return CornerSwipeTrigger.isLandscape(screenWidth, screenHeight); }

    int freeformLaunchLeft(int visualWidth) {
        // Security Center's freeform_window_margin_x uses getDimensionPixelOffset.
        int margin = (int) (26f * density);
        if (!isLandscape() || visualWidth <= 0 || visualWidth > screenWidth - margin) return -1;
        return corner == Corner.RIGHT ? screenWidth - margin - visualWidth : margin;
    }

    public Corner corner() { return corner; }
    public float pivotX() { return pivotX; }
    public float pivotY() { return pivotY; }
    public float ringOuterRadius() { return ringOuterRadius; }
    public float ringInnerRadius() { return ringInnerRadius; }
    public float outerTrackRadius() { return outerTrackRadius; }
    public float innerTrackRadius() { return innerTrackRadius; }
    public float edgeZonePx() { return edgeZonePx; }
    public float iconSizePx() { return iconSizePx; }
    public float scrollSlot() { return scrollSlot; }
    public int speedTenths() { return speedTenths; }
    public ScrollZone activeZone() { return activeZone; }
    public int hoveredVirtualSlot() { return hoveredVirtualSlot; }
    public boolean isHoverPopupShown() { return hoverPopupShown; }
    public boolean isHoverPopupFocused() { return hoverPopupFocused; }
    public boolean hasPointer() { return hasPointer; }
    public float pointerX() { return pointerX; }
    public float pointerY() { return pointerY; }
}
