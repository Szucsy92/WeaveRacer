/*
 * Weave Racer - RivalsTest.kt
 * The rivals (sim/Race.kt, sim/Remote.kt): the grid, a race against computer pods that all finish with a full result, the standings,
 * and a remote pod's track (blending, carrying on, late packets, the finish).
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor
import kotlin.math.hypot

class RivalsTest {
    @Test fun theGridHasRoomForEight() {
        val spots = (0 until 8).map { gridSpot(it) }
        for (a in spots.indices) for (b in spots.indices) if (a < b)
            assertTrue("slots $a and $b", hypot(spots[a].first - spots[b].first, spots[a].second - spots[b].second) > 5.0)
        for (p in spots) assertTrue(RaceTrack.distance(p.first, p.second) < RACE_HALF_WIDTH - 3)
    }

    @Test fun aRaceAgainstTheComputerEndsWithAFullResult() {
        for (d in Difficulty.values()) {
            val s = Simulation()
            s.raceField = aiField(3, d); s.raceSlot = 0
            s.reset(d, GameMode.RACE, Phase.MENU); beginRun(s)
            assertEquals(3, s.rivals.size)
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var frames = 0
            var overtakes = 0; var lastPlace = 4
            while (s.phase != Phase.FALLEN && frames < 60 * 600) {
                val cx = floor(s.x / (CELL * 3)).toInt() * 3; val cz = floor(s.z / (CELL * 3)).toInt() * 3
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, levelOf(d).treeGap).filter { raceKeeps(it) } }
                stepSimulation(s, autoSteer(s), 1.0 / 60); frames++
                if (frames % 30 == 0 && s.race.time > 0) {
                    val place = standings(s).first { it.me }.place
                    if (place != lastPlace) overtakes++
                    lastPlace = place
                }
            }
            val st = standings(s)
            println("$d: " + st.joinToString { "${it.place}. ${it.name} ${raceClock(it.finishTime)}" } + "  (place changes $overtakes)")
            assertTrue(st.all { it.finishTime > 0 })
            assertEquals((1..4).toList(), st.map { it.place })
            for (k in 1 until st.size) assertTrue(st[k].finishTime >= st[k - 1].finishTime)
            // the computer pods are a race: not all far behind, not all far ahead
            val mine = st.first { it.me }.finishTime
            assertTrue("$d: " + st, st.filter { !it.me }.any { kotlin.math.abs(it.finishTime - mine) < 12.0 })
        }
    }

    @Test fun theStandingsCountTheLineFromTheGrid() {
        val s = Simulation(); s.raceField = aiField(1, Difficulty.NORMAL); s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU)
        // on the grid: the player (slot 0, front row) leads the one behind (slot 1 is beside: same row), both before the line
        assertTrue(s.race.progress() < 0)
        val st = standings(s)
        assertEquals(2, st.size)
    }

    @Test fun aRemotePodIsBlendedAndCarriedOn() {
        val t = RemoteTrack()
        t.push(PodSample(1.0, 0.0, 0.0, 0.0, 0.0, -30.0, 0, 10, false, false, -1.0))
        t.push(PodSample(1.1, 0.0, -3.0, 0.2, 0.0, -30.0, 0, 13, false, true, -1.0))
        t.push(PodSample(1.05, 9.0, 9.0, 0.0, 0.0, 0.0, 0, 0, false, false, -1.0))   // late: dropped
        assertEquals(2, t.size)
        val mid = t.at(1.05)!!
        assertEquals(-1.5, mid.z, 1e-9); assertEquals(0.1, mid.heading, 1e-9)
        // past the last one it goes on along its speed, for REMOTE_COAST at most
        assertEquals(-3.0 - 30.0 * 0.1, t.at(1.2)!!.z, 1e-9)
        assertEquals(-3.0 - 30.0 * REMOTE_COAST, t.at(5.0)!!.z, 1e-9)
        // across the +-pi seam the heading takes the short way
        val u = RemoteTrack()
        u.push(PodSample(0.0, 0.0, 0.0, 3.1, 0.0, 0.0, 0, 0, false, false, -1.0))
        u.push(PodSample(1.0, 0.0, 0.0, -3.1, 0.0, 0.0, 0, 0, false, false, -1.0))
        val h = u.at(0.5)!!.heading
        assertTrue("heading $h", kotlin.math.abs(kotlin.math.abs(h) - Math.PI) < 0.01)
    }

    @Test fun aRemoteRivalTakesItsFinish() {
        val rv = Rival(RivalSpec("dev", "Anna", RivalKind.REMOTE, 1, 1))
        val t = RemoteTrack()
        t.push(PodSample(60.0, 1.0, 2.0, 0.0, 0.0, -30.0, 2, 100, true, false, -1.0))
        t.push(PodSample(60.1, 1.0, -1.0, 0.0, 0.0, -30.0, 3, 103, true, false, 60.08))
        applyRemote(rv, t, 60.2)
        assertTrue(rv.race.finished); assertEquals(60.08, rv.race.finishTime, 1e-9); assertEquals(RACE_LAPS, rv.race.lap)
        assertNotNull(t.last)
        val s = Simulation(); s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.MENU); s.rivals += rv
        assertEquals("dev", standings(s).first().id)
    }
}
