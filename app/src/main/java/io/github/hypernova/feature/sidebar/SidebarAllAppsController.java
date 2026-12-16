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
import android.os.Build;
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
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.Space;
import android.widget.TextView;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.feature.sidebar.SidebarAllAppsCatalog.Snapshot;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppItem;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.LayoutSections;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.Mode;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ShortcutItem;
import io.github.hypernova.feature.sidebar.SidebarExpandButtonView.VectorGlyphView;
import io.github.hypernova.feature.sidebar.SidebarExpandButtonView.VectorGlyphView.Kind;
import io.github.hypernova.hook.HookLog;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages the pinned bottom toggle button on TurboLayout, cyclic mode transitions between
 * Toolbox / All-Apps / Pure-Sidebar, day/night & toolbox visual parity, smooth animations,
 * and reliable landscape dock icon binding.
 */
public final class SidebarAllAppsController {
    private enum SurfaceKind {
        NORMAL_DAY,
        NORMAL_NIGHT,
        TOOLBOX_VIDEO,
        TOOLBOX_GAME
    }

    private static final class Palette {
        final SurfaceKind kind;
        final boolean lightSurface;
        final int primaryText;
        final int secondaryText;
        final int dividerColor;
        final int capsuleFill;
        final int capsuleStroke;
        final int hintText;
        final int glyphTint;
        final float textShadowRadius;
        final int textShadowColor;

        Palette(SurfaceKind kind) {
            this.kind = kind;
            this.lightSurface = kind == SurfaceKind.NORMAL_DAY;
            if (this.lightSurface) {
                this.primaryText = 0xE6181A1F;
                this.secondaryText = 0x8C181A1F;
                this.dividerColor = 0x1A000000;
                this.capsuleFill = 0x12000000;
                this.capsuleStroke = 0x16000000;
                this.hintText = 0x76181A1F;
                this.glyphTint = 0xCF181A1F;
                this.textShadowRadius = 0f;
                this.textShadowColor = 0;
            } else {
                this.primaryText = 0xF2FFFFFF;
                this.secondaryText = 0x99FFFFFF;
                this.dividerColor = 0x26FFFFFF;
                this.capsuleFill = kind == SurfaceKind.TOOLBOX_VIDEO ? 0x1AFFFFFF : 0x20FFFFFF;
                this.capsuleStroke = 0x1EFFFFFF;
                this.hintText = 0x8CFFFFFF;
                this.glyphTint = 0xF0FFFFFF;
                this.textShadowRadius = 1.4f;
                this.textShadowColor = 0x40000000;
            }
        }
    }

    private static final String COLUMN_TAG = "hypernova_sidebar_column";
    private static final String ATTACH_LISTENER_TAG = "hypernova_dock_attach_guard";
    private static final PathInterpolator OPEN_INTERPOLATOR = new PathInterpolator(0.22f, 1.00f, 0.36f, 1.00f);
    private static final PathInterpolator CLOSE_INTERPOLATOR = new PathInterpolator(0.32f, 0.00f, 0.68f, 1.00f);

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
    private View bottomDivider;
    private LinearLayout sidebarColumn;
    private SidebarExpandButtonView expandButton;

    private Object dockHolder;
    private Object dockManager;
    private FrameLayout windowRoot;
    private boolean isLeftSide;
    private Mode currentMode = Mode.PURE_SIDEBAR;
    private boolean blurSupported;
    private boolean shadowSupported;
    private SurfaceKind currentSurfaceKind = SurfaceKind.NORMAL_NIGHT;
    private Palette currentPalette = new Palette(SurfaceKind.NORMAL_NIGHT);

    private LinearLayout allAppsPanel;
    private LinearLayout searchCapsule;
    private VectorGlyphView searchGlyph;
    private VectorGlyphView clearSearchBtn;
    private FrameLayout editBtnWrap;
    private VectorGlyphView editGlyph;
    private EditText searchInput;
    private ListView bodyList;
    private final AppRows appRows = new AppRows();
    private LinearLayout sectionsContainer;

    private Snapshot renderedSnapshot;
    private String renderedQuery = "\u0000";
    private SurfaceKind renderedSurfaceKind;
    private int windowGeneration;
    private boolean windowOpen;
    private boolean panelPrepared;
    private boolean opening;
    private static final int IME_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
    private int originalImeFlags;
    private int originalSoftInputMode;
    private boolean imeActive;

    public SidebarAllAppsController(
            Context context, ClassLoader hostLoader, SidebarAllAppsCatalog catalog) {
        this.context = context;
        this.hostLoader = hostLoader;
        this.catalog = catalog;
        this.blurSupported = queryHostBlurSupported();
        this.shadowSupported = queryHostShadowSupported();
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
        updateSurfacePalette(turbo);

        if (dock.getParent() instanceof LinearLayout parent && COLUMN_TAG.equals(parent.getTag())) {
            this.sidebarColumn = parent;
            applyColumnSurface(turbo, dock, parent);
            syncButtonAppearance();
            ensureDockPopulated(dock, true);
            return;
        }

        int dockIndex = turbo.indexOfChild(dock);
        if (dockIndex < 0) return;

        float density = context.getResources().getDisplayMetrics().density;
        ViewGroup.LayoutParams origLp = dock.getLayoutParams();
        int dockWidth = origLp != null && origLp.width > 0 ? origLp.width : readHostDimenPx("dock_panel_width", 66f);
        int baseHeight = origLp != null && origLp.height > 0 ? origLp.height : Math.round(362f * density);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int screenH = context.getResources().getDisplayMetrics().heightPixels;
        boolean landscape = screenW > screenH;

        int targetColH;
        if (landscape) {
            // In landscape, match U.b() directly so sidebarColumn aligns identically with VideoToolBox.
            targetColH = baseHeight;
        } else {
            int extraBtnH = Math.round(50f * density);
            int maxColH = Math.max(baseHeight, Math.round(screenH * 0.86f));
            targetColH = Math.min(maxColH, baseHeight + extraBtnH);
        }

        LinearLayout column = new LinearLayout(context);
        column.setTag(COLUMN_TAG);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            column.setForceDarkAllowed(false);
        }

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
            Math.round(3f * density));
        column.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        View divider = new View(context);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(Math.round(28f * density), Math.max(1, Math.round(0.6f * density)));
        divLp.topMargin = Math.round(2f * density);
        divLp.bottomMargin = Math.round(2f * density);
        column.addView(divider, divLp);
        this.bottomDivider = divider;

        SidebarExpandButtonView btn = new SidebarExpandButtonView(context);
        btn.setOnClickListener(v -> toggleNextMode());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.round(45f * density));
        column.addView(btn, btnLp);
        this.expandButton = btn;

        turbo.addView(column, dockIndex, colLp);
        this.sidebarColumn = column;
        applyColumnSurface(turbo, dock, column);
        syncButtonAppearance();

        // Removing dock canceled pending Handler messages in newbox.e.onDetachedFromWindow(); re-trigger now.
        attachDockPopulateGuard(dock);
        ensureDockPopulated(dock, true);
    }

    public void onWindowCreated(Object jVar) {
        if (jVar == null) return;
        hideKeyboardAndClearFocus();
        int generation = ++windowGeneration;
        windowOpen = true;
        panelPrepared = false;
        opening = false;
        this.dockHolder = jVar;
        this.windowRoot = asFrameLayout(callSafe(jVar, "z"));
        this.dockManager = callSafe(jVar, "o");
        this.blurSupported = queryHostBlurSupported();
        this.shadowSupported = queryHostShadowSupported();
        Object leftRes = callSafe(jVar, "H");
        if (leftRes instanceof Boolean b) this.isLeftSide = b;

        if (turboLayout != null) {
            this.boxView = asView(callSafe(turboLayout, "getBoxView"));
            this.spaceView = findSpaceChild(turboLayout);
            updateSurfacePalette(turboLayout);
            if (sidebarColumn != null && dockView != null) {
                applyColumnSurface(turboLayout, dockView, sidebarColumn);
            }
        }
        syncButtonAppearance();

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
            resetViewTransform(allAppsPanel);
            if (allAppsPanel.getParent() != windowRoot && allAppsPanel.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(allAppsPanel);
            }
        }
        if (searchInput != null && !TextUtils.isEmpty(searchInput.getText())) {
            searchInput.setText("");
        }
        if (dockView != null) {
            ensureDockPopulated(dockView, false);
        }

        if (windowRoot == null) return;
        windowRoot.post(() -> {
            if (generation != windowGeneration || panelPrepared) return;
            try {
                preparePanel();
            } catch (Throwable t) {
                HookLog.error("sidebarExpandPrepare", t);
            }
        });
        catalog.loadAsync(snapshot -> {
            if (generation != windowGeneration) return;
            if (!panelPrepared) preparePanel();
            else if (!opening || renderedSnapshot == null) renderLatest();
            if (snapshot == null) {
                sectionsContainer.removeAllViews();
                sectionsContainer.addView(buildSectionHeaderLabel("应用加载失败，请重新打开侧边栏", false));
            }
        });
    }

    private void preparePanel() {
        if (panelPrepared || !windowOpen || windowRoot == null) return;
        ensureAllAppsPanelAttached();
        applyPanelSurfaceStyle(allAppsPanel);
        positionAllAppsPanel();
        panelPrepared = true;
        renderLatest();
    }

    private void renderLatest() {
        Snapshot snapshot = catalog.latestSnapshot();
        if (snapshot != null) {
            renderSections(snapshot, currentQuery());
        } else if (sectionsContainer.getChildCount() == 0) {
            sectionsContainer.addView(buildSectionHeaderLabel("正在加载…", false));
        }
    }

    public void syncCornerRadius(float radius) {
        if (sidebarColumn != null && radius > 0f) {
            applyRoundedOutline(sidebarColumn, radius);
        }
        if (dockView != null) {
            if (dockView.getClipToOutline()) dockView.setClipToOutline(false);
            if (dockView.getOutlineProvider() != null) dockView.setOutlineProvider(null);
        }
    }

    public void onWindowDismissing(boolean animated) {
        ++windowGeneration;
        windowOpen = false;
        opening = false;
        hideKeyboardAndClearFocus();
        if (searchInput != null && !TextUtils.isEmpty(searchInput.getText())) {
            searchInput.setText("");
        }
        if (allAppsPanel != null) {
            allAppsPanel.animate().cancel();
            if (animated && allAppsPanel.getVisibility() == View.VISIBLE) {
                float dir = isLeftSide ? -1f : 1f;
                float density = context.getResources().getDisplayMetrics().density;
                allAppsPanel.animate()
                    .alpha(0f)
                    .scaleX(0.80f)
                    .scaleY(0.84f)
                    .translationX(dir * 22f * density)
                    .translationY(8f * density)
                    .setDuration(150L)
                    .setInterpolator(CLOSE_INTERPOLATOR)
                    .withEndAction(() -> {
                        if (allAppsPanel != null) {
                            allAppsPanel.setVisibility(View.GONE);
                            resetViewTransform(allAppsPanel);
                        }
                    })
                    .start();
            } else {
                allAppsPanel.setVisibility(View.GONE);
                resetViewTransform(allAppsPanel);
            }
        }
    }

    private void attachDockPopulateGuard(View dock) {
        if (ATTACH_LISTENER_TAG.equals(dock.getTag())) return;
        dock.setTag(ATTACH_LISTENER_TAG);
        dock.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.post(() -> ensureDockPopulated(v, false));
                v.postDelayed(() -> ensureDockPopulated(v, false), 100L);
            }

            @Override
            public void onViewDetachedFromWindow(View v) { }
        });
    }

    private void ensureDockPopulated(View dock, boolean forceReloadNow) {
        if (dock == null) return;
        try {
            Object rawItems = XposedHelpers.getObjectField(dock, "x");
            boolean itemsEmpty = !(rawItems instanceof List<?> list) || list.isEmpty();
            if (forceReloadNow || itemsEmpty) {
                XposedHelpers.callMethod(dock, "p0");
            } else if (dock instanceof ViewGroup vg && vg.getChildCount() == 0) {
                Object adapter = XposedHelpers.getObjectField(dock, "w");
                if (adapter != null) {
                    XposedHelpers.callMethod(adapter, "notifyDataSetChanged");
                    dock.requestLayout();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void toggleNextMode() {
        if (!windowOpen || dockManager == null || windowRoot == null) return;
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
                .scaleX(0.88f)
                .scaleY(0.90f)
                .translationX(dir * 16f * density)
                .setDuration(180L)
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

        preparePanel();
        if (!panelPrepared) return;
        int[] targetSize = positionAllAppsPanel();
        startPanelEnterAnimation(targetSize[0], targetSize[1], dir, density);
    }

    private void startPanelEnterAnimation(int targetW, int targetH, float dir, float density) {
        allAppsPanel.animate().cancel();
        allAppsPanel.setVisibility(View.VISIBLE);
        allAppsPanel.setAlpha(0.28f);
        allAppsPanel.setScaleX(0.78f);
        allAppsPanel.setScaleY(0.82f);
        allAppsPanel.setTranslationX(dir * 26f * density);
        allAppsPanel.setTranslationY(10f * density);
        allAppsPanel.setPivotX(isLeftSide ? 0f : targetW);
        allAppsPanel.setPivotY(targetH * 0.85f);

        opening = true;
        int generation = windowGeneration;
        allAppsPanel.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(OPEN_INTERPOLATOR)
            .withEndAction(() -> {
                if (generation != windowGeneration || currentMode != Mode.ALL_APPS) return;
                opening = false;
                renderLatest();
            })
            .start();
    }

    private void transitionToPureSidebar() {
        hideKeyboardAndClearFocus();
        if (boxView != null && boxView.getVisibility() == View.VISIBLE) {
            boxView.setVisibility(View.INVISIBLE);
            resetViewTransform(boxView);
        }
        if (spaceView != null) spaceView.setVisibility(View.INVISIBLE);
        animateAllAppsOut();
    }

    private void transitionToToolbox() {
        hideKeyboardAndClearFocus();
        animateAllAppsOut();

        if (boxView == null) return;
        if (spaceView != null) spaceView.setVisibility(View.VISIBLE);
        float density = context.getResources().getDisplayMetrics().density;
        float dir = isLeftSide ? -1f : 1f;
        boxView.animate().cancel();
        boxView.setVisibility(View.VISIBLE);
        boxView.setAlpha(0f);
        boxView.setScaleX(0.86f);
        boxView.setScaleY(0.88f);
        boxView.setTranslationX(dir * 20f * density);
        boxView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .setDuration(250L)
            .setInterpolator(OPEN_INTERPOLATOR)
            .start();
    }

    private void animateAllAppsOut() {
        opening = false;
        if (allAppsPanel == null || allAppsPanel.getVisibility() != View.VISIBLE) return;
        float density = context.getResources().getDisplayMetrics().density;
        float dir = isLeftSide ? -1f : 1f;
        int w = allAppsPanel.getWidth();
        int h = allAppsPanel.getHeight();
        if (w > 0 && h > 0) {
            allAppsPanel.setPivotX(isLeftSide ? 0f : w);
            allAppsPanel.setPivotY(h * 0.85f);
        }
        allAppsPanel.animate().cancel();
        allAppsPanel.animate()
            .alpha(0f)
            .scaleX(0.78f)
            .scaleY(0.82f)
            .translationX(dir * 24f * density)
            .translationY(8f * density)
            .setDuration(200L)
            .setInterpolator(CLOSE_INTERPOLATOR)
            .withEndAction(() -> {
                if (currentMode != Mode.ALL_APPS && allAppsPanel != null) {
                    allAppsPanel.setVisibility(View.INVISIBLE);
                    resetViewTransform(allAppsPanel);
                    renderLatest();
                }
            })
            .start();
    }

    private void ensureAllAppsPanelAttached() {
        if (windowRoot == null) return;
        if (allAppsPanel == null) {
            allAppsPanel = buildAllAppsPanel();
        }
        allAppsPanel.setVisibility(View.INVISIBLE);
        if (allAppsPanel.getParent() != windowRoot) {
            if (allAppsPanel.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(allAppsPanel);
            }
            windowRoot.addView(allAppsPanel, new FrameLayout.LayoutParams(0, 0));
        }
    }

    private int[] positionAllAppsPanel() {
        float density = context.getResources().getDisplayMetrics().density;
        if (windowRoot == null || allAppsPanel == null || sidebarColumn == null) {
            return new int[] { readHostDimenPx("vtb_pannel_width", 226f), Math.round(362f * density) };
        }
        int rootW = windowRoot.getWidth() > 0
            ? windowRoot.getWidth() : context.getResources().getDisplayMetrics().widthPixels;
        int rootH = windowRoot.getHeight() > 0
            ? windowRoot.getHeight() : context.getResources().getDisplayMetrics().heightPixels;
        boolean landscape = rootW > rootH;

        int[] rootLoc = new int[2];
        int[] colLoc = new int[2];
        windowRoot.getLocationInWindow(rootLoc);
        sidebarColumn.getLocationInWindow(colLoc);

        int colW = sidebarColumn.getWidth() > 0 ? sidebarColumn.getWidth() : readHostDimenPx("dock_panel_width", 66f);
        int colH = sidebarColumn.getHeight() > 0 ? sidebarColumn.getHeight() : Math.round(380f * density);
        int colLeft = colLoc[0] - rootLoc[0];
        int colTop = colLoc[1] - rootLoc[1];
        if (colLeft <= 0 && !isLeftSide) {
            colLeft = rootW - colW - Math.round(12f * density);
            colTop = Math.max(Math.round(16f * density), (rootH - colH) / 2);
        }
        int colRight = colLeft + colW;

        // Match VideoToolBox exact panel width (vtb_pannel_width = 226dp) & synced height.
        int edgeMargin = Math.round((landscape ? 12f : 12f) * density);
        int gap = readHostDimenPx("game_toolbox_interval", 12f);
        int availableW = isLeftSide ? (rootW - colRight - gap - edgeMargin) : (colLeft - gap - edgeMargin);
        int vtbWidth = readHostDimenPx("vtb_pannel_width", 226f);
        int toolboxW = readToolboxWidth();
        int preferredW = currentSurfaceKind == SurfaceKind.TOOLBOX_GAME && toolboxW > 0 ? toolboxW : vtbWidth;
        int panelW = Math.min(preferredW, Math.max(Math.round(180f * density), availableW));

        int safeTop = Math.round((landscape ? 6f : 32f) * density);
        int safeBot = Math.round((landscape ? 6f : 24f) * density);
        int maxH = Math.max(Math.round(220f * density), rootH - safeTop - safeBot);
        int toolboxH = readToolboxHeight();
        int preferredH = toolboxH > 0 ? Math.max(colH, toolboxH) : colH;
        int panelH = Math.min(maxH, preferredH);

        int panelLeft = isLeftSide
            ? Math.min(rootW - edgeMargin - panelW, colRight + gap)
            : Math.max(edgeMargin, colLeft - gap - panelW);
        int desiredTop = colTop + (colH - panelH) / 2;
        int panelTop = Math.max(safeTop, Math.min(rootH - safeBot - panelH, desiredTop));

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) allAppsPanel.getLayoutParams();
        if (lp != null && lp.width == panelW && lp.height == panelH
                && lp.leftMargin == panelLeft && lp.topMargin == panelTop) {
            return new int[] { panelW, panelH };
        }
        if (lp == null) lp = new FrameLayout.LayoutParams(panelW, panelH);
        lp.width = panelW;
        lp.height = panelH;
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = panelLeft;
        lp.topMargin = panelTop;
        allAppsPanel.setLayoutParams(lp);
        return new int[] { panelW, panelH };
    }

    private int readToolboxWidth() {
        if (boxView == null) return 0;
        if (boxView instanceof ViewGroup bg && bg.getChildCount() > 0 && bg.getChildAt(0).getWidth() > 0) {
            return bg.getChildAt(0).getWidth();
        }
        return boxView.getWidth();
    }

    private int readToolboxHeight() {
        if (boxView == null) return 0;
        if (boxView instanceof ViewGroup bg && bg.getChildCount() > 0 && bg.getChildAt(0).getHeight() > 0) {
            return bg.getChildAt(0).getHeight();
        }
        return boxView.getHeight();
    }

    private LinearLayout buildAllAppsPanel() {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setFocusable(false);
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }

            @Override public void onViewDetachedFromWindow(View view) {
                // The host can remove the whole dock without calling either panel close method.
                if (windowOpen && view.getParent() == windowRoot) onWindowDismissing(false);
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            panel.setForceDarkAllowed(false);
        }
        panel.setPadding(
            Math.round(10f * density),
            Math.round(10f * density),
            Math.round(10f * density),
            Math.round(8f * density));

        // Top row: compact Search capsule + Edit button scaled cleanly for 226dp width.
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.round(32f * density));
        topLp.bottomMargin = Math.round(8f * density);

        LinearLayout searchCap = new LinearLayout(context);
        searchCap.setOrientation(LinearLayout.HORIZONTAL);
        searchCap.setGravity(Gravity.CENTER_VERTICAL);
        searchCap.setPadding(
            Math.round(9f * density), 0, Math.round(7f * density), 0);
        this.searchCapsule = searchCap;

        VectorGlyphView searchIcon = new VectorGlyphView(context, Kind.SEARCH, currentPalette.glyphTint);
        LinearLayout.LayoutParams searchIconLp = new LinearLayout.LayoutParams(
            Math.round(13.5f * density), Math.round(13.5f * density));
        searchIconLp.rightMargin = Math.round(6f * density);
        searchCap.addView(searchIcon, searchIconLp);
        this.searchGlyph = searchIcon;

        EditText edit = new EditText(context);
        edit.setBackground(null);
        edit.setHint("搜索应用");
        edit.setTextSize(12.5f);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        edit.setPadding(0, 0, 0, 0);
        edit.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) restoreWindowIme();
            else if (v.isInTouchMode() && !imeActive) enableWindowImeFocus(v);
        });
        edit.setOnClickListener(this::enableWindowImeFocus);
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
                if (windowOpen && panelPrepared && renderedSnapshot != null) {
                    renderSections(renderedSnapshot, q);
                }
            }
        });
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
        searchCap.addView(edit, editLp);
        this.searchInput = edit;

        VectorGlyphView clearBtn = new VectorGlyphView(context, Kind.CLEAR, currentPalette.glyphTint);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setPadding(
            Math.round(3f * density), Math.round(3f * density), Math.round(3f * density), Math.round(3f * density));
        clearBtn.setOnClickListener(v -> {
            edit.setText("");
            hideKeyboardAndClearFocus();
        });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
            Math.round(16f * density), Math.round(16f * density));
        searchCap.addView(clearBtn, clearLp);
        this.clearSearchBtn = clearBtn;

        LinearLayout.LayoutParams capsuleLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
        topBar.addView(searchCap, capsuleLp);

        FrameLayout editWrap = new FrameLayout(context);
        editWrap.setContentDescription("编辑常用小窗应用");
        VectorGlyphView editIcon = new VectorGlyphView(context, Kind.EDIT, currentPalette.glyphTint);
        FrameLayout.LayoutParams glyphLp = new FrameLayout.LayoutParams(
            Math.round(14f * density), Math.round(14f * density), Gravity.CENTER);
        editWrap.addView(editIcon, glyphLp);
        editWrap.setOnTouchListener(scaleTouchListener());
        editWrap.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (catalog.openEditActivity(context)) {
                dismissHostSidebar();
            }
        });
        LinearLayout.LayoutParams editBtnLp = new LinearLayout.LayoutParams(
            Math.round(32f * density), Math.round(32f * density));
        editBtnLp.leftMargin = Math.round(6f * density);
        topBar.addView(editWrap, editBtnLp);
        this.editBtnWrap = editWrap;
        this.editGlyph = editIcon;

        panel.addView(topBar, topLp);

        ListView scroll = new ListView(context);
        scroll.setDivider(null);
        scroll.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroll.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL && imeActive) hideKeyboardAndClearFocus();
            }

            @Override public void onScroll(AbsListView view, int first, int visible, int total) { }
        });
        LinearLayout sections = new LinearLayout(context);
        sections.setOrientation(LinearLayout.VERTICAL);
        scroll.addHeaderView(sections, null, false);
        scroll.setAdapter(appRows);
        this.bodyList = scroll;
        this.sectionsContainer = sections;

        panel.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        return panel;
    }

    private void renderSections(Snapshot snapshot, String query) {
        if (snapshot == null || sectionsContainer == null) return;
        String safeQuery = query != null ? query : "";
        if (snapshot == renderedSnapshot
                && safeQuery.equals(renderedQuery)
                && renderedSurfaceKind == currentSurfaceKind) {
            return;
        }
        boolean resetScroll = !safeQuery.equals(renderedQuery);
        renderedSnapshot = snapshot;
        renderedQuery = safeQuery;
        renderedSurfaceKind = currentSurfaceKind;

        LayoutSections sections = snapshot.sections.filter(safeQuery);
        appRows.apps = sections.allApps;
        appRows.notifyDataSetChanged();
        if (resetScroll) bodyList.setSelection(0);
        sectionsContainer.removeAllViews();

        float density = context.getResources().getDisplayMetrics().density;
        if (sections.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText(sections.searching ? "未找到匹配的应用或快捷功能" : "暂无更多小窗应用");
            empty.setTextColor(currentPalette.secondaryText);
            empty.setTextSize(12f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Math.round(28f * density), 0, Math.round(28f * density));
            applyLabelShadow(empty, density);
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
            TextView allHeader = buildSectionHeaderLabel(sections.searching ? "匹配应用" : "全部小窗应用", false);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
            hLp.bottomMargin = Math.round(5f * density);
            sectionsContainer.addView(allHeader, hLp);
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
        if (initiallyCollapsed) body.setVisibility(View.GONE);

        TextView[] chevronHolder = new TextView[1];
        View header = buildCollapsibleHeader(title, initiallyCollapsed, chevronHolder, () -> {
            if (!allowCollapse) return;
            boolean nextCollapsed = body.getVisibility() == View.VISIBLE;
            listener.onToggled(nextCollapsed);
            animateSectionCollapse(body, chevronHolder[0], nextCollapsed);
        });
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
        hLp.bottomMargin = Math.round(5f * density);
        sectionsContainer.addView(header, hLp);
        sectionsContainer.addView(body);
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
        if (initiallyCollapsed) body.setVisibility(View.GONE);

        TextView[] chevronHolder = new TextView[1];
        View header = allowCollapse
            ? buildCollapsibleHeader(title, initiallyCollapsed, chevronHolder, () -> {
                boolean nextCollapsed = body.getVisibility() == View.VISIBLE;
                listener.onToggled(nextCollapsed);
                animateSectionCollapse(body, chevronHolder[0], nextCollapsed);
            })
            : buildSectionHeaderLabel(title, false);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sectionsContainer.getChildCount() > 0) hLp.topMargin = Math.round(4f * density);
        hLp.bottomMargin = Math.round(5f * density);
        sectionsContainer.addView(header, hLp);
        sectionsContainer.addView(body);
    }

    private View buildCollapsibleHeader(
            String title, boolean collapsed, TextView[] chevronOut, Runnable onToggle) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(
            Math.round(3f * density),
            Math.round(2f * density),
            Math.round(3f * density),
            Math.round(2f * density));
        row.setOnClickListener(v -> onToggle.run());

        TextView titleView = buildSectionHeaderLabel(title, true);
        row.addView(titleView, new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView chevron = new TextView(context);
        chevron.setText("⌄");
        chevron.setTextColor(currentPalette.secondaryText);
        chevron.setTextSize(13f);
        chevron.setGravity(Gravity.CENTER);
        chevron.setRotation(collapsed ? -90f : 0f);
        applyLabelShadow(chevron, density);
        row.addView(chevron, new LinearLayout.LayoutParams(
            Math.round(18f * density), Math.round(18f * density)));
        chevronOut[0] = chevron;
        return row;
    }

    private TextView buildSectionHeaderLabel(String title, boolean insideRow) {
        float density = context.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(context);
        tv.setText(title);
        tv.setTextColor(currentPalette.secondaryText);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        applyLabelShadow(tv, density);
        if (!insideRow) {
            tv.setPadding(Math.round(3f * density), 0, Math.round(3f * density), 0);
        }
        return tv;
    }

    private final class AppRows extends BaseAdapter {
        List<AppItem> apps = java.util.Collections.emptyList();

        @Override public int getCount() { return (apps.size() + 2) / 3; }
        @Override public AppItem getItem(int position) { return apps.get(position * 3); }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return false; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            return bindAppRow(apps, position * 3, (LinearLayout) recycled);
        }
    }

    private LinearLayout buildAppGrid(List<AppItem> apps) {
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < apps.size(); i += 3) grid.addView(bindAppRow(apps, i, null));
        return grid;
    }

    private LinearLayout bindAppRow(List<AppItem> apps, int start, LinearLayout row) {
        float density = context.getResources().getDisplayMetrics().density;
        if (row == null) {
            row = new LinearLayout(context);
            row.setPadding(0, 0, 0, Math.round(7f * density));
            for (int col = 0; col < 3; col++) {
                LinearLayout cell = createGridCellContainer();
                cell.addView(createGridIconView(density), createGridIconLp());
                cell.addView(createGridLabelView("", density), createGridLabelLp(density));
                cell.setOnClickListener(v -> {
                    if (!(v.getTag() instanceof AppItem item)) return;
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    hideKeyboardAndClearFocus();
                    catalog.launchApp(v, item);
                    dismissHostSidebar();
                });
                row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
        for (int col = 0; col < 3; col++) {
            LinearLayout cell = (LinearLayout) row.getChildAt(col);
            ImageView icon = (ImageView) cell.getChildAt(0);
            AppItem item = start + col < apps.size() ? apps.get(start + col) : null;
            cell.setTag(item);
            cell.setVisibility(item == null ? View.INVISIBLE : View.VISIBLE);
            if (item == null) {
                icon.setTag(null);
                icon.setImageDrawable(null);
                continue;
            }
            TextView label = (TextView) cell.getChildAt(1);
            label.setText(item.label);
            label.setTextColor(currentPalette.primaryText);
            applyLabelShadow(label, density);
            catalog.loadAppIconAsync(item, icon);
        }
        return row;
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
            rowLp.bottomMargin = Math.round(7f * density);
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

    private View buildShortcutCell(ShortcutItem item) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout cell = createGridCellContainer();
        ImageView iconView = createGridIconView(density);
        catalog.bindShortcutIcon(item, iconView);
        TextView labelView = createGridLabelView(item.title, density);
        cell.addView(iconView, createGridIconLp());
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
            Math.round(2f * density),
            Math.round(2f * density),
            Math.round(2f * density),
            Math.round(2f * density));
        cell.setOnTouchListener(scaleTouchListener());
        return cell;
    }

    private ImageView createGridIconView(float density) {
        ImageView iv = new ImageView(context);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        applyRoundedOutline(iv, 10f * density);
        return iv;
    }

    private LinearLayout.LayoutParams createGridIconLp() {
        // Match native sidebar dock icon edge (dock_item_edge = 40dp).
        int iconSz = readHostDimenPx("dock_item_edge", 40f);
        return new LinearLayout.LayoutParams(iconSz, iconSz);
    }

    private TextView createGridLabelView(String text, float density) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(currentPalette.primaryText);
        tv.setTextSize(10.5f);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        applyLabelShadow(tv, density);
        return tv;
    }

    private LinearLayout.LayoutParams createGridLabelLp(float density) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4f * density);
        return lp;
    }

    private void applyLabelShadow(TextView tv, float density) {
        if (currentPalette.textShadowRadius > 0f) {
            tv.setShadowLayer(
                currentPalette.textShadowRadius * density, 0f, 0.7f * density, currentPalette.textShadowColor);
        } else {
            tv.setShadowLayer(0f, 0f, 0f, 0);
        }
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
            ? sectionsContainer.getWidth() : Math.round(206f * context.getResources().getDisplayMetrics().density);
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

    private void updateSurfacePalette(ViewGroup turbo) {
        SurfaceKind kind = SurfaceKind.NORMAL_DAY;
        boolean darkUi = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        if (turbo != null) {
            try {
                Object typeObj = XposedHelpers.getObjectField(turbo, "j");
                if (typeObj != null) {
                    boolean isNormal = (boolean) XposedHelpers.callMethod(typeObj, "e");
                    boolean isGame = (boolean) XposedHelpers.callMethod(typeObj, "f");
                    if (isNormal) {
                        kind = darkUi ? SurfaceKind.NORMAL_NIGHT : SurfaceKind.NORMAL_DAY;
                    } else if (isGame) {
                        kind = SurfaceKind.TOOLBOX_GAME;
                    } else {
                        kind = SurfaceKind.TOOLBOX_VIDEO;
                    }
                } else {
                    kind = darkUi ? SurfaceKind.NORMAL_NIGHT : SurfaceKind.NORMAL_DAY;
                }
            } catch (Throwable ignored) {
                kind = darkUi ? SurfaceKind.NORMAL_NIGHT : SurfaceKind.NORMAL_DAY;
            }
        } else {
            kind = darkUi ? SurfaceKind.NORMAL_NIGHT : SurfaceKind.NORMAL_DAY;
        }
        this.currentSurfaceKind = kind;
        this.currentPalette = new Palette(kind);
    }

    private void applyColumnSurface(ViewGroup turbo, View dock, LinearLayout column) {
        clearNativeSurface(dock);
        float radius = readHostCornerRadius(context.getResources());
        applyContainerSurface(column, radius, true);
    }

    private void applyPanelSurfaceStyle(LinearLayout panel) {
        if (panel == null) return;
        float radius = readHostCornerRadius(context.getResources());
        applyContainerSurface(panel, radius, true);

        float density = context.getResources().getDisplayMetrics().density;
        if (searchCapsule != null) {
            GradientDrawable searchBg = new GradientDrawable();
            searchBg.setShape(GradientDrawable.RECTANGLE);
            searchBg.setCornerRadius(16f * density);
            searchBg.setColor(currentPalette.capsuleFill);
            searchBg.setStroke(Math.max(1, Math.round(0.6f * density)), currentPalette.capsuleStroke);
            searchCapsule.setBackground(searchBg);
        }
        if (searchGlyph != null) searchGlyph.setTintColor(currentPalette.glyphTint);
        if (clearSearchBtn != null) clearSearchBtn.setTintColor(currentPalette.glyphTint);
        if (editGlyph != null) editGlyph.setTintColor(currentPalette.glyphTint);
        if (searchInput != null) {
            searchInput.setTextColor(currentPalette.primaryText);
            searchInput.setHintTextColor(currentPalette.hintText);
            applyLabelShadow(searchInput, density);
        }
        if (editBtnWrap != null) {
            GradientDrawable editBg = new GradientDrawable();
            editBg.setShape(GradientDrawable.OVAL);
            editBg.setColor(currentPalette.capsuleFill);
            editBg.setStroke(Math.max(1, Math.round(0.6f * density)), currentPalette.capsuleStroke);
            editBtnWrap.setBackground(editBg);
        }
    }

    private void applyContainerSurface(ViewGroup target, float radius, boolean applyShadow) {
        switch (currentSurfaceKind) {
            case NORMAL_DAY, NORMAL_NIGHT -> {
                if (blurSupported) {
                    target.setBackgroundColor(Color.TRANSPARENT);
                    ArrayList<Point> points = new ArrayList<>(2);
                    if (currentSurfaceKind == SurfaceKind.NORMAL_NIGHT) {
                        points.add(new Point(-8947849, 107));
                        points.add(new Point(-15043840, 106));
                    } else {
                        points.add(new Point(-7237231, 107));
                        points.add(new Point(-3343872, 106));
                    }
                    applyNativeBlur(target, 100, points);
                    if (applyShadow) applyNativeShadow(target);
                } else {
                    clearNativeBlur(target);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(radius);
                    if (currentSurfaceKind == SurfaceKind.NORMAL_NIGHT) {
                        bg.setColor(0xFA3A3A3A);
                        bg.setStroke(Math.max(1, Math.round(context.getResources().getDisplayMetrics().density)), 0x0DFFFFFF);
                    } else {
                        bg.setColor(0xFAF2F2F2);
                        bg.setStroke(Math.max(1, Math.round(0.8f * context.getResources().getDisplayMetrics().density)), 0x12000000);
                    }
                    target.setBackground(bg);
                }
            }
            case TOOLBOX_VIDEO -> {
                clearNativeBlur(target);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(radius);
                // Matches R.color.bg_new_gameturbo (#FA1A1D2D) used by shape_new_turbo_dock_rect & VideoToolBox.
                bg.setColor(0xFA1A1D2D);
                bg.setStroke(Math.max(1, Math.round(0.6f * context.getResources().getDisplayMetrics().density)), 0x12FFFFFF);
                target.setBackground(bg);
            }
            case TOOLBOX_GAME -> {
                if (blurSupported) {
                    target.setBackgroundColor(0x28252525);
                    ArrayList<Point> points = new ArrayList<>(2);
                    points.add(new Point(-786094811, 3));
                    points.add(new Point(-7566196, 15));
                    applyNativeBlur(target, 50, points);
                } else {
                    clearNativeBlur(target);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(radius);
                    bg.setColor(0xE6252525);
                    bg.setStroke(Math.max(1, Math.round(0.8f * context.getResources().getDisplayMetrics().density)), 0x1EFFFFFF);
                    target.setBackground(bg);
                }
            }
        }
        applyRoundedOutline(target, radius);
    }

    private void syncButtonAppearance() {
        if (bottomDivider != null) {
            bottomDivider.setBackgroundColor(currentPalette.dividerColor);
        }
        if (expandButton != null) {
            expandButton.setLeftSide(isLeftSide);
            expandButton.setLightSurface(currentPalette.lightSurface);
        }
    }

    private void applyNativeBlur(ViewGroup target, int blurRadius, ArrayList<Point> points) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls == null) return;
            XposedHelpers.callStaticMethod(mCls, "g", target, true);
            XposedHelpers.callStaticMethod(mCls, "d", target, 1);
            XposedHelpers.callStaticMethod(mCls, "e", target, blurRadius);
            XposedHelpers.callStaticMethod(mCls, "f", target, 1);
            XposedHelpers.callStaticMethod(mCls, "c", target, points);
        } catch (Throwable t) {
            HookLog.error("sidebarExpandBlur", t);
        }
    }

    private void applyNativeShadow(View target) {
        try {
            if (shadowSupported) {
                Class<?> zCls = XposedHelpers.findClassIfExists("com.miui.common.utils.z0", hostLoader);
                if (zCls != null) {
                    float offY = readHostDimenPx("dp_10", 10f);
                    float blurR = readHostDimenPx("dp_50", 50f);
                    XposedHelpers.callStaticMethod(zCls, "b", target, 1929379840, 0.0f, offY, blurR, 1.0f);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearNativeSurface(View target) {
        if (target == null) return;
        target.setBackground(null);
        target.setClipToOutline(false);
        target.setOutlineProvider(null);
        target.setElevation(0f);
        clearNativeBlur(target);
        try {
            Class<?> zCls = XposedHelpers.findClassIfExists("com.miui.common.utils.z0", hostLoader);
            if (zCls != null) {
                XposedHelpers.callStaticMethod(zCls, "b", target, 0, 0.0f, 0.0f, 0.0f, 0.0f);
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearNativeBlur(View target) {
        try {
            Class<?> mCls = XposedHelpers.findClassIfExists("com.miui.common.utils.m", hostLoader);
            if (mCls == null) return;
            XposedHelpers.callStaticMethod(mCls, "g", target, false);
            if (target instanceof ViewGroup vg) {
                XposedHelpers.callStaticMethod(mCls, "d", vg, 0);
                XposedHelpers.callStaticMethod(mCls, "e", vg, 0);
            }
            XposedHelpers.callStaticMethod(mCls, "f", target, 0);
            XposedHelpers.callStaticMethod(mCls, "c", target, new ArrayList<Point>());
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

    private boolean queryHostShadowSupported() {
        try {
            Class<?> zCls = XposedHelpers.findClassIfExists("com.miui.common.utils.z0", hostLoader);
            if (zCls != null) {
                return (boolean) XposedHelpers.callStaticMethod(zCls, "a");
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private int readHostDimenPx(String dimenName, float fallbackDp) {
        try {
            Resources res = context.getResources();
            int id = res.getIdentifier(dimenName, "dimen", context.getPackageName());
            if (id != 0) {
                int px = res.getDimensionPixelOffset(id);
                if (px > 0) return px;
            }
        } catch (Throwable ignored) {
        }
        return Math.round(fallbackDp * context.getResources().getDisplayMetrics().density);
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

    private final Runnable showKeyboard = () -> {
        if (!imeActive || !windowOpen || currentMode != Mode.ALL_APPS
                || !searchInput.isShown() || !searchInput.requestFocus()) return;
        InputMethodManager imm = searchInput.getContext().getSystemService(InputMethodManager.class);
        if (imm != null) imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
    };

    private void enableWindowImeFocus(View focusTarget) {
        if (!windowOpen || currentMode != Mode.ALL_APPS || windowRoot == null || !focusTarget.isShown()) return;
        if (!imeActive && windowRoot.getLayoutParams() instanceof WindowManager.LayoutParams lp) {
            originalImeFlags = lp.flags & IME_FLAGS;
            originalSoftInputMode = lp.softInputMode;
            imeActive = true;
            lp.flags &= ~IME_FLAGS;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
            updateHostWindowLayout(lp);
        }
        mainHandler.removeCallbacks(showKeyboard);
        mainHandler.post(showKeyboard);
    }

    private void hideKeyboardAndClearFocus() {
        if (imeActive && searchInput != null && searchInput.getWindowToken() != null) {
            InputMethodManager imm = context.getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        if (searchInput != null && searchInput.hasFocus()) searchInput.clearFocus();
        restoreWindowIme();
    }

    private void restoreWindowIme() {
        mainHandler.removeCallbacks(showKeyboard);
        if (!imeActive) return;
        imeActive = false;
        if (windowRoot != null && windowRoot.getLayoutParams() instanceof WindowManager.LayoutParams lp) {
            lp.flags = (lp.flags & ~IME_FLAGS) | originalImeFlags;
            lp.softInputMode = originalSoftInputMode;
            updateHostWindowLayout(lp);
        }
    }

    private void updateHostWindowLayout(WindowManager.LayoutParams lp) {
        if (windowRoot == null || !windowRoot.isAttachedToWindow() || lp == null) return;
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
