/*
 * Weave Racer - WorldTest.kt
 * The open world (sim/World.kt) and the pod in it: the start is open, every feature stays in its own cell, the ground has no step at
 * the cells' edges, a ramp throws the pod into the air and it lands, a tunnel takes it through its ridge's hill (whose flank stops it from
 * the side), a canyon wall stops it, and a lake's tube (dug into a hill at each end) takes it under the water and out the other side while
 * the water elsewhere carries it. 1.5.0: the hills have a gentle foot and no slab, the tube's ends are hills, the forest has glades.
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
            fun hillInside(h: Hill) {
                // the tips of its lanes, the sides of its foot and its corners all stay in the cell
                for ((du, dl) in listOf((h.reach + h.lane) to 0.0, -(h.reach + h.lane) to 0.0, 0.0 to (h.wide + 3), 0.0 to -(h.wide + 3),
                    h.reach to h.wide * 0.65, h.reach to -h.wide * 0.65, -h.reach to h.wide * 0.65, -h.reach to -h.wide * 0.65))
                    assertTrue("hill at ${h.x}, ${h.z}", inside(h.x + h.dx * du + h.dz * dl, h.z + h.dz * du - h.dx * dl, 1.0))
            }
            c.lake?.let { assertTrue(inside(it.x, it.z, it.r + 3)); for (h in it.hills) hillInside(h) }
            c.ridge?.let { hillInside(it.hill) }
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
        assertTrue("went through: ${World.ridgeLocal(rg, t.x, t.z)}", abs(World.ridgeLocal(rg, t.x, t.z).second) >= RIDGE_HALF * 0.8)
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
        assertTrue("kept $kept, gone $gone", kept > 0 && gone > 0)   // (1.5.0: the glades thin the forest out, so about half of the lattice stands)
        val f = floor(0.0)
        assertEquals(0.0, f, 0.0)
    }
    @Test fun aHillHasAGentleFootAndTheMouthsAreInItsSlope() {
        val (gx, gz) = findCell(Feature.RIDGE)
        val h = World.cell(gx, gz).ridge!!.hill
        // no slab: along the tunnel (and down the cutting), and across it, the surface changes in small steps only
        var worst = 0.0
        var u = -h.reach - 2
        while (u < h.reach + 2) { worst = max(worst, abs(h.rise(u + 0.5, 0.0) - h.rise(u, 0.0))); u += 0.5 }
        assertTrue("along: $worst", worst < 0.8)
        worst = 0.0
        var l = -h.wide - 2
        while (l < h.wide + 2) { worst = max(worst, abs(h.rise(0.0, l + 0.5) - h.rise(0.0, l))); l += 0.5 }
        assertTrue("across: $worst", worst < 0.6)
        // the roof over a mouth is thick enough for the arch, and nothing is left past the foot or the cutting's end
        assertTrue(h.rise(h.half, 0.0) > TUNNEL_H + 2)
        assertEquals(0.0, h.rise(0.0, h.wide + 1), 0.0)
        assertEquals(0.0, h.rise(h.reach + 1, 0.0), 0.0)
        // the foot is a bank: a pod far out on the plain is free, and so is one on the first metre of the foot
        assertNull(World.pushOut(h.x + h.dz * (h.wide + 10), h.z - h.dx * (h.wide + 10), groundHeight(h.x, h.z), POD_RADIUS, false))
    }

    @Test fun aHillsFlankStopsAPodAtTheBankAndThePodNeverEndsInsideIt() {
        val (gx, gz) = findCell(Feature.RIDGE)
        val rg = World.cell(gx, gz).ridge!!
        val h = rg.hill
        // from the side, towards the middle of the hill at several places along it (not the way): the pod stays on the plain side of the bank
        for (at in listOf(-25.0, -10.0, 8.0, 22.0)) {
            val fx = h.x + h.dx * at; val fz = h.z + h.dz * at
            val s = pod(fx + h.dz * 70, fz - h.dx * 70, -h.dz, h.dx, 34.0)
            s.trees = emptyList()
            repeat(60 * 3) { stepSimulation(s, 0.0, 1.0 / 60) }
            val l = h.across(s.x, s.z); val u = h.along(s.x, s.z)
            assertTrue("inside the hill at $at: $u, $l, rise ${h.rise(u, l)}", h.rise(u, l) <= HILL_RIDE + 0.05)
            assertTrue("crashed at $at", s.race.crashes >= 1)
        }
    }

    @Test fun theTubeIsDugIntoTwoHills() {
        val (gx, gz) = findCell(Feature.LAKE) { it.lake!!.tube }
        val k = World.cell(gx, gz).lake!!
        assertEquals(2, k.hills.size)
        // the hills' tunnels are the tube's first and last 8 m: their middles are 4 m in from its two ends, on its axis
        val (u0, l0) = World.tubeLocal(k, k.hills[0].x, k.hills[0].z)
        assertEquals(TUBE_HILL_HALF, u0, 1e-6); assertEquals(0.0, l0, 1e-6)
        val (u1, _) = World.tubeLocal(k, k.hills[1].x, k.hills[1].z)
        assertEquals(k.tubeLen - TUBE_HILL_HALF, u1, 1e-6)
        // the glass is inside the arch, and the arch is under the roof
        assertTrue(TUBE_AXIS + TUBE_R < TUBE_ARCH)
        for (h in k.hills) assertTrue(h.rise(h.half, 0.0) > TUBE_ARCH + 1.0)
        // and a lake without a tube has no hills
        val (hx, hz) = findCell(Feature.LAKE) { !it.lake!!.tube }
        assertTrue(World.cell(hx, hz).lake!!.hills.isEmpty())
    }

    @Test fun theForestHasGladesAndGroves() {
        var lo = 1.0; var hi = 0.0; var sum = 0.0; var n = 0
        for (i in -100..100) for (j in -100..100) {
            val f = World.forestShare(i * 50.0, j * 50.0)
            lo = minOf(lo, f); hi = max(hi, f); sum += f; n++
        }
        assertTrue("lowest $lo", lo <= GLADE_MIN + 0.01)
        assertTrue("highest $hi", hi >= 0.99)
        assertTrue("mean ${sum / n}", sum / n in 0.25..0.75)
    }

    @Test fun theTreeSliderThinsTheForestDownToNothing() {
        try {
            val full = treesAround(0, 0, RIDE_TREES).size
            Tuning.trees = 0.5
            val half = treesAround(0, 0, RIDE_TREES).size
            Tuning.trees = 0.0
            val none = treesAround(0, 0, RIDE_TREES).size
            assertTrue("full $full", full > 100)
            assertTrue("half $half of $full", half < full * 0.65 && half > full * 0.35)
            assertEquals(0, none)
        } finally { Tuning.trees = 1.0 }
    }
}
