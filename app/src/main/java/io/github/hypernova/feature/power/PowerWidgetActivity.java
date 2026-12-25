// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;
import io.github.hypernova.HypernovaApp;
import io.github.hypernova.R;

/** Enlarged controls for a center tap and for launchers without the Home touch hook. */
public final class PowerWidgetActivity extends Activity {
    private HypernovaApp app;
    private ImageView image;
    private View lock;
    private final ValueAnimator animation = new ValueAnimator();
    private PowerDial dial;
    private ThresholdArc side;
    private final Runnable bind = this::refresh;
    private final Runnable unavailable = () -> {
        Toast.makeText(this, "配置不可用，请打开 HYPERNOVA 检查激活状态", Toast.LENGTH_SHORT).show();
        finish();
    };

    @SuppressLint("ClickableViewAccessibility")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (HypernovaApp) getApplication();
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        setFinishOnTouchOutside(true);
        image = new ImageView(this);
        image.setForceDarkAllowed(false);
        var metrics = getResources().getDisplayMetrics();
        int size = Math.min(Math.round(300 * metrics.density), Math.min(metrics.widthPixels, metrics.heightPixels) * 4 / 5);
        FrameLayout panel = new FrameLayout(this);
        panel.setForceDarkAllowed(false);
        panel.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        panel.setMotionEventSplittingEnabled(false);
        panel.addView(image);
        lock = new View(this);
        lock.setOnClickListener(v -> toggleLock());
        lock.setFocusable(true);
        animation.setDuration(190);
        animation.addUpdateListener(a -> {
            dial.lockOpen = (float) a.getAnimatedValue();
            dial.invalidateSelf();
        });
        float scale = size / (2 * ThresholdArc.CENTER);
        int target = Math.round(2 * ThresholdArc.LOCK_HALF_SIZE * scale);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(target, target, Gravity.TOP | Gravity.START);
        params.leftMargin = params.topMargin = Math.round((ThresholdArc.LOCK_CENTER - ThresholdArc.LOCK_HALF_SIZE) * scale);
        panel.addView(lock, params);
        setContentView(panel);
        getWindow().setLayout(size, size);
        image.setOnTouchListener((v, event) -> {
            if (dial == null) return false;
            float y = PowerDial.coordinate(event.getY(), image.getHeight(), image);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                side = ThresholdArc.hit(PowerDial.coordinate(event.getX(), image.getWidth(), image), y);
            }
            if (!dial.canAdjust(side)) return false;
            if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() > 1) {
                refresh();
                return true;
            }
            int value = dial.adjust(side, y);
            if (action == MotionEvent.ACTION_UP) {
                PowerWidget.save(app, side, value);
                refresh();
            }
            return true;
        });
        app.addConnectionListener(bind);
        refresh();
    }

    private void refresh() {
        side = null;
        animation.cancel();
        PowerDial previous = dial;
        dial = app.preferences() == null ? null : PowerDial.read(app);
        lock.setVisibility(dial == null ? View.INVISIBLE : View.VISIBLE);
        image.removeCallbacks(unavailable);
        if (dial == null) {
            image.setImageResource(R.mipmap.ic_hypernova);
            image.postDelayed(unavailable, 5000);
        } else {
            image.setImageDrawable(dial);
            lock.setContentDescription(dial.locked ? "解锁小组件阈值" : "锁定小组件阈值");
            lock.setStateDescription(dial.locked ? "已锁定" : "已解锁");
            if (previous != null && previous.lockOpen != dial.lockOpen) {
                animation.setFloatValues(previous.lockOpen, dial.lockOpen);
                animation.start();
            }
        }
        image.setContentDescription(dial == null ? "等待模块配置" : dial.description());
    }

    private void toggleLock() {
        if (dial == null || app.preferences() == null) return;
        boolean saved;
        try {
            saved = app.preferences().edit().putBoolean(PowerDial.LOCK_KEY, !dial.locked).commit();
        } catch (io.github.libxposed.service.XposedService.ServiceException error) {
            saved = false;
        }
        if (!saved) {
            Toast.makeText(this, "锁定状态保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        refresh();
        PowerWidget.refresh(app);
    }

    @Override protected void onDestroy() {
        animation.cancel();
        image.removeCallbacks(unavailable);
        app.removeConnectionListener(bind);
        super.onDestroy();
    }
}
