// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import io.github.hypernova.config.Feature;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class FeatureSubmenuTest {
    @Test public void marketNavigationAndCleaningShareOnlyMarketScope() {
        FeatureSubmenu menu = FeatureSubmenu.MARKET_NAVIGATION;
        assertEquals("应用商店", FeatureSubmenu.category("com.xiaomi.market")[0]);
        assertEquals(Set.of("com.xiaomi.market"), menu.packages);
        assertEquals(5, menu.features.size());
        for (Feature tab : menu.features) assertSame(menu, FeatureSubmenu.topLevelOf(tab));
        for (Feature feature : Set.of(Feature.MARKET_DETAIL, Feature.MARKET_ADS, Feature.MARKET_SEARCH,
                Feature.MARKET_SEARCH_RECS, Feature.MARKET_INSTALL_RECS,
                Feature.MARKET_SECOND_FLOOR, Feature.MARKET_DOWNLOAD_RECS,
                Feature.MARKET_UPDATE_RECS, Feature.MARKET_UPDATE_ALL)) {
            assertNull(FeatureSubmenu.of(feature));
            assertEquals(menu.packages, feature.packages);
        }
    }

    @Test public void sidebarAndFreeformSpansThreeScopesAndMarksEveryOption() {
        FeatureSubmenu submenu = FeatureSubmenu.SIDEBAR_AND_FREEFORM;
        assertEquals("侧边栏与小窗", submenu.title);
        assertEquals(Set.of("com.android.systemui", "com.miui.home", "com.miui.securitycenter"), submenu.packages);
        assertTrue(submenu.spansMultipleScopes());
        assertEquals("需勾选系统桌面、手机管家作用域", submenu.scopeNote(Feature.SIDEBAR_GESTURE));
        assertEquals("需勾选手机管家作用域", submenu.scopeNote(Feature.SIDEBAR_HIDE_TRIGGER));
        assertEquals("需勾选手机管家作用域", submenu.scopeNote(Feature.SIDEBAR_SWIPE_CLOSE));
        assertEquals("需勾选手机管家作用域", submenu.scopeNote(Feature.SIDEBAR_EXPAND));
        assertEquals("需勾选系统界面作用域", submenu.scopeNote(Feature.FREEFORM_CLOSE));
        assertEquals(java.util.List.of(FeatureSubmenu.CORNER_WHEEL_GROUP), submenu.children());
    }

    @Test public void cornerWheelNestedSubmenuMarksHomeScopeNote() {
        FeatureSubmenu corner = FeatureSubmenu.CORNER_WHEEL_GROUP;
        assertEquals("底角斜划", corner.title);
        assertSame(FeatureSubmenu.SIDEBAR_AND_FREEFORM, corner.parent());
        assertSame(FeatureSubmenu.SIDEBAR_AND_FREEFORM, FeatureSubmenu.topLevelOf(Feature.CORNER_WHEEL));
        assertSame(FeatureSubmenu.SIDEBAR_AND_FREEFORM, FeatureSubmenu.topLevelOf(Feature.CORNER_WHEEL_LANDSCAPE));
        assertSame(corner, FeatureSubmenu.of(Feature.CORNER_WHEEL));
        assertSame(corner, FeatureSubmenu.of(Feature.CORNER_WHEEL_LANDSCAPE));
        assertEquals("侧边栏与小窗 · 底角斜划", corner.breadcrumbTitle());
        assertTrue(corner.spansMultipleScopes());
        assertEquals("需勾选系统桌面作用域", corner.scopeNote(Feature.CORNER_WHEEL));
        assertEquals("需勾选系统桌面作用域", corner.scopeNote(Feature.CORNER_WHEEL_LANDSCAPE));
        assertTrue(FeatureSubmenu.SIDEBAR_AND_FREEFORM.containsFeatureKey(Feature.CORNER_WHEEL.key));
        assertTrue(FeatureSubmenu.SIDEBAR_AND_FREEFORM.containsFeatureKey(Feature.CORNER_WHEEL_LANDSCAPE.key));
    }

    @Test public void bluetoothReconnectSpansTwoScopesAndMarksAllContainedOptions() {
        FeatureSubmenu submenu = FeatureSubmenu.BLUETOOTH_RECONNECT;
        assertEquals("蓝牙自动重连", submenu.title);
        assertEquals(Set.of("com.android.settings", "com.android.systemui"), submenu.packages);
        assertTrue(submenu.spansMultipleScopes());
        assertEquals("需勾选设置、系统界面作用域", submenu.scopeNote(Feature.BLUETOOTH_RECONNECT));
        assertEquals("需勾选系统界面作用域", submenu.scopeNote(Feature.BLUETOOTH_PROMPTS));
    }

    @Test public void autoPowerSaveStaysSingleScopeWithoutCrossScopeWarning() {
        FeatureSubmenu submenu = FeatureSubmenu.AUTO_POWER_SAVE;
        assertEquals("自动省电", submenu.title);
        assertEquals(Set.of("com.miui.securitycenter"), submenu.packages);
        assertFalse(submenu.spansMultipleScopes());
        assertNull(submenu.scopeNote(Feature.AUTO_POWER_SAVE));
    }

    @Test public void chargeControlStaysSingleScopeWithoutCrossScopeWarning() {
        FeatureSubmenu submenu = FeatureSubmenu.CHARGE_CONTROL;
        assertEquals("控制充电", submenu.title);
        assertEquals(Set.of("com.miui.securitycenter"), submenu.packages);
        assertFalse(submenu.spansMultipleScopes());
        assertNull(submenu.scopeNote(Feature.CHARGE_CONTROL));
    }

    @Test public void notificationsAndControlCenterSpansTwoScopesAndMarksAllOptions() {
        FeatureSubmenu submenu = FeatureSubmenu.NOTIFICATIONS_AND_CONTROL_CENTER;
        assertEquals("通知与控制中心", submenu.title);
        assertEquals(Set.of("com.android.systemui", "com.miui.screenshot"), submenu.packages);
        assertTrue(submenu.spansMultipleScopes());
        assertEquals("需勾选系统界面作用域", submenu.scopeNote(Feature.TRAFFIC));
        assertEquals("需勾选系统界面作用域", submenu.scopeNote(Feature.NOTIFICATION_CONTROLS));
        assertEquals("需勾选系统界面作用域", submenu.scopeNote(Feature.NOTIFICATION_CLEAR_ALL));
        assertEquals("需勾选系统界面、截屏作用域", submenu.scopeNote(Feature.SCREENSHOT_MENU));
    }

    @Test public void mapsFeaturesAndIdsConsistentlyWithoutStealingUnrelatedFeatures() {
        assertSame(FeatureSubmenu.NOTIFICATIONS_AND_CONTROL_CENTER, FeatureSubmenu.of(Feature.TRAFFIC));
        assertSame(FeatureSubmenu.NOTIFICATIONS_AND_CONTROL_CENTER, FeatureSubmenu.of(Feature.SCREENSHOT_MENU));
        assertSame(FeatureSubmenu.SIDEBAR_AND_FREEFORM, FeatureSubmenu.of(Feature.FREEFORM_CLOSE));
        assertSame(FeatureSubmenu.SIDEBAR_AND_FREEFORM, FeatureSubmenu.of(Feature.SIDEBAR_EXPAND));
        assertSame(FeatureSubmenu.BLUETOOTH_RECONNECT, FeatureSubmenu.of(Feature.BLUETOOTH_PROMPTS));
        assertSame(FeatureSubmenu.AUTO_POWER_SAVE, FeatureSubmenu.of(Feature.AUTO_POWER_SAVE));
        assertSame(FeatureSubmenu.CHARGE_CONTROL, FeatureSubmenu.of(Feature.CHARGE_CONTROL));
        assertNull(FeatureSubmenu.of(Feature.CALENDAR_ADS));
        assertNull(FeatureSubmenu.of(Feature.OTA_ENTRY));
        assertNull(FeatureSubmenu.of(Feature.PACKAGEINSTALLER_SKIP_RISK_CHECK));
        assertNull(FeatureSubmenu.of(Feature.SKIP_PERMISSION_COUNTDOWN));
        for (FeatureSubmenu submenu : FeatureSubmenu.values()) {
            assertSame(submenu, FeatureSubmenu.byId(submenu.id));
        }
        assertNull(FeatureSubmenu.byId("unknown"));
    }
}
