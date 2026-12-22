package com.weaveracer.game

import com.weaveracer.game.sim.*
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutesTest {
    @After fun reset() { RaceTrack.select(0); World.useCourse(false) }

    @Test fun everyBranchForksAndJoinsWithoutAJump() {
        World.useCourse(true); RaceTrack.select(3)
        val all = Routes.all
        assertTrue(listOf(RouteLevel.HIGH, RouteLevel.LOW).all { l -> all.any { it.level == l } })   // (2.7.3: the cave ways are not routes any more)
        for (b in all) {
            assertTrue(b.name, b.from >= 0 && b.to > b.from && b.to < RaceTrack.length)
            var s = b.from
            while (s + 1 <= b.to) { assertTrue(b.name, abs(b.lane(s + 1) - b.lane(s)) < 1.5); s += 1.0 }
        }
    }
}
