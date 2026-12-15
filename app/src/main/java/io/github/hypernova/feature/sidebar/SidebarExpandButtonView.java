package io.github.hypernova.feature.sidebar;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ButtonIcon;

/**
 * Custom vector icon button pinned at the bottom of the native sidebar pill.
 * Renders resolution-independent glyphs for "全部应用", "工具箱", and "收起" with smooth morphs.
 */
public final class SidebarExpandButtonView extends View {
    public static final class VectorGlyphView extends View {
        public enum Kind { SEARCH, EDIT, CLEAR }

        private final Kind kind;
        private final float density;
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();

        public VectorGlyphView(Context context, Kind kind, int tintColor) {
            super(context);
            this.kind = kind;
            this.density = context.getResources().getDisplayMetrics().density;
            this.strokePaint.setStyle(Paint.Style.STROKE);
            this.strokePaint.setStrokeCap(Paint.Cap.ROUND);
            this.strokePaint.setStrokeJoin(Paint.Join.ROUND);
            this.strokePaint.setColor(tintColor);
            this.fillPaint.setStyle(Paint.Style.FILL);
            this.fillPaint.setColor(tintColor);
        }

        public void setTintColor(int tintColor) {
            this.strokePaint.setColor(tintColor);
            this.fillPaint.setColor(tintColor);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float unit = Math.min(w, h) * 0.5f;

            switch (kind) {
                case SEARCH -> {
                    strokePaint.setStrokeWidth(Math.max(1.5f * density, unit * 0.19f));
                    float r = unit * 0.52f;
                    float gcx = cx - unit * 0.10f;
                    float gcy = cy - unit * 0.10f;
                    canvas.drawCircle(gcx, gcy, r, strokePaint);
                    float diag = (float) (r / Math.sqrt(2.0));
                    canvas.drawLine(
                        gcx + diag,
                        gcy + diag,
                        gcx + unit * 0.78f,
                        gcy + unit * 0.78f,
                        strokePaint);
                }
                case EDIT -> {
                    strokePaint.setStrokeWidth(Math.max(1.5f * density, unit * 0.18f));
                    float box = unit * 0.62f;
                    rect.set(cx - box, cy - box * 0.85f, cx + box * 0.85f, cy + box);
                    path.reset();
                    // Open-top-right rounded square frame.
                    path.moveTo(cx + box * 0.18f, rect.top);
                    path.lineTo(rect.left + 2.2f * density, rect.top);
                    path.quadTo(rect.left, rect.top, rect.left, rect.top + 2.2f * density);
                    path.lineTo(rect.left, rect.bottom - 2.2f * density);
                    path.quadTo(rect.left, rect.bottom, rect.left + 2.2f * density, rect.bottom);
                    path.lineTo(rect.right - 2.2f * density, rect.bottom);
                    path.quadTo(rect.right, rect.bottom, rect.right, rect.bottom - 2.2f * density);
                    path.lineTo(rect.right, cy - box * 0.10f);
                    canvas.drawPath(path, strokePaint);
                    // Diagonal edit stroke from center toward top-right.
                    canvas.drawLine(
                        cx - unit * 0.12f,
                        cy + unit * 0.12f,
                        cx + box * 0.82f,
                        cy - box * 0.82f,
                        strokePaint);
                }
                case CLEAR -> {
                    strokePaint.setStrokeWidth(Math.max(1.5f * density, unit * 0.22f));
                    float d = unit * 0.48f;
                    canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint);
                    canvas.drawLine(cx - d, cy + d, cx + d, cy - d, strokePaint);
                }
            }
        }
    }

    private static final PathInterpolator MORPH_INTERPOLATOR = new PathInterpolator(0.20f, 0.90f, 0.25f, 1.0f);

    private final float density;
    private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF boxRect = new RectF();
    private final Path tempPath = new Path();

    private ButtonIcon currentIcon = ButtonIcon.ALL_APPS;
    private ButtonIcon previousIcon = ButtonIcon.ALL_APPS;
    private float morphProgress = 1f;
    private boolean leftSide;
    private boolean lightSurface;
    private ValueAnimator morphAnimator;

    public SidebarExpandButtonView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;

        pillFillPaint.setStyle(Paint.Style.FILL);
        pillFillPaint.setColor(0x2BFFFFFF);

        pillStrokePaint.setStyle(Paint.Style.STROKE);
        pillStrokePaint.setStrokeWidth(Math.max(1f, 0.8f * density));
        pillStrokePaint.setColor(0x26FFFFFF);

        glyphFillPaint.setStyle(Paint.Style.FILL);
        glyphFillPaint.setColor(0xF5FFFFFF);

        glyphStrokePaint.setStyle(Paint.Style.STROKE);
        glyphStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        glyphStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        glyphStrokePaint.setColor(0xF5FFFFFF);

        setClickable(true);
        setFocusable(false);
        setContentDescription(SidebarAllAppsModel.buttonContentDescription(currentIcon));
    }

    private int baseGlyphAlpha = 0xF5;

    public void setLeftSide(boolean leftSide) {
        if (this.leftSide != leftSide) {
            this.leftSide = leftSide;
            invalidate();
        }
    }

    public void setLightSurface(boolean lightSurface) {
        if (this.lightSurface != lightSurface) {
            this.lightSurface = lightSurface;
            if (lightSurface) {
                pillFillPaint.setColor(0x14000000);
                pillStrokePaint.setColor(0x14000000);
                glyphFillPaint.setColor(0xE0181A1F);
                glyphStrokePaint.setColor(0xE0181A1F);
                baseGlyphAlpha = 0xE0;
            } else {
                pillFillPaint.setColor(0x2BFFFFFF);
                pillStrokePaint.setColor(0x26FFFFFF);
                glyphFillPaint.setColor(0xF5FFFFFF);
                glyphStrokePaint.setColor(0xF5FFFFFF);
                baseGlyphAlpha = 0xF5;
            }
            invalidate();
        }
    }

    public void setIconState(ButtonIcon targetIcon, boolean animate) {
        if (targetIcon == null) targetIcon = ButtonIcon.ALL_APPS;
        setContentDescription(SidebarAllAppsModel.buttonContentDescription(targetIcon));
        if (targetIcon == currentIcon && morphProgress >= 0.99f) return;

        if (!animate || !isAttachedToWindow()) {
            cancelMorph();
            previousIcon = targetIcon;
            currentIcon = targetIcon;
            morphProgress = 1f;
            invalidate();
            return;
        }

        previousIcon = currentIcon;
        currentIcon = targetIcon;
        morphProgress = 0f;
        cancelMorph();
        morphAnimator = ValueAnimator.ofFloat(0f, 1f);
        morphAnimator.setDuration(190L);
        morphAnimator.setInterpolator(MORPH_INTERPOLATOR);
        morphAnimator.addUpdateListener(anim -> {
            morphProgress = (float) anim.getAnimatedValue();
            invalidate();
        });
        morphAnimator.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).start();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            animate().scaleX(1f).scaleY(1f).setDuration(150L).setInterpolator(MORPH_INTERPOLATOR).start();
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelMorph();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float pillSize = Math.min(36f * density, Math.min(w - 8f * density, h - 6f * density));
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float half = pillSize * 0.5f;
        float corner = 11f * density;
        boxRect.set(cx - half, cy - half, cx + half, cy + half);
        canvas.drawRoundRect(boxRect, corner, corner, pillFillPaint);
        canvas.drawRoundRect(boxRect, corner, corner, pillStrokePaint);

        if (morphProgress < 0.99f && previousIcon != currentIcon) {
            float outAlpha = Math.max(0f, 1f - morphProgress * 1.4f);
            float outScale = 1f - 0.35f * morphProgress;
            if (outAlpha > 0.01f) {
                drawGlyphTransformed(canvas, previousIcon, cx, cy, outScale, outAlpha);
            }
            float inAlpha = Math.min(1f, Math.max(0f, (morphProgress - 0.15f) / 0.85f));
            float inScale = 0.65f + 0.35f * morphProgress;
            if (inAlpha > 0.01f) {
                drawGlyphTransformed(canvas, currentIcon, cx, cy, inScale, inAlpha);
            }
        } else {
            drawGlyphTransformed(canvas, currentIcon, cx, cy, 1f, 1f);
        }
    }

    private void drawGlyphTransformed(
            Canvas canvas, ButtonIcon icon, float cx, float cy, float scale, float alphaFactor) {
        canvas.save();
        canvas.scale(scale, scale, cx, cy);
        int alpha = Math.round(baseGlyphAlpha * alphaFactor);
        glyphFillPaint.setAlpha(alpha);
        glyphStrokePaint.setAlpha(alpha);

        switch (icon) {
            case ALL_APPS -> drawAllAppsGrid(canvas, cx, cy);
            case TOOLBOX -> drawToolboxGlyph(canvas, cx, cy);
            case COLLAPSE -> drawCollapseChevron(canvas, cx, cy);
        }
        canvas.restore();
    }

    private void drawAllAppsGrid(Canvas canvas, float cx, float cy) {
        float cell = 7.2f * density;
        float gap = 2.8f * density;
        float r = 2.1f * density;
        float total = cell * 2f + gap;
        float left0 = cx - total * 0.5f;
        float top0 = cy - total * 0.5f;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 2; col++) {
                float l = left0 + col * (cell + gap);
                float t = top0 + row * (cell + gap);
                boxRect.set(l, t, l + cell, t + cell);
                canvas.drawRoundRect(boxRect, r, r, glyphFillPaint);
            }
        }
    }

    private void drawToolboxGlyph(Canvas canvas, float cx, float cy) {
        glyphStrokePaint.setStrokeWidth(1.85f * density);
        float bodyW = 16.5f * density;
        float bodyH = 11.2f * density;
        float bodyTop = cy - bodyH * 0.32f;
        float bodyBot = bodyTop + bodyH;
        float bodyL = cx - bodyW * 0.5f;
        float bodyR = cx + bodyW * 0.5f;

        // Top handle arch.
        float handleW = 7.4f * density;
        float handleH = 3.2f * density;
        tempPath.reset();
        tempPath.moveTo(cx - handleW * 0.5f, bodyTop);
        tempPath.lineTo(cx - handleW * 0.5f, bodyTop - handleH + 1.3f * density);
        tempPath.quadTo(
            cx - handleW * 0.5f, bodyTop - handleH,
            cx - handleW * 0.5f + 1.3f * density, bodyTop - handleH);
        tempPath.lineTo(cx + handleW * 0.5f - 1.3f * density, bodyTop - handleH);
        tempPath.quadTo(
            cx + handleW * 0.5f, bodyTop - handleH,
            cx + handleW * 0.5f, bodyTop - handleH + 1.3f * density);
        tempPath.lineTo(cx + handleW * 0.5f, bodyTop);
        canvas.drawPath(tempPath, glyphStrokePaint);

        // Rounded toolbox body.
        boxRect.set(bodyL, bodyTop, bodyR, bodyBot);
        canvas.drawRoundRect(boxRect, 2.8f * density, 2.8f * density, glyphStrokePaint);

        // Lid divider seam & central latch notch.
        float seamY = bodyTop + bodyH * 0.42f;
        canvas.drawLine(bodyL + 1.1f * density, seamY, bodyR - 1.1f * density, seamY, glyphStrokePaint);
        float latchHalfW = 2.0f * density;
        canvas.drawLine(cx - latchHalfW, seamY, cx + latchHalfW, seamY, glyphStrokePaint);
        canvas.drawLine(cx, seamY, cx, seamY + 2.1f * density, glyphStrokePaint);
    }

    private void drawCollapseChevron(Canvas canvas, float cx, float cy) {
        glyphStrokePaint.setStrokeWidth(2.3f * density);
        float halfW = 3.3f * density;
        float halfH = 6.2f * density;
        float dir = leftSide ? -1f : 1f;
        tempPath.reset();
        tempPath.moveTo(cx - dir * halfW * 0.65f, cy - halfH);
        tempPath.lineTo(cx + dir * halfW, cy);
        tempPath.lineTo(cx - dir * halfW * 0.65f, cy + halfH);
        canvas.drawPath(tempPath, glyphStrokePaint);
    }

    private void cancelMorph() {
        if (morphAnimator != null) {
            morphAnimator.cancel();
            morphAnimator = null;
        }
    }
}
