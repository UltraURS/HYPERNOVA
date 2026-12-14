// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.screenshot;

import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenshotTileHookTest {
    @Test public void centersPivotOnAnchorTileAndClampsWithinMenuCorners() {
        assertEquals(200f, ScreenshotTileHook.resolveMenuPivotX(150, 140, 20, 400, 40f), 0.01f);
        assertEquals(40f, ScreenshotTileHook.resolveMenuPivotX(0, 60, 20, 400, 40f), 0.01f);
        assertEquals(360f, ScreenshotTileHook.resolveMenuPivotX(380, 120, 20, 400, 40f), 0.01f);
    }

    @Test public void anchorsVerticalPivotToEdgeFacingTile() {
        assertEquals(0f, ScreenshotTileHook.resolveMenuPivotY(200, 120, 336, 300), 0.01f);
        assertEquals(300f, ScreenshotTileHook.resolveMenuPivotY(700, 120, 384, 300), 0.01f);
    }

    @Test public void clampsShadowPaddingInsideDisplayBounds() {
        assertArrayEquals(new int[]{8, 24, 32, 40},
            ScreenshotTileHook.resolveShadowPadding(8, 200, 384, 300, 1080, 2400, 32, 24, 40));
        assertArrayEquals(new int[]{32, 0, 10, 15},
            ScreenshotTileHook.resolveShadowPadding(686, 0, 384, 300, 1080, 315, 32, 24, 40));
        assertArrayEquals(new int[]{0, 0, 0, 0},
            ScreenshotTileHook.resolveShadowPadding(-10, -5, 1100, 300, 1080, 280, 32, 24, 40));
    }
}
