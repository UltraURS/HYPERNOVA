package io.github.hypernova.feature.sidebar;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.feature.sidebar.CornerWheelModel.OrangeZone;
import io.github.hypernova.feature.sidebar.CornerWheelModel.RectBounds;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseAction;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.TickResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.VisibleSlot;
import io.github.hypernova.hook.HookLog;
import java.util.List;

/**
 * Full-screen non-touchable quarter-ring overlay attached inside com.miui.home.
 * Driven continuously by touch coordinates forwarded from NavStubView / GestureStubView hooks.
 */
@SuppressLint("ViewConstructor")
public final class CornerWheelOverlay extends View {
    private static final int TYPE_NAVIGATION_BAR_PANEL = 2024;
    private static final long INTRO_ANIM_MILLIS = 150L;
    private static final long IDLE_WATCHDOG_MILLIS = 15000L;

    private final WindowManager windowManager;
    private final CornerAppCatalog catalog;
    private final CornerWheelModel model = new CornerWheelModel();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Choreographer choreographer = Choreographer.getInstance();

    private final Paint ringFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orangeIdlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orangeActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orangeGlyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hoverGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillFocusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final Path ringPath = new Path();
    private final Path starPath = new Path();
    private final RectF iconDestRect = new RectF();
    private final RectF pillRectF = new RectF();
    private final RectF zoneRectF = new RectF();

    private boolean attached;
    private float density = 1f;
    private long openedAtMs;
    private boolean lastPopupFocused;
    private Runnable onExternalDismiss;

    private final Runnable watchdogTask = () -> {
        if (attached) dismiss();
    };

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!attached) return;
            long nowMs = SystemClock.uptimeMillis();
            TickResult tick = model.tick(nowMs);
            if (tick.popupJustShown) {
                performHaptic(HapticFeedbackConstants.LONG_PRESS);
            }
            boolean introAnimating = nowMs - openedAtMs < INTRO_ANIM_MILLIS;
            boolean awaitingPopup = model.hoveredEntry() != null && !model.isHoverPopupShown();
            if (tick.animates || introAnimating || awaitingPopup) {
                invalidate();
                choreographer.postFrameCallback(this);
            }
        }
    };

    public CornerWheelOverlay(Context context, CornerAppCatalog catalog) {
        super(context.getApplicationContext());
        this.windowManager = (WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE);
        this.catalog = catalog;
        initPaints();
    }

    private void initPaints() {
        ringFillPaint.setStyle(Paint.Style.FILL);
        ringStrokePaint.setStyle(Paint.Style.STROKE);
        orangeIdlePaint.setStyle(Paint.Style.FILL);
        orangeIdlePaint.setColor(0x66FF8A2B);
        orangeActivePaint.setStyle(Paint.Style.FILL);
        orangeActivePaint.setColor(0xE6FF7812);
        orangeGlyphPaint.setStyle(Paint.Style.STROKE);
        orangeGlyphPaint.setStrokeCap(Paint.Cap.ROUND);
        orangeGlyphPaint.setColor(0xFFFFFFFF);
        hoverGlowPaint.setStyle(Paint.Style.FILL);
        pillFillPaint.setStyle(Paint.Style.FILL);
        pillFocusPaint.setStyle(Paint.Style.FILL);
        pillStrokePaint.setStyle(Paint.Style.STROKE);
        starOutlinePaint.setStyle(Paint.Style.STROKE);
        starOutlinePaint.setStrokeJoin(Paint.Join.ROUND);
        starOutlinePaint.setStrokeCap(Paint.Cap.ROUND);
        starFillPaint.setStyle(Paint.Style.FILL);
        starFillPaint.setColor(0xFFFFB020);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnExternalDismiss(Runnable callback) {
        this.onExternalDismiss = callback;
    }

    public boolean isShowing() {
        return attached;
    }

    public void show(Corner corner, int screenWidth, int screenHeight, float density, float rawX, float rawY) {
        if (!CornerSwipeTrigger.isPortrait(screenWidth, screenHeight)) return;
        this.density = density;
        applyThemeColors();
        List<AppEntry> items = catalog.snapshotOrTriggerLoad(() -> {
            if (!attached) return;
            List<AppEntry> refreshed = catalog.snapshotOrTriggerLoad(null);
            model.open(corner, screenWidth, screenHeight, density, refreshed, SystemClock.uptimeMillis());
            if (model.hasPointer()) model.updatePointer(model.pointerX(), model.pointerY(), SystemClock.uptimeMillis());
            invalidate();
        });
        long nowMs = SystemClock.uptimeMillis();
        model.open(corner, screenWidth, screenHeight, density, items, nowMs);
        lastPopupFocused = false;
        openedAtMs = nowMs;
        buildRingPath(corner, screenWidth, screenHeight);
        model.updatePointer(rawX, rawY, nowMs);

        if (!attached) {
            attachOverlayWindow();
        } else {
            invalidate();
        }
        resetWatchdog();
        choreographer.removeFrameCallback(frameCallback);
        choreographer.postFrameCallback(frameCallback);
    }

    public void updatePointer(float rawX, float rawY) {
        if (!attached) return;
        long nowMs = SystemClock.uptimeMillis();
        boolean changed = model.updatePointer(rawX, rawY, nowMs);
        boolean focused = model.isHoverPopupFocused();
        if (focused != lastPopupFocused) {
            lastPopupFocused = focused;
            if (focused) performHaptic(HapticFeedbackConstants.CLOCK_TICK);
        }
        resetWatchdog();
        if (changed || model.activeZone() != OrangeZone.NONE || model.hoveredEntry() != null) {
            choreographer.removeFrameCallback(frameCallback);
            choreographer.postFrameCallback(frameCallback);
            invalidate();
        }
    }

    public void releaseAndExecute(float rawX, float rawY) {
        if (!attached) return;
        long nowMs = SystemClock.uptimeMillis();
        model.updatePointer(rawX, rawY, nowMs);
        ReleaseResult result = model.resolveRelease();
        dismiss();
        if (result.entry == null) return;
        if (result.action == ReleaseAction.TOGGLE_FAVORITE) {
            catalog.toggleFavorite(result.entry.packageName);
            performHaptic(HapticFeedbackConstants.CONFIRM);
        } else if (result.action == ReleaseAction.LAUNCH_APP) {
            catalog.launchFreeform(result.entry);
        }
    }

    public void dismiss() {
        mainHandler.removeCallbacks(watchdogTask);
        choreographer.removeFrameCallback(frameCallback);
        lastPopupFocused = false;
        if (attached) {
            attached = false;
            try {
                windowManager.removeViewImmediate(this);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (attached && newConfig.orientation != Configuration.ORIENTATION_PORTRAIT) {
            dismiss();
            if (onExternalDismiss != null) onExternalDismiss.run();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        choreographer.removeFrameCallback(frameCallback);
        mainHandler.removeCallbacks(watchdogTask);
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!attached) return;
        long nowMs = SystemClock.uptimeMillis();
        float introProgress = Math.min(1f, Math.max(0f, (nowMs - openedAtMs) / (float) INTRO_ANIM_MILLIS));
        float eased = 1f - (1f - introProgress) * (1f - introProgress);
        float animScale = 0.88f + 0.12f * eased;

        canvas.save();
        canvas.scale(animScale, animScale, model.pivotX(), model.pivotY());

        int savedFillAlpha = ringFillPaint.getAlpha();
        ringFillPaint.setAlpha(Math.round(savedFillAlpha * eased));
        canvas.drawPath(ringPath, ringFillPaint);
        ringFillPaint.setAlpha(savedFillAlpha);
        canvas.drawPath(ringPath, ringStrokePaint);

        if (model.canRotate()) {
            drawOrangeZones(canvas);
        }
        drawVisibleApps(canvas, eased);
        canvas.restore();

        drawFloatingPill(canvas);
    }

    private void drawOrangeZones(Canvas canvas) {
        float px = model.pivotX();
        float py = model.pivotY();
        float rIn = model.ringInnerRadius() + 10f * density;
        float rOut = model.ringOuterRadius() - 10f * density;
        if (rOut <= rIn) return;

        float stripThickness = 14f * density;
        float radius = stripThickness * 0.5f;
        OrangeZone active = model.activeZone();
        Corner corner = model.corner();

        boolean bottomActive = active == (corner == Corner.RIGHT ? OrangeZone.COUNTERCLOCKWISE : OrangeZone.CLOCKWISE);
        boolean sideActive = active == (corner == Corner.RIGHT ? OrangeZone.CLOCKWISE : OrangeZone.COUNTERCLOCKWISE);

        float bottomLeft = corner == Corner.RIGHT ? px - rOut : px + rIn;
        float bottomRight = corner == Corner.RIGHT ? px - rIn : px + rOut;
        float bottomTop = py - (bottomActive ? stripThickness + 3f * density : stripThickness) - 4f * density;
        float bottomBot = py - 4f * density;
        zoneRectF.set(bottomLeft, bottomTop, bottomRight, bottomBot);
        canvas.drawRoundRect(zoneRectF, radius, radius, bottomActive ? orangeActivePaint : orangeIdlePaint);
        drawZoneDirectionChevrons(canvas, zoneRectF, true,
            corner == Corner.RIGHT ? -1 : 1, bottomActive);

        float sideTop = py - rOut;
        float sideBottom = py - rIn;
        float thickness = sideActive ? stripThickness + 3f * density : stripThickness;
        if (corner == Corner.RIGHT) {
            zoneRectF.set(px - thickness - 4f * density, sideTop, px - 4f * density, sideBottom);
        } else {
            zoneRectF.set(4f * density, sideTop, 4f * density + thickness, sideBottom);
        }
        canvas.drawRoundRect(zoneRectF, radius, radius, sideActive ? orangeActivePaint : orangeIdlePaint);
        drawZoneDirectionChevrons(canvas, zoneRectF, false, -1, sideActive);
    }

    private void drawZoneDirectionChevrons(
            Canvas canvas, RectF rect, boolean horizontal, int sign, boolean active) {
        orangeGlyphPaint.setStrokeWidth((active ? 2.2f : 1.7f) * density);
        orangeGlyphPaint.setAlpha(active ? 245 : 185);
        float cx = rect.centerX();
        float cy = rect.centerY();
        float d = 3.8f * density;
        if (horizontal) {
            float tipX = cx + sign * d * 0.6f;
            float tailX = cx - sign * d * 0.6f;
            canvas.drawLine(tailX, cy - d, tipX, cy, orangeGlyphPaint);
            canvas.drawLine(tailX, cy + d, tipX, cy, orangeGlyphPaint);
        } else {
            float tipY = cy + sign * d * 0.6f;
            float tailY = cy - sign * d * 0.6f;
            canvas.drawLine(cx - d, tailY, cx, tipY, orangeGlyphPaint);
            canvas.drawLine(cx + d, tailY, cx, tipY, orangeGlyphPaint);
        }
    }

    private void drawVisibleApps(Canvas canvas, float globalAlpha) {
        float baseSize = model.iconSizePx();
        List<VisibleSlot> slots = model.visibleSlots();
        for (VisibleSlot slot : slots) {
            float drawAlpha = slot.alpha * globalAlpha;
            if (drawAlpha <= 0.02f) continue;

            float half = (baseSize * slot.scale) * 0.5f;
            if (slot.hovered) {
                hoverGlowPaint.setAlpha(Math.round(52 * drawAlpha));
                canvas.drawCircle(slot.x, slot.y, half + 7f * density, hoverGlowPaint);
            }

            Bitmap bmp = catalog.iconFor(slot.entry);
            iconDestRect.set(slot.x - half, slot.y - half, slot.x + half, slot.y + half);
            if (bmp != null) {
                bitmapPaint.setAlpha(Math.round(255 * drawAlpha));
                canvas.drawBitmap(bmp, null, iconDestRect, bitmapPaint);
            } else {
                int savedAlpha = pillFillPaint.getAlpha();
                pillFillPaint.setAlpha(Math.round(220 * drawAlpha));
                canvas.drawOval(iconDestRect, pillFillPaint);
                pillFillPaint.setAlpha(savedAlpha);
            }
        }
    }

    private void drawFloatingPill(Canvas canvas) {
        AppEntry hovered = model.hoveredEntry();
        if (hovered == null) return;

        if (model.isHoverPopupShown()) {
            RectBounds bounds = model.currentActionPillRect();
            if (bounds == null) return;
            pillRectF.set(bounds.left, bounds.top, bounds.right, bounds.bottom);
            float radius = bounds.height() * 0.5f;
            boolean focused = model.isHoverPopupFocused();
            canvas.drawRoundRect(pillRectF, radius, radius, focused ? pillFocusPaint : pillFillPaint);
            canvas.drawRoundRect(pillRectF, radius, radius, pillStrokePaint);

            float starRadius = 7.5f * density;
            float starCenterX = bounds.left + 19f * density;
            float starCenterY = bounds.centerY();
            buildStarPath(starPath, starCenterX, starCenterY, starRadius, starRadius * 0.44f);
            if (hovered.favorited) {
                canvas.drawPath(starPath, starFillPaint);
            } else {
                canvas.drawPath(starPath, starOutlinePaint);
            }

            String label = hovered.favorited ? "取消收藏" : "收藏";
            textPaint.setTextSize(13f * density);
            float textCenterX = (starCenterX + starRadius + bounds.right - 8f * density) * 0.5f;
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = bounds.centerY() - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(label, textCenterX, baseline, textPaint);
            return;
        }

        RectBounds titleBounds = model.currentTitlePillRect();
        if (titleBounds == null) return;
        textPaint.setTextSize(12.5f * density);
        String ellipsized = TextUtils.ellipsize(
            hovered.label, textPaint, titleBounds.width() - 20f * density, TextUtils.TruncateAt.END).toString();
        float textWidth = textPaint.measureText(ellipsized);
        float pillWidth = Math.max(44f * density, Math.min(titleBounds.width(), textWidth + 24f * density));
        float cx = titleBounds.centerX();
        pillRectF.set(cx - pillWidth * 0.5f, titleBounds.top, cx + pillWidth * 0.5f, titleBounds.bottom);
        float r = titleBounds.height() * 0.5f;
        canvas.drawRoundRect(pillRectF, r, r, pillFillPaint);
        canvas.drawRoundRect(pillRectF, r, r, pillStrokePaint);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = titleBounds.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(ellipsized, pillRectF.centerX(), baseline, textPaint);
    }

    private void buildRingPath(Corner corner, int screenWidth, int screenHeight) {
        ringPath.reset();
        float px = model.pivotX();
        float py = model.pivotY();
        float rOut = model.ringOuterRadius();
        float rIn = model.ringInnerRadius();
        RectF outerOval = new RectF(px - rOut, py - rOut, px + rOut, py + rOut);
        RectF innerOval = new RectF(px - rIn, py - rIn, px + rIn, py + rIn);
        if (corner == Corner.RIGHT) {
            ringPath.arcTo(outerOval, 180f, 90f, true);
            ringPath.arcTo(innerOval, 270f, -90f, false);
        } else {
            ringPath.arcTo(outerOval, 270f, 90f, true);
            ringPath.arcTo(innerOval, 360f, -90f, false);
        }
        ringPath.close();
    }

    private static void buildStarPath(Path out, float cx, float cy, float outerR, float innerR) {
        out.reset();
        for (int i = 0; i < 10; i++) {
            double angle = -Math.PI / 2.0 + i * Math.PI / 5.0;
            float r = (i % 2 == 0) ? outerR : innerR;
            float x = (float) (cx + r * Math.cos(angle));
            float y = (float) (cy + r * Math.sin(angle));
            if (i == 0) out.moveTo(x, y);
            else out.lineTo(x, y);
        }
        out.close();
    }

    private void applyThemeColors() {
        int nightMode = getContext().getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = nightMode == Configuration.UI_MODE_NIGHT_YES;
        ringFillPaint.setColor(dark ? 0xE622252C : 0xEBEEF3F8);
        ringStrokePaint.setColor(dark ? 0x2EFFFFFF : 0x1F000000);
        ringStrokePaint.setStrokeWidth(1.2f * density);
        hoverGlowPaint.setColor(dark ? 0xFFFFFFFF : 0xFF000000);
        pillFillPaint.setColor(dark ? 0xF22E323B : 0xFAFFFFFF);
        pillFocusPaint.setColor(dark ? 0xFF423220 : 0xFFFFF1E2);
        pillStrokePaint.setColor(dark ? 0x38FFFFFF : 0x22000000);
        pillStrokePaint.setStrokeWidth(1f * density);
        starOutlinePaint.setColor(dark ? 0xFFE6E9F0 : 0xFF444A54);
        starOutlinePaint.setStrokeWidth(1.7f * density);
        textPaint.setColor(dark ? 0xFFF2F4F8 : 0xFF1F242D);
    }

    private void attachOverlayWindow() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        lp.setTitle("HypernovaCornerWheel");
        try {
            windowManager.addView(this, lp);
            attached = true;
        } catch (Throwable primaryError) {
            try {
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
                windowManager.addView(this, lp);
                attached = true;
            } catch (Throwable fallbackError) {
                HookLog.error("cornerWheelOverlay", fallbackError);
            }
        }
    }

    private void performHaptic(int constant) {
        try {
            performHapticFeedback(constant);
        } catch (Throwable ignored) {
        }
    }

    private void resetWatchdog() {
        mainHandler.removeCallbacks(watchdogTask);
        mainHandler.postDelayed(watchdogTask, IDLE_WATCHDOG_MILLIS);
    }
}
