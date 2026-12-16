package io.github.hypernova.feature.sidebar;

/**
 * Pure-Java recognizer for bottom-corner diagonal inward swipes (portrait and landscape).
 * Triggers immediately once displacement confirms the diagonal cone without pre-hold delay.
 */
public final class CornerSwipeTrigger {
    public enum Corner { LEFT, RIGHT }

    public enum State { IDLE, ARMING, ACTIVE, BYPASSED }

    public enum Decision {
        PASS_THROUGH,
        BUFFER_ARMING,
        ABANDON_REPLAY,
        DISCARD_BUFFER,
        TRIGGER_WHEEL,
        UPDATE_WHEEL,
        RELEASE_WHEEL,
        CANCEL_WHEEL
    }

    public static final float CORNER_WIDTH_RATIO = 0.16f;
    public static final float MIN_CORNER_WIDTH_DP = 52f;
    public static final float MIN_HOT_BAND_DP = 52f;
    public static final float LANDSCAPE_RIM_THICKNESS_DP = 18f;
    public static final float LANDSCAPE_MAX_BOTTOM_BAND_DP = 24f;
    public static final float LANDSCAPE_RIM_SPAN_DP = 52f;
    public static final float CONFIRM_DP = 12f;
    public static final float BOTTOM_MIN_ANGLE_DEG = 10f;
    public static final float SIDE_MIN_ANGLE_DEG = 22f;
    public static final float MAX_ANGLE_DEG = 78f;

    private State state = State.IDLE;
    private Corner corner;
    private int activePointerId = -1;
    private float startX;
    private float startY;
    private float density = 1f;
    private boolean sideStrip;

    public static boolean isPortrait(int screenWidth, int screenHeight) {
        return screenWidth > 0 && screenHeight > 0 && screenWidth < screenHeight;
    }

    public static boolean isLandscape(int screenWidth, int screenHeight) {
        return screenWidth > 0 && screenHeight > 0 && screenWidth > screenHeight;
    }

    // During rotation the previous orientation's stub may receive one last insets pass.
    static boolean canExtendRegion(boolean empty, boolean bottom, int width, int height, int viewW, int viewH) {
        if (empty || !isLandscape(width, height) || viewW <= 0 || viewH <= 0) return false;
        return bottom ? viewW > height && viewW <= width : viewH <= height;
    }

    static boolean bufferExpired(int count, long elapsedMs) {
        return count >= 16 || elapsedMs >= 150L;
    }

    public static Corner detectCorner(
            float rawX, float rawY, int screenWidth, int screenHeight, float density, float hotHeightPx) {
        return detectCorner(rawX, rawY, screenWidth, screenHeight, density, hotHeightPx, true, false);
    }

    public static Corner detectCorner(
            float rawX,
            float rawY,
            int screenWidth,
            int screenHeight,
            float density,
            float hotHeightPx,
            boolean portraitEnabled,
            boolean landscapeEnabled) {
        if (density <= 0f || screenWidth <= 0 || screenHeight <= 0) return null;
        if (isPortrait(screenWidth, screenHeight)) {
            if (!portraitEnabled) return null;
            float cornerW = Math.max(MIN_CORNER_WIDTH_DP * density, screenWidth * CORNER_WIDTH_RATIO);
            float hotH = Math.max(MIN_HOT_BAND_DP * density, hotHeightPx);
            if (rawY < screenHeight - hotH || rawY > screenHeight) return null;
            if (rawX >= 0f && rawX <= cornerW) return Corner.LEFT;
            if (rawX >= screenWidth - cornerW && rawX <= screenWidth) return Corner.RIGHT;
            return null;
        }
        if (isLandscape(screenWidth, screenHeight) && landscapeEnabled) {
            float rimSpan = Math.min(LANDSCAPE_RIM_SPAN_DP * density, screenWidth * 0.25f);
            float sideBand = LANDSCAPE_RIM_THICKNESS_DP * density;
            float bottomBand = Math.max(
                LANDSCAPE_RIM_THICKNESS_DP * density,
                hotHeightPx > 0f ? Math.min(LANDSCAPE_MAX_BOTTOM_BAND_DP * density, hotHeightPx) : 0f);
            if (rawX < 0f || rawX > screenWidth || rawY < 0f || rawY > screenHeight) return null;
            boolean inBottomBand = rawY >= screenHeight - bottomBand;
            boolean inSideSpan = rawY >= screenHeight - rimSpan;
            if ((rawX <= rimSpan && inBottomBand) || (rawX <= sideBand && inSideSpan)) {
                return Corner.LEFT;
            }
            if ((rawX >= screenWidth - rimSpan && inBottomBand) || (rawX >= screenWidth - sideBand && inSideSpan)) {
                return Corner.RIGHT;
            }
        }
        return null;
    }

    public Decision onDown(
            int pointerId,
            float rawX,
            float rawY,
            int screenWidth,
            int screenHeight,
            float density,
            float hotHeightPx,
            boolean enabled,
            boolean unlocked) {
        return onDown(pointerId, rawX, rawY, screenWidth, screenHeight, density, hotHeightPx, enabled, unlocked, false);
    }

    public Decision onDown(
            int pointerId,
            float rawX,
            float rawY,
            int screenWidth,
            int screenHeight,
            float density,
            float hotHeightPx,
            boolean enabled,
            boolean unlocked,
            boolean sideStrip) {
        return onDown(
            pointerId,
            rawX,
            rawY,
            screenWidth,
            screenHeight,
            density,
            hotHeightPx,
            enabled,
            false,
            unlocked,
            sideStrip);
    }

    public Decision onDown(
            int pointerId,
            float rawX,
            float rawY,
            int screenWidth,
            int screenHeight,
            float density,
            float hotHeightPx,
            boolean portraitEnabled,
            boolean landscapeEnabled,
            boolean unlocked,
            boolean sideStrip) {
        reset();
        if (!unlocked || (!portraitEnabled && !landscapeEnabled)) return Decision.PASS_THROUGH;
        Corner detected = detectCorner(
            rawX, rawY, screenWidth, screenHeight, density, hotHeightPx, portraitEnabled, landscapeEnabled);
        if (detected == null) return Decision.PASS_THROUGH;
        this.state = State.ARMING;
        this.corner = detected;
        this.activePointerId = pointerId;
        this.startX = rawX;
        this.startY = rawY;
        this.density = density;
        this.sideStrip = sideStrip;
        return Decision.BUFFER_ARMING;
    }

    public Decision onPointerDown() {
        if (state == State.ARMING) {
            state = State.BYPASSED;
            return Decision.ABANDON_REPLAY;
        }
        if (state == State.ACTIVE) {
            state = State.BYPASSED;
            return Decision.CANCEL_WHEEL;
        }
        return Decision.PASS_THROUGH;
    }

    public Decision onMove(int pointerId, float rawX, float rawY) {
        if (state == State.BYPASSED || state == State.IDLE) return Decision.PASS_THROUGH;
        if (pointerId != activePointerId) {
            return state == State.ARMING ? Decision.BUFFER_ARMING : Decision.UPDATE_WHEEL;
        }
        if (state == State.ACTIVE) return Decision.UPDATE_WHEEL;

        float inwardX = corner == Corner.LEFT ? rawX - startX : startX - rawX;
        float inwardY = startY - rawY;
        float distSq = inwardX * inwardX + inwardY * inwardY;
        float confirmPx = CONFIRM_DP * density;
        if (distSq < confirmPx * confirmPx) return Decision.BUFFER_ARMING;

        if (inwardX <= 0f || inwardY <= 0f) {
            state = State.BYPASSED;
            return Decision.ABANDON_REPLAY;
        }
        double angleDeg = Math.toDegrees(Math.atan2(inwardY, inwardX));
        float minAngle = sideStrip ? SIDE_MIN_ANGLE_DEG : BOTTOM_MIN_ANGLE_DEG;
        if (angleDeg >= minAngle && angleDeg <= MAX_ANGLE_DEG) {
            state = State.ACTIVE;
            return Decision.TRIGGER_WHEEL;
        }
        state = State.BYPASSED;
        return Decision.ABANDON_REPLAY;
    }

    public Decision onPointerUp(int liftedPointerId, int remainingPointerCount) {
        if (state == State.ARMING && liftedPointerId == activePointerId) {
            state = State.BYPASSED;
            return Decision.ABANDON_REPLAY;
        }
        if (state == State.ACTIVE && (liftedPointerId == activePointerId || remainingPointerCount <= 1)) {
            reset();
            return Decision.RELEASE_WHEEL;
        }
        return state == State.ARMING ? Decision.BUFFER_ARMING : Decision.PASS_THROUGH;
    }

    public Decision onUp() {
        if (state == State.ARMING) {
            reset();
            return Decision.ABANDON_REPLAY;
        }
        if (state == State.ACTIVE) {
            reset();
            return Decision.RELEASE_WHEEL;
        }
        reset();
        return Decision.PASS_THROUGH;
    }

    public Decision onCancel() {
        if (state == State.ARMING) {
            reset();
            return Decision.DISCARD_BUFFER;
        }
        if (state == State.ACTIVE) {
            reset();
            return Decision.CANCEL_WHEEL;
        }
        reset();
        return Decision.PASS_THROUGH;
    }

    public void forceDismiss() {
        reset();
    }

    public void reset() {
        state = State.IDLE;
        corner = null;
        activePointerId = -1;
        startX = 0f;
        startY = 0f;
        density = 1f;
        sideStrip = false;
    }

    public State state() { return state; }
    public Corner corner() { return corner; }
    public float startX() { return startX; }
    public float startY() { return startY; }
}
