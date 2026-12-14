// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.packageinstaller;

import org.junit.Test;
import static org.junit.Assert.*;

public class PackageInstallerHookTest {
    private enum ObfuscatedStrategy {
        OBFUSCATED_FIRST,
        WHITELIST,
        OBFUSCATED_LAST
    }

    private enum StrategyWithoutWhitelist {
        RISK,
        SAFE
    }

    @Test public void resolvesWhitelistConstantByRuntimeEnumName() {
        assertSame(ObfuscatedStrategy.WHITELIST,
            PackageInstallerHook.resolveWhitelistStrategy(ObfuscatedStrategy.class));
    }

    @Test public void returnsNullWhenWhitelistIsMissingOrInputInvalid() {
        assertNull(PackageInstallerHook.resolveWhitelistStrategy(StrategyWithoutWhitelist.class));
        assertNull(PackageInstallerHook.resolveWhitelistStrategy(String.class));
        assertNull(PackageInstallerHook.resolveWhitelistStrategy(null));
    }
}
