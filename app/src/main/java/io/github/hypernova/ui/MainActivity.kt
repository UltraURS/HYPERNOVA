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
    private var detailPackage by mutableStateOf<String?>(null)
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
                    otaStatusText = otaStatusText,
                    noticeMessage = noticeMessage,
                    selectedTab = selectedTab,
                    detailPackage = detailPackage,
                    highlightedFeatureKey = highlightedFeatureKey,
                    searchQuery = searchQuery,
                    searchMode = searchMode,
                    deviceModel = Build.MODEL,
                    androidRelease = Build.VERSION.RELEASE,
                    sdkInt = Build.VERSION.SDK_INT,
                ),
                loadAppIcon = { pkg, sizePx -> loadIconBitmap(pkg, sizePx) },
                loadModuleIcon = { sizePx -> loadModuleIconBitmap(sizePx) },
                onSelectTab = { selectedTab = it },
                onSearchQueryChange = { searchQuery = it },
                onSearchModeChange = { searchMode = it },
                onOpenPackage = { packageName, featureKey ->
                    highlightedFeatureKey = featureKey
                    noticeMessage = null
                    detailPackage = packageName
                },
                onBackFromDetail = {
                    if (openedDirectlyFromIntent) {
                        finish()
                    } else {
                        detailPackage = null
                        highlightedFeatureKey = null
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
                    val editor = preferences?.edit()?.putInt(SidebarGesture.HOLD_KEY, clamped)
                    if (editor != null && commit(editor)) {
                        sidebarHoldMillisState = clamped
                        noticeMessage = "触发阈值已保存，请重启手机生效。"
                    } else {
                        handleSaveFailed()
                    }
                },
                onOpenRepository = { openRepository() },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = intent.getStringExtra(PACKAGE_PAGE)
        if (PackageCatalog.find(requested) != null) {
            detailPackage = requested
            highlightedFeatureKey = intent.getStringExtra(FEATURE_ROW)
            openedDirectlyFromIntent = false
            noticeMessage = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB, selectedTab)
        outState.putString(STATE_DETAIL_PACKAGE, detailPackage)
        outState.putString(STATE_HIGHLIGHT_FEATURE, highlightedFeatureKey)
        outState.putString(STATE_SEARCH_QUERY, searchQuery)
        outState.putInt(STATE_SEARCH_MODE, searchMode.ordinal)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        app.addConnectionListener(connectionChanged)
        refreshConfiguration()
    }

    override fun onResume() {
        super.onResume()
        otaStatusText = OtaClientStatus.describe(this)
    }

    override fun onStop() {
        app.removeConnectionListener(connectionChanged)
        super.onStop()
    }

    private fun restoreNavigationState(state: Bundle?, launchIntent: Intent) {
        if (state != null) {
            selectedTab = state.getInt(STATE_TAB, 0).coerceIn(0, 2)
            detailPackage = state.getString(STATE_DETAIL_PACKAGE)?.takeIf { PackageCatalog.find(it) != null }
            highlightedFeatureKey = state.getString(STATE_HIGHLIGHT_FEATURE)
            searchQuery = state.getString(STATE_SEARCH_QUERY, "")
            val modeOrdinal = state.getInt(STATE_SEARCH_MODE, 0)
            searchMode = FeatureSearchMode.entries.getOrElse(modeOrdinal) { FeatureSearchMode.NAME }
        }
        val requestedPackage = launchIntent.getStringExtra(PACKAGE_PAGE)
        if (PackageCatalog.find(requestedPackage) != null) {
            selectedTab = 1
            detailPackage = requestedPackage
            highlightedFeatureKey = launchIntent.getStringExtra(FEATURE_ROW)
            openedDirectlyFromIntent = state == null
        }
    }

    private fun editable(): Boolean =
        preferences != null && frameworkApi() > 0 && DeviceProfile.matchesBuild()

    private fun frameworkApi(): Int =
        if (app.frameworkApi() > 0) app.frameworkApi() else ModuleStatus.frameworkApi()

    private fun refreshConfiguration() {
        val remote = app.preferences()
        if (remote == null && ModuleStatus.frameworkApi() > 0) {
            syncUiFromPreferences()
            return
        }
        if (preferences !== remote || frameworkApiState != frameworkApi()) {
            preferences = remote
        }
        syncUiFromPreferences()
    }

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
        private const val FEATURE_ROW = "feature_row"
        private const val STATE_TAB = "state_tab"
        private const val STATE_DETAIL_PACKAGE = "state_detail_package"
        private const val STATE_HIGHLIGHT_FEATURE = "state_highlight_feature"
        private const val STATE_SEARCH_QUERY = "state_search_query"
        private const val STATE_SEARCH_MODE = "state_search_mode"
        const val REPOSITORY_URL = "https://github.com/UltraURS/HYPERNOVA"
    }
}
