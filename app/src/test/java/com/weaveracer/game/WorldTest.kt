/*
 * Weave Racer - WorldTest.kt
 * The open world (sim/World.kt) and the pod in it: the start is open, every feature stays in its own cell, the ground has no step at
 * the cells' edges, a ramp throws the pod into the air and it lands, a tunnel takes it through its ridge (whose rock stops it from the
 * side), a canyon wall stops it, and a lake's tube takes it under the water and out the other side while the water elsewhere carries it.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

class WorldTest {
    init { World.useCourse(false) }

    /** A pod in the free ride at (x, z), pointing along (dx, dz), [v] m/s that way, settled on what is under it. */
    private fun pod(x: Double, z: Double, dx: Double, dz: Double, v: Double): Simulation {
        val s = Simulation(); s.reset(Difficulty.NORMAL, GameMode.RIDE, Phase.MENU); beginRun(s)
        s.phase = Phase.RUNNING; s.race.countdown = 0.0
        s.x = x; s.z = z; s.heading = atan2(-dx, -dz)
        s.race.settle(x, z)
        s.race.vx = dx * v; s.race.vz = dz * v
        return s
    }

    private fun findCell(f: Feature, extra: (WorldCell) -> Boolean = { true }): Pair<Int, Int> {
        for (r in 1..30) for (gx in -r..r) for (gz in -r..r) {
            val c = World.cell(gx, gz)
            if (c.feature == f && extra(c)) return gx to gz
        }
        throw AssertionError("no $f")
    }

    @Test fun theStartIsOpenAndTheFeaturesStayInTheirCells() {
        for (gx in -1..0) for (gz in -1..0) { val c = World.cell(gx, gz); assertEquals(Feature.OPEN, c.feature) }
        var seen = HashMap<Feature, Int>()
        for (gx in -12..12) for (gz in -12..12) {
            val c = World.cell(gx, gz)
            seen[c.feature] = (seen[c.feature] ?: 0) + 1
            val x0 = gx * WORLD_CELL; val z0 = gz * WORLD_CELL
            fun inside(x: Double, z: Double, m: Double) = x - x0 > m && x0 + WORLD_CELL - x > m && z - z0 > m && z0 + WORLD_CELL - z > m
            c.lake?.let { assertTrue(inside(it.x, it.z, it.r + 3)) }
            c.ridge?.let { assertTrue(inside(it.x, it.z, hypot(RIDGE_LEN / 2 + 14, RIDGE_HALF + 3) - 1)) }
            c.canyon?.let { assertTrue(inside(it.x, it.z, 80.0)) }
            for (r in c.ramps) assertTrue(inside(r.x, r.z, 27.0) && inside(r.x + r.dx * RAMP_LEN, r.z + r.dz * RAMP_LEN, 10.0))
        }
        println("features: $seen")
        for (f in Feature.values()) assertTrue("$f: $seen", (seen[f] ?: 0) > 40)
    }

    @Test fun theGroundHasNoStep() {
        var worst = 0.0
        for (k in 0 until 4000) {
            val x = -2000.0 + k; val z = 300.0 + k * 0.37
            worst = max(worst, abs(groundHeight(x + 0.3, z) - groundHeight(x, z)))
        }
        // a ramp's lip drops 3.6 m within a step; elsewhere the ground is smooth
        assertTrue("step $worst", worst < RAMP_H + 0.2)
        var hill = 0.0
        for (k in 0 until 2000) hill = max(hill, abs(World.hillHeight(k * 5.0, -k * 3.0)))
        assertTrue(hill in 5.0..10.0)
    }

    @Test fun aRampThrowsThePodIntoTheAir() {
        val (gx, gz) = findCell(Feature.OPEN) { it.ramps.isNotEmpty() && (it.ramps.size > 0) }
        val r = World.cell(gx, gz).ramps.first()
        val s = pod(r.x - r.dx * 40, r.z - r.dz * 40, r.dx, r.dz, 38.0)
        s.trees = emptyList()
        var maxAir = 0.0; var over = 0.0
        repeat(60 * 4) {
            stepSimulation(s, 0.0, 1.0 / 60)
            maxAir = max(maxAir, s.race.air); over = max(over, s.race.y - groundHeight(s.x, s.z))
        }
        println("ramp: ${"%.2f".format(maxAir)} s in the air, ${"%.1f".format(over)} m over the ground at most, landed at ${"%.1f".format(s.race.landV)} m/s")
        assertTrue("air $maxAir", maxAir > 0.5)
        assertTrue(over > 2.0)
        assertTrue(s.race.landAt > 0)
        assertEquals(0.0, s.race.air, 0.0)
    }

    @Test fun aTunnelTakesThePodThroughAndTheRockStopsIt() {
        val (gx, gz) = findCell(Feature.RIDGE)
        val rg = World.cell(gx, gz).ridge!!
        // along the tunnel: in at one end, out at the other, never in the rock
        val s = pod(rg.x - rg.dx * 60, rg.z - rg.dz * 60, rg.dx, rg.dz, 36.0)
        s.trees = emptyList()
        var inside = 0
        repeat(60 * 4) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (World.inTunnel(s.x, s.z) > 0.5) inside++
            val (u, l) = World.ridgeLocal(rg, s.x, s.z)
            if (abs(u) < RIDGE_LEN / 2) assertTrue("in the rock at $u, $l", abs(l) < TUNNEL_HALF)
        }
        assertTrue(inside > 20)
        assertTrue("came out: ${World.ridgeLocal(rg, s.x, s.z)}", World.ridgeLocal(rg, s.x, s.z).first > RIDGE_LEN / 2)
        assertEquals(0, s.race.crashes)
        // from the side: the rock stops it, a crash
        val t = pod(rg.x + rg.dz * 50, rg.z - rg.dx * 50, -rg.dz, rg.dx, 36.0)
        t.trees = emptyList()
        repeat(60 * 3) { stepSimulation(t, 0.0, 1.0 / 60) }
        assertTrue("went through: ${World.ridgeLocal(rg, t.x, t.z)}", abs(World.ridgeLocal(rg, t.x, t.z).second) >= RIDGE_HALF * 0.9)
        assertTrue(t.race.crashes >= 1)
    }

    @Test fun aCanyonWallStopsIt() {
        val (gx, gz) = findCell(Feature.CANYON)
        val c = World.cell(gx, gz).canyon!!
        // on the floor at the middle, driving straight at a wall
        val mx = c.x + c.dz * c.offset(0.0); val mz = c.z - c.dx * c.offset(0.0)
        val s = pod(mx, mz, c.dz, -c.dx, 30.0)
        s.trees = emptyList()
        repeat(60 * 2) { stepSimulation(s, 0.0, 1.0 / 60) }
        val (_, l) = World.canyonLocal(c, s.x, s.z)
        assertTrue("in the wall: $l", abs(l) < CANYON_HALF)
        assertTrue(s.race.crashes >= 1)
    }

    @Test fun aTubeTakesThePodUnderTheWater() {
        val (gx, gz) = findCell(Feature.LAKE) { it.lake!!.tube }
        val k = World.cell(gx, gz).lake!!
        val s = pod(k.ax - k.dx * 20, k.az - k.dz * 20, k.dx, k.dz, 30.0)
        s.trees = emptyList()
        var under = 0; var deepest = 0.0
        repeat(60 * 5) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.race.inTube && s.race.y < k.level - 1) { under++; deepest = max(deepest, k.level - s.race.y) }
            val (u, l) = World.tubeLocal(k, s.x, s.z)
            if (s.race.inTube && u in 0.0..k.tubeLen) assertTrue("out of the glass: $l", abs(l) <= TUBE_R)
        }
        println("tube: ${under / 60.0} s under the water, ${"%.1f".format(deepest)} m deep")
        assertTrue(under > 30 && deepest > 4)
        assertTrue("came out: ${World.tubeLocal(k, s.x, s.z)}", World.tubeLocal(k, s.x, s.z).first > k.tubeLen - 5)
        assertFalse(s.race.inTube)
        // across the lake, not on the tube's way: on the water
        val w = pod(k.x - k.dz * (k.r + 15), k.z + k.dx * (k.r + 15), k.dz, -k.dx, 30.0)
        w.trees = emptyList()
        var onWater = 0
        repeat(60 * 3) {
            stepSimulation(w, 0.0, 1.0 / 60)
            if (World.waterAt(w.x, w.z) != null) { onWater++; assertTrue(w.race.y >= k.level - 0.05) }
        }
        assertTrue(onWater > 30)
        assertNotNull(World.underwater(k.x, k.level - 2, k.z)); assertNull(World.underwater(k.x, k.level + 1, k.z))
    }

    @Test fun noTreeInTheWayOfAnything() {
        var kept = 0; var gone = 0
        for (cx in -60..60) for (cz in -60..60) {
            val t = Tree(cx * CELL + 2.0, cz * CELL + 3.0, 1.0, "t$cx:$cz")
            if (World.keeps(t)) kept++ else gone++
            if (!World.keeps(t)) continue
            assertNull(World.waterAt(t.x, t.z))
            assertNull(World.pushOut(t.x, t.z, groundHeight(t.x, t.z), 0.5, false))
        }
        assertTrue(kept > gone)
        val f = floor(0.0)
        assertEquals(0.0, f, 0.0)
    }
}
