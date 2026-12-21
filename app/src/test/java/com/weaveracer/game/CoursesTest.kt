/*
 * Weave Racer - CoursesTest.kt (unit test)
 * Tests: the four courses (sim/Courses.kt; one of straights and arcs, three curved): each is a closed line with room to race, a bare start, its
 * elements laid on straights (the first four) or along the curve (the curved ones) and clear of the rest of the course, the line itself free of rock, the ground's relief (hills, gorges) smooth and in the height field, every element in
 * the cells it reaches, the edge glow narrowing in the narrow ways, and a different course every game. Written without compiling or running anything.
 */
package com.weaveracer.game

import com.weaveracer.game.net.Entry
import com.weaveracer.game.net.RaceRules
import com.weaveracer.game.net.Start
import com.weaveracer.game.net.encodeStart
import com.weaveracer.game.net.newCode
import com.weaveracer.game.net.parseStart
import com.weaveracer.game.sim.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class CoursesTest {
    @After fun back() { RaceTrack.select(0); World.useCourse(false) }

    /** How far (degrees) the line's heading wanders over [half] m each side of arc length [s]. */
    private fun spread(c: Course, s: Double, half: Double): Double {
        val n = c.xs.size; val ds = c.length / n
        val i0 = Math.floorMod(((s - half) / ds).toInt(), n)
        val cnt = (2 * half / ds).toInt().coerceAtLeast(2)
        val h0 = atan2(c.dxs[i0], c.dzs[i0])
        var lo = 0.0; var hi = 0.0
        for (k in 0 until cnt) {
            val j = (i0 + k) % n
            var d = atan2(c.dxs[j], c.dzs[j]) - h0
            while (d > PI) d -= 2 * PI
            while (d < -PI) d += 2 * PI
            lo = minOf(lo, d); hi = maxOf(hi, d)
        }
        return Math.toDegrees(hi - lo)
    }

    private fun at(c: Course, s: Double): Int = Math.floorMod((s / (c.length / c.xs.size)).toInt(), c.xs.size)

    /** The nearest the line comes to (x, z) at an arc length more than [gap] m from [s] (m). */
    private fun farClearance(c: Course, x: Double, z: Double, s: Double, gap: Double): Double {
        var best = Double.MAX_VALUE
        val ds = c.length / c.xs.size
        for (j in c.xs.indices step 3) {
            var d = abs(j * ds - s); d = minOf(d, c.length - d)
            if (d < gap) continue
            best = minOf(best, hypot(c.xs[j] - x, c.zs[j] - z))
        }
        return best
    }

    @Test fun everyCourseIsClosedWithRoomToRace() {
        assertEquals(4, Courses.count)
        for (k in 0 until Courses.count) {
            val c = Courses.build(k); val n = c.xs.size
            assertTrue("${c.name}: length ${c.length}", c.length in 1500.0..2600.0)
            val ds = c.length / n
            for (i in 0 until n) {
                val j = (i + 1) % n
                val d = hypot(c.xs[j] - c.xs[i], c.zs[j] - c.zs[i])
                assertTrue("${c.name}: samples $i and $j are $d m apart", d in 0.8 * ds..1.05 * ds)
            }
            RaceTrack.select(k)
            val tight = RaceTrack.tightestRadius()
            assertTrue("${c.name}: the tightest corner is $tight m", tight in 40.0..140.0)
            // the far parts of the course keep clear of each other (the hills and the forest need room)
            var near = Double.MAX_VALUE
            for (i in 0 until n step 8) near = minOf(near, farClearance(c, c.xs[i], c.zs[i], i * ds, 300.0))
            assertTrue("${c.name}: two parts of it come within $near m", near > 140.0)
        }
    }

    @Test fun theStartIsStraightFlatAndBare() {
        for (k in 0 until Courses.count) {
            val c = Courses.build(k)
            if (Courses.specs[k].polar == null) assertTrue("${c.name}: the start stretch bends ${spread(c, -15.0, 75.0)} deg", spread(c, -15.0, 75.0) < 0.5)
            // nothing stands within 70 m of the line's start, and no relief lies on the stretch
            for (r in c.ramps) assertTrue("${c.name}: a ramp at the start", hypot(r.x - c.xs[0], r.z - c.zs[0]) > 70.0)
            for (r in c.ridges) assertTrue(hypot(r.x - c.xs[0], r.z - c.zs[0]) > 200.0)
            for (l in c.lakes) assertTrue(hypot(l.x - c.xs[0], l.z - c.zs[0]) > 200.0)
            for (y in c.canyons) assertTrue(hypot(y.x - c.xs[0], y.z - c.zs[0]) > 200.0)
            val n = c.xs.size; val ds = c.length / n
            val first = Math.floorMod(((c.length - 100.0) / ds).toInt(), n)   // 100 m before the line, for 170 samples (to 70 m after it)
            for (i in (0 until 170).map { (first + it) % n }) for (off in listOf(-60.0, -20.0, 0.0, 20.0, 60.0)) {
                val x = c.xs[i] - c.dzs[i] * off; val z = c.zs[i] + c.dxs[i] * off
                for (p in c.reliefs) assertEquals("${c.name}: relief on the start stretch", 0.0, p.rise(x, z), 1e-9)
                c.polar?.let { assertEquals("${c.name}: curved relief on the start stretch", 0.0, PolarGround.rise(it, c.polarRelief, x, z), 1e-9) }
            }
        }
    }

    @Test fun theElementsLieOnStraightsAndClearOfTheRestOfTheCourse() {
        for (k in 0 until Courses.count) {
            val spec = Courses.specs[k]; val c = Courses.build(k)
            if (spec.polar != null) continue   // (the curved courses: theElementsOfACurvedCourseKeepOffTheStartAndItsTunnelsLieOnTheLine)
            val ds = c.length / c.xs.size
            for (r in spec.ramps) assertTrue("${c.name}: ramp at ${r.s} bends ${spread(c, r.s, 20.0)}", spread(c, r.s, 20.0) < 1.0)
            for (r in spec.ridges) {
                assertTrue("${c.name}: ridge at ${r.s} bends ${spread(c, r.s, 78.0)}", spread(c, r.s, 78.0) < 1.0)
                val i = at(c, r.s); assertTrue("${c.name}: ridge too near the rest", farClearance(c, c.xs[i], c.zs[i], r.s, 160.0) > 118.0)
            }
            for (l in spec.lakes) {
                assertTrue("${c.name}: lake at ${l.s} bends ${spread(c, l.s, (2 * l.r + 12) * TUBE_LONG / 2 + 4.0)}", spread(c, l.s, (2 * l.r + 12) * TUBE_LONG / 2 + 4.0) < 1.0)
                val i = at(c, l.s); assertTrue("${c.name}: lake too near the rest", farClearance(c, c.xs[i], c.zs[i], l.s, 160.0) > l.r + 85.0)
            }
            for (p in spec.reliefs) {
                assertTrue("${c.name}: relief at ${p.s} bends ${spread(c, p.s, p.half)}", spread(c, p.s, p.half) < 1.0)
                val i = at(c, p.s); assertTrue("${c.name}: relief too near the rest", farClearance(c, c.xs[i], c.zs[i], p.s, p.half + 80.0) > 100.0)
            }
            for (p in spec.pads) assertTrue("${c.name}: pad at $p bends ${spread(c, p, 8.0)}", spread(c, p, 8.0) < 3.0)
            // no two elements of one kind on top of each other
            val spans = spec.ridges.map { it.s to 70.0 } + spec.lakes.map { it.s to (2 * it.r + 12) * TUBE_LONG / 2 } + spec.reliefs.map { it.s to it.half }
            for (a in spans.indices) for (b in a + 1 until spans.size) {
                var d = abs(spans[a].first - spans[b].first); d = minOf(d, c.length - d)
                assertTrue("${c.name}: elements at ${spans[a].first} and ${spans[b].first} overlap", d >= (spans[a].second + spans[b].second) * 0.8)
            }
            assertTrue(ds > 0.0)
        }
    }

    /** The middle line, and a little to each side of it inside the way, is free of rock on every course: nothing it leads into stops the pod. */
    @Test fun theLineIsFreeOfRock() {
        World.useCourse(true)
        for (k in 0 until Courses.count) {
            RaceTrack.select(k)
            val c = RaceTrack.course
            var i = 0
            var wet = 0
            while (i < RaceTrack.size) {
                val lat0 = minOf(RaceTrack.edge[i] - 2.0, 4.0)
                for (lat in doubleArrayOf(-lat0, 0.0, lat0)) {
                    val x = RaceTrack.xs[i] - RaceTrack.dzs[i] * lat; val z = RaceTrack.zs[i] + RaceTrack.dxs[i] * lat
                    assertNull("${c.name}: rock at sample $i, $lat m off the line", World.pushOut(x, z, groundHeight(x, z), POD_RADIUS + POD_ROCK_MARGIN, false))
                }
                if (World.waterAt(RaceTrack.xs[i], RaceTrack.zs[i]) != null) wet++
                i += 4
            }
            if (c.lakes.isEmpty()) assertEquals("${c.name}: water on the line", 0, wet) else assertTrue("${c.name}: the line does not go under the water", wet > 10)
        }
    }

    @Test fun theBendsAreBankedTowardsTheOutside() {
        val p = Courses.specs[1].polar!!
        var banked = 0
        for (i in 0 until 360) {
            val t = -PI + i * PI / 180
            val r = p.radius(t); val rp = p.radiusSlope(t); val q = kotlin.math.hypot(r, rp)
            val w = (r * r + 2 * rp * rp - r * p.radiusCurve(t)) / (q * q * q) * 120.0
            if (abs(w) < 0.5 || abs(t) * q < 180.0) continue
            fun rise(o: Double): Double { val d = r + o * q / r; return PolarGround.rise(p, emptyList(), d * kotlin.math.cos(t), d * kotlin.math.sin(t)) }
            val out = if (w > 0) 18.0 else -18.0
            assertTrue(rise(out) > rise(-out) + 1.0); banked++
        }
        assertTrue(banked > 20)
    }

    @Test fun theGroundRisesWhereTheReliefIs() {
        for (k in 0 until Courses.count) {
            RaceTrack.select(k); World.useCourse(true)
            val c = RaceTrack.course
            for (p in c.reliefs) {
                val mid = p.rise(p.x, p.z)
                if (!p.gorge) {
                    assertEquals("${c.name}: a hill's crest", p.height, mid, 1e-9)
                    assertTrue(groundHeight(p.x, p.z) - World.hillHeight(p.x, p.z) > p.height - 0.8)
                } else {
                    assertEquals("${c.name}: a gorge's floor is plain ground", 0.0, mid, 1e-9)
                    val bx = p.x - p.dz * 36.0; val bz = p.z + p.dx * 36.0
                    assertTrue("${c.name}: a gorge's bank is ${p.rise(bx, bz)}", p.rise(bx, bz) > p.height * 0.4)
                }
                // gentle enough to ride (a rise per metre), and never negative
                var steepest = 0.0
                var u = -p.half; while (u <= p.half) {
                    var l = -88.0; while (l <= 88.0) {
                        val x = p.x + p.dx * u - p.dz * l; val z = p.z + p.dz * u + p.dx * l
                        val e = 0.5
                        val gx = (p.rise(x + e, z) - p.rise(x - e, z)) / (2 * e); val gz = (p.rise(x, z + e) - p.rise(x, z - e)) / (2 * e)
                        steepest = maxOf(steepest, hypot(gx, gz))
                        assertTrue(p.rise(x, z) >= 0.0)
                        l += 4.0
                    }
                    u += 4.0
                }
                assertTrue("${c.name}: too steep: $steepest", steepest < 1.0)
            }
        }
    }

    @Test fun everyElementIsInTheCellsItReaches() {
        for (k in 0 until Courses.count) {
            RaceTrack.select(k); World.useCourse(true)
            val c = RaceTrack.course
            for (r in c.ramps) assertTrue("${c.name}: ramp", World.cellAt(r.x + r.dx * 7.5, r.z + r.dz * 7.5).ramps.contains(r) && World.cellAt(r.x, r.z).ramps.contains(r))
            for (rg in c.ridges) {
                val h = rg.hill
                for ((du, dl) in listOf(0.0 to 0.0, (h.reach + 20) to 0.0, -(h.reach + 20) to 0.0, 0.0 to h.wide, 0.0 to -h.wide, h.reach to h.wide * 0.6, -h.reach to -h.wide * 0.6)) {
                    val x = h.x + h.dx * du + h.dz * dl; val z = h.z + h.dz * du - h.dx * dl
                    assertTrue("${c.name}: ridge at ($du, $dl)", World.cellAt(x, z).ridges.contains(rg))
                }
            }
            for (cy in c.canyons) for ((du, dl) in listOf(0.0 to 0.0, 70.0 to 0.0, -70.0 to 0.0, 0.0 to 26.0, 0.0 to -26.0)) {
                assertTrue("${c.name}: canyon at ($du, $dl)", World.cellAt(cy.x + cy.dx * du + cy.dz * dl, cy.z + cy.dz * du - cy.dx * dl).canyons.contains(cy))
            }
            for (lk in c.lakes) {
                for ((du, dl) in listOf(0.0 to 0.0, (lk.r + 25) to 0.0, -(lk.r + 25) to 0.0, 0.0 to lk.r, 0.0 to -lk.r,
                    (lk.tubeLen / 2 + 28) to 0.0, -(lk.tubeLen / 2 + 28) to 0.0, 0.0 to (TUBE_R + 24.0), 0.0 to -(TUBE_R + 24.0))) {
                    val x = lk.x + lk.dx * du + lk.dz * dl; val z = lk.z + lk.dz * du - lk.dx * dl
                    assertTrue("${c.name}: lake at ($du, $dl)", World.cellAt(x, z).lakes.contains(lk))
                }
                assertTrue(lk.tube)
            }
            // the course has no other rock or water: a cell with none of its elements is open
            assertEquals(Feature.OPEN, World.cell(1000, 1000).feature)
        }
    }

    @Test fun theEdgeGlowKeepsToTheWay() {
        for (k in 0 until Courses.count) {
            val spec = Courses.specs[k]; val c = Courses.build(k)
            assertEquals("${c.name}: at the start", RACE_EDGE, c.edge[at(c, 0.0)], 1e-9)
            // the narrow ways: a tunnel, a canyon, a tube
            for ((n, r) in spec.ridges.withIndex()) assertTrue("${c.name}: ${c.edge[at(c, r.s)]}", c.edge[at(c, r.s)] < c.ridges[n].hill.way)
            for (l in spec.lakes) assertTrue("${c.name}: ${c.edge[at(c, l.s)]}", c.edge[at(c, l.s)] < 7.0)
            if (spec.canyons.isNotEmpty()) assertTrue("${c.name}: ${c.edge.minOrNull()}", c.edge.minOrNull()!! < 7.0)
            for (e in c.edge) assertTrue(e in 2.0..RACE_EDGE + 1e-9)
        }
    }

    /** The curved courses (1.9.0): jumps, tunnels, hills and gorges keep off the start stretch, the tunnels lie on the line, the curved ground is smooth. */
    @Test fun theElementsOfACurvedCourseKeepOffTheStartAndItsTunnelsLieOnTheLine() {
        var curved = 0
        for (k in 0 until Courses.count) {
            val spec = Courses.specs[k]
            val shape = spec.polar ?: continue
            curved++
            RaceTrack.select(k); World.useCourse(true)
            val c = RaceTrack.course
            val len = c.length
            fun ok(a: Double, b: Double) = a > 90.0 && b < len - 130.0
            for (r in spec.ramps) assertTrue("${c.name}: ramp row at ${r.s}", ok(r.s - 28.0, r.s + 45.0))
            for (t in spec.ridges) assertTrue("${c.name}: tunnel at ${t.s}", ok(t.s - 58.0, t.s + 58.0))
            for (p in spec.pads) assertTrue("${c.name}: pad at $p", p > 50.0 && p < len - 100.0)
            for (f in spec.polarRelief) {
                val i = ((f.center / (2 * PI)) * RaceTrack.size).toInt()
                val a = RaceTrack.along[i]
                assertTrue("${c.name}: relief at $a", ok(a - f.half, a + f.half))
            }
            // each tunnel: the course is within a few metres of its way's axis all along
            for ((n, tn) in c.ridges.withIndex()) {
                val h = tn.hill
                var s = -BIG_TUNNEL_REACH
                while (s <= BIG_TUNNEL_REACH) {
                    val i = RaceTrack.indexAt(spec.ridges[n].s + s)
                    val l = h.across(RaceTrack.xs[i], RaceTrack.zs[i])
                    assertTrue("${c.name} tunnel $n: the course is ${abs(l)} m off the way's axis at $s", abs(l) < 6.0)
                    s += 6.0
                }
                assertTrue(World.inTunnel(tn.x, tn.z) > 0.9)
                assertFalse(World.keeps(Tree(tn.x, tn.z, 1.0, "t")))
            }
            // the curved ground: a hill's crest on the line is its height, a gorge's floor is plain, and no slope is steeper than a pod can ride
            for (f in spec.polarRelief) {
                val x = shape.radius(f.center) * kotlin.math.cos(f.center); val z = shape.radius(f.center) * kotlin.math.sin(f.center)
                val rise = PolarGround.rise(shape, c.polarRelief, x, z)
                if (!f.gorge) assertTrue("${c.name}: a hill's crest is $rise", rise > f.height * 0.9) else assertEquals("${c.name}: a gorge's floor", 0.0, rise, 0.5)
            }
            var steepest = 0.0
            for (i in 0 until RaceTrack.size step 10) for (off in -88..88 step 8) {
                val x = RaceTrack.xs[i] - RaceTrack.dzs[i] * off; val z = RaceTrack.zs[i] + RaceTrack.dxs[i] * off
                val e = 0.5
                val gx = (PolarGround.rise(shape, c.polarRelief, x + e, z) - PolarGround.rise(shape, c.polarRelief, x - e, z)) / (2 * e)
                val gz = (PolarGround.rise(shape, c.polarRelief, x, z + e) - PolarGround.rise(shape, c.polarRelief, x, z - e)) / (2 * e)
                steepest = maxOf(steepest, hypot(gx, gz))
                assertTrue(PolarGround.rise(shape, c.polarRelief, x, z) >= 0.0)
            }
            assertTrue("${c.name}: too steep: $steepest", steepest < 1.0)
            // the pod can ride the whole line (no rock but the tunnels' own, and in them the way)
            var i = 0
            while (i < RaceTrack.size) {
                val x = RaceTrack.xs[i]; val z = RaceTrack.zs[i]
                assertNull("${c.name}: rock on the line at sample $i", World.pushOut(x, z, groundHeight(x, z), POD_RADIUS + POD_ROCK_MARGIN, false))
                i += 4
            }
            // the ramps are the course's own: each raises the ground at its lip and is in the near list
            for (r in c.ramps) {
                val x = r.x + r.dx * (RAMP_LEN - 1.0); val z = r.z + r.dz * (RAMP_LEN - 1.0)
                assertTrue("${c.name}: no ramp at ${r.x}, ${r.z}", World.rampRise(r, x, z) > 2.0)
                assertTrue(World.rampsNear(r.x, r.z, 60.0, 16).any { it === r })
            }
        }
        assertEquals(3, curved)
    }

    @Test fun theNetRulesCarryTheCourse() {
        val st = Start(newCode(), 5, listOf(Entry(newCode(12), "a", 0), Entry(newCode(12), "b", 1)), RaceRules(3, 1, 1, 6))
        val back = parseStart(encodeStart(st))
        assertNotNull(back)
        assertEquals(6, back!!.rules.track)
        assertEquals(Courses.norm(6), 6)
        assertEquals(0, Courses.norm(8))
    }

    @Test fun theNextCourseIsRandomAndNeverTheSameTwice() {
        val seen = HashSet<Int>()
        val rnd = kotlin.random.Random(7)
        var last = 0
        repeat(200) {
            val k = Courses.pickNext(last, rnd)
            assertTrue(k in 0 until Courses.count)
            assertFalse("the same course twice: $k", k == last)
            seen += k; last = k
        }
        assertEquals(Courses.count, seen.size)
        // none played yet: any at all
        val first = HashSet<Int>(); repeat(200) { first += Courses.pickNext(-1, rnd) }
        assertEquals(Courses.count, first.size)
    }

    @Test fun selectingACourseRemakesTheTrackAndTheWorld() {
        RaceTrack.select(0); val e0 = RaceTrack.epoch; val l0 = RaceTrack.length
        World.useCourse(true)
        assertTrue(World.cellAt(RaceTrack.course.ramps.first().x, RaceTrack.course.ramps.first().z).ramps.isNotEmpty())
        RaceTrack.select(2)
        assertTrue(RaceTrack.epoch > e0)
        assertNotNull(RaceTrack.course.ridges.firstOrNull())
        assertTrue(RaceTrack.length != l0)
        assertEquals(2, RaceTrack.index)
        assertEquals(RaceTrack.course.pads.size, RaceTrack.pads.size)
        // the world of the old course is gone: the first course's first ramp is not in the cells now
        assertTrue(World.cellAt(Courses.build(0).ramps.first().x, Courses.build(0).ramps.first().z).ramps.none { it.x == Courses.build(0).ramps.first().x })
    }
}
