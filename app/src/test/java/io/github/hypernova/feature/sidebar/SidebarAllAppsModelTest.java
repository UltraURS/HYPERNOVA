// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.sidebar;

import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppItem;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppKey;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ButtonIcon;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.LayoutSections;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.Mode;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.PinnedSet;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.ShortcutItem;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class SidebarAllAppsModelTest {
    @Test public void stateMachineFollowsExactCyclicTransitionsWithAndWithoutToolbox() {
        // Without toolbox: PURE_SIDEBAR <-> ALL_APPS.
        Mode mode = SidebarAllAppsModel.initialMode(false);
        assertEquals(Mode.PURE_SIDEBAR, mode);
        assertEquals(ButtonIcon.ALL_APPS, SidebarAllAppsModel.buttonIconFor(mode, false));

        mode = SidebarAllAppsModel.nextMode(mode, false);
        assertEquals(Mode.ALL_APPS, mode);
        assertEquals(ButtonIcon.COLLAPSE, SidebarAllAppsModel.buttonIconFor(mode, false));

        mode = SidebarAllAppsModel.nextMode(mode, false);
        assertEquals(Mode.PURE_SIDEBAR, mode);
        assertEquals(ButtonIcon.ALL_APPS, SidebarAllAppsModel.buttonIconFor(mode, false));

        // With toolbox: TOOLBOX -> ALL_APPS -> PURE_SIDEBAR -> TOOLBOX.
        Mode box = SidebarAllAppsModel.initialMode(true);
        assertEquals(Mode.TOOLBOX, box);
        assertEquals(ButtonIcon.ALL_APPS, SidebarAllAppsModel.buttonIconFor(box, true));

        box = SidebarAllAppsModel.nextMode(box, true);
        assertEquals(Mode.ALL_APPS, box);
        assertEquals(ButtonIcon.COLLAPSE, SidebarAllAppsModel.buttonIconFor(box, true));

        box = SidebarAllAppsModel.nextMode(box, true);
        assertEquals(Mode.PURE_SIDEBAR, box);
        assertEquals(ButtonIcon.TOOLBOX, SidebarAllAppsModel.buttonIconFor(box, true));

        box = SidebarAllAppsModel.nextMode(box, true);
        assertEquals(Mode.TOOLBOX, box);
        assertEquals(ButtonIcon.ALL_APPS, SidebarAllAppsModel.buttonIconFor(box, true));
    }

    @Test public void excludesPinnedCommonAppsIncludingDualAppUserAndPinnedShortcuts() {
        PinnedSet pinned = SidebarAllAppsModel.parsePinnedEntries(Arrays.asList(
            "com.tencent.mm,,10123",
            "com.tencent.mobileqq,,99910200",
            "{\"id\":\"131\",\"packageName\":\"com.eg.android.AlipayGphone\",\"title\":\"付款码\"}"
        ));

        assertTrue(pinned.isAppPinned("com.tencent.mm", 0));
        assertFalse(pinned.isAppPinned("com.tencent.mm", 999));
        assertTrue(pinned.isAppPinned("com.tencent.mobileqq", 999));
        assertFalse(pinned.isAppPinned("com.tencent.mobileqq", 0));
        assertTrue(pinned.isShortcutPinned("131", "com.eg.android.AlipayGphone", "付款码"));
        assertFalse(pinned.isShortcutPinned("132", "com.eg.android.AlipayGphone", "扫一扫"));
    }

    @Test public void cachedSearchPreservesOrderAcrossRecommendationsAndClearing() {
        AppItem recent = new AppItem("demo.beta", ".Main", "Beta", 101, 0);
        AppItem other = new AppItem("demo.alpha", ".Main", "Alpha", 102, 0);
        AppItem hidden = new AppItem("demo.fixed", ".Main", "Fixed", 103, 0);
        ShortcutItem shortcut = new ShortcutItem("1", "扫码", "demo.scan", "", null);
        LayoutSections browse = SidebarAllAppsModel.buildSections(
            List.of(recent, other, hidden, other), List.of(recent.key()), List.of(shortcut),
            SidebarAllAppsModel.parsePinnedEntries(List.of("demo.fixed,,103")), "");
        LayoutSections results = browse.filter("  DEMO  ");
        assertEquals(List.of(other, recent), results.allApps);
        assertEquals(List.of(shortcut), results.quickFunctions);
        assertTrue(results.recommendedApps.isEmpty());
        assertTrue(browse.filter("fixed").isEmpty());
        assertEquals(List.of(shortcut), browse.filter("码").quickFunctions);
        assertSame(browse, browse.filter("  "));
        assertEquals(List.of(recent), browse.recommendedApps);
        assertEquals(List.of(other), browse.allApps);
    }

    @Test public void placesRecentUnpinnedInRecommendedAndSortsRemainderByName() {
        PinnedSet pinned = SidebarAllAppsModel.parsePinnedEntries(List.of("com.pinned.app,,1001"));
        List<AppItem> apps = Arrays.asList(
            new AppItem("com.pinned.app", ".Main", "Pinned App", 1001, 0),
            new AppItem("com.z.app", ".Main", "Zeta", 1002, 0),
            new AppItem("com.b.app", ".Main", "Beta", 1003, 0),
            new AppItem("com.a.app", ".Main", "Alpha", 1004, 0),
            new AppItem("com.recent.one", ".Main", "抖音", 1005, 0),
            new AppItem("com.recent.two", ".Main", "酷安", 1006, 0)
        );
        List<AppKey> recent = Arrays.asList(
            new AppKey("com.pinned.app", 0), // must be excluded even if most recent!
            new AppKey("com.recent.two", 0),
            new AppKey("com.recent.one", 0)
        );
        List<ShortcutItem> shortcuts = Arrays.asList(
            new ShortcutItem("201", "新建笔记", "com.miui.notes", "", null),
            new ShortcutItem("202", "扫一扫", "com.tencent.mm", "", null)
        );

        LayoutSections browse = SidebarAllAppsModel.buildSections(apps, recent, shortcuts, pinned, "");
        assertFalse(browse.searching);
        assertEquals(2, browse.recommendedApps.size());
        assertEquals("com.recent.two", browse.recommendedApps.get(0).packageName);
        assertEquals("com.recent.one", browse.recommendedApps.get(1).packageName);
        assertEquals(2, browse.quickFunctions.size());
        assertEquals(3, browse.allApps.size());
        assertEquals("Alpha", browse.allApps.get(0).label);
        assertEquals("Beta", browse.allApps.get(1).label);
        assertEquals("Zeta", browse.allApps.get(2).label);

        // Search filters across ALL unpinned apps (including recent) and shortcuts without duplicating pinned.
        LayoutSections search = SidebarAllAppsModel.buildSections(apps, recent, shortcuts, pinned, "酷");
        assertTrue(search.searching);
        assertTrue(search.recommendedApps.isEmpty());
        assertTrue(search.quickFunctions.isEmpty());
        assertEquals(1, search.allApps.size());
        assertEquals("酷安", search.allApps.get(0).label);

        LayoutSections pinnedSearch = SidebarAllAppsModel.buildSections(apps, recent, shortcuts, pinned, "Pinned");
        assertTrue(pinnedSearch.allApps.isEmpty());
    }
}
