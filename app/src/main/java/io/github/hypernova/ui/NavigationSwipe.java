// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

final class NavigationSwipe {
    private static final float RUBBER_BAND_STIFFNESS = 0.36f;
    private final float slop, distance;
    private float startX, startY, anchorX;
    private boolean tracking, dragging;

    NavigationSwipe(float slop, float distance) {
        this.slop = slop;
        this.distance = distance;
    }

    void start(float x, float y, boolean eligible) {
        startX = anchorX = x;
        startY = y;
        tracking = eligible;
        dragging = false;
    }

    boolean intercept(float x, float y) {
        if (!tracking || dragging) return dragging;
        float horizontal = Math.abs(x - startX), vertical = Math.abs(y - startY);
        if (vertical >= horizontal && vertical > slop) tracking = false;
        dragging = tracking && horizontal > slop && horizontal > vertical * 1.5f;
        if (dragging) anchorX = startX + Math.copySign(slop, x - startX);
        return dragging;
    }

    float offset(float x) { return dragging ? x - anchorX : 0f; }

    boolean finish(float x) {
        return finish(x, 0f, Float.MAX_VALUE);
    }

    boolean finish(float x, float velocityX, float flingVelocity) {
        if (!dragging) {
            cancel();
            return false;
        }
        float delta = offset(x);
        boolean accepted = Math.abs(velocityX) >= flingVelocity
            ? delta != 0f && Math.signum(velocityX) == Math.signum(delta)
            : Math.abs(delta) >= distance;
        cancel();
        return accepted;
    }

    static float rubberBand(float offset, float limit) {
        if (offset == 0f || limit <= 0f) return 0f;
        float damped = (Math.abs(offset) * RUBBER_BAND_STIFFNESS * limit)
            / (limit + Math.abs(offset) * RUBBER_BAND_STIFFNESS);
        return Math.copySign(damped, offset);
    }

    void cancel() { tracking = dragging = false; }
}
