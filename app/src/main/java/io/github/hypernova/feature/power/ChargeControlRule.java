// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.power;

/**
 * State machine for one-shot charge cutoff per plug session:
 * arms when plugged in strictly below threshold, cuts off once at >= threshold
 * until physically unplugged, and immediately resumes if disabled or threshold raised above level.
 */
public final class ChargeControlRule {
    public static final String THRESHOLD_KEY = "charge_control_threshold";
    public static final int MIN_THRESHOLD = 50;
    public static final int MAX_THRESHOLD = 100;
    public static final int DEFAULT_THRESHOLD = 80;

    public enum SessionState {
        UNPLUGGED,
        MONITORING,
        CUTOFF,
        BYPASSED
    }

    private SessionState state = SessionState.UNPLUGGED;
    private boolean sessionUsesUsbPort;
    private int cutoffThreshold;

    public static int clampThreshold(int value) {
        return Math.max(MIN_THRESHOLD, Math.min(MAX_THRESHOLD, value));
    }

    public SessionState state() {
        return state;
    }

    public void reset() {
        state = SessionState.UNPLUGGED;
        sessionUsesUsbPort = false;
        cutoffThreshold = 0;
    }

    /**
     * Evaluates current power/battery state and returns whether charging should be suspended.
     */
    public boolean evaluate(boolean enabled, int threshold, int level, int scale, int plugged, boolean usbPortConnected) {
        if (!enabled) {
            reset();
            return false;
        }
        if (threshold < MIN_THRESHOLD || threshold > MAX_THRESHOLD) {
            reset();
            return false;
        }
        if (!validSample(level, scale, plugged)) {
            return state == SessionState.CUTOFF;
        }

        if (state == SessionState.UNPLUGGED) {
            if (plugged == 0) {
                sessionUsesUsbPort = false;
                return false;
            }
            sessionUsesUsbPort = usbPortConnected;
            if (isAtOrAboveThreshold(threshold, level, scale)) {
                state = SessionState.BYPASSED;
                return false;
            }
            state = SessionState.MONITORING;
            return false;
        }

        if (plugged > 0 && usbPortConnected) {
            sessionUsesUsbPort = true;
        }
        boolean physicallyConnected = plugged > 0 || (sessionUsesUsbPort && usbPortConnected);
        if (!physicallyConnected) {
            reset();
            return false;
        }

        if (state == SessionState.BYPASSED) {
            return false;
        }
        if (state == SessionState.MONITORING) {
            if (isAtOrAboveThreshold(threshold, level, scale)) {
                state = SessionState.CUTOFF;
                cutoffThreshold = threshold;
                return true;
            }
            return false;
        }

        // state == CUTOFF: stay suspended across natural battery drain until unplugged,
        // unless the user actively raises the threshold above the current battery level.
        if (threshold > cutoffThreshold) {
            if (!isAtOrAboveThreshold(threshold, level, scale)) {
                state = SessionState.MONITORING;
                cutoffThreshold = 0;
                return false;
            }
            cutoffThreshold = threshold;
        }
        return true;
    }

    private static boolean validSample(int level, int scale, int plugged) {
        return scale > 0 && level >= 0 && level <= scale && plugged >= 0;
    }

    private static boolean isAtOrAboveThreshold(int threshold, int level, int scale) {
        return level * 100L >= threshold * (long) scale;
    }
}
