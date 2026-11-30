// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import io.github.hypernova.config.Feature;
import io.github.hypernova.feature.sidebar.SidebarGesture;
import org.junit.Test;
import static org.junit.Assert.*;

public class PackageCatalogTest {
    @Test public void catalogCoversEveryFeaturePackage() {
        for (Feature feature : Feature.values()) {
            for (String pkg : feature.packages) {
                assertNotNull("Missing target category for " + pkg, PackageCatalog.INSTANCE.find(pkg));
                assertTrue(PackageCatalog.INSTANCE.featuresFor(pkg).contains(feature));
            }
        }
    }

    @Test public void searchMatchesMultiPackageFeaturesOnceInCatalogOrder() {
        var results = PackageCatalog.INSTANCE.search("侧边栏", FeatureSearchMode.NAME);
        assertFalse(results.isEmpty());
        var gesture = results.stream().filter(item -> item.getFeature() == Feature.SIDEBAR_GESTURE).findFirst();
        assertTrue(gesture.isPresent());
        assertEquals("com.miui.home", gesture.get().getFirstPackage());
        assertEquals("系统桌面 · 手机管家", gesture.get().getAppsLabel());
    }

    @Test public void holdMillisSnapsToTenMillisecondStepsWithinBounds() {
        assertEquals(SidebarGesture.MIN_HOLD_MILLIS, PackageCatalog.INSTANCE.snapHoldMillis(10f));
        assertEquals(300, PackageCatalog.INSTANCE.snapHoldMillis(296f));
        assertEquals(310, PackageCatalog.INSTANCE.snapHoldMillis(305f));
        assertEquals(SidebarGesture.MAX_HOLD_MILLIS, PackageCatalog.INSTANCE.snapHoldMillis(999f));
        assertEquals("触发阈值 · 0.30 秒", PackageCatalog.INSTANCE.formatHoldTitle(300));
    }
}
