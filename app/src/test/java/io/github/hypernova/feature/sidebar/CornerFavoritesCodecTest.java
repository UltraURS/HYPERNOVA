package io.github.hypernova.feature.sidebar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.hypernova.feature.sidebar.CornerFavoritesCodec.Snapshot;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class CornerFavoritesCodecTest {
    @Test
    public void roundTripsJsonAndTimestampedPayloadsWithoutDuplicates() {
        List<String> input = List.of("pkg.a", "pkg.b", "pkg.a", "pkg.c");
        String json = CornerFavoritesCodec.encodeJsonArray(input);
        assertEquals(List.of("pkg.a", "pkg.b", "pkg.c"), CornerFavoritesCodec.decodeJsonArray(json));

        String payload = CornerFavoritesCodec.encodeTimestampedPayload(123456789L, input);
        Snapshot parsed = CornerFavoritesCodec.decodeTimestampedPayload(payload);
        assertEquals(123456789L, parsed.timestamp);
        assertEquals(List.of("pkg.a", "pkg.b", "pkg.c"), parsed.packages);
    }

    @Test
    public void choosesNewerTimestampAndPreservesEmptyClearingWhenTimestampIsNewer() {
        Snapshot cleared = CornerFavoritesCodec.chooseLatest(100L, List.of("pkg.a"), 200L, List.of());
        assertEquals(200L, cleared.timestamp);
        assertTrue(cleared.packages.isEmpty());

        Snapshot kept = CornerFavoritesCodec.chooseLatest(300L, List.of("pkg.b", "pkg.a"), 200L, List.of("pkg.c"));
        assertEquals(300L, kept.timestamp);
        assertEquals(List.of("pkg.b", "pkg.a"), kept.packages);
    }

    @Test
    public void toggleAppendsNewFavoritesLastAndMoveReordersCleanly() {
        List<String> list = new ArrayList<>();
        assertTrue(CornerFavoritesCodec.toggleInList(list, "pkg.first"));
        assertTrue(CornerFavoritesCodec.toggleInList(list, "pkg.second"));
        assertTrue(CornerFavoritesCodec.toggleInList(list, "pkg.third"));
        assertEquals(List.of("pkg.first", "pkg.second", "pkg.third"), list);

        CornerFavoritesCodec.moveInList(list, 2, 0);
        assertEquals(List.of("pkg.third", "pkg.first", "pkg.second"), list);

        assertFalse(CornerFavoritesCodec.toggleInList(list, "pkg.first"));
        assertEquals(List.of("pkg.third", "pkg.second"), list);
    }
}
