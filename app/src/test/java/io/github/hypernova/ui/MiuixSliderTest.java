// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class MiuixSliderTest {
    @Test
    public void progressForTouchXMapsAndClampsInsideTrackCaps() {
        assertEquals(0, MiuixSlider.progressForTouchX(0f, 0f, 400f, 28f, 40));
        assertEquals(0, MiuixSlider.progressForTouchX(28f, 0f, 400f, 28f, 40));
        assertEquals(20, MiuixSlider.progressForTouchX(200f, 0f, 400f, 28f, 40));
        assertEquals(40, MiuixSlider.progressForTouchX(372f, 0f, 400f, 28f, 40));
        assertEquals(40, MiuixSlider.progressForTouchX(450f, 0f, 400f, 28f, 40));
        assertEquals(0, MiuixSlider.progressForTouchX(150f, 0f, 400f, 28f, 0));
    }
}
