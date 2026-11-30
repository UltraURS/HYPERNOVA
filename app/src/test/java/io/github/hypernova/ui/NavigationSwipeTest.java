// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class NavigationSwipeTest {
    private final NavigationSwipe swipe = new NavigationSwipe(16, 64);

    @Test public void horizontalSwipesSelectAdjacentPagesWithoutSlopJump() {
        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(160, 203));
        assertEquals(-24f, swipe.offset(160), 0f);
        assertTrue(swipe.finish(100));
        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(280, 197));
        assertEquals(64f, swipe.offset(280), 0f);
        assertTrue(swipe.finish(280));
    }

    @Test public void followsTheFingerWhenAnAcceptedDragChangesDirection() {
        swipe.start(200, 200, true);
        assertFalse(swipe.intercept(207, 201));
        assertEquals(0f, swipe.offset(207), 0f);
        assertTrue(swipe.intercept(165, 204));
        assertEquals(-19f, swipe.offset(165), 0f);
        assertTrue(swipe.intercept(184, 240));
        assertEquals(0f, swipe.offset(184), 0f);
        assertEquals(48f, swipe.offset(232), 0f);
        assertFalse(swipe.finish(232));
    }

    @Test public void fastFlingsCommitOrCancelByVelocityDirection() {
        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(170, 201));
        assertEquals(-14f, swipe.offset(170), 0f);
        assertTrue(swipe.finish(170, -600f, 400f));

        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(110, 201));
        assertEquals(-74f, swipe.offset(110), 0f);
        assertFalse(swipe.finish(110, 600f, 400f));
    }

    @Test public void rubberBandDampsAndBoundsEdgeOverscroll() {
        assertEquals(0f, NavigationSwipe.rubberBand(0f, 120f), 0f);
        float gentle = NavigationSwipe.rubberBand(100f, 120f);
        float strong = NavigationSwipe.rubberBand(1000f, 120f);
        assertTrue(gentle > 0f && gentle < 40f);
        assertTrue(strong > gentle && strong < 120f);
        assertEquals(-gentle, NavigationSwipe.rubberBand(-100f, 120f), 0.001f);
    }

    @Test public void verticalAndShortGesturesLeaveThePageAlone() {
        swipe.start(200, 200, true);
        assertFalse(swipe.intercept(206, 230));
        assertFalse(swipe.intercept(300, 237));
        assertFalse(swipe.finish(300));
        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(240, 202));
        assertFalse(swipe.finish(222));
    }

    @Test public void edgeGesturesAndCancelledTouchesAreNotUsed() {
        swipe.start(10, 200, false);
        assertFalse(swipe.intercept(94, 205));
        assertFalse(swipe.finish(164));
        swipe.start(200, 200, true);
        assertTrue(swipe.intercept(240, 200));
        swipe.cancel();
        assertEquals(0f, swipe.offset(270), 0f);
        assertFalse(swipe.finish(270));
    }
}
