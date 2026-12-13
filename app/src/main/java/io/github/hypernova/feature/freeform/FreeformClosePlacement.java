// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.freeform;

/** Coordinates in the task surface, whose parent supplies the actual freeform scale. */
public record FreeformClosePlacement(float x, float y, int size, int visualSize) {
    // Visual × keeps 7.48 dp; hit target is the exact circumcircle around its two diagonals (√2 × 7.48 dp).
    static final float ICON_SIZE_DP = 7.48f;
    static final float HIT_SCALE = (float) Math.sqrt(2.0);

    public static FreeformClosePlacement at(int width, int height, float density, float scale, float dotCenterY) {
        if (width <= 0 || height <= 0 || !Float.isFinite(density) || density <= 0
            || !Float.isFinite(scale) || scale <= 0 || !Float.isFinite(dotCenterY)) return null;
        int visualSize = Math.round(ICON_SIZE_DP * density / scale);
        int size = Math.round(ICON_SIZE_DP * HIT_SCALE * density / scale);
        float inset = dotCenterY - visualSize / 2f;
        float centerX = width - inset - visualSize / 2f;
        float x = centerX - size / 2f;
        float y = dotCenterY - size / 2f;
        if (visualSize <= 0 || size <= 0 || width < visualSize * 3L
            || inset < 0 || x < 0 || y < 0 || x + size > width || y + size > height) return null;
        return new FreeformClosePlacement(x, y, size, visualSize);
    }

    public static boolean isInsideCircle(float localX, float localY, int size) {
        if (size <= 0 || !Float.isFinite(localX) || !Float.isFinite(localY)) return false;
        float radius = size / 2f;
        float dx = localX - radius;
        float dy = localY - radius;
        return dx * dx + dy * dy <= radius * radius;
    }
}
