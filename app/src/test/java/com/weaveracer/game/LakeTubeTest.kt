package com.weaveracer.game

import com.weaveracer.game.sim.Courses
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
}
