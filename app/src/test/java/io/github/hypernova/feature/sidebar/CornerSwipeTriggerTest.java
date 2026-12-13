package io.github.hypernova.feature.sidebar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Decision;
import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.State;
import org.junit.Test;

public final class CornerSwipeTriggerTest {
    private static final int PORTRAIT_W = 1080;
    private static final int PORTRAIT_H = 2460;
    private static final float DENSITY = 2.75f;
    private static final float HOT_PX = 69f;

    @Test
    public void detectsLeftAndRightCornersOnlyInPortraitHotZone() {
        assertEquals(Corner.LEFT, CornerSwipeTrigger.detectCorner(
            40f, PORTRAIT_H - 20f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX));
        assertEquals(Corner.RIGHT, CornerSwipeTrigger.detectCorner(
            PORTRAIT_W - 40f, PORTRAIT_H - 20f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX));
        // Middle bottom gesture bar is excluded.
        assertNull(CornerSwipeTrigger.detectCorner(
            PORTRAIT_W / 2f, PORTRAIT_H - 20f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX));
        // Too high above bottom corner hot band is excluded.
        assertNull(CornerSwipeTrigger.detectCorner(
            40f, PORTRAIT_H - 220f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX));
        // Landscape is disabled.
        assertNull(CornerSwipeTrigger.detectCorner(
            40f, PORTRAIT_W - 20f, PORTRAIT_H, PORTRAIT_W, DENSITY, HOT_PX));
    }

    @Test
    public void diagonalSwipeFromRightCornerTriggersImmediatelyWithoutHold() {
        CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        assertEquals(Decision.BUFFER_ARMING, trigger.onDown(
            0, PORTRAIT_W - 30f, PORTRAIT_H - 18f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true));
        assertEquals(Corner.RIGHT, trigger.corner());
        // Small sub-threshold wobble buffers cleanly.
        assertEquals(Decision.BUFFER_ARMING, trigger.onMove(0, PORTRAIT_W - 36f, PORTRAIT_H - 24f));
        // Crossing ~12dp (~33px) diagonally triggers immediately.
        assertEquals(Decision.TRIGGER_WHEEL, trigger.onMove(0, PORTRAIT_W - 60f, PORTRAIT_H - 48f));
        assertEquals(State.ACTIVE, trigger.state());
        assertEquals(Decision.UPDATE_WHEEL, trigger.onMove(0, PORTRAIT_W - 180f, PORTRAIT_H - 220f));
        assertEquals(Decision.RELEASE_WHEEL, trigger.onUp());
        assertEquals(State.IDLE, trigger.state());
    }

    @Test
    public void sideStripRequiresSteeperDiagonalToProtectHorizontalBackGesture() {
        CornerSwipeTrigger sideBack = new CornerSwipeTrigger();
        sideBack.onDown(0, PORTRAIT_W - 15f, PORTRAIT_H - 95f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true, true);
        // 15 deg horizontal swipe on side strip must yield back to GestureStubView/SidebarGesture.
        assertEquals(Decision.ABANDON_REPLAY, sideBack.onMove(0, PORTRAIT_W - 70f, PORTRAIT_H - 110f));

        CornerSwipeTrigger sideDiagonal = new CornerSwipeTrigger();
        sideDiagonal.onDown(0, PORTRAIT_W - 15f, PORTRAIT_H - 95f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true, true);
        // 45 deg inward diagonal from lower side edge triggers corner wheel.
        assertEquals(Decision.TRIGGER_WHEEL, sideDiagonal.onMove(0, PORTRAIT_W - 55f, PORTRAIT_H - 135f));
    }

    @Test
    public void diagonalSwipeFromLeftCornerTriggersAndMultiTouchCancels() {
        CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        assertEquals(Decision.BUFFER_ARMING, trigger.onDown(
            0, 25f, PORTRAIT_H - 15f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true));
        assertEquals(Decision.TRIGGER_WHEEL, trigger.onMove(0, 60f, PORTRAIT_H - 55f));
        assertEquals(Decision.CANCEL_WHEEL, trigger.onPointerDown());
        assertEquals(State.BYPASSED, trigger.state());
        assertEquals(Decision.PASS_THROUGH, trigger.onUp());
    }

    @Test
    public void verticalOrHorizontalGestureAbandonsAndReplays() {
        CornerSwipeTrigger vertical = new CornerSwipeTrigger();
        vertical.onDown(0, PORTRAIT_W - 30f, PORTRAIT_H - 15f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true);
        // Straight upward > 78 deg (Home/Recents swipe) -> abandon & replay.
        assertEquals(Decision.ABANDON_REPLAY, vertical.onMove(0, PORTRAIT_W - 33f, PORTRAIT_H - 80f));
        assertEquals(State.BYPASSED, vertical.state());

        CornerSwipeTrigger horizontal = new CornerSwipeTrigger();
        horizontal.onDown(0, PORTRAIT_W - 30f, PORTRAIT_H - 15f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true);
        // Nearly flat horizontal < 10 deg -> abandon & replay.
        assertEquals(Decision.ABANDON_REPLAY, horizontal.onMove(0, PORTRAIT_W - 100f, PORTRAIT_H - 18f));

        CornerSwipeTrigger tap = new CornerSwipeTrigger();
        tap.onDown(0, 30f, PORTRAIT_H - 15f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, true);
        assertEquals(Decision.ABANDON_REPLAY, tap.onUp());
        assertEquals(State.IDLE, tap.state());
    }

    @Test
    public void disabledOrLockedPassesThrough() {
        CornerSwipeTrigger trigger = new CornerSwipeTrigger();
        assertEquals(Decision.PASS_THROUGH, trigger.onDown(
            0, 20f, PORTRAIT_H - 10f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, false, true));
        assertEquals(Decision.PASS_THROUGH, trigger.onDown(
            0, 20f, PORTRAIT_H - 10f, PORTRAIT_W, PORTRAIT_H, DENSITY, HOT_PX, true, false));
    }
}
