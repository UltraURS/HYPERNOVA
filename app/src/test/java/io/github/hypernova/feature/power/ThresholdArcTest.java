// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ThresholdArcTest {
    @Test public void eitherMissingScopeDisablesBothAndEachSwitchOnlyControlsItsOwnHalf() {
        for (ThresholdArc side : ThresholdArc.values()) {
            assertFalse(side.enabled(List.of(), true, true));
            assertFalse(side.enabled(List.of("com.miui.home"), true, true));
            assertFalse(side.enabled(List.of("com.miui.securitycenter"), true, true));
            var both = List.of("com.miui.home", "com.miui.securitycenter");
            assertFalse(side.enabled(both, false, false));
            assertTrue(side.enabled(both, true, true));
            assertEquals(side == ThresholdArc.SAVER, side.enabled(both, true, false));
            assertEquals(side == ThresholdArc.CUTOFF, side.enabled(both, false, true));
        }
    }

    @Test public void insideAndOutsideDoNotStealLauncherGestures() {
        assertNull(ThresholdArc.hit(90, 90));
        assertNull(ThresholdArc.hit(90, 18));
        assertNull(ThresholdArc.hit(10, 10));
        assertNull(ThresholdArc.hit(125, 85));
        assertNull(ThresholdArc.hit(-1, 90));
        assertNull(ThresholdArc.hit(181, 90));
        assertNull(ThresholdArc.hit(60, -1));
        assertNull(ThresholdArc.hit(120, 181));
    }

    @Test public void lockCornerCannotSetTheSaverThreshold() {
        assertNull(ThresholdArc.hit(21, 21));
        assertNull(ThresholdArc.hit(12, 24));
        assertNull(ThresholdArc.hit(33, 33));
        assertSame(ThresholdArc.SAVER, ThresholdArc.hit(12, 34));
        assertSame(ThresholdArc.SAVER, ThresholdArc.hit(45, 34));
    }

    @Test public void verticalDragsCanStartAlongEitherOuterEdgeOutsideTheLock() {
        for (int y = 21; y <= 159; y++) {
            if (y >= 34) assertSame(ThresholdArc.SAVER, ThresholdArc.hit(12, y));
            assertSame(ThresholdArc.CUTOFF, ThresholdArc.hit(168, y));
            assertNull(ThresholdArc.hit(90, y));
        }
    }

    @Test public void eachThumbPositionRecoversItsOwnSideAndPercentage() {
        for (ThresholdArc arc : ThresholdArc.values()) {
            assertEquals(arc.max, arc.valueAt(-50));
            assertEquals(arc.min, arc.valueAt(250));
            double previousY = 180;
            for (int value = arc.min; value <= arc.max; value++) {
                double angle = Math.toRadians(arc.angle(value));
                float y = (float) (90 - 72 * Math.sin(angle));
                float x = (float) (90 + (arc == ThresholdArc.SAVER ? -72 : 72) * Math.cos(angle));
                assertTrue(y < previousY);
                assertSame(arc, ThresholdArc.hit(x, y));
                assertEquals(value, arc.valueAt(y));
                previousY = y;
            }
        }
    }
}
