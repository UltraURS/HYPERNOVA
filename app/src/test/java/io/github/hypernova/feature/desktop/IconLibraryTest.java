// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class IconLibraryTest {
    @Test public void legacyCropSurvivesAddingAnotherAndReturningToDefault() throws Exception {
        IconLibrary icons = IconLibrary.decode(null, "old.png");
        assertEquals("old.png", icons.selected);
        assertEquals("自定义图标", icons.names.get(icons.selected));
        icons.add("海边");
        String second = icons.selected;
        icons.selected = null;
        IconLibrary saved = IconLibrary.decode(icons.encode(), null);
        assertNull(saved.selected);
        assertEquals(List.of("old.png", second), List.copyOf(saved.names.keySet()));
    }

    @Test public void sameLabelHasIndependentIdentityAndRenamePreservesOrder() throws Exception {
        IconLibrary icons = new IconLibrary();
        icons.add("风景");
        String first = icons.selected;
        icons.add("风景");
        String second = icons.selected;
        assertNotEquals(first, second);
        icons.names.put(first, "星空 \"🌠\"");
        IconLibrary saved = IconLibrary.decode(icons.encode(), null);
        assertEquals(second, saved.selected);
        assertEquals(List.of("星空 \"🌠\"", "风景"), List.copyOf(saved.names.values()));
        saved.remove(first);
        assertEquals(second, saved.selected);
        assertEquals("风景", saved.names.get(second));
    }

    @Test public void removingSelectedOnlyResetsThatSizeAndKeepsOtherChoices() throws Exception {
        IconLibrary wide = IconLibrary.decode(null, "wide.png");
        IconLibrary tall = IconLibrary.decode(null, "tall.png");
        wide.add("第二张");
        wide.remove(wide.selected);
        IconLibrary saved = IconLibrary.decode(wide.encode(), "wide.png");
        assertNull(saved.selected);
        assertEquals(List.of("wide.png"), List.copyOf(saved.names.keySet()));
        assertEquals("tall.png", tall.selected);
        saved.remove("wide.png");
        assertTrue(IconLibrary.decode(saved.encode(), null).names.isEmpty());
    }
}
