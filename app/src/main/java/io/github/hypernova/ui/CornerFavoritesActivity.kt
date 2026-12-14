// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.hypernova.HypernovaApp
import io.github.hypernova.ModuleStatus
import io.github.hypernova.compat.DeviceProfile
import io.github.hypernova.feature.sidebar.CornerFavoritesCodec
import io.github.hypernova.feature.sidebar.CornerFavoritesCodec.Snapshot
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Manages favorited apps and their exact display order for the corner freeform wheel.
 * Supports real-time search filtering, earliest-first insertion, and smooth drag-to-reorder animations.
 */
class CornerFavoritesActivity : ComponentActivity() {
    @Immutable
    data class AppItem(
        val packageName: String,
        val label: String,
    )

    private lateinit var app: HypernovaApp
    private var preferences: SharedPreferences? = null
    private val connectionChanged = Runnable { onConnectionChanged() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var allApps by mutableStateOf<List<AppItem>>(emptyList())
    private var appsByPackage by mutableStateOf<Map<String, AppItem>>(emptyMap())
    private var favoritePackages by mutableStateOf<List<String>>(emptyList())
    private var favoritesTs by mutableLongStateOf(0L)
    private var searchQuery by mutableStateOf("")
    private var loadingApps by mutableStateOf(true)
    private var configAvailableState by mutableStateOf(false)
    private var frameworkApiState by mutableIntStateOf(0)
    private val iconBitmaps = mutableStateMapOf<String, ImageBitmap>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as HypernovaApp
        preferences = app.preferences()
        loadFavoritesState()
        loadLauncherAppsAsync()

        val iconPx = (40f * resources.displayMetrics.density).toInt().coerceAtLeast(1)

        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { dark },
                )
                onDispose {}
            }

            CornerFavoritesScreen(
                allApps = allApps,
                appsByPackage = appsByPackage,
                favoritePackages = favoritePackages,
                iconBitmaps = iconBitmaps,
                searchQuery = searchQuery,
                loadingApps = loadingApps,
                editable = editable(),
                onBack = ::finish,
                onSearchQueryChange = { query -> searchQuery = query },
                onToggleFavorite = ::toggleFavorite,
                onApplyFavoriteOrder = ::applyFavoriteOrderInMemory,
                onCommitOrder = ::saveFavoritesState,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        app.addConnectionListener(connectionChanged)
        onConnectionChanged()
    }

    override fun onStop() {
        app.removeConnectionListener(connectionChanged)
        super.onStop()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun onConnectionChanged() {
        preferences = app.preferences()
        frameworkApiState = maxOf(app.frameworkApi(), ModuleStatus.frameworkApi())
        configAvailableState = preferences != null
        loadFavoritesState()
    }

    private fun editable(): Boolean =
        configAvailableState && frameworkApiState > 0 && DeviceProfile.matchesBuild()

    private fun loadFavoritesState() {
        val prefs = preferences
        frameworkApiState = maxOf(app.frameworkApi(), ModuleStatus.frameworkApi())
        configAvailableState = prefs != null

        var remoteTs = 0L
        var remoteList: List<String> = emptyList()
        if (prefs != null) {
            remoteTs = prefs.getLong(CornerFavoritesCodec.FAVORITES_TS_KEY, 0L)
            remoteList = CornerFavoritesCodec.decodeJsonArray(
                prefs.getString(CornerFavoritesCodec.FAVORITES_KEY, ""),
            )
        }

        var secureSnapshot = Snapshot(0L, emptyList())
        try {
            val rawSecure = Settings.Secure.getString(
                contentResolver,
                CornerFavoritesCodec.SECURE_FAVORITES_SETTING,
            )
            secureSnapshot = CornerFavoritesCodec.decodeTimestampedPayload(rawSecure)
        } catch (_: Throwable) {
        }

        val chosen = CornerFavoritesCodec.chooseLatest(
            remoteTs,
            remoteList,
            secureSnapshot.timestamp,
            secureSnapshot.packages,
        )
        favoritePackages = chosen.packages.toList()
        favoritesTs = chosen.timestamp

        if (prefs != null && secureSnapshot.timestamp > remoteTs) {
            persistToRemotePreferences(chosen.timestamp, chosen.packages)
        }
    }

    private fun toggleFavorite(packageName: String) {
        if (!editable()) return
        val updated = favoritePackages.toMutableList()
        CornerFavoritesCodec.toggleInList(updated, packageName)
        favoritePackages = updated
        saveFavoritesState()
    }

    private fun applyFavoriteOrderInMemory(reorderedVisible: List<String>) {
        if (reorderedVisible.isEmpty()) return
        val reorderedSet = reorderedVisible.toSet()
        val missingInstalled = favoritePackages.filter { !reorderedSet.contains(it) }
        favoritePackages = reorderedVisible + missingInstalled
    }

    private fun saveFavoritesState() {
        if (preferences == null) {
            Toast.makeText(this, "请确认 LSPosed 已激活模块且远程配置可用", Toast.LENGTH_SHORT).show()
            return
        }
        favoritesTs = maxOf(favoritesTs + 1L, System.currentTimeMillis())
        if (!persistToRemotePreferences(favoritesTs, favoritePackages)) {
            Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    private fun persistToRemotePreferences(ts: Long, list: List<String>): Boolean {
        val prefs = preferences ?: return false
        return try {
            prefs.edit()
                .putString(CornerFavoritesCodec.FAVORITES_KEY, CornerFavoritesCodec.encodeJsonArray(list))
                .putLong(CornerFavoritesCodec.FAVORITES_TS_KEY, ts)
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    private fun loadLauncherAppsAsync() {
        executor.execute {
            val pm = packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved: List<ResolveInfo> =
                pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L))
            val byPackage = LinkedHashMap<String, ResolveInfo>()
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == HOME_PACKAGE || pkg == SELF_PACKAGE) continue
                byPackage.putIfAbsent(pkg, info)
            }

            val loaded = ArrayList<AppItem>(byPackage.size)
            val index = HashMap<String, AppItem>(byPackage.size)
            for ((pkg, info) in byPackage) {
                val label = try {
                    info.loadLabel(pm).toString().trim().ifEmpty { pkg }
                } catch (_: Throwable) {
                    pkg
                }
                val item = AppItem(pkg, label)
                loaded.add(item)
                index[pkg] = item
            }

            val collator = Collator.getInstance(Locale.getDefault())
            loaded.sortWith { a, b -> collator.compare(a.label, b.label) }

            mainHandler.post {
                allApps = loaded
                appsByPackage = index
                loadingApps = false
            }

            val iconPx = (40f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
            val batch = HashMap<String, ImageBitmap>(32)
            for (item in loaded) {
                if (isDestroyed) return@execute
                val info = byPackage[item.packageName]
                try {
                    val drawable = info?.loadIcon(pm) ?: pm.getApplicationIcon(item.packageName)
                    val bitmap = renderBitmap(drawable, iconPx)
                    if (bitmap != null) batch[item.packageName] = bitmap.asImageBitmap()
                } catch (_: Throwable) {
                }
                if (batch.size >= 20) {
                    val commit = HashMap(batch)
                    batch.clear()
                    mainHandler.post { if (!isDestroyed) iconBitmaps.putAll(commit) }
                }
            }
            if (batch.isNotEmpty()) {
                val commit = HashMap(batch)
                mainHandler.post { if (!isDestroyed) iconBitmaps.putAll(commit) }
            }
        }
    }

    private fun renderBitmap(drawable: Drawable?, sizePx: Int): Bitmap? {
        if (drawable == null) return null
        val size = sizePx.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bmp
    }

    companion object {
        private const val HOME_PACKAGE = "com.miui.home"
        private const val SELF_PACKAGE = "io.github.hypernova"
    }
}

@Composable
private fun CornerFavoritesScreen(
    allApps: List<CornerFavoritesActivity.AppItem>,
    appsByPackage: Map<String, CornerFavoritesActivity.AppItem>,
    favoritePackages: List<String>,
    iconBitmaps: Map<String, ImageBitmap>,
    searchQuery: String,
    loadingApps: Boolean,
    editable: Boolean,
    onBack: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onApplyFavoriteOrder: (List<String>) -> Unit,
    onCommitOrder: () -> Unit,
) {
    val themeController = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
    MiuixTheme(controller = themeController) {
        val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
        val listState = rememberLazyListState()
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val haptic = LocalHapticFeedback.current
        val androidView = LocalView.current
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current

        val trimmedQuery = searchQuery.trim().lowercase(Locale.ROOT)
        val filtering = trimmedQuery.isNotEmpty()
        val canReorder = editable && !filtering

        val favSet = remember(favoritePackages, appsByPackage) {
            favoritePackages.filter { appsByPackage.containsKey(it) }.toSet()
        }
        val favItems = remember(favoritePackages, appsByPackage, trimmedQuery) {
            favoritePackages.mapNotNull { pkg ->
                val item = appsByPackage[pkg] ?: return@mapNotNull null
                if (!filtering || matchesQuery(item, trimmedQuery)) item else null
            }
        }
        val otherItems = remember(allApps, favSet, trimmedQuery) {
            allApps.filter { item ->
                !favSet.contains(item.packageName) && (!filtering || matchesQuery(item, trimmedQuery))
            }
        }

        val hintText = when {
            !editable -> "请先在 LSPosed 中启用模块并确保配置服务可用。"
            loadingApps -> "正在读取已安装应用列表…"
            filtering -> "搜索模式可点击星标收藏或取消；清空搜索后可长按拖动收藏应用调序。"
            else -> String.format(
                Locale.ROOT,
                "已收藏 %d 个应用（先收藏/靠上者在轮盘最前）；长按收藏条目上下拖动调序。",
                favSet.size,
            )
        }

        var draggedPkg by remember { mutableStateOf<String?>(null) }
        var dragOffsetY by remember { mutableFloatStateOf(0f) }
        var cardTopInRoot by remember { mutableFloatStateOf(0f) }
        var listTopInRoot by remember { mutableFloatStateOf(0f) }
        var listHeightPx by remember { mutableFloatStateOf(0f) }
        val slotTops = remember { LinkedHashMap<String, Float>() }
        val slotHeights = remember { LinkedHashMap<String, Float>() }
        val neighborOffsets = remember { LinkedHashMap<String, Animatable<Float, AnimationVector1D>>() }

        val currentFavItems by rememberUpdatedState(favItems)
        val currentOnApplyOrder by rememberUpdatedState(onApplyFavoriteOrder)
        val currentOnCommit by rememberUpdatedState(onCommitOrder)
        var gestureOrder by remember { mutableStateOf<List<String>>(emptyList()) }

        val edgeScrollZonePx = with(density) { 72.dp.toPx() }
        val maxAutoScrollStepPx = with(density) { 11.dp.toPx() }
        val fallbackRowHeightPx = with(density) { 64.dp.toPx() }

        fun cumulativeTops(order: List<String>): Pair<FloatArray, FloatArray> {
            val tops = FloatArray(order.size)
            val heights = FloatArray(order.size)
            var y = 0f
            for (i in order.indices) {
                val h = slotHeights[order[i]] ?: fallbackRowHeightPx
                tops[i] = y
                heights[i] = h
                y += h
            }
            return tops to heights
        }

        fun applySwapIfNeeded(activePkg: String) {
            val order = gestureOrder
            val currentIdx = order.indexOf(activePkg)
            if (currentIdx < 0) return
            val (tops, heights) = cumulativeTops(order)
            val targetIdx = CornerFavoritesOrder.computeTargetSwapIndex(
                draggedIndex = currentIdx,
                dragOffsetY = dragOffsetY,
                slotTops = tops,
                slotHeights = heights,
            )
            if (targetIdx == currentIdx) return
            val step = if (targetIdx > currentIdx) 1 else -1
            var cursor = currentIdx
            while (cursor != targetIdx) {
                val next = cursor + step
                val displacedPkg = order[next]
                val slotDelta = tops[next] - tops[cursor]
                dragOffsetY -= slotDelta
                val anim = neighborOffsets.getOrPut(displacedPkg) { Animatable(0f) }
                scope.launch {
                    anim.snapTo(anim.value + slotDelta)
                    anim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                }
                cursor = next
            }
            val updatedOrder = CornerFavoritesOrder.moveItem(order, currentIdx, targetIdx)
            gestureOrder = updatedOrder
            currentOnApplyOrder(updatedOrder)
            androidView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        LaunchedEffect(draggedPkg) {
            val activePkg = draggedPkg ?: return@LaunchedEffect
            while (draggedPkg == activePkg) {
                var scrollStep = 0f
                withFrameMillis {
                    val slotTop = slotTops[activePkg] ?: return@withFrameMillis
                    val slotHeight = slotHeights[activePkg] ?: return@withFrameMillis
                    if (listHeightPx <= 0f) return@withFrameMillis
                    val centerInRoot = cardTopInRoot + slotTop + slotHeight * 0.5f + dragOffsetY
                    val topThreshold = listTopInRoot + edgeScrollZonePx
                    val bottomThreshold = listTopInRoot + listHeightPx - edgeScrollZonePx
                    scrollStep = when {
                        centerInRoot < topThreshold -> {
                            val ratio = ((topThreshold - centerInRoot) / edgeScrollZonePx).coerceIn(0f, 1f)
                            -maxAutoScrollStepPx * ratio
                        }

                        centerInRoot > bottomThreshold -> {
                            val ratio = ((centerInRoot - bottomThreshold) / edgeScrollZonePx).coerceIn(0f, 1f)
                            maxAutoScrollStepPx * ratio
                        }

                        else -> 0f
                    }
                }
                if (abs(scrollStep) > 0.25f && draggedPkg == activePkg) {
                    val consumed = listState.scrollBy(scrollStep)
                    if (abs(consumed) > 0.05f && draggedPkg == activePkg) {
                        dragOffsetY += consumed
                        applySwapIfNeeded(activePkg)
                    }
                }
            }
        }

        val imeBottom = with(density) { WindowInsets.ime.getBottom(this).toDp() }

        Scaffold(
            topBar = {
                SmallTopAppBar(
                    title = "管理收藏应用",
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.padding(start = 12.dp),
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Useful.Back,
                                contentDescription = "返回",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { innerPadding ->
            LazyColumn(
                state = listState,
                userScrollEnabled = draggedPkg == null,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords ->
                        listTopInRoot = coords.positionInRoot().y
                        listHeightPx = coords.size.height.toFloat()
                    }
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = maxOf(innerPadding.calculateBottomPadding(), imeBottom) + 24.dp,
                    start = 12.dp,
                    end = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "search_bar") {
                    InputField(
                        query = searchQuery,
                        onQueryChange = onSearchQueryChange,
                        label = "搜索应用名或包名",
                        onSearch = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        },
                        expanded = filtering,
                        onExpandedChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                item(key = "status_hint") {
                    Text(
                        text = hintText,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }

                item(key = "favorites_section") {
                    Column {
                        SmallTitle(
                            text = "已收藏应用（${favItems.size}）",
                            insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                        )
                        Card(modifier = Modifier.fillMaxWidth()) {
                            if (favItems.isEmpty()) {
                                BasicComponent(
                                    title = "暂未收藏应用",
                                    summary = "点击下方应用右侧星标即可加入收藏",
                                )
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onGloballyPositioned { coords ->
                                            cardTopInRoot = coords.positionInRoot().y
                                        }
                                        .pointerInput(canReorder) {
                                            if (!canReorder) return@pointerInput
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { startOffset ->
                                                    val items = currentFavItems
                                                    val tops = FloatArray(items.size) { idx ->
                                                        slotTops[items[idx].packageName] ?: 0f
                                                    }
                                                    val heights = FloatArray(items.size) { idx ->
                                                        slotHeights[items[idx].packageName] ?: 0f
                                                    }
                                                    val hit = CornerFavoritesOrder.findSlotIndexAtY(
                                                        startOffset.y,
                                                        tops,
                                                        heights,
                                                    )
                                                    if (hit >= 0) {
                                                        focusManager.clearFocus()
                                                        keyboard?.hide()
                                                        gestureOrder = items.map { it.packageName }
                                                        draggedPkg = items[hit].packageName
                                                        dragOffsetY = 0f
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    }
                                                },
                                                onDrag = { change, dragAmount ->
                                                    val activePkg = draggedPkg ?: return@detectDragGesturesAfterLongPress
                                                    change.consume()
                                                    dragOffsetY += dragAmount.y
                                                    applySwapIfNeeded(activePkg)
                                                },
                                                onDragEnd = {
                                                    val activePkg = draggedPkg
                                                    if (activePkg != null) {
                                                        val residual = dragOffsetY
                                                        val anim = neighborOffsets.getOrPut(activePkg) { Animatable(0f) }
                                                        scope.launch {
                                                            anim.snapTo(residual)
                                                            anim.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = spring(
                                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                                    stiffness = Spring.StiffnessMedium,
                                                                ),
                                                            )
                                                        }
                                                        draggedPkg = null
                                                        gestureOrder = emptyList()
                                                        dragOffsetY = 0f
                                                        currentOnCommit()
                                                    }
                                                },
                                                onDragCancel = {
                                                    val activePkg = draggedPkg
                                                    if (activePkg != null) {
                                                        val residual = dragOffsetY
                                                        val anim = neighborOffsets.getOrPut(activePkg) { Animatable(0f) }
                                                        scope.launch {
                                                            anim.snapTo(residual)
                                                            anim.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = spring(
                                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                                    stiffness = Spring.StiffnessMedium,
                                                                ),
                                                            )
                                                        }
                                                        draggedPkg = null
                                                        gestureOrder = emptyList()
                                                        dragOffsetY = 0f
                                                        currentOnCommit()
                                                    }
                                                },
                                            )
                                        },
                                ) {
                                    favItems.forEachIndexed { index, item ->
                                        key(item.packageName) {
                                            val isDragging = draggedPkg == item.packageName
                                            val scale by animateFloatAsState(
                                                targetValue = if (isDragging) 1.025f else 1f,
                                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                label = "DragScale",
                                            )
                                            val offsetY = if (isDragging) {
                                                dragOffsetY
                                            } else {
                                                neighborOffsets[item.packageName]?.value ?: 0f
                                            }
                                            val elevationPx = with(density) { if (isDragging) 10.dp.toPx() else 0f }

                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .zIndex(if (isDragging) 2f else 0f)
                                                    .onGloballyPositioned { coords ->
                                                        slotTops[item.packageName] = coords.positionInRoot().y - cardTopInRoot
                                                        slotHeights[item.packageName] = coords.size.height.toFloat()
                                                    },
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .graphicsLayer {
                                                            translationY = offsetY
                                                            scaleX = scale
                                                            scaleY = scale
                                                            shadowElevation = elevationPx
                                                        }
                                                        .let { base ->
                                                            if (isDragging) {
                                                                base
                                                                    .clip(RoundedCornerShape(14.dp))
                                                                    .background(MiuixTheme.colorScheme.tertiaryContainer)
                                                            } else {
                                                                base
                                                            }
                                                        },
                                                ) {
                                                    if (index > 0 && !isDragging) {
                                                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                                    }
                                                    FavoriteAppRow(
                                                        item = item,
                                                        iconBitmap = iconBitmaps[item.packageName],
                                                        favorited = true,
                                                        showHandle = canReorder,
                                                        enabled = editable,
                                                        onToggleStar = { onToggleFavorite(item.packageName) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "others_header") {
                    SmallTitle(
                        text = "未收藏应用（${otherItems.size}）",
                        insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 2.dp),
                    )
                }

                if (otherItems.isEmpty()) {
                    item(key = "others_empty") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            BasicComponent(
                                title = if (loadingApps) "正在加载应用…" else "没有匹配的未收藏应用",
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = otherItems,
                        key = { _, item -> "other:${item.packageName}" },
                    ) { index, item ->
                        val shape = when {
                            otherItems.size == 1 -> RoundedCornerShape(16.dp)
                            index == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                            index == otherItems.lastIndex -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                            else -> RoundedCornerShape(0.dp)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(MiuixTheme.colorScheme.surface),
                        ) {
                            if (index > 0) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            }
                            FavoriteAppRow(
                                item = item,
                                iconBitmap = iconBitmaps[item.packageName],
                                favorited = false,
                                showHandle = false,
                                enabled = editable,
                                onToggleStar = { onToggleFavorite(item.packageName) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteAppRow(
    item: CornerFavoritesActivity.AppItem,
    iconBitmap: ImageBitmap?,
    favorited: Boolean,
    showHandle: Boolean,
    enabled: Boolean,
    onToggleStar: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (showHandle) 10.dp else 16.dp,
                end = 10.dp,
                top = 10.dp,
                bottom = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showHandle) {
            DragHandleGlyph(
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(end = 6.dp),
            )
        }

        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = null,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Spacer(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainerHighest),
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.packageName,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        StarToggleButton(
            favorited = favorited,
            enabled = enabled,
            onClick = onToggleStar,
        )
    }
}

@Composable
private fun DragHandleGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(28.dp, 40.dp)) {
        val barWidth = 14.dp.toPx()
        val barHeight = 2.dp.toPx()
        val gap = 4.dp.toPx()
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val left = cx - barWidth * 0.5f
        val radius = barHeight * 0.5f
        for (i in -1..1) {
            val top = cy + i * gap - barHeight * 0.5f
            drawRoundRect(
                color = tint.copy(alpha = 0.72f),
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}

@Composable
private fun StarToggleButton(
    favorited: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (favorited) 1.08f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "StarScale",
    )
    val starColor = if (favorited) {
        Color(0xFFF5B301)
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = if (enabled) 0.75f else 0.35f)
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            val path = buildStarPath(size.width * 0.5f, size.height * 0.5f, size.minDimension * 0.45f)
            if (favorited) {
                drawPath(path = path, color = starColor, style = Fill)
            } else {
                drawPath(
                    path = path,
                    color = starColor,
                    style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

private fun buildStarPath(cx: Float, cy: Float, outerR: Float): Path {
    val innerR = outerR * 0.44f
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerR else innerR
        val angleRad = Math.toRadians(-90.0 + i * 36.0)
        val x = cx + (r * kotlin.math.cos(angleRad)).toFloat()
        val y = cy + (r * kotlin.math.sin(angleRad)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

private fun matchesQuery(item: CornerFavoritesActivity.AppItem, lowerQuery: String): Boolean =
    item.label.lowercase(Locale.ROOT).contains(lowerQuery) ||
        item.packageName.lowercase(Locale.ROOT).contains(lowerQuery)
