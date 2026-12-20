/*
 * Weave Racer - TracksTest.kt (unit test)
 * Tests: the four courses (sim/Tracks.kt): each closed, smooth and of a fair length, the random pick, the jump ramps and tunnels laid on the
 * course, the pod able to ride each course's whole length (no rock but the tunnels' own, and in them the way), the net rules carrying the course.
 * Written without compiling or running anything.
 */
package com.weaveracer.game

import com.weaveracer.game.net.RaceRules
import com.weaveracer.game.net.Start
import com.weaveracer.game.net.Entry
import com.weaveracer.game.net.encodeStart
import com.weaveracer.game.net.newCode
import com.weaveracer.game.net.parseStart
import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class TracksTest {
    private fun everyCourse(body: (Int) -> Unit) {
        try { for (k in 0 until Tracks.count) { RaceTrack.select(k); World.useCourse(true); body(k) } } finally { RaceTrack.select(0); World.useCourse(false) }
    }

    @Test fun thereAreFourCoursesEachClosedAndFair() {
        assertEquals(4, Tracks.count)
        everyCourse { k ->
            val n = RaceTrack.size
            assertTrue("$k length ${RaceTrack.length}", RaceTrack.length in 1400.0..2400.0)
            assertTrue(hypot(RaceTrack.xs[0] - RaceTrack.xs[n - 1], RaceTrack.zs[0] - RaceTrack.zs[n - 1]) < 3.0)
            val tight = RaceTrack.tightestRadius()
            assertTrue("$k: the tightest corner is $tight m", tight in 45.0..160.0)
        }
    }

    @Test fun theRandomPickNeverRepeatsAndReachesEveryCourse() {
        val rnd = Random(7)
        val seen = HashSet<Int>(); var prev = -1
        repeat(200) { val k = Tracks.random(prev, rnd); assertTrue(k != prev); assertTrue(k in 0 until Tracks.count); seen += k; prev = k }
        assertEquals(Tracks.count, seen.size)
    }

    @Test fun theFeaturesKeepOffTheStartStretch() {
        everyCourse { k ->
            val d = RaceTrack.def
            val len = RaceTrack.length
            fun ok(a: Double, b: Double) = a > 90.0 && b < len - 130.0
            for (r in d.ramps) assertTrue("$k ramp row at ${r.at}", ok(r.at - 28.0, r.at + 45.0))
            for (t in d.tunnels) assertTrue("$k tunnel at $t", ok(t - 58.0, t + 58.0))
            for (p in d.pads) assertTrue("$k pad at $p", p > 50.0 && p < len - 100.0)
            for (f in d.relief) {
                val i = ((f.center / (2 * Math.PI)) * RaceTrack.size).toInt()
                val a = RaceTrack.along[i]
                assertTrue("$k relief at $a", ok(a - f.halfLen, a + f.halfLen))
            }
        }
    }

    @Test fun theTunnelsLieOnStraightStretchesAndTheCourseRunsThroughTheirWay() {
        everyCourse { k ->
            for ((n, tn) in RaceTrack.tunnels.withIndex()) {
                val h = tn.hill
                var s = -COURSE_TUNNEL_REACH
                while (s <= COURSE_TUNNEL_REACH) {
                    val i = RaceTrack.indexAt(RaceTrack.def.tunnels[n] + s)
                    val l = h.across(RaceTrack.xs[i], RaceTrack.zs[i])
                    assertTrue("$k tunnel $n: the course is ${abs(l)} m off the way's axis at $s", abs(l) < 5.0)
                    s += 6.0
                }
            }
        }
    }

    @Test fun thePodCanRideEveryCourseOnItsMiddleLine() {
        everyCourse { k ->
            var i = 0
            while (i < RaceTrack.size) {
                val x = RaceTrack.xs[i]; val z = RaceTrack.zs[i]
                assertTrue("$k: rock on the middle line at sample $i", World.pushOut(x, z, groundHeight(x, z), POD_RADIUS + POD_ROCK_MARGIN, false) == null)
                assertTrue("$k: water at sample $i", World.waterAt(x, z) == null)
                i += 4
            }
        }
    }

    @Test fun theRampsAndTunnelsAreTheCoursesOwn() {
        everyCourse { k ->
            val d = RaceTrack.def
            assertEquals(d.ramps.sumOf { it.lats.size }, RaceTrack.ramps.size)
            assertEquals(d.tunnels.size, RaceTrack.tunnels.size)
            // a ramp raises the ground at its lip
            for (r in RaceTrack.ramps) {
                val x = r.x + r.dx * (RAMP_LEN - 1.0); val z = r.z + r.dz * (RAMP_LEN - 1.0)
                assertTrue("$k: no ramp at ${r.x}, ${r.z}", World.rampRise(r, x, z) > 2.0)
                assertTrue(World.rampsNear(r.x, r.z, 60.0, 16).any { it === r })
            }
            // a tunnel is in the way of a tree, and dark inside
            for (tn in RaceTrack.tunnels) {
                assertTrue(World.inTunnel(tn.x, tn.z) > 0.9)
                assertFalse(World.keeps(Tree(tn.x, tn.z, 1.0, "t")))
                assertNotNull(World.courseTunnelAt(tn.x, tn.z))
            }
        }
    }

    @Test fun theNetRulesCarryTheCourse() {
        val st = Start(newCode(), 5, listOf(Entry(newCode(12), "a", 0), Entry(newCode(12), "b", 1)), RaceRules(3, 1, 1, 2))
        val back = parseStart(encodeStart(st))
        assertNotNull(back)
        assertEquals(2, back!!.rules.track)
    }
}
