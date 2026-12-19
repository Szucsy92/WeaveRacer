/*
 * Weave Racer - TouchSteerTest.kt (unit test)
 * Tests: touch steering (hold, release, the Boost pace).
 */
package com.weaveracer.game

import com.weaveracer.game.sim.BOOST_FAST
import com.weaveracer.game.input.TOUCH_DEADZONE
import com.weaveracer.game.input.TOUCH_FULL_DRAG_DP
import com.weaveracer.game.input.TOUCH_HOLD_BASE
import com.weaveracer.game.input.TouchFinger
import com.weaveracer.game.input.TouchHold
import com.weaveracer.game.input.TouchSteer
import com.weaveracer.game.input.touchTarget
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchSteerTest {
    private val dt = 1.0 / 60
    private val full = TOUCH_FULL_DRAG_DP

    @Test fun aFingerThatJustWentDownDoesNotTurnAtOnce() {
        assertEquals(0.0, touchTarget(TouchHold(-1, 0f, 1000), 1000), 1e-9)
    }

    @Test fun holdingAloneLeansGentlyToItsSide() {
        assertEquals(-TOUCH_HOLD_BASE, touchTarget(TouchHold(-1, 0f, 0), 2000), 1e-9)
        assertEquals(TOUCH_HOLD_BASE, touchTarget(TouchHold(1, 0f, 0), 2000), 1e-9)
    }

    @Test fun theDragIsTheStrengthAndItWorksBothWaysOnOneSide() {
        assertEquals(1.0, touchTarget(TouchHold(-1, full, 0), 2000), 1e-9)     // left half, dragged right: full right
        assertEquals(-1.0, touchTarget(TouchHold(-1, -full, 0), 2000), 1e-9)   // left half, dragged left: full left
        assertEquals(1.0, touchTarget(TouchHold(1, full, 0), 2000), 1e-9)
        assertEquals(-1.0, touchTarget(TouchHold(1, -full, 0), 2000), 1e-9)
        // the lean is half gone at the drag where lean + drag cancel out: straight
        val g = TOUCH_HOLD_BASE / (1 + 2 * TOUCH_HOLD_BASE)
        val cancel = (TOUCH_FULL_DRAG_DP * (TOUCH_DEADZONE + g * (1 - TOUCH_DEADZONE))).toFloat()
        assertEquals(0.0, touchTarget(TouchHold(-1, cancel, 0), 2000), 1e-6)
    }

    @Test fun theDeadZoneIsTheTilts() {
        val inside = (TOUCH_FULL_DRAG_DP * TOUCH_DEADZONE * 0.9).toFloat()
        assertEquals(0.0, touchTarget(TouchHold(1, inside, 0), 0), 1e-9)             // up to 6 % of the throw: nothing (no lean at 0 s)
        val beyond = (TOUCH_FULL_DRAG_DP * 0.5).toFloat()
        val expected = (0.5 - TOUCH_DEADZONE) / (1 - TOUCH_DEADZONE)                  // linear after it, like the tilt
        assertEquals(expected, touchTarget(TouchHold(1, beyond, 0), 0), 1e-6)
    }

    @Test fun theAnchorTrailsTheFingerSoTurningBackIsShort() {
        val f = TouchFinger(1, 500f, 0)
        f.move(500f + 3 * 55f, 55f)                      // far beyond full
        assertEquals(55f, f.dragDp(1f), 1e-3f)           // full, no more
        f.move(500f + 3 * 55f - 20f, 55f)                // 20 px back
        assertEquals(35f, f.dragDp(1f), 1e-3f)
        f.move(500f + 2 * 55f - 55f * 2, 55f)            // far back the other way: full left
        assertEquals(-55f, f.dragDp(1f), 1e-3f)
    }

    @Test fun theSteeringBuildsUpQuicklyButSmoothlyWithoutOvershoot() {
        val s = TouchSteer()
        var prev = 0.0; var first = 0.0; var tenth = 0.0; var peak = 0.0
        for (i in 0 until 120) {
            val v = s.step(1.0, dt)
            if (i == 0) first = v
            if (i == 9) tenth = v
            assertTrue("never goes back while building up", v >= prev - 1e-9)
            prev = v; peak = maxOf(peak, v)
        }
        assertTrue("no jump on the first frame: $first", first < 0.05)
        assertTrue("brisk: 0.17 s in, it is well on its way: $tenth", tenth > 0.6)
        assertTrue("no overshoot: $peak", peak <= 1.0 + 1e-9)
        assertTrue("it gets there: $prev", prev > 0.98)
    }

    @Test fun releaseLetsGoGraduallyAndEndsStraight() {
        val s = TouchSteer()
        repeat(120) { s.step(1.0, dt) }
        var v = 1.0
        repeat(6) { v = s.step(0.0, dt) }            // 0.1 s after the release
        assertTrue("still turning: $v", v > 0.4)
        repeat(180) { v = s.step(0.0, dt) }
        assertEquals(0.0, v, 1e-9)
    }

    @Test fun goingOverToTheOtherSideIsOneSmoothSweep() {
        val s = TouchSteer()
        repeat(120) { s.step(-1.0, dt) }
        var prev = s.step(-1.0, dt); var worst = 0.0; var crossed = false
        repeat(90) {
            val v = s.step(1.0, dt)
            worst = maxOf(worst, abs(v - prev))
            if (v > 0) crossed = true
            prev = v
        }
        assertTrue("it does cross over", crossed)
        assertTrue("no frame jumps: $worst", worst < 0.22)
        assertTrue(prev > 0.95)
    }

    @Test fun withTheBoostOrbTheSpringIsQuickerByTheSamePace() {
        val normal = TouchSteer(); val boosted = TouchSteer()
        repeat(6) { normal.step(1.0, dt); boosted.step(1.0, dt, BOOST_FAST) }          // 0.1 s into a turn
        val a = normal.step(1.0, dt); val b = boosted.step(1.0, dt, BOOST_FAST)
        assertTrue("quicker: $a vs $b", b > a + 0.03)
        var peak = 0.0
        val c = TouchSteer()
        repeat(120) { peak = maxOf(peak, c.step(1.0, dt, BOOST_FAST)) }
        assertTrue("still no overshoot: $peak", peak <= 1.0 + 1e-9)
    }

    @Test fun releaseIsAsQuickAsTheBuildUp() {
        val up = TouchSteer(); val down = TouchSteer()
        repeat(120) { down.step(1.0, dt) }
        repeat(12) { up.step(1.0, dt) }
        val built = up.step(1.0, dt)                        // 0.22 s in: this much of the way
        var rel = 0.0
        repeat(12) { rel = down.step(0.0, dt) }
        assertTrue("it has let go about as much: built $built, left $rel", abs((1 - rel) - built) < 0.08)
    }
}
