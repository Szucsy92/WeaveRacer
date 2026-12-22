/*
 * Weave Racer - CameraRigTest.kt
 * The camera (sim/CameraRig.kt) flown over every course behind an orb at full speed: never in the ground, a wall or a roof, always with the orb in sight, without a jerk;
 * and its reach: longer and wider with the speed.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import com.weaveracer.game.world.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.max

class CameraRigTest {
    @Test fun itNeverLeavesTheOpenAir() {
        for (c in CourseCatalog.specs.indices) for (view in listOf(CameraView.CHASE, CameraView.NEAR)) {
            val s = Simulation(); s.trackId = c; s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.RUNNING); s.race.countdown = 0.0; s.throttle = true
            val w = RaceTrack.world; val rig = CameraRig(); val t = Touch(); val k = Collision.Work(); val was = V3(); var f = 0; var hit = 0; var short = 0; var jump = 0.0; var hidden = 0
            while (!s.race.finished && s.race.lap < 1 && f < 60 * 200) {
                f++; val px = s.x; val py = s.race.y; val pz = s.z
                stepRace(s, lineSteer(s, 0.0, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60
                rig.update(s, w, view, 1.0 / 60, s.race.steerNow, 0.0, raceTop(s.difficulty), s.elapsed, emptyList())
                if (rig.eye.y < w.terrain.height(rig.eye.x, rig.eye.z) || w.collision.nearest(rig.eye.x, rig.eye.y, rig.eye.z, 0.2, t, k)) hit++
                if (rig.boom < view.back * 0.5) short++
                if (f > 2) jump = max(jump, hypot(hypot(rig.eye.x - was.x - (s.x - px), rig.eye.y - was.y - (s.race.y - py)), rig.eye.z - was.z - (s.z - pz)))
                was.set(rig.eye)
                if (rig.boom > 1.5 && w.collision.sweep(rig.eye.x, rig.eye.y, rig.eye.z, s.x, s.race.y + ORB_R, s.z, 0.05, t, k) < 0.8) hidden++
            }
            assertEquals("${w.spec.id} $view: frames in something solid", 0, hit)
            assertTrue("${w.spec.id} $view: the orb out of sight in $hidden of $f frames", hidden < f / 100)
            assertTrue("${w.spec.id} $view: the arm short in $short of $f frames", short < f / 25)
            assertTrue("${w.spec.id} $view: a jerk of $jump m", jump < 0.8)
        }
    }

    @Test fun itFallsBackAndOpensUpWithTheSpeed() {
        val s = Simulation(); s.trackId = 1; s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.RUNNING); s.race.countdown = 0.0; s.throttle = true
        val rig = CameraRig(); val w = RaceTrack.world
        rig.update(s, w, CameraView.CHASE, 1.0 / 60, 0.0, 0.0, raceTop(s.difficulty), 0.0, emptyList()); val near = rig.boom; val narrow = rig.fov
        repeat(60 * 9) { stepRace(s, lineSteer(s, 0.0, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60; rig.update(s, w, CameraView.CHASE, 1.0 / 60, 0.0, 0.0, raceTop(s.difficulty), s.elapsed, emptyList()) }
        assertTrue("the arm: $near -> ${rig.boom}", rig.boom > near * 1.10); assertTrue("the view: $narrow -> ${rig.fov}", rig.fov > narrow + 12)
    }
}
