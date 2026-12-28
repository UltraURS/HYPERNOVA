// SPDX-License-Identifier: GPL-3.0-only
// Shared-configuration approach adapted from Connect Colours (UltraURS and contributors).
package io.github.hypernova.ui;

import android.app.Activity;
import android.annotation.SuppressLint;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.hypernova.BuildConfig;
import io.github.hypernova.HypernovaApp;
import io.github.hypernova.ModuleStatus;
import io.github.hypernova.R;
import io.github.hypernova.compat.DeviceProfile;
import io.github.hypernova.config.Feature;
import io.github.hypernova.config.LegacyConfigMigration;
import io.github.hypernova.config.ScopeTargets;
import io.github.hypernova.feature.power.ChargeControlRule;
import io.github.hypernova.feature.power.PowerSaveRule;
import io.github.hypernova.feature.power.PowerWidget;
import io.github.hypernova.feature.sidebar.CornerWheelModel;
import io.github.hypernova.feature.sidebar.SidebarGesture;
import io.github.hypernova.feature.update.OtaClientStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/** Native views with Miuix-style surfaces and package-based preference pages. */
public final class MainActivity extends Activity {
    private static final String PACKAGE_PAGE = "package_page";
    private static final String SUBMENU_PAGE = "submenu_page";
    private static final String FEATURE_ROW = "feature_row";
    private static final String REPOSITORY_URL = "https://github.com/UltraURS/HYPERNOVA";
    private static final TimeInterpolator PAGE_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final long TAB_TRANSITION_MS = 250L;
    private static final List<String> NAV_PAGES = List.of("home", "settings", "about");
    private SharedPreferences preferences;
    private HypernovaApp app;
    private final Runnable connectionChanged = this::refreshConfiguration;
    private final Map<String, PageContent> pageCache = new HashMap<>();
    private final Map<String, Drawable> appIcons = new ConcurrentHashMap<>();
    private final Set<String> missingIcons = ConcurrentHashMap.newKeySet();
    private final List<NavTab> navTabs = new ArrayList<>(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService iconExecutor = Executors.newSingleThreadExecutor();
    private LinearLayout body, navigation;
    private PageHost pageHost;
    private View swipeControl;
    private ValueAnimator pageAnimation;
    private Runnable pendingTransition;
    private Drawable defaultAppIcon;
    private String page = "home";
    private String searchQuery = "";
    private FeatureSearchMode searchMode = FeatureSearchMode.NAME;
    private int ink, muted, accent, surface;
    private int topInset, renderedApi, homeEnabledCount = -1;
    private boolean saving, detail, homeNeedsRefresh, iconsPreloaded, pagesPrewarmed;
    private volatile boolean destroyed;
    private TextView notice, otaStatus, homeEnabledMetric;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (HypernovaApp) getApplication();
        preferences = app.preferences();
        if (preferences == null && ModuleStatus.frameworkApi() > 0) preferences = openLegacyConfiguration();
        if (BuildConfig.LEGACY_CONFIG_MIGRATION) backUpLegacyConfiguration();
        if (state != null) {
            page = state.getString("page", "home");
            searchQuery = state.getString("search_query", "");
            searchMode = FeatureSearchMode.values()[state.getInt("search_mode", 0)];
        }
        String requestedSubmenu = getIntent().getStringExtra(SUBMENU_PAGE);
        FeatureSubmenu requestedMenu = FeatureSubmenu.byId(requestedSubmenu);
        String requestedPackage = getIntent().getStringExtra(PACKAGE_PAGE);
        detail = requestedMenu != null || category(requestedPackage) != null;
        if (requestedMenu != null) page = requestedMenu.id;
        else if (detail) page = requestedPackage;
        else if (category(page) != null || FeatureSubmenu.byId(page) != null) page = "settings";
        ink = getColor(R.color.text_primary); muted = getColor(R.color.text_secondary);
        accent = getColor(R.color.accent); surface = getColor(R.color.card_background);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = column(); root.setBackgroundColor(getColor(R.color.page_background));
        pageHost = new PageHost();
        root.addView(pageHost, new LinearLayout.LayoutParams(-1, 0, 1));
        navigation = new LinearLayout(this); navigation.setBackgroundColor(surface); navigation.setBaselineAligned(false);
        if (detail) navigation.setVisibility(View.GONE);
        else buildNavigation();
        root.addView(navigation, new LinearLayout.LayoutParams(-1, -2));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            view.setPadding(bars.left, 0, bars.right, Math.max(keyboard, detail ? bars.bottom : 0));
            topInset = bars.top;
            for (PageContent cached : pageCache.values()) cached.view.setPadding(0, topInset, 0, 0);
            if (body != null) body.setPadding(0, topInset, 0, 0);
            if (pageHost.preview != null) pageHost.preview.view.setPadding(0, topInset, 0, 0);
            navigation.setVisibility(detail || insets.isVisible(WindowInsets.Type.ime()) ? View.GONE : View.VISIBLE);
            navigation.setPadding(dp(16), dp(8), dp(16), dp(8) + bars.bottom);
            return insets;
        });
        setContentView(root);
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(getResources().getBoolean(R.bool.light_system_bars) ? light : 0, light);
        root.requestApplyInsets();
        if (!detail) preloadAppIcons();
        showPage(page);
        if (!detail) scheduleRootWarmUp();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("page", page);
        state.putString("search_query", searchQuery);
        state.putInt("search_mode", searchMode.ordinal());
        super.onSaveInstanceState(state);
    }
    @Override protected void onStart() {
        super.onStart();
        app.addConnectionListener(connectionChanged);
        refreshConfiguration();
        if (!detail && app.preferences() != null) PowerWidget.refresh(app);
        if (!detail && pageCache.containsKey("home")) syncHomeMetrics();
    }
    @Override protected void onStop() {
        app.removeConnectionListener(connectionChanged);
        cancelPageTransition();
        pageHost.resetDrag();
        super.onStop();
    }
    @Override protected void onResume() {
        super.onResume();
        if (otaStatus != null) otaStatus.setText(OtaClientStatus.describe(this));
    }
    @Override protected void onDestroy() {
        destroyed = true;
        cancelPageTransition();
        pageHost.recycleVelocityTracker();
        iconExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    private boolean editable() {
        return preferences != null && frameworkApi() > 0 && DeviceProfile.matchesBuild();
    }
    private int frameworkApi() {
        return app.frameworkApi() > 0 ? app.frameworkApi() : ModuleStatus.frameworkApi();
    }
    private void refreshConfiguration() {
        SharedPreferences remote = app.preferences();
        if (remote == null && ModuleStatus.frameworkApi() > 0) return;
        // A desktop widget edit can change the values without replacing the preferences instance.
        if (preferences != remote || renderedApi != frameworkApi()
                || FeatureSubmenu.AUTO_POWER_SAVE.id.equals(page) || FeatureSubmenu.CHARGE_CONTROL.id.equals(page)) {
            preferences = remote;
            rebuildPages();
        }
    }

    @android.annotation.SuppressLint("WorldReadableFiles")
    @SuppressWarnings("deprecation")
    private SharedPreferences openLegacyConfiguration() {
        try {
            SharedPreferences legacy = getSharedPreferences(Feature.PREFS, Context.MODE_WORLD_READABLE);
            if (!BuildConfig.LEGACY_CONFIG_MIGRATION && legacy.getInt(Feature.SCHEMA, 0) != 1
                && !legacy.edit().putInt(Feature.SCHEMA, 1).commit()) return null;
            return legacy;
        } catch (SecurityException error) {
            return null;
        }
    }

    private void backUpLegacyConfiguration() {
        String result;
        if (preferences == null || preferences.getInt(Feature.SCHEMA, 0) != 1) {
            result = "读取旧配置失败。请确认 LSPosed 已激活 HYPERNOVA 后重新打开";
        } else {
            try {
                LegacyConfigMigration.save(this, preferences);
                result = "已备份原有开关和阈值，可以覆盖安装新版";
            } catch (java.io.IOException | org.json.JSONException error) {
                result = "备份旧配置失败";
            }
        }
        Toast.makeText(this, result, Toast.LENGTH_LONG).show();
    }
    private String[] category(String key) {
        return FeatureSubmenu.category(key);
    }
    private void showPage(String selected) {
        cancelPageTransition();
        pageHost.resetDrag();
        String previousPage = page;
        LinearLayout previousBody = body;
        String next = NAV_PAGES.contains(selected) || category(selected) != null || FeatureSubmenu.byId(selected) != null
            ? selected : "home";
        if ("settings".equals(previousPage) && !previousPage.equals(next) && previousBody != null) dismissSearchKeyboard();
        notice = otaStatus = null;
        if (detail) {
            pageHost.removeAllViews();
            PageContent content = createPage(next);
            pageHost.addView(content.view, new FrameLayout.LayoutParams(-1, -1));
            content.view.setVisibility(View.VISIBLE);
            selectPage(next, content);
            return;
        }
        PageContent content = pageContent(next);
        attachIfNeeded(content.view);
        boolean animate = previousBody != null && previousBody != content.view
            && ValueAnimator.areAnimatorsEnabled() && pageHost.getWidth() > 0;
        if (!animate) {
            for (PageContent cached : pageCache.values()) {
                if (cached != content) hidePage(cached.view);
            }
            content.view.setTranslationX(0f);
            clearHardwareLayer(content.view);
            content.view.setVisibility(View.VISIBLE);
            selectPage(next, content);
            updateNavSelection(next, next, 1f);
            content.view.invalidate();
            return;
        }
        for (PageContent cached : pageCache.values()) {
            if (cached != content && cached.view != previousBody) hidePage(cached.view);
        }
        previousBody.setVisibility(View.VISIBLE);
        previousBody.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        previousBody.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        content.view.setVisibility(View.VISIBLE);
        selectPage(next, content);
        pushPage(previousBody, previousPage, content.view, next);
    }

    private PageContent pageContent(String name) {
        if (!NAV_PAGES.contains(name)) return createPage(name);
        PageContent content = pageCache.get(name);
        if (content == null) {
            content = createPage(name);
            pageCache.put(name, content);
            if ("home".equals(name)) {
                homeEnabledCount = enabledFeatureCount();
                homeNeedsRefresh = false;
            }
        } else if ("home".equals(name)) {
            syncHomeMetrics();
        }
        return content;
    }

    private void syncHomeMetrics() {
        int enabled = enabledFeatureCount();
        if (!homeNeedsRefresh && enabled == homeEnabledCount) return;
        homeEnabledCount = enabled;
        homeNeedsRefresh = false;
        if (homeEnabledMetric != null) {
            homeEnabledMetric.setText(preferences != null ? Integer.toString(enabled) : "—");
        }
    }

    private void rebuildPages() {
        cancelPageTransition();
        pageHost.resetDrag();
        pageHost.removeAllViews();
        pageCache.clear();
        body = null;
        swipeControl = null;
        homeEnabledMetric = null;
        homeNeedsRefresh = false;
        homeEnabledCount = -1;
        pagesPrewarmed = false;
        showPage(page);
        if (!detail) scheduleRootWarmUp();
    }

    private void scheduleRootWarmUp() {
        if (destroyed || detail || pagesPrewarmed) return;
        Looper.myQueue().addIdleHandler(() -> {
            if (destroyed || isFinishing() || isDestroyed() || detail) return false;
            for (String name : NAV_PAGES) {
                if (!pageCache.containsKey(name)) {
                    PageContent content = createPage(name);
                    pageCache.put(name, content);
                    if ("home".equals(name)) {
                        homeEnabledCount = enabledFeatureCount();
                        homeNeedsRefresh = false;
                    }
                    if (!name.equals(page)) hidePage(content.view);
                    attachIfNeeded(content.view);
                    return true;
                }
            }
            pagesPrewarmed = true;
            return false;
        });
    }

    private void attachIfNeeded(View view) {
        if (view.getParent() == null) pageHost.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }

    private static void hidePage(View view) {
        if (view == null) return;
        view.setVisibility(View.INVISIBLE);
        view.setTranslationX(0f);
        clearHardwareLayer(view);
        if (view instanceof ViewGroup group) group.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private static void enableHardwareLayer(View view) {
        if (view != null && view.getLayerType() != View.LAYER_TYPE_HARDWARE) {
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
    }

    private static void clearHardwareLayer(View view) {
        if (view != null && view.getLayerType() != View.LAYER_TYPE_NONE) {
            view.setLayerType(View.LAYER_TYPE_NONE, null);
        }
    }

    private PageContent createPage(String name) {
        boolean themed = "home".equals(name) || "about".equals(name);
        LinearLayout view = themed ? new ThemePage(this) : column();
        if (!themed) view.setBackgroundColor(getColor(R.color.page_background));
        view.setPadding(0, topInset, 0, 0);
        FeatureSubmenu submenu = FeatureSubmenu.byId(name);
        String[] target = submenu == null ? category(name) : null;
        if (submenu != null || target != null || "settings".equals(name)) {
            toolbar(view, submenu != null ? submenu.title : target != null ? target[0] : "设置", submenu != null || target != null);
        }
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        LinearLayout content = column(); content.setPadding(dp(16), dp(16), dp(16), dp(28));
        scroll.addView(content); view.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        View control = null;
        if (submenu != null) submenuPage(content, scroll, submenu);
        else if (target != null) packagePage(content, scroll, target);
        else if ("settings".equals(name)) control = settings(content);
        else if ("about".equals(name)) about(content);
        else control = home(content);
        return new PageContent(view, control);
    }

    private void selectPage(String name, PageContent content) {
        renderedApi = frameworkApi();
        page = name;
        body = content.view;
        swipeControl = content.swipeControl;
        body.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        body.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if ("settings".equals(page)) {
            body.setFocusableInTouchMode(true);
            body.requestFocus();
        }
    }

    private void cancelPageTransition() {
        if (pendingTransition != null) {
            Runnable cancel = pendingTransition;
            pendingTransition = null;
            cancel.run();
        }
        if (pageAnimation != null) pageAnimation.cancel();
    }

    private void pushPage(View previous, String previousPage, View nextView, String nextPage) {
        int direction = Integer.signum(NAV_PAGES.indexOf(nextPage) - NAV_PAGES.indexOf(previousPage));
        float gap = pageHost.getWidth() * (pageHost.isRtl() ? -direction : direction);
        positionPages(previous, nextView, 0f, gap);
        updateNavSelection(previousPage, nextPage, 0f);
        startWhenLaidOut(nextView,
            () -> settlePages(previous, nextView, gap, -gap, previous, previousPage, nextPage, 0f, TAB_TRANSITION_MS),
            () -> finishTransition(previous, nextView, gap, -gap, previous, nextPage));
    }

    private void startWhenLaidOut(View target, Runnable onReady, Runnable onCancel) {
        if (target.isLaidOut() && target.getWidth() > 0) {
            onReady.run();
            return;
        }
        ViewTreeObserver observer = target.getViewTreeObserver();
        ViewTreeObserver.OnPreDrawListener[] listener = new ViewTreeObserver.OnPreDrawListener[1];
        listener[0] = () -> {
            if (target.getViewTreeObserver().isAlive()) target.getViewTreeObserver().removeOnPreDrawListener(listener[0]);
            pendingTransition = null;
            if (!destroyed) onReady.run();
            return true;
        };
        pendingTransition = () -> {
            if (observer.isAlive()) observer.removeOnPreDrawListener(listener[0]);
            onCancel.run();
        };
        observer.addOnPreDrawListener(listener[0]);
    }

    private void settlePages(View baseView, View adjacentView, float gap, float end, View departing,
                             String basePage, String adjacentPage, float velocityX, long fixedDurationMs) {
        float start = baseView.getTranslationX();
        String finalPage = Math.abs(end) > 0f ? adjacentPage : basePage;
        if (!ValueAnimator.areAnimatorsEnabled() || start == end || gap == 0f) {
            finishTransition(baseView, adjacentView, gap, end, departing, finalPage);
            return;
        }
        enableHardwareLayer(baseView);
        enableHardwareLayer(adjacentView);
        long duration = fixedDurationMs > 0
            ? fixedDurationMs
            : swipeSettleDuration(start, end, gap, velocityX);
        ValueAnimator animation = ValueAnimator.ofFloat(start, end);
        animation.addUpdateListener(frame -> {
            float offset = (float) frame.getAnimatedValue();
            positionPages(baseView, adjacentView, offset, gap);
            updateNavSelection(basePage, adjacentPage, Math.min(1f, Math.abs(offset) / Math.abs(gap)));
        });
        animation.setDuration(duration);
        animation.setInterpolator(PAGE_EASE);
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                finishTransition(baseView, adjacentView, gap, end, departing, finalPage);
                if (pageAnimation == animation) pageAnimation = null;
            }
        });
        pageAnimation = animation;
        animation.start();
    }

    private void finishTransition(View baseView, View adjacentView, float gap, float end, View departing, String finalPage) {
        positionPages(baseView, adjacentView, end, gap);
        clearHardwareLayer(baseView);
        clearHardwareLayer(adjacentView);
        hidePage(departing);
        View kept = departing == baseView ? adjacentView : baseView;
        kept.setTranslationX(0f);
        kept.setVisibility(View.VISIBLE);
        kept.invalidate();
        if (kept instanceof ThemePage themePage) themePage.resumeAnimation();
        updateNavSelection(finalPage, finalPage, 1f);
    }

    private void settleOverscroll(View target) {
        float start = target.getTranslationX();
        if (!ValueAnimator.areAnimatorsEnabled() || start == 0f) {
            target.setTranslationX(0f);
            clearHardwareLayer(target);
            target.invalidate();
            if (target instanceof ThemePage themePage) themePage.resumeAnimation();
            return;
        }
        enableHardwareLayer(target);
        ValueAnimator animation = ValueAnimator.ofFloat(start, 0f);
        animation.setDuration(220L);
        animation.setInterpolator(PAGE_EASE);
        animation.addUpdateListener(frame -> target.setTranslationX((float) frame.getAnimatedValue()));
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                target.setTranslationX(0f);
                clearHardwareLayer(target);
                target.invalidate();
                if (target instanceof ThemePage themePage) themePage.resumeAnimation();
                if (pageAnimation == animation) pageAnimation = null;
            }
        });
        pageAnimation = animation;
        animation.start();
    }

    private static long swipeSettleDuration(float start, float end, float gap, float velocityX) {
        float ratio = Math.min(1f, Math.abs(end - start) / Math.max(1f, Math.abs(gap)));
        float speed = Math.abs(velocityX);
        float velocityFactor = speed > 0f ? Math.max(0.65f, Math.min(1f, 1800f / Math.max(1800f, speed))) : 1f;
        return Math.round(Math.max(130f, Math.min(280f, (150f + 130f * ratio) * velocityFactor)));
    }

    private static void positionPages(View first, View second, float offset, float gap) {
        first.setTranslationX(offset);
        second.setTranslationX(offset + gap);
    }

    private record PageContent(LinearLayout view, View swipeControl) { }
    private record NavTab(String target, LinearLayout container, Drawable icon, TextView label) { }

    private void toolbar(LinearLayout parent, String title, boolean showBack) {
        FrameLayout bar = new FrameLayout(this);
        TextView heading = text(title, 21, ink, true); heading.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams headingParams = new FrameLayout.LayoutParams(-1, -1);
        headingParams.leftMargin = headingParams.rightMargin = dp(56); bar.addView(heading, headingParams);
        if (showBack) {
            ImageView button = icon(R.drawable.ic_back, ink); button.setPadding(dp(12), dp(12), dp(12), dp(12));
            button.setBackground(ripple(0)); button.setContentDescription("返回设置列表");
            button.setOnClickListener(view -> finish());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL);
            params.setMarginStart(dp(8)); bar.addView(button, params);
        }
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
    }
    private View home(LinearLayout content) {
        int api = frameworkApi();
        boolean active = api > 0, supported = DeviceProfile.matchesBuild();
        boolean ready = active && preferences != null && supported;
        TextView heading = text("HYPERNOVA", 34, ink, false);
        heading.setPadding(dp(12), dp(16), dp(12), dp(20)); content.addView(heading);
        int background = getColor(ready ? R.color.status_active_background
            : active ? R.color.status_warning_background : R.color.status_inactive_background);
        int symbol = getColor(ready ? R.color.status_active_foreground
            : active ? R.color.status_warning_foreground : R.color.status_inactive_foreground);
        FrameLayout status = new FrameLayout(this);
        status.setBackground(round(background, 24)); status.setClipToOutline(true); status.setMinimumHeight(dp(190));
        ImageView mark = icon(ready ? R.drawable.ic_status_check : R.drawable.ic_info, symbol);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams markParams = new FrameLayout.LayoutParams(dp(142), dp(142), Gravity.END | Gravity.BOTTOM);
        markParams.setMarginEnd(-dp(16)); markParams.bottomMargin = -dp(18); status.addView(mark, markParams);
        LinearLayout summary = column(); summary.setPadding(dp(22), dp(20), dp(128), dp(22));
        TextView badge = text("LSPosed", 11, symbol, true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3)); badge.setBackground(round(surface, 6));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2); badgeParams.bottomMargin = dp(40);
        summary.addView(badge, badgeParams);
        String state = !active ? "未激活" : preferences == null ? "配置不可用" : !supported ? "待适配" : "已激活";
        summary.addView(text(state, 34, ink, true));
        TextView version = text("版本：" + getString(R.string.module_version), 14, ink, false);
        version.setPadding(0, dp(7), 0, 0); summary.addView(version);
        status.addView(summary, new FrameLayout.LayoutParams(-1, -2)); content.addView(status);

        int enabled = enabledFeatureCount();
        homeEnabledCount = enabled;
        LinearLayout metrics = new LinearLayout(this);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1); first.setMarginEnd(dp(6));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1); second.setMarginStart(dp(6));
        LinearLayout enabledCard = metric(preferences != null ? Integer.toString(enabled) : "—", "已开启功能 / " + Feature.values().length);
        homeEnabledMetric = (TextView) enabledCard.getChildAt(0);
        metrics.addView(enabledCard, first);
        metrics.addView(metric(active ? Integer.toString(api) : "—", "框架 API"), second);
        LinearLayout.LayoutParams metricParams = new LinearLayout.LayoutParams(-1, -2); metricParams.topMargin = dp(12); metricParams.bottomMargin = dp(12);
        content.addView(metrics, metricParams);

        LinearLayout info = card();
        deviceRow(info, "模块版本", getString(R.string.module_version));
        deviceRow(info, "配置状态", preferences != null ? "可写入" : "不可用");
        deviceRow(info, "设备型号", Build.MODEL);
        deviceRow(info, "Android 版本", Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        deviceRow(info, "构建匹配", supported ? "与目标一致" : "与目标不同，功能不会加载");
        content.addView(info);

        LinearLayout scope = card();
        switchRow(scope, "勾选开关同步到作用域", null, null, ScopeTargets.SYNC_KEY,
            editable() && app.preferences() != null, enabledSync -> {
                if (enabledSync) app.requestScopes(ScopeTargets.enabledPackages(
                    feature -> preferences.getBoolean(feature.key, false)));
                else app.forgetScopeRequest();
            });
        LinearLayout.LayoutParams scopeParams = new LinearLayout.LayoutParams(-1, -2);
        scopeParams.topMargin = dp(12);
        content.addView(scope, scopeParams);
        return scope;
    }
    private int enabledFeatureCount() {
        int enabled = 0;
        if (preferences != null) for (Feature feature : Feature.values()) if (preferences.getBoolean(feature.key, false)) enabled++;
        return enabled;
    }
    private LinearLayout metric(String value, String label) {
        LinearLayout card = paddedCard();
        card.addView(text(value, 28, ink, true));
        TextView caption = text(label, 13, muted, false); caption.setPadding(0, dp(8), 0, dp(2)); card.addView(caption);
        return card;
    }
    private void deviceRow(LinearLayout parent, String label, String value) {
        if (parent.getChildCount() > 0) divider(parent);
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(18), dp(15), dp(18), dp(15));
        row.addView(text(label, 14, ink, false), new LinearLayout.LayoutParams(0, -2, 0.35f));
        TextView detail = text(value, 14, muted, false); detail.setGravity(Gravity.END); detail.setPadding(dp(10), 0, 0, 0);
        row.addView(detail, new LinearLayout.LayoutParams(0, -2, 0.65f)); parent.addView(row);
    }
    private View settings(LinearLayout content) {
        LinearLayout categories = column();
        LinearLayout results = card();
        EditText query = settingsSearch(content, categories, results);
        TextView status = text(frameworkApi() > 0
            ? "模块自身已激活 · 更改后重启生效" : "模块尚未激活 · 请在 LSPosed 中启用", 13, accent, false);
        status.setPadding(dp(16), dp(13), dp(16), dp(13)); status.setBackground(round(getColor(R.color.accent_background), 18));
        categories.addView(status);
        section(categories, "应用");
        LinearLayout apps = card();
        for (int i = 0; i < FeatureSubmenu.PACKAGES.length; i++) {
            if (i > 0) divider(apps);
            String[] target = FeatureSubmenu.PACKAGES[i];
            LinearLayout row = packageIdentity(target, true);
            row.setBackground(ripple(surface));
            row.setOnClickListener(view -> startActivity(new Intent(this, MainActivity.class).putExtra(PACKAGE_PAGE, target[1])));
            apps.addView(row);
        }
        categories.addView(apps);
        TextView tip = text("选择应用管理功能。涉及多个应用的选项会在各分类中同步显示。", 13, muted, false);
        tip.setPadding(dp(12), dp(16), dp(12), 0); categories.addView(tip);
        content.addView(categories);
        content.addView(results);
        return query;
    }

    private EditText settingsSearch(LinearLayout content, LinearLayout categories, LinearLayout results) {
        LinearLayout searchCard = card();
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(12);
        content.addView(searchCard, cardParams);

        LinearLayout field = new LinearLayout(this);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPaddingRelative(dp(16), 0, dp(4), 0);
        ImageView magnifier = icon(R.drawable.ic_search, muted);
        magnifier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        field.addView(magnifier, new LinearLayout.LayoutParams(dp(20), dp(20)));
        EditText query = new EditText(this);
        query.setHint("搜索开关");
        query.setTextColor(ink);
        query.setHintTextColor(muted);
        query.setTextSize(16);
        query.setSingleLine();
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        query.setBackground(null);
        query.setMinHeight(dp(52));
        query.setPaddingRelative(dp(12), 0, dp(8), 0);
        query.setText(searchQuery);
        query.setSelection(query.length());
        field.addView(query, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView clear = icon(R.drawable.ic_search_clear, muted);
        clear.setPadding(dp(14), dp(14), dp(14), dp(14));
        clear.setContentDescription("清除搜索");
        clear.setBackground(ripple(surface));
        clear.setOnClickListener(view -> query.setText(""));
        field.addView(clear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        searchCard.addView(field);

        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        modes.setPaddingRelative(dp(12), 0, dp(12), dp(5));
        for (FeatureSearchMode mode : FeatureSearchMode.values()) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setTag(mode);
            option.setText(mode.label);
            option.setTextSize(13);
            option.setTextColor(ink);
            option.setMinHeight(dp(48));
            option.setButtonTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{accent, muted}));
            modes.addView(option, new RadioGroup.LayoutParams(0, -2, 1));
            if (mode == searchMode) modes.check(option.getId());
        }
        searchCard.addView(modes);

        Runnable refresh = () -> {
            boolean searching = !searchQuery.isBlank();
            clear.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
            categories.setVisibility(searching ? View.GONE : View.VISIBLE);
            results.setVisibility(searching ? View.VISIBLE : View.GONE);
            if (searching) showSearchResults(results);
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                searchQuery = text.toString();
                refresh.run();
            }
            @Override public void afterTextChanged(Editable text) { }
        });
        modes.setOnCheckedChangeListener((group, id) -> {
            searchMode = (FeatureSearchMode) group.findViewById(id).getTag();
            refresh.run();
        });
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dismissSearchKeyboard();
            return true;
        });
        refresh.run();
        return query;
    }

    private void showSearchResults(LinearLayout results) {
        results.removeAllViews();
        for (Feature feature : Feature.values()) {
            if (!searchMode.matches(feature, searchQuery)) continue;
            List<String> scopeNames = FeatureSubmenu.packageNames(feature.packages);
            if (scopeNames.isEmpty()) continue;
            FeatureSubmenu submenu = FeatureSubmenu.of(feature);
            String firstPackage = null;
            for (String[] target : FeatureSubmenu.PACKAGES) if (feature.packages.contains(target[1])) {
                firstPackage = target[1];
                break;
            }
            if (firstPackage == null) continue;
            if (results.getChildCount() > 0) divider(results);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(dp(18), dp(14), dp(16), dp(14));
            row.setBackground(ripple(surface));
            LinearLayout labels = column();
            labels.addView(text(feature.title, 17, ink, true));
            String subtitle = submenu != null
                ? submenu.breadcrumbTitle() + " · " + String.join(" · ", scopeNames)
                : String.join(" · ", scopeNames);
            TextView categories = text(subtitle, 13, accent, false);
            categories.setPadding(0, dp(3), 0, dp(4));
            labels.addView(categories);
            labels.addView(text(feature.description, 13, muted, false));
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
            labelParams.setMarginEnd(dp(10));
            row.addView(labels, labelParams);
            row.addView(icon(R.drawable.ic_chevron, muted), new LinearLayout.LayoutParams(dp(16), dp(24)));
            String packageName = firstPackage;
            row.setOnClickListener(view -> {
                dismissSearchKeyboard();
                Intent intent = new Intent(this, MainActivity.class).putExtra(FEATURE_ROW, feature.key);
                if (submenu != null) intent.putExtra(SUBMENU_PAGE, submenu.id);
                else intent.putExtra(PACKAGE_PAGE, packageName);
                startActivity(intent);
            });
            results.addView(row);
        }
        if (results.getChildCount() == 0) {
            TextView empty = text("没有匹配的开关", 14, muted, false);
            empty.setPadding(dp(18), dp(16), dp(18), dp(16));
            results.addView(empty);
        }
    }

    private void dismissSearchKeyboard() {
        body.requestFocus();
        getWindow().getInsetsController().hide(WindowInsets.Type.ime());
    }

    private void packagePage(LinearLayout content, ScrollView scroll, String[] target) {
        LinearLayout identity = card(); identity.addView(packageIdentity(target, false)); content.addView(identity);
        notice = text(editable() ? "更改后重启手机生效。" : "请确认 LSPosed 已激活模块、共享配置可用且设备构建匹配。", 13, muted, false);
        notice.setPadding(dp(12), dp(16), dp(12), dp(12)); content.addView(notice);
        LinearLayout options = card(); boolean added = false;
        String requestedFeature = getIntent().getStringExtra(FEATURE_ROW);
        Set<FeatureSubmenu> addedSubmenus = new LinkedHashSet<>();
        for (Feature feature : Feature.values()) if (feature.packages.contains(target[1])) {
            FeatureSubmenu submenu = FeatureSubmenu.topLevelOf(feature);
            if (submenu == null || !addedSubmenus.add(submenu)) continue;
            if (added) divider(options);
            LinearLayout row = submenuRow(options, submenu); added = true;
            if (submenu.containsFeatureKey(requestedFeature)) {
                row.setBackground(ripple(getColor(R.color.accent_background)));
                scrollToHighlightedRow(scroll, row);
            }
        }
        for (Feature feature : Feature.values()) if (feature.packages.contains(target[1])) {
            if (FeatureSubmenu.topLevelOf(feature) != null) continue;
            if (added) divider(options);
            LinearLayout row = featureRow(options, feature, null); added = true;
            if (feature.key.equals(requestedFeature)) {
                row.setBackground(ripple(getColor(R.color.accent_background)));
                scrollToHighlightedRow(scroll, row);
            }
        }
        if (added) content.addView(options);
        if ("com.android.updater".equals(target[1])) {
            LinearLayout ota = paddedCard();
            ota.addView(text("OTA 客户端服务器阻断", 17, ink, true));
            otaStatus = text(OtaClientStatus.describe(this), 14, muted, false);
            otaStatus.setPadding(0, dp(8), 0, 0); ota.addView(otaStatus); content.addView(ota);
        }
    }

    private void submenuPage(LinearLayout content, ScrollView scroll, FeatureSubmenu submenu) {
        notice = text(editable() ? "更改后重启手机生效。" : "请确认 LSPosed 已激活模块、共享配置可用且设备构建匹配。", 13, muted, false);
        notice.setPadding(dp(12), dp(4), dp(12), dp(12)); content.addView(notice);
        LinearLayout options = card(); boolean added = false;
        String requestedFeature = getIntent().getStringExtra(FEATURE_ROW);
        if (submenu == FeatureSubmenu.CORNER_WHEEL_GROUP) {
            navigationRow(options, "管理收藏应用", "手动添加或取消收藏，支持搜索与长按拖动调整轮盘顺序（竖横屏共用）",
                () -> startActivity(new Intent(this, CornerFavoritesActivity.class)));
            added = true;
        }
        for (FeatureSubmenu child : submenu.children()) {
            if (added) divider(options);
            LinearLayout row = submenuRow(options, child); added = true;
            if (child.containsFeatureKey(requestedFeature)) {
                row.setBackground(ripple(getColor(R.color.accent_background)));
                scrollToHighlightedRow(scroll, row);
            }
        }
        for (Feature feature : submenu.features) {
            if (added) divider(options);
            String scopeNote = submenu.scopeNote(feature);
            LinearLayout row = featureRow(options, feature, scopeNote); added = true;
            if (feature.key.equals(requestedFeature)) {
                row.setBackground(ripple(getColor(R.color.accent_background)));
                scrollToHighlightedRow(scroll, row);
            }
            if (feature == Feature.SIDEBAR_GESTURE) { divider(options); sidebarTimingRow(options, scopeNote); }
            else if (feature == Feature.AUTO_POWER_SAVE) { divider(options); powerSaveThresholdRow(options, scopeNote); }
            else if (feature == Feature.CHARGE_CONTROL) { divider(options); chargeControlThresholdRow(options, scopeNote); }
            else if (feature == Feature.CORNER_WHEEL_LANDSCAPE) { divider(options); cornerWheelSpeedRow(options, scopeNote); }
        }
        if (added) content.addView(options);
        if (submenu == FeatureSubmenu.SIDEBAR_AND_FREEFORM) {
            TextView tip = text("请先在系统设置开启侧边栏，并允许当前应用显示；各入口进入的开关与阈值共用同一份配置。", 13, muted, false);
            tip.setPadding(dp(12), dp(16), dp(12), 0); content.addView(tip);
        }
    }

    private LinearLayout submenuRow(LinearLayout parent, FeatureSubmenu submenu) {
        return navigationRow(parent, submenu.title, submenu.summary,
            () -> startActivity(new Intent(this, MainActivity.class).putExtra(SUBMENU_PAGE, submenu.id)));
    }

    private LinearLayout navigationRow(LinearLayout parent, String title, String summaryText, Runnable onClick) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(20), dp(14), dp(16), dp(14)); row.setMinimumHeight(dp(72));
        row.setBackground(ripple(surface));
        LinearLayout labels = column();
        labels.addView(text(title, 17, ink, true));
        TextView summary = text(summaryText, 13, muted, false);
        summary.setPadding(0, dp(3), 0, 0); labels.addView(summary);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1); params.setMarginEnd(dp(10));
        row.addView(labels, params);
        row.addView(icon(R.drawable.ic_chevron, muted), new LinearLayout.LayoutParams(dp(16), dp(24)));
        row.setOnClickListener(view -> onClick.run());
        parent.addView(row);
        return row;
    }

    private void scrollToHighlightedRow(ScrollView scroll, View row) {
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                                 int oldL, int oldT, int oldR, int oldB) {
                scroll.removeOnLayoutChangeListener(this);
                Rect bounds = new Rect();
                row.getDrawingRect(bounds);
                scroll.offsetDescendantRectToMyCoords(row, bounds);
                scroll.scrollTo(0, bounds.top - dp(8));
            }
        });
    }
    private void about(LinearLayout content) {
        LinearLayout identity = column();
        identity.setGravity(Gravity.CENTER);
        identity.setMinimumHeight(dp(338));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_hypernova);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        identity.addView(logo, new LinearLayout.LayoutParams(dp(112), dp(112)));
        TextView name = text(getString(R.string.app_name), 34, ink, true);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(16), 0, dp(8));
        identity.addView(name);
        TextView version = text(getString(R.string.module_version), 14, getColor(R.color.nova_text_secondary), false);
        version.setGravity(Gravity.CENTER);
        identity.addView(version, new LinearLayout.LayoutParams(-1, -2));
        content.addView(identity);
        section(content, "来源").setTextColor(getColor(R.color.nova_text_secondary));
        LinearLayout source = paddedCard();
        infoRow(source, "许可证", "GPL-3.0-only");
        LinearLayout repository = column();
        infoRow(repository, "GitHub 仓库", REPOSITORY_URL).setTextColor(accent);
        repository.setBackground(ripple(surface));
        repository.setFocusable(true);
        repository.setOnClickListener(view -> openRepository());
        source.addView(repository);
        content.addView(source);
    }
    private void openRepository() {
        Intent link = new Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY_URL)).addCategory(Intent.CATEGORY_BROWSABLE);
        // Resolve a generic web address so a GitHub App Link cannot take over.
        link.setSelector(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE));
        try {
            startActivity(link);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "未找到可打开链接的浏览器", Toast.LENGTH_SHORT).show();
        }
    }
    private void preloadAppIcons() {
        if (iconsPreloaded || destroyed) return;
        iconsPreloaded = true;
        PackageManager pm = getPackageManager();
        iconExecutor.execute(() -> {
            for (String[] target : FeatureSubmenu.PACKAGES) {
                if (destroyed) return;
                loadPackageIcon(pm, target[1]);
            }
        });
    }

    private Drawable loadPackageIcon(PackageManager pm, String packageName) {
        Drawable cached = appIcons.get(packageName);
        if (cached != null || missingIcons.contains(packageName)) return cached;
        try {
            Drawable icon = pm.getApplicationIcon(packageName);
            appIcons.put(packageName, icon);
            return icon;
        } catch (PackageManager.NameNotFoundException missing) {
            missingIcons.add(packageName);
            return null;
        }
    }

    private Drawable copyDrawable(Drawable source) {
        if (source == null) return null;
        Drawable.ConstantState state = source.getConstantState();
        return state != null ? state.newDrawable(getResources()) : source;
    }

    private Drawable defaultAppIcon() {
        if (defaultAppIcon == null) defaultAppIcon = getPackageManager().getDefaultActivityIcon();
        return copyDrawable(defaultAppIcon);
    }

    private void bindPackageIcon(ImageView image, String packageName) {
        Drawable cached = copyDrawable(appIcons.get(packageName));
        if (cached != null) {
            image.setImageDrawable(cached);
            return;
        }
        if (missingIcons.contains(packageName)) {
            image.setImageDrawable(defaultAppIcon());
            return;
        }
        image.setImageDrawable(defaultAppIcon());
        image.setTag(packageName);
        if (destroyed || iconExecutor.isShutdown()) return;
        PackageManager pm = getPackageManager();
        iconExecutor.execute(() -> {
            Drawable loaded = loadPackageIcon(pm, packageName);
            if (destroyed || loaded == null) return;
            mainHandler.post(() -> {
                if (!destroyed && packageName.equals(image.getTag())) {
                    image.setImageDrawable(copyDrawable(loaded));
                }
            });
        });
    }

    private LinearLayout packageIdentity(String[] target, boolean arrow) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(18), dp(18), dp(18)); row.setMinimumHeight(dp(84));
        ImageView image = new ImageView(this);
        bindPackageIcon(image, target[1]);
        row.addView(image, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout labels = column(); TextView title = text(target[0], 18, ink, true);
        labels.addView(title); TextView name = text(target[1], 13, muted, false);
        name.setPadding(0, dp(3), 0, 0); labels.addView(name);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1); params.setMarginStart(dp(16)); params.setMarginEnd(dp(10)); row.addView(labels, params);
        if (arrow) row.addView(icon(R.drawable.ic_chevron, muted), new LinearLayout.LayoutParams(dp(16), dp(24)));
        return row;
    }
    private LinearLayout featureRow(LinearLayout parent, Feature feature, String scopeNote) {
        return switchRow(parent, feature.title, feature.description, scopeNote, feature.key, editable(), enabled -> {
            if (enabled) app.requestScopes(feature.packages);
            if (feature == Feature.AUTO_POWER_SAVE) PowerWidget.changed(app, true);
            if (feature == Feature.CHARGE_CONTROL) {
                PowerWidget.changed(app, false);
                saved(enabled
                    ? "已保存；首次开启请重启手机生效，已激活状态下关闭或调高阈值可立即生效。"
                    : "已保存；若当前正处于断充状态，将立即恢复充电。");
            }
        });
    }
    private LinearLayout switchRow(LinearLayout parent, String label, String description, String scopeNote, String key,
                                   boolean editEnabled, Consumer<Boolean> onSaved) {
        LinearLayout item = column(); item.setPadding(dp(20), dp(14), dp(20), dp(14)); item.setBackground(ripple(surface));
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(label, 17, ink, true); title.setPadding(0, 0, dp(16), 0);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        MiuixSwitch toggle = new MiuixSwitch(this);
        toggle.setContentDescription(label);
        toggle.setChecked(preferences != null && preferences.getBoolean(key, false));
        toggle.setEnabled(editEnabled);
        if (!toggle.isEnabled()) toggle.setAlpha(0.45f);
        row.addView(toggle); item.addView(row);
        if (description != null) item.addView(text(description, 13, muted, false));
        addScopeNote(item, scopeNote, description != null);
        parent.addView(item);
        item.setOnClickListener(view -> { if (toggle.isEnabled()) toggle.toggle(); });
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            if (saving || !editable()) return;
            boolean previous = preferences.getBoolean(key, false);
            if (enabled && FeatureSubmenu.MARKET_NAVIGATION.containsFeatureKey(key)
                    && FeatureSubmenu.MARKET_NAVIGATION.features.stream()
                        .allMatch(tab -> tab.key.equals(key) || preferences.getBoolean(tab.key, false))) {
                saving = true; toggle.setChecked(previous); saving = false;
                saved("请至少保留一个导航项。");
                return;
            }
            if (commit(preferences.edit().putBoolean(key, enabled))) {
                saved("已保存，请重启手机生效。");
                onSaved.accept(enabled);
            }
            else {
                saving = true; toggle.setChecked(previous); saving = false; saveFailed();
            }
        });
        return item;
    }
    private void sidebarTimingRow(LinearLayout parent, String scopeNote) {
        seekBarRow(parent, SidebarGesture.HOLD_KEY,
            SidebarGesture.MIN_HOLD_MILLIS, SidebarGesture.MAX_HOLD_MILLIS, 10, SidebarGesture.DEFAULT_HOLD_MILLIS,
            SidebarGesture::clampHoldMillis,
            value -> String.format(Locale.ROOT, "触发阈值 · %.2f 秒", value / 1000f),
            "系统返回震动后的侧边栏触发阈值，0.10 至 0.50 秒",
            "从系统返回就绪震动开始计时。0.10～0.50 秒，默认 0.30 秒；到期再次震动并切换图标，松手打开，回划取消。",
            scopeNote);
    }
    private void powerSaveThresholdRow(LinearLayout parent, String scopeNote) {
        seekBarRow(parent, PowerSaveRule.THRESHOLD_KEY,
            PowerSaveRule.MIN_THRESHOLD, PowerSaveRule.MAX_THRESHOLD, 1, PowerSaveRule.DEFAULT_THRESHOLD,
            PowerSaveRule::clampThreshold,
            value -> String.format(Locale.ROOT, "触发电量 · %d%%", value),
            "未接通电源时自动开启普通省电模式的电池电量阈值，20% 至 80%",
            "未接通电源时，当电池电量严格低于该阈值自动打开普通省电模式。20%～80%，默认 20%。",
            scopeNote, "触发阈值已保存。", () -> PowerWidget.changed(app, true));
    }
    private void chargeControlThresholdRow(LinearLayout parent, String scopeNote) {
        seekBarRow(parent, ChargeControlRule.THRESHOLD_KEY,
            ChargeControlRule.MIN_THRESHOLD, ChargeControlRule.MAX_THRESHOLD, 1, ChargeControlRule.DEFAULT_THRESHOLD,
            ChargeControlRule::clampThreshold,
            value -> String.format(Locale.ROOT, "断开阈值 · %d%%", value),
            "连接充电器前低于该电量时，充至该百分比自动断开充电的阈值，50% 至 100%",
            "仅当插线前电量严格低于该阈值时触发断充。50%～100%，步进 1%，默认 80%；断充期间调高至高于当前电量立即恢复充电。",
            scopeNote,
            "断开阈值已保存。",
            () -> PowerWidget.changed(app, false));
    }
    private void cornerWheelSpeedRow(LinearLayout parent, String scopeNote) {
        seekBarRow(parent, CornerWheelModel.SPEED_KEY,
            CornerWheelModel.MIN_SPEED_TENTHS, CornerWheelModel.MAX_SPEED_TENTHS, 1, CornerWheelModel.DEFAULT_SPEED_TENTHS,
            CornerWheelModel::clampSpeedTenths,
            value -> String.format(Locale.ROOT, "轮盘转速 · %.1fx", value / 10f),
            "底角斜划轮盘边缘滚动转速，0.1x 至 2.0x",
            "控制手指移至底部或侧边灰色提示条时轮盘闭环转动的角速度。0.1x～2.0x，默认 1.0x；保存后重启手机生效。",
            scopeNote);
    }
    private void seekBarRow(LinearLayout parent, String key, int min, int max, int step, int defaultValue,
                            IntUnaryOperator clamp, IntFunction<String> titleFormat, String contentDescription,
                            String description, String scopeNote) {
        seekBarRow(parent, key, min, max, step, defaultValue, clamp, titleFormat, contentDescription,
            description, scopeNote, "触发阈值已保存，请重启手机生效。", null);
    }
    private void seekBarRow(LinearLayout parent, String key, int min, int max, int step, int defaultValue,
                            IntUnaryOperator clamp, IntFunction<String> titleFormat, String contentDescription,
                            String description, String scopeNote, String savedMessage, Runnable onSaved) {
        LinearLayout item = column(); item.setPadding(dp(20), dp(18), dp(20), dp(18)); parent.addView(item);
        int value = clamp.applyAsInt(preferences == null ? defaultValue : preferences.getInt(key, defaultValue));
        TextView label = text(titleFormat.apply(value), 17, ink, true); item.addView(label);
        MiuixSlider slider = new MiuixSlider(this);
        slider.setMax((max - min) / step); slider.setProgress((value - min) / step);
        slider.setEnabled(editable());
        if (!slider.isEnabled()) slider.setAlpha(0.45f);
        slider.setContentDescription(contentDescription);
        LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(-1, -2);
        sliderParams.topMargin = dp(4);
        sliderParams.bottomMargin = dp(2);
        item.addView(slider, sliderParams);
        item.addView(text(description, 13, muted, false));
        addScopeNote(item, scopeNote, true);
        slider.setOnChangeListener(new MiuixSlider.OnChangeListener() {
            private boolean tracking;
            @Override public void onStartTrackingTouch(MiuixSlider view) { tracking = true; }
            @Override public void onStopTrackingTouch(MiuixSlider view) { tracking = false; save(); }
            @Override public void onProgressChanged(MiuixSlider view, int progress, boolean fromUser) {
                label.setText(titleFormat.apply(min + progress * step));
                if (fromUser && !tracking) save();
            }
            private void save() {
                if (!editable()) return;
                if (commit(preferences.edit().putInt(key, min + slider.getProgress() * step))) {
                    saved(savedMessage);
                    if (onSaved != null) onSaved.run();
                }
                else saveFailed();
            }
        });
    }
    private void addScopeNote(LinearLayout parent, String scopeNote, boolean withTopGap) {
        if (scopeNote == null) return;
        TextView note = text(scopeNote, 13, getColor(R.color.scope_warning_text), false);
        if (withTopGap) note.setPadding(0, dp(4), 0, 0);
        parent.addView(note);
    }
    private boolean commit(SharedPreferences.Editor update) {
        try {
            boolean committed = update.commit();
            if (committed) homeNeedsRefresh = true;
            return committed;
        }
        catch (io.github.libxposed.service.XposedService.ServiceException error) { return false; }
    }
    private void saved(String message) { if (notice != null) notice.setText(message); }
    private void saveFailed() {
        preferences = null;
        rebuildPages();
        Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_LONG).show();
    }
    private void buildNavigation() {
        navTabs.clear();
        navigation.removeAllViews();
        nav("home", "首页", R.drawable.ic_home);
        nav("settings", "设置", R.drawable.ic_settings);
        nav("about", "关于", R.drawable.ic_info);
        updateNavSelection(page, page, 1f);
    }
    private void nav(String target, String label, int resource) {
        LinearLayout item = column(); item.setGravity(Gravity.CENTER); item.setMinimumHeight(dp(64));
        item.setPadding(dp(8), dp(7), dp(8), dp(6)); item.setBackground(ripple(surface));
        Drawable drawable = getDrawable(resource).mutate(); drawable.setTint(muted);
        ImageView iconView = new ImageView(this); iconView.setImageDrawable(drawable);
        item.addView(iconView, new LinearLayout.LayoutParams(dp(25), dp(25)));
        TextView caption = text(label, 12, muted, false); caption.setGravity(Gravity.CENTER); caption.setIncludeFontPadding(false);
        caption.setPadding(0, dp(4), 0, 0); item.addView(caption, new LinearLayout.LayoutParams(-2, -2));
        item.setContentDescription(label);
        item.setOnClickListener(view -> { if (!target.equals(page)) showPage(target); });
        navigation.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        navTabs.add(new NavTab(target, item, drawable, caption));
    }
    private void updateNavSelection(String fromPage, String toPage, float fraction) {
        if (detail || navTabs.isEmpty()) return;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        String activeFrom = category(fromPage) != null ? "settings" : fromPage;
        String activeTo = category(toPage) != null ? "settings" : toPage;
        for (NavTab tab : navTabs) {
            float weight;
            if (activeFrom.equals(activeTo)) weight = tab.target.equals(activeTo) ? 1f : 0f;
            else if (tab.target.equals(activeTo)) weight = clamped;
            else if (tab.target.equals(activeFrom)) weight = 1f - clamped;
            else weight = 0f;
            int color = blendColor(muted, ink, weight);
            if (tab.label.getCurrentTextColor() != color) {
                tab.icon.setTint(color);
                tab.label.setTextColor(color);
            }
            boolean selected = tab.target.equals(clamped >= 0.5f ? activeTo : activeFrom);
            if (tab.container.isSelected() != selected) tab.container.setSelected(selected);
        }
    }
    private static int blendColor(int start, int end, float fraction) {
        if (fraction <= 0f) return start;
        if (fraction >= 1f) return end;
        int a = Math.round(Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * fraction);
        int r = Math.round(Color.red(start) + (Color.red(end) - Color.red(start)) * fraction);
        int g = Math.round(Color.green(start) + (Color.green(end) - Color.green(start)) * fraction);
        int b = Math.round(Color.blue(start) + (Color.blue(end) - Color.blue(start)) * fraction);
        return Color.argb(a, r, g, b);
    }
    private ImageView icon(int resource, int color) {
        ImageView image = new ImageView(this); Drawable drawable = getDrawable(resource).mutate(); drawable.setTint(color); image.setImageDrawable(drawable); return image;
    }
    // The navigation buttons expose the equivalent actions to accessibility services.
    @SuppressLint("ClickableViewAccessibility")
    private final class PageHost extends FrameLayout {
        private final NavigationSwipe swipe;
        private final float flingVelocity;
        private final float maxFlingVelocity;
        private final Rect controlBounds = new Rect();
        private VelocityTracker velocityTracker;
        private PageContent preview;
        private String previewName;
        private float gap;

        PageHost() {
            super(MainActivity.this);
            ViewConfiguration config = ViewConfiguration.get(MainActivity.this);
            swipe = new NavigationSwipe(config.getScaledTouchSlop(), dp(64));
            flingVelocity = Math.max(config.getScaledMinimumFlingVelocity(), dp(240));
            maxFlingVelocity = config.getScaledMaximumFlingVelocity();
        }

        boolean isRtl() { return getLayoutDirection() == View.LAYOUT_DIRECTION_RTL; }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (detail) return false;
            if (pageAnimation != null || pendingTransition != null) return true;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
                    else velocityTracker.clear();
                    velocityTracker.addMovement(event);
                    WindowInsets insets = getRootWindowInsets();
                    Insets edges = insets == null ? Insets.NONE : insets.getInsets(WindowInsets.Type.systemGestures());
                    float x = event.getX(), y = event.getY();
                    boolean eligible = x >= Math.max(dp(24), edges.left) && x <= getWidth() - Math.max(dp(24), edges.right);
                    if (eligible && swipeControl != null && swipeControl.getLocalVisibleRect(controlBounds)) {
                        offsetDescendantRectToMyCoords(swipeControl, controlBounds);
                        eligible = !controlBounds.contains((int) x, (int) y);
                    }
                    swipe.start(x, y, eligible);
                }
                case MotionEvent.ACTION_MOVE -> {
                    trackVelocity(event);
                    return drag(event);
                }
                case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetDrag();
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (detail) return super.onTouchEvent(event);
            if (pageAnimation != null || pendingTransition != null) return true;
            trackVelocity(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE -> drag(event);
                case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    swipe.cancel();
                    finishDrag(false, 0f);
                    recycleVelocityTracker();
                }
                case MotionEvent.ACTION_UP -> {
                    drag(event);
                    float velocityX = 0f;
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                        velocityX = velocityTracker.getXVelocity();
                    }
                    finishDrag(swipe.finish(event.getX(), velocityX, flingVelocity), velocityX);
                    recycleVelocityTracker();
                }
            }
            return true;
        }

        private void trackVelocity(MotionEvent event) {
            if (velocityTracker != null) velocityTracker.addMovement(event);
        }

        void recycleVelocityTracker() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }

        private boolean drag(MotionEvent event) {
            if (!swipe.intercept(event.getX(), event.getY()) || getWidth() == 0) return false;
            float offset = swipe.offset(event.getX());
            if (offset == 0f) {
                if (body != null) body.setTranslationX(0f);
                if (preview != null) positionPages(body, preview.view, 0f, gap);
                updateNavSelection(page, page, 1f);
                return true;
            }
            int step = offset < 0f ? 1 : -1;
            int next = NAV_PAGES.indexOf(page) + (isRtl() ? -step : step);
            if (next < 0 || next >= NAV_PAGES.size()) {
                hidePreviewOnly();
                if (body != null) {
                    enableHardwareLayer(body);
                    body.setTranslationX(NavigationSwipe.rubberBand(offset, getWidth() * 0.24f));
                }
                updateNavSelection(page, page, 1f);
                return true;
            }

            String target = NAV_PAGES.get(next);
            gap = step * getWidth();
            offset = Math.max(-getWidth(), Math.min(getWidth(), offset));
            if (!target.equals(previewName)) {
                hidePreviewOnly();
                preview = pageContent(target);
                previewName = target;
                attachIfNeeded(preview.view);
                preview.view.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                preview.view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                preview.view.setVisibility(View.VISIBLE);
            }
            enableHardwareLayer(body);
            enableHardwareLayer(preview.view);
            positionPages(body, preview.view, offset, gap);
            updateNavSelection(page, target, Math.min(1f, Math.abs(offset) / Math.max(1f, getWidth())));
            return true;
        }

        private void finishDrag(boolean accepted, float velocityX) {
            if (preview == null) {
                if (body != null) {
                    if (body.getTranslationX() != 0f) settleOverscroll(body);
                    else clearHardwareLayer(body);
                }
                return;
            }
            LinearLayout previous = body;
            PageContent adjacent = preview;
            String source = page;
            String target = previewName;
            preview = null;
            previewName = null;
            if (accepted) {
                if ("settings".equals(page)) dismissSearchKeyboard();
                previous.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                previous.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                selectPage(target, adjacent);
            }
            settlePages(previous, adjacent.view, gap, accepted ? -gap : 0f,
                accepted ? previous : adjacent.view, source, target, velocityX, 0L);
        }

        private void hidePreviewOnly() {
            if (preview != null) hidePage(preview.view);
            preview = null;
            previewName = null;
        }

        private void removePreview() {
            hidePreviewOnly();
            if (body != null) {
                body.setTranslationX(0f);
                clearHardwareLayer(body);
            }
            updateNavSelection(page, page, 1f);
        }

        void resetDrag() {
            swipe.cancel();
            recycleVelocityTracker();
            removePreview();
        }
    }
    private TextView infoRow(LinearLayout parent, String label, String value) {
        TextView heading = text(label, 13, muted, false); heading.setPadding(0, dp(8), 0, dp(5)); parent.addView(heading);
        TextView detail = text(value, 15, ink, false); detail.setPadding(0, 0, 0, dp(12)); parent.addView(detail);
        return detail;
    }
    private TextView section(LinearLayout parent, String label) {
        TextView heading = text(label, 13, muted, false); heading.setPadding(dp(12), dp(22), 0, dp(10)); parent.addView(heading);
        return heading;
    }
    private void divider(LinearLayout parent) {
        View line = new View(this); line.setBackgroundColor(getColor(R.color.divider));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1)); params.setMarginStart(dp(20)); params.setMarginEnd(dp(20)); parent.addView(line, params);
    }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private LinearLayout card() { LinearLayout layout = column(); layout.setBackground(round(surface, 22)); layout.setClipToOutline(true); return layout; }
    private LinearLayout paddedCard() { LinearLayout layout = card(); layout.setPadding(dp(20), dp(14), dp(20), dp(14)); return layout; }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setLineSpacing(dp(2), 1); if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return view;
    }
    private GradientDrawable round(int color, int radius) { GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(dp(radius)); return drawable; }
    private RippleDrawable ripple(int color) { return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.touch_feedback)), round(color, 0), round(Color.WHITE, 0)); }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
