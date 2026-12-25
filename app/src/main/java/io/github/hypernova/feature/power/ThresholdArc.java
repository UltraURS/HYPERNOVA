// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

import java.util.Collection;

enum ThresholdArc {
    SAVER(PowerSaveRule.THRESHOLD_KEY, PowerSaveRule.MIN_THRESHOLD, PowerSaveRule.MAX_THRESHOLD, PowerSaveRule.DEFAULT_THRESHOLD),
    CUTOFF(ChargeControlRule.THRESHOLD_KEY, ChargeControlRule.MIN_THRESHOLD, ChargeControlRule.MAX_THRESHOLD, ChargeControlRule.DEFAULT_THRESHOLD);

    static final float CENTER = 90f, RADIUS = 72f, ANGLE = 76f;
    static final float LOCK_CENTER = 21f, LOCK_HALF_SIZE = 13f;
    private static final float HALF_HEIGHT = RADIUS * (float) Math.sin(Math.toRadians(ANGLE));
    final String key;
    final int min, max, initial;

    ThresholdArc(String key, int min, int max, int initial) {
        this.key = key;
        this.min = min;
        this.max = max;
        this.initial = initial;
    }

    boolean enabled(Collection<String> scope, boolean saverOn, boolean cutoffOn) {
        return (this == SAVER ? saverOn : cutoffOn)
                && scope.contains("com.miui.home") && scope.contains("com.miui.securitycenter");
    }

    static ThresholdArc hit(float x, float y) {
        // Leave the lock corner to the normal tap that opens the enlarged widget.
        if (x < LOCK_CENTER + LOCK_HALF_SIZE && y < LOCK_CENTER + LOCK_HALF_SIZE) return null;
        float dx = x - CENTER, dy = y - CENTER;
        if (Math.abs(dx) > CENTER || Math.abs(dy) > CENTER || Math.abs(dx) < 8) return null;
        // A finger can start just outside the bend when sliding straight up the edge.
        boolean edge = Math.abs(dx) >= 50 && Math.abs(dy) <= HALF_HEIGHT;
        if (!edge && Math.abs(Math.hypot(dx, dy) - RADIUS) > 22) return null;
        return dx < 0 ? SAVER : CUTOFF;
    }

    int valueAt(float y) {
        float fraction = (CENTER + HALF_HEIGHT - y) / (2 * HALF_HEIGHT);
        return min + Math.round((max - min) * Math.max(0, Math.min(1, fraction)));
    }

    float angle(int value) {
        float fraction = (float) (value - min) / (max - min);
        return (float) Math.toDegrees(Math.asin((2 * fraction - 1) * HALF_HEIGHT / RADIUS));
    }
}
