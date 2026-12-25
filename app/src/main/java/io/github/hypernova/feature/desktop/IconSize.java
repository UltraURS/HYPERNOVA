// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

enum IconSize {
    SMALL(1, 1), WIDE(2, 1), TALL(1, 2), LARGE(2, 2);

    final int x, y;
    final String span;

    IconSize(int x, int y) {
        this.x = x;
        this.y = y;
        this.span = x + "x" + y;
    }

    static IconSize of(int x, int y) {
        for (IconSize size : values()) if (size.x == x && size.y == y) return size;
        return SMALL;
    }

    static IconSize parse(String span) {
        for (IconSize size : values()) if (size.span.equals(span)) return size;
        return SMALL;
    }

    String key(String component) { return component + "#" + span; }
    float aspect() { return (float) x / y; }
}
