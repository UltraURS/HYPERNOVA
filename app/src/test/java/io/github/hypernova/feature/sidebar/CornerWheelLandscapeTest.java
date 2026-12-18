// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.sidebar;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Decision;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ScrollZone;
import io.github.hypernova.feature.sidebar.CornerWheelModel.VisibleSlot;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CornerWheelLandscapeTest {
    private static final int LAND_W = 2460;
    private static final int LAND_H = 1080;
    private static final float DENSITY = 2.75f;

    @Test public void landscapeFreeformOpensOnWheelSideUsingScaledWidth() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, LAND_W, LAND_H, DENSITY, List.of(), 0L);
        assertEquals(LAND_W - 71 - 610, model.freeformLaunchLeft(610));
        assertEquals(LAND_W - 71 - 1020, model.freeformLaunchLeft(1020));
        model.open(Corner.LEFT, LAND_W, LAND_H, DENSITY, List.of(), 0L);
        assertEquals(71, model.freeformLaunchLeft(610));
    }

    @Test public void portraitAndInvalidWindowSizesKeepSystemPlacement() {
        CornerWheelModel model = new CornerWheelModel();
        for (Corner corner : Corner.values()) {
            model.open(corner, LAND_H, LAND_W, DENSITY, List.of(), 0L);
            assertEquals(-1, model.freeformLaunchLeft(610));
        }
        model.open(Corner.RIGHT, LAND_W, LAND_H, DENSITY, List.of(), 0L);
        assertEquals(-1, model.freeformLaunchLeft(0));
        assertEquals(-1, model.freeformLaunchLeft(LAND_W));
    }

    @Test public void neverExtendsEmptyOrStaleGestureWindows() {
        assertFalse(CornerSwipeTrigger.canExtendRegion(true, true, LAND_W, LAND_H, LAND_W, 60));
        assertFalse(CornerSwipeTrigger.canExtendRegion(true, false, LAND_W, LAND_H, 60, LAND_H));
        assertFalse(CornerSwipeTrigger.canExtendRegion(false, true, LAND_W, LAND_H, LAND_H, 60));
        assertFalse(CornerSwipeTrigger.canExtendRegion(false, false, LAND_W, LAND_H, 60, LAND_W));
        assertFalse(CornerSwipeTrigger.canExtendRegion(false, true, LAND_H, LAND_W, LAND_H, 60));
        assertTrue(CornerSwipeTrigger.canExtendRegion(false, true, LAND_W, LAND_H, LAND_W, 60));
        assertTrue(CornerSwipeTrigger.canExtendRegion(false, false, LAND_W, LAND_H, 60, LAND_H));
    }

    @Test public void cancelledCornerNeverReplaysDownOrActivatesNextSwipe() {
        CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        assertEquals(Decision.BUFFER_ARMING, trigger.onDown(
            0, 10, LAND_H - 5, LAND_W, LAND_H, DENSITY, 0, true, true, true, false));
        assertEquals(Decision.DISCARD_BUFFER, trigger.onCancel());
        assertEquals(Decision.PASS_THROUGH, trigger.onMove(0, 90, LAND_H - 70));
        assertEquals(Decision.PASS_THROUGH, trigger.onDown(
            0, LAND_H / 2, LAND_W - 5, LAND_H, LAND_W, DENSITY, 0, true, true, true, false));
        assertEquals(Decision.PASS_THROUGH, trigger.onUp());
        trigger.onDown(0, 10, LAND_H - 5, LAND_W, LAND_H, DENSITY, 0, true, true, true, false);
        assertEquals(Decision.TRIGGER_WHEEL, trigger.onMove(0, 90, LAND_H - 70));
        assertEquals(Decision.CANCEL_WHEEL, trigger.onCancel());
        assertEquals(Decision.PASS_THROUGH, trigger.onUp());
    }

    @Test public void boundsUndecidedGestureReplayAtBothHighAndLowSampleRates() {
        assertFalse(CornerSwipeTrigger.bufferExpired(15, 149));
        assertTrue(CornerSwipeTrigger.bufferExpired(16, 80));
        assertTrue(CornerSwipeTrigger.bufferExpired(2, 150));
    }

    @Test public void splitsPortraitAndLandscapeTriggerSwitchesIndependently() {
        assertNull(CornerSwipeTrigger.detectCorner(
            20f, LAND_H - 10f, LAND_W, LAND_H, DENSITY, 0f, true, false));
        assertEquals(Corner.LEFT, CornerSwipeTrigger.detectCorner(
            20f, LAND_H - 10f, LAND_W, LAND_H, DENSITY, 0f, false, true));

        assertNull(CornerSwipeTrigger.detectCorner(
            20f, LAND_W - 20f, LAND_H, LAND_W, DENSITY, 0f, false, true));
        assertEquals(Corner.LEFT, CornerSwipeTrigger.detectCorner(
            20f, LAND_W - 20f, LAND_H, LAND_W, DENSITY, 0f, true, false));
    }

    @Test public void landscapeUsesOptionANarrowEdgeLRimAndExcludesInteriorControls() {
        // Bottom rim (x <= 52dp, y within 18dp of bottom) and side rim (x within 18dp, y within 52dp of bottom).
        assertEquals(Corner.LEFT, CornerSwipeTrigger.detectCorner(
            110f, LAND_H - 20f, LAND_W, LAND_H, DENSITY, 0f, false, true));
        assertEquals(Corner.LEFT, CornerSwipeTrigger.detectCorner(
            25f, LAND_H - 120f, LAND_W, LAND_H, DENSITY, 0f, false, true));
        assertEquals(Corner.RIGHT, CornerSwipeTrigger.detectCorner(
            LAND_W - 110f, LAND_H - 20f, LAND_W, LAND_H, DENSITY, 0f, false, true));
        assertEquals(Corner.RIGHT, CornerSwipeTrigger.detectCorner(
            LAND_W - 25f, LAND_H - 120f, LAND_W, LAND_H, DENSITY, 0f, false, true));

        // Interior game/video UI region inside old 52dp x 52dp square must NOT trigger under Option A.
        assertNull(CornerSwipeTrigger.detectCorner(
            90f, LAND_H - 90f, LAND_W, LAND_H, DENSITY, 0f, false, true));
        assertNull(CornerSwipeTrigger.detectCorner(
            LAND_W - 90f, LAND_H - 90f, LAND_W, LAND_H, DENSITY, 0f, false, true));
        // Center-bottom gesture pill area must not trigger.
        assertNull(CornerSwipeTrigger.detectCorner(
            LAND_W * 0.5f, LAND_H - 15f, LAND_W, LAND_H, DENSITY, 0f, false, true));
    }

    @Test public void landscapeCornerTriggersDiagonalSwipeAndRejectsHorizontalBack() {
        CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        assertEquals(Decision.BUFFER_ARMING, trigger.onDown(
            0, LAND_W - 20f, LAND_H - 100f, LAND_W, LAND_H, DENSITY, 0f, false, true, true, true));
        // Nearly horizontal leftward swipe -> keep native Back gesture untouched.
        assertEquals(Decision.ABANDON_REPLAY, trigger.onMove(0, LAND_W - 100f, LAND_H - 110f));

        // Diagonal inward swipe from right edge rim -> triggers wheel.
        assertEquals(Decision.BUFFER_ARMING, trigger.onDown(
            0, LAND_W - 20f, LAND_H - 100f, LAND_W, LAND_H, DENSITY, 0f, false, true, true, true));
        assertEquals(Decision.TRIGGER_WHEEL, trigger.onMove(0, LAND_W - 80f, LAND_H - 160f));
    }

    @Test public void wheelScalesByShortSideInLandscapeAndPreservesScrollPolarity() {
        List<AppEntry> items = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            items.add(new AppEntry("com.example.app" + i, ".Main", "App " + i, i < 2));
        }

        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, LAND_W, LAND_H, DENSITY, items, 1000L, 10);

        assertTrue(model.ringOuterRadius() <= LAND_H * 0.80f);
        assertEquals(LAND_W, model.pivotX(), 0.01f);
        assertEquals(LAND_H, model.pivotY(), 0.01f);

        for (VisibleSlot slot : model.visibleSlots()) {
            assertTrue(slot.x > 0f && slot.x < LAND_W);
            assertTrue(slot.y > 0f && slot.y < LAND_H);
        }

        float midR = (model.ringInnerRadius() + model.ringOuterRadius()) * 0.5f;
        // Right corner: bottom zone -> COUNTERCLOCKWISE, right side zone -> CLOCKWISE.
        model.updatePointer(LAND_W - midR, LAND_H - 8f, 1100L);
        assertEquals(ScrollZone.COUNTERCLOCKWISE, model.activeZone());
        model.updatePointer(LAND_W - 8f, LAND_H - midR, 1200L);
        assertEquals(ScrollZone.CLOCKWISE, model.activeZone());

        // Left corner: opposite polarity.
        model.open(Corner.LEFT, LAND_W, LAND_H, DENSITY, items, 2000L, 10);
        model.updatePointer(midR, LAND_H - 8f, 2100L);
        assertEquals(ScrollZone.CLOCKWISE, model.activeZone());
        model.updatePointer(8f, LAND_H - midR, 2200L);
        assertEquals(ScrollZone.COUNTERCLOCKWISE, model.activeZone());
    }
}
