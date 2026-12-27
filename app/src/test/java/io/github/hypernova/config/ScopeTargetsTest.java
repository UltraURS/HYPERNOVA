// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.config;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScopeTargetsTest {
    @Test public void permissionCountdownAndInstallerHaveIndependentScopes() {
        assertEquals(Set.of("com.miui.securitycenter"),
            ScopeTargets.enabledPackages(feature -> feature == Feature.SKIP_PERMISSION_COUNTDOWN));
        assertEquals(Set.of("com.miui.packageinstaller"),
            ScopeTargets.enabledPackages(feature -> feature == Feature.PACKAGEINSTALLER_SKIP_RISK_CHECK));
    }

    @Test public void desktopEditorRequestsBothHosts() {
        assertEquals(Set.of("com.miui.home", "com.android.thememanager"),
            ScopeTargets.enabledPackages(feature -> feature == Feature.DESKTOP_ICONS));
    }

    @Test public void includesAllEnabledFeaturePackagesOnce() {
        Set<Feature> selected = Set.of(Feature.SCREENSHOT_MENU, Feature.BLUETOOTH_RECONNECT, Feature.TRAFFIC);
        assertEquals(Set.of("com.android.systemui", "com.android.settings", "com.miui.screenshot"),
            ScopeTargets.enabledPackages(selected::contains));
        assertTrue(ScopeTargets.enabledPackages(feature -> false).isEmpty());
    }

    @Test public void requestsOnlyMissingInstalledPackages() {
        Set<String> targets = Set.of("com.android.systemui", "com.miui.screenshot", "com.miui.home", "com.android.updater");
        assertEquals(List.of("com.miui.home", "com.miui.screenshot"),
            ScopeTargets.missing(targets, Set.of("com.android.systemui"),
                name -> !name.equals("com.android.updater")));
        assertTrue(ScopeTargets.missing(targets, targets, name -> true).isEmpty());
    }
}
