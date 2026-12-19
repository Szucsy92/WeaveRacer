/*
 * Weave Racer - OrbColourTest.kt
 * The Follow orb's colour scale (ui/OrbColour.kt, 4.2.0): it starts at the orb's own red, goes round the wheel without a jump, comes
 * back to red and ends in white.
 */
package com.weaveracer.game

import com.weaveracer.game.ui.OrbColour
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class OrbColourTest {
    private fun ch(c: Int, k: Int) = (c shr (16 - 8 * k)) and 255

    @Test fun theScaleStartsAtTheOrbsRedAndEndsInWhite() {
        assertEquals(0xff1a10, OrbColour.rgb(OrbColour.DEFAULT))
        assertEquals(0xffffff, OrbColour.rgb(1f))
        val back = OrbColour.rgb(OrbColour.WHEEL - 1e-6f)
        for (k in 0..2) assertTrue("round the wheel it is red again", abs(ch(back, k) - ch(0xff1a10, k)) <= 2)
        // on the way: a yellow, a green, a blue
        val yellow = OrbColour.rgb(60f / 360f * OrbColour.WHEEL); assertTrue(ch(yellow, 0) > 240 && ch(yellow, 1) > 230 && ch(yellow, 2) < 40)
        val green = OrbColour.rgb(120f / 360f * OrbColour.WHEEL); assertTrue(ch(green, 1) > 240 && ch(green, 0) < 40)
        val blue = OrbColour.rgb(240f / 360f * OrbColour.WHEEL); assertTrue(ch(blue, 2) > 240 && ch(blue, 0) < 40)
    }

    @Test fun noJumpAlongTheScale() {
        var worst = 0
        var last = OrbColour.rgb(0f)
        for (i in 1..1000) {
            val c = OrbColour.rgb(i / 1000f)
            for (k in 0..2) worst = max(worst, abs(ch(c, k) - ch(last, k)))
            last = c
        }
        assertTrue("a jump of $worst", worst <= 8)
        assertEquals(25, OrbColour.stops(25).size)
    }
}
