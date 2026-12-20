/*
 * Weave Racer - CourseReliefTest.kt (unit test)
 * Tests: the course race's own ground (sim/CourseRelief.kt): hills the course climbs over, gorges it runs through, a flat start,
 * a gentle enough slope everywhere, the same radius as the course's own samples. Written without compiling or running anything.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.CourseRelief
import com.weaveracer.game.sim.RaceTrack
import com.weaveracer.game.sim.Tracks
import com.weaveracer.game.sim.World
import com.weaveracer.game.sim.groundHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class CourseReliefTest {
    /** Runs [body] on every course, and leaves the first one in use. */
    private fun everyCourse(body: (Int) -> Unit) {
        try { for (k in 0 until Tracks.count) { RaceTrack.select(k); body(k) } } finally { RaceTrack.select(0); World.useCourse(false) }
    }

    /** The point [off] m across the course (+ outwards) from sample [i]. */
    private fun at(i: Int, off: Double): Pair<Double, Double> =
        (RaceTrack.xs[i] + RaceTrack.dzs[i] * off) to (RaceTrack.zs[i] - RaceTrack.dxs[i] * off)

    @Test fun theRadiusIsTheCoursesOwn() {
        everyCourse { k ->
            for (i in 0 until RaceTrack.size step 50) {
                val t = 2 * PI * i / RaceTrack.size
                assertEquals(hypot(RaceTrack.xs[i], RaceTrack.zs[i]), CourseRelief.radius(t), 1e-6)
            }
        }
    }

    @Test fun theStartStretchStaysFlat() {
        everyCourse { k ->
            // 90 m before the line to 60 m after it, a long way to each side
            val n = RaceTrack.size
            for (i in (n - 100 until n) + (0 until 70)) for (off in listOf(-70.0, -35.0, 0.0, 35.0, 70.0)) {
                val (x, z) = at(i, off)
                assertEquals("rise at the start, sample $i, $off m", 0.0, CourseRelief.rise(x, z), 1e-9)
            }
        }
    }

    @Test fun hillsRiseOverTheCourseAndGorgesLeaveItsFloorAlone() {
        var hillTop = 0.0; var gorgeFloor = 0.0; var gorgeBank = 0.0
        for (i in 0 until RaceTrack.size) {
            val t = 2 * PI * i / RaceTrack.size
            for (f in RaceTrack.def.relief) {
                var dt = t - f.center; while (dt > PI) dt -= 2 * PI; while (dt < -PI) dt += 2 * PI
                if (abs(dt) > 0.02) continue   // the feature's middle
                val (cx, cz) = at(i, 0.0); val (bx, bz) = at(i, 36.0)
                if (!f.gorge) hillTop = maxOf(hillTop, CourseRelief.rise(cx, cz))
                else { gorgeFloor = maxOf(gorgeFloor, CourseRelief.rise(cx, cz)); gorgeBank = maxOf(gorgeBank, CourseRelief.rise(bx, bz)) }
            }
        }
        assertTrue("no hill on the course: $hillTop", hillTop > 6.0)
        assertEquals("a gorge's floor is not plain: $gorgeFloor", 0.0, gorgeFloor, 1e-9)
        assertTrue("no banks: $gorgeBank", gorgeBank > 5.0)
    }

    @Test fun theGroundIsGentleEnoughToRide() {
        everyCourse { k ->
            var steepest = 0.0
            for (i in 0 until RaceTrack.size step 4) for (off in -90..90 step 6) {
                val (x, z) = at(i, off.toDouble())
                val e = 0.5
                val gx = (CourseRelief.rise(x + e, z) - CourseRelief.rise(x - e, z)) / (2 * e)
                val gz = (CourseRelief.rise(x, z + e) - CourseRelief.rise(x, z - e)) / (2 * e)
                steepest = maxOf(steepest, hypot(gx, gz))
                assertTrue(CourseRelief.rise(x, z) >= 0.0)
            }
            assertTrue("too steep: $steepest", steepest < 1.0)
        }
    }

    @Test fun nothingBeyondItsReach() {
        everyCourse { k ->
            for (i in 0 until RaceTrack.size step 25) {
                val (x, z) = at(i, CourseRelief.REACH + 20.0)
                assertEquals(0.0, CourseRelief.rise(x, z), 1e-9)
            }
        }
    }

    @Test fun theGroundHeightHasItInTheCourseRace() {
        val i = (RaceTrack.def.relief[0].center / (2 * PI) * RaceTrack.size).toInt()   // the middle of the first hill
        val (x, z) = at(i, 0.0)
        try {
            World.useCourse(true)
            val rise = CourseRelief.rise(x, z)
            assertTrue("no hill here: $rise", rise > 6.0)
            // the ground there is the rolling hills + the small bumps (+-0.7) + the relief
            assertTrue(groundHeight(x, z) - World.hillHeight(x, z) > rise - 0.7)
            World.useCourse(false)
            assertTrue(groundHeight(x, z) - World.hillHeight(x, z) < 2.0)   // (the free ride has none of it)
        } finally { World.useCourse(false) }
    }
}
