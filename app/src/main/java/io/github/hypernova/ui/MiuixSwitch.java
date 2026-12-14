// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;
import io.github.hypernova.R;

/** Lightweight capsule switch matching the HyperOS/Miuix toggle style in pure Android View. */
final class MiuixSwitch extends CompoundButton {
    private static final long ANIMATION_MS = 170L;
    private static final PathInterpolator SWITCH_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private final int trackWidthPx;
    private final int trackHeightPx;
    private final int touchHeightPx;
    private final float thumbInsetPx;
    private final int offColor;
    private final int onColor;
    private final int touchSlop;

    private float progress;
    private boolean pressedDown;
    private float downX;
    private ValueAnimator animator;

    MiuixSwitch(Context context) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        trackWidthPx = Math.round(50f * density);
        trackHeightPx = Math.round(28f * density);
        touchHeightPx = Math.round(48f * density);
        thumbInsetPx = 3.5f * density;
        offColor = context.getColor(R.color.switch_off);
        onColor = context.getColor(R.color.accent);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        setButtonDrawable(null);
        setBackground(null);
        setClickable(true);
        setFocusable(true);

        trackPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(Color.WHITE);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = trackWidthPx + getPaddingLeft() + getPaddingRight();
        int desiredH = Math.max(trackHeightPx, touchHeightPx) + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        );
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = isChecked() != checked;
        super.setChecked(checked);
        float target = checked ? 1f : 0f;
        if (!changed && Math.abs(progress - target) < 0.001f) return;
        if (isAttachedToWindow() && isLaidOut() && ValueAnimator.areAnimatorsEnabled()) {
            animateTo(target);
        } else {
            cancelAnimator();
            progress = target;
            invalidate();
        }
    }

    @Override
    public void toggle() {
        super.toggle();
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimator();
        super.onDetachedFromWindow();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                pressedDown = true;
                downX = event.getX();
                invalidate();
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = event.getX() - downX;
                if (Math.abs(dx) > touchSlop && getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
            }
            case MotionEvent.ACTION_UP -> {
                if (pressedDown) {
                    pressedDown = false;
                    float dx = event.getX() - downX;
                    if (Math.abs(dx) > touchSlop) {
                        boolean wantChecked = dx > 0f;
                        if (wantChecked != isChecked()) {
                            setChecked(wantChecked);
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        } else {
                            invalidate();
                        }
                        return true;
                    }
                    invalidate();
                }
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (pressedDown) {
                    pressedDown = false;
                    invalidate();
                }
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int availableW = getWidth() - getPaddingLeft() - getPaddingRight();
        int availableH = getHeight() - getPaddingTop() - getPaddingBottom();
        float left = getPaddingLeft() + (availableW - trackWidthPx) * 0.5f;
        float top = getPaddingTop() + (availableH - trackHeightPx) * 0.5f;
        float radius = trackHeightPx * 0.5f;

        trackRect.set(left, top, left + trackWidthPx, top + trackHeightPx);
        trackPaint.setColor(lerpColor(offColor, onColor, progress));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        float thumbRadius = radius - thumbInsetPx;
        if (pressedDown) {
            thumbRadius *= 1.07f;
        }
        float minCx = trackRect.left + radius;
        float maxCx = trackRect.right - radius;
        float cx = minCx + (maxCx - minCx) * progress;
        float cy = trackRect.centerY();
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint);
    }

    private void animateTo(float target) {
        cancelAnimator();
        animator = ValueAnimator.ofFloat(progress, target);
        animator.setDuration(ANIMATION_MS);
        animator.setInterpolator(SWITCH_EASE);
        animator.addUpdateListener(frame -> {
            progress = (float) frame.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private static int lerpColor(int start, int end, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int a = Math.round(Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * t);
        int r = Math.round(Color.red(start) + (Color.red(end) - Color.red(start)) * t);
        int g = Math.round(Color.green(start) + (Color.green(end) - Color.green(start)) * t);
        int b = Math.round(Color.blue(start) + (Color.blue(end) - Color.blue(start)) * t);
        return Color.argb(a, r, g, b);
    }
}
