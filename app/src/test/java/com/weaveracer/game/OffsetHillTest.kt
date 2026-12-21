package com.weaveracer.game

import com.weaveracer.game.sim.PolarGround
import com.weaveracer.game.sim.PolarRelief
import com.weaveracer.game.sim.PolarShape
import org.junit.Assert.assertTrue
import org.junit.Test

class OffsetHillTest {
    @Test fun offsetHillPeaksBesideTheLine() {
        val shape = PolarShape(250.0, emptyList())
        val hill = listOf(PolarRelief(0.0, 100.0, 9.0, false, 24.0))
        assertTrue(PolarGround.rise(shape, hill, 274.0, 0.0) > PolarGround.rise(shape, hill, 226.0, 0.0) + 3.0)
    }
}
