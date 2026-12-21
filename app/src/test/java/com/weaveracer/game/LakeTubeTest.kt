package com.weaveracer.game

import com.weaveracer.game.sim.Courses
import com.weaveracer.game.sim.LAKE_DEPTH
import com.weaveracer.game.sim.TUBE_AXIS
import com.weaveracer.game.sim.TUBE_HEAD
import com.weaveracer.game.sim.TUBE_R
import com.weaveracer.game.sim.World
import com.weaveracer.game.sim.groundHeight
import org.junit.Assert.assertEquals
import com.weaveracer.game.sim.RaceTrack
import com.weaveracer.game.sim.TUBE_ROOM
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LakeTubeTest {
    /** A lake's tube is straight: the course must not bend out of it anywhere along its length. */
    @Test fun theCourseStaysInsideEveryTube() {
        for (n in 0 until Courses.count) {
            RaceTrack.select(n)
            for (k in RaceTrack.course.lakes) for (i in 0 until RaceTrack.size) {
                val px = RaceTrack.xs[i] - k.x; val pz = RaceTrack.zs[i] - k.z
                if (abs(px * k.dx + pz * k.dz) < k.r + 6) assertTrue("course $n leaves the tube", abs(px * k.dz - pz * k.dx) < TUBE_ROOM)
            }
        }
    }

    /** 2.1.0: the tube is twice as wide (14.4 m radius), the lake three times as deep (33 m). */
    @Test fun theTubeIsTwiceAsWideAndTheLakeThreeTimesAsDeep() {
        assertEquals(14.4, TUBE_R, 1e-9)
        assertEquals(33.0, LAKE_DEPTH, 1e-9)
        assertTrue("the glass stays under the water at the bottom", TUBE_AXIS + TUBE_R < LAKE_DEPTH)
    }

    /** The glass is a roof: over the tube's way a pod's floor may not rise past its inner top, and off the way there is no limit. */
    @Test fun theGlassIsARoofOverTheWay() {
        RaceTrack.select(0)
        World.useCourse(true); World.courseChanged()
        try {
            var seen = 0
            for (n in 0 until Courses.count) {
                RaceTrack.select(n); World.courseChanged()
                for (k in RaceTrack.course.lakes) {
                    val mx = k.x; val mz = k.z
                    val roof = World.tubeCeiling(mx, mz)
                    assertEquals("course $n: the roof over the axis", groundHeight(mx, mz) + TUBE_AXIS + TUBE_R - TUBE_HEAD, roof, 1e-6)
                    assertTrue("course $n: the roof is above the bed", roof > groundHeight(mx, mz) + 4.0)
                    assertTrue("course $n: lake bottom", groundHeight(mx, mz) <= k.level - LAKE_DEPTH + 1e-6)
                    // far off the way there is nothing to limit
                    assertTrue(World.tubeCeiling(mx + k.dz * (TUBE_R + 20.0), mz - k.dx * (TUBE_R + 20.0)) == Double.POSITIVE_INFINITY)
                    seen++
                }
            }
            assertTrue("no lake seen", seen > 0)
        } finally { World.useCourse(false) }
    }
}
