/*
 * Weave Racer - PodBumpTest.kt
 * The pods are solid (sim/Race.kt): they cannot pass through each other, a hard touch is a hit that starts the Woodland catch (the orb slides
 * apart, then the lens kicks) and costs speed, and the pod that is rammed loses more and hurts for a while.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals

class PodBumpTest {
    /** The player on the grid and one remote pod [gap] m ahead of it (a remote pod is moved by the test, as the network moves it). */
    private fun pair(gap: Double): Pair<Simulation, Rival> {
        val s = Simulation()
        s.raceField = listOf(RivalSpec("r1", "Rem", RivalKind.REMOTE, slot = 1, colour = 1)); s.raceSlot = 0
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        val rv = s.rivals[0]
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        rv.x = s.x + fx * gap; rv.z = s.z + fz * gap; rv.heading = s.heading
        rv.race.settle(rv.x, rv.z)
        s.race.countdown = 0.0
        return s to rv
    }

    @Test fun aFasterPodCannotPassThroughASlowerOne() {
        val (s, rv) = pair(6.0)
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        s.race.vx = fx * 36.0; s.race.vz = fz * 36.0
        rv.race.vx = fx * 20.0; rv.race.vz = fz * 20.0
        var minGap = 99.0; var sawCatch = false; var lowest = 99.0
        for (i in 0 until 90) {
            rv.x += rv.race.vx / 60; rv.z += rv.race.vz / 60
            stepRace(s, 0.0, 1.0 / 60)
            minGap = min(minGap, hypot(s.x - rv.x, s.z - rv.z))
            if (rv.caughtT >= 0.0) sawCatch = true
            if (sawCatch) lowest = min(lowest, s.race.speed)
        }
        assertTrue("the pods went into each other: $minGap m", minGap > 1.2)
        assertTrue("a hard touch is a hit: the rival's orb slides apart", sawCatch)
        assertTrue("and the player's: the catch has started", s.foCaughtT >= 0.0)
        assertTrue("the hit costs speed: $lowest m/s", lowest < 30.0)
    }

    @Test fun thePodThatIsRammedIsHurt() {
        val (s, rv) = pair(-3.0)   // the rival is behind the player
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        s.race.vx = fx * 20.0; s.race.vz = fz * 20.0
        rv.race.vx = fx * 36.0; rv.race.vz = fz * 36.0
        for (i in 0 until 10) {
            rv.x += rv.race.vx / 60; rv.z += rv.race.vz / 60
            stepRace(s, 0.0, 1.0 / 60)
        }
        assertTrue("rammed from behind: hurt", s.race.hurt > 0.0)
        assertTrue("the catch has started", s.foCaughtT >= 0.0)
        assertTrue("and the lens kicks with the glitch", s.foKick >= 0.0)
    }

    @Test fun aSoftTouchIsNoHit() {
        val (s, rv) = pair(2.5)
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        s.race.vx = fx * 38.0; s.race.vz = fz * 38.0       // (the top speed: it does not pull away or run into the other)
        rv.race.vx = fx * 36.5; rv.race.vz = fz * 36.5
        for (i in 0 until 30) {
            rv.x += rv.race.vx / 60; rv.z += rv.race.vz / 60
            stepRace(s, 0.0, 1.0 / 60)
        }
        assertTrue("closing at 1.5 m/s is not a hit", s.foCaughtT < 0.0 && s.race.hurt == 0.0)
    }

    @Test fun theComputerPodsKeepApart() {
        val s = Simulation()
        s.raceField = aiField(5, Difficulty.NORMAL); s.raceSlot = 0
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0
        var minGap = 99.0
        for (frame in 0 until 60 * 40) {
            stepRace(s, autoSteer(s), 1.0 / 60)
            if (frame < 120) continue   // (the grid itself: they start close, side by side)
            for (a in s.rivals.indices) for (b in a + 1 until s.rivals.size)
                minGap = min(minGap, hypot(s.rivals[a].x - s.rivals[b].x, s.rivals[a].z - s.rivals[b].z))
        }
        assertTrue("two computer pods went into each other: $minGap m", minGap > 0.8)
    }

    @Test fun theOrbRunsOnByItselfAtTheWoodlandPaceAndTheAcceleratorIsAPlus() {
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0
        s.throttle = false; s.brake = false
        repeat(60 * 4) { stepRace(s, 0.0, 1.0 / 60) }
        val cruise = raceCruise(s)
        assertTrue("no pedal: it runs on by itself, ${s.race.speed} m/s", s.race.speed > 9.0 && s.race.speed < cruise + 0.5)
        assertEquals("at the Woodland pace", cruise, s.race.speed, 0.5)
        // the accelerator on top
        s.throttle = true
        repeat(60 * 6) { stepRace(s, 0.0, 1.0 / 60) }
        val fast = s.race.speed
        assertTrue("accelerating: $fast m/s", fast > cruise * 1.8)
        // let go (1.9.1): the speed reached is KEPT, nothing takes it back to the pace
        s.throttle = false
        repeat(60 * 6) { stepRace(s, 0.0, 1.0 / 60) }
        assertEquals("let go: the speed is kept", fast, s.race.speed, 0.5)
    }

    @Test fun theTopSpeedIsTenPercentOverTheOldOne() {
        assertEquals(37.4, raceTop(Difficulty.EASY), 1e-9)
        assertEquals(41.8, raceTop(Difficulty.NORMAL), 1e-9)
        assertEquals(46.2, raceTop(Difficulty.HARD), 1e-9)
    }

    @Test fun theBrakeLowersTheSpeedOnlyAsFarAsItWasHeldAndTheSpeedThenStays() {
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0; s.throttle = true
        repeat(60 * 5) { stepRace(s, 0.0, 1.0 / 60) }
        val fast = s.race.speed
        s.throttle = false; s.brake = true
        repeat(30) { stepRace(s, 0.0, 1.0 / 60) }          // half a second of brake
        s.brake = false
        val level = s.race.speed
        assertTrue("the brake took speed off: $fast -> $level", level < fast - 3.0 && level > raceCruise(s) + 3.0)
        repeat(60 * 4) { stepRace(s, 0.0, 1.0 / 60) }
        assertEquals("released: the level the brake left is kept", level, s.race.speed, 0.5)
    }

    @Test fun aTrunkNeverSlowsThePod() {
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0; s.throttle = false
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val v = 30.0
        s.race.vx = fx * v; s.race.vz = fz * v
        // a trunk dead ahead, and one a little to the side of the way beyond it
        s.trees = listOf(Tree(s.x + fx * 15.0, s.z + fz * 15.0, 1.0, "t0"), Tree(s.x + fx * 45.0 + fz * 0.6, s.z + fz * 45.0 - fx * 0.6, 1.0, "t1"))
        var lowest = 99.0
        repeat(60 * 3) { stepRace(s, 0.0, 1.0 / 60); lowest = min(lowest, s.race.speed) }
        assertTrue("the pod touched a trunk: ${s.race.crashes} crashes", s.race.crashes >= 1)
        assertTrue("a trunk took speed: lowest $lowest m/s of $v", lowest > v * 0.97)
    }

    @Test fun theBrakeIsGentleAndTheOrbRunsBackToThePace() {
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0; s.throttle = true
        repeat(60 * 8) { stepRace(s, 0.0, 1.0 / 60) }
        val fast = s.race.speed
        s.throttle = false; s.brake = true
        repeat(60 * 10) { stepRace(s, 0.0, 1.0 / 60) }
        val floor = raceCruise(s) * RACE_BRAKE_FLOOR
        assertTrue("it never stops: ${s.race.speed} m/s (was $fast)", s.race.speed >= floor - 0.6 && s.race.speed < fast * 0.5)
        s.brake = false
        repeat(60 * 4) { stepRace(s, 0.0, 1.0 / 60) }
        assertEquals("released: back at the pace", raceCruise(s), s.race.speed, 0.7)
    }

    @Test fun theAcceleratorSpeedsItUpPastTheWoodlandPace() {
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0; s.throttle = true
        repeat(60 * 2) { stepRace(s, 0.0, 1.0 / 60) }
        val v0 = s.race.speed
        repeat(60) { stepRace(s, 0.0, 1.0 / 60) }
        assertTrue("held: $v0 -> ${s.race.speed} m/s", s.race.speed > v0 + 3.0 && s.race.speed > raceCruise(s) + 3.0)
    }

    @Test fun aComputerPodWindsBetweenTheTrunks() {
        val s = Simulation()
        s.raceField = aiField(1, Difficulty.NORMAL); s.raceSlot = 0
        s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); beginRun(s)
        s.race.countdown = 0.0; s.throttle = false
        s.x += 300.0   // (the player is out of the way)
        val trees = ArrayList<Tree>(); var n = 0
        for ((arc, shift) in listOf(40.0 to 0.0, 80.0 to 6.0, 120.0 to 0.0, 160.0 to 6.0)) {
            val i = RaceTrack.indexAt(arc)
            for (lat in listOf(-18.0, -6.0, 6.0, 18.0)) {
                val l = lat + shift
                trees += Tree(RaceTrack.xs[i] - RaceTrack.dzs[i] * l, RaceTrack.zs[i] + RaceTrack.dxs[i] * l, 1.0, "w${n++}")
            }
        }
        s.trees = trees
        val rv = s.rivals[0]
        var touching = 0; var frames = 0
        while (rv.race.progress() < 220.0 && frames < 60 * 40) {
            stepRace(s, 0.0, 1.0 / 60); frames++
            for (t in trees) {
                val (ax, az) = t.collisionRadii
                if (hypot(rv.x - t.x, rv.z - t.z) < (ax + az) / 2 + POD_RADIUS + 0.05) { touching++; break }
            }
        }
        assertTrue("did not get through the trunks: ${rv.race.progress()} m in $frames frames", rv.race.progress() >= 220.0)
        assertTrue("it drove at the trunks: touching in $touching frames", touching < 20)
    }
}
