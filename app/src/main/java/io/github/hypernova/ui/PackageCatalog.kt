// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import io.github.hypernova.config.Feature
import io.github.hypernova.feature.power.PowerSaveRule
import io.github.hypernova.feature.sidebar.CornerWheelModel
import io.github.hypernova.feature.sidebar.SidebarGesture
import java.util.Locale
import kotlin.math.roundToInt

/** Target application category displayed in module settings. */
data class PackageTarget(
    val label: String,
    val packageName: String,
)

/** Search result entry linking a matching feature to its submenu breadcrumb and scopes. */
data class FeatureSearchResult(
    val feature: Feature,
    val submenu: FeatureSubmenu?,
    val subtitle: String,
    val firstPackage: String,
)

object PackageCatalog {
    val TARGETS: List<PackageTarget> = FeatureSubmenu.PACKAGES.map { pair ->
        PackageTarget(label = pair[0], packageName = pair[1])
    }

    fun find(packageName: String?): PackageTarget? {
        if (packageName == null) return null
        return TARGETS.firstOrNull { it.packageName == packageName }
    }

    fun topLevelSubmenusFor(packageName: String): List<FeatureSubmenu> {
        val seen = LinkedHashSet<FeatureSubmenu>()
        for (feature in Feature.entries) {
            if (feature.packages.contains(packageName)) {
                val submenu = FeatureSubmenu.topLevelOf(feature)
                if (submenu != null) seen.add(submenu)
            }
        }
        return seen.toList()
    }

    fun standaloneFeaturesFor(packageName: String): List<Feature> =
        Feature.entries.filter {
            it.packages.contains(packageName) && FeatureSubmenu.topLevelOf(it) == null
        }

    fun search(query: String, mode: FeatureSearchMode): List<FeatureSearchResult> {
        if (query.isBlank()) return emptyList()
        return Feature.entries.mapNotNull { feature ->
            if (!mode.matches(feature, query)) return@mapNotNull null
            val scopeNames = FeatureSubmenu.packageNames(feature.packages)
            if (scopeNames.isEmpty()) return@mapNotNull null
            val first = TARGETS.firstOrNull { feature.packages.contains(it.packageName) }
                ?: return@mapNotNull null
            val submenu = FeatureSubmenu.of(feature)
            val scopesJoined = scopeNames.joinToString(" · ")
            val subtitle = if (submenu != null) {
                "${submenu.breadcrumbTitle()} · $scopesJoined"
            } else {
                scopesJoined
            }
            FeatureSearchResult(
                feature = feature,
                submenu = submenu,
                subtitle = subtitle,
                firstPackage = first.packageName,
            )
        }
    }

    fun snapHoldMillis(rawValue: Float): Int {
        val stepped = (rawValue / 10f).roundToInt() * 10
        return SidebarGesture.clampHoldMillis(stepped)
    }

    fun snapPowerSaveThreshold(rawValue: Float): Int =
        PowerSaveRule.clampThreshold(rawValue.roundToInt())

    fun snapCornerWheelSpeedTenths(rawValue: Float): Int =
        CornerWheelModel.clampSpeedTenths(rawValue.roundToInt())

    fun formatHoldTitle(millis: Int): String =
        String.format(Locale.ROOT, "触发阈值 · %.2f 秒", millis / 1000f)

    fun formatPowerSaveTitle(threshold: Int): String =
        String.format(Locale.ROOT, "触发电量 · %d%%", threshold)

    fun formatCornerWheelSpeedTitle(speedTenths: Int): String =
        String.format(Locale.ROOT, "轮盘转速 · %.1fx", speedTenths / 10f)
}
