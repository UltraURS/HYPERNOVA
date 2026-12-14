// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hypernova.R
import io.github.hypernova.config.Feature
import io.github.hypernova.feature.power.PowerSaveRule
import io.github.hypernova.feature.sidebar.CornerWheelModel
import io.github.hypernova.feature.sidebar.SidebarGesture
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.other.GitHub
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Info
import top.yukonga.miuix.kmp.icon.icons.useful.Settings
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.abs

sealed interface DetailRoute {
    @Immutable
    data class Package(val packageName: String) : DetailRoute

    @Immutable
    data class Submenu(val submenu: FeatureSubmenu) : DetailRoute

    fun encode(): String = when (this) {
        is Package -> "pkg:$packageName"
        is Submenu -> "sub:${submenu.id}"
    }

    companion object {
        fun decode(raw: String): DetailRoute? = when {
            raw.startsWith("pkg:") -> {
                val pkg = raw.removePrefix("pkg:")
                PackageCatalog.find(pkg)?.let { Package(pkg) }
            }

            raw.startsWith("sub:") -> {
                FeatureSubmenu.byId(raw.removePrefix("sub:"))?.let { Submenu(it) }
            }

            else -> null
        }
    }
}

@Immutable
data class HypernovaUiState(
    val moduleVersion: String,
    val frameworkApi: Int,
    val deviceSupported: Boolean,
    val configAvailable: Boolean,
    val editable: Boolean,
    val canSyncScopes: Boolean,
    val enabledCount: Int,
    val syncScopes: Boolean,
    val featureStates: Map<String, Boolean>,
    val sidebarHoldMillis: Int,
    val powerSaveThreshold: Int,
    val cornerWheelSpeedTenths: Int,
    val otaStatusText: String,
    val noticeMessage: String?,
    val selectedTab: Int,
    val detailStack: List<DetailRoute>,
    val highlightedFeatureKey: String?,
    val searchQuery: String,
    val searchMode: FeatureSearchMode,
    val deviceModel: String,
    val androidRelease: String,
    val sdkInt: Int,
)

@Composable
fun HypernovaAppScreen(
    state: HypernovaUiState,
    loadAppIcon: (String, Int) -> ImageBitmap,
    loadModuleIcon: (Int) -> ImageBitmap,
    onSelectTab: (Int) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (FeatureSearchMode) -> Unit,
    onOpenPackage: (String, String?) -> Unit,
    onOpenSubmenu: (FeatureSubmenu, String?, Boolean) -> Unit,
    onBackFromDetail: () -> Unit,
    onToggleSyncScopes: (Boolean) -> Unit,
    onToggleFeature: (Feature, Boolean) -> Unit,
    onSaveSidebarHold: (Int) -> Unit,
    onSavePowerSaveThreshold: (Int) -> Unit,
    onSaveCornerWheelSpeed: (Int) -> Unit,
    onOpenCornerFavorites: () -> Unit,
    onOpenRepository: () -> Unit,
) {
    val themeController = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
    MiuixTheme(controller = themeController) {
        val activeRoute = state.detailStack.lastOrNull()
        BackHandler(enabled = activeRoute != null) {
            onBackFromDetail()
        }

        AnimatedContent(
            targetState = activeRoute,
            transitionSpec = {
                val target = targetState
                val initial = initialState
                val forward = target != null && (
                    initial == null ||
                        (initial is DetailRoute.Package && target is DetailRoute.Submenu) ||
                        (initial is DetailRoute.Submenu && target is DetailRoute.Submenu &&
                            target.submenu.parent() == initial.submenu)
                    )
                if (forward) {
                    (slideInHorizontally(animationSpec = tween(260)) { it } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(260)) { -it / 4 } + fadeOut(tween(160)))
                } else {
                    (slideInHorizontally(animationSpec = tween(260)) { -it / 4 } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(260)) { it } + fadeOut(tween(160)))
                }
            },
            label = "HypernovaNavigation",
        ) { route ->
            when (route) {
                null -> MainTabsShell(
                    state = state,
                    loadAppIcon = loadAppIcon,
                    loadModuleIcon = loadModuleIcon,
                    onSelectTab = onSelectTab,
                    onSearchQueryChange = onSearchQueryChange,
                    onSearchModeChange = onSearchModeChange,
                    onOpenPackage = onOpenPackage,
                    onOpenSubmenu = { submenu, featureKey -> onOpenSubmenu(submenu, featureKey, false) },
                    onToggleSyncScopes = onToggleSyncScopes,
                    onOpenRepository = onOpenRepository,
                )

                is DetailRoute.Package -> {
                    val target = PackageCatalog.find(route.packageName) ?: PackageCatalog.TARGETS.first()
                    PackageDetailScreen(
                        target = target,
                        state = state,
                        loadAppIcon = loadAppIcon,
                        onBack = onBackFromDetail,
                        onOpenSubmenu = { submenu -> onOpenSubmenu(submenu, null, true) },
                        onToggleFeature = onToggleFeature,
                    )
                }

                is DetailRoute.Submenu -> {
                    SubmenuDetailScreen(
                        submenu = route.submenu,
                        state = state,
                        onBack = onBackFromDetail,
                        onOpenSubmenu = { child -> onOpenSubmenu(child, null, true) },
                        onOpenCornerFavorites = onOpenCornerFavorites,
                        onToggleFeature = onToggleFeature,
                        onSaveSidebarHold = onSaveSidebarHold,
                        onSavePowerSaveThreshold = onSavePowerSaveThreshold,
                        onSaveCornerWheelSpeed = onSaveCornerWheelSpeed,
                    )
                }
            }
        }
    }
}

@Composable
private fun MainTabsShell(
    state: HypernovaUiState,
    loadAppIcon: (String, Int) -> ImageBitmap,
    loadModuleIcon: (Int) -> ImageBitmap,
    onSelectTab: (Int) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (FeatureSearchMode) -> Unit,
    onOpenPackage: (String, String?) -> Unit,
    onOpenSubmenu: (FeatureSubmenu, String?) -> Unit,
    onToggleSyncScopes: (Boolean) -> Unit,
    onOpenRepository: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = state.selectedTab.coerceIn(0, 2)) { 3 }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(state.selectedTab) {
        val targetPage = state.selectedTab.coerceIn(0, 2)
        if (pagerState.currentPage != targetPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(targetPage)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { settled ->
            if (settled != state.selectedTab) {
                onSelectTab(settled)
            }
            if (settled != 1) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
        }
    }

    val homeScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val settingsScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val aboutScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    val currentPage = pagerState.currentPage
    val tabTitle = when (currentPage) {
        0 -> "HYPERNOVA"
        1 -> "设置"
        else -> "关于"
    }
    val currentScrollBehavior = when (currentPage) {
        0 -> homeScrollBehavior
        1 -> settingsScrollBehavior
        else -> aboutScrollBehavior
    }

    val homeIcon = ImageVector.vectorResource(R.drawable.ic_home)
    val navItems = remember(homeIcon) {
        listOf(
            NavigationItem("首页", homeIcon),
            NavigationItem("设置", MiuixIcons.Useful.Settings),
            NavigationItem("关于", MiuixIcons.Useful.Info),
        )
    }

    val dark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val topBarColor = if (currentPage == 1) {
        MiuixTheme.colorScheme.background
    } else {
        Color.Transparent
    }
    val navBarColor = if (currentPage == 1) {
        MiuixTheme.colorScheme.background
    } else {
        MiuixTheme.colorScheme.surface.copy(alpha = if (dark) 0.80f else 0.88f)
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = tabTitle,
                largeTitle = tabTitle,
                color = topBarColor,
                scrollBehavior = currentScrollBehavior,
            )
        },
        bottomBar = {
            AnimatedVisibility(visible = !imeVisible) {
                NavigationBar(
                    items = navItems,
                    selected = currentPage,
                    onClick = { index ->
                        if (index != currentPage) {
                            scope.launch { pagerState.animateScrollToPage(index) }
                        }
                    },
                    color = navBarColor,
                    showDivider = currentPage == 1,
                )
            }
        },
    ) { innerPadding ->
        val imeBottom = with(density) { WindowInsets.ime.getBottom(this).toDp() }
        val bottomPadding = maxOf(innerPadding.calculateBottomPadding(), imeBottom) + 16.dp
        val contentPadding = PaddingValues(
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = bottomPadding,
            start = 12.dp,
            end = 12.dp,
        )

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val animatePage = abs(pagerState.currentPage - page) <= 1
            when (page) {
                0 -> Box(modifier = Modifier.fillMaxSize()) {
                    NovaDynamicBackground(
                        modifier = Modifier.fillMaxSize(),
                        active = animatePage,
                    )
                    HomeTab(
                        state = state,
                        contentPadding = contentPadding,
                        scrollBehavior = homeScrollBehavior,
                        onToggleSyncScopes = onToggleSyncScopes,
                    )
                }

                1 -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.background),
                ) {
                    SettingsTab(
                        state = state,
                        contentPadding = contentPadding,
                        scrollBehavior = settingsScrollBehavior,
                        loadAppIcon = loadAppIcon,
                        onSearchQueryChange = onSearchQueryChange,
                        onSearchModeChange = onSearchModeChange,
                        onOpenPackage = onOpenPackage,
                        onOpenSubmenu = onOpenSubmenu,
                    )
                }

                else -> Box(modifier = Modifier.fillMaxSize()) {
                    NovaDynamicBackground(
                        modifier = Modifier.fillMaxSize(),
                        active = animatePage,
                    )
                    AboutTab(
                        state = state,
                        contentPadding = contentPadding,
                        scrollBehavior = aboutScrollBehavior,
                        loadModuleIcon = loadModuleIcon,
                        onOpenRepository = onOpenRepository,
                    )
                }
            }
        }
    }
}

@Composable
private fun cosmicCardColors() = CardDefaults.defaultColors(
    color = MiuixTheme.colorScheme.surface.copy(alpha = if (isSystemInDarkTheme()) 0.78f else 0.88f),
)

@Composable
private fun HomeTab(
    state: HypernovaUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onToggleSyncScopes: (Boolean) -> Unit,
) {
    val active = state.frameworkApi > 0
    val ready = active && state.configAvailable && state.deviceSupported
    val dark = isSystemInDarkTheme()

    val statusBg = when {
        ready -> if (dark) Color(0xDF143326) else Color(0xEDDEF9E6)
        active -> if (dark) Color(0xDF3D2C14) else Color(0xEDFFF0D5)
        else -> MiuixTheme.colorScheme.surface.copy(alpha = if (dark) 0.78f else 0.88f)
    }
    val statusAccent = when {
        ready -> if (dark) Color(0xFF54CE7A) else Color(0xFF228C43)
        active -> if (dark) Color(0xFFFFC26B) else Color(0xFF936019)
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val statusLabel = when {
        !active -> "未激活"
        !state.configAvailable -> "配置不可用"
        !state.deviceSupported -> "待适配"
        else -> "已激活"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = statusBg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                ) {
                    Icon(
                        imageVector = if (ready) ImageVector.vectorResource(R.drawable.ic_status_check) else MiuixIcons.Useful.Info,
                        contentDescription = null,
                        tint = statusAccent.copy(alpha = 0.25f),
                        modifier = Modifier
                            .size(124.dp)
                            .align(Alignment.BottomEnd)
                            .offset(x = 24.dp, y = 26.dp),
                    )
                    Column(modifier = Modifier.padding(end = 96.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "LSPosed",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusAccent,
                            )
                        }
                        Spacer(modifier = Modifier.height(28.dp))
                        Text(
                            text = statusLabel,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "版本：${state.moduleVersion}",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    value = if (state.configAvailable) state.enabledCount.toString() else "—",
                    label = "已开启功能 / ${Feature.entries.size}",
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    value = if (active) state.frameworkApi.toString() else "—",
                    label = "框架 API",
                )
            }
        }

        item {
            Column {
                SmallTitle(
                    text = "运行环境",
                    insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = cosmicCardColors(),
                ) {
                    val rows = listOf(
                        "模块版本" to state.moduleVersion,
                        "配置状态" to if (state.configAvailable) "可写入" else "不可用",
                        "设备型号" to state.deviceModel,
                        "Android 版本" to "${state.androidRelease} · API ${state.sdkInt}",
                        "构建匹配" to if (state.deviceSupported) "与目标一致" else "与目标不同，功能不会加载",
                    )
                    rows.forEachIndexed { index, (label, value) ->
                        if (index > 0) CardDivider()
                        KeyValueRow(label = label, value = value)
                    }
                }
            }
        }

        item {
            Column {
                SmallTitle(
                    text = "作用域",
                    insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = cosmicCardColors(),
                ) {
                    SuperSwitch(
                        checked = state.syncScopes,
                        onCheckedChange = onToggleSyncScopes,
                        title = "勾选开关同步到作用域",
                        summary = "开启功能开关时自动向 LSPosed 申请缺失作用域",
                        enabled = state.canSyncScopes,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = cosmicCardColors(),
        insideMargin = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            text = value,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.38f),
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.End,
            modifier = Modifier
                .weight(0.62f)
                .padding(start = 12.dp),
        )
    }
}

@Composable
private fun SettingsTab(
    state: HypernovaUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    loadAppIcon: (String, Int) -> ImageBitmap,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (FeatureSearchMode) -> Unit,
    onOpenPackage: (String, String?) -> Unit,
    onOpenSubmenu: (FeatureSubmenu, String?) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searching = state.searchQuery.isNotBlank()
    val searchResults = remember(state.searchQuery, state.searchMode) {
        PackageCatalog.search(state.searchQuery, state.searchMode)
    }
    val modeLabels = remember { FeatureSearchMode.entries.map { it.label } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InputField(
                    query = state.searchQuery,
                    onQueryChange = onSearchQueryChange,
                    label = "搜索开关",
                    onSearch = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                    },
                    expanded = searching,
                    onExpandedChange = {},
                    modifier = Modifier.fillMaxWidth(),
                )
                TabRowWithContour(
                    tabs = modeLabels,
                    selectedTabIndex = state.searchMode.ordinal,
                    onTabSelected = { index ->
                        onSearchModeChange(FeatureSearchMode.entries[index])
                    },
                )
            }
        }

        if (!searching) {
            item {
                val active = state.frameworkApi > 0
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(
                        color = if (active) MiuixTheme.colorScheme.tertiaryContainer else MiuixTheme.colorScheme.surfaceContainerHighest,
                    ),
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                ) {
                    Text(
                        text = if (active) "模块自身已激活 · 更改后重启生效" else "模块尚未激活 · 请在 LSPosed 中启用",
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (active) MiuixTheme.colorScheme.onTertiaryContainer else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            item {
                Column {
                    SmallTitle(
                        text = "应用",
                        insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        PackageCatalog.TARGETS.forEachIndexed { index, target ->
                            if (index > 0) CardDivider()
                            SuperArrow(
                                title = target.label,
                                summary = target.packageName,
                                leftAction = {
                                    AppPackageIcon(
                                        packageName = target.packageName,
                                        loadAppIcon = loadAppIcon,
                                        modifier = Modifier.padding(end = 16.dp),
                                    )
                                },
                                onClick = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    onOpenPackage(target.packageName, null)
                                },
                            )
                        }
                    }
                    Text(
                        text = "选择应用管理功能。涉及多个应用的选项会在各分类中同步显示。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
            }
        } else {
            item {
                Column {
                    SmallTitle(
                        text = "搜索结果",
                        insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        if (searchResults.isEmpty()) {
                            BasicComponent(
                                title = "没有匹配的开关",
                                summary = "请尝试更换关键词或切换搜索范围",
                            )
                        } else {
                            searchResults.forEachIndexed { index, result ->
                                if (index > 0) CardDivider()
                                SuperArrow(
                                    title = result.feature.title,
                                    summary = "${result.subtitle}\n${result.feature.description}",
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        if (result.submenu != null) {
                                            onOpenSubmenu(result.submenu, result.feature.key)
                                        } else {
                                            onOpenPackage(result.firstPackage, result.feature.key)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutTab(
    state: HypernovaUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    loadModuleIcon: (Int) -> ImageBitmap,
    onOpenRepository: () -> Unit,
) {
    val iconSizePx = with(LocalDensity.current) { 104.dp.roundToPx() }
    val moduleBitmap = remember(iconSizePx) { loadModuleIcon(iconSizePx) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    bitmap = moduleBitmap,
                    contentDescription = null,
                    modifier = Modifier
                        .size(104.dp)
                        .clip(RoundedCornerShape(26.dp)),
                )
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "HYPERNOVA",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.moduleVersion,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        item {
            Column {
                SmallTitle(
                    text = "来源",
                    insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = cosmicCardColors(),
                ) {
                    BasicComponent(
                        title = "许可证",
                        summary = "GPL-3.0-only",
                    )
                    CardDivider()
                    SuperArrow(
                        title = "GitHub 仓库",
                        summary = MainActivity.REPOSITORY_URL,
                        leftAction = {
                            Icon(
                                imageVector = MiuixIcons.Other.GitHub,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .padding(end = 16.dp)
                                    .size(24.dp),
                            )
                        },
                        onClick = onOpenRepository,
                    )
                }
            }
        }
    }
}

@Composable
private fun PackageDetailScreen(
    target: PackageTarget,
    state: HypernovaUiState,
    loadAppIcon: (String, Int) -> ImageBitmap,
    onBack: () -> Unit,
    onOpenSubmenu: (FeatureSubmenu) -> Unit,
    onToggleFeature: (Feature, Boolean) -> Unit,
) {
    val topSubmenus = remember(target.packageName) { PackageCatalog.topLevelSubmenusFor(target.packageName) }
    val standaloneFeatures = remember(target.packageName) { PackageCatalog.standaloneFeaturesFor(target.packageName) }
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val listState = rememberLazyListState()

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = target.label,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Back,
                            contentDescription = "返回设置列表",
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
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
                start = 12.dp,
                end = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    BasicComponent(
                        title = target.label,
                        summary = target.packageName,
                        leftAction = {
                            AppPackageIcon(
                                packageName = target.packageName,
                                loadAppIcon = loadAppIcon,
                                modifier = Modifier.padding(end = 16.dp),
                            )
                        },
                    )
                }
            }

            item {
                DetailNoticeBanner(state)
            }

            if (topSubmenus.isNotEmpty() || standaloneFeatures.isNotEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        var hasRows = false
                        // Optimization #1: submenu entries first, standalone switches below.
                        topSubmenus.forEach { submenu ->
                            if (hasRows) CardDivider()
                            hasRows = true
                            val highlighted = submenu.containsFeatureKey(state.highlightedFeatureKey)
                            HighlightableRow(
                                highlighted = highlighted,
                                scrollTriggerKey = target.packageName to state.highlightedFeatureKey,
                            ) { modifier ->
                                SuperArrow(
                                    title = submenu.title,
                                    summary = submenu.summary,
                                    modifier = modifier,
                                    onClick = { onOpenSubmenu(submenu) },
                                )
                            }
                        }

                        standaloneFeatures.forEach { feature ->
                            if (hasRows) CardDivider()
                            hasRows = true
                            FeatureSwitchRow(
                                feature = feature,
                                checked = state.featureStates[feature.key] == true,
                                editable = state.editable,
                                scopeNote = null,
                                highlighted = feature.key == state.highlightedFeatureKey,
                                scrollTriggerKey = target.packageName to state.highlightedFeatureKey,
                                onToggleFeature = onToggleFeature,
                            )
                        }
                    }
                }
            }

            if (target.packageName == "com.android.updater") {
                item {
                    Column {
                        SmallTitle(
                            text = "客户端状态",
                            insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                        )
                        Card(modifier = Modifier.fillMaxWidth()) {
                            BasicComponent(
                                title = "OTA 客户端服务器阻断",
                                summary = state.otaStatusText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmenuDetailScreen(
    submenu: FeatureSubmenu,
    state: HypernovaUiState,
    onBack: () -> Unit,
    onOpenSubmenu: (FeatureSubmenu) -> Unit,
    onOpenCornerFavorites: () -> Unit,
    onToggleFeature: (Feature, Boolean) -> Unit,
    onSaveSidebarHold: (Int) -> Unit,
    onSavePowerSaveThreshold: (Int) -> Unit,
    onSaveCornerWheelSpeed: (Int) -> Unit,
) {
    val children = remember(submenu.id) { submenu.children() }
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val listState = rememberLazyListState()

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = submenu.title,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Back,
                            contentDescription = "返回上一级",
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
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
                start = 12.dp,
                end = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                DetailNoticeBanner(state)
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    var hasRows = false

                    if (submenu == FeatureSubmenu.CORNER_WHEEL_GROUP) {
                        hasRows = true
                        SuperArrow(
                            title = "管理收藏应用",
                            summary = "手动添加或取消收藏，支持搜索与长按拖动调整轮盘顺序",
                            onClick = onOpenCornerFavorites,
                        )
                    }

                    children.forEach { child ->
                        if (hasRows) CardDivider()
                        hasRows = true
                        val highlighted = child.containsFeatureKey(state.highlightedFeatureKey)
                        HighlightableRow(
                            highlighted = highlighted,
                            scrollTriggerKey = submenu.id to state.highlightedFeatureKey,
                        ) { modifier ->
                            SuperArrow(
                                title = child.title,
                                summary = child.summary,
                                modifier = modifier,
                                onClick = { onOpenSubmenu(child) },
                            )
                        }
                    }

                    submenu.features.forEach { feature ->
                        if (hasRows) CardDivider()
                        hasRows = true
                        val scopeNote = submenu.scopeNote(feature)
                        FeatureSwitchRow(
                            feature = feature,
                            checked = state.featureStates[feature.key] == true,
                            editable = state.editable,
                            scopeNote = scopeNote,
                            highlighted = feature.key == state.highlightedFeatureKey,
                            scrollTriggerKey = submenu.id to state.highlightedFeatureKey,
                            onToggleFeature = onToggleFeature,
                        )

                        when (feature) {
                            Feature.SIDEBAR_GESTURE -> {
                                CardDivider()
                                StepSliderRow(
                                    persistedValue = state.sidebarHoldMillis.toFloat(),
                                    minValue = SidebarGesture.MIN_HOLD_MILLIS.toFloat(),
                                    maxValue = SidebarGesture.MAX_HOLD_MILLIS.toFloat(),
                                    steps = (SidebarGesture.MAX_HOLD_MILLIS - SidebarGesture.MIN_HOLD_MILLIS) / 10 - 1,
                                    enabled = state.editable,
                                    snapRaw = { raw -> PackageCatalog.snapHoldMillis(raw).toFloat() },
                                    formatTitle = { raw ->
                                        PackageCatalog.formatHoldTitle(PackageCatalog.snapHoldMillis(raw))
                                    },
                                    description = "从系统返回就绪震动开始计时。0.10～0.50 秒，默认 0.30 秒；到期再次震动并切换图标，松手打开，回划取消。",
                                    scopeNote = scopeNote,
                                    onCommit = { raw -> onSaveSidebarHold(PackageCatalog.snapHoldMillis(raw)) },
                                )
                            }

                            Feature.AUTO_POWER_SAVE -> {
                                CardDivider()
                                StepSliderRow(
                                    persistedValue = state.powerSaveThreshold.toFloat(),
                                    minValue = PowerSaveRule.MIN_THRESHOLD.toFloat(),
                                    maxValue = PowerSaveRule.MAX_THRESHOLD.toFloat(),
                                    steps = PowerSaveRule.MAX_THRESHOLD - PowerSaveRule.MIN_THRESHOLD - 1,
                                    enabled = state.editable,
                                    snapRaw = { raw -> PackageCatalog.snapPowerSaveThreshold(raw).toFloat() },
                                    formatTitle = { raw ->
                                        PackageCatalog.formatPowerSaveTitle(PackageCatalog.snapPowerSaveThreshold(raw))
                                    },
                                    description = "未接通电源时，当电池电量严格低于该阈值自动打开普通省电模式。20%～80%，默认 20%；保存后重启手机生效。",
                                    scopeNote = scopeNote,
                                    onCommit = { raw ->
                                        onSavePowerSaveThreshold(PackageCatalog.snapPowerSaveThreshold(raw))
                                    },
                                )
                            }

                            Feature.CORNER_WHEEL -> {
                                CardDivider()
                                StepSliderRow(
                                    persistedValue = state.cornerWheelSpeedTenths.toFloat(),
                                    minValue = CornerWheelModel.MIN_SPEED_TENTHS.toFloat(),
                                    maxValue = CornerWheelModel.MAX_SPEED_TENTHS.toFloat(),
                                    steps = CornerWheelModel.MAX_SPEED_TENTHS - CornerWheelModel.MIN_SPEED_TENTHS - 1,
                                    enabled = state.editable,
                                    snapRaw = { raw -> PackageCatalog.snapCornerWheelSpeedTenths(raw).toFloat() },
                                    formatTitle = { raw ->
                                        PackageCatalog.formatCornerWheelSpeedTitle(
                                            PackageCatalog.snapCornerWheelSpeedTenths(raw),
                                        )
                                    },
                                    description = "控制手指移至底部或侧边灰色提示条时轮盘闭环转动的角速度。0.1x～2.0x，默认 1.0x；保存后重启手机生效。",
                                    scopeNote = scopeNote,
                                    onCommit = { raw ->
                                        onSaveCornerWheelSpeed(PackageCatalog.snapCornerWheelSpeedTenths(raw))
                                    },
                                )
                            }

                            else -> Unit
                        }
                    }
                }
            }

            if (submenu == FeatureSubmenu.SIDEBAR_AND_FREEFORM) {
                item {
                    Text(
                        text = "请先在系统设置开启侧边栏，并允许当前应用显示；各入口进入的开关与阈值共用同一份配置。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailNoticeBanner(state: HypernovaUiState) {
    val defaultNotice = if (state.editable) {
        "更改后重启手机生效。"
    } else {
        "请确认 LSPosed 已激活模块、共享配置可用且设备构建匹配。"
    }
    Text(
        text = state.noticeMessage ?: defaultNotice,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
    )
}

@Composable
private fun HighlightableRow(
    highlighted: Boolean,
    scrollTriggerKey: Any,
    content: @Composable (Modifier) -> Unit,
) {
    val bringIntoView = remember(scrollTriggerKey) { BringIntoViewRequester() }
    if (highlighted) {
        LaunchedEffect(scrollTriggerKey) {
            bringIntoView.bringIntoView()
        }
    }
    val modifier = Modifier
        .bringIntoViewRequester(bringIntoView)
        .let {
            if (highlighted) it.background(MiuixTheme.colorScheme.tertiaryContainer) else it
        }
    content(modifier)
}

@Composable
private fun FeatureSwitchRow(
    feature: Feature,
    checked: Boolean,
    editable: Boolean,
    scopeNote: String?,
    highlighted: Boolean,
    scrollTriggerKey: Any,
    onToggleFeature: (Feature, Boolean) -> Unit,
) {
    HighlightableRow(
        highlighted = highlighted,
        scrollTriggerKey = scrollTriggerKey,
    ) { modifier ->
        SuperSwitch(
            checked = checked,
            onCheckedChange = { enabled -> onToggleFeature(feature, enabled) },
            title = feature.title,
            summary = feature.description,
            bottomAction = if (scopeNote != null) {
                { ScopeWarningNote(scopeNote) }
            } else {
                null
            },
            modifier = modifier,
            enabled = editable,
        )
    }
}

@Composable
private fun StepSliderRow(
    persistedValue: Float,
    minValue: Float,
    maxValue: Float,
    steps: Int,
    enabled: Boolean,
    snapRaw: (Float) -> Float,
    formatTitle: (Float) -> String,
    description: String,
    scopeNote: String?,
    onCommit: (Float) -> Unit,
) {
    var previewValue by remember(persistedValue) { mutableFloatStateOf(persistedValue) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = formatTitle(previewValue),
            fontSize = MiuixTheme.textStyles.headline1.fontSize,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Slider(
            value = previewValue,
            onValueChange = { raw -> previewValue = raw },
            onValueChangeFinished = {
                val snapped = snapRaw(previewValue)
                previewValue = snapped
                onCommit(snapped)
            },
            valueRange = minValue..maxValue,
            steps = steps,
            enabled = enabled,
            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = description,
            style = MiuixTheme.textStyles.body2,
            color = if (enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
        if (scopeNote != null) {
            ScopeWarningNote(scopeNote)
        }
    }
}

@Composable
private fun ScopeWarningNote(scopeNote: String) {
    Text(
        text = scopeNote,
        style = MiuixTheme.textStyles.body2,
        color = colorResource(R.color.scope_warning_text),
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun AppPackageIcon(
    packageName: String,
    loadAppIcon: (String, Int) -> ImageBitmap,
    modifier: Modifier = Modifier,
) {
    val sizePx = with(LocalDensity.current) { 42.dp.roundToPx() }
    val bitmap = remember(packageName, sizePx) { loadAppIcon(packageName, sizePx) }
    Image(
        bitmap = bitmap,
        contentDescription = null,
        modifier = modifier.size(42.dp),
    )
}

@Composable
private fun CardDivider() {
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
}
