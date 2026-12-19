/*
 * Weave Racer - GhostPowerUpTest.kt (unit test)
 * Tests: the Ghost power-up (through the trunks, not running out inside one) and the orbs' x-ray through the wood.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** The Ghost orb (the runner's power-up): he goes straight through the trunks, and it does not run out while he is inside one. */
class GhostPowerUpTest {
    private val dt = 1.0 / 60

    private fun runner(trees: List<Tree>): Simulation {
        val s = Simulation()
        s.reset(Difficulty.values()[1], GameMode.FREEROAM, Phase.MENU)
        s.phase = Phase.RUNNING; s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.distance = 0.0
        s.trees = trees
        return s
    }

    /** Through a trunk dead ahead: no hit, no sideways push, the heading and the line are kept (the playtest: "it bounces me off"). */
    @Test fun ghostGoesStraightThroughATrunk() {
        val s = runner(listOf(Tree(0.0, -6.0, 1.2, "t")))
        s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
        var maxSide = 0.0
        for (i in 0 until 60 * 2) { stepSimulation(s, 0.0, dt); maxSide = maxOf(maxSide, kotlin.math.abs(s.x)) }
        assertEquals(0, s.hits)
        assertTrue("pushed ${maxSide} m aside", maxSide < 1e-6)
        assertTrue("did not get past the trunk", s.z < -8.0)
        assertEquals(0.0, s.heading, 1e-9)
    }

    /** It runs out while he is inside a trunk: it lasts until he is out (no shove, no hit), then ends. */
    @Test fun ghostDoesNotRunOutInsideATrunk() {
        val s = runner(listOf(Tree(0.0, -2.0, 1.6, "t")))
        s.powerUp = PowerUpType.GHOST; s.powerUpTime = POWERUP_DURATION - 0.05
        s.z = -1.4                                       // inside the trunk's footprint when it runs out
        assertTrue(runnerInsideTrunk(s))
        var t = 0.0
        while (t < 0.1) { stepSimulation(s, 0.0, dt); t += dt }
        assertTrue("it ran out inside the trunk", s.powerUp == PowerUpType.GHOST || !runnerInsideTrunk(s))
        while (t < GHOST_EXIT_MAX + 0.5) { stepSimulation(s, 0.0, dt); t += dt }
        assertEquals(0, s.hits)
        assertTrue("it never ended", s.powerUp == null)
        assertTrue(hypot(s.x, 0.0) < 1e-6)
    }

    /** The orbs are seen through the wood only while the Ghost is on; the x-ray dims as the effect runs out and fades away with the trees, never pops. */
    @Test fun orbsAreSeenThroughTheWoodOnlyWithTheGhostAndFadeAway() {
        assertEquals(0.0, ghostXray(0.0, null, 0.0), 1e-9)                           // no Ghost: never
        assertEquals(0.0, ghostXray(0.0, PowerUpType.BOOST, 1.0), 1e-9)
        assertEquals(0.0, ghostXray(0.0, PowerUpType.GHOST, POWERUP_DURATION), 1e-9)  // the trees solid again: gone
        assertEquals(1.0, ghostXray(1.0, PowerUpType.GHOST, 0.0), 1e-9)               // fresh Ghost: full
        var prev = 2.0; var t = 0.0
        while (t <= POWERUP_DURATION) {                                                 // falls all the way, no step up
            val gk = if (POWERUP_DURATION - t < 1.6) (POWERUP_DURATION - t) / 1.6 else 1.0
            val x = ghostXray(gk, PowerUpType.GHOST, t)
            assertTrue("x-ray rose at t=$t", x <= prev + 1e-9)
            assertTrue(x in 0.0..1.0)
            prev = x; t += 0.05
        }
        assertTrue("the x-ray is not near zero at the end: $prev", prev < 0.02)
        // the Ghost taken off (another power-up): it goes with ghostK, at the dim end strength
        assertEquals(0.5 * GHOST_XRAY_END_DIM, ghostXray(0.5, PowerUpType.FREEZER, 0.0), 1e-9)
    }
}
