// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import android.app.BroadcastOptions;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import de.robv.android.xposed.XC_MethodHook;
import io.github.hypernova.config.Feature;
import io.github.hypernova.hook.HookLog;

import static de.robv.android.xposed.XposedHelpers.*;

/** RemoteViews cannot receive drag events. Intercept only our two arcs in the verified Home host. */
public final class PowerWidgetHook {
    private static final String PROVIDER = Feature.PACKAGE + ".feature.power.PowerWidget";
    private static final String DRAG = Feature.PACKAGE + ".powerDrag";
    private static final int NORMAL_STATE = 7;

    private record Drag(ImageView image, Drawable original, PowerDial dial, ThresholdArc side,
                        Matrix toImage, float[] point) {}

    public static void install(ClassLoader loader, SharedPreferences prefs) {
        // SuperDraglayer ignores requestDisallowInterceptTouchEvent(true). Its swipe flags
        // only cover SwipeTouchController, so guard the whole controller selection for this touch.
        findAndHookMethod("com.miui.home.launcher.SuperDraglayer", loader, "findActiveController",
                MotionEvent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                MotionEvent event = (MotionEvent) p.args[0];
                Object claimed = getAdditionalInstanceField(p.thisObject, DRAG);
                if (!(claimed instanceof Long start)) return;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL || event.getDownTime() != start) {
                    removeAdditionalInstanceField(p.thisObject, DRAG);
                }
                if (action != MotionEvent.ACTION_DOWN && event.getDownTime() == start) p.setResult(false);
            }
        });
        findAndHookMethod("com.miui.home.launcher.LauncherAppWidgetHostView", loader, "dispatchTouchEvent",
                MotionEvent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                AppWidgetHostView host = (AppWidgetHostView) p.thisObject;
                MotionEvent event = (MotionEvent) p.args[0];
                int action = event.getActionMasked();
                AppWidgetProviderInfo info = host.getAppWidgetInfo();
                if (info == null || info.provider == null || !Feature.PACKAGE.equals(info.provider.getPackageName())
                        || !PROVIDER.equals(info.provider.getClassName()) || host.getAppWidgetId() <= 0) return;
                Object state = getAdditionalInstanceField(host, DRAG);
                Drag drag = state instanceof Drag current ? current : null;
                if (action == MotionEvent.ACTION_DOWN) {
                    if (state != null) removeAdditionalInstanceField(host, DRAG);
                    Object launcher = getObjectField(host, "mLauncher");
                    // BaseLauncher.isInEditing() checks mEditingState != 7. Enumerating launcher
                    // methods via callMethod also resolves the missing NewHomeView return type.
                    if (launcher == null || getIntField(launcher, "mEditingState") != NORMAL_STATE) return;
                    View content = host.getChildAt(0);
                    if (content == null || !(content.findViewById(android.R.id.icon) instanceof ImageView image)) return;
                    // MotionEvent is already in host coordinates, including Home's widget scaling.
                    Matrix toImage = new Matrix();
                    host.transformMatrixToGlobal(toImage);
                    image.transformMatrixToLocal(toImage);
                    float[] point = {event.getX(), event.getY()};
                    toImage.mapPoints(point);
                    ThresholdArc side = ThresholdArc.hit(
                            PowerDial.coordinate(point[0], image.getWidth(), image),
                            PowerDial.coordinate(point[1], image.getHeight(), image));
                    if (side == null) return;
                    View left = content.findViewById(android.R.id.button1);
                    View right = content.findViewById(android.R.id.button2);
                    if (left == null || right == null) return;
                    PowerDial dial = new PowerDial(prefs, left.getVisibility() == View.VISIBLE,
                            right.getVisibility() == View.VISIBLE);
                    if (!dial.canAdjust(side)) return;
                    Object layer = getObjectField(launcher, "mDragLayer");
                    if (layer == null) return;
                    setAdditionalInstanceField(layer, DRAG, event.getDownTime());
                    drag = new Drag(image, image.getDrawable(), dial, side, toImage, point);
                    setAdditionalInstanceField(host, DRAG, drag);
                    image.setImageDrawable(drag.dial);
                    host.requestDisallowInterceptTouchEvent(true);
                } else if (Boolean.FALSE.equals(state)) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        removeAdditionalInstanceField(host, DRAG);
                    }
                    p.setResult(true);
                    return;
                }
                if (drag == null) return;
                p.setResult(true);
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || event.getPointerCount() > 1) {
                    removeAdditionalInstanceField(host, DRAG);
                    host.requestDisallowInterceptTouchEvent(false);
                    if (action != MotionEvent.ACTION_UP) {
                        drag.image.setImageDrawable(drag.original);
                        if (action != MotionEvent.ACTION_CANCEL) setAdditionalInstanceField(host, DRAG, Boolean.FALSE);
                        return;
                    }
                }
                if (action != MotionEvent.ACTION_DOWN) {
                    drag.point[0] = event.getX();
                    drag.point[1] = event.getY();
                    drag.toImage.mapPoints(drag.point);
                }
                int value = drag.dial.adjust(drag.side,
                        PowerDial.coordinate(drag.point[1], drag.image.getHeight(), drag.image));
                if (action != MotionEvent.ACTION_UP) return;
                Intent save = new Intent(PowerWidget.ADJUST).setClassName(Feature.PACKAGE, PROVIDER)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, host.getAppWidgetId())
                        .putExtra("saver", drag.side == ThresholdArc.SAVER).putExtra("value", value);
                try {
                    host.getContext().sendBroadcast(save, null,
                            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
                } catch (RuntimeException error) {
                    drag.image.setImageDrawable(drag.original);
                    HookLog.error("power widget save", error);
                }
            }
        });
        HookLog.info("power widget direct drag installed");
    }
}
