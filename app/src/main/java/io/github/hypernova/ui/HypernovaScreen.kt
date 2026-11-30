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
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import io.github.hypernova.R
import io.github.hypernova.config.Feature
import io.github.hypernova.feature.sidebar.SidebarGesture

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
    val otaStatusText: String,
    val noticeMessage: String?,
    val selectedTab: Int,
    val detailPackage: String?,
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
    onBackFromDetail: () -> Unit,
    onToggleSyncScopes: (Boolean) -> Unit,
    onToggleFeature: (Feature, Boolean) -> Unit,
    onSaveSidebarHold: (Int) -> Unit,
    onOpenRepository: () -> Unit,
) {
    val themeController = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
    MiuixTheme(controller = themeController) {
        val activeTarget = PackageCatalog.find(state.detailPackage)
        BackHandler(enabled = activeTarget != null) {
            onBackFromDetail()
        }

        AnimatedContent(
            targetState = activeTarget,
            transitionSpec = {
                if (targetState != null) {
                    (slideInHorizontally(animationSpec = tween(260)) { it } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(260)) { -it / 4 } + fadeOut(tween(160)))
                } else {
                    (slideInHorizontally(animationSpec = tween(260)) { -it / 4 } + fadeIn(tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(260)) { it } + fadeOut(tween(160)))
                }
            },
            label = "HypernovaNavigation",
        ) { target ->
            if (target == null) {
                MainTabsShell(
                    state = state,
                    loadAppIcon = loadAppIcon,
                    loadModuleIcon = loadModuleIcon,
                    onSelectTab = onSelectTab,
                    onSearchQueryChange = onSearchQueryChange,
                    onSearchModeChange = onSearchModeChange,
                    onOpenPackage = onOpenPackage,
                    onToggleSyncScopes = onToggleSyncScopes,
                    onOpenRepository = onOpenRepository,
                )
            } else {
                PackageDetailScreen(
                    target = target,
                    state = state,
                    loadAppIcon = loadAppIcon,
                    onBack = onBackFromDetail,
                    onToggleFeature = onToggleFeature,
                    onSaveSidebarHold = onSaveSidebarHold,
                )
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

    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = tabTitle,
                largeTitle = tabTitle,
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
            when (page) {
                0 -> HomeTab(
                    state = state,
                    contentPadding = contentPadding,
                    scrollBehavior = homeScrollBehavior,
                    onToggleSyncScopes = onToggleSyncScopes,
                )

                1 -> SettingsTab(
                    state = state,
                    contentPadding = contentPadding,
                    scrollBehavior = settingsScrollBehavior,
                    loadAppIcon = loadAppIcon,
                    onSearchQueryChange = onSearchQueryChange,
                    onSearchModeChange = onSearchModeChange,
                    onOpenPackage = onOpenPackage,
                )

                else -> AboutTab(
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

@Composable
private fun HomeTab(
    state: HypernovaUiState,
    contentPadding: PaddingValues,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    onToggleSyncScopes: (Boolean) -> Unit,
) {
    val active = state.frameworkApi > 0
    val ready = active && state.configAvailable && state.deviceSupported
    val dark = isSystemInDarkTheme()

    val statusBg = when {
        ready -> if (dark) Color(0xFF143326) else Color(0xFFDEF9E6)
        active -> if (dark) Color(0xFF3D2C14) else Color(0xFFFFF0D5)
        else -> MiuixTheme.colorScheme.surfaceContainer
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
                Card(modifier = Modifier.fillMaxWidth()) {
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
                Card(modifier = Modifier.fillMaxWidth()) {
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
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    loadAppIcon: (String, Int) -> ImageBitmap,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (FeatureSearchMode) -> Unit,
    onOpenPackage: (String, String?) -> Unit,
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
                                    summary = "${result.appsLabel}\n${result.feature.description}",
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onOpenPackage(result.firstPackage, result.feature.key)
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
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    loadModuleIcon: (Int) -> ImageBitmap,
    onOpenRepository: () -> Unit,
) {
    val iconSizePx = with(LocalDensity.current) { 96.dp.roundToPx() }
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        bitmap = moduleBitmap,
                        contentDescription = null,
                        modifier = Modifier
                            .size(96.dp)
                            .clip(RoundedCornerShape(24.dp)),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "HYPERNOVA",
                        style = MiuixTheme.textStyles.title2,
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
        }

        item {
            Column {
                SmallTitle(
                    text = "来源",
                    insideMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                )
                Card(modifier = Modifier.fillMaxWidth()) {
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
    onToggleFeature: (Feature, Boolean) -> Unit,
    onSaveSidebarHold: (Int) -> Unit,
) {
    val features = remember(target.packageName) { PackageCatalog.featuresFor(target.packageName) }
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

            if (features.isNotEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        features.forEachIndexed { index, feature ->
                            if (index > 0) CardDivider()
                            val highlighted = feature.key == state.highlightedFeatureKey
                            val bringIntoView = remember(feature.key) { BringIntoViewRequester() }
                            if (highlighted) {
                                LaunchedEffect(target.packageName, state.highlightedFeatureKey) {
                                    bringIntoView.bringIntoView()
                                }
                            }
                            val rowModifier = Modifier
                                .bringIntoViewRequester(bringIntoView)
                                .let {
                                    if (highlighted) it.background(MiuixTheme.colorScheme.tertiaryContainer) else it
                                }
                            SuperSwitch(
                                checked = state.featureStates[feature.key] == true,
                                onCheckedChange = { enabled -> onToggleFeature(feature, enabled) },
                                title = feature.title,
                                summary = feature.description,
                                modifier = rowModifier,
                                enabled = state.editable,
                            )
                            if (feature == Feature.SIDEBAR_GESTURE) {
                                CardDivider()
                                SidebarHoldSliderRow(
                                    persistedMillis = state.sidebarHoldMillis,
                                    enabled = state.editable,
                                    onCommit = onSaveSidebarHold,
                                )
                            }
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

            if (Feature.SIDEBAR_GESTURE.packages.contains(target.packageName)) {
                item {
                    Text(
                        text = "本功能同时需要系统桌面和手机管家作用域。请先在系统设置开启侧边栏，并允许当前应用显示；两处的开关与阈值共用同一份配置。",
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
private fun SidebarHoldSliderRow(
    persistedMillis: Int,
    enabled: Boolean,
    onCommit: (Int) -> Unit,
) {
    var previewMillis by remember(persistedMillis) { mutableFloatStateOf(persistedMillis.toFloat()) }
    val displayMillis = PackageCatalog.snapHoldMillis(previewMillis)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = PackageCatalog.formatHoldTitle(displayMillis),
            fontSize = MiuixTheme.textStyles.headline1.fontSize,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Slider(
            value = previewMillis,
            onValueChange = { raw -> previewMillis = raw },
            onValueChangeFinished = {
                val snapped = PackageCatalog.snapHoldMillis(previewMillis)
                previewMillis = snapped.toFloat()
                onCommit(snapped)
            },
            valueRange = SidebarGesture.MIN_HOLD_MILLIS.toFloat()..SidebarGesture.MAX_HOLD_MILLIS.toFloat(),
            steps = (SidebarGesture.MAX_HOLD_MILLIS - SidebarGesture.MIN_HOLD_MILLIS) / 10 - 1,
            enabled = enabled,
            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "从系统返回就绪震动开始计时。0.10～0.50 秒，默认 0.30 秒；到期再次震动并切换图标，松手打开，回划取消。",
            style = MiuixTheme.textStyles.body2,
            color = if (enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
    }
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
