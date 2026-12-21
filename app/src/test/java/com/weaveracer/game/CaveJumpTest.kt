package com.weaveracer.game

import com.weaveracer.game.sim.CaveHill
import com.weaveracer.game.sim.RoofHole
import org.junit.Assert.assertTrue
import org.junit.Test

class CaveJumpTest {
    @Test fun theInnerJumpLeadsOutOntoTheRoof() {
        val h = CaveHill(0.0, 160.0, holes = listOf(RoofHole(100.0, -1.8, 9.0, 5.0)), kicker = 93.0)
        val dt = 1.0 / 240
        var s = 75.0; var y = 0.0; var vy = 0.0; var prev = 0.0
        while (s < 120.0) {
            s += 30.0 * dt
            val g = h.support(s, -1.8, y)
            if (y <= g + 0.03) { vy = (g - prev) / dt; y = g } else { vy -= 20.0 * dt; y = maxOf(g, y + vy * dt) }
            prev = g
            assertTrue("rock at $s, $y", !h.blocked(s, -1.8, y, 1.2))
        }
        assertTrue(y >= h.top(s, -1.8) - CaveHill.STEP)
    }
}
