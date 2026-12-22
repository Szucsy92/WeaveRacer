package com.weaveracer.game

import com.weaveracer.game.sim.Courses
import com.weaveracer.game.sim.LAKE_DEPTH
import com.weaveracer.game.sim.Lake
import com.weaveracer.game.sim.PodBody
import com.weaveracer.game.sim.RaceState
import com.weaveracer.game.sim.RaceTrack
import com.weaveracer.game.sim.TUBE_AXIS
import com.weaveracer.game.sim.TUBE_R
import com.weaveracer.game.sim.TUBE_RIDE
import com.weaveracer.game.sim.TUBE_ROOM
import com.weaveracer.game.sim.Tube
import com.weaveracer.game.sim.World
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class LakeTubeTest {
    private class P : PodBody {
        override var x = 0.0; override var z = 0.0; override var heading = 0.0
        override val race = RaceState()
    }

    /** A lake's tube is straight: the course must not bend out of it anywhere along its length. */
    @Test fun theCourseStaysInsideEveryTube() {
        for (n in 0 until Courses.count) {
            RaceTrack.select(n)
            for (k in RaceTrack.course.lakes) for (i in 0 until RaceTrack.size) {
                val px = RaceTrack.xs[i] - k.x; val pz = RaceTrack.zs[i] - k.z
                if (abs(px * k.dx + pz * k.dz) < k.tubeLen / 2) assertTrue("course $n leaves the tube", abs(px * k.dz - pz * k.dx) < TUBE_ROOM)
            }
        }
    }

    /** The tube is twice as wide (14.4 m radius), the lake three times as deep (33 m), and on the course three times as wide, so the three times longer tube lies in it. */
    @Test fun theTubeIsWideAndLongAndTheLakeDeep() {
        assertEquals(14.4, TUBE_R, 1e-9)
        assertEquals(33.0, LAKE_DEPTH, 1e-9)
        assertTrue("the glass is under the water at the bottom", TUBE_AXIS + TUBE_R < LAKE_DEPTH)
        var seen = 0
        for (n in 0 until Courses.count) {
            RaceTrack.select(n)
            for (k in RaceTrack.course.lakes) { assertEquals(2 * k.r + 12, k.tubeLen, 1e-9); assertTrue("the lake is 3x the old 36 m: ${k.r}", k.r >= 108.0); seen++ }
        }
        assertTrue("no lake seen", seen > 0)
    }

    private fun lake() = Lake(0.0, 0.0, 108.0, 100.0, true, 0.0, -1.0)
    private fun podAt(k: Lake, u: Double, v: Double): P {
        val p = P()
        p.x = k.ax + k.dx * u; p.z = k.az + k.dz * u
        p.heading = atan2(-k.dx, -k.dz)
        p.race.vx = k.dx * v; p.race.vz = k.dz * v; p.race.inTube = true; p.race.y = World.tubeAxisY(k, u) - TUBE_RIDE - Tube.LIFT
        return p
    }
    /** How far the pod's centre is from the pipe's axis (m): it is always TUBE_RIDE. */
    private fun fromAxis(k: Lake, p: P): Double {
        val (u, l) = World.tubeLocal(k, p.x, p.z)
        return hypot(l, p.race.y + Tube.LIFT - World.tubeAxisY(k, u))
    }

    /** The pod rolls on the glass, and with the steering held it goes all the way round (over the roof) and back. */
    @Test fun aPodRollsAllTheWayRoundTheTube() {
        val k = lake()
        val p = podAt(k, 10.0, 30.0)
        Tube.begin(p, k)
        var top = 0.0; var steps = 0
        while (steps < 60 * 3) {   // steering held for 3 s
            Tube.turn(p.race, 1.0, 1.0 / 60); Tube.move(p, k, 1.0 / 60); steps++
            assertEquals("off the glass", TUBE_RIDE, fromAxis(k, p), 1e-6)
            top = maxOf(top, abs(p.race.tubeTh))
        }
        assertTrue("never reached the roof: $top", top > 2.9)
    }

    /** With the steering let go the pod runs straight on where it is, and is settled to the floor before the exit. */
    @Test fun aPodComesOutOfTheTubeOnItsFloor() {
        val k = lake()
        val p = podAt(k, 10.0, 30.0)
        Tube.begin(p, k)
        repeat(60) { Tube.turn(p.race, 1.0, 1.0 / 60); Tube.move(p, k, 1.0 / 60) }          // up the wall
        repeat(60) { Tube.turn(p.race, 0.0, 1.0 / 60); Tube.move(p, k, 1.0 / 60) }          // let go: straight on
        val th = p.race.tubeTh
        assertTrue("the nose came back: ${p.race.tubeAl}", abs(p.race.tubeAl) < 0.2)
        repeat(60) { Tube.turn(p.race, 0.0, 1.0 / 60); Tube.move(p, k, 1.0 / 60) }
        assertTrue("it stays where it is: $th -> ${p.race.tubeTh}", abs(Tube.wrap(p.race.tubeTh - th)) < 0.5)
        var guard = 0
        while (World.tubeLocal(k, p.x, p.z).first < k.tubeLen && guard++ < 60 * 30) { Tube.turn(p.race, 0.0, 1.0 / 60); Tube.move(p, k, 1.0 / 60) }
        assertTrue("never got out", guard < 60 * 30)
        assertTrue("came out up the wall: ${p.race.tubeTh}", abs(p.race.tubeTh) < 0.2)
    }

    /** A pod on the ground goes in at a mouth, not through the glass's side; one above the pipe rides over it. */
    @Test fun theGlassIsAWallFromOutside() {
        RaceTrack.select(0)
        for (n in 0 until Courses.count) {
            RaceTrack.select(n)
            World.useCourse(true); World.courseChanged()
            try {
                for (k in RaceTrack.course.lakes) {
                    val u = k.tubeLen * 0.1
                    val x = k.ax + k.dx * u + k.dz * (TUBE_R + 0.2); val z = k.az + k.dz * u - k.dx * (TUBE_R + 0.2)
                    assertTrue("no wall: pushed ${World.pushOut(x, z, k.level, 1.0, false)}", World.pushOut(x, z, k.level, 1.0, false) != null)
                    assertTrue("a pod above the pipe is stopped", World.pushOut(x, z, k.level + 2 * TUBE_AXIS + TUBE_R, 1.0, false) == null)
                    assertTrue(World.tubeState(k.ax + k.dx * u, k.az + k.dz * u, k.level, false))
                    assertTrue(!World.tubeState(k.ax - k.dx * 3.0, k.az - k.dz * 3.0, k.level, false))
                }
            } finally { World.useCourse(false) }
        }
    }
}
