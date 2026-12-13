package io.github.hypernova.feature.sidebar;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java geometry and interaction state machine for the quarter-ring corner launcher wheel.
 * Coordinates ring tracks, closed-loop orange-zone rotation, 1-second favorite popups, and hit tests.
 */
public final class CornerWheelModel {
    public enum OrangeZone { NONE, CLOCKWISE, COUNTERCLOCKWISE }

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

    public static final int VISIBLE_SLOTS = 9;
    public static final float ARC_INSET_DEG = 8f;
    public static final float SLOT_STEP_DEG = (90f - 2f * ARC_INSET_DEG) / (VISIBLE_SLOTS - 1);
    public static final long HOVER_ACTION_MILLIS = 1000L;
    public static final float SCROLL_SLOTS_PER_SEC = 3.2f;
    public static final float HOVER_SCALE = 1.24f;

    private static final float EDGE_ZONE_DP = 28f;
    private static final float ICON_SIZE_DP = 42f;
    private static final float ICON_HIT_RADIUS_DP = 28f;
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

    private final List<AppEntry> entries = new ArrayList<>();
    private float scrollSlot;
    private float pointerX;
    private float pointerY;
    private boolean hasPointer;
    private OrangeZone activeZone = OrangeZone.NONE;
    private int hoveredVirtualSlot = Integer.MIN_VALUE;
    private long hoverStartedAtMs;
    private boolean hoverPopupShown;
    private boolean hoverPopupFocused;
    private long lastTickMs;

    public void open(Corner corner, int screenWidth, int screenHeight, float density, List<AppEntry> items, long nowMs) {
        this.corner = corner != null ? corner : Corner.RIGHT;
        this.screenWidth = Math.max(1, screenWidth);
        this.screenHeight = Math.max(1, screenHeight);
        this.density = Math.max(0.5f, density);
        this.pivotX = this.corner == Corner.RIGHT ? this.screenWidth : 0f;
        this.pivotY = this.screenHeight;

        float minOuter = 270f * this.density;
        this.ringOuterRadius = Math.min(this.screenWidth * 0.80f, Math.max(minOuter, this.screenWidth * 0.76f));
        this.ringInnerRadius = this.ringOuterRadius * 0.39f;
        this.outerTrackRadius = this.ringOuterRadius * 0.85f;
        this.innerTrackRadius = this.ringOuterRadius * 0.59f;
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

        this.entries.clear();
        if (items != null) this.entries.addAll(items);
        this.scrollSlot = 0f;
        this.hasPointer = false;
        this.activeZone = OrangeZone.NONE;
        this.hoveredVirtualSlot = Integer.MIN_VALUE;
        this.hoverStartedAtMs = 0L;
        this.hoverPopupShown = false;
        this.hoverPopupFocused = false;
        this.lastTickMs = nowMs;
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
            if (pill != null && pill.contains(x, y, 4f * density)) {
                boolean changed = !hoverPopupFocused || activeZone != OrangeZone.NONE;
                hoverPopupFocused = true;
                activeZone = OrangeZone.NONE;
                return changed;
            }
        }

        OrangeZone zone = hitTestOrangeZone(x, y);
        if (zone != OrangeZone.NONE && canRotate()) {
            boolean changed = activeZone != zone
                || hoveredVirtualSlot != Integer.MIN_VALUE
                || hoverPopupShown
                || hoverPopupFocused;
            activeZone = zone;
            clearHover();
            return changed;
        }

        int prevHover = hoveredVirtualSlot;
        boolean prevPopup = hoverPopupShown;
        boolean prevFocus = hoverPopupFocused;
        OrangeZone prevZone = activeZone;
        activeZone = OrangeZone.NONE;
        hoverPopupFocused = false;

        int matched = findHoveredSlot(x, y, prevHover);
        if (matched != prevHover) {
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
        if (activeZone != OrangeZone.NONE && canRotate() && deltaMs > 0L) {
            float dir = activeZone == OrangeZone.CLOCKWISE ? 1f : -1f;
            scrollSlot += dir * SCROLL_SLOTS_PER_SEC * (deltaMs / 1000f);
            float period = 2f * entries.size();
            if (scrollSlot >= period || scrollSlot <= -period) {
                scrollSlot = ((scrollSlot % period) + period) % period;
            }
            scrolled = true;
        }

        boolean popupJustShown = false;
        if (hoveredVirtualSlot != Integer.MIN_VALUE
                && activeZone == OrangeZone.NONE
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

    public OrangeZone hitTestOrangeZone(float x, float y) {
        float dx = x - pivotX;
        float dy = y - pivotY;
        float r = (float) Math.hypot(dx, dy);
        if (r < ringInnerRadius * 0.85f || r > ringOuterRadius * 1.12f) return OrangeZone.NONE;

        boolean inBottom = y >= screenHeight - edgeZonePx && y <= screenHeight + 12f * density;
        boolean inSide = corner == Corner.RIGHT
            ? (x >= screenWidth - edgeZonePx && x <= screenWidth + 12f * density)
            : (x >= -12f * density && x <= edgeZonePx);
        if (inBottom && !inSide) {
            return corner == Corner.RIGHT ? OrangeZone.COUNTERCLOCKWISE : OrangeZone.CLOCKWISE;
        }
        if (inSide && !inBottom) {
            return corner == Corner.RIGHT ? OrangeZone.CLOCKWISE : OrangeZone.COUNTERCLOCKWISE;
        }
        return OrangeZone.NONE;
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
        float fadeMargin = ARC_INSET_DEG;
        if (angleDeg < arcStartDeg - fadeMargin || angleDeg > arcEndDeg + fadeMargin) return 0f;
        if (angleDeg < arcStartDeg) return clamp01((angleDeg - (arcStartDeg - fadeMargin)) / fadeMargin);
        if (angleDeg > arcEndDeg) return clamp01(((arcEndDeg + fadeMargin) - angleDeg) / fadeMargin);
        return 1f;
    }

    private AppEntry entryForVirtualSlot(int virtualSlot) {
        return entries.get(Math.floorMod(virtualSlot, entries.size()));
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

    public Corner corner() { return corner; }
    public float pivotX() { return pivotX; }
    public float pivotY() { return pivotY; }
    public float ringOuterRadius() { return ringOuterRadius; }
    public float ringInnerRadius() { return ringInnerRadius; }
    public float edgeZonePx() { return edgeZonePx; }
    public float iconSizePx() { return iconSizePx; }
    public float scrollSlot() { return scrollSlot; }
    public OrangeZone activeZone() { return activeZone; }
    public boolean isHoverPopupShown() { return hoverPopupShown; }
    public boolean isHoverPopupFocused() { return hoverPopupFocused; }
    public boolean hasPointer() { return hasPointer; }
    public float pointerX() { return pointerX; }
    public float pointerY() { return pointerY; }
}
