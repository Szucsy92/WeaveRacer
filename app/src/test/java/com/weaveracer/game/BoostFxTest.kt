/*
 * Weave Racer - BoostFxTest.kt (unit test)
 * Tests: the Boost orb's screen effect (sharp circle in the middle, glitching edge, its envelope).
 */
package com.weaveracer.game

import com.weaveracer.game.gl.BOOST_FX_RAMP
import com.weaveracer.game.gl.Shaders
import com.weaveracer.game.gl.boostFxEnvelope
import com.weaveracer.game.sim.POWERUP_DURATION
import com.weaveracer.game.sim.PowerUpType
import com.weaveracer.game.sim.Simulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Boost orb's screen effect: a sharp circle in the middle, a gently glitching edge. Written without compiling or running anything. */
class BoostFxTest {
    private fun env(p: PowerUpType?, t: Double): Double { val s = Simulation(); s.powerUp = p; s.powerUpTime = t; return boostFxEnvelope(s) }

    @Test fun envelopeComesInHoldsAndGoesOutOnlyForTheBoostOrb() {
        assertEquals(0.0, env(null, 1.0), 0.0)
        assertEquals(0.0, env(PowerUpType.GHOST, 2.0), 0.0)                    // the other orbs do not have it
        assertEquals(0.0, env(PowerUpType.BOOST, 0.0), 1e-9)                   // starts at nothing...
        assertEquals(1.0, env(PowerUpType.BOOST, POWERUP_DURATION / 2), 1e-9)  // ...holds at full...
        assertEquals(0.0, env(PowerUpType.BOOST, POWERUP_DURATION), 1e-9)      // ...and ends at nothing
        assertEquals(1.0, env(PowerUpType.BOOST, BOOST_FX_RAMP), 1e-9)         // the ramp is BOOST_FX_RAMP long, both ways
        assertEquals(1.0, env(PowerUpType.BOOST, POWERUP_DURATION - BOOST_FX_RAMP), 1e-9)
        var prev = -1.0
        var t = 0.0
        while (t <= BOOST_FX_RAMP) { val e = env(PowerUpType.BOOST, t); assertTrue("not rising at $t", e >= prev); prev = e; t += 0.02 }
    }

    @Test fun theShaderHasTheEffectAndSkipsItWhenOff() {
        val fs = Shaders.postFs(4, 0.5, 20.0)
        assertTrue(fs.contains("uniform float uBoostFx"))
        assertTrue("the edge circle is missing", fs.contains("smoothstep(0.20, 0.50, length(vec2((vUv.x - 0.5) * asp, vUv.y - 0.5)))"))
        assertTrue("it is computed while off", fs.contains("if (uBoostFx > 0.001)"))
        assertTrue(fs.contains("sampleBlur(uv, bl)"))
    }
}
