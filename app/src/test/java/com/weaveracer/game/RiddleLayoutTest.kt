/*
 * Weave Racer - RiddleLayoutTest.kt (unit test)
 * Tests: where the menu riddle sits (beside the panel in landscape, under it in portrait).
 */
package com.weaveracer.game

import com.weaveracer.game.ui.riddleWidthDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RiddleLayoutTest {
    @Test fun inLandscapeTheRiddleFitsBesideThePanel() {
        val area = 743f                                   // a phone in landscape, less the camera cutout
        val w = riddleWidthDp(area)
        val panelLeft = (area - 380f) / 2f
        assertTrue(w >= 110f)
        assertTrue("22 dp in, ${w} wide: must end before the panel", 22f + w <= panelLeft)
    }

    @Test fun aWideScreenCapsTheWidth() = assertEquals(230f, riddleWidthDp(1100f), 0.01f)

    @Test fun inPortraitItSitsUnderThePanelAcrossTheScreen() {
        val w = riddleWidthDp(360f)
        assertTrue(w > 200f && w <= 300f)
    }
}
