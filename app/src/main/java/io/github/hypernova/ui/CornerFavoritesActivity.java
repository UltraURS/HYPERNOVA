// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import android.animation.TimeInterpolator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.hypernova.HypernovaApp;
import io.github.hypernova.R;
import io.github.hypernova.feature.sidebar.CornerFavoritesCodec;
import io.github.hypernova.feature.sidebar.CornerFavoritesCodec.Snapshot;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages favorited apps and their exact display order for the corner freeform wheel.
 * Supports real-time search filtering, earliest-first insertion, and smooth drag-to-reorder animations.
 */
public final class CornerFavoritesActivity extends Activity {
    private static final String HOME_PACKAGE = "com.miui.home";
    private static final String SELF_PACKAGE = "io.github.hypernova";
    private static final TimeInterpolator DRAG_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private static final class AppItem {
        final String packageName;
        final String label;

        AppItem(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    private HypernovaApp app;
    private SharedPreferences preferences;
    private final Runnable connectionChanged = this::onConnectionChanged;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> iconCache = new ConcurrentHashMap<>();

    private final List<AppItem> allApps = new ArrayList<>();
    private final Map<String, AppItem> appsByPackage = new HashMap<>();
    private final List<String> favoritePackages = new ArrayList<>();
    private long favoritesTs;
    private String searchQuery = "";
    private boolean loadingApps = true;

    private int ink, muted, accent, surface, dividerColor;
    private int touchSlop;
    private LinearLayout rootLayout;
    private ScrollView scrollView;
    private TextView statusHint;
    private EditText searchInput;
    private ImageView clearButton;
    private DraggableFavoritesContainer favoritesContainer;
    private LinearLayout othersContainer;
    private LinearLayout favoritesCard;
    private LinearLayout othersCard;
    private TextView favoritesHeader;
    private TextView othersHeader;
    private TextView emptyFavoritesText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        app = (HypernovaApp) getApplication();
        preferences = app.preferences();
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        ink = getColor(R.color.text_primary);
        muted = getColor(R.color.text_secondary);
        accent = getColor(R.color.accent);
        surface = getColor(R.color.card_background);
        dividerColor = getColor(R.color.divider);

        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        buildUi();
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(
            getResources().getBoolean(R.bool.light_system_bars) ? light : 0, light);

        loadFavoritesState();
        loadLauncherAppsAsync();
    }

    @Override
    protected void onStart() {
        super.onStart();
        app.addConnectionListener(connectionChanged);
        preferences = app.preferences();
        loadFavoritesState();
        renderLists();
    }

    @Override
    protected void onStop() {
        app.removeConnectionListener(connectionChanged);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void onConnectionChanged() {
        preferences = app.preferences();
        loadFavoritesState();
        renderLists();
    }

    private boolean editable() {
        return preferences != null;
    }

    private void buildUi() {
        rootLayout = column();
        rootLayout.setBackgroundColor(getColor(R.color.page_background));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(8), dp(16), dp(8));

        ImageView back = icon(R.drawable.ic_back, ink);
        back.setPadding(dp(12), dp(12), dp(12), dp(12));
        back.setContentDescription("返回");
        back.setBackground(ripple(getColor(R.color.page_background)));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView title = text("管理收藏应用", 22, ink, true);
        title.setPaddingRelative(dp(4), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        rootLayout.addView(header);

        scrollView = new ScrollView(this) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (favoritesContainer != null && favoritesContainer.isDragActive()) {
                    return false;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (favoritesContainer != null && favoritesContainer.isDragActive()) {
                    return false;
                }
                return super.onTouchEvent(ev);
            }
        };
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);

        LinearLayout content = column();
        content.setPadding(dp(16), dp(8), dp(16), dp(28));

        // Search card
        LinearLayout searchCard = card();
        LinearLayout searchField = new LinearLayout(this);
        searchField.setGravity(Gravity.CENTER_VERTICAL);
        searchField.setPaddingRelative(dp(16), 0, dp(4), 0);
        ImageView magnifier = icon(R.drawable.ic_search, muted);
        magnifier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        searchField.addView(magnifier, new LinearLayout.LayoutParams(dp(20), dp(20)));

        searchInput = new EditText(this);
        searchInput.setHint("搜索应用名或包名");
        searchInput.setTextColor(ink);
        searchInput.setHintTextColor(muted);
        searchInput.setTextSize(16);
        searchInput.setSingleLine();
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchInput.setBackground(null);
        searchInput.setMinHeight(dp(50));
        searchInput.setPaddingRelative(dp(12), 0, dp(8), 0);
        searchField.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1));

        clearButton = icon(R.drawable.ic_search_clear, muted);
        clearButton.setPadding(dp(14), dp(14), dp(14), dp(14));
        clearButton.setContentDescription("清除搜索");
        clearButton.setBackground(ripple(surface));
        clearButton.setVisibility(View.GONE);
        clearButton.setOnClickListener(v -> searchInput.setText(""));
        searchField.addView(clearButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        searchCard.addView(searchField);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, -2);
        searchLp.bottomMargin = dp(10);
        content.addView(searchCard, searchLp);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s != null ? s.toString() : "";
                clearButton.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                renderLists();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        statusHint = text("", 13, muted, false);
        statusHint.setPadding(dp(6), dp(2), dp(6), dp(12));
        content.addView(statusHint);

        favoritesHeader = sectionTitle(content, "已收藏应用");
        favoritesCard = card();
        favoritesCard.setClipChildren(false);
        favoritesCard.setClipToPadding(false);
        favoritesContainer = new DraggableFavoritesContainer(this);
        favoritesCard.addView(favoritesContainer);
        emptyFavoritesText = text("暂未收藏应用，点击下方应用右侧星标即可加入收藏", 14, muted, false);
        emptyFavoritesText.setPadding(dp(20), dp(18), dp(20), dp(18));
        favoritesCard.addView(emptyFavoritesText);
        LinearLayout.LayoutParams favCardLp = new LinearLayout.LayoutParams(-1, -2);
        favCardLp.bottomMargin = dp(14);
        content.addView(favoritesCard, favCardLp);

        othersHeader = sectionTitle(content, "未收藏应用");
        othersCard = card();
        othersContainer = column();
        othersCard.addView(othersContainer);
        content.addView(othersCard);

        scrollView.addView(content);
        rootLayout.addView(scrollView, new LinearLayout.LayoutParams(-1, 0, 1));

        rootLayout.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime));
            return insets;
        });
        setContentView(rootLayout);
        rootLayout.requestApplyInsets();
    }

    private void loadFavoritesState() {
        long remoteTs = 0L;
        List<String> remoteList = List.of();
        if (preferences != null) {
            remoteTs = preferences.getLong(CornerFavoritesCodec.FAVORITES_TS_KEY, 0L);
            remoteList = CornerFavoritesCodec.decodeJsonArray(
                preferences.getString(CornerFavoritesCodec.FAVORITES_KEY, ""));
        }

        Snapshot secureSnapshot = new Snapshot(0L, List.of());
        try {
            String rawSecure = Settings.Secure.getString(
                getContentResolver(), CornerFavoritesCodec.SECURE_FAVORITES_SETTING);
            secureSnapshot = CornerFavoritesCodec.decodeTimestampedPayload(rawSecure);
        } catch (Throwable ignored) {
        }

        Snapshot chosen = CornerFavoritesCodec.chooseLatest(
            remoteTs, remoteList, secureSnapshot.timestamp, secureSnapshot.packages);
        favoritePackages.clear();
        favoritePackages.addAll(chosen.packages);
        favoritesTs = chosen.timestamp;

        if (preferences != null && secureSnapshot.timestamp > remoteTs) {
            persistToRemotePreferences(chosen.timestamp, chosen.packages);
        }
    }

    private void saveFavoritesState() {
        if (preferences == null) {
            Toast.makeText(this, "请确认 LSPosed 已激活模块且远程配置可用", Toast.LENGTH_SHORT).show();
            return;
        }
        favoritesTs = Math.max(favoritesTs + 1L, System.currentTimeMillis());
        if (!persistToRemotePreferences(favoritesTs, favoritePackages)) {
            Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean persistToRemotePreferences(long ts, List<String> list) {
        try {
            return preferences.edit()
                .putString(CornerFavoritesCodec.FAVORITES_KEY, CornerFavoritesCodec.encodeJsonArray(list))
                .putLong(CornerFavoritesCodec.FAVORITES_TS_KEY, ts)
                .commit();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void loadLauncherAppsAsync() {
        executor.execute(() -> {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L));
            Map<String, ResolveInfo> byPackage = new LinkedHashMap<>();
            for (ResolveInfo info : resolved) {
                if (info == null || info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || HOME_PACKAGE.equals(pkg) || SELF_PACKAGE.equals(pkg)) continue;
                byPackage.putIfAbsent(pkg, info);
            }

            List<AppItem> loaded = new ArrayList<>(byPackage.size());
            Map<String, AppItem> index = new HashMap<>(byPackage.size());
            for (Map.Entry<String, ResolveInfo> entry : byPackage.entrySet()) {
                String pkg = entry.getKey();
                ResolveInfo info = entry.getValue();
                String label;
                try {
                    CharSequence cs = info.loadLabel(pm);
                    label = cs != null ? cs.toString().trim() : "";
                    if (label.isEmpty()) label = pkg;
                } catch (Throwable ignored) {
                    label = pkg;
                }
                AppItem item = new AppItem(pkg, label);
                loaded.add(item);
                index.put(pkg, item);
            }
            Collator collator = Collator.getInstance(Locale.getDefault());
            loaded.sort((a, b) -> collator.compare(a.label, b.label));

            mainHandler.post(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                appsByPackage.clear();
                appsByPackage.putAll(index);
                loadingApps = false;
                renderLists();
            });

            int iconPx = dp(40);
            int count = 0;
            for (AppItem item : loaded) {
                if (isDestroyed()) return;
                ResolveInfo info = byPackage.get(item.packageName);
                try {
                    Drawable d = info != null ? info.loadIcon(pm) : pm.getApplicationIcon(item.packageName);
                    Bitmap bmp = renderBitmap(d, iconPx);
                    if (bmp != null) iconCache.put(item.packageName, bmp);
                } catch (Throwable ignored) {
                }
                count++;
                if (count == 24) {
                    mainHandler.post(this::refreshRowIcons);
                }
            }
            mainHandler.post(this::refreshRowIcons);
        });
    }

    private void refreshRowIcons() {
        if (isDestroyed()) return;
        applyIconsInContainer(favoritesContainer);
        applyIconsInContainer(othersContainer);
    }

    private void applyIconsInContainer(LinearLayout container) {
        if (container == null) return;
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            Object tag = child.getTag();
            if (tag instanceof RowHolder holder) {
                Bitmap bmp = iconCache.get(holder.item.packageName);
                if (bmp != null && !bmp.isRecycled()) {
                    holder.iconView.setImageBitmap(bmp);
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private void renderLists() {
        if (isDestroyed()) return;
        boolean canEdit = editable();
        String trimmedQuery = searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean filtering = !trimmedQuery.isEmpty();

        if (!canEdit) {
            statusHint.setText("请先在 LSPosed 中启用模块并确保配置服务可用。");
        } else if (loadingApps) {
            statusHint.setText("正在读取已安装应用列表…");
        } else if (filtering) {
            statusHint.setText("搜索模式可点击星标收藏或取消；清空搜索后可长按拖动收藏应用调序。");
        } else {
            statusHint.setText(String.format(
                Locale.ROOT,
                "已收藏 %d 个应用（先收藏/靠上者在轮盘最前）；长按收藏条目上下拖动调序。",
                countVisibleInstalledFavorites()));
        }

        List<AppItem> favItems = new ArrayList<>();
        Set<String> favSet = new HashSet<>();
        for (String pkg : favoritePackages) {
            AppItem item = appsByPackage.get(pkg);
            if (item == null) continue;
            favSet.add(pkg);
            if (!filtering || matchesQuery(item, trimmedQuery)) {
                favItems.add(item);
            }
        }

        List<AppItem> otherItems = new ArrayList<>();
        for (AppItem item : allApps) {
            if (favSet.contains(item.packageName)) continue;
            if (!filtering || matchesQuery(item, trimmedQuery)) {
                otherItems.add(item);
            }
        }

        favoritesHeader.setText(String.format(Locale.ROOT, "已收藏应用（%d）", favItems.size()));
        othersHeader.setText(String.format(Locale.ROOT, "未收藏应用（%d）", otherItems.size()));

        favoritesContainer.populate(favItems, canEdit && !filtering, canEdit);
        emptyFavoritesText.setVisibility(favItems.isEmpty() ? View.VISIBLE : View.GONE);
        favoritesContainer.setVisibility(favItems.isEmpty() ? View.GONE : View.VISIBLE);

        othersContainer.removeAllViews();
        if (otherItems.isEmpty()) {
            TextView empty = text(loadingApps ? "正在加载应用…" : "没有匹配的未收藏应用", 14, muted, false);
            empty.setPadding(dp(20), dp(18), dp(20), dp(18));
            othersContainer.addView(empty);
        } else {
            for (int i = 0; i < otherItems.size(); i++) {
                if (i > 0) divider(othersContainer);
                othersContainer.addView(createAppRow(otherItems.get(i), false, i, false, canEdit));
            }
        }
    }

    private int countVisibleInstalledFavorites() {
        int count = 0;
        for (String pkg : favoritePackages) {
            if (appsByPackage.containsKey(pkg)) count++;
        }
        return count;
    }

    private static boolean matchesQuery(AppItem item, String lowerQuery) {
        return item.label.toLowerCase(Locale.ROOT).contains(lowerQuery)
            || item.packageName.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private void onToggleFavoriteClicked(AppItem item, StarButton star) {
        if (!editable()) return;
        star.animateBounce();
        CornerFavoritesCodec.toggleInList(favoritePackages, item.packageName);
        saveFavoritesState();
        renderLists();
    }

    private LinearLayout createAppRow(
            AppItem item, boolean favorited, int favRank, boolean draggable, boolean canEdit) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPaddingRelative(draggable ? dp(10) : dp(16), dp(10), dp(10), dp(10));
        row.setBackground(ripple(surface));
        if (draggable) {
            row.setClickable(true);
            row.setFocusable(true);
        }

        DragHandleView handleView = null;
        if (draggable) {
            handleView = new DragHandleView(this, muted);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(34), dp(44));
            hp.setMarginEnd(dp(4));
            row.addView(handleView, hp);
        }

        ImageView iconView = new ImageView(this);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap cached = iconCache.get(item.packageName);
        if (cached != null && !cached.isRecycled()) {
            iconView.setImageBitmap(cached);
        } else {
            iconView.setImageDrawable(new ColorDrawable(dividerColor));
        }
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(40), dp(40));
        ip.setMarginEnd(dp(12));
        row.addView(iconView, ip);

        LinearLayout labels = column();
        TextView title = text(item.label, 16, ink, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(title);

        TextView subtitle = text(item.packageName, 12, muted, false);
        subtitle.setSingleLine();
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setPadding(0, dp(2), 0, 0);
        labels.addView(subtitle);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMarginEnd(dp(6));
        row.addView(labels, lp);

        StarButton star = new StarButton(this, favorited, muted);
        star.setEnabled(canEdit);
        star.setAlpha(canEdit ? 1f : 0.4f);
        star.setContentDescription(favorited ? "取消收藏 " + item.label : "收藏 " + item.label);
        star.setBackground(ripple(surface));
        star.setOnClickListener(v -> onToggleFavoriteClicked(item, star));
        row.addView(star, new LinearLayout.LayoutParams(dp(46), dp(46)));

        row.setTag(new RowHolder(item, handleView, iconView, subtitle, star));
        return row;
    }

    @SuppressLint("ViewConstructor")
    private final class DraggableFavoritesContainer extends LinearLayout {
        private final List<LinearLayout> rowViews = new ArrayList<>();
        private final List<LinearLayout> logicalOrder = new ArrayList<>();
        private final Choreographer choreographer = Choreographer.getInstance();

        private boolean dragEnabled;
        private boolean dragging;
        private boolean settling;
        private LinearLayout candidateRow;
        private LinearLayout draggedRow;
        private int draggedChildIndex = -1;
        private int dragStartSlot = -1;
        private int dragCurrentSlot = -1;
        private float downRawX;
        private float downRawY;
        private float startScrollY;
        private float lastRawY;
        private float rowStridePx;
        private int activePointerId = -1;
        private long lastAutoScrollMs;

        boolean isDragActive() {
            return dragging || settling;
        }

        private final Runnable longPressStarter = this::beginDragFromLongPress;

        private final Choreographer.FrameCallback autoScrollTick = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (!dragging || draggedRow == null) return;
                long now = System.currentTimeMillis();
                float dt = lastAutoScrollMs > 0L ? Math.min(0.05f, (now - lastAutoScrollMs) / 1000f) : 0.016f;
                lastAutoScrollMs = now;

                int[] scrollLoc = new int[2];
                scrollView.getLocationOnScreen(scrollLoc);
                int topEdge = scrollLoc[1] + dp(72);
                int bottomEdge = scrollLoc[1] + scrollView.getHeight() - dp(72);

                int scrollDelta = 0;
                float speed = dp(460) * dt;
                if (lastRawY < topEdge) {
                    float factor = Math.min(1f, (topEdge - lastRawY) / dp(72));
                    scrollDelta = -Math.round(speed * factor);
                } else if (lastRawY > bottomEdge) {
                    float factor = Math.min(1f, (lastRawY - bottomEdge) / dp(72));
                    scrollDelta = Math.round(speed * factor);
                }

                if (scrollDelta != 0) {
                    int prevY = scrollView.getScrollY();
                    scrollView.scrollBy(0, scrollDelta);
                    if (scrollView.getScrollY() != prevY) {
                        updateDragPosition(lastRawY);
                    }
                }
                choreographer.postFrameCallback(this);
            }
        };

        DraggableFavoritesContainer(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            setChildrenDrawingOrderEnabled(true);
        }

        void populate(List<AppItem> items, boolean allowDrag, boolean allowEdit) {
            cancelPendingDrag();
            removeAllViews();
            rowViews.clear();
            logicalOrder.clear();
            dragEnabled = allowDrag && items.size() > 1;
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) divider(this);
                LinearLayout row = createAppRow(items.get(i), true, i, dragEnabled, allowEdit);
                rowViews.add(row);
                logicalOrder.add(row);
                addView(row);
            }
        }

        @Override
        protected int getChildDrawingOrder(int childCount, int iteration) {
            if (!dragging && !settling) return iteration;
            if (draggedChildIndex < 0 || draggedChildIndex >= childCount) return iteration;
            if (iteration == childCount - 1) return draggedChildIndex;
            return iteration >= draggedChildIndex ? iteration + 1 : iteration;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (dragging) {
                switch (action) {
                    case MotionEvent.ACTION_MOVE -> {
                        int idx = ev.findPointerIndex(activePointerId);
                        float rawY = idx >= 0 ? ev.getRawY() : ev.getRawY();
                        lastRawY = rawY;
                        updateDragPosition(rawY);
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                        finishDrag();
                        return true;
                    }
                    default -> {
                        return true;
                    }
                }
            }
            if (settling) {
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE && candidateRow != null) {
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (Math.hypot(dx, dy) > touchSlop) {
                    removeCallbacks(longPressStarter);
                    candidateRow = null;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                removeCallbacks(longPressStarter);
                candidateRow = null;
            }
            return super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (!dragEnabled || settling) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                candidateRow = findRowAtLocalY(ev.getY());
                if (candidateRow != null && !isOverStarButton(candidateRow, ev.getRawX(), ev.getRawY())) {
                    activePointerId = ev.getPointerId(0);
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                    lastRawY = downRawY;
                    boolean onHandle = isOverDragHandle(candidateRow, ev.getRawX(), ev.getRawY());
                    removeCallbacks(longPressStarter);
                    postDelayed(longPressStarter, onHandle ? 100L : 280L);
                } else {
                    candidateRow = null;
                }
                return false;
            }
            if (dragging) return true;
            if (action == MotionEvent.ACTION_MOVE && candidateRow != null) {
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (Math.hypot(dx, dy) > touchSlop) {
                    removeCallbacks(longPressStarter);
                    candidateRow = null;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                removeCallbacks(longPressStarter);
                candidateRow = null;
            }
            return false;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!dragging) return super.onTouchEvent(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE -> {
                    int idx = ev.findPointerIndex(activePointerId);
                    float rawY = idx >= 0 ? ev.getRawY() : ev.getRawY();
                    lastRawY = rawY;
                    updateDragPosition(rawY);
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                    finishDrag();
                    return true;
                }
                default -> {
                    return true;
                }
            }
        }

        private void beginDragFromLongPress() {
            if (!dragEnabled || candidateRow == null || dragging || settling) return;
            int slot = rowViews.indexOf(candidateRow);
            if (slot < 0) return;

            dragging = true;
            draggedRow = candidateRow;
            draggedChildIndex = indexOfChild(draggedRow);
            dragStartSlot = slot;
            dragCurrentSlot = slot;
            startScrollY = scrollView.getScrollY();
            lastRawY = downRawY;
            rowStridePx = rowViews.size() >= 2
                ? Math.max(dp(48), rowViews.get(1).getTop() - rowViews.get(0).getTop())
                : Math.max(dp(48), draggedRow.getHeight());

            getParent().requestDisallowInterceptTouchEvent(true);
            scrollView.requestDisallowInterceptTouchEvent(true);
            draggedRow.setPressed(false);
            draggedRow.cancelLongPress();
            draggedRow.jumpDrawablesToCurrentState();
            draggedRow.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

            GradientDrawable elevated = new GradientDrawable();
            elevated.setColor(getColor(R.color.accent_background));
            elevated.setCornerRadius(dp(14));
            elevated.setStroke(dp(1), accent);
            draggedRow.setBackground(elevated);
            draggedRow.animate()
                .scaleX(1.03f)
                .scaleY(1.03f)
                .translationZ(dp(8))
                .alpha(0.96f)
                .setDuration(140L)
                .setInterpolator(DRAG_EASE)
                .start();

            lastAutoScrollMs = System.currentTimeMillis();
            choreographer.removeFrameCallback(autoScrollTick);
            choreographer.postFrameCallback(autoScrollTick);
            invalidate();
        }

        private void updateDragPosition(float rawY) {
            if (!dragging || draggedRow == null || rowStridePx <= 0f) return;
            float deltaY = (rawY - downRawY) + (scrollView.getScrollY() - startScrollY);
            float minDy = -dragStartSlot * rowStridePx - dp(12);
            float maxDy = (rowViews.size() - 1 - dragStartSlot) * rowStridePx + dp(12);
            float clamped = Math.max(minDy, Math.min(maxDy, deltaY));
            draggedRow.setTranslationY(clamped);

            int targetSlot = Math.max(0, Math.min(rowViews.size() - 1,
                Math.round(dragStartSlot + clamped / rowStridePx)));
            while (targetSlot != dragCurrentSlot) {
                int nextSlot = dragCurrentSlot + Integer.signum(targetSlot - dragCurrentSlot);
                LinearLayout displaced = logicalOrder.get(nextSlot);
                logicalOrder.set(dragCurrentSlot, displaced);
                logicalOrder.set(nextSlot, draggedRow);

                int originalSlot = rowViews.indexOf(displaced);
                float targetOffset = (dragCurrentSlot - originalSlot) * rowStridePx;
                displaced.animate()
                    .translationY(targetOffset)
                    .setDuration(190L)
                    .setInterpolator(DRAG_EASE)
                    .start();

                draggedRow.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                dragCurrentSlot = nextSlot;
            }
        }

        private void finishDrag() {
            choreographer.removeFrameCallback(autoScrollTick);
            if (!dragging || draggedRow == null) return;
            dragging = false;
            settling = true;

            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            if (scrollView != null) scrollView.requestDisallowInterceptTouchEvent(false);

            final LinearLayout finishedRow = draggedRow;
            final float settleDy = (dragCurrentSlot - dragStartSlot) * rowStridePx;
            final boolean orderChanged = dragCurrentSlot != dragStartSlot;

            finishedRow.animate()
                .translationY(settleDy)
                .scaleX(1f)
                .scaleY(1f)
                .translationZ(0f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DRAG_EASE)
                .withEndAction(() -> commitDraggedOrder(finishedRow, orderChanged))
                .start();
        }

        private void commitDraggedOrder(LinearLayout finishedRow, boolean orderChanged) {
            finishedRow.setBackground(ripple(surface));
            settling = false;
            draggedRow = null;
            candidateRow = null;
            draggedChildIndex = -1;

            if (orderChanged) {
                List<String> newOrder = new ArrayList<>(logicalOrder.size());
                for (LinearLayout row : logicalOrder) {
                    if (row.getTag() instanceof RowHolder holder) {
                        newOrder.add(holder.item.packageName);
                    }
                }
                List<String> unshownHidden = new ArrayList<>();
                for (String pkg : favoritePackages) {
                    if (!newOrder.contains(pkg)) unshownHidden.add(pkg);
                }
                favoritePackages.clear();
                favoritePackages.addAll(newOrder);
                favoritePackages.addAll(unshownHidden);
                saveFavoritesState();
            }

            List<LinearLayout> finalRows = new ArrayList<>(logicalOrder);
            removeAllViews();
            rowViews.clear();
            for (int i = 0; i < finalRows.size(); i++) {
                LinearLayout row = finalRows.get(i);
                row.animate().cancel();
                row.setTranslationY(0f);
                row.setScaleX(1f);
                row.setScaleY(1f);
                row.setTranslationZ(0f);
                row.setAlpha(1f);
                if (row.getTag() instanceof RowHolder holder) {
                    holder.subtitle.setText(holder.item.packageName);
                }
                if (i > 0) divider(this);
                rowViews.add(row);
                addView(row);
            }
            logicalOrder.clear();
            logicalOrder.addAll(rowViews);
            invalidate();
        }

        private void cancelPendingDrag() {
            removeCallbacks(longPressStarter);
            choreographer.removeFrameCallback(autoScrollTick);
            dragging = false;
            settling = false;
            candidateRow = null;
            draggedRow = null;
            draggedChildIndex = -1;
        }

        private LinearLayout findRowAtLocalY(float y) {
            for (LinearLayout row : rowViews) {
                if (y >= row.getTop() && y <= row.getBottom()) return row;
            }
            return null;
        }

        private boolean isOverStarButton(LinearLayout row, float rawX, float rawY) {
            return row.getTag() instanceof RowHolder holder && isPointInsideView(holder.starButton, rawX, rawY);
        }

        private boolean isOverDragHandle(LinearLayout row, float rawX, float rawY) {
            return row.getTag() instanceof RowHolder holder && holder.handleView != null
                && isPointInsideView(holder.handleView, rawX, rawY);
        }

        private boolean isPointInsideView(View v, float rawX, float rawY) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX <= loc[0] + v.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + v.getHeight();
        }
    }

    private static final class RowHolder {
        final AppItem item;
        final DragHandleView handleView;
        final ImageView iconView;
        final TextView subtitle;
        final StarButton starButton;

        RowHolder(
                AppItem item,
                DragHandleView handleView,
                ImageView iconView,
                TextView subtitle,
                StarButton starButton) {
            this.item = item;
            this.handleView = handleView;
            this.iconView = iconView;
            this.subtitle = subtitle;
            this.starButton = starButton;
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class DragHandleView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        DragHandleView(Context context, int color) {
            super(context);
            barPaint.setColor(color);
            barPaint.setStrokeCap(Paint.Cap.ROUND);
            barPaint.setStrokeWidth(dpStatic(context, 1.8f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float halfW = dpStatic(getContext(), 7f);
            float gap = dpStatic(getContext(), 4.5f);
            canvas.drawLine(cx - halfW, cy - gap, cx + halfW, cy - gap, barPaint);
            canvas.drawLine(cx - halfW, cy, cx + halfW, cy, barPaint);
            canvas.drawLine(cx - halfW, cy + gap, cx + halfW, cy + gap, barPaint);
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class StarButton extends View {
        private final boolean favorited;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path starPath = new Path();

        StarButton(Context context, boolean favorited, int mutedColor) {
            super(context);
            this.favorited = favorited;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xFFFFB020);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dpStatic(context, 1.7f));
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setColor(mutedColor);
        }

        void animateBounce() {
            animate().scaleX(1.22f).scaleY(1.22f).setDuration(90L).withEndAction(
                () -> animate().scaleX(1f).scaleY(1f).setDuration(120L).start()).start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float outerR = dpStatic(getContext(), 10f);
            float innerR = outerR * 0.44f;
            starPath.reset();
            for (int i = 0; i < 10; i++) {
                double angle = -Math.PI / 2.0 + i * Math.PI / 5.0;
                float r = (i % 2 == 0) ? outerR : innerR;
                float x = (float) (cx + r * Math.cos(angle));
                float y = (float) (cy + r * Math.sin(angle));
                if (i == 0) starPath.moveTo(x, y);
                else starPath.lineTo(x, y);
            }
            starPath.close();
            canvas.drawPath(starPath, favorited ? fillPaint : strokePaint);
        }
    }

    private static Bitmap renderBitmap(Drawable drawable, int sizePx) {
        if (drawable == null || sizePx <= 0) return null;
        try {
            if (drawable instanceof BitmapDrawable bd) {
                Bitmap src = bd.getBitmap();
                if (src != null && !src.isRecycled()) {
                    if (src.getConfig() == Bitmap.Config.HARDWARE) {
                        Bitmap soft = src.copy(Bitmap.Config.ARGB_8888, false);
                        if (soft != null) {
                            if (soft.getWidth() == sizePx && soft.getHeight() == sizePx) return soft;
                            Bitmap scaled = Bitmap.createScaledBitmap(soft, sizePx, sizePx, true);
                            if (scaled != soft) soft.recycle();
                            return scaled;
                        }
                    } else if (src.getWidth() == sizePx && src.getHeight() == sizePx) {
                        return src;
                    }
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, sizePx, sizePx);
            drawable.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card() {
        LinearLayout layout = column();
        layout.setBackground(round(surface, 18));
        layout.setClipToOutline(true);
        return layout;
    }

    private TextView sectionTitle(LinearLayout parent, String label) {
        TextView view = text(label, 14, accent, true);
        view.setPadding(dp(8), dp(2), dp(8), dp(8));
        parent.addView(view);
        return view;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(dividerColor);
        parent.addView(line, new LinearLayout.LayoutParams(-1, 1));
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private ImageView icon(int resource, int color) {
        ImageView image = new ImageView(this);
        Drawable drawable = getDrawable(resource).mutate();
        drawable.setTint(color);
        image.setImageDrawable(drawable);
        return image;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private Drawable ripple(int background) {
        return new RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.touch_feedback)),
            new ColorDrawable(background),
            null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static float dpStatic(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }
}
