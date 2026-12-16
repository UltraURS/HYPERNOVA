package io.github.hypernova.feature.sidebar;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Region;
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
import java.util.function.Supplier;

/**
 * Installs portrait/landscape bottom-corner diagonal swipe detection across com.miui.home surfaces:
 * SuperDraglayer (home screen), NavStubView (in-app bottom edge), and GestureStubView (lower side edges).
 */
public final class CornerWheelHook {
    private static final String SESSION = "hypernova_corner_session";
    private static final String STALE_REGION = "hypernova_corner_stale_region";
    private static boolean installed;

    private CornerWheelHook() { }

    public static void install(Context context, ClassLoader loader, int speedTenths) {
        install(context, loader, speedTenths, null);
    }

    public static void install(
            Context context, ClassLoader loader, int speedTenths, android.content.SharedPreferences remotePrefs) {
        install(context, loader, true, false, speedTenths, remotePrefs);
    }

    public static void install(
            Context context,
            ClassLoader loader,
            boolean portraitEnabled,
            boolean landscapeEnabled,
            int speedTenths,
            android.content.SharedPreferences remotePrefs) {
        if (installed || (!portraitEnabled && !landscapeEnabled) || context == null || loader == null) return;
        Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        CornerAppCatalog catalog = new CornerAppCatalog(appContext, remotePrefs);
        catalog.preloadAsync();
        CornerWheelOverlay overlay = new CornerWheelOverlay(
            appContext, catalog, speedTenths, portraitEnabled, landscapeEnabled);

        boolean hookedAny = false;
        hookedAny |= hookSurface(
            loader,
            "com.miui.home.launcher.SuperDraglayer",
            "dispatchTouchEvent",
            () -> new SurfaceSession(appContext, overlay, false, true, false, portraitEnabled, landscapeEnabled));
        hookedAny |= hookSurface(
            loader,
            "com.miui.home.recents.NavStubView",
            "onTouchEvent",
            () -> new SurfaceSession(appContext, overlay, true, false, false, portraitEnabled, landscapeEnabled));
        hookedAny |= hookSurface(
            loader,
            "com.miui.home.recents.GestureStubView",
            "onTouchEvent",
            () -> new SurfaceSession(appContext, overlay, false, false, true, portraitEnabled, landscapeEnabled));
        if (landscapeEnabled) {
            hookLandscapeTouchableRegions(appContext, loader);
        }
        if (hookedAny) {
            installed = true;
            HookLog.info(
                "cornerWheel hooked portrait=" + portraitEnabled
                    + " landscape=" + landscapeEnabled
                    + " speedTenths=" + CornerWheelModel.clampSpeedTenths(speedTenths));
        }
    }

    private static void hookLandscapeTouchableRegions(Context appContext, ClassLoader loader) {
        Class<?> insetsCls = XposedHelpers.findClassIfExists(
            "com.android.systemui.shared.recents.touchableRegion.InternalInsetsInfoCompat", loader);
        if (insetsCls == null) {
            HookLog.info("cornerWheel landscape skipped missing InternalInsetsInfoCompat");
            return;
        }
        WindowManager wm = appContext.getSystemService(WindowManager.class);
        KeyguardManager km = appContext.getSystemService(KeyguardManager.class);

        Class<?> navInsetsCls = XposedHelpers.findClassIfExists("com.miui.home.recents.NavStubView$4", loader);
        if (navInsetsCls != null) {
            try {
                XposedHelpers.findAndHookMethod(
                    navInsetsCls, "onComputeInternalInsets", insetsCls, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            expandNavCornerTouchableRegion(appContext, wm, km, param.thisObject, param.args[0]);
                        }
                    });
            } catch (Throwable t) {
                HookLog.error("cornerWheelNavInsets", t);
            }
        }

        Class<?> gestureStubCls = XposedHelpers.findClassIfExists("com.miui.home.recents.GestureStubView", loader);
        if (gestureStubCls != null) {
            try {
                XposedHelpers.findAndHookMethod(
                    gestureStubCls, "updateTouchRegion", insetsCls, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            expandGestureCornerTouchableRegion(appContext, wm, km, param.thisObject, param.args[0]);
                        }
                    });
            } catch (Throwable t) {
                HookLog.error("cornerWheelGestureInsets", t);
            }
        }
    }

    private static void expandNavCornerTouchableRegion(
            Context appContext, WindowManager wm, KeyguardManager km, Object listener, Object compat) {
        try {
            if (listener == null || compat == null) return;
            Object owner = XposedHelpers.getObjectField(listener, "this$0");
            if (!(owner instanceof View navView)) return;
            int viewW = navView.getWidth();
            int viewH = navView.getHeight();
            if (viewW <= 0 || viewH <= 0) return;

            int[] dims = resolveScreenDimensions(navView, wm, appContext);
            if (!CornerSwipeTrigger.isLandscape(dims[0], dims[1])) return;
            if (isBooleanFieldTrue(navView, "mUseEmptyTouchableRegion")
                    || isBooleanFieldTrue(navView, "mKeepHidden")
                    || isBooleanFieldTrue(navView, "mDisableTouch")
                    || !isDeviceUnlocked(km, navView)) {
                return;
            }

            Region region = readTouchableRegion(compat);
            if (!canExtend(navView, region, true, dims)) return;
            float density = appContext.getResources().getDisplayMetrics().density;
            int spanPx = Math.max(1, Math.min(viewW / 4, Math.round(CornerSwipeTrigger.LANDSCAPE_RIM_SPAN_DP * density)));
            int thickPx = Math.max(1, Math.min(viewH, Math.round(CornerSwipeTrigger.LANDSCAPE_RIM_THICKNESS_DP * density)));
            int top = Math.max(0, viewH - thickPx);
            region.op(0, top, spanPx, viewH, Region.Op.UNION);
            region.op(Math.max(0, viewW - spanPx), top, viewW, viewH, Region.Op.UNION);
        } catch (Throwable t) {
            HookLog.error("cornerWheelNavRegion", t);
        }
    }

    private static void expandGestureCornerTouchableRegion(
            Context appContext, WindowManager wm, KeyguardManager km, Object stubObj, Object compat) {
        try {
            if (!(stubObj instanceof View stubView) || compat == null) return;
            int viewW = stubView.getWidth();
            int viewH = stubView.getHeight();
            if (viewW <= 0 || viewH <= 0) return;

            int[] dims = resolveScreenDimensions(stubView, wm, appContext);
            if (!CornerSwipeTrigger.isLandscape(dims[0], dims[1])) return;
            if (!isBooleanFieldTrue(stubView, "mTouchable") || !isDeviceUnlocked(km, stubView)) return;

            Region region = readTouchableRegion(compat);
            if (!canExtend(stubView, region, false, dims)) return;
            float density = appContext.getResources().getDisplayMetrics().density;
            int spanPx = Math.max(1, Math.min(viewH / 4, Math.round(CornerSwipeTrigger.LANDSCAPE_RIM_SPAN_DP * density)));
            int thickPx = Math.max(1, Math.min(viewW, Math.round(CornerSwipeTrigger.LANDSCAPE_RIM_THICKNESS_DP * density)));
            int pos = XposedHelpers.getIntField(stubView, "mGestureStubPos");
            if (pos != 0 && pos != 1) return;
            int top = Math.max(0, viewH - spanPx);
            if (pos == 0) {
                region.op(0, top, thickPx, viewH, Region.Op.UNION);
            } else {
                region.op(Math.max(0, viewW - thickPx), top, viewW, viewH, Region.Op.UNION);
            }
        } catch (Throwable t) {
            HookLog.error("cornerWheelGestureRegion", t);
        }
    }

    private static boolean canExtend(View view, Region region, boolean bottom, int[] dims) {
        if (region == null) return false;
        int width = view.getWidth(), height = view.getHeight();
        boolean valid = CornerSwipeTrigger.canExtendRegion(region.isEmpty(), bottom, dims[0], dims[1], width, height)
            && !region.quickReject(0, 0, width, height);
        if (region.isEmpty()) return false;
        boolean stale = Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(view, STALE_REGION));
        if (valid && stale) XposedHelpers.removeAdditionalInstanceField(view, STALE_REGION);
        if (!valid && !stale && view.isAttachedToWindow()) {
            // Let the host recompute its own insets once after rotation. Never force-enable a stub.
            XposedHelpers.setAdditionalInstanceField(view, STALE_REGION, true);
            HookLog.info("cornerWheel stale region " + view.getClass().getSimpleName()
                + " window=" + width + "x" + height + " display=" + dims[0] + "x" + dims[1]);
            view.postOnAnimation(() -> {
                if (view.isAttachedToWindow() && XposedHelpers.getAdditionalInstanceField(view, STALE_REGION) != null) {
                    view.requestApplyInsets();
                }
            });
        }
        return valid;
    }

    private static Region readTouchableRegion(Object compat) {
        Object info = XposedHelpers.getObjectField(compat, "info");
        if (info == null) return null;
        Object raw = XposedHelpers.getObjectField(info, "touchableRegion");
        return raw instanceof Region r ? r : null;
    }

    private static boolean isBooleanFieldTrue(Object target, String fieldName) {
        try {
            return XposedHelpers.getBooleanField(target, fieldName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hookSurface(
            ClassLoader loader, String className, String methodName, Supplier<SurfaceSession> factory) {
        Class<?> cls = XposedHelpers.findClassIfExists(className, loader);
        if (cls == null) {
            HookLog.info("cornerWheel skipped missing class " + className);
            return false;
        }
        try {
            XposedHelpers.findAndHookMethod(cls, methodName, MotionEvent.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof View view) || !(param.args[0] instanceof MotionEvent ev)) return;
                    SurfaceSession session = (SurfaceSession) XposedHelpers.getAdditionalInstanceField(view, SESSION);
                    try {
                        if (session == null) {
                            if (ev.getActionMasked() != MotionEvent.ACTION_DOWN) return;
                            session = factory.get();
                            XposedHelpers.setAdditionalInstanceField(view, SESSION, session);
                            view.addOnAttachStateChangeListener(session);
                        }
                        session.onTouchEvent(param, view, ev);
                    } catch (Throwable t) {
                        if (session != null) session.emergencyAbort();
                        HookLog.error("cornerWheel:" + cls.getSimpleName(), t);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            HookLog.error("cornerWheelInstall:" + cls.getSimpleName(), t);
            return false;
        }
    }

    /** Per-surface gesture tracker running strictly on its host view's owning thread. */
    private static final class SurfaceSession implements View.OnAttachStateChangeListener {
        private final Context appContext;
        private final WindowManager windowManager;
        private final KeyguardManager keyguardManager;
        private final CornerWheelOverlay overlay;
        private final boolean navStub;
        private final boolean passthruArming;
        private final boolean sideStrip;
        private final boolean portraitEnabled;
        private final boolean landscapeEnabled;

        private final CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        private final List<MotionEvent> bufferedEvents = new ArrayList<>();

        private boolean tracking;
        private int rotation;
        private Object wheelOwner;
        private boolean replaying;
        private boolean consumedUntilUp;
        private int trackedScreenW;
        private int trackedScreenH;
        private float trackedDensity = 1f;

        SurfaceSession(
                Context appContext,
                CornerWheelOverlay overlay,
                boolean navStub,
                boolean passthruArming,
                boolean sideStrip,
                boolean portraitEnabled,
                boolean landscapeEnabled) {
            this.appContext = appContext;
            this.windowManager = appContext.getSystemService(WindowManager.class);
            this.keyguardManager = appContext.getSystemService(KeyguardManager.class);
            this.overlay = overlay;
            this.navStub = navStub;
            this.passthruArming = passthruArming;
            this.sideStrip = sideStrip;
            this.portraitEnabled = portraitEnabled;
            this.landscapeEnabled = landscapeEnabled;
        }

        @Override public void onViewAttachedToWindow(View view) { }

        @Override public void onViewDetachedFromWindow(View view) {
            emergencyAbort();
        }

        void emergencyAbort() {
            if (wheelOwner != null) overlay.dismissAnimated(wheelOwner);
            resetStream();
        }

        void onTouchEvent(XC_MethodHook.MethodHookParam param, View view, MotionEvent ev) {
            if (replaying) return;
            int action = ev.getActionMasked();

            if (action == MotionEvent.ACTION_DOWN) {
                handleDown(param, view, ev);
                return;
            }
            if (!tracking) return;

            if (!consumedUntilUp && action != MotionEvent.ACTION_CANCEL
                    && (view.getDisplay() == null || rotation != view.getDisplay().getRotation())) {
                // Do not feed coordinates from the previous rotation into the new host layout.
                if (passthruArming && wheelOwner == null) cancelPassthruViewGesture(view, ev);
                emergencyAbort();
                tracking = consumedUntilUp = true;
            }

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
                case MotionEvent.ACTION_CANCEL -> handleCancel(param);
                default -> {
                    if (trigger.state() == CornerSwipeTrigger.State.ACTIVE) {
                        param.setResult(true);
                    }
                }
            }
        }

        private void handleDown(XC_MethodHook.MethodHookParam param, View view, MotionEvent ev) {
            emergencyAbort();
            if (!view.isAttachedToWindow() || view.getDisplay() == null) return;
            rotation = view.getDisplay().getRotation();
            int[] dims = resolveScreenDimensions(view, windowManager, appContext);
            trackedScreenW = dims[0];
            trackedScreenH = dims[1];
            trackedDensity = appContext.getResources().getDisplayMetrics().density;
            float hotHeightPx = navStub ? readHotSpaceHeight(view) : 0f;
            if (CornerSwipeTrigger.detectCorner(ev.getRawX(), ev.getRawY(), trackedScreenW, trackedScreenH,
                    trackedDensity, hotHeightPx, portraitEnabled, landscapeEnabled) == null) return;
            if (navStub && (isBooleanFieldTrue(view, "mDisableTouch") || isBooleanFieldTrue(view, "mKeepHidden")
                    || isBooleanFieldTrue(view, "mUseEmptyTouchableRegion"))) return;
            if (sideStrip && !isBooleanFieldTrue(view, "mTouchable")) return;
            boolean unlocked = isDeviceUnlocked(keyguardManager, view);

            Decision decision = trigger.onDown(
                ev.getPointerId(0),
                ev.getRawX(),
                ev.getRawY(),
                trackedScreenW,
                trackedScreenH,
                trackedDensity,
                hotHeightPx,
                portraitEnabled,
                landscapeEnabled,
                unlocked,
                sideStrip);
            if (decision == Decision.BUFFER_ARMING) {
                overlay.prepareRecentApps();
                tracking = true;
                if (!passthruArming) {
                    bufferedEvents.add(MotionEvent.obtain(ev));
                    param.setResult(true);
                }
            }
        }

        private void handlePointerDown(XC_MethodHook.MethodHookParam param, Object view) {
            Decision decision = trigger.onPointerDown();
            if (decision == Decision.ABANDON_REPLAY) {
                abandonArming(view);
            } else if (decision == Decision.CANCEL_WHEEL) {
                overlay.dismissAnimated(wheelOwner);
                wheelOwner = null;
                recycleBuffered();
                consumedUntilUp = true;
                param.setResult(true);
            }
        }

        private void handleMove(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev) {
            if (!bufferedEvents.isEmpty() && CornerSwipeTrigger.bufferExpired(
                    bufferedEvents.size(), ev.getEventTime() - ev.getDownTime())) {
                abandonArming(view);
                return;
            }
            Decision decision = trigger.onMove(ev.getPointerId(0), ev.getRawX(), ev.getRawY());
            switch (decision) {
                case BUFFER_ARMING -> {
                    if (!passthruArming) {
                        bufferedEvents.add(MotionEvent.obtain(ev));
                        param.setResult(true);
                    }
                }
                case ABANDON_REPLAY -> abandonArming(view);
                case TRIGGER_WHEEL -> {
                    if (passthruArming) {
                        cancelPassthruViewGesture(view, ev);
                    } else {
                        recycleBuffered();
                    }
                    wheelOwner = new Object();
                    overlay.show(
                        wheelOwner, trigger.corner(),
                        trackedScreenW,
                        trackedScreenH,
                        trackedDensity,
                        ev.getRawX(),
                        ev.getRawY());
                    param.setResult(true);
                }
                case UPDATE_WHEEL -> {
                    overlay.updatePointer(wheelOwner, ev.getRawX(), ev.getRawY());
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
                abandonArming(view);
            } else if (decision == Decision.RELEASE_WHEEL) {
                overlay.releaseAndExecute(wheelOwner, ev.getRawX(), ev.getRawY());
                resetStream();
                tracking = consumedUntilUp = ev.getPointerCount() > 1;
                param.setResult(true);
            }
        }

        private void handleUp(XC_MethodHook.MethodHookParam param, Object view, MotionEvent ev) {
            Decision decision = trigger.onUp();
            if (decision == Decision.ABANDON_REPLAY) {
                abandonArming(view);
            } else if (decision == Decision.RELEASE_WHEEL) {
                overlay.releaseAndExecute(wheelOwner, ev.getRawX(), ev.getRawY());
                resetStream();
                param.setResult(true);
            } else {
                resetStream();
            }
        }

        private void handleCancel(XC_MethodHook.MethodHookParam param) {
            Decision decision = trigger.onCancel();
            // Only the desktop received DOWN while arming. It needs the real CANCEL.
            if (decision == Decision.CANCEL_WHEEL || (decision == Decision.DISCARD_BUFFER && !passthruArming)) {
                param.setResult(true);
            }
            emergencyAbort();
        }

        private void abandonArming(Object view) {
            if (!passthruArming && view instanceof View target && !bufferedEvents.isEmpty()) {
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
            resetStream();
        }

        private void cancelPassthruViewGesture(Object view, MotionEvent ev) {
            if (!(view instanceof View target)) return;
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            replaying = true;
            try {
                target.dispatchTouchEvent(cancel);
            } catch (Throwable t) {
                HookLog.error("cornerWheelCancelHost", t);
            } finally {
                replaying = false;
                cancel.recycle();
            }
        }

        private float readHotSpaceHeight(Object view) {
            try {
                Object res = XposedHelpers.callMethod(view, "getHotSpaceHeight");
                if (res instanceof Number n) return n.floatValue();
            } catch (Throwable ignored) {
            }
            return 0f;
        }

        private void resetStream() {
            trigger.reset();
            recycleBuffered();
            tracking = false;
            wheelOwner = null;
            consumedUntilUp = false;
        }

        private void recycleBuffered() {
            for (MotionEvent ev : bufferedEvents) ev.recycle();
            bufferedEvents.clear();
        }
    }

    @SuppressWarnings("deprecation")
    private static int[] resolveScreenDimensions(View view, WindowManager windowManager, Context appContext) {
        if (view.getDisplay() != null) {
            Point size = new Point();
            view.getDisplay().getRealSize(size);
            if (size.x > 0 && size.y > 0) return new int[] { size.x, size.y };
        }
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

    private static boolean isDeviceUnlocked(KeyguardManager keyguardManager, Object view) {
        // NavStubView refreshes its cached field only after it receives a native DOWN.
        if (keyguardManager != null) return !keyguardManager.isKeyguardLocked();
        try {
            if (XposedHelpers.getBooleanField(view, "mIsKeyguardLocked")) return false;
        } catch (Throwable ignored) {
        }
        return true;
    }
}
