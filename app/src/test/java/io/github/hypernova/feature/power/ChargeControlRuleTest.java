// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import org.junit.Test;
import static org.junit.Assert.*;

public class ChargeControlRuleTest {
    @Test
    public void disabledByDefaultNeverSuspends() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(false, 80, 90, 100, 2, true));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
    }

    @Test
    public void pluggedBelowThresholdSuspendsAtThresholdUntilPhysicalUnplug() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 50, 100, 1, true));
        assertSame(ChargeControlRule.SessionState.MONITORING, rule.state());
        assertFalse(rule.evaluate(true, 80, 79, 100, 1, true));
        assertTrue(rule.evaluate(true, 80, 80, 100, 1, true));
        assertSame(ChargeControlRule.SessionState.CUTOFF, rule.state());

        // Natural drain while still plugged in must NOT resume charging.
        assertTrue(rule.evaluate(true, 80, 79, 100, 1, true));
        assertTrue(rule.evaluate(true, 80, 75, 100, 1, true));

        // Physical unplug resets the session; replugging below threshold rearms.
        assertFalse(rule.evaluate(true, 80, 75, 100, 0, false));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
        assertFalse(rule.evaluate(true, 80, 75, 100, 2, true));
        assertSame(ChargeControlRule.SessionState.MONITORING, rule.state());
        assertTrue(rule.evaluate(true, 80, 80, 100, 2, true));
    }

    @Test
    public void pluggedAtOrAboveThresholdBypassesSessionUntilUnplug() {
        for (int initial : new int[]{80, 81, 95, 100}) {
            ChargeControlRule rule = new ChargeControlRule();
            assertFalse(rule.evaluate(true, 80, initial, 100, 2, true));
            assertSame(ChargeControlRule.SessionState.BYPASSED, rule.state());
            assertFalse(rule.evaluate(true, 80, 100, 100, 2, true));
            assertFalse(rule.evaluate(true, 80, 100, 100, 0, false));
            assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
        }
    }

    @Test
    public void usbPortConnectedKeepsCutoffActiveWhenInputSuspendDropsPluggedToZero() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 60, 100, 2, true));
        assertTrue(rule.evaluate(true, 80, 80, 100, 2, true));

        // Charger IC input_suspend drops BatteryManager plugged -> 0 while Type-C cable stays connected.
        assertTrue(rule.evaluate(true, 80, 80, 100, 0, true));
        assertTrue(rule.evaluate(true, 80, 78, 100, 0, true));
        assertSame(ChargeControlRule.SessionState.CUTOFF, rule.state());

        // Cable physically unplugged -> usbPortConnected drops to false -> resumes immediately.
        assertFalse(rule.evaluate(true, 80, 78, 100, 0, false));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
    }

    @Test
    public void otgAttachmentWithoutPluggedPowerDoesNotArmSession() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 50, 100, 0, true));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
    }

    @Test
    public void disablingSwitchDuringCutoffResumesImmediately() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 70, 100, 2, true));
        assertTrue(rule.evaluate(true, 80, 80, 100, 2, true));

        assertFalse(rule.evaluate(false, 80, 80, 100, 0, true));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
    }

    @Test
    public void raisingThresholdAboveCurrentLevelResumesUntilNewThreshold() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 60, 100, 2, true));
        assertTrue(rule.evaluate(true, 80, 80, 100, 2, true));

        // Raise threshold from 80 -> 90 while plugged=0 (input_suspend active) and usbPort=true.
        assertFalse(rule.evaluate(true, 90, 80, 100, 0, true));
        assertSame(ChargeControlRule.SessionState.MONITORING, rule.state());

        // Charging resumes; plugged restores -> 2 and continues to 90%.
        assertFalse(rule.evaluate(true, 90, 85, 100, 2, true));
        assertTrue(rule.evaluate(true, 90, 90, 100, 2, true));
        assertSame(ChargeControlRule.SessionState.CUTOFF, rule.state());
    }

    @Test
    public void loweringThresholdDuringCutoffDoesNotResume() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 60, 100, 2, true));
        assertTrue(rule.evaluate(true, 80, 80, 100, 2, true));
        assertTrue(rule.evaluate(true, 70, 80, 100, 2, true));
        assertTrue(rule.evaluate(true, 70, 69, 100, 2, true));
        assertSame(ChargeControlRule.SessionState.CUTOFF, rule.state());
    }

    @Test
    public void respectsScaleBoundariesAndInvalidSamples() {
        ChargeControlRule rule = new ChargeControlRule();
        assertFalse(rule.evaluate(true, 80, 199, 250, 2, false));
        assertTrue(rule.evaluate(true, 80, 200, 250, 2, false));
        // Invalid sample preserves CUTOFF rather than prematurely dropping out.
        assertTrue(rule.evaluate(true, 80, -1, 100, 2, false));
        assertTrue(rule.evaluate(true, 80, 200, 250, -1, false));
        // Valid unplug without USB port signal resets.
        assertFalse(rule.evaluate(true, 80, 200, 250, 0, false));
        assertSame(ChargeControlRule.SessionState.UNPLUGGED, rule.state());
    }

    @Test
    public void clampsThresholdRangeAndSupportsEndpoints() {
        assertEquals(ChargeControlRule.MIN_THRESHOLD, ChargeControlRule.clampThreshold(10));
        assertEquals(ChargeControlRule.MIN_THRESHOLD, ChargeControlRule.clampThreshold(50));
        assertEquals(80, ChargeControlRule.clampThreshold(80));
        assertEquals(ChargeControlRule.MAX_THRESHOLD, ChargeControlRule.clampThreshold(100));
        assertEquals(ChargeControlRule.MAX_THRESHOLD, ChargeControlRule.clampThreshold(120));

        for (int threshold : new int[]{50, 100}) {
            ChargeControlRule rule = new ChargeControlRule();
            assertFalse(rule.evaluate(true, threshold, threshold - 1, 100, 1, true));
            assertTrue(rule.evaluate(true, threshold, threshold, 100, 1, true));
        }
    }
}
