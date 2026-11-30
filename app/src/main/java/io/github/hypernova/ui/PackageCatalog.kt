// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import io.github.hypernova.config.Feature
import io.github.hypernova.feature.sidebar.SidebarGesture
import java.util.Locale
import kotlin.math.roundToInt

/** Target application category displayed in module settings. */
data class PackageTarget(
    val label: String,
    val packageName: String,
)

/** Search result entry linking a matching feature to its display categories. */
data class FeatureSearchResult(
    val feature: Feature,
    val appsLabel: String,
    val firstPackage: String,
)

object PackageCatalog {
    val TARGETS: List<PackageTarget> = listOf(
        PackageTarget("设置", "com.android.settings"),
        PackageTarget("系统界面", "com.android.systemui"),
        PackageTarget("系统更新", "com.android.updater"),
        PackageTarget("系统桌面", "com.miui.home"),
        PackageTarget("手机管家", "com.miui.securitycenter"),
        PackageTarget("系统安全组件", "com.miui.guardprovider"),
        PackageTarget("日历", "com.android.calendar"),
        PackageTarget("天气", "com.miui.weather2"),
        PackageTarget("超级小爱", "com.miui.voiceassist"),
        PackageTarget("截屏", "com.miui.screenshot"),
        PackageTarget("小米运动健康", "com.mi.health"),
        PackageTarget("USIM 卡应用", "com.android.stk"),
        PackageTarget("SystemHelper", "com.mobiletools.systemhelper"),
        PackageTarget("RegService", "com.miui.dmregservice"),
        PackageTarget("Analytics", "com.miui.analytics"),
    )

    fun find(packageName: String?): PackageTarget? {
        if (packageName == null) return null
        return TARGETS.firstOrNull { it.packageName == packageName }
    }

    fun featuresFor(packageName: String): List<Feature> =
        Feature.entries.filter { it.packages.contains(packageName) }

    fun search(query: String, mode: FeatureSearchMode): List<FeatureSearchResult> {
        if (query.isBlank()) return emptyList()
        return Feature.entries.mapNotNull { feature ->
            if (!mode.matches(feature, query)) return@mapNotNull null
            val matchedTargets = TARGETS.filter { feature.packages.contains(it.packageName) }
            val first = matchedTargets.firstOrNull() ?: return@mapNotNull null
            FeatureSearchResult(
                feature = feature,
                appsLabel = matchedTargets.joinToString(" · ") { it.label },
                firstPackage = first.packageName,
            )
        }
    }

    fun snapHoldMillis(rawValue: Float): Int {
        val stepped = (rawValue / 10f).roundToInt() * 10
        return SidebarGesture.clampHoldMillis(stepped)
    }

    fun formatHoldTitle(millis: Int): String =
        String.format(Locale.ROOT, "触发阈值 · %.2f 秒", millis / 1000f)
}
