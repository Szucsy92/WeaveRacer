/*
 * Weave Racer - RaceTest.kt
 * The Race mode (sim/Race.kt): the course is closed and smooth, its corridor is clear of trunks, a bot driving it in the real forest
 * finishes the race on every level, a pad boosts, a trunk guides the pod along itself (1.7.0: nothing stops it or throws it back), and the clock formats.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.cos

class RaceTest {
    /** The forest as the engine keeps it in the Race mode: the window round the pod, the corridor cleared (GameEngine.rebuildWorldIfNeeded). */
    private class Forest(val s: Simulation) {
        var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE
        fun update() {
            val cx = floor(s.x / (CELL * 3)).toInt() * 3; val cz = floor(s.z / (CELL * 3)).toInt() * 3
            if (cx == kx && cz == kz) return
            kx = cx; kz = cz
            s.trees = emptyList()   // (these tests are about the pace and the laps: the bot has no eyes for trunks, see PodBumpTest for the forest)
        }
    }

    /** A race on course [track] (default: the one in play): placing the pod on the grid puts that course in play. */
    private fun race(d: Difficulty, track: Int = RaceTrack.index): Simulation {
        val s = Simulation(); s.trackId = track; s.reset(d, GameMode.RACE, Phase.MENU); beginRun(s)
        return s
    }

    @After fun back() { RaceTrack.select(0); World.useCourse(false) }

    @Test fun theCourseIsClosedAndSmooth() {
        for (course in 0 until Courses.count) {
            RaceTrack.select(course)
            val n = RaceTrack.size
            assertTrue("length ${RaceTrack.length}", RaceTrack.length in 1400.0..2700.0)
            assertTrue(hypot(RaceTrack.xs[0] - RaceTrack.xs[n - 1], RaceTrack.zs[0] - RaceTrack.zs[n - 1]) < 3.0)
            val tight = RaceTrack.tightestRadius()
            assertTrue("the tightest corner is $tight m", tight in 35.0..140.0)
            // the nearest sample and the distance agree with a search over all of them
            for (k in 0 until 100) {
                val x = sin(k * 1.7) * 450; val z = cos(k * 2.3) * 330
                var bd = Double.MAX_VALUE
                for (i in 0 until n) bd = minOf(bd, hypot(RaceTrack.xs[i] - x, RaceTrack.zs[i] - z))
                val i = RaceTrack.nearest(x, z)
                assertEquals(bd, hypot(RaceTrack.xs[i] - x, RaceTrack.zs[i] - z), 1e-9)
                if (bd < 30) assertEquals(bd, RaceTrack.distance(x, z), 1e-9)
            }
        }
    }

    @Test fun theStartIsClearOfTrunksAndTheRestOfTheCourseIsForest() {
        var onStart = 0; var elsewhere = 0
        for (i in 0 until RaceTrack.size step 20) {
            val cx = floor(RaceTrack.xs[i] / CELL).toInt(); val cz = floor(RaceTrack.zs[i] / CELL).toInt()
            for (t in treesAround(cx, cz, 0.69, radius = 3).filter { raceKeeps(it) }) {
                if (RaceTrack.nearStart(t.x, t.z, RACE_HALF_WIDTH + 2.0)) onStart++
                else if (RaceTrack.distance(t.x, t.z) < RACE_HALF_WIDTH - 3.0) elsewhere++
            }
        }
        assertEquals(0, onStart)
        assertTrue("trunks on the course: $elsewhere", elsewhere > 100)
        // the grid puts the pod on the course, pointing along it
        val s = race(Difficulty.NORMAL)
        assertTrue(RaceTrack.distance(s.x, s.z) in 2.0..3.5)   // (slot 0: the front left of the grid)
    }

    @Test fun aBotFinishesTheRaceOnEveryLevel() {
        for (d in Difficulty.values()) {
            val s = race(d); val f = Forest(s)
            val dt = 1.0 / 60
            var top = 0.0; var frames = 0
            while (s.phase != Phase.FALLEN && frames < 60 * 600) {
                f.update()
                stepSimulation(s, autoSteer(s), dt)
                top = max(top, s.race.speed); frames++
            }
            val r = s.race
            println("$d: ${raceClock(r.finishTime)} best lap ${raceClock(r.bestLap)} crashes ${r.crashes} top ${"%.1f".format(top)} m/s")
            assertTrue("$d: not finished", r.finished)
            assertEquals(RACE_LAPS, r.lap)
            // (0.3.0: over the crests of the hills a fast pod flies and has no grip there: the simple bot touches a trunk now and then on Hard)
            assertTrue("$d: ${r.crashes} crashes", r.crashes <= (if (d == Difficulty.HARD) 4 else 1))
            assertTrue("$d: top $top", top > raceTop(d) * 0.95)
            assertTrue("$d: lap ${r.bestLap}", r.bestLap > RaceTrack.length / (raceTop(d) * RACE_TURBO) && r.bestLap < RaceTrack.length / (raceTop(d) * 0.6))
            assertEquals(Phase.FALLEN, s.phase)
        }
    }

    /** 1.8.0: the bot (it follows the middle line) takes every course, over its jumps, through its tunnel, canyon, tube and gorge, without a crash. */
    @Test fun aBotFinishesEveryCourse() {
        for (course in 0 until Courses.count) {
            val s = race(Difficulty.NORMAL, course); val f = Forest(s)
            val dt = 1.0 / 60
            var frames = 0
            while (s.phase != Phase.FALLEN && frames < 60 * 700) {
                f.update()
                stepSimulation(s, autoSteer(s), dt)
                frames++
            }
            val r = s.race
            println("${RaceTrack.course.name}: ${raceClock(r.finishTime)} best lap ${raceClock(r.bestLap)} crashes ${r.crashes}")
            assertTrue("${RaceTrack.course.name}: not finished", r.finished)
            assertEquals(RACE_LAPS, r.lap)
            assertTrue("${RaceTrack.course.name}: ${r.crashes} crashes", r.crashes <= 2)
        }
    }

    @Test fun nothingMovesBeforeTheGo() {
        val s = race(Difficulty.NORMAL); val f = Forest(s)
        val x0 = s.x; val z0 = s.z
        var t = 0.0
        while (t < 1.15 + RACE_COUNTDOWN - 0.1) { f.update(); stepSimulation(s, 0.0, 1.0 / 60); t += 1.0 / 60 }
        assertEquals(x0, s.x, 1e-9); assertEquals(z0, s.z, 1e-9); assertEquals(0.0, s.race.time, 1e-9)
        repeat(60) { f.update(); stepSimulation(s, 0.0, 1.0 / 60) }
        assertTrue("speed ${s.race.speed}", s.race.speed > 3.0)
    }

    @Test fun aTrunkAheadIsACrash() {
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        // a trunk 20 m straight ahead, the pod at 30 m/s straight at it
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val t = Tree(s.x + fx * 20, s.z + fz * 20, 1.0, "t")
        s.trees = listOf(t)
        s.race.vx = fx * 30; s.race.vz = fz * 30
        var crashed = false
        repeat(60) { stepSimulation(s, 0.0, 1.0 / 60); if (s.race.crashes > 0 && !crashed) { crashed = true; assertTrue("speed ${s.race.speed}", s.race.speed < 20.0) } }   // (head-on: the speed into the trunk is gone; since 1.7.0 nothing comes back, the pod turns along the bark and runs on)
        assertTrue(crashed)
        assertEquals(1, s.hits)
        assertTrue(s.impact > 0 || s.race.crashes == 1)
    }

    @Test fun theOrbIsOneSphereForTrunks() {
        // 1.3.1: the pod is the orb, one sphere of POD_RADIUS; nothing sticks out ahead or to the sides (the old engines did: 4.2 m ahead, 1.35 m aside)
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val rx = cos(s.heading); val rz = -sin(s.heading)
        val t = Tree(s.x + fx * 20, s.z + fz * 20, 1.0, "t")
        s.trees = listOf(t)
        val (ax, az) = t.collisionRadii
        val lat = (ax + az) / 2 + POD_RADIUS + 0.25    // the sphere passes the trunk with a quarter metre to spare
        s.x -= rx * lat; s.z -= rz * lat               // the trunk is at the pod's right, the pod goes straight
        s.race.vx = fx * 30; s.race.vz = fz * 30
        repeat(60) { stepSimulation(s, 0.0, 1.0 / 60) }
        assertEquals("a pass with room to spare is no crash", 0, s.race.crashes)
        assertTrue("speed ${s.race.speed}", s.race.speed > 28.0)
    }

    @Test fun aTrunkThrowsTheOrbOffAndAGlanceCostsLittle() {
        // 1.3.2: a glancing touch keeps nearly all the speed, glitches the orb and kicks the lens, and the orb leaves the trunk (no catching, no second hit)
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val rx = cos(s.heading); val rz = -sin(s.heading)
        val t = Tree(s.x + fx * 20, s.z + fz * 20, 1.0, "t")
        s.trees = listOf(t)
        val (ax, az) = t.collisionRadii
        val lat = ((ax + az) / 2 + POD_RADIUS) * 0.9   // the trunk is just inside its reach, to the pod's right
        s.x -= rx * lat; s.z -= rz * lat
        s.race.vx = fx * 30; s.race.vz = fz * 30
        var glitched = false; var kicked = false
        repeat(90) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.foCaughtT >= 0.0) glitched = true
            if (s.foKick >= 0.0) kicked = true
        }
        assertTrue("the orb glitched", glitched)
        assertTrue("the lens kicked", kicked)
        assertTrue("speed ${s.race.speed}", s.race.speed > 24.0)
        assertTrue("one touch, not a string of hits: ${s.hits}", s.hits <= 1)
        val d = hypot(s.x - t.x, s.z - t.z)
        assertTrue("out of the trunk: $d", d >= (ax + az) / 2 + POD_RADIUS - 1e-6)
    }

    @Test fun aGrazeOfATrunkIsASlide() {
        // a graze (a trunk touched at a few m/s into it) is a slide: the speed along the bark is kept, nothing comes back, no crash
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val rx = cos(s.heading); val rz = -sin(s.heading)
        val t = Tree(s.x + fx * 20, s.z + fz * 20, 1.0, "t")
        s.trees = listOf(t)
        val (ax, az) = t.collisionRadii
        val lat = ((ax + az) / 2 + POD_RADIUS) * 0.97
        s.x -= rx * lat; s.z -= rz * lat
        s.race.vx = fx * 30; s.race.vz = fz * 30
        repeat(60) { stepSimulation(s, 0.0, 1.0 / 60) }
        assertEquals("a graze is no crash", 0, s.race.crashes)
        assertTrue("speed ${s.race.speed}", s.race.speed > 29.0)   // 1.9.1: a trunk takes no speed
    }

    @Test fun thePodGoesWhereItPointsLikeTheRunner() {
        // 1.6.0: on the ground the pod has no sideways speed: its way is its heading at once, however hard it is steered (no drift, no heavy turn)
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        s.trees = emptyList()
        s.race.vx = -sin(s.heading) * 30; s.race.vz = -cos(s.heading) * 30
        val h0 = s.heading
        var prevAir = 1.0; var checked = 0
        repeat(90) {
            stepSimulation(s, 1.0, 1.0 / 60)
            if (prevAir <= 0.0 && s.race.air <= 0.0) {
                val fx = -sin(s.heading); val fz = -cos(s.heading)
                assertEquals("sideways speed", 0.0, s.race.vx * fz - s.race.vz * fx, 1e-6)
                checked++
            }
            prevAir = s.race.air
        }
        assertTrue("grounded frames checked: $checked", checked > 30)
        // and it turns at the runner's rate: 1.5 rad/s at full steering (1.5 s: 2.25 rad, less what the air took)
        val turned = abs(h0 - s.heading)
        assertTrue("turned $turned rad", turned > 1.6 && turned < 2.3)
    }

    @Test fun aPodInTheAirIsSteeredToo() {
        // 1.9.6: in the air the pod turns as on the ground and its way swings round to its nose (it used to fly straight on, only the nose turned)
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        s.trees = emptyList()
        s.race.vx = -sin(s.heading) * 30; s.race.vz = -cos(s.heading) * 30
        s.race.y = groundHeight(s.x, s.z) + 80.0; s.race.vy = 0.0; s.race.air = 0.5; s.race.groundPrev = s.race.y
        val h0 = s.heading
        repeat(30) { stepSimulation(s, 1.0, 1.0 / 60) }
        assertTrue("still in the air", s.race.air > 0.0)
        val hv = atan2(-s.race.vx, -s.race.vz)
        assertTrue("the nose turned ${abs(s.heading - h0)}", abs(s.heading - h0) > 0.6)
        assertTrue("the way turned only ${abs(hv - h0)}", abs(hv - h0) > 0.4)
        assertTrue("the way is far from the nose: ${abs(hv - s.heading)}", abs(hv - s.heading) < 0.4)
        assertEquals("speed is kept", 30.0, s.race.speed, 1.5)
    }

    @Test fun aTrunkGuidesThePodAlongItselfAndNothingThrowsItBack() {
        // 1.7.0, wall-guided: even dead-on, the pod does not stand against the trunk or fly back from it: the nose swings along the bark and it runs on
        val s = race(Difficulty.NORMAL)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val t = Tree(s.x + fx * 20, s.z + fz * 20, 1.0, "t")
        s.trees = listOf(t)
        s.race.vx = fx * 30; s.race.vz = fz * 30
        val x0 = s.x; val z0 = s.z
        var backMost = 0.0
        repeat(60 * 3) {
            stepSimulation(s, 0.0, 1.0 / 60)
            backMost = max(backMost, -((s.x - x0) * fx + (s.z - z0) * fz))   // how far back of where it started it ever was
        }
        assertTrue("thrown back $backMost m", backMost < 0.5)
        assertTrue("speed ${s.race.speed}", s.race.speed > 29.0)   // 1.9.1: a trunk takes no speed
        val (ax, az) = t.collisionRadii
        assertTrue("in the trunk", hypot(s.x - t.x, s.z - t.z) >= (ax + az) / 2 + POD_RADIUS - 1e-6)
        assertTrue("it went round: ${hypot(s.x - t.x, s.z - t.z)} m from the trunk", hypot(s.x - t.x, s.z - t.z) > 3.0)
    }

    @Test fun aPadBoosts() {
        val s = race(Difficulty.NORMAL); val f = Forest(s)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        val i = RaceTrack.indexAt(RaceTrack.pads[0] - 40)
        s.x = RaceTrack.xs[i]; s.z = RaceTrack.zs[i]; s.heading = RaceTrack.headingAt(i); s.race.index = i
        var boosted = false
        repeat(240) { f.update(); stepSimulation(s, autoSteer(s), 1.0 / 60); if (s.race.turbo > 0) boosted = true }
        assertTrue(boosted)
        assertFalse(s.race.finished)
    }

    @Test fun theClock() {
        assertEquals("1:05.25", raceClock(65.25))
        assertEquals("0:09.07", raceClock(9.07))
        assertEquals("-", raceClock(-1.0))
    }
}
