package io.github.hypernova.feature.sidebar;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Decision;
import io.github.hypernova.hook.HookLog;
import java.util.ArrayList;
import java.util.List;

/**
 * Installs portrait bottom-corner diagonal swipe detection in com.miui.home
 * (NavStubView and GestureStubView) to drive the freeform quarter-ring wheel.
 */
public final class CornerWheelHook {
    private static boolean installed;

    private CornerWheelHook() { }

    public static void install(Context context, ClassLoader loader) {
        if (installed || context == null || loader == null) return;
        Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        CornerAppCatalog catalog = new CornerAppCatalog(appContext);
        catalog.preloadAsync();
        CornerWheelOverlay overlay = new CornerWheelOverlay(appContext, catalog);
        Controller controller = new Controller(appContext, overlay);

        boolean hookedAny = false;
        hookedAny |= hookViewClass(loader, "com.miui.home.recents.NavStubView", true, controller);
        hookedAny |= hookViewClass(loader, "com.miui.home.recents.GestureStubView", false, controller);
        if (hookedAny) {
            installed = true;
            HookLog.info("cornerWheel hooked");
        }
    }

    private static boolean hookViewClass(
            ClassLoader loader, String className, boolean isNavStub, Controller controller) {
        Class<?> cls = XposedHelpers.findClassIfExists(className, loader);
        if (cls == null) {
            HookLog.info("cornerWheel skipped missing class " + className);
            return false;
        }
        try {
            XposedHelpers.findAndHookMethod(cls, "onTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    controller.onTouchEvent(param, isNavStub);
                }
            });
            return true;
        } catch (Throwable t) {
            HookLog.error("cornerWheel:" + cls.getSimpleName(), t);
            return false;
        }
    }

    private static final class Controller {
        private final Context appContext;
        private final WindowManager windowManager;
        private final KeyguardManager keyguardManager;
        private final CornerWheelOverlay overlay;
        private final CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        private final List<MotionEvent> bufferedEvents = new ArrayList<>();

        private Object activeView;
        private boolean replaying;
        private boolean consumedUntilUp;
        private int trackedScreenW;
        private int trackedScreenH;
        private float trackedDensity = 1f;

        Controller(Context appContext, CornerWheelOverlay overlay) {
            this.appContext = appContext;
            this.windowManager = appContext.getSystemService(WindowManager.class);
            this.keyguardManager = appContext.getSystemService(KeyguardManager.class);
            this.overlay = overlay;
            this.overlay.setOnExternalDismiss(() -> {
                trigger.forceDismiss();
                recycleBuffered();
                activeView = null;
                consumedUntilUp = true;
            });
        }

        void onTouchEvent(XC_MethodHook.MethodHookParam param, boolean isNavStub) {
            if (replaying) return;
            Object rawArg = param.args != null && param.args.length > 0 ? param.args[0] : null;
            if (!(rawArg instanceof MotionEvent ev)) return;

            Object view = param.thisObject;
            int action = ev.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                handleDown(param, view, ev, isNavStub);
                return;
            }
            if (view != activeView) return;

            if (consumedUntilUp) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    resetStream();
                }
                param.setResult(true);
                return;
            }

            switch (action) {
                case MotionEvent.ACTION_POINTER_DOWN -> handlePointerDown(param, view);
                case MotionEvent.ACTION_MOVE -> handleMove(param, view, ev);
                case MotionEvent.ACTION_POINTER_UP -> handlePointerUp(param, view, ev);
                case MotionEvent.ACTION_UP -> handleUp(param, view, ev);
                case MotionEvent.ACTION_CANCEL -> handleCancel(param, view);
                default -> {
                    if (trigger.state() == CornerSwipeTrigger.State.ACTIVE) {
                        param.setResult(true);
                    }
                }
            }
        }

        private void handleDown(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev, boolean isNavStub) {
            overlay.dismiss();
            resetStream();

            int[] dims = resolveScreenDimensions();
            trackedScreenW = dims[0];
            trackedScreenH = dims[1];
            trackedDensity = appContext.getResources().getDisplayMetrics().density;
            float hotHeightPx = isNavStub ? readHotSpaceHeight(view) : 0f;
            boolean unlocked = isDeviceUnlocked(view);

            Decision decision = trigger.onDown(
                ev.getPointerId(0),
                ev.getRawX(),
                ev.getRawY(),
                trackedScreenW,
                trackedScreenH,
                trackedDensity,
                hotHeightPx,
                true,
                unlocked);
            if (decision == Decision.BUFFER_ARMING) {
                activeView = view;
                bufferedEvents.add(MotionEvent.obtain(ev));
                param.setResult(true);
            }
        }

        private void handlePointerDown(XC_MethodHook.MethodHookParam param, Object view) {
            Decision decision = trigger.onPointerDown();
            if (decision == Decision.ABANDON_REPLAY) {
                replayBufferedAndReleaseToView(view);
            } else if (decision == Decision.CANCEL_WHEEL) {
                overlay.dismiss();
                recycleBuffered();
                consumedUntilUp = true;
                param.setResult(true);
            }
        }

        private void handleMove(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev) {
            Decision decision = trigger.onMove(ev.getPointerId(0), ev.getRawX(), ev.getRawY());
            switch (decision) {
                case BUFFER_ARMING -> {
                    bufferedEvents.add(MotionEvent.obtain(ev));
                    param.setResult(true);
                }
                case ABANDON_REPLAY -> replayBufferedAndReleaseToView(view);
                case TRIGGER_WHEEL -> {
                    recycleBuffered();
                    overlay.show(
                        trigger.corner(),
                        trackedScreenW,
                        trackedScreenH,
                        trackedDensity,
                        ev.getRawX(),
                        ev.getRawY());
                    param.setResult(true);
                }
                case UPDATE_WHEEL -> {
                    overlay.updatePointer(ev.getRawX(), ev.getRawY());
                    param.setResult(true);
                }
                default -> {
                }
            }
        }

        private void handlePointerUp(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev) {
            int idx = ev.getActionIndex();
            Decision decision = trigger.onPointerUp(ev.getPointerId(idx), ev.getPointerCount());
            if (decision == Decision.ABANDON_REPLAY) {
                replayBufferedAndReleaseToView(view);
            } else if (decision == Decision.RELEASE_WHEEL) {
                overlay.releaseAndExecute(ev.getRawX(), ev.getRawY());
                resetStream();
                consumedUntilUp = ev.getPointerCount() > 1;
                param.setResult(true);
            }
        }

        private void handleUp(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev) {
            Decision decision = trigger.onUp();
            if (decision == Decision.ABANDON_REPLAY) {
                replayBufferedAndReleaseToView(view);
            } else if (decision == Decision.RELEASE_WHEEL) {
                overlay.releaseAndExecute(ev.getRawX(), ev.getRawY());
                resetStream();
                param.setResult(true);
            } else {
                resetStream();
            }
        }

        private void handleCancel(XC_MethodHook.MethodHookParam param, Object view) {
            Decision decision = trigger.onCancel();
            if (decision == Decision.ABANDON_REPLAY) {
                replayBufferedAndReleaseToView(view);
            } else if (decision == Decision.CANCEL_WHEEL) {
                overlay.dismiss();
                resetStream();
                param.setResult(true);
            } else {
                resetStream();
            }
        }

        private void replayBufferedAndReleaseToView(Object view) {
            if (view instanceof View target && !bufferedEvents.isEmpty()) {
                List<MotionEvent> toReplay = new ArrayList<>(bufferedEvents);
                bufferedEvents.clear();
                replaying = true;
                try {
                    for (MotionEvent copy : toReplay) {
                        target.onTouchEvent(copy);
                    }
                } catch (Throwable t) {
                    HookLog.error("cornerWheelReplay", t);
                } finally {
                    replaying = false;
                    for (MotionEvent copy : toReplay) copy.recycle();
                }
            } else {
                recycleBuffered();
            }
            activeView = null;
        }

        private int[] resolveScreenDimensions() {
            if (windowManager != null) {
                try {
                    Rect bounds = windowManager.getMaximumWindowMetrics().getBounds();
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        return new int[] { bounds.width(), bounds.height() };
                    }
                } catch (Throwable ignored) {
                }
            }
            DisplayMetrics dm = appContext.getResources().getDisplayMetrics();
            return new int[] { dm.widthPixels, dm.heightPixels };
        }

        private float readHotSpaceHeight(Object view) {
            try {
                Object res = XposedHelpers.callMethod(view, "getHotSpaceHeight");
                if (res instanceof Number n) return n.floatValue();
            } catch (Throwable ignored) {
            }
            return 0f;
        }

        private boolean isDeviceUnlocked(Object view) {
            if (keyguardManager != null && keyguardManager.isKeyguardLocked()) return false;
            try {
                if (XposedHelpers.getBooleanField(view, "mIsKeyguardLocked")) return false;
            } catch (Throwable ignored) {
            }
            return true;
        }

        private void resetStream() {
            trigger.reset();
            recycleBuffered();
            activeView = null;
            consumedUntilUp = false;
        }

        private void recycleBuffered() {
            for (MotionEvent ev : bufferedEvents) ev.recycle();
            bufferedEvents.clear();
        }
    }
}
