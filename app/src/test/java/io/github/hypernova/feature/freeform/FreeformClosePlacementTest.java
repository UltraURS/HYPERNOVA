// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.freeform;

import org.junit.Test;
import static org.junit.Assert.*;

public class FreeformClosePlacementTest {
    @Test public void alignsWithDotsAndKeepsCircumscribedHitCircleCentered() {
        var p = FreeformClosePlacement.at(800, 1200, 3, 1, 36);
        assertNotNull(p);
        assertEquals(36, p.y() + p.size() / 2f, 0.001f);
        assertEquals(p.y(), 800 - p.x() - p.size(), 0.001f);
        assertEquals(22, p.visualSize());
        assertEquals(32, p.size());
    }
    @Test public void visualTargetSizeAndHitCircleSurviveScaling() {
        for (float scale : new float[]{0.5f, 0.7f, 1, 1.2f}) {
            var p = FreeformClosePlacement.at(1200, 1800, 3, scale, 48);
            assertNotNull(p);
            assertEquals(22.44f, p.visualSize() * scale, 1);
            assertEquals(31.73f, p.size() * scale, 1.5f);
            assertEquals(48, p.y() + p.size() / 2f, 0.001f);
            assertEquals(p.y(), 1200 - p.x() - p.size(), 0.001f);
        }
    }
    @Test public void followsChangedBoundsAndCaptionCenter() {
        var before = FreeformClosePlacement.at(800, 1200, 3, 1, 36);
        var after = FreeformClosePlacement.at(1000, 800, 3, 1, 56);
        assertEquals(36, before.y() + before.size() / 2f, 0.001f);
        assertEquals(56, after.y() + after.size() / 2f, 0.001f);
        assertEquals(after.y(), 1000 - after.x() - after.size(), 0.001f);
    }
    @Test public void oddPixelIconKeepsExactCenterAndCircularBounds() {
        var p = FreeformClosePlacement.at(800, 1200, 2.8f, 1, 33);
        assertNotNull(p); assertEquals(21, p.visualSize());
        assertEquals(30, p.size());
        assertEquals(33, p.y() + p.size() / 2f, 0.001f);
        assertEquals(p.y(), 800 - p.x() - p.size(), 0.001f);
        assertTrue(FreeformClosePlacement.isInsideCircle(15f, 15f, p.size()));
        assertTrue(FreeformClosePlacement.isInsideCircle(0.1f, 15f, p.size()));
        assertFalse(FreeformClosePlacement.isInsideCircle(1f, 1f, p.size()));
        assertFalse(FreeformClosePlacement.isInsideCircle(-1f, 15f, p.size()));
    }
    @Test public void invalidOrMiniatureGeometryDoesNotCreateAnInputWindow() {
        for (float scale : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY})
            assertNull(FreeformClosePlacement.at(800, 1200, 3, scale, 36));
        assertNull(FreeformClosePlacement.at(0, 1200, 3, 1, 36));
        assertNull(FreeformClosePlacement.at(60, 1200, 3, 1, 36));
        assertNull(FreeformClosePlacement.at(800, 50, 3, 1, 48));
        assertNull(FreeformClosePlacement.at(800, 1200, 3, 1, 5));
        assertNull(FreeformClosePlacement.at(800, 1200, 3, 1, 13));
        assertNull(FreeformClosePlacement.at(800, 1200, Float.NaN, 1, 36));
    }
}
