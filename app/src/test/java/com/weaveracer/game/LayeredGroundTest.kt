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
    @Test fun bodyWidthCounts() = assertTrue(hill.blocked(50.0, hill.centre(50.0) + 9.5, 0.0, 2.0, 2.0))
    @Test fun caveHasHeadroomEverywhere() {
        for (i in 0..320) for (j in -40..40) {
            val s = i * 0.5; val l = j * 0.5
            if (hill.inCave(s, l)) assertTrue(hill.ceiling(s, l) >= 3.0 && hill.ceiling(s, l) < hill.top(s, l))
        }
    }
    @Test fun mouthIsOpen() = assertTrue(hill.passes(-5.0, 0.0, 0.0, 5.0, 0.0, 0.0, 2.0))
}

class ApronTest {
    @org.junit.Test fun theRampReachesTheRoof() {
        val h = com.weaveracer.game.sim.CaveHill(0.0, 160.0, apron = 30.0)
        org.junit.Assert.assertEquals(h.top(0.0, 18.0), h.top(-0.001, 18.0), 0.05)
    }
}
