package com.weaveracer.game

import com.weaveracer.game.sim.Bridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeShapeTest {
    private val b = Bridge(275.0, 44.0, 4.8, 26.0, wave = 3.0, depth = 12.0)

    @Test fun theFeetStayPutAndTheMiddleIsAnS() {
        for (u in listOf(-22.0, 22.0)) { assertEquals(0.0, b.bow(u), 1e-9); assertEquals(0.0, b.lean(u, 4.0), 1e-9); assertEquals(Bridge.HALF, b.half(u), 1e-9) }
        assertTrue(b.bow(11.0) - b.bow(-11.0) > 5.0)
        for (i in -22..22) assertTrue(b.half(i.toDouble()) >= 3.0)
    }
}
