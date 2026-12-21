package com.weaveracer.game

import com.weaveracer.game.sim.PolarGround
import com.weaveracer.game.sim.PolarRelief
import com.weaveracer.game.sim.PolarShape
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.*

class JoinedGorgeTest {
    @Test fun theWallsRunOnWithoutABreakOrAStep() {
        val shape = PolarShape(245.0, emptyList())
        val gorge = listOf(PolarRelief(PI, 650.0, 13.0, true, joined = true))
        fun wall(t: Double) = PolarGround.rise(shape, gorge, 295.0 * cos(t), 295.0 * sin(t))
        var t = 1.0
        while (t < 5.3) { assertTrue("gap at $t", wall(t) > 8.0); assertTrue("step at $t", abs(wall(t + 0.01) - wall(t)) < 0.5); t += 0.01 }
    }
}
