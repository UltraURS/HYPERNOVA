// SPDX-License-Identifier: GPL-3.0-only
// Shared-configuration approach adapted from Connect Colours (UltraURS and contributors).
package io.github.hypernova.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hypernova.BuildConfig
import io.github.hypernova.HypernovaApp
import io.github.hypernova.ModuleStatus
import io.github.hypernova.R
import io.github.hypernova.compat.DeviceProfile
import io.github.hypernova.config.Feature
import io.github.hypernova.config.LegacyConfigMigration
import io.github.hypernova.config.ScopeTargets
import io.github.hypernova.feature.power.PowerSaveRule
import io.github.hypernova.feature.sidebar.CornerWheelModel
import io.github.hypernova.feature.sidebar.SidebarGesture
import io.github.hypernova.feature.update.OtaClientStatus
import io.github.libxposed.service.XposedService
import org.json.JSONException
import java.io.IOException

/** Module entry Activity backed by Miuix Compose UI and LSPosed remote preferences. */
class MainActivity : ComponentActivity() {
    private lateinit var app: HypernovaApp
    private var preferences: SharedPreferences? = null
    private val connectionChanged = Runnable { refreshConfiguration() }

    private var selectedTab by mutableIntStateOf(0)
    private var detailStack by mutableStateOf<List<DetailRoute>>(emptyList())
    private var highlightedFeatureKey by mutableStateOf<String?>(null)
    private var openedDirectlyFromIntent by mutableStateOf(false)
    private var searchQuery by mutableStateOf("")
    private var searchMode by mutableStateOf(FeatureSearchMode.NAME)
    private var frameworkApiState by mutableIntStateOf(0)
    private var configAvailableState by mutableStateOf(false)
    private var enabledCountState by mutableIntStateOf(0)
    private var syncScopesState by mutableStateOf(false)
    private var featureStates by mutableStateOf<Map<String, Boolean>>(emptyMap())
    private var sidebarHoldMillisState by mutableIntStateOf(SidebarGesture.DEFAULT_HOLD_MILLIS)
    private var powerSaveThresholdState by mutableIntStateOf(PowerSaveRule.DEFAULT_THRESHOLD)
    private var cornerWheelSpeedTenthsState by mutableIntStateOf(CornerWheelModel.DEFAULT_SPEED_TENTHS)
    private var otaStatusText by mutableStateOf("")
    private var noticeMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as HypernovaApp
        preferences = app.preferences()
        if (preferences == null && ModuleStatus.frameworkApi() > 0) {
            preferences = openLegacyConfiguration()
        }
        if (BuildConfig.LEGACY_CONFIG_MIGRATION) {
            backUpLegacyConfiguration()
        }
        restoreNavigationState(savedInstanceState, intent)
        syncUiFromPreferences()
        otaStatusText = OtaClientStatus.describe(this)

        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
                onDispose {}
            }

            HypernovaAppScreen(
                state = HypernovaUiState(
                    moduleVersion = getString(R.string.module_version),
                    frameworkApi = frameworkApiState,
                    deviceSupported = DeviceProfile.matchesBuild(),
                    configAvailable = configAvailableState,
                    editable = editable(),
                    canSyncScopes = editable() && app.preferences() != null,
                    enabledCount = enabledCountState,
                    syncScopes = syncScopesState,
                    featureStates = featureStates,
                    sidebarHoldMillis = sidebarHoldMillisState,
                    powerSaveThreshold = powerSaveThresholdState,
                    cornerWheelSpeedTenths = cornerWheelSpeedTenthsState,
                    otaStatusText = otaStatusText,
                    noticeMessage = noticeMessage,
                    selectedTab = selectedTab,
                    detailStack = detailStack,
                    highlightedFeatureKey = highlightedFeatureKey,
                    searchQuery = searchQuery,
                    searchMode = searchMode,
                    deviceModel = Build.MODEL,
                    androidRelease = Build.VERSION.RELEASE,
                    sdkInt = Build.VERSION.SDK_INT,
                ),
                loadAppIcon = ::loadIconBitmap,
                loadModuleIcon = ::loadModuleIconBitmap,
                onSelectTab = { tab -> selectedTab = tab },
                onSearchQueryChange = { query -> searchQuery = query },
                onSearchModeChange = { mode -> searchMode = mode },
                onOpenPackage = { pkg, featureKey ->
                    openedDirectlyFromIntent = false
                    highlightedFeatureKey = featureKey
                    noticeMessage = null
                    detailStack = listOf(DetailRoute.Package(pkg))
                },
                onOpenSubmenu = { submenu, featureKey, push ->
                    openedDirectlyFromIntent = false
                    highlightedFeatureKey = featureKey
                    noticeMessage = null
                    val route = DetailRoute.Submenu(submenu)
                    detailStack = if (push) detailStack + route else listOf(route)
                },
                onBackFromDetail = {
                    if (openedDirectlyFromIntent && detailStack.size <= 1) {
                        finish()
                    } else if (detailStack.isNotEmpty()) {
                        detailStack = detailStack.dropLast(1)
                        if (detailStack.isEmpty()) {
                            highlightedFeatureKey = null
                        }
                        noticeMessage = null
                    }
                },
                onToggleSyncScopes = { enabled ->
                    saveBoolean(ScopeTargets.SYNC_KEY, enabled) { saved ->
                        if (saved) {
                            app.requestScopes(
                                ScopeTargets.enabledPackages { feature ->
                                    preferences?.getBoolean(feature.key, false) == true
                                },
                            )
                        } else {
                            app.forgetScopeRequest()
                        }
                    }
                },
                onToggleFeature = { feature, enabled ->
                    saveBoolean(feature.key, enabled) { saved ->
                        if (saved) app.requestScopes(feature.packages)
                    }
                },
                onSaveSidebarHold = { millis ->
                    val clamped = SidebarGesture.clampHoldMillis(millis)
                    saveThresholdInt(SidebarGesture.HOLD_KEY, clamped)
                },
                onSavePowerSaveThreshold = { threshold ->
                    val clamped = PowerSaveRule.clampThreshold(threshold)
                    saveThresholdInt(PowerSaveRule.THRESHOLD_KEY, clamped)
                },
                onSaveCornerWheelSpeed = { tenths ->
                    val clamped = CornerWheelModel.clampSpeedTenths(tenths)
                    saveThresholdInt(CornerWheelModel.SPEED_KEY, clamped)
                },
                onOpenCornerFavorites = {
                    startActivity(Intent(this, CornerFavoritesActivity::class.java))
                },
                onOpenRepository = ::openRepository,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        restoreNavigationState(null, intent)
    }

    override fun onStart() {
        super.onStart()
        app.addConnectionListener(connectionChanged)
        refreshConfiguration()
    }

    override fun onStop() {
        app.removeConnectionListener(connectionChanged)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, selectedTab)
        outState.putStringArrayList(
            STATE_DETAIL_STACK,
            ArrayList(detailStack.map { it.encode() }),
        )
        outState.putString(STATE_HIGHLIGHT_FEATURE, highlightedFeatureKey)
        outState.putString(STATE_SEARCH_QUERY, searchQuery)
        outState.putString(STATE_SEARCH_MODE, searchMode.name)
    }

    private fun restoreNavigationState(savedInstanceState: Bundle?, launchIntent: Intent?) {
        val intentSubmenu = launchIntent?.getStringExtra(SUBMENU_PAGE)?.let { FeatureSubmenu.byId(it) }
        val intentPackage = launchIntent?.getStringExtra(PACKAGE_PAGE)
        val intentHighlight = launchIntent?.getStringExtra(FEATURE_ROW)
        if (savedInstanceState == null && (intentSubmenu != null || intentPackage != null)) {
            detailStack = if (intentSubmenu != null) {
                listOf(DetailRoute.Submenu(intentSubmenu))
            } else {
                listOf(DetailRoute.Package(intentPackage!!))
            }
            highlightedFeatureKey = intentHighlight
            openedDirectlyFromIntent = true
            selectedTab = 1
            return
        }
        if (savedInstanceState != null) {
            selectedTab = savedInstanceState.getInt(STATE_TAB, 0).coerceIn(0, 2)
            val rawStack = savedInstanceState.getStringArrayList(STATE_DETAIL_STACK).orEmpty()
            detailStack = rawStack.mapNotNull { DetailRoute.decode(it) }
            highlightedFeatureKey = savedInstanceState.getString(STATE_HIGHLIGHT_FEATURE)
            searchQuery = savedInstanceState.getString(STATE_SEARCH_QUERY).orEmpty()
            searchMode = savedInstanceState.getString(STATE_SEARCH_MODE)
                ?.let { name -> runCatching { FeatureSearchMode.valueOf(name) }.getOrNull() }
                ?: FeatureSearchMode.NAME
        }
    }

    private fun refreshConfiguration() {
        val previous = preferences
        preferences = app.preferences()
        if (preferences == null && previous != null && ModuleStatus.frameworkApi() > 0) {
            preferences = previous
        }
        if (preferences == null && ModuleStatus.frameworkApi() > 0) {
            preferences = openLegacyConfiguration()
        }
        otaStatusText = OtaClientStatus.describe(this)
        syncUiFromPreferences()
    }

    private fun frameworkApi(): Int = maxOf(app.frameworkApi(), ModuleStatus.frameworkApi())

    private fun editable(): Boolean =
        preferences != null && frameworkApi() > 0 && DeviceProfile.matchesBuild()

    private fun syncUiFromPreferences() {
        val prefs = preferences
        frameworkApiState = frameworkApi()
        configAvailableState = prefs != null
        val states = LinkedHashMap<String, Boolean>(Feature.entries.size)
        var enabled = 0
        for (feature in Feature.entries) {
            val value = prefs?.getBoolean(feature.key, false) == true
            states[feature.key] = value
            if (value) enabled++
        }
        featureStates = states
        enabledCountState = enabled
        syncScopesState = prefs?.getBoolean(ScopeTargets.SYNC_KEY, false) == true
        sidebarHoldMillisState = SidebarGesture.clampHoldMillis(
            prefs?.getInt(SidebarGesture.HOLD_KEY, SidebarGesture.DEFAULT_HOLD_MILLIS)
                ?: SidebarGesture.DEFAULT_HOLD_MILLIS,
        )
        powerSaveThresholdState = PowerSaveRule.clampThreshold(
            prefs?.getInt(PowerSaveRule.THRESHOLD_KEY, PowerSaveRule.DEFAULT_THRESHOLD)
                ?: PowerSaveRule.DEFAULT_THRESHOLD,
        )
        cornerWheelSpeedTenthsState = CornerWheelModel.clampSpeedTenths(
            prefs?.getInt(CornerWheelModel.SPEED_KEY, CornerWheelModel.DEFAULT_SPEED_TENTHS)
                ?: CornerWheelModel.DEFAULT_SPEED_TENTHS,
        )
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("WorldReadableFiles")
    private fun openLegacyConfiguration(): SharedPreferences? =
        try {
            val legacy = getSharedPreferences(Feature.PREFS, Context.MODE_WORLD_READABLE)
            if (!BuildConfig.LEGACY_CONFIG_MIGRATION &&
                legacy.getInt(Feature.SCHEMA, 0) != 1 &&
                !legacy.edit().putInt(Feature.SCHEMA, 1).commit()
            ) {
                null
            } else {
                legacy
            }
        } catch (_: SecurityException) {
            null
        }

    private fun backUpLegacyConfiguration() {
        val prefs = preferences
        val result = if (prefs == null || prefs.getInt(Feature.SCHEMA, 0) != 1) {
            "读取旧配置失败。请确认 LSPosed 已激活 HYPERNOVA 后重新打开"
        } else {
            try {
                LegacyConfigMigration.save(this, prefs)
                "已备份原有开关和阈值，可以覆盖安装新版"
            } catch (_: IOException) {
                "备份旧配置失败"
            } catch (_: JSONException) {
                "备份旧配置失败"
            }
        }
        Toast.makeText(this, result, Toast.LENGTH_LONG).show()
    }

    private fun saveBoolean(key: String, enabled: Boolean, onSaved: (Boolean) -> Unit) {
        if (!editable()) return
        val editor = preferences?.edit()?.putBoolean(key, enabled)
        if (editor != null && commit(editor)) {
            syncUiFromPreferences()
            noticeMessage = "已保存，请重启手机生效。"
            onSaved(enabled)
        } else {
            handleSaveFailed()
        }
    }

    private fun saveThresholdInt(key: String, value: Int) {
        if (!editable()) return
        val editor = preferences?.edit()?.putInt(key, value)
        if (editor != null && commit(editor)) {
            syncUiFromPreferences()
            noticeMessage = "触发阈值已保存，请重启手机生效。"
        } else {
            handleSaveFailed()
        }
    }

    private fun commit(update: SharedPreferences.Editor): Boolean =
        try {
            update.commit()
        } catch (_: XposedService.ServiceException) {
            false
        }

    private fun handleSaveFailed() {
        preferences = null
        noticeMessage = null
        syncUiFromPreferences()
        Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_LONG).show()
    }

    private fun openRepository() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY_URL))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        // Resolve a generic web address so a GitHub App Link cannot take over.
        link.selector = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(link)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "未找到可打开链接的浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadIconBitmap(packageName: String, sizePx: Int): ImageBitmap {
        val drawable = try {
            packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            packageManager.defaultActivityIcon
        }
        return drawableToImageBitmap(drawable, sizePx)
    }

    private fun loadModuleIconBitmap(sizePx: Int): ImageBitmap {
        val drawable = getDrawable(R.mipmap.ic_hypernova) ?: packageManager.defaultActivityIcon
        return drawableToImageBitmap(drawable, sizePx)
    }

    private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap {
        val targetSize = sizePx.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, targetSize, targetSize)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }

    companion object {
        private const val PACKAGE_PAGE = "package_page"
        private const val SUBMENU_PAGE = "submenu_page"
        private const val FEATURE_ROW = "feature_row"
        private const val STATE_TAB = "state_tab"
        private const val STATE_DETAIL_STACK = "state_detail_stack"
        private const val STATE_HIGHLIGHT_FEATURE = "state_highlight_feature"
        private const val STATE_SEARCH_QUERY = "state_search_query"
        private const val STATE_SEARCH_MODE = "state_search_mode"
        const val REPOSITORY_URL = "https://github.com/UltraURS/HYPERNOVA"
    }
}
