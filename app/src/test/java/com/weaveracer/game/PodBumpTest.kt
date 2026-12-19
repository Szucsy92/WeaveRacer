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
}
