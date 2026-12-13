package io.github.hypernova.feature.sidebar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.github.hypernova.feature.sidebar.CornerSwipeTrigger.Corner;
import io.github.hypernova.feature.sidebar.CornerWheelModel.AppEntry;
import io.github.hypernova.feature.sidebar.CornerWheelModel.OrangeZone;
import io.github.hypernova.feature.sidebar.CornerWheelModel.RectBounds;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseAction;
import io.github.hypernova.feature.sidebar.CornerWheelModel.ReleaseResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.TickResult;
import io.github.hypernova.feature.sidebar.CornerWheelModel.VisibleSlot;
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
    public void firstPagePinsFavoritesWithClockwiseOverflowAndStaggeredTracks() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(15, 11), 0L);

        List<VisibleSlot> slots = model.visibleSlots();
        assertEquals(CornerWheelModel.VISIBLE_SLOTS, slots.size());
        for (int i = 0; i < CornerWheelModel.VISIBLE_SLOTS; i++) {
            assertEquals("pkg." + i, slots.get(i).entry.packageName);
            assertEquals(i % 2 == 0, slots.get(i).outerTrack);
            assertTrue(slots.get(i).entry.favorited);
        }

        // Scroll clockwise along right orange zone reveals remaining favorites immediately (pkg.9, pkg.10).
        float midR = (model.ringInnerRadius() + model.ringOuterRadius()) * 0.5f;
        assertEquals(OrangeZone.CLOCKWISE,
            model.hitTestOrangeZone(PORTRAIT_W - 10f, PORTRAIT_H - midR));
        model.updatePointer(PORTRAIT_W - 10f, PORTRAIT_H - midR, 100L);
        for (long t = 150L; t <= 850L; t += 50L) model.tick(t);

        List<VisibleSlot> rotated = model.visibleSlots();
        boolean sawFav9 = rotated.stream().anyMatch(s -> "pkg.9".equals(s.entry.packageName));
        boolean sawFav10 = rotated.stream().anyMatch(s -> "pkg.10".equals(s.entry.packageName));
        assertTrue(sawFav9 && sawFav10);
    }

    @Test
    public void orangeZonesMirrorBetweenRightAndLeftCornersAndWrapClosedLoop() {
        CornerWheelModel right = new CornerWheelModel();
        right.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(15, 3), 0L);
        float midR = (right.ringInnerRadius() + right.ringOuterRadius()) * 0.5f;
        assertEquals(OrangeZone.COUNTERCLOCKWISE,
            right.hitTestOrangeZone(PORTRAIT_W - midR, PORTRAIT_H - 10f));
        assertEquals(OrangeZone.CLOCKWISE,
            right.hitTestOrangeZone(PORTRAIT_W - 10f, PORTRAIT_H - midR));

        // Counterclockwise scroll wraps around 0 -> last app cleanly.
        right.updatePointer(PORTRAIT_W - midR, PORTRAIT_H - 10f, 100L);
        for (long t = 150L; t <= 600L; t += 50L) right.tick(t);
        assertTrue(right.scrollSlot() < 0f);
        assertTrue(right.visibleSlots().stream().anyMatch(s -> "pkg.14".equals(s.entry.packageName)));

        CornerWheelModel left = new CornerWheelModel();
        left.open(Corner.LEFT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(15, 3), 0L);
        assertEquals(OrangeZone.CLOCKWISE, left.hitTestOrangeZone(midR, PORTRAIT_H - 10f));
        assertEquals(OrangeZone.COUNTERCLOCKWISE, left.hitTestOrangeZone(10f, PORTRAIT_H - midR));
    }

    @Test
    public void hoverOneSecondShowsSingleFavoriteOptionPillAndSelectsOnRelease() {
        CornerWheelModel model = new CornerWheelModel();
        model.open(Corner.RIGHT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(14, 1), 0L);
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
        model.open(Corner.LEFT, PORTRAIT_W, PORTRAIT_H, DENSITY, sampleApps(12, 0), 0L);
        model.updatePointer(PORTRAIT_W - 20f, 100f, 50L);
        ReleaseResult res = model.resolveRelease();
        assertEquals(ReleaseAction.NONE, res.action);
    }
}
