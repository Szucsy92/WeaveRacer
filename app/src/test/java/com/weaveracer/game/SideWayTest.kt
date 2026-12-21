package com.weaveracer.game

import com.weaveracer.game.sim.CaveHill
import org.junit.Assert.assertTrue
import org.junit.Test

class SideWayTest {
    @Test fun theSideWayIsOpenAllAlongAndSeparatedByRock() {
        val h = CaveHill(0.0, 160.0, side = true)
        var s = 25.0
        while (s < 135.0) { assertTrue("blocked at $s", !h.blocked(s, h.sideCentre(s), 0.0, 1.2)); s += 0.5 }
        assertTrue(!h.inCave(80.0, (h.centre(80.0) + h.sideCentre(80.0) - 12.0) / 2))
    }
}
