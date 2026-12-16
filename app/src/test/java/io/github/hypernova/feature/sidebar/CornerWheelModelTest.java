package io.github.hypernova.feature.sidebar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.feature.sidebar.CornerWheelModel.RectBounds;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseAction;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ScrollZone;
import io.github.hypernova.feature.sidebar.CornerWheelModel.TickResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.VisibleSlot;
import io.github.hypernova.feature.sidebar.SidebarAllAppsModel.AppKey;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class CornerWheelModelTest {
    private static final int PORTRAIT_W = 1080;
    private static final int PORTRAIT_H = 2460;
    private static final float DENSITY = 2.75f;

    private static List<AppEntry> sampleApps(int count, int favoritedCount) {
        List<AppEntry> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new AppEntry("pkg." + i, "pkg." + i + ".Main", "App " + i, i < favoritedCount));
        }
        return list;
    }

    @Test
    public void favoritesThenDistinctRecentAppsAreClockwiseOnBothCorners() {
        List<AppEntry> apps = sampleApps(8, 0);
        List<AppEntry> ordered = CornerWheelModel.orderApps(apps,
            List.of("pkg.4", "missing", "pkg.1", "pkg.4"),
            List.of(new AppKey("pkg.1", 0), new AppKey("pkg.2", 999), new AppKey("pkg.6", 0),
                new AppKey("pkg.6", 0), new AppKey("absent", 0), new AppKey("pkg.3", 0)), 0);
        int[] expected = {4, 1, 6, 3, 0, 2, 5, 7};
        for (Corner corner : Corner.values()) {
            CornerWheelModel model = new CornerWheelModel();
            model.open(corner, PORTRAIT_W, PORTRAIT_H, DENSITY, ordered, 0L);
            List<VisibleSlot> slots = model.visibleSlots();
            assertEquals(expected.length, slots.size());
            for (int i = 0; i < expected.length; i++) {
                assertEquals("pkg." + expected[i], slots.get(i).entry.packageName);
                assertEquals(i < 2, slots.get(i).entry.favorited);
                if (i > 0) assertTrue(slots.get(i).angleDeg > slots.get(i - 1).angleDeg);
            }
        }
    }

    @Test
    public void removingFavoriteReturnsItToRecencyAndMissingHistoryKeepsLabelOrder() {
        List<AppEntry> apps = sampleApps(10, 0);
        List<AppKey> history = new ArrayList<>();
        for (int i = 9; i >= 0; i--) history.add(new AppKey("pkg." + i, 0));
        List<AppEntry> ordered = CornerWheelModel.orderApps(apps, List.of("pkg.0"), history, 0);
        assertTrue(ordered.get(0).favorited);
        assertEquals("pkg.9", ordered.get(1).packageName);
        assertEquals("pkg.1", ordered.get(9).packageName);
        ordered = CornerWheelModel.orderApps(apps, List.of(), history, 0);
        assertFalse(ordered.get(9).favorited);
        assertEquals("pkg.0", ordered.get(9).packageName);
        assertEquals(apps, CornerWheelModel.orderApps(apps, List.of(), List.of(), 0));
    }

    @Test
    public void lateOrderCannotChangeSelectionBeforeRelease() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(18, 0), 0L);
        assertTrue(model.acceptNewOrder());
        VisibleSlot slot = model.visibleSlots().get(4);
        model.updatePointer(slot.x, slot.y, 1L);
        assertFalse(model.acceptNewOrder());
        assertEquals(slot.entry, model.resolveRelease().entry);
        model.updatePointer(0, 0, 2L);
        assertFalse(model.acceptNewOrder());
        model.open(Corner.LEFT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(18, 0), 3L);
        assertTrue(model.acceptNewOrder());
        model.updatePointer(5f, PORTRAIT_H - model.outerTrackRadius(), 4L);
        assertFalse(model.acceptNewOrder());
    }

    @Test
    public void firstPagePinsCompactFavoritesWithClockwiseOverflowAndTightTrackSpacing() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(20, 15), 0L);

        // Compact band ratios check (outer radius tighter, inner radius 0.50 of outer).
        assertEquals(0.50f, model.ringInnerRadius() / model.ringOuterRadius(), 0.01f);
        assertTrue(model.outerTrackRadius() - model.innerTrackRadius() < 60f * DENSITY);

        List<VisibleSlot> slots = model.visibleSlots();
        assertEquals(CornerWheelModel.VISIBLE_SLOTS, slots.size());
        for (int i = 0; i < CornerWheelModel.VISIBLE_SLOTS; i++) {
            assertEquals("pkg." + i, slots.get(i).entry.packageName);
            assertEquals(i % 2 == 0, slots.get(i).outerTrack);
            assertTrue(slots.get(i).entry.favorited);
        }

        // Scroll clockwise along right edge zone reveals remaining favorites immediately (pkg.13, pkg.14).
        float midR = (model.ringInnerRadius() + model.ringOuterRadius()) * 0.5f;
        assertEquals(ScrollZone.CLOCKWISE,
            model.hitTestScrollZone(PORTRAIT_W - 10f, PORTRAIT_H - midR));
        model.updatePointer(PORTRAIT_W - 10f, PORTRAIT_H - midR, 100L);
        for (long t = 150L; t <= 650L; t += 50L) model.tick(t);

        List<VisibleSlot> rotated = model.visibleSlots();
        assertTrue(rotated.stream().anyMatch(s -> "pkg.13".equals(s.entry.packageName)));
        assertTrue(rotated.stream().anyMatch(s -> "pkg.14".equals(s.entry.packageName)));
    }

    @Test
    public void speedMultiplierScalesAngularVelocityAcrossPointOneToTwoX() {
        assertEquals(1, CornerWheelModel.clampSpeedTenths(0));
        assertEquals(20, CornerWheelModel.clampSpeedTenths(25));
        assertEquals(0.96f, CornerWheelModel.effectiveSlotsPerSec(1), 0.001f);
        assertEquals(9.6f, CornerWheelModel.effectiveSlotsPerSec(10), 0.001f);
        assertEquals(19.2f, CornerWheelModel.effectiveSlotsPerSec(20), 0.001f);

        CornerWheelModel slow = new CornerWheelModel();
        slow.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(24, 2), 0L, 5);
        CornerWheelModel fast = new CornerWheelModel();
        fast.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(24, 2), 0L, 20);
        float midR = (slow.ringInnerRadius() + slow.ringOuterRadius()) * 0.5f;
        slow.updatePointer(PORTRAIT_W - 10f, PORTRAIT_H - midR, 0L);
        fast.updatePointer(PORTRAIT_W - 10f, PORTRAIT_H - midR, 0L);
        for (long t = 50L; t <= 250L; t += 50L) {
            slow.tick(t);
            fast.tick(t);
        }
        assertEquals(fast.scrollSlot(), slow.scrollSlot() * 4f, 0.01f);
    }

    @Test
    public void edgeZonesMirrorBetweenRightAndLeftCornersAndWrapClosedLoop() {
        CornerWheelModel right = new CornerWheelModel();
        right.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(20, 3), 0L);
        float midR = (right.ringInnerRadius() + right.ringOuterRadius()) * 0.5f;
        assertEquals(ScrollZone.COUNTERCLOCKWISE,
            right.hitTestScrollZone(PORTRAIT_W - midR, PORTRAIT_H - 10f));
        assertEquals(ScrollZone.CLOCKWISE,
            right.hitTestScrollZone(PORTRAIT_W - 10f, PORTRAIT_H - midR));

        // Counterclockwise scroll wraps around 0 -> last app cleanly.
        right.updatePointer(PORTRAIT_W - midR, PORTRAIT_H - 10f, 100L);
        for (long t = 150L; t <= 450L; t += 50L) right.tick(t);
        assertTrue(right.scrollSlot() < 0f);
        assertTrue(right.visibleSlots().stream().anyMatch(s -> "pkg.19".equals(s.entry.packageName)));

        CornerWheelModel left = new CornerWheelModel();
        left.open(Corner.LEFT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(20, 3), 0L);
        assertEquals(ScrollZone.CLOCKWISE, left.hitTestScrollZone(midR, PORTRAIT_H - 10f));
        assertEquals(ScrollZone.COUNTERCLOCKWISE, left.hitTestScrollZone(10f, PORTRAIT_H - midR));
    }

    @Test
    public void hoverOneSecondShowsSingleFavoriteOptionPillAndSelectsOnRelease() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(20, 1), 0L);
        VisibleSlot favSlot = model.visibleSlots().get(0);
        VisibleSlot normalSlot = model.visibleSlots().get(2);

        // Hover on unfavorited slot for 1000ms.
        model.updatePointer(normalSlot.x, normalSlot.y, 100L);
        assertFalse(model.tick(1050L).popupJustShown);
        TickResult trigger = model.tick(1100L);
        assertTrue(trigger.popupJustShown);
        assertTrue(model.isHoverPopupShown());

        RectBounds pill = model.currentActionPillRect();
        assertNotNull(pill);

        // Moving through the empty gap between icon and popup must keep popup open without dismissing.
        float bridgeX = (normalSlot.x + pill.centerX()) * 0.5f;
        float bridgeY = (normalSlot.y - model.iconSizePx() * CornerWheelModel.HOVER_SCALE * 0.5f + pill.bottom) * 0.5f;
        model.updatePointer(bridgeX, bridgeY, 1125L);
        assertTrue(model.isHoverPopupShown());
        assertFalse(model.isHoverPopupFocused());

        // Moving onto the pill focuses it and releasing toggles favorite.
        model.updatePointer(pill.centerX(), pill.centerY(), 1150L);
        assertTrue(model.isHoverPopupFocused());
        ReleaseResult toggle = model.resolveRelease();
        assertEquals(ReleaseAction.TOGGLE_FAVORITE, toggle.action);
        assertEquals("pkg.2", toggle.entry.packageName);

        // Hover directly on already-favorited slot without moving onto pill launches it on release.
        model.updatePointer(favSlot.x, favSlot.y, 1200L);
        assertFalse(model.isHoverPopupShown());
        ReleaseResult launch = model.resolveRelease();
        assertEquals(ReleaseAction.LAUNCH_APP, launch.action);
        assertEquals("pkg.0", launch.entry.packageName);
    }

    @Test
    public void releasingInBlankAreaDismissesWithoutAction() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.LEFT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(18, 0), 0L);
        model.updatePointer(PORTRAIT_W - 20f, 100f, 50L);
        ReleaseResult res = model.resolveRelease();
        assertEquals(ReleaseAction.NONE, res.action);
    }
}
