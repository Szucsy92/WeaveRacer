package com.weaveracer.game

import com.weaveracer.game.sim.CaveHill
import com.weaveracer.game.sim.RoofHole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayeredGroundTest {
    private val hill = CaveHill(0.0, 160.0, holes = listOf(RoofHole(100.0, -1.8, 9.0, 5.0)))

    @Test fun twoLevelsStayApart() {
        assertEquals(0.0, hill.support(50.0, 0.0, 0.0), 1e-9)
        val top = hill.top(50.0, 0.0)
        assertEquals(top, hill.support(50.0, 0.0, top), 1e-9)
    }
    @Test fun holeDropsIntoTheCaveAndLetsOut() {
        val top = hill.top(100.0, -1.8)
        assertEquals(0.0, hill.support(100.0, -1.8, top), 1e-9)
        assertTrue(hill.passes(100.0, -1.8, 0.0, 100.0, -1.8, top + 1, 2.0))
        assertFalse(hill.passes(50.0, 0.0, 0.0, 50.0, 0.0, top + 1, 2.0))
    }
    @Test fun wallsStopAFastBody() = assertFalse(hill.passes(50.0, 0.0, 0.0, 50.0, 30.0, 0.0, 2.0))
    @Test fun mouthIsOpen() = assertTrue(hill.passes(-5.0, 0.0, 0.0, 5.0, 0.0, 0.0, 2.0))
}
