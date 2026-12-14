// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import io.github.hypernova.R;

/** Thick capsule slider with rounded blue progress fill and an inset white thumb circle. */
final class MiuixSlider extends View {
    interface OnChangeListener {
        void onStartTrackingTouch(MiuixSlider slider);
        void onProgressChanged(MiuixSlider slider, int progress, boolean fromUser);
        void onStopTrackingTouch(MiuixSlider slider);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();

    private final int trackHeightPx;
    private final int touchHeightPx;
    private final float thumbInsetPx;

    private int max = 100;
    private int progress;
    private boolean tracking;
    private OnChangeListener listener;

    MiuixSlider(Context context) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        trackHeightPx = Math.round(28f * density);
        touchHeightPx = Math.round(48f * density);
        thumbInsetPx = 4f * density;

        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(context.getColor(R.color.slider_track));

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(context.getColor(R.color.accent));

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(Color.WHITE);

        setFocusable(true);
        setClickable(true);
    }

    void setMax(int max) {
        this.max = Math.max(0, max);
        if (this.progress > this.max) {
            this.progress = this.max;
        }
        invalidate();
    }

    int getProgress() {
        return progress;
    }

    void setProgress(int value) {
        setProgressInternal(value, false);
    }

    void setOnChangeListener(OnChangeListener listener) {
        this.listener = listener;
    }

    static int progressForTouchX(float touchX, float trackLeft, float trackWidth, float capRadius, int max) {
        if (max <= 0) return 0;
        float travel = Math.max(1f, trackWidth - capRadius * 2f);
        float fraction = (touchX - (trackLeft + capRadius)) / travel;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        return Math.round(clamped * max);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredH = Math.max(trackHeightPx, touchHeightPx) + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(
            resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        );
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                getParent().requestDisallowInterceptTouchEvent(true);
                tracking = true;
                if (listener != null) listener.onStartTrackingTouch(this);
                updateFromTouch(event.getX(), true);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (tracking) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    updateFromTouch(event.getX(), true);
                }
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tracking) {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        updateFromTouch(event.getX(), true);
                        performClick();
                    }
                    tracking = false;
                    getParent().requestDisallowInterceptTouchEvent(false);
                    if (listener != null) listener.onStopTrackingTouch(this);
                }
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.SeekBar.class.getName());
        if (max > 0) {
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, max, progress));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float width = Math.max(0f, right - left);
        if (width <= 0f) return;

        int availableH = getHeight() - getPaddingTop() - getPaddingBottom();
        float top = getPaddingTop() + (availableH - trackHeightPx) * 0.5f;
        float bottom = top + trackHeightPx;
        float capRadius = trackHeightPx * 0.5f;

        trackRect.set(left, top, right, bottom);
        canvas.drawRoundRect(trackRect, capRadius, capRadius, trackPaint);

        float fraction = max > 0 ? Math.max(0f, Math.min(1f, progress / (float) max)) : 0f;
        float travel = Math.max(0f, width - trackHeightPx);
        float thumbCenterX = left + capRadius + travel * fraction;
        float fillRight = Math.min(right, thumbCenterX + capRadius);

        fillRect.set(left, top, Math.max(left + trackHeightPx, fillRight), bottom);
        canvas.drawRoundRect(fillRect, capRadius, capRadius, fillPaint);

        float thumbRadius = Math.max(2f, capRadius - thumbInsetPx);
        if (tracking) {
            thumbRadius = Math.min(capRadius - 2f, thumbRadius * 1.06f);
        }
        canvas.drawCircle(thumbCenterX, trackRect.centerY(), thumbRadius, thumbPaint);
    }

    private void updateFromTouch(float touchX, boolean fromUser) {
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float width = Math.max(0f, right - left);
        float capRadius = trackHeightPx * 0.5f;
        int next = progressForTouchX(touchX, left, width, capRadius, max);
        setProgressInternal(next, fromUser);
    }

    private void setProgressInternal(int value, boolean fromUser) {
        int clamped = Math.max(0, Math.min(max, value));
        boolean changed = clamped != this.progress;
        this.progress = clamped;
        if (changed) {
            if (fromUser) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            if (listener != null) {
                listener.onProgressChanged(this, clamped, fromUser);
            }
        }
        invalidate();
    }
}
