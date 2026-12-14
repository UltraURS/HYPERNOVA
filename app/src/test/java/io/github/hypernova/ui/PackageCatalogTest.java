// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import io.github.hypernova.config.Feature;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class PackageCatalogTest {
    @Test
    public void submenusAppearBeforeStandaloneFeatures() {
        List<FeatureSubmenu> systemUiSubmenus = PackageCatalog.INSTANCE.topLevelSubmenusFor("com.android.systemui");
        assertTrue(systemUiSubmenus.contains(FeatureSubmenu.NOTIFICATIONS_AND_CONTROL_CENTER));
        assertTrue(systemUiSubmenus.contains(FeatureSubmenu.SIDEBAR_AND_FREEFORM));
        assertTrue(systemUiSubmenus.contains(FeatureSubmenu.BLUETOOTH_RECONNECT));
        List<Feature> systemUiStandalone = PackageCatalog.INSTANCE.standaloneFeaturesFor("com.android.systemui");
        assertTrue(systemUiStandalone.isEmpty());

        List<FeatureSubmenu> settingsSubmenus = PackageCatalog.INSTANCE.topLevelSubmenusFor("com.android.settings");
        assertEquals(List.of(FeatureSubmenu.BLUETOOTH_RECONNECT), settingsSubmenus);
        List<Feature> settingsStandalone = PackageCatalog.INSTANCE.standaloneFeaturesFor("com.android.settings");
        assertTrue(settingsStandalone.contains(Feature.OTA_ENTRY));
        assertTrue(settingsStandalone.contains(Feature.RESET_ENTRY));
        assertFalse(settingsStandalone.contains(Feature.BLUETOOTH_RECONNECT));
    }

    @Test
    public void searchIncludesSubmenuBreadcrumb() {
        List<FeatureSearchResult> results = PackageCatalog.INSTANCE.search("底角斜划", FeatureSearchMode.NAME);
        assertFalse(results.isEmpty());
        FeatureSearchResult first = results.get(0);
        assertEquals(Feature.CORNER_WHEEL, first.getFeature());
        assertEquals(FeatureSubmenu.CORNER_WHEEL_GROUP, first.getSubmenu());
        assertTrue(first.getSubtitle().contains("侧边栏与小窗 · 底角斜划"));
    }

    @Test
    public void sliderSnapClampsAllThresholds() {
        assertEquals(300, PackageCatalog.INSTANCE.snapHoldMillis(296f));
        assertEquals(100, PackageCatalog.INSTANCE.snapHoldMillis(40f));
        assertEquals(500, PackageCatalog.INSTANCE.snapHoldMillis(900f));
        assertEquals(20, PackageCatalog.INSTANCE.snapPowerSaveThreshold(10f));
        assertEquals(80, PackageCatalog.INSTANCE.snapPowerSaveThreshold(95f));
        assertEquals(1, PackageCatalog.INSTANCE.snapCornerWheelSpeedTenths(0f));
        assertEquals(20, PackageCatalog.INSTANCE.snapCornerWheelSpeedTenths(25f));
    }
}
