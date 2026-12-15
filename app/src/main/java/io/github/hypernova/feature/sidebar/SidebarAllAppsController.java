package io.github.hypernova.feature.sidebar;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.feature.sidebar.SidebarAllAppsCatalog.Snapshot;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppItem;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ButtonIcon;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.LayoutSections;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.Mode;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ShortcutItem;
import io.github.hypernova.feature.sidebar.SidebarExpandButtonView.VectorGlyphView;
import io.github.hypernova.feature.sidebar.SidebarExpandButtonView.VectorGlyphView.Kind;
import io.github.hypernova.hook.HookLog;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages the pinned bottom toggle button on TurboLayout, the cyclic state machine between
 * Toolbox / All-Apps / Pure-Sidebar, smooth spring/blur transitions, and the expanded 3-column UI.
 */
public final class SidebarAllAppsController {
    private static final String COLUMN_TAG = "hypernova_sidebar_column";
    private static final PathInterpolator OPEN_INTERPOLATOR = new PathInterpolator(0.18f, 0.92f, 0.24f, 1.0f);
    private static final PathInterpolator CLOSE_INTERPOLATOR = new PathInterpolator(0.32f, 0.00f, 0.68f, 1.0f);

    private static volatile boolean recommendedCollapsed;
    private static volatile boolean quickFunctionsCollapsed;

    private final Context context;
    private final ClassLoader hostLoader;
    private final SidebarAllAppsCatalog catalog;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ViewGroup turboLayout;
    private View dockView;
    private View boxView;
    private View spaceView;
    private LinearLayout sidebarColumn;
    private SidebarExpandButtonView expandButton;

    private Object dockHolder;
    private Object dockManager;
    private FrameLayout windowRoot;
    private boolean isLeftSide;
    private Mode currentMode = Mode.PURE_SIDEBAR;
    private boolean blurSupported;

    private LinearLayout allAppsPanel;
    private EditText searchInput;
    private View clearSearchBtn;
    private ScrollView bodyScrollView;
    private LinearLayout sectionsContainer;
    private LinearLayout recommendedBody;
    private TextView recommendedChevron;
    private LinearLayout quickBody;
    private TextView quickChevron;

    private Snapshot renderedSnapshot;
    private String renderedQuery = "\u0000";

    public SidebarAllAppsController(
            Context context, ClassLoader hostLoader, SidebarAllAppsCatalog catalog) {
        this.context = context;
        this.hostLoader = hostLoader;
        this.catalog = catalog;
        this.blurSupported = queryHostBlurSupported();
    }

    public void attachToTurboLayout(ViewGroup turbo) {
        if (turbo == null) return;
        this.turboLayout = turbo;
        View dock = asView(callSafe(turbo, "getDockLayout"));
        if (dock == null) return;
        this.dockView = dock;
        this.boxView = asView(callSafe(turbo, "getBoxView"));
        this.spaceView = findSpaceChild(turbo);
        this.isLeftSide = readTurboLeftFlag(turbo);

        if (dock.getParent() instanceof LinearLayout parent && COLUMN_TAG.equals(parent.getTag())) {
            this.sidebarColumn = parent;
            if (expandButton != null) expandButton.setLeftSide(isLeftSide);
            return;
        }

        int dockIndex = turbo.indexOfChild(dock);
        if (dockIndex < 0) return;

        float density = context.getResources().getDisplayMetrics().density;
        ViewGroup.LayoutParams origLp = dock.getLayoutParams();
        int dockWidth = origLp != null && origLp.width > 0 ? origLp.width : Math.round(66f * density);
        int baseHeight = origLp != null && origLp.height > 0 ? origLp.height : Math.round(362f * density);
        int screenH = context.getResources().getDisplayMetrics().heightPixels;
        int extraBtnH = Math.round(52f * density);
        int maxColH = Math.max(baseHeight, Math.round(screenH * 0.86f));
        int targetColH = Math.min(maxColH, baseHeight + extraBtnH);

        LinearLayout column = new LinearLayout(context);
        column.setTag(COLUMN_TAG);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        transferPillAppearance(turbo, dock, column);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(dockWidth, targetColH);
        if (origLp instanceof ViewGroup.MarginLayoutParams mlp) {
            colLp.leftMargin = mlp.leftMargin;
            colLp.topMargin = mlp.topMargin;
            colLp.rightMargin = mlp.rightMargin;
            colLp.bottomMargin = mlp.bottomMargin;
        }

        turbo.removeViewAt(dockIndex);
        dock.setPadding(
            dock.getPaddingLeft(),
            dock.getPaddingTop(),
            dock.getPaddingRight(),
            Math.round(4f * density));
        column.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        View divider = new View(context);
        divider.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(Math.round(30f * density), 1);
        divLp.topMargin = Math.round(2f * density);
        divLp.bottomMargin = Math.round(2f * density);
        column.addView(divider, divLp);

        SidebarExpandButtonView btn = new SidebarExpandButtonView(context);
        btn.setLeftSide(isLeftSide);
        btn.setOnClickListener(v -> toggleNextMode());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.round(47f * density));
        column.addView(btn, btnLp);

        turbo.addView(column, dockIndex, colLp);
        this.sidebarColumn = column;
        this.expandButton = btn;
    }

    public void onWindowCreated(Object jVar) {
        if (jVar == null) return;
        this.dockHolder = jVar;
        this.windowRoot = asFrameLayout(callSafe(jVar, "z"));
        this.dockManager = callSafe(jVar, "o");
        this.blurSupported = queryHostBlurSupported();
        Object leftRes = callSafe(jVar, "H");
        if (leftRes instanceof Boolean b) this.isLeftSide = b;

        if (turboLayout != null) {
            this.boxView = asView(callSafe(turboLayout, "getBoxView"));
            this.spaceView = findSpaceChild(turboLayout);
        }
        if (expandButton != null) {
            expandButton.setLeftSide(isLeftSide);
        }

        boolean hasToolbox = boxView != null;
        this.currentMode = SidebarAllAppsModel.initialMode(hasToolbox);
        if (boxView != null) {
            boxView.animate().cancel();
            boxView.setVisibility(View.VISIBLE);
            resetViewTransform(boxView);
        }
        if (spaceView != null) {
            spaceView.setVisibility(View.VISIBLE);
        }
        if (expandButton != null) {
            expandButton.setIconState(SidebarAllAppsModel.buttonIconFor(currentMode, hasToolbox), false);
        }
        if (allAppsPanel != null) {
            allAppsPanel.animate().cancel();
            allAppsPanel.setVisibility(View.GONE);
            if (allAppsPanel.getParent() != windowRoot && allAppsPanel.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(allAppsPanel);
            }
        }
        if (searchInput != null && !TextUtils.isEmpty(searchInput.getText())) {
            searchInput.setText("");
        }
        restoreWindowNotFocusable();

        catalog.loadAsync(true, snapshot -> {
            if (currentMode == Mode.ALL_APPS && allAppsPanel != null && allAppsPanel.getVisibility() == View.VISIBLE) {
                renderSections(snapshot, currentQuery());
            }
        });
    }

    public void syncCornerRadius(float radius) {
        if (sidebarColumn != null && radius > 0f) {
            applyRoundedOutline(sidebarColumn, radius);
        }
        if (dockView != null && dockView.getClipToOutline()) {
            dockView.setClipToOutline(false);
        }
    }

    public void onWindowDismissing(boolean animated) {
        hideKeyboardAndClearFocus();
        restoreWindowNotFocusable();
        if (searchInput != null && !TextUtils.isEmpty(searchInput.getText())) {
            searchInput.setText("");
        }
        if (allAppsPanel != null && allAppsPanel.getVisibility() == View.VISIBLE) {
            allAppsPanel.animate().cancel();
            if (animated) {
                float dir = isLeftSide ? -1f : 1f;
                float density = context.getResources().getDisplayMetrics().density;
                allAppsPanel.animate()
                    .alpha(0f)
                    .scaleX(0.86f)
                    .scaleY(0.88f)
                    .translationX(dir * 16f * density)
                    .setDuration(140L)
                    .setInterpolator(CLOSE_INTERPOLATOR)
                    .withEndAction(() -> {
                        if (allAppsPanel != null) allAppsPanel.setVisibility(View.GONE);
                    })
                    .start();
            } else {
                allAppsPanel.setVisibility(View.GONE);
                resetViewTransform(allAppsPanel);
            }
        }
    }

    private void toggleNextMode() {
        if (dockManager == null || windowRoot == null) return;
        boolean hasToolbox = boxView != null;
        Mode next = SidebarAllAppsModel.nextMode(currentMode, hasToolbox);
        if (next == currentMode) return;
        currentMode = next;

        if (expandButton != null) {
            expandButton.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            expandButton.setIconState(SidebarAllAppsModel.buttonIconFor(currentMode, hasToolbox), true);
        }

        switch (currentMode) {
            case ALL_APPS -> transitionToAllApps();
            case PURE_SIDEBAR -> transitionToPureSidebar();
            case TOOLBOX -> transitionToToolbox();
        }
    }

    private void transitionToAllApps() {
        float density = context.getResources().getDisplayMetrics().density;
        float dir = isLeftSide ? -1f : 1f;

        if (boxView != null) {
            boxView.animate().cancel();
            boxView.animate()
                .alpha(0f)
                .scaleX(0.90f)
                .scaleY(0.90f)
                .translationX(dir * 12f * density)
                .setDuration(165L)
                .setInterpolator(CLOSE_INTERPOLATOR)
                .withEndAction(() -> {
                    if (currentMode != Mode.TOOLBOX && boxView != null) {
                        boxView.setVisibility(View.INVISIBLE);
                        if (spaceView != null) spaceView.setVisibility(View.INVISIBLE);
                        resetViewTransform(boxView);
                    }
                })
                .start();
        }

        ensureAllAppsPanelAttached();
        if (allAppsPanel == null) return;
        positionAllAppsPanel();

        Snapshot snapshot = catalog.latestSnapshot();
        if (snapshot != null) {
            renderSections(snapshot, currentQuery());
        }
        catalog.loadAsync(true, refreshed -> {
            if (currentMode == Mode.ALL_APPS) {
                renderSections(refreshed, currentQuery());
            }
        });

        allAppsPanel.animate().cancel();
        ViewGroup.LayoutParams lp = allAppsPanel.getLayoutParams();
        float panelW = lp != null && lp.width > 0 ? lp.width : 246f * density;
        float panelH = lp != null && lp.height > 0 ? lp.height : 410f * density;
        allAppsPanel.setVisibility(View.VISIBLE);
        allAppsPanel.setPivotX(isLeftSide ? 0f : panelW);
        allAppsPanel.setPivotY(panelH * 0.86f);
        allAppsPanel.setAlpha(0f);
        allAppsPanel.setScaleX(0.84f);
        allAppsPanel.setScaleY(0.86f);
        allAppsPanel.setTranslationX(dir * 18f * density);
        allAppsPanel.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .setDuration(240L)
            .setInterpolator(OPEN_INTERPOLATOR)
            .start();
    }

    private void transitionToPureSidebar() {
        hideKeyboardAndClearFocus();
        restoreWindowNotFocusable();
        if (boxView != null && boxView.getVisibility() == View.VISIBLE) {
            boxView.setVisibility(View.INVISIBLE);
            resetViewTransform(boxView);
        }
        if (spaceView != null) spaceView.setVisibility(View.INVISIBLE);
        animateAllAppsOut();
    }

    private void transitionToToolbox() {
        hideKeyboardAndClearFocus();
        restoreWindowNotFocusable();
        animateAllAppsOut();

        if (boxView == null) return;
        if (spaceView != null) spaceView.setVisibility(View.VISIBLE);
        float density = context.getResources().getDisplayMetrics().density;
        float dir = isLeftSide ? -1f : 1f;
        boxView.animate().cancel();
        boxView.setVisibility(View.VISIBLE);
        boxView.setAlpha(0f);
        boxView.setScaleX(0.90f);
        boxView.setScaleY(0.90f);
        boxView.setTranslationX(dir * 12f * density);
        boxView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .setDuration(220L)
            .setInterpolator(OPEN_INTERPOLATOR)
            .start();
    }

    private void animateAllAppsOut() {
        if (allAppsPanel == null || allAppsPanel.getVisibility() != View.VISIBLE) return;
        float density = context.getResources().getDisplayMetrics().density;
        float dir = isLeftSide ? -1f : 1f;
        allAppsPanel.animate().cancel();
        allAppsPanel.animate()
            .alpha(0f)
            .scaleX(0.86f)
            .scaleY(0.88f)
            .translationX(dir * 16f * density)
            .setDuration(180L)
            .setInterpolator(CLOSE_INTERPOLATOR)
            .withEndAction(() -> {
                if (currentMode != Mode.ALL_APPS && allAppsPanel != null) {
                    allAppsPanel.setVisibility(View.GONE);
                    resetViewTransform(allAppsPanel);
                }
            })
            .start();
    }

    private void ensureAllAppsPanelAttached() {
        if (windowRoot == null) return;
        if (allAppsPanel == null) {
            allAppsPanel = buildAllAppsPanel();
        }
        applyPanelSurfaceStyle(allAppsPanel);
        if (allAppsPanel.getParent() != windowRoot) {
            if (allAppsPanel.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(allAppsPanel);
            }
            windowRoot.addView(allAppsPanel, new FrameLayout.LayoutParams(0, 0));
        }
    }

    private void positionAllAppsPanel() {
        if (windowRoot == null || allAppsPanel == null || sidebarColumn == null) return;
        float density = context.getResources().getDisplayMetrics().density;
        int rootW = windowRoot.getWidth() > 0
            ? windowRoot.getWidth() : context.getResources().getDisplayMetrics().widthPixels;
        int rootH = windowRoot.getHeight() > 0
            ? windowRoot.getHeight() : context.getResources().getDisplayMetrics().heightPixels;
        boolean landscape = rootW > rootH;

        int[] rootLoc = new int[2];
        int[] colLoc = new int[2];
        windowRoot.getLocationInWindow(rootLoc);
        sidebarColumn.getLocationInWindow(colLoc);

        int colW = sidebarColumn.getWidth() > 0 ? sidebarColumn.getWidth() : Math.round(66f * density);
        int colH = sidebarColumn.getHeight() > 0 ? sidebarColumn.getHeight() : Math.round(380f * density);
        int colLeft = colLoc[0] - rootLoc[0];
        int colTop = colLoc[1] - rootLoc[1];
        if (colLeft <= 0 && !isLeftSide) {
            colLeft = rootW - colW - Math.round(12f * density);
            colTop = Math.max(Math.round(48f * density), (rootH - colH) / 2);
        }
        int colRight = colLeft + colW;

        int edgeMargin = Math.round((landscape ? 16f : 12f) * density);
        int gap = Math.round(10f * density);
        int availableW = isLeftSide ? (rootW - colRight - gap - edgeMargin) : (colLeft - gap - edgeMargin);
        int preferredW = Math.round((landscape ? 256f : 246f) * density);
        int panelW = Math.min(preferredW, Math.max(Math.round(180f * density), availableW));

        int safeTop = Math.round((landscape ? 14f : 38f) * density);
        int safeBot = Math.round((landscape ? 14f : 28f) * density);
        int maxH = Math.max(Math.round(220f * density), rootH - safeTop - safeBot);
        int preferredH = landscape ? Math.max(colH, Math.round(320f * density)) : Math.max(colH, Math.round(414f * density));
        int panelH = Math.min(maxH, preferredH);

        int panelLeft = isLeftSide
            ? Math.min(rootW - edgeMargin - panelW, colRight + gap)
            : Math.max(edgeMargin, colLeft - gap - panelW);
        int desiredTop = colTop + (colH - panelH) / 2;
        int panelTop = Math.max(safeTop, Math.min(rootH - safeBot - panelH, desiredTop));

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) allAppsPanel.getLayoutParams();
        if (lp == null) lp = new FrameLayout.LayoutParams(panelW, panelH);
        lp.width = panelW;
        lp.height = panelH;
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = panelLeft;
        lp.topMargin = panelTop;
        allAppsPanel.setLayoutParams(lp);
    }

    private LinearLayout buildAllAppsPanel() {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setFocusable(false);
        panel.setPadding(
            Math.round(12f * density),
            Math.round(12f * density),
            Math.round(12f * density),
            Math.round(10f * density));

        // Top row: Search capsule + Edit button (matches Fig 2).
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.round(38f * density));
        topLp.bottomMargin = Math.round(10f * density);

        LinearLayout searchCapsule = new LinearLayout(context);
        searchCapsule.setOrientation(LinearLayout.HORIZONTAL);
        searchCapsule.setGravity(Gravity.CENTER_VERTICAL);
        searchCapsule.setPadding(
            Math.round(11f * density), 0, Math.round(8f * density), 0);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setShape(GradientDrawable.RECTANGLE);
        searchBg.setCornerRadius(19f * density);
        searchBg.setColor(0x28000000);
        searchBg.setStroke(Math.max(1, Math.round(0.6f * density)), 0x26FFFFFF);
        searchCapsule.setBackground(searchBg);

        VectorGlyphView searchIcon = new VectorGlyphView(context, Kind.SEARCH, 0xD8FFFFFF);
        LinearLayout.LayoutParams searchIconLp = new LinearLayout.LayoutParams(
            Math.round(15f * density), Math.round(15f * density));
        searchIconLp.rightMargin = Math.round(7f * density);
        searchCapsule.addView(searchIcon, searchIconLp);

        EditText edit = new EditText(context);
        edit.setBackground(null);
        edit.setHint("搜索应用");
        edit.setHintTextColor(0xA8FFFFFF);
        edit.setTextColor(0xF5FFFFFF);
        edit.setTextSize(13.5f);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        edit.setPadding(0, 0, 0, 0);
        edit.setShadowLayer(1.6f * density, 0f, 0.7f * density, 0x45000000);
        edit.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) enableWindowImeFocus(v);
        });
        edit.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                enableWindowImeFocus(v);
            }
            return false;
        });
        edit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                hideKeyboardAndClearFocus();
                return true;
            }
            return false;
        });
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                if (clearSearchBtn != null) {
                    clearSearchBtn.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (renderedSnapshot != null) {
                    renderSections(renderedSnapshot, q);
                }
            }
        });
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
        searchCapsule.addView(edit, editLp);
        this.searchInput = edit;

        VectorGlyphView clearBtn = new VectorGlyphView(context, Kind.CLEAR, 0xCCFFFFFF);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setPadding(Math.round(4f * density), Math.round(4f * density), Math.round(4f * density), Math.round(4f * density));
        clearBtn.setOnClickListener(v -> {
            edit.setText("");
            hideKeyboardAndClearFocus();
        });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
            Math.round(20f * density), Math.round(20f * density));
        searchCapsule.addView(clearBtn, clearLp);
        this.clearSearchBtn = clearBtn;

        LinearLayout.LayoutParams capsuleLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
        topBar.addView(searchCapsule, capsuleLp);

        FrameLayout editBtnWrap = new FrameLayout(context);
        editBtnWrap.setContentDescription("编辑常用小窗应用");
        GradientDrawable editBg = new GradientDrawable();
        editBg.setShape(GradientDrawable.OVAL);
        editBg.setColor(0x28000000);
        editBg.setStroke(Math.max(1, Math.round(0.6f * density)), 0x26FFFFFF);
        editBtnWrap.setBackground(editBg);
        VectorGlyphView editGlyph = new VectorGlyphView(context, Kind.EDIT, 0xECFFFFFF);
        FrameLayout.LayoutParams glyphLp = new FrameLayout.LayoutParams(
            Math.round(16f * density), Math.round(16f * density), Gravity.CENTER);
        editBtnWrap.addView(editGlyph, glyphLp);
        editBtnWrap.setOnTouchListener(scaleTouchListener());
        editBtnWrap.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (catalog.openEditActivity(context)) {
                dismissHostSidebar();
            }
        });
        LinearLayout.LayoutParams editBtnLp = new LinearLayout.LayoutParams(
            Math.round(36f * density), Math.round(36f * density));
        editBtnLp.leftMargin = Math.round(8f * density);
        topBar.addView(editBtnWrap, editBtnLp);

        panel.addView(topBar, topLp);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroll.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_MOVE && searchInput != null && searchInput.hasFocus()) {
                hideKeyboardAndClearFocus();
            }
            return false;
        });
        LinearLayout sections = new LinearLayout(context);
        sections.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sections, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        this.bodyScrollView = scroll;
        this.sectionsContainer = sections;

        panel.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        return panel;
    }

    private void renderSections(Snapshot snapshot, String query) {
        if (snapshot == null || sectionsContainer == null) return;
        String safeQuery = query != null ? query : "";
        if (snapshot == renderedSnapshot && safeQuery.equals(renderedQuery)) return;
        renderedSnapshot = snapshot;
        renderedQuery = safeQuery;

        LayoutSections sections = SidebarAllAppsModel.buildSections(
            snapshot.apps, snapshot.recentOrder, snapshot.shortcuts, snapshot.pinnedSet, safeQuery);
        sectionsContainer.removeAllViews();
        recommendedBody = null;
        recommendedChevron = null;
        quickBody = null;
        quickChevron = null;

        float density = context.getResources().getDisplayMetrics().density;
        if (sections.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText(sections.searching ? "未找到匹配的应用或快捷功能" : "暂无更多小窗应用");
            empty.setTextColor(0xC0FFFFFF);
            empty.setTextSize(13f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Math.round(32f * density), 0, Math.round(32f * density));
            empty.setShadowLayer(1.5f * density, 0f, 0.7f * density, 0x45000000);
            sectionsContainer.addView(empty);
            return;
        }

        if (!sections.searching && !sections.recommendedApps.isEmpty()) {
            buildCollapsibleAppSection(
                "推荐应用",
                sections.recommendedApps,
                recommendedCollapsed,
                collapsed -> recommendedCollapsed = collapsed,
                true);
        }

        if (!sections.quickFunctions.isEmpty()) {
            buildCollapsibleShortcutSection(
                "快捷功能",
                sections.quickFunctions,
                !sections.searching && quickFunctionsCollapsed,
                collapsed -> quickFunctionsCollapsed = collapsed,
                !sections.searching);
        }

        if (!sections.allApps.isEmpty()) {
            TextView allHeader = buildSectionHeaderLabel(sections.searching ? "匹配应用" : "全部小窗应用", null, false);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
            hLp.bottomMargin = Math.round(6f * density);
            sectionsContainer.addView(allHeader, hLp);

            LinearLayout grid = buildAppGrid(sections.allApps);
            sectionsContainer.addView(grid);
        }
    }

    private interface CollapseListener {
        void onToggled(boolean collapsed);
    }

    private void buildCollapsibleAppSection(
            String title,
            List<AppItem> apps,
            boolean initiallyCollapsed,
            CollapseListener listener,
            boolean allowCollapse) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout body = buildAppGrid(apps);
        body.setClipChildren(true);
        if (initiallyCollapsed) {
            body.setVisibility(View.GONE);
        }

        TextView[] chevronHolder = new TextView[1];
        View header = buildCollapsibleHeader(title, apps.size(), initiallyCollapsed, chevronHolder, () -> {
            if (!allowCollapse) return;
            boolean nextCollapsed = body.getVisibility() == View.VISIBLE;
            listener.onToggled(nextCollapsed);
            animateSectionCollapse(body, chevronHolder[0], nextCollapsed);
        });
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
        hLp.bottomMargin = Math.round(6f * density);
        sectionsContainer.addView(header, hLp);
        sectionsContainer.addView(body);
        this.recommendedBody = body;
        this.recommendedChevron = chevronHolder[0];
    }

    private void buildCollapsibleShortcutSection(
            String title,
            List<ShortcutItem> items,
            boolean initiallyCollapsed,
            CollapseListener listener,
            boolean allowCollapse) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout body = buildShortcutGrid(items);
        body.setClipChildren(true);
        if (initiallyCollapsed) {
            body.setVisibility(View.GONE);
        }

        TextView[] chevronHolder = new TextView[1];
        View header = allowCollapse
            ? buildCollapsibleHeader(title, items.size(), initiallyCollapsed, chevronHolder, () -> {
                boolean nextCollapsed = body.getVisibility() == View.VISIBLE;
                listener.onToggled(nextCollapsed);
                animateSectionCollapse(body, chevronHolder[0], nextCollapsed);
            })
            : buildSectionHeaderLabel(title, null, false);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
        hLp.bottomMargin = Math.round(6f * density);
        sectionsContainer.addView(header, hLp);
        sectionsContainer.addView(body);
        this.quickBody = body;
        this.quickChevron = chevronHolder[0];
    }

    private View buildCollapsibleHeader(
            String title, int count, boolean collapsed, TextView[] chevronOut, Runnable onToggle) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(
            Math.round(4f * density),
            Math.round(3f * density),
            Math.round(4f * density),
            Math.round(3f * density));
        row.setOnClickListener(v -> onToggle.run());

        TextView titleView = buildSectionHeaderLabel(title, count + "项", true);
        row.addView(titleView, new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView chevron = new TextView(context);
        chevron.setText("⌄");
        chevron.setTextColor(0xC0FFFFFF);
        chevron.setTextSize(14f);
        chevron.setGravity(Gravity.CENTER);
        chevron.setRotation(collapsed ? -90f : 0f);
        chevron.setShadowLayer(1.5f * density, 0f, 0.7f * density, 0x45000000);
        row.addView(chevron, new LinearLayout.LayoutParams(
            Math.round(20f * density), Math.round(20f * density)));
        chevronOut[0] = chevron;
        return row;
    }

    private TextView buildSectionHeaderLabel(String title, String suffix, boolean insideRow) {
        float density = context.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(context);
        tv.setText(suffix != null ? title + " · " + suffix : title);
        tv.setTextColor(0xDCFFFFFF);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        tv.setShadowLayer(1.6f * density, 0f, 0.7f * density, 0x4C000000);
        if (!insideRow) {
            tv.setPadding(Math.round(4f * density), 0, Math.round(4f * density), 0);
        }
        return tv;
    }

    private LinearLayout buildAppGrid(List<AppItem> apps) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < apps.size(); i += 3) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Math.round(8f * density);
            for (int col = 0; col < 3; col++) {
                int idx = i + col;
                View cell = idx < apps.size() ? buildAppCell(apps.get(idx)) : new View(context);
                row.addView(cell, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            }
            grid.addView(row, rowLp);
        }
        return grid;
    }

    private LinearLayout buildShortcutGrid(List<ShortcutItem> items) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.size(); i += 3) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Math.round(8f * density);
            for (int col = 0; col < 3; col++) {
                int idx = i + col;
                View cell = idx < items.size() ? buildShortcutCell(items.get(idx)) : new View(context);
                row.addView(cell, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            }
            grid.addView(row, rowLp);
        }
        return grid;
    }

    private View buildAppCell(AppItem item) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout cell = createGridCellContainer();
        ImageView iconView = createGridIconView(density);
        catalog.loadAppIconAsync(item, iconView);
        TextView labelView = createGridLabelView(item.label, density);
        cell.addView(iconView, createGridIconLp(density));
        cell.addView(labelView, createGridLabelLp(density));
        cell.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            hideKeyboardAndClearFocus();
            catalog.launchApp(v, item);
            dismissHostSidebar();
        });
        return cell;
    }

    private View buildShortcutCell(ShortcutItem item) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout cell = createGridCellContainer();
        ImageView iconView = createGridIconView(density);
        catalog.bindShortcutIcon(item, iconView, 0xFF3E4450);
        TextView labelView = createGridLabelView(item.title, density);
        cell.addView(iconView, createGridIconLp(density));
        cell.addView(labelView, createGridLabelLp(density));
        cell.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            hideKeyboardAndClearFocus();
            catalog.launchShortcut(v, item);
            dismissHostSidebar();
        });
        return cell;
    }

    private LinearLayout createGridCellContainer() {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(
            Math.round(3f * density),
            Math.round(3f * density),
            Math.round(3f * density),
            Math.round(3f * density));
        cell.setOnTouchListener(scaleTouchListener());
        return cell;
    }

    private ImageView createGridIconView(float density) {
        ImageView iv = new ImageView(context);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        applyRoundedOutline(iv, 12f * density);
        return iv;
    }

    private LinearLayout.LayoutParams createGridIconLp(float density) {
        int iconSz = Math.round(46f * density);
        return new LinearLayout.LayoutParams(iconSz, iconSz);
    }

    private TextView createGridLabelView(String text, float density) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(0xF0FFFFFF);
        tv.setTextSize(11f);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        tv.setShadowLayer(1.8f * density, 0f, 0.8f * density, 0x55000000);
        return tv;
    }

    private LinearLayout.LayoutParams createGridLabelLp(float density) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(5f * density);
        return lp;
    }

    private void animateSectionCollapse(LinearLayout body, TextView chevron, boolean collapse) {
        if (chevron != null) {
            chevron.animate().rotation(collapse ? -90f : 0f).setDuration(200L).setInterpolator(OPEN_INTERPOLATOR).start();
        }
        Object prev = body.getTag();
        if (prev instanceof ValueAnimator oldAnim) {
            oldAnim.cancel();
        }
        int parentW = sectionsContainer != null && sectionsContainer.getWidth() > 0
            ? sectionsContainer.getWidth() : Math.round(220f * context.getResources().getDisplayMetrics().density);
        body.measure(
            View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int fullH = Math.max(1, body.getMeasuredHeight());

        ViewGroup.LayoutParams lp = body.getLayoutParams();
        if (lp == null) {
            lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        final ViewGroup.LayoutParams targetLp = lp;

        ValueAnimator anim;
        if (collapse) {
            int startH = body.getHeight() > 0 ? body.getHeight() : fullH;
            anim = ValueAnimator.ofInt(startH, 0);
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    body.setVisibility(View.GONE);
                    targetLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    body.setLayoutParams(targetLp);
                    body.setAlpha(1f);
                }
            });
        } else {
            body.setVisibility(View.VISIBLE);
            targetLp.height = 0;
            body.setLayoutParams(targetLp);
            body.setAlpha(0f);
            anim = ValueAnimator.ofInt(0, fullH);
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    targetLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    body.setLayoutParams(targetLp);
                    body.setAlpha(1f);
                }
            });
        }
        anim.setDuration(210L);
        anim.setInterpolator(OPEN_INTERPOLATOR);
        anim.addUpdateListener(a -> {
            int h = (int) a.getAnimatedValue();
            targetLp.height = h;
            body.setLayoutParams(targetLp);
            body.setAlpha(fullH > 0 ? Math.max(0f, Math.min(1f, h / (float) fullH)) : 1f);
        });
        body.setTag(anim);
        anim.start();
    }

    private void transferPillAppearance(ViewGroup turbo, View dock, LinearLayout column) {
        Resources res = context.getResources();
        Drawable bg = dock.getBackground();
        if (bg != null && bg.getConstantState() != null) {
            column.setBackground(bg.getConstantState().newDrawable(res).mutate());
        } else if (!blurSupported) {
            GradientDrawable fallback = new GradientDrawable();
            fallback.setShape(GradientDrawable.RECTANGLE);
            fallback.setColor(0xDC26282E);
            column.setBackground(fallback);
        } else {
            column.setBackgroundColor(0x28262626);
        }
        if (blurSupported) {
            boolean gameStyle = false;
            try {
                Object styleObj = XposedHelpers.getObjectField(turbo, "j");
                if (styleObj != null) {
                    gameStyle = (boolean) XposedHelpers.callMethod(styleObj, "f");
                }
            } catch (Throwable ignored) {
            }
            if (gameStyle) {
                applyNativeBlur(column, true, false);
            } else {
                applyPillPreserveBlur(column);
            }
            clearNativeBlur(dock);
        }
        dock.setBackground(null);
        float radius = readHostCornerRadius(res);
        applyRoundedOutline(column, radius);
        dock.setClipToOutline(false);
    }

    private void applyPanelSurfaceStyle(LinearLayout panel) {
        if (panel == null) return;
        Resources res = context.getResources();
        float radius = readHostCornerRadius(res);
        boolean darkMode = (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (blurSupported) {
            panel.setBackgroundColor(darkMode ? 0x991C1D22 : 0x26FFFFFF);
            applyNativeBlur(panel, darkMode, true);
        } else {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(radius);
            bg.setColor(darkMode ? 0xEB202228 : 0xE6343844);
            bg.setStroke(Math.max(1, Math.round(context.getResources().getDisplayMetrics().density)), 0x2AFFFFFF);
            panel.setBackground(bg);
        }
        applyRoundedOutline(panel, radius);
    }

    private void applyPillPreserveBlur(ViewGroup target) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls == null) return;
            XposedHelpers.callStaticMethod(mCls, "g", target, true);
            XposedHelpers.callStaticMethod(mCls, "d", target, 1);
            XposedHelpers.callStaticMethod(mCls, "f", target, 1);
        } catch (Throwable t) {
            HookLog.error("sidebarExpandPillBlur", t);
        }
    }

    private void applyNativeBlur(ViewGroup target, boolean darkTint, boolean strongerBlur) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls == null) return;
            XposedHelpers.callStaticMethod(mCls, "g", target, true);
            XposedHelpers.callStaticMethod(mCls, "d", target, 1);
            XposedHelpers.callStaticMethod(mCls, "e", target, strongerBlur ? 64 : 50);
            XposedHelpers.callStaticMethod(mCls, "f", target, 1);
            ArrayList<Point> points = new ArrayList<>(2);
            if (darkTint) {
                points.add(new Point(0xCE202228, 3));
                points.add(new Point(0x4D000000, 15));
            } else {
                points.add(new Point(-786094811, 3));
                points.add(new Point(-7566196, 15));
            }
            XposedHelpers.callStaticMethod(mCls, "c", target, points);
        } catch (Throwable t) {
            HookLog.error("sidebarExpandBlur", t);
        }
    }

    private void clearNativeBlur(View target) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls == null) return;
            XposedHelpers.callStaticMethod(mCls, "g", target, false);
            if (target instanceof ViewGroup vg) {
                XposedHelpers.callStaticMethod(mCls, "d", vg, 0);
            }
            XposedHelpers.callStaticMethod(mCls, "f", target, 0);
        } catch (Throwable ignored) {
        }
    }

    private boolean queryHostBlurSupported() {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls != null) {
                return (boolean) XposedHelpers.callStaticMethod(mCls, "b", context);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private float readHostCornerRadius(Resources res) {
        try {
            Class<?> hCls = XposedHelpers.findClassIfExists("U2.h", hostLoader);
            if (hCls != null) {
                Object val = XposedHelpers.callStaticMethod(hCls, "c", res);
                if (val instanceof Number n && n.floatValue() > 0f) return n.floatValue();
            }
        } catch (Throwable ignored) {
        }
        return 24f * res.getDisplayMetrics().density;
    }

    private void applyRoundedOutline(View view, float radius) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls != null) {
                XposedHelpers.callStaticMethod(mCls, "a", view, radius);
                return;
            }
        } catch (Throwable ignored) {
        }
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
    }

    private void enableWindowImeFocus(View focusTarget) {
        if (windowRoot == null) return;
        ViewGroup.LayoutParams rawLp = windowRoot.getLayoutParams();
        if (rawLp instanceof WindowManager.LayoutParams lp) {
            boolean changed = false;
            if ((lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0) {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                lp.flags &= ~WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
                lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
                changed = true;
            }
            if (changed) updateHostWindowLayout(lp);
        }
        mainHandler.post(() -> {
            if (focusTarget != null) {
                focusTarget.requestFocus();
                InputMethodManager imm = context.getSystemService(InputMethodManager.class);
                if (imm != null) {
                    imm.showSoftInput(focusTarget, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private void hideKeyboardAndClearFocus() {
        if (searchInput != null) {
            InputMethodManager imm = context.getSystemService(InputMethodManager.class);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
            searchInput.clearFocus();
        }
        restoreWindowNotFocusable();
    }

    private void restoreWindowNotFocusable() {
        if (windowRoot == null) return;
        ViewGroup.LayoutParams rawLp = windowRoot.getLayoutParams();
        if (rawLp instanceof WindowManager.LayoutParams lp) {
            if ((lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                updateHostWindowLayout(lp);
            }
        }
    }

    private void updateHostWindowLayout(WindowManager.LayoutParams lp) {
        if (windowRoot == null || lp == null) return;
        try {
            if (dockManager != null) {
                XposedHelpers.callMethod(dockManager, "Z1", windowRoot, lp);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            WindowManager wm = context.getSystemService(WindowManager.class);
            if (wm != null && windowRoot.isAttachedToWindow()) {
                wm.updateViewLayout(windowRoot, lp);
            }
        } catch (Throwable ignored) {
        }
    }

    private void dismissHostSidebar() {
        hideKeyboardAndClearFocus();
        restoreWindowNotFocusable();
        if (dockManager != null && dockHolder != null) {
            try {
                XposedHelpers.callMethod(dockManager, "X", dockHolder);
            } catch (Throwable t) {
                HookLog.error("sidebarExpandDismiss", t);
            }
        }
    }

    private View.OnTouchListener scaleTouchListener() {
        return (v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(85L).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140L).setInterpolator(OPEN_INTERPOLATOR).start();
            }
            return false;
        };
    }

    private String currentQuery() {
        if (searchInput == null || searchInput.getText() == null) return "";
        return searchInput.getText().toString();
    }

    private static View findSpaceChild(ViewGroup turbo) {
        for (int i = 0; i < turbo.getChildCount(); i++) {
            View child = turbo.getChildAt(i);
            if (child instanceof Space) return child;
        }
        return null;
    }

    private static boolean readTurboLeftFlag(ViewGroup turbo) {
        try {
            return XposedHelpers.getBooleanField(turbo, "a");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object callSafe(Object target, String method) {
        try {
            return XposedHelpers.callMethod(target, method);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static View asView(Object obj) {
        return obj instanceof View v ? v : null;
    }

    private static FrameLayout asFrameLayout(Object obj) {
        return obj instanceof FrameLayout fl ? fl : null;
    }

    private static void resetViewTransform(View v) {
        v.setAlpha(1f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setTranslationX(0f);
        v.setTranslationY(0f);
    }
}
