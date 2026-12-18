package io.github.hypernova.feature.sidebar;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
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
import io.github.hypernova.feature.sidebar.CornerWheelModel.RectBounds;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseAction;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ScrollZone;
import io.github.hypernova.feature.sidebar.CornerWheelModel.TickResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.VisibleSlot;
import io.github.hypernova.hook.HookLog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe controller managing per-session quarter-ring overlay views on Looper.getMainLooper().
 * Supports background dimming, icon grow/shrink transitions, feathered glass rims, pill fades, and wheel fade-in/out.
 */
public final class CornerWheelOverlay {
    private static final int TYPE_NAVIGATION_BAR_PANEL = 2024;
    private static final long INTRO_ANIM_MILLIS = 140L;
    private static final long OUTRO_ANIM_MILLIS = 140L;
    private static final long PILL_FADE_MILLIS = 120L;
    private static final long IDLE_WATCHDOG_MILLIS = 15000L;

    private final Context appContext;
    private final WindowManager windowManager;
    private final CornerAppCatalog catalog;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final int speedTenths;
    private final boolean portraitEnabled;
    private final boolean landscapeEnabled;

    private WheelCanvasView activeView;
    private Runnable onExternalDismiss;

    public CornerWheelOverlay(Context context, CornerAppCatalog catalog, int speedTenths) {
        this(context, catalog, speedTenths, true, false);
    }

    public CornerWheelOverlay(
            Context context,
            CornerAppCatalog catalog,
            int speedTenths,
            boolean portraitEnabled,
            boolean landscapeEnabled) {
        this.appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.windowManager = (WindowManager) this.appContext.getSystemService(Context.WINDOW_SERVICE);
        this.catalog = catalog;
        this.speedTenths = CornerWheelModel.clampSpeedTenths(speedTenths);
        this.portraitEnabled = portraitEnabled;
        this.landscapeEnabled = landscapeEnabled;
    }

    public void setOnExternalDismiss(Runnable callback) {
        runOnMain(() -> this.onExternalDismiss = callback);
    }

    void prepareRecentApps() {
        catalog.refreshRecentAsync();
    }

    public void show(Object owner, Corner corner, int screenWidth, int screenHeight, float density, float rawX, float rawY) {
        runOnMain(() -> showOnMain(owner, corner, screenWidth, screenHeight, density, rawX, rawY));
    }

    public void updatePointer(Object owner, float rawX, float rawY) {
        runOnMain(() -> {
            if (activeView != null && activeView.owner == owner && !activeView.closing) {
                activeView.updatePointer(rawX, rawY);
            }
        });
    }

    public void releaseAndExecute(Object owner, float rawX, float rawY) {
        runOnMain(() -> {
            if (activeView != null && activeView.owner == owner && !activeView.closing) {
                activeView.releaseAndExecute(rawX, rawY);
            }
        });
    }

    public void dismissAnimated(Object owner) {
        runOnMain(() -> {
            if (activeView != null && activeView.owner == owner) {
                activeView.startFadeOut();
                activeView = null;
            }
        });
    }

    public void dismissImmediate() {
        runOnMain(() -> {
            if (activeView != null) {
                activeView.detachNow();
                activeView = null;
            }
        });
    }

    private void runOnMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                action.run();
            } catch (Throwable t) {
                HookLog.error("cornerWheelOverlay", t);
            }
        } else {
            mainHandler.post(() -> {
                try {
                    action.run();
                } catch (Throwable t) {
                    HookLog.error("cornerWheelOverlay", t);
                }
            });
        }
    }

    private void showOnMain(
            Object owner, Corner corner, int screenWidth, int screenHeight, float density, float rawX, float rawY) {
        boolean portrait = CornerSwipeTrigger.isPortrait(screenWidth, screenHeight);
        boolean landscape = CornerSwipeTrigger.isLandscape(screenWidth, screenHeight);
        if ((portrait && !portraitEnabled) || (landscape && !landscapeEnabled) || (!portrait && !landscape)) return;
        if (activeView != null) {
            activeView.detachNow();
            activeView = null;
        }
        WheelCanvasView view = new WheelCanvasView(appContext);
        view.owner = owner;
        if (view.attachAndOpen(corner, screenWidth, screenHeight, density, rawX, rawY)) {
            activeView = view;
        }
    }

    private static final class PillSnapshot {
        final int virtualSlot;
        final boolean actionPill;
        final String label;
        final boolean favorited;
        boolean focused;
        RectBounds bounds;
        float alpha;

        PillSnapshot(
                int virtualSlot,
                boolean actionPill,
                String label,
                boolean favorited,
                boolean focused,
                RectBounds bounds,
                float alpha) {
            this.virtualSlot = virtualSlot;
            this.actionPill = actionPill;
            this.label = label;
            this.favorited = favorited;
            this.focused = focused;
            this.bounds = bounds;
            this.alpha = alpha;
        }

        boolean matches(int slot, boolean isAction) {
            return this.virtualSlot == slot && this.actionPill == isAction;
        }
    }

    @SuppressLint("ViewConstructor")
    private final class WheelCanvasView extends View {
        private Object owner;
        private final CornerWheelModel model = new CornerWheelModel();
        private final Choreographer choreographer = Choreographer.getInstance();

        private final Paint dimPaint = new Paint();
        private final Paint ringFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgeIdlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgeActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgeGlyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hoverGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillFocusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint starOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint starFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

        private final Path ringPath = new Path();
        private final Path starPath = new Path();
        private final RectF outerRimRect = new RectF();
        private final RectF innerRimRect = new RectF();
        private final RectF iconDestRect = new RectF();
        private final RectF pillRectF = new RectF();
        private final RectF zoneRectF = new RectF();

        private final Map<Integer, Float> animatedScales = new HashMap<>();
        private final List<VisibleSlot> drawOrderScratch = new ArrayList<>(CornerWheelModel.VISIBLE_SLOTS + 2);

        private PillSnapshot currentPill;
        private PillSnapshot fadingOutPill;

        private boolean attached;
        private boolean closing;
        private float density = 1f;
        private long openedAtMs;
        private long closingAtMs;
        private long lastFrameTickMs;
        private int maxDimAlpha = 0x55;
        private int innerRimBaseAlpha = 0x78;
        private int outerRimBaseAlpha = 0x66;
        private boolean lastPopupFocused;
        private boolean hasOpenedHaptic;

        private final Runnable watchdogTask = () -> {
            if (attached && !closing) {
                startFadeOut();
                if (activeView == this) activeView = null;
            }
        };

        private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (!attached) return;
                long nowMs = SystemClock.uptimeMillis();
                long dtMs = lastFrameTickMs > 0L ? Math.max(0L, Math.min(64L, nowMs - lastFrameTickMs)) : 16L;
                lastFrameTickMs = nowMs;

                if (closing) {
                    boolean pillStillFading = advancePillAnimations(dtMs);
                    float progress = (nowMs - closingAtMs) / (float) OUTRO_ANIM_MILLIS;
                    if (progress >= 1f && !pillStillFading) {
                        postDetach();
                        return;
                    }
                    invalidate();
                    choreographer.postFrameCallback(this);
                    return;
                }

                TickResult tick = model.tick(nowMs);
                if (tick.popupJustShown) {
                    performHaptic(HapticFeedbackConstants.LONG_PRESS);
                }
                boolean scalesAnimating = advanceIconScales(dtMs);
                boolean pillsAnimating = advancePillAnimations(dtMs);
                boolean introAnimating = nowMs - openedAtMs < INTRO_ANIM_MILLIS;
                boolean awaitingPopup = model.hoveredEntry() != null && !model.isHoverPopupShown();
                if (tick.animates || introAnimating || awaitingPopup || scalesAnimating || pillsAnimating) {
                    invalidate();
                    choreographer.postFrameCallback(this);
                }
            }
        };

        WheelCanvasView(Context context) {
            super(context);
            initPaints();
        }

        private void initPaints() {
            dimPaint.setStyle(Paint.Style.FILL);
            ringFillPaint.setStyle(Paint.Style.FILL);
            innerRimPaint.setStyle(Paint.Style.STROKE);
            outerRimPaint.setStyle(Paint.Style.STROKE);
            edgeIdlePaint.setStyle(Paint.Style.FILL);
            edgeActivePaint.setStyle(Paint.Style.FILL);
            edgeGlyphPaint.setStyle(Paint.Style.STROKE);
            edgeGlyphPaint.setStrokeCap(Paint.Cap.ROUND);
            edgeGlyphPaint.setStrokeJoin(Paint.Join.ROUND);
            hoverGlowPaint.setStyle(Paint.Style.FILL);
            placeholderPaint.setStyle(Paint.Style.FILL);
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

        private int openingOrientation;

        boolean attachAndOpen(
                Corner corner, int screenWidth, int screenHeight, float density, float rawX, float rawY) {
            this.density = density;
            this.openingOrientation = CornerSwipeTrigger.isLandscape(screenWidth, screenHeight)
                ? Configuration.ORIENTATION_LANDSCAPE
                : Configuration.ORIENTATION_PORTRAIT;

            List<AppEntry> items = catalog.snapshotOrTriggerLoad(() -> {
                if (!attached || closing) return;
                if (!model.acceptNewOrder()) {
                    invalidate();
                    return;
                }
                List<AppEntry> refreshed = catalog.snapshotOrTriggerLoad(null);
                model.replaceEntries(refreshed, false);
                if (model.hasPointer()) {
                    model.updatePointer(model.pointerX(), model.pointerY(), SystemClock.uptimeMillis());
                    syncPillTargets();
                }
                invalidate();
                scheduleFrame();
            });
            long nowMs = SystemClock.uptimeMillis();
            model.open(corner, screenWidth, screenHeight, density, items, nowMs, speedTenths);
            lastPopupFocused = false;
            openedAtMs = nowMs;
            lastFrameTickMs = nowMs;
            closing = false;
            animatedScales.clear();
            currentPill = null;
            fadingOutPill = null;

            buildRingGeometry(corner);
            applyThemeColors();
            model.updatePointer(rawX, rawY, nowMs);
            syncPillTargets();

            if (!attachOverlayWindow()) return false;
            if (!hasOpenedHaptic) {
                hasOpenedHaptic = true;
                performHaptic(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            resetWatchdog();
            scheduleFrame();
            return true;
        }

        void updatePointer(float rawX, float rawY) {
            if (!attached || closing) return;
            long nowMs = SystemClock.uptimeMillis();
            boolean changed = model.updatePointer(rawX, rawY, nowMs);
            boolean focused = model.isHoverPopupFocused();
            if (focused != lastPopupFocused) {
                lastPopupFocused = focused;
                if (focused) performHaptic(HapticFeedbackConstants.CLOCK_TICK);
            }
            syncPillTargets();
            resetWatchdog();
            if (changed
                    || model.activeZone() != ScrollZone.NONE
                    || model.hoveredEntry() != null
                    || !animatedScales.isEmpty()
                    || currentPill != null
                    || fadingOutPill != null) {
                scheduleFrame();
                invalidate();
            }
        }

        void releaseAndExecute(float rawX, float rawY) {
            if (!attached || closing) return;
            long nowMs = SystemClock.uptimeMillis();
            model.updatePointer(rawX, rawY, nowMs);
            ReleaseResult result = model.resolveRelease();
            startFadeOut();
            if (activeView == this) activeView = null;
            if (result.entry == null) return;
            if (result.action == ReleaseAction.TOGGLE_FAVORITE) {
                catalog.toggleFavorite(result.entry.packageName);
                performHaptic(HapticFeedbackConstants.CONFIRM);
            } else if (result.action == ReleaseAction.LAUNCH_APP) {
                catalog.launchFreeform(result.entry, model);
            }
        }

        void startFadeOut() {
            mainHandler.removeCallbacks(watchdogTask);
            if (!attached || closing) return;
            closing = true;
            closingAtMs = SystemClock.uptimeMillis();
            lastPopupFocused = false;
            if (currentPill != null) {
                fadingOutPill = currentPill;
                currentPill = null;
            }
            scheduleFrame();
            invalidate();
        }

        void detachNow() {
            mainHandler.removeCallbacks(watchdogTask);
            choreographer.removeFrameCallback(frameCallback);
            lastPopupFocused = false;
            closing = true;
            if (attached) {
                attached = false;
                try {
                    windowManager.removeViewImmediate(this);
                } catch (Throwable ignored) {
                }
            }
        }

        private void postDetach() {
            mainHandler.removeCallbacks(watchdogTask);
            choreographer.removeFrameCallback(frameCallback);
            if (!attached) return;
            attached = false;
            mainHandler.post(() -> {
                try {
                    windowManager.removeView(this);
                } catch (Throwable ignored) {
                }
            });
        }

        @Override
        protected void onConfigurationChanged(Configuration newConfig) {
            super.onConfigurationChanged(newConfig);
            boolean keep = (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT && portraitEnabled)
                || (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE && landscapeEnabled);
            if (attached && (!keep || newConfig.orientation != openingOrientation)) {
                detachNow();
                if (activeView == this) activeView = null;
                if (onExternalDismiss != null) onExternalDismiss.run();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            choreographer.removeFrameCallback(frameCallback);
            mainHandler.removeCallbacks(watchdogTask);
            attached = false;
            if (activeView == this) activeView = null;
            super.onDetachedFromWindow();
        }

        private boolean advanceIconScales(long dtMs) {
            int hoveredSlot = model.hoveredVirtualSlot();
            if (hoveredSlot != Integer.MIN_VALUE && !animatedScales.containsKey(hoveredSlot)) {
                animatedScales.put(hoveredSlot, 1f);
            }
            if (animatedScales.isEmpty()) return false;

            float blend = dtMs <= 0L ? 0f : 1f - (float) Math.exp(-dtMs / 44.0);
            boolean active = false;
            Iterator<Map.Entry<Integer, Float>> it = animatedScales.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Float> entry = it.next();
                float target = entry.getKey() == hoveredSlot ? CornerWheelModel.HOVER_SCALE : 1f;
                float current = entry.getValue();
                float next = current + (target - current) * blend;
                if (Math.abs(target - next) < 0.003f) {
                    if (target == 1f) {
                        it.remove();
                    } else {
                        entry.setValue(target);
                    }
                } else {
                    entry.setValue(next);
                    active = true;
                }
            }
            return active;
        }

        private void syncPillTargets() {
            if (closing) return;
            AppEntry hovered = model.hoveredEntry();
            int slotId = model.hoveredVirtualSlot();
            if (hovered == null || slotId == Integer.MIN_VALUE) {
                if (currentPill != null) {
                    fadingOutPill = currentPill;
                    currentPill = null;
                }
                return;
            }
            boolean isAction = model.isHoverPopupShown();
            RectBounds bounds = isAction ? model.currentActionPillRect() : model.currentTitlePillRect();
            if (bounds == null) {
                if (currentPill != null) {
                    fadingOutPill = currentPill;
                    currentPill = null;
                }
                return;
            }
            String label = isAction ? (hovered.favorited ? "取消收藏" : "收藏") : hovered.label;
            boolean focused = isAction && model.isHoverPopupFocused();

            if (currentPill != null && currentPill.matches(slotId, isAction)) {
                currentPill.bounds = bounds;
                currentPill.focused = focused;
            } else {
                if (currentPill != null && currentPill.alpha > 0.03f) {
                    fadingOutPill = currentPill;
                }
                currentPill = new PillSnapshot(slotId, isAction, label, hovered.favorited, focused, bounds, 0f);
            }
        }

        private boolean advancePillAnimations(long dtMs) {
            syncPillTargets();
            float step = dtMs <= 0L ? 0f : (dtMs / (float) PILL_FADE_MILLIS);
            boolean animates = false;

            if (currentPill != null && currentPill.alpha < 1f) {
                currentPill.alpha = Math.min(1f, currentPill.alpha + step);
                if (currentPill.alpha < 1f) animates = true;
            }
            if (fadingOutPill != null) {
                fadingOutPill.alpha = Math.max(0f, fadingOutPill.alpha - step);
                if (fadingOutPill.alpha <= 0.01f) {
                    fadingOutPill = null;
                } else {
                    animates = true;
                }
            }
            return animates;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!attached) return;
            long nowMs = SystemClock.uptimeMillis();
            float intro = Math.min(1f, Math.max(0f, (nowMs - openedAtMs) / (float) INTRO_ANIM_MILLIS));
            float introEased = 1f - (1f - intro) * (1f - intro);

            float outroEased = 1f;
            if (closing) {
                float out = Math.min(1f, Math.max(0f, (nowMs - closingAtMs) / (float) OUTRO_ANIM_MILLIS));
                outroEased = 1f - out * out;
            }

            float globalAlpha = introEased * outroEased;
            float animScale = closing
                ? (0.94f + 0.06f * outroEased)
                : (0.86f + 0.14f * introEased);

            // 1. Dim backdrop outside/behind the wheel.
            dimPaint.setAlpha(Math.round(maxDimAlpha * globalAlpha));
            canvas.drawRect(0f, 0f, getWidth(), getHeight(), dimPaint);

            // 2. Feathered quarter-ring + glass arc rims + animated app icons + top-layer gray scroll bars.
            canvas.save();
            canvas.scale(animScale, animScale, model.pivotX(), model.pivotY());

            ringFillPaint.setAlpha(Math.round(255 * globalAlpha));
            canvas.drawPath(ringPath, ringFillPaint);

            float sweepStart = model.corner() == Corner.RIGHT ? 180f : 270f;
            outerRimPaint.setAlpha(Math.round(outerRimBaseAlpha * globalAlpha));
            canvas.drawArc(outerRimRect, sweepStart, 90f, false, outerRimPaint);
            innerRimPaint.setAlpha(Math.round(innerRimBaseAlpha * globalAlpha));
            canvas.drawArc(innerRimRect, sweepStart, 90f, false, innerRimPaint);

            drawVisibleApps(canvas, globalAlpha);
            if (model.canRotate()) {
                drawEdgeScrollBars(canvas, globalAlpha);
            }
            canvas.restore();

            // 3. Fading-out and fading-in title/favorite pills above everything.
            if (fadingOutPill != null) {
                drawPillSnapshot(canvas, fadingOutPill, outroEased);
            }
            if (currentPill != null && !closing) {
                drawPillSnapshot(canvas, currentPill, introEased);
            }
        }

        private void drawEdgeScrollBars(Canvas canvas, float globalAlpha) {
            float px = model.pivotX();
            float py = model.pivotY();
            float rIn = model.ringInnerRadius() + 8f * density;
            float rOut = model.ringOuterRadius() - 8f * density;
            if (rOut <= rIn) return;

            float stripThickness = 11f * density;
            float radius = stripThickness * 0.5f;
            ScrollZone active = model.activeZone();
            Corner corner = model.corner();

            boolean bottomActive = active == (corner == Corner.RIGHT ? ScrollZone.COUNTERCLOCKWISE : ScrollZone.CLOCKWISE);
            boolean sideActive = active == (corner == Corner.RIGHT ? ScrollZone.CLOCKWISE : ScrollZone.COUNTERCLOCKWISE);

            float bottomLeft = corner == Corner.RIGHT ? px - rOut : px + rIn;
            float bottomRight = corner == Corner.RIGHT ? px - rIn : px + rOut;
            float bottomThickness = bottomActive ? stripThickness + 3f * density : stripThickness;
            float bottomTop = py - bottomThickness - 3f * density;
            float bottomBot = py - 3f * density;
            zoneRectF.set(bottomLeft, bottomTop, bottomRight, bottomBot);
            drawScaledEdgeBar(canvas, radius, bottomActive ? edgeActivePaint : edgeIdlePaint, globalAlpha);
            // Bottom chevron points DOWN toward bottom screen edge.
            drawEdgeChevron(canvas, zoneRectF, false, 1, bottomActive, globalAlpha);

            float sideTop = py - rOut;
            float sideBottom = py - rIn;
            float sideThickness = sideActive ? stripThickness + 3f * density : stripThickness;
            if (corner == Corner.RIGHT) {
                zoneRectF.set(px - sideThickness - 3f * density, sideTop, px - 3f * density, sideBottom);
            } else {
                zoneRectF.set(3f * density, sideTop, 3f * density + sideThickness, sideBottom);
            }
            drawScaledEdgeBar(canvas, radius, sideActive ? edgeActivePaint : edgeIdlePaint, globalAlpha);
            // Side chevron points outward toward screen edge (> on right, < on left).
            drawEdgeChevron(canvas, zoneRectF, true, corner == Corner.RIGHT ? 1 : -1, sideActive, globalAlpha);
        }

        private void drawScaledEdgeBar(Canvas canvas, float radius, Paint paint, float factor) {
            int origAlpha = paint.getAlpha();
            paint.setAlpha(Math.round(origAlpha * factor));
            canvas.drawRoundRect(zoneRectF, radius, radius, paint);
            paint.setAlpha(origAlpha);
        }

        private void drawEdgeChevron(
                Canvas canvas, RectF rect, boolean horizontalArrow, int sign, boolean active, float globalAlpha) {
            edgeGlyphPaint.setStrokeWidth((active ? 2.2f : 1.7f) * density);
            edgeGlyphPaint.setAlpha(Math.round((active ? 245 : 205) * globalAlpha));
            float cx = rect.centerX();
            float cy = rect.centerY();
            float d = 3.8f * density;
            if (horizontalArrow) {
                float tipX = cx + sign * d * 0.55f;
                float tailX = cx - sign * d * 0.55f;
                canvas.drawLine(tailX, cy - d, tipX, cy, edgeGlyphPaint);
                canvas.drawLine(tailX, cy + d, tipX, cy, edgeGlyphPaint);
            } else {
                float tipY = cy + sign * d * 0.55f;
                float tailY = cy - sign * d * 0.55f;
                canvas.drawLine(cx - d, tailY, cx, tipY, edgeGlyphPaint);
                canvas.drawLine(cx + d, tailY, cx, tipY, edgeGlyphPaint);
            }
        }

        private void drawVisibleApps(Canvas canvas, float globalAlpha) {
            float baseSize = model.iconSizePx();
            drawOrderScratch.clear();
            drawOrderScratch.addAll(model.visibleSlots());
            drawOrderScratch.sort(Comparator.comparingDouble(slot -> displayScaleForSlot(slot.virtualSlot)));
            for (VisibleSlot slot : drawOrderScratch) {
                drawSingleSlot(canvas, slot, baseSize, displayScaleForSlot(slot.virtualSlot), globalAlpha);
            }
        }

        private float displayScaleForSlot(int virtualSlot) {
            Float s = animatedScales.get(virtualSlot);
            return s != null ? s : 1f;
        }

        private void drawSingleSlot(
                Canvas canvas, VisibleSlot slot, float baseSize, float displayScale, float globalAlpha) {
            float drawAlpha = slot.alpha * globalAlpha;
            if (drawAlpha <= 0.02f) return;

            float half = (baseSize * displayScale) * 0.5f;
            float highlightT = Math.max(0f, Math.min(1f, (displayScale - 1f) / (CornerWheelModel.HOVER_SCALE - 1f)));
            if (highlightT > 0.02f) {
                hoverGlowPaint.setAlpha(Math.round(52 * highlightT * drawAlpha));
                canvas.drawCircle(slot.x, slot.y, half + 6f * density, hoverGlowPaint);
            }

            Bitmap bmp = catalog.iconFor(slot.entry);
            iconDestRect.set(slot.x - half, slot.y - half, slot.x + half, slot.y + half);
            if (bmp != null && !bmp.isRecycled()) {
                bitmapPaint.setAlpha(Math.round(255 * drawAlpha));
                canvas.drawBitmap(bmp, null, iconDestRect, bitmapPaint);
            } else {
                catalog.requestIconIfMissing(slot.entry, this::postInvalidateOnAnimation);
                placeholderPaint.setAlpha(Math.round(160 * drawAlpha));
                canvas.drawCircle(slot.x, slot.y, half * 0.85f, placeholderPaint);
            }
        }

        private void drawPillSnapshot(Canvas canvas, PillSnapshot pill, float masterAlpha) {
            float effectiveAlpha = pill.alpha * masterAlpha;
            if (effectiveAlpha <= 0.02f || pill.bounds == null) return;

            float eased = 1f - (1f - pill.alpha) * (1f - pill.alpha);
            float offsetY = (1f - eased) * 4f * density;
            float scale = 0.94f + 0.06f * eased;

            int savedFillAlpha = pillFillPaint.getAlpha();
            int savedFocusAlpha = pillFocusPaint.getAlpha();
            int savedStrokeAlpha = pillStrokePaint.getAlpha();
            int savedTextAlpha = textPaint.getAlpha();
            pillFillPaint.setAlpha(Math.round(savedFillAlpha * effectiveAlpha));
            pillFocusPaint.setAlpha(Math.round(savedFocusAlpha * effectiveAlpha));
            pillStrokePaint.setAlpha(Math.round(savedStrokeAlpha * effectiveAlpha));
            textPaint.setAlpha(Math.round(savedTextAlpha * effectiveAlpha));

            canvas.save();
            try {
                RectBounds bounds = pill.bounds;
                canvas.translate(0f, offsetY);
                canvas.scale(scale, scale, bounds.centerX(), bounds.bottom);

                if (pill.actionPill) {
                    pillRectF.set(bounds.left, bounds.top, bounds.right, bounds.bottom);
                    float radius = bounds.height() * 0.5f;
                    canvas.drawRoundRect(pillRectF, radius, radius, pill.focused ? pillFocusPaint : pillFillPaint);
                    canvas.drawRoundRect(pillRectF, radius, radius, pillStrokePaint);

                    float starRadius = 7.5f * density;
                    float starCenterX = bounds.left + 19f * density;
                    float starCenterY = bounds.centerY();
                    buildStarPath(starPath, starCenterX, starCenterY, starRadius, starRadius * 0.44f);
                    if (pill.favorited) {
                        starFillPaint.setAlpha(Math.round(255 * effectiveAlpha));
                        canvas.drawPath(starPath, starFillPaint);
                    } else {
                        int savedStarAlpha = starOutlinePaint.getAlpha();
                        starOutlinePaint.setAlpha(Math.round(savedStarAlpha * effectiveAlpha));
                        canvas.drawPath(starPath, starOutlinePaint);
                        starOutlinePaint.setAlpha(savedStarAlpha);
                    }

                    textPaint.setTextSize(13f * density);
                    float textCenterX = (starCenterX + starRadius + bounds.right - 8f * density) * 0.5f;
                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    float baseline = bounds.centerY() - (fm.ascent + fm.descent) * 0.5f;
                    canvas.drawText(pill.label, textCenterX, baseline, textPaint);
                } else {
                    textPaint.setTextSize(12.5f * density);
                    String ellipsized = TextUtils.ellipsize(
                        pill.label, textPaint, bounds.width() - 20f * density, TextUtils.TruncateAt.END).toString();
                    float textWidth = textPaint.measureText(ellipsized);
                    float pillWidth = Math.max(44f * density, Math.min(bounds.width(), textWidth + 24f * density));
                    float cx = bounds.centerX();
                    pillRectF.set(cx - pillWidth * 0.5f, bounds.top, cx + pillWidth * 0.5f, bounds.bottom);
                    float r = bounds.height() * 0.5f;
                    canvas.drawRoundRect(pillRectF, r, r, pillFillPaint);
                    canvas.drawRoundRect(pillRectF, r, r, pillStrokePaint);

                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    float baseline = bounds.centerY() - (fm.ascent + fm.descent) * 0.5f;
                    canvas.drawText(ellipsized, pillRectF.centerX(), baseline, textPaint);
                }
            } finally {
                canvas.restore();
                pillFillPaint.setAlpha(savedFillAlpha);
                pillFocusPaint.setAlpha(savedFocusAlpha);
                pillStrokePaint.setAlpha(savedStrokeAlpha);
                textPaint.setAlpha(savedTextAlpha);
            }
        }

        private void buildRingGeometry(Corner corner) {
            ringPath.reset();
            float px = model.pivotX();
            float py = model.pivotY();
            float rOut = model.ringOuterRadius();
            float rIn = model.ringInnerRadius();
            float feather = 12f * density;
            float rMin = Math.max(1f, rIn - feather);
            float rMax = rOut + feather;

            RectF outerBounds = new RectF(px - rMax, py - rMax, px + rMax, py + rMax);
            RectF innerBounds = new RectF(px - rMin, py - rMin, px + rMin, py + rMin);
            if (corner == Corner.RIGHT) {
                ringPath.arcTo(outerBounds, 180f, 90f, true);
                ringPath.arcTo(innerBounds, 270f, -90f, false);
            } else {
                ringPath.arcTo(outerBounds, 270f, 90f, true);
                ringPath.arcTo(innerBounds, 360f, -90f, false);
            }
            ringPath.close();

            outerRimRect.set(px - rOut, py - rOut, px + rOut, py + rOut);
            innerRimRect.set(px - rIn, py - rIn, px + rIn, py + rIn);
        }

        private void applyThemeColors() {
            int nightMode = getContext().getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean dark = nightMode == Configuration.UI_MODE_NIGHT_YES;
            dimPaint.setColor(0xFF000000);
            maxDimAlpha = dark ? 0x68 : 0x52;

            float px = model.pivotX();
            float py = model.pivotY();
            float rIn = model.ringInnerRadius();
            float rOut = model.ringOuterRadius();
            float band = Math.max(1f, rOut - rIn);
            float feather = 12f * density;
            float rMin = Math.max(1f, rIn - feather);
            float rMax = rOut + feather;

            int[] colors = dark
                ? new int[] {
                    0x00000000,
                    0x00000000,
                    0x38000000,
                    0xC62C303A,
                    0xEC22252C,
                    0xEC22252C,
                    0xC8282C35,
                    0x44000000,
                    0x00000000
                }
                : new int[] {
                    0x00000000,
                    0x00000000,
                    0x24000000,
                    0xCCF6F9FC,
                    0xF2EFF3F8,
                    0xF0EFF3F8,
                    0xD8E8EEF5,
                    0x32000000,
                    0x00000000
                };
            float[] stops = new float[] {
                0f,
                rMin / rMax,
                (rIn - 2f * density) / rMax,
                rIn / rMax,
                (rIn + band * 0.14f) / rMax,
                (rIn + band * 0.86f) / rMax,
                rOut / rMax,
                (rOut + 3f * density) / rMax,
                1f
            };
            ringFillPaint.setShader(new RadialGradient(px, py, rMax, colors, stops, Shader.TileMode.CLAMP));

            innerRimPaint.setColor(dark ? 0x3AFFFFFF : 0x80FFFFFF);
            innerRimBaseAlpha = dark ? 0x3A : 0x80;
            innerRimPaint.setStrokeWidth(1.1f * density);

            outerRimPaint.setColor(dark ? 0x30FFFFFF : 0x66FFFFFF);
            outerRimBaseAlpha = dark ? 0x30 : 0x66;
            outerRimPaint.setStrokeWidth(1.1f * density);

            edgeIdlePaint.setColor(dark ? 0x7A7C8492 : 0x6B8D95A2);
            edgeActivePaint.setColor(dark ? 0xDDD0D7E2 : 0xD45A626E);
            edgeGlyphPaint.setColor(dark ? 0xFFF4F6FA : 0xFFFFFFFF);

            hoverGlowPaint.setColor(dark ? 0xFFFFFFFF : 0xFF000000);
            placeholderPaint.setColor(dark ? 0xFF3A3F4B : 0xFFD8DEE8);

            pillFillPaint.setColor(dark ? 0xF22E323B : 0xFAFFFFFF);
            pillFocusPaint.setColor(dark ? 0xFF3E4450 : 0xFFE8EDF5);
            pillStrokePaint.setColor(dark ? 0x38FFFFFF : 0x22000000);
            pillStrokePaint.setStrokeWidth(1f * density);
            starOutlinePaint.setColor(dark ? 0xFFE6E9F0 : 0xFF444A54);
            starOutlinePaint.setStrokeWidth(1.7f * density);
            textPaint.setColor(dark ? 0xFFF2F4F8 : 0xFF1F242D);
        }

        private boolean attachOverlayWindow() {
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
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.setTitle("HypernovaCornerWheel");
            try {
                windowManager.addView(this, lp);
                attached = true;
                return true;
            } catch (Throwable primaryError) {
                try {
                    lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
                    windowManager.addView(this, lp);
                    attached = true;
                    return true;
                } catch (Throwable fallbackError) {
                    HookLog.error("cornerWheelOverlay", fallbackError);
                    return false;
                }
            }
        }

        private void scheduleFrame() {
            choreographer.removeFrameCallback(frameCallback);
            choreographer.postFrameCallback(frameCallback);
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
}
