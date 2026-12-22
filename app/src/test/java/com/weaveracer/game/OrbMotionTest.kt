/*
 * Weave Racer - OrbMotionTest.kt
 * How the orb moves on the ground (sim/OrbMotion.kt): it gathers speed downhill, rolls back off a slope it cannot climb, leaves the ground at a lip and comes down
 * again, goes round a loop with its head down, and its way of standing never jumps (a slip in the pipe once threw the camera about).
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import com.weaveracer.game.world.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class OrbMotionTest {
    private fun on(id: String): Simulation {
        val s = Simulation(); s.trackId = CourseCatalog.specs.indexOfFirst { it.id == id }; s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.RUNNING); s.race.countdown = 0.0
        return s
    }

    @Test fun itGathersSpeedDownTheMountain() {
        val s = on("mountains"); s.throttle = true; var top = 0.0
        repeat(60 * 60) { stepRace(s, lineSteer(s, 0.0, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60; top = max(top, s.race.speed) }
        assertTrue("faster than the engines alone make it: $top", top > raceTop(Difficulty.NORMAL) * 1.1)
    }

    @Test fun itRollsBackOffASlopeItCannotClimb() {
        val s = on("canyon"); val w = RaceTrack.world; val g = w.terrain; val n = V3()
        // a bank beside the way, steep but not a wall
        var bx = 0.0; var bz = 0.0; var found = false
        loop@ for (i in 200 until w.main.n step 7) for (side in -1..1 step 2) for (d in 8..26 step 3) {
            val r = V3(); w.main.right(i, r); val x = w.main.x[i] + r.x * side * (w.main.half[i] + d); val z = w.main.z[i] + r.z * side * (w.main.half[i] + d); g.normal(x, z, n)
            if (n.y in 0.76..0.84) { bx = x; bz = z; found = true; break@loop }
        }
        assertTrue(found)
        val o = s.race.orb; g.normal(bx, bz, n); s.x = bx; s.z = bz; o.y = g.height(bx, bz) + 0.05; o.v.set(0.0, 0.0, 0.0); o.nose.set(-n.x, 0.0, -n.z).unit(); o.up.set(n); o.air = 0.0; o.placed = false
        val y0 = o.y; s.throttle = false; var low = 99999.0
        repeat(120) { stepRace(s, 0.0, 1.0 / 60); s.elapsed += 1.0 / 60; low = min(low, o.y) }
        assertTrue("it stands on the slope: $y0 -> $low", low < y0 - 1.0)
    }

    @Test fun itFliesOffALipAndLands() {
        val s = on("waves"); s.throttle = true; var air = 0.0; var landed = false
        repeat(60 * 40) { val was = s.race.air; stepRace(s, lineSteer(s, 0.0, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60; air = max(air, s.race.air); if (was > 0.4 && s.race.air <= 0.0) landed = true }
        assertTrue("$air s in the air", air > 0.6); assertTrue(landed)
    }

    @Test fun itGoesRoundTheLoopWithItsHeadDownAndNeverTwitches() {
        for (id in listOf("coaster", "canyon")) {
            val s = on(id); s.throttle = true; var low = 1.0; var twist = 1.0; val old = V3(); var first = true; var t = 0.0; val r = s.race
            while (!r.finished && t < 300) {
                stepRace(s, lineSteer(s, 0.0, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60; t += 1.0 / 60
                val o = r.orb; low = min(low, o.up.y)
                if (o.held && !first) twist = min(twist, o.up.dot(old)); old.set(o.up); first = !o.held
            }
            assertTrue(r.finished)
            if (id == "coaster") assertTrue("never upside down: $low", low < -0.9)
            assertTrue("$id: its up jumped (cos $twist)", twist > 0.80)
        }
    }
}
