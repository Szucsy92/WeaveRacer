/*
 * Weave Racer - CourseWorldTest.kt
 * The course engine (package world) under all seven courses: each is ridden from the start to the finish, what is seen is what is touched, the trees stand rooted
 * and upright, the caves are halls and not pipes, the forks are announced, and every course has a look of its own.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import com.weaveracer.game.world.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

class CourseWorldTest {
    private val all get() = CourseCatalog.specs.indices

    @Test fun thereAreSevenCoursesEachWithItsOwnLook() {
        assertEquals(7, CourseCatalog.count)
        assertEquals(7, CourseCatalog.specs.map { it.id }.toSet().size)
        assertEquals("a soil of its own", 7, CourseCatalog.specs.map { it.look.soil }.toSet().size)
        assertEquals("an air of its own", 7, CourseCatalog.specs.map { it.look.fogNear to it.look.fogFar }.toSet().size)
        for (c in CourseCatalog.specs) { assertTrue(c.name.isNotBlank() && c.line.isNotBlank() && c.tags.isNotEmpty()); assertTrue(c.laps in 1..9) }
    }

    /** The gate of the plan: no invisible wall, no unjustified stop, no sinking, on any course, wherever on the way one rides. */
    @Test fun everyCourseIsRiddenThroughWithoutAStopOrASink() {
        for (c in all) for (lane in doubleArrayOf(0.0, -0.45, 0.45)) {
            val s = Simulation(); s.trackId = c; s.reset(Difficulty.NORMAL, GameMode.RACE, Phase.RUNNING); s.race.countdown = 0.0; s.throttle = true
            val w = RaceTrack.world; val r = s.race; var t = 0.0; var sink = 0.0; var slow = 99.0; val resets = r.resets; var air = 0.0
            while (!r.finished && t < 400) {
                stepRace(s, lineSteer(s, lane, 16.0, 2.4), 1.0 / 60); s.elapsed += 1.0 / 60; t += 1.0 / 60
                sink = max(sink, w.terrain.height(s.x, s.z) - r.y); if (t > 8) slow = minOf(slow, r.speed); if (r.air > 0.1) air += 1.0 / 60
            }
            println("%-10s lane %5.2f  %s  crashes %d  slowest %.1f m/s  in the air %.1f s".format(w.spec.id, lane, raceClock(r.finishTime), r.crashes, slow, air))
            assertTrue("${w.spec.id} $lane: not finished", r.finished)
            assertEquals("${w.spec.id} $lane: put back on the way", resets, r.resets)
            assertTrue("${w.spec.id} $lane: sank $sink m", sink < 0.3)
            assertTrue("${w.spec.id} $lane: held up, $slow m/s", slow > 12.0)
            assertTrue("${w.spec.id} $lane: no jump on it", air > 2.0)
        }
    }

    /** The physical ground is the seen ground: a ball let down anywhere comes to rest on the height the GPU draws. */
    @Test fun whatIsSeenIsWhatIsTouched() {
        for (c in all) {
            val w = CourseWorlds.get(c); val t = Touch(); val k = Collision.Work(); val g = w.terrain
            for (n in 0 until 400) {
                val x = g.x0 + 20 + Noise.dice(n, 1, 5) * ((g.nx - 1) * Terrain.STEP - 40); val z = g.z0 + 20 + Noise.dice(n, 2, 5) * ((g.nz - 1) * Terrain.STEP - 40); val y = g.height(x, z)
                val nn = V3(); g.normal(x, z, nn); if (nn.y < 0.8) continue
                assertTrue("${w.spec.id}: nothing under it", w.collision.nearest(x, y + 0.3, z, 0.6, t, k))
                assertTrue("${w.spec.id}: the ground is ${t.dist} away, not 0.3", t.dist < 0.34)
            }
            for (s in w.solids) { assertEquals(0, s.idx.size % 3); assertTrue(s.idx.all { it in 0 until s.count }) }
        }
    }

    @Test fun theTreesStandRootedAndOffTheWay() {
        for (c in all) {
            val w = CourseWorlds.get(c); val sp = Spot(); val nn = V3()
            for (p in w.placed.plants) {
                val g = w.terrain.height(p.x, p.z)
                assertTrue("${w.spec.id}: a tree floats ${p.y - g} m", p.y - g < 0.05); assertTrue("${w.spec.id}: a tree is buried ${g - p.y} m", g - p.y < 2.5)
                w.terrain.normal(p.x, p.z, nn); assertTrue("${w.spec.id}: a tree on a wall (${nn.y})", nn.y > 0.5)
            }
            if (w.spec.look.treesOn == 0.0) for (p in w.placed.plants) { w.route.find(p.x, p.y, p.z, sp, false); val l = w.route.lines[sp.line]; if (abs(sp.over) < 6) assertTrue("${w.spec.id}: a tree on the way at u ${l.u[sp.i]}", abs(sp.side) > l.half[sp.i] || hypot(p.x - l.x[sp.i], p.z - l.z[sp.i]) > l.half[sp.i]) }
        }
    }

    /** The caves of before were a pipe of 6 to 7 m: these are at least twice that, and no two places of one are alike. */
    @Test fun theCavesAreHallsOfChangingSize() {
        for (c in all) {
            val w = CourseWorlds.get(c); val l = w.main
            for (cave in w.spec.caves) {
                val a = l.atKnot(cave.from) + 15; val b = l.atKnot(cave.to) - 15; val roofs = (a..b).filter { l.roof[it] > 0 }.map { l.roof[it] }; val halves = (a..b).map { l.half[it] }
                assertTrue("${w.spec.id}: ${roofs.minOrNull()} m high", roofs.isNotEmpty() && roofs.min() > 8.0 && roofs.max() > 13.0)
                assertTrue("${w.spec.id}: ${halves.min()} m half", halves.min() > 8.0)
                assertTrue("${w.spec.id}: all of one size", halves.max() - halves.min() > 1.5 && roofs.max() - roofs.min() > 1.5)
            }
        }
        assertTrue(CourseCatalog.specs.count { it.caves.isNotEmpty() } >= 5)
    }

    @Test fun theForksAreMarkedBeforeTheyPart() {
        var forks = 0
        for (c in all) {
            val w = CourseWorlds.get(c); val m = w.placed.marks
            for (b in w.route.branches) {
                forks++
                var before = 0
                for (i in 0 until m.count) { val kind = m.data[i * 4 + 2].toInt(); if (kind == MarkKind.HIGH.ordinal || kind == MarkKind.LOW.ordinal || kind == MarkKind.COVERED.ordinal) { val d = hypot(m.pos[i * 3] - b.x[0], m.pos[i * 3 + 2] - b.z[0]); if (d < 130) before++ } }
                assertTrue("${w.spec.id}: a fork nobody announces ($before)", before > 8)
            }
        }
        assertTrue("$forks forks", forks >= 5)
    }

    /** Water never comes from nowhere: every fall asked for has a lip on solid rock, stands over the way, and ends on the ground. */
    @Test fun everyFallComesOverAnEdge() {
        for (c in all) {
            val w = CourseWorlds.get(c); assertEquals("${w.spec.id}: a fall found no edge", w.spec.falls.size, w.placed.falls.size)
            for (f in w.placed.falls) {
                assertTrue("${w.spec.id}: ${f.drop} m high", f.drop > 6.0)
                assertTrue("${w.spec.id}: it ends ${f.y - w.terrain.height(f.x, f.z)} m over the ground", abs(f.y - w.terrain.height(f.x, f.z)) < 1.5)
                // the first rows of its sheet run on the rock
                val p = f.sheet.pos; for (k in 0 until 40) assertTrue("${w.spec.id}: the stream hangs in the air", p[k * 3 + 1] - w.collision.top(p[k * 3].toDouble(), p[k * 3 + 2].toDouble()) < 0.6)
            }
        }
    }

    @Test fun thereIsNoWaterInThePipe() {
        for (c in all) {
            val w = CourseWorlds.get(c); val lake = w.lake ?: continue; val k = w.lakeMask!!; val l = w.main; var crossed = 0; val p = V3()
            for (i in 0 until l.n) {
                if (l.way[i] != Way.PIPE) continue
                l.point(i, 0.0, PIPE_R, p); val over = abs(p.y - lake.level)
                if (over < PIPE_R - 1.5 && hypot(p.x - lake.x, p.z - lake.z) < lake.radius + 24) { crossed++; assertTrue("water at the pipe's middle, u ${l.u[i]}", k.at(p.x, p.z) < -0.5) }
            }
            assertTrue("the pipe never goes through the surface", crossed > 10)
            assertEquals("open water far from it", 7.9, k.at(lake.x - lake.radius * 0.7, lake.z), 0.1)
        }
    }

    @Test fun theBoostPadsWorkButAreNotDrawn() {
        for (c in all) { val w = CourseWorlds.get(c); assertTrue(w.placed.pads.isNotEmpty()); val m = w.placed.marks; for (i in 0 until m.count) assertTrue(m.data[i * 4 + 2].toInt() != MarkKind.PAD.ordinal) }
    }

    @Test fun theThreeNewCoursesAreWhatTheySay() {
        val m = CourseWorlds.get(CourseCatalog.specs.indexOfFirst { it.id == "mountains" }).main
        assertTrue("down the mountain: ${m.y[0] - m.y[m.n - 1]} m", m.y[0] - m.y[m.n - 1] > 300)
        val a = CourseWorlds.get(CourseCatalog.specs.indexOfFirst { it.id == "ascent" }); assertTrue("up: ${a.main.y[a.main.n - 1] - a.main.y[0]} m", a.main.y[a.main.n - 1] - a.main.y[0] > 200); assertTrue(a.spec.caves.size >= 4)
        val r = CourseWorlds.get(CourseCatalog.specs.indexOfFirst { it.id == "coaster" }); assertTrue(r.spec.loops.size >= 2)
        var low = 1.0; for (i in 0 until r.main.n) low = minOf(low, r.main.uy[i]); assertTrue("upside down in the loops: $low", low < -0.95)
        assertNotNull(r)
    }
}
