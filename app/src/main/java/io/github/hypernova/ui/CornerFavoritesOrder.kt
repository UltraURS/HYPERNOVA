// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

/**
 * Pure reorder and hit-calculation helpers for vertical drag-to-reorder lists.
 */
object CornerFavoritesOrder {
    fun <T> moveItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) {
            return items.toList()
        }
        val copy = items.toMutableList()
        val moved = copy.removeAt(fromIndex)
        copy.add(toIndex, moved)
        return copy
    }

    fun findSlotIndexAtY(y: Float, slotTops: FloatArray, slotHeights: FloatArray): Int {
        val count = minOf(slotTops.size, slotHeights.size)
        for (i in 0 until count) {
            val top = slotTops[i]
            val bottom = top + slotHeights[i]
            if (y >= top && y <= bottom) return i
        }
        return -1
    }

    fun computeTargetSwapIndex(
        draggedIndex: Int,
        dragOffsetY: Float,
        slotTops: FloatArray,
        slotHeights: FloatArray,
    ): Int {
        val count = minOf(slotTops.size, slotHeights.size)
        if (draggedIndex !in 0 until count) return draggedIndex
        val draggedCenterY = slotTops[draggedIndex] + slotHeights[draggedIndex] * 0.5f + dragOffsetY
        var target = draggedIndex
        while (target < count - 1) {
            val nextMid = slotTops[target + 1] + slotHeights[target + 1] * 0.5f
            if (draggedCenterY > nextMid) target++ else break
        }
        while (target > 0) {
            val prevMid = slotTops[target - 1] + slotHeights[target - 1] * 0.5f
            if (draggedCenterY < prevMid) target-- else break
        }
        return target
    }
}
