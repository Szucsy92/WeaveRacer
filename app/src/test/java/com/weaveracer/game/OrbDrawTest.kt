/*
 * Weave Racer - OrbDrawTest.kt (unit test)
 * Tests: the drawn orb's smoothing (a push out of a trunk is a round move, a teleport is not smoothed).
 */
package com.weaveracer.game

import com.weaveracer.game.sim.ORB_BODY_RADIUS
import com.weaveracer.game.sim.Simulation
import com.weaveracer.game.sim.Tree
import com.weaveracer.game.sim.updateOrbDraw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class OrbDrawTest {
    private fun fresh(): Simulation = Simulation().also { it.x = 0.0; it.z = 0.0; it.fox = 0.0; it.foz = -10.0 }

    @Test fun aPushOfOneMetreIsAShortRoundMoveNotAPop() {
        val s = fresh()
        updateOrbDraw(s, 1.0 / 60.0)
        assertEquals(0.0, s.foDrawX, 1e-9)
        s.fox = 1.0                                   // the orb is pushed 1 m sideways out of a trunk's berth in one frame
        var prev = s.foDrawX; var worst = 0.0
        repeat(60) { updateOrbDraw(s, 1.0 / 60.0); worst = maxOf(worst, abs(s.foDrawX - prev)); prev = s.foDrawX }
        assertTrue("no frame moves it more than ~10 cm (was $worst)", worst < 0.12)
        assertEquals("and a second later it is there", 1.0, s.foDrawX, 0.01)
    }

    @Test fun anOrbThatKeepsPaceWithTheRunnerIsDrawnWhereItIs() {
        val s = fresh()
        updateOrbDraw(s, 1.0 / 60.0)
        repeat(600) { s.z -= 9.0 / 60.0; s.foz -= 9.0 / 60.0; updateOrbDraw(s, 1.0 / 60.0) }   // both run on at 9 m/s
        assertEquals(s.foz, s.foDrawZ, 0.01)
        assertEquals(s.fox, s.foDrawX, 0.01)
    }

    @Test fun aTeleportIsNotSmoothed() {
        val s = fresh()
        updateOrbDraw(s, 1.0 / 60.0)
        s.fox = 20.0; s.foz = -30.0
        updateOrbDraw(s, 1.0 / 60.0)
        assertEquals(20.0, s.foDrawX, 1e-9)
        assertEquals(-30.0, s.foDrawZ, 1e-9)
    }
    /**
     * The run log "it still goes through" (a thin tree, plain WIND): the runner runs straight on, the true orb at the same pace but 30 deg off his line, so
     * its speed relative to him is several m/s and the spring trails the true place by ~1 m sideways. The true orb passes a thin trunk with the usual
     * berth; the DRAWN one must not be seen in the bark.
     */
    @Test fun theDrawnOrbIsNeverSeenInATrunkWhileTheRunnerTurnsAwayFromIt() {
        val s = Simulation()
        val v = 15.0; val th = Math.toRadians(30.0)
        val vox = -v * kotlin.math.sin(th); val voz = -v * kotlin.math.cos(th)         // the orb's velocity (the runner's is (0, -v))
        val px = 0.866; val pz = -0.5                                                  // perpendicular to it, on the side the runner's velocity leans to
        val tT = 2.0
        val tree = Tree(vox * tT + px * 1.3, -v + voz * tT + pz * 1.3, 0.75, "thin")   // 1.3 m from the true path: clear of any bark + the orb's radius
        s.trees = listOf(tree)
        var worst = 1e9
        for (i in 0..180) {
            val t = i / 60.0
            s.x = 0.0; s.z = -v * t
            s.fox = vox * t; s.foz = -v + voz * t
            updateOrbDraw(s, 1.0 / 60.0)
            if (t < tT - 0.3 || t > tT + 0.3) continue
            val (cx, cz) = tree.collisionRadii
            val ex = (s.foDrawX - tree.x) / (cx - 0.16 + ORB_BODY_RADIUS); val ez = (s.foDrawZ - tree.z) / (cz - 0.16 + ORB_BODY_RADIUS)
            worst = minOf(worst, sqrt(ex * ex + ez * ez))
        }
        assertTrue("the drawn orb sank into the bark (wall share $worst)", worst >= 0.999)
    }
}
