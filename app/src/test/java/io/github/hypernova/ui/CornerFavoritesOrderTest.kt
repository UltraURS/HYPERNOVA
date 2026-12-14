// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CornerFavoritesOrderTest {
    @Test
    fun moveItemShiftsElementsForwardAndBackward() {
        val initial = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), CornerFavoritesOrder.moveItem(initial, 0, 2))
        assertEquals(listOf("a", "d", "b", "c"), CornerFavoritesOrder.moveItem(initial, 3, 1))
        assertEquals(initial, CornerFavoritesOrder.moveItem(initial, 1, 1))
        assertEquals(initial, CornerFavoritesOrder.moveItem(initial, -1, 2))
    }

    @Test
    fun computeTargetSwapIndexTracksMidpointCrossings() {
        val tops = floatArrayOf(0f, 100f, 200f, 300f)
        val heights = floatArrayOf(100f, 100f, 100f, 100f)

        assertEquals(0, CornerFavoritesOrder.computeTargetSwapIndex(0, 40f, tops, heights))
        assertEquals(1, CornerFavoritesOrder.computeTargetSwapIndex(0, 105f, tops, heights))
        assertEquals(2, CornerFavoritesOrder.computeTargetSwapIndex(0, 210f, tops, heights))
        assertEquals(3, CornerFavoritesOrder.computeTargetSwapIndex(0, 500f, tops, heights))

        assertEquals(2, CornerFavoritesOrder.computeTargetSwapIndex(3, -110f, tops, heights))
        assertEquals(0, CornerFavoritesOrder.computeTargetSwapIndex(3, -400f, tops, heights))
    }

    @Test
    fun findSlotIndexAtYMatchesRowBounds() {
        val tops = floatArrayOf(10f, 110f, 210f)
        val heights = floatArrayOf(96f, 96f, 96f)

        assertEquals(-1, CornerFavoritesOrder.findSlotIndexAtY(5f, tops, heights))
        assertEquals(0, CornerFavoritesOrder.findSlotIndexAtY(50f, tops, heights))
        assertEquals(1, CornerFavoritesOrder.findSlotIndexAtY(150f, tops, heights))
        assertEquals(2, CornerFavoritesOrder.findSlotIndexAtY(306f, tops, heights))
        assertEquals(-1, CornerFavoritesOrder.findSlotIndexAtY(320f, tops, heights))
    }
}
