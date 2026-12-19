/*
 * Weave Racer - FxSliderTest.kt (unit test)
 * Tests: the developer effect sliders' curve (off at the left end, the design at the centre, inverse mapping).
 */
package com.weaveracer.game

import com.weaveracer.game.ui.fxOffset
import com.weaveracer.game.ui.fxStrength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FxSliderTest {
    @Test fun leftEndSwitchesTheEffectOffAndCentreIsTheDesign() {
        assertEquals(0f, fxStrength(-100f), 0f)
        assertEquals(1f, fxStrength(0f), 1e-6f)
        assertEquals(1.5f, fxStrength(100f), 1e-6f)
    }

    @Test fun belowTheCentreItFallsOffSteeply() {
        assertEquals(0.25f, fxStrength(-50f), 1e-6f)
        assertTrue(fxStrength(-50f) < 0.5f)
        var last = 2f
        for (o in 100 downTo -100 step 5) { val v = fxStrength(o.toFloat()); assertTrue(v <= last); last = v }
    }

    @Test fun offsetIsTheInverseOfStrength() {
        for (o in -100..100 step 10) assertEquals(o.toFloat(), fxOffset(fxStrength(o.toFloat()), fxStrength(o.toFloat())), 0.01f)
    }
}
