// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class IconSizeTest {
    @Test public void storageSeparatesAppsAndAllFourSpansIncludingSquares() {
        var keys = new HashSet<String>();
        for (IconSize size : IconSize.values()) {
            assertTrue(keys.add(size.key("a")));
            assertTrue(keys.add(size.key("b")));
            assertSame(size, IconSize.parse(size.span));
            assertSame(size, IconSize.of(size.x, size.y));
        }
        assertEquals(8, keys.size());
        assertEquals(2f, IconSize.parse("2x1").aspect(), 0f);
        assertEquals(0.5f, IconSize.parse("1x2").aspect(), 0f);
    }
}
