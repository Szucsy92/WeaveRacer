/*
 * Weave Racer - AiLifeTest.kt
 * The computer pods' living line (sim/Race.kt, AiLife): the Follow orb's winding as a bias on the heading, a pace that breathes, a steering that
 * changes only so fast; and no two pods alike.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.AI_SLEW_OPEN
import com.weaveracer.game.sim.AiLife
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AiLifeTest {
    @Test fun itWindsSmoothlyAndNoTwoPodsAreAlike() {
        val a = AiLife("ai1".hashCode()); val b = AiLife("ai2".hashCode())
        val dt = 1.0 / 60
        var t = 0.0; var diff = 0.0; var peak = 0.0; var last = 0.0; var step = 0.0
        while (t < 90.0) {
            val x = a.bias(dt, t, 40.0, 1.0); val y = b.bias(dt, t, 40.0, 1.0)
            diff += abs(x - y); peak = max(peak, abs(x)); step = max(step, abs(x - last)); last = x
            t += dt
        }
        assertTrue("it winds: peak $peak", peak > 0.05)
        assertTrue("but gently: peak $peak", peak < 0.9)
        assertTrue("never a kink: a frame's change $step", step < 0.02)
        assertTrue("two pods differ: ${diff / (90.0 / dt)}", diff / (90.0 / dt) > 0.01)
    }

    @Test fun theWindingFadesAtTheVergeAndWhereTheWayIsShort() {
        val a = AiLife(7)
        val dt = 1.0 / 60
        var t = 0.0; var peakVerge = 0.0
        while (t < 60.0) { peakVerge = max(peakVerge, abs(a.bias(dt, t, 40.0, 0.0))); t += dt }
        assertEquals("at the verge there is none", 0.0, peakVerge, 1e-9)
    }

    @Test fun thePaceBreathesALittle() {
        val a = AiLife(3)
        var lo = 9.0; var hi = 0.0
        var t = 0.0
        while (t < 300.0) { val p = a.pace(t); lo = min(lo, p); hi = max(hi, p); t += 0.1 }
        assertTrue("breathes: $lo .. $hi", hi - lo > 0.04)
        assertTrue("but little: $lo .. $hi", lo > 0.92 && hi < 1.08)
    }

    @Test fun theSteeringChangesOnlySoFast() {
        val a = AiLife(5)
        val dt = 1.0 / 60
        var prev = a.steer; var worst = 0.0
        for (k in 0 until 120) { val s = a.slewed(if ((k / 30) % 2 == 0) 1.0 else -1.0, dt, false); worst = max(worst, abs(s - prev)); prev = s }
        assertTrue("open: at most $AI_SLEW_OPEN per second, got ${worst * 60}", worst * 60 <= AI_SLEW_OPEN + 1e-6)
    }
}
