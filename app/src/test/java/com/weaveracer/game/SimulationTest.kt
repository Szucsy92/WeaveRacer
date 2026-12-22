/*
 * Weave Racer - SimulationTest.kt (unit test)
 * Tests: the deterministic world (hash, terrain, forest, secrets, gates, holes) and the run rules (hits, pause, power-ups,
 * levels, Boost, catches, the Follow intro).
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/** Pins the deterministic world math (hash, terrain, forest layout, secrets, gates, holes) and the run rules. */
class SimulationTest {
    private val eps = 1e-9

    @Test fun hashIsDeterministic() {
        assertEquals(0.0, hash(0, 0, 0), eps)
        assertEquals(0.3958342600138472, hash(1, 2, 3), eps)
        assertEquals(0.7275680230761804, hash(-5, 17, 9), eps)
        assertEquals(0.8135099971698387, hash(123, -456, 300), eps)
        assertEquals(0.485344967452191, hash(40, -40, 700), eps)
    }

    @Test fun groundHeightIsStable() {
        Footing.none()   // (the runner's own forest floor, whatever course a test before this one was on)
        assertEquals(1.6749659868179967, groundHeight(0.0, 0.0), 1e-12)
        assertEquals(2.7543597516443588, groundHeight(10.5, -3.2), 1e-12)
        assertEquals(-0.8538491050221727, groundHeight(-47.3, 88.1), 1e-12)
    }

    @Test fun forestLayoutIsStable() {
        // 1.9.7: the same woods every time, about as many trees as the keep asks for, and no two trunks nearer than the spacing
        val t = treesAround(0, 0, 0.57)
        val again = treesAround(0, 0, 0.57)
        assertEquals(t.size, again.size)
        for (k in t.indices) { assertEquals(t[k].id, again[k].id); assertEquals(t[k].x, again[k].x, 0.0) }
        val cells = (2 * RADIUS + 1) * (2 * RADIUS + 1)
        val want = cells * 0.57 / (FOREST_SPREAD * FOREST_SPREAD)
        assertTrue("trees ${t.size} of $want", t.size > want * 0.8 && t.size < want * 1.25)
        val d = forestSpacing(0.57)
        var nearest = Double.MAX_VALUE
        for (i in t.indices) for (j in i + 1 until t.size) nearest = min(nearest, hypot(t[i].x - t[j].x, t[i].z - t[j].z))
        assertTrue("two trunks only $nearest m apart (spacing $d)", nearest >= d - 1e-9)
    }

    @Test fun treesStayApartAtEveryDensityAndTheForestKeepsItsCount() {
        for (keep in listOf(0.12, 0.2, 0.57, 0.69)) {
            val t = treesAround(-5, 9, keep)
            val cells = (2 * RADIUS + 1) * (2 * RADIUS + 1)
            val want = cells * keep / (FOREST_SPREAD * FOREST_SPREAD)
            assertTrue("keep $keep: ${t.size} trees of $want", t.size > want * 0.7 && t.size < want * 1.4)
            val d = forestSpacing(keep)
            var nearest = Double.MAX_VALUE
            for (i in t.indices) for (j in i + 1 until t.size) nearest = min(nearest, hypot(t[i].x - t[j].x, t[i].z - t[j].z))
            assertTrue("keep $keep: two trunks only $nearest m apart (spacing $d)", nearest >= d - 1e-9)
        }
    }

    /** The tree store hands out the very same trees the second time (no garbage per cell border). */
    @Test fun treeStoreReusesTrees() {
        for ((cx, cz, keep) in listOf(Triple(0, 0, 0.57), Triple(-7, 31, 0.75), Triple(1000, -2000, 0.66))) {
            val got = treesAround(cx, cz, keep)
            val again = treesAround(cx, cz, keep)
            assertEquals(got.size, again.size)
            // (the store is emptied whenever it is full; when that happened during these calls - it depends on what the tests before filled it with -
            // the next call is served from it again)
            val third = treesAround(cx, cz, keep)
            for (k in got.indices) assertTrue("tree $k is built anew every time", got[k] === again[k] || again[k] === third[k])
        }
        // the shadow ring (a wider window without its inner cells) is built from the same trees
        val ring = treesAround(0, 0, 0.57, 22, skipInner = RADIUS)
        val window = treesAround(0, 0, 0.57)
        assertTrue(ring.none { r -> window.any { it === r } })
        assertTrue(ring.isNotEmpty())
    }

    /** A near-tree list holds every tree within its reach of the asked-about point, in the forest's own order, wherever the point has got to. */
    @Test fun nearTreesHoldEveryTreeWithinReachInForestOrder() {
        val s = Simulation()
        s.trees = treesAround(0, 0, 0.66)
        val near = NearTrees(18.0, 4.0)
        for (step in 0 until 400) {
            val x = -50.0 + step * 0.25; val z = -40.0 + step * 0.2
            val got = near.get(s, x, z)
            val want = s.trees.filter { hypot(it.x - x, it.z - z) <= near.need }.map { it.id }
            assertEquals(want, got.filter { hypot(it.x - x, it.z - z) <= near.need }.map { it.id })
            assertTrue(got.size < s.trees.size)
        }
        s.trees = emptyList()   // a replaced forest invalidates the list at once
        assertEquals(0, near.get(s, 0.0, 0.0).size)
    }

    @Test fun fullRunStaysSane() {
        val s = Simulation()
        beginRun(s)
        s.trees = treesAround(0, 0, 0.57)
        for (i in 0 until 600) stepSimulation(s, if (i % 200 < 100) 0.5 else -0.3, 1.0 / 60)
        // A trunk hit slides the runner and keeps the heading, so the run is checked for sane behaviour rather than exact
        // numbers: still running, finite, and roughly the distance a 10 s run covers.
        assertEquals(Phase.RUNNING, s.phase)
        assertTrue(s.hits >= 0)
        assertTrue(s.x.isFinite() && s.z.isFinite() && s.heading.isFinite())
        assertTrue(s.distance in 60.0..95.0)
        assertTrue(s.stride > 0.0)
        assertTrue(s.z < -50.0)   // it kept running forward (-z)
    }

    /** The Follow intro is played in the runner's frame: steering left, right or not at all, the orb passes him beside and ends up ahead. */
    @Test fun followIntroOvertakesWhicheverWayTheRunnerTurns() {
        for (steer in doubleArrayOf(-1.0, -0.4, 0.0, 0.4, 1.0)) {
            val s = Simulation()
            s.mode = GameMode.FOLLOW
            beginRun(s)
            var introSteps = 0
            var besideSteps = 0
            var closest = Double.MAX_VALUE
            for (i in 0 until 900) {
                stepSimulation(s, steer, 1.0 / 60)
                if (s.phase != Phase.RUNNING) continue
                if (!s.foIntro) break
                introSteps++
                val dx = s.fox - s.x; val dz = s.foz - s.z
                val ahead = dx * -kotlin.math.sin(s.heading) + dz * -kotlin.math.cos(s.heading)
                val lateral = dx * kotlin.math.cos(s.heading) + dz * -kotlin.math.sin(s.heading)
                if (ahead in -2.0..2.0) { besideSteps++; closest = minOf(closest, kotlin.math.abs(lateral)) }
            }
            assertTrue(s.foKicked)
            assertEquals(FOLLOW_INTRO_TIME, introSteps / 60.0, 0.1)                       // the whole overtaking lasts FOLLOW_INTRO_TIME
            assertEquals(FOLLOW_BESIDE_TO - FOLLOW_BESIDE_FROM, besideSteps / 60.0, 0.1)  // and the orb is beside him for the slow part of it
            assertTrue("passed him at ${"%.2f".format(closest)} m", closest > FOLLOW_PASS - 0.4)   // never through the runner (4.0.0: 2.07-2.19 m in ~3 % of the random starts, where the drift to the end lane crosses his line mid-pass; well clear of him)
            val dx = s.fox - s.x; val dz = s.foz - s.z
            val ahead = dx * -kotlin.math.sin(s.heading) + dz * -kotlin.math.cos(s.heading)
            assertEquals(FOLLOW_INTRO_END, ahead, 0.7)                                        // in front of him, in the direction he now faces
        }
    }

    /** The intro's sideways movement is smooth: in the open it never exceeds a few m/s, changes gently, and is nil at the hand-over (no kink as the orb joins him). */
    @Test fun followIntroSidewaysMoveIsSmooth() {
        for (seed in 0 until 6) {
            val s = Simulation()
            s.mode = GameMode.FOLLOW
            beginRun(s)
            s.trees = emptyList()
            var prevLat = Double.NaN; var prevV = Double.NaN
            var maxV = 0.0; var maxJump = 0.0; var lastV = 0.0
            for (i in 0 until 900) {
                stepSimulation(s, 0.0, 1.0 / 60)
                if (s.phase != Phase.RUNNING) continue
                if (!s.foIntro) break
                val dx = s.fox - s.x; val dz = s.foz - s.z
                val lat = dx * kotlin.math.cos(s.heading) + dz * -kotlin.math.sin(s.heading)
                if (!prevLat.isNaN()) {
                    val v = (lat - prevLat) * 60.0
                    maxV = maxOf(maxV, kotlin.math.abs(v))
                    if (!prevV.isNaN()) maxJump = maxOf(maxJump, kotlin.math.abs(v - prevV) * 60.0)   // m/s2
                    prevV = v; lastV = v
                }
                prevLat = lat
            }
            assertTrue("sideways speed in the intro $maxV (seed $seed)", maxV < 5.0)   // (the pass is 3.5-4.9 m/s sideways over 600 random starts, at under 6.1 m/s2: smooth; 4.5 was a guess)
            assertTrue("sideways acceleration in the intro $maxJump (seed $seed)", maxJump < 14.0)
            assertTrue("sideways speed at the hand-over $lastV (seed $seed)", kotlin.math.abs(lastV) < 0.6)
        }
    }

    /** The Follow orb never goes through a trunk: not in the intro, not on its route, not after a dart. */
    @Test fun followOrbNeverEntersATrunk() {
        for (steer in doubleArrayOf(-0.6, 0.0, 0.6)) {
            repeat(4) {
                val s = Simulation()
                s.mode = GameMode.FOLLOW
                beginRun(s)
                s.trees = treesAround(0, 0, 0.57)
                for (i in 0 until 480) {
                    stepSimulation(s, steer, 1.0 / 60)
                    if (s.phase != Phase.RUNNING) continue
                    for (tree in s.trees) {
                        if (s.cleared.contains(tree.id)) continue
                        val ddx = s.fox - tree.x; val ddz = s.foz - tree.z
                        if (ddx * ddx + ddz * ddz > 12.0) continue
                        val e = orbHardE(s, tree)   // (the wall in force: v7's, or the escape mode's smaller one)
                        assertTrue("orb inside trunk ${tree.id} (e=$e) at step $i", e >= 0.98)
                    }
                }
            }
        }
    }

    /** A Freezer orb slows the Follow orb with the runner, so that the gap holds; a Ghost orb is the runner's alone: the Follow orb stays out of trunks. */
    @Test fun followOrbSlowsWithTheFreezerAndNeverGhosts() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.trees = treesAround(0, 0, 0.57)
        for (i in 0 until 600) { stepSimulation(s, 0.0, 1.0 / 60); if (s.phase == Phase.RUNNING && !s.foIntro) break }
        assertTrue(!s.foIntro)
        for (i in 0 until 30) stepSimulation(s, 0.0, 1.0 / 60)
        val gap0 = kotlin.math.hypot(s.fox - s.x, s.foz - s.z)
        val fovBefore = s.fov
        s.powerUp = PowerUpType.FREEZER; s.powerUpTime = 0.0
        stepSimulation(s, 0.0, 1.0 / 60)
        assertTrue(s.fov < fovBefore * 0.7)                                                  // at once, not eased over half a second
        for (i in 0 until 119) stepSimulation(s, 0.0, 1.0 / 60)
        assertTrue(s.fov < runnerPace(s) / FREEZER_SLOW * 0.85)                              // it has slowed with him (well under the unfrozen pace)
        assertTrue(kotlin.math.hypot(s.fox - s.x, s.foz - s.z) < gap0 + 4.0)               // and the gap has not run away
        s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
        for (i in 0 until 180) {
            stepSimulation(s, 0.0, 1.0 / 60)
            for (tree in s.trees) {
                if (s.cleared.contains(tree.id)) continue
                val ddx = s.fox - tree.x; val ddz = s.foz - tree.z
                if (ddx * ddx + ddz * ddz > 12.0) continue
                val e = orbHardE(s, tree)
                assertTrue("the orb went into trunk ${tree.id} while the runner had the Ghost orb", e >= 0.98)
            }
        }
    }

    @Test fun specialWorldsAreStable() {
        val h = holesAround(100.0, -300.0).first { it.id == "h0:-2" }
        assertEquals(77.62008726192175, h.x, 1e-9)
        assertEquals(-317.87601817466225, h.z, 1e-9)

        val sec = secretsAround(100.0, 100.0)[0]   // the relic lattice is much sparser now
        assertEquals("s1:0", sec.id)   // (the relic lattice moved with the sparser placement; the values are today's)
        assertEquals(SecretType.SPIRAL, sec.type)
        assertEquals(269.73821634769865, sec.x, 1e-9)
        assertEquals(84.49853179266177, sec.z, 1e-9)

        // The gate lattice is much sparser now: look for any gate in a wide area instead of one fixed cell.
        val g = (-6..6).flatMap { i -> (-6..6).flatMap { j -> gatesAround(i * GATE_CELL + 1.0, j * GATE_CELL + 1.0) } }.first()
        assertTrue(g.angle >= 0.0 && g.angle < PI)

        assertEquals(1.3403078351030844, universeHue(1), 1e-12)   // (4.1.6: 50-310 degrees, as before 4.1.0)
        assertNull(placePowerUp(10.0, -20.0, 1, 150, 0.3))
    }

    @Test fun fifthTreeHitEndsTheRun() {
        val s = Simulation()
        beginRun(s)
        s.phase = Phase.RUNNING
        val tree = Tree(0.0, -2.0, 1.0, "t")
        s.trees = listOf(tree)
        fun hit() { s.x = 0.0; s.z = -2.0; s.cooldown = 0.0; s.lastTree = ""; collide(s, tree) }
        repeat(4) { hit() }
        assertEquals(Phase.RUNNING, s.phase)   // four hits are survived
        hit()
        assertEquals(Phase.FALLING, s.phase)   // the fifth ends the run
    }

    @Test fun powerUpsNeverSpawnAtRateZero() {
        val s = Simulation()
        beginRun(s)
        s.phase = Phase.RUNNING
        s.distance = 500.0
        val before = Tuning.powerUps
        try {
            Tuning.powerUps = 0.0
            assertTrue(!canSpawnPowerUp(s, 0.0, false))
            Tuning.powerUps = 1.0
            assertTrue(canSpawnPowerUp(s, 0.0, false))
        } finally { Tuning.powerUps = before }
    }

    @Test fun dayGateDiveRunsOnceAndFlipsTheWorld() {
        val s = Simulation()
        beginRun(s)
        s.mode = GameMode.FREEROAM
        s.phase = Phase.RUNNING
        val gate = DayGate(0.0, -3.0, "d")
        s.x = 0.0; s.z = -3.0 + 2.0   // inside the trigger radius
        assertTrue(enterDayGate(s, gate))
        var guard = 0
        while (s.dive >= 0 && guard++ < 200) stepSimulation(s, 0.0, 0.02)
        assertEquals(-1.0, s.dive, 0.0)   // the fall is over
        assertEquals(1, s.daySide)        // the world flipped exactly once
        assertEquals(-3.0 - 2.0, s.z, 1e-6)   // came out at the opposite point of the ring
    }

    @Test fun aDayGateInSurviveBringsItsOwnDay() {
        val s = Simulation()
        beginRun(s)
        s.mode = GameMode.FREEROAM
        s.phase = Phase.RUNNING
        s.surviveTime = 5.0
        val gate = DayGate(0.0, 0.0, "d")
        s.x = 0.0; s.z = 1.0; s.heading = PI
        assertTrue(enterDayGate(s, gate))
        repeat(60) { stepSimulation(s, 0.0, 1.0 / 60) }
        assertTrue(s.surviveDay)
        assertEquals(0, s.daySide)   // the time outside Survive is untouched
    }

    @Test fun pauseFreezesTimeAndExitReturnsToMenu() {
        val s = Simulation()
        beginRun(s)
        stepSimulation(s, 0.0, 0.05); repeat(30) { stepSimulation(s, 0.0, 0.05) }
        assertEquals(Phase.RUNNING, s.phase)
        assertTrue(requestPause(s))
        repeat(40) { stepSimulation(s, 0.0, 0.05) }
        assertEquals(PauseState.PAUSED, s.pause)
        val d = s.distance
        stepSimulation(s, 0.0, 0.05)
        assertEquals(d, s.distance, 0.0)
        assertTrue(requestExit(s))
        repeat(30) { stepSimulation(s, 0.0, 0.05) }
        assertEquals(Phase.MENU, s.phase)
    }

    /**
     * Normalised distance of the Follow orb from the hard edge it is held to now (the trunk's collision edge plus the berth in force: usually
     * FOLLOW_CLEAR, less while an escape through a narrow place is under way): below 1 it is inside the trunk.
     */
    private fun orbHardE(s: Simulation, tree: Tree): Double {
        val (ax, az) = if (s.foGhost > 0.0 && s.foGhostThrough) orbThroughWall(tree) else orbWall(s, tree, s.foClear)   // (v7's edge in the ordinary run, the core in the escape mode)
        val ddx = s.fox - tree.x; val ddz = s.foz - tree.z
        return kotlin.math.sqrt((ddx / ax) * (ddx / ax) + (ddz / az) * (ddz / az))
    }

    /** Normalised distance of the Follow orb from a trunk's clearance ellipse: below 1 it is inside the trunk. */
    private fun orbTrunkE(s: Simulation, tree: Tree): Double {
        if (s.foSoftK > 0.0) return orbHardE(s, tree)   // (an escape is on: the wall in force)
        val (cx, cz) = tree.collisionRadii
        val ddx = s.fox - tree.x; val ddz = s.foz - tree.z
        return kotlin.math.sqrt((ddx / (cx + FOLLOW_CLEAR)) * (ddx / (cx + FOLLOW_CLEAR)) + (ddz / (cz + FOLLOW_CLEAR)) * (ddz / (cz + FOLLOW_CLEAR)))
    }

    /** A trunk dead ahead of the orb (nothing left to slide along): it goes round it, stays finite, and does not stay pinned to the bark. */
    @Test fun followOrbGetsPastATrunkDeadAhead() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        val tree = Tree(0.0, -40.0, 1.0, "t")
        s.foPlan = 0; s.foPhase = 0.0                            // beginRun picks a random route: pin it, or the test is flaky
        s.trees = listOf(tree)
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 10.0; s.z = -20.0; s.heading = 0.0                 // the runner passes well to the side of the trunk
        s.fox = 0.0; s.foz = -34.0; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        val x0 = s.fox; val z0 = s.foz
        for (i in 0 until 360) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.phase != Phase.RUNNING) break
            assertTrue(s.fox.isFinite() && s.foz.isFinite() && s.foh.isFinite() && s.fov.isFinite())
            assertTrue("orb inside the trunk at step $i", orbTrunkE(s, tree) >= 0.999)
        }
        assertTrue(kotlin.math.hypot(s.fox - x0, s.foz - z0) > 8.0)   // it got somewhere
    }

    /** A trunk the shockwave has committed to but that is still drawn (clearedAt in the future) is still a trunk for the Follow orb. */
    @Test fun followOrbRespectsATrunkUntilTheShockwaveHasRemovedIt() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        val tree = Tree(0.0, -30.0, 1.0, "t")
        s.trees = listOf(tree)
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 0.0; s.z = -16.0; s.heading = 0.0
        s.fox = 0.3; s.foz = -29.8; s.foh = 0.0; s.fov = BASE_SPEED   // inside the trunk's clearance
        s.cleared.add(tree.id); s.clearedAt[tree.id] = s.elapsed + 5.0
        stepSimulation(s, 0.0, 1.0 / 60)
        assertTrue(orbTrunkE(s, tree) >= 0.999)
    }

    /**
     * Two trunks whose clearance ellipses overlap leave a cusp where they meet: every way on is inside one of them. The orb used to be
     * pinned there for good (the wedge check fired every half second and its swing was undone by the push out of the trunks).
     */
    @Test fun followOrbLeavesTheCuspBetweenTwoTrunks() {
        val a = Tree(0.0, -40.0, 1.0, "a"); val b = Tree(3.0, -40.0, 1.0, "b")
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.foPlan = 0; s.foPhase = 0.0
        s.trees = listOf(a, b)
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 10.0; s.z = -20.0; s.heading = 0.0
        // where both clearance ellipses meet, on the runner's side, with the orb heading into the cusp
        val ea = a.collisionRadii.first + FOLLOW_CLEAR; val eb = b.collisionRadii.first + FOLLOW_CLEAR
        val px = (3.0 * 3.0 + ea * ea - eb * eb) / (2 * 3.0)
        s.fox = px; s.foz = -40.0 + kotlin.math.sqrt(ea * ea - px * px); s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        val x0 = s.fox; val z0 = s.foz
        var softAt = -1; var pathAt = -1
        for (i in 0 until 210) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.phase != Phase.RUNNING) break
            if (softAt < 0 && s.foSoftK > 0.0) softAt = i
            if (pathAt < 0 && s.foPathN > 0) pathAt = i
            assertTrue("orb slipped through the trunks (ghost) at step $i", s.foGhost == 0.0)
            assertTrue("orb inside a trunk at step $i: ${orbHardE(s, a)} / ${orbHardE(s, b)} (berth ${s.foClear})", orbHardE(s, a) >= 0.98 && orbHardE(s, b) >= 0.98)
        }
        // The first thing it tries when wedged is the soft mode (the core of a trunk is its only wall): it is on before any planned way out.
        assertTrue("the soft mode was never tried in the cusp", softAt >= 0)
        assertTrue("a planned way out came before the soft mode (soft at $softAt, path at $pathAt)", pathAt < 0 || softAt <= pathAt)
        // Pinned, it would not have moved at all. The escape is planned at the first wedge check (half a second in), then followed as a curve
        // (it first has to turn round), so in these 3.5 s (its turn is now as wide as a runner's) it gets some 5 m away, not the 8 the old instant swing managed.
        val left = kotlin.math.hypot(s.fox - x0, s.foz - z0)
        assertTrue("the orb is still pinned in the cusp (moved $left m)", left > 3.0)
    }

    /**
     * The ordinary run is v7's: with no catch and no wedge the escape (soft) mode never comes on, and the berth is the wide one. A lone trunk far ahead
     * is rounded in good time, with the whole of FOLLOW_CLEAR kept.
     */
    @Test fun followOrbOrdinaryRunKeepsV7Walls() {
        for (dx in doubleArrayOf(-0.4, 0.0, 0.4)) {
            val t = Tree(dx, -60.0, 1.0, "t")
            val s = Simulation()
            s.mode = GameMode.FOLLOW
            beginRun(s)
            s.foPlan = 0; s.foPhase = 0.0
            s.trees = listOf(t)
            s.phase = Phase.RUNNING; s.foIntro = false
            s.x = 0.0; s.z = 0.0; s.heading = 0.0
            s.fox = 0.0; s.foz = -14.0; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            var passed = false
            for (i in 0 until 60 * 6) {
                stepSimulation(s, 0.0, 1.0 / 60)
                if (s.phase != Phase.RUNNING) break
                assertTrue("the soft mode came on in an ordinary run (offset $dx, step $i)", s.foSoftK == 0.0 && s.foSoftT == 0.0)
                assertTrue("the berth was not v7's (offset $dx, step $i)", s.foClear == FOLLOW_CLEAR)
                assertTrue("the orb went into the wide berth of the trunk (offset $dx, step $i)", orbTrunkE(s, t) >= 0.999)
                if (s.foz < -66.0) { passed = true; break }
            }
            assertTrue("the orb did not get past the trunk (offset $dx)", passed)
        }
    }

    /** After a catch, while the orb is still near the runner, the escape (soft) mode is on; far from him it is not. */
    @Test fun followOrbCatchRunUsesTheSoftModeOnlyWhileNear() {
        for ((ahead, wantSoft) in listOf(10.0 to true, 30.0 to false)) {
            val s = Simulation()
            s.mode = GameMode.FOLLOW
            beginRun(s)
            s.foPlan = 0; s.foPhase = 0.0
            s.trees = emptyList()
            s.phase = Phase.RUNNING; s.foIntro = false
            s.x = 0.0; s.z = 0.0; s.heading = 0.0
            s.fox = 0.0; s.foz = -ahead; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            s.foRunT = FOLLOW_CATCH_RUN; s.foCatchArm = false
            stepSimulation(s, 0.0, 1.0 / 60)
            assertEquals("soft mode with the orb $ahead m ahead after a catch", wantSoft, s.foSoftK > 0.0)
            if (wantSoft) {   // ...and it fades out again (no shove) once the reason is gone
                s.foRunT = 0.0; s.foz = -22.0; s.foPx = s.fox; s.foPz = s.foz
                repeat(60 * 4) { stepSimulation(s, 0.0, 1.0 / 60) }
                assertEquals("the soft mode did not fade out", 0.0, s.foSoftK, 1e-9)
            }
        }
    }

    /** Two trunks too close together for the orb to use the gap between them are one wall: it goes round the pair instead of into the gap. */
    @Test fun followOrbGoesRoundAClosedGap() {
        val a = Tree(0.0, -45.0, 1.0, "a"); val b = Tree(3.0, -45.0, 1.0, "b")
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.foPlan = 0; s.foPhase = 0.0
        s.trees = listOf(a, b)
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 10.0; s.z = -20.0; s.heading = 0.0
        s.fox = 1.5; s.foz = -30.0; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0     // dead ahead of the middle of the gap
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        var passedAt = -1
        for (i in 0 until 360) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.phase != Phase.RUNNING) break
            assertTrue("orb inside a trunk at step $i", orbTrunkE(s, a) >= 0.999 && orbTrunkE(s, b) >= 0.999)
            if (passedAt < 0 && s.foz < -48.0) passedAt = i
        }
        assertTrue("the orb did not get past the pair (pinned in the gap?)", passedAt >= 0)
    }

    /**
     * The 972 m case of the playtest: the orb pinned between two trunks that touch. The dash squeezes through the pinch (the pair is no wall for it),
     * but never through the middle of either trunk (the core of FOLLOW_GHOST_CORE of the radius), and the through mode ends once it is out of the bark.
     */
    @Test fun ghostDashSqueezesThroughAPinchButNeverThroughATrunkCore() {
        for (gapBetweenBarks in listOf(0.0, -0.15, -0.3)) {
            // The trunk sizes come from the cell a trunk stands in, so b is placed by a few rounds of "my bark's edge is gapBetweenBarks from a's".
            val a = Tree(-1.5, -45.0, 1.0, "a"); val barkA = a.collisionRadii.first - 0.16
            var bx = 1.5
            repeat(6) { bx = a.x + barkA + (Tree(bx, -45.0, 1.0, "b").collisionRadii.first - 0.16) + gapBetweenBarks }
            val b = Tree(bx, -45.0, 1.0, "b")
            val s = Simulation()
            s.mode = GameMode.FOLLOW
            beginRun(s)
            s.foPlan = 0; s.foPhase = 0.0
            s.trees = listOf(a, b)
            s.phase = Phase.RUNNING; s.foIntro = false
            s.x = 10.0; s.z = -20.0; s.heading = 0.0
            s.fox = (a.x + b.x) / 2; s.foz = -44.4; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0     // dead ahead of the pinch between the two
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            s.foGhost = FOLLOW_GHOST_TIME; s.foGhostH = 0.0; s.foPathN = 2; s.foPathI = 1; s.foPathT = 0.0
            s.foPathX[0] = s.fox; s.foPathZ[0] = s.foz; s.foPathX[1] = s.fox; s.foPathZ[1] = s.foz - 14.0
            s.foClear = FOLLOW_GHOST_CLEAR; s.foGhostThrough = true; s.foGhostOutT = 0.0
            var passed = false
            for (i in 0 until 240) {
                stepSimulation(s, 0.0, 1.0 / 60)
                if (s.phase != Phase.RUNNING) break
                for (t in listOf(a, b)) {
                    val (cx, cz) = t.collisionRadii
                    val ex = (s.fox - t.x) / (cx - 0.16); val ez = (s.foz - t.z) / (cz - 0.16)
                    assertTrue("the orb went into a trunk's core (gap $gapBetweenBarks, step $i)", kotlin.math.sqrt(ex * ex + ez * ez) >= FOLLOW_GHOST_CORE - 1e-6)
                }
                if (s.foz < -48.0) { passed = true; break }
            }
            assertTrue("the orb did not get through the pinch (gap $gapBetweenBarks)", passed)
        }
    }

    /** One Survive run up to the red glow; [each] sees every step with the signed distance of the orb ahead of the runner and abeam of him (right is +). */
    private fun surviveIntro(each: (Simulation, Double, Double) -> Unit): Simulation {
        val s = Simulation()
        s.mode = GameMode.SURVIVE
        beginRun(s)
        s.phase = Phase.RUNNING; s.distance = SURVIVE_DARK_AT + 1
        s.trees = treesAround(0, 0, 0.57)
        for (i in 0 until 900) {
            stepSimulation(s, 0.0, 1.0 / 60)
            val dx = s.fox - s.x; val dz = s.foz - s.z
            each(s, dx * -kotlin.math.sin(s.heading) + dz * -kotlin.math.cos(s.heading), dx * kotlin.math.cos(s.heading) + dz * -kotlin.math.sin(s.heading))
            if (surviveStage(s) == SurviveStage.RED) break
        }
        return s
    }

    /**
     * The Survive intro: the red orb comes at the runner from ahead as the lights die (lens kick + sound once, driven by foKick), passes him on its
     * side, never goes through a trunk, and is gone before the red glow starts.
     */
    @Test fun surviveOrbRushesPastBeforeTheRedGlow() {
        var kicks = 0; var last = -1.0; var stageAtKick = SurviveStage.LIT
        var shown = 0; var passLat = Double.NaN; var prevAhead = Double.NaN; var inTrunk = 0; var farthest = 0.0
        val s = surviveIntro { sim, ahead, lat ->
            if (sim.foKick >= 0 && last < 0) { kicks++; stageAtKick = surviveStage(sim) }
            last = sim.foKick
            if (followOrbShown(sim)) {
                shown++; farthest = maxOf(farthest, ahead)
                if (!prevAhead.isNaN() && prevAhead > 0 && ahead <= 0) passLat = lat
                prevAhead = ahead
                for (tree in sim.trees) {
                    val ddx = sim.fox - tree.x; val ddz = sim.foz - tree.z
                    if (ddx * ddx + ddz * ddz > 12.0) continue
                    val e = orbHardE(sim, tree)
                    if (e < 0.98) inTrunk++
                }
            }
        }
        assertEquals(1, kicks)
        assertEquals(SurviveStage.DYING, stageAtKick)                         // it comes into view in the dying light, before the dark
        assertTrue("the orb was never drawn", shown > 60)
        assertTrue("it came from ahead (${"%.0f".format(farthest)} m)", farthest > 30.0)
        assertTrue("the orb passed on side ${s.soSide} at $passLat m", passLat * s.soSide > 1.0 && kotlin.math.abs(passLat) < 10.0)
        assertEquals("the orb went through a trunk", 0, inTrunk)
        assertTrue("the orb is still there when the red glow starts", !followOrbShown(s))
    }

    /** The side the orb passes on alternates from run to run: right, left, right... (whichever it starts with). */
    @Test fun surviveOrbAlternatesItsSide() {
        val sides = (0 until 4).map { surviveIntro { _, _, _ -> }.soSide }
        for (i in 1 until sides.size) assertTrue("the side did not change: $sides", sides[i] != sides[i - 1])
    }

    /** Classic and Survive have no limit to the heading any more: full steering for a few seconds turns the runner right round (it stopped at 37.5 degrees). */
    @Test fun classicAndSurviveCanTurnAnyWay() {
        for (mode in listOf(GameMode.CLASSIC, GameMode.SURVIVE)) {
            val s = Simulation()
            s.mode = mode
            beginRun(s)
            s.phase = Phase.RUNNING
            for (i in 0 until 240) stepSimulation(s, 1.0, 1.0 / 60)
            assertTrue("$mode: heading stopped at ${s.heading} rad", kotlin.math.abs(s.heading) > 3.0)
        }
    }

    /** The lemon-yellow Boost orb: +35 % on the runner (the Follow orb does not speed up with it); it is one of four kinds, and the developer rate can switch it off. */
    @Test fun boostOrbAddsAQuarterToTheRunnerAndIsOneOfFourKinds() {
        fun metres(p: PowerUpType?): Double {
            val s = Simulation()
            beginRun(s)
            s.phase = Phase.RUNNING; s.distance = 300.0
            s.trees = emptyList()
            s.powerUp = p; s.powerUpTime = 0.0
            val d0 = s.distance
            for (i in 0 until 30) stepSimulation(s, 0.0, 1.0 / 60)
            return s.distance - d0
        }
        assertEquals(BOOST_FAST, metres(PowerUpType.BOOST) / metres(null), 0.02)
        assertEquals(1.0, metres(PowerUpType.GHOST) / metres(null), 0.02)
        val s = Simulation(); beginRun(s); s.distance = 300.0
        val plain = runnerPace(s)
        s.powerUp = PowerUpType.BOOST
        assertEquals(plain, runnerPace(s), 1e-9)                                           // the orb's idea of his pace does not include the Boost
        val kinds = HashSet<PowerUpType>()
        for (i in 0 until 400) placePowerUp(0.0, 0.0, i, 7, 0.0)?.let { kinds += it.type }
        assertEquals(PowerUpType.values().toSet(), kinds)
        val before = Tuning.boost
        try {
            Tuning.boost = 0.0
            for (i in 0 until 400) assertTrue(placePowerUp(0.0, 0.0, i, 7, 0.0)?.type != PowerUpType.BOOST)
        } finally { Tuning.boost = before }
    }

    /** A Follow run, after the intro, with the orb [gap] m ahead of the runner and [power] in his hands. */
    private fun followAfterIntro(gap: Double, power: PowerUpType?): Simulation {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.trees = emptyList()
        for (i in 0 until 600) { stepSimulation(s, 0.0, 1.0 / 60); if (s.phase == Phase.RUNNING && !s.foIntro) break }
        assertTrue(!s.foIntro)
        s.fox = s.x - kotlin.math.sin(s.heading) * gap; s.foz = s.z - kotlin.math.cos(s.heading) * gap; s.foh = s.heading
        s.powerUp = power; s.powerUpTime = 0.0
        return s
    }

    /**
     * With the Boost orb the orb can be caught, counted, and only when he is near enough: (1) not caught from farther than FOLLOW_CATCH_GRAB; (2) caught
     * within reach (count 1, the glitch runs, the lens kicks); (3) not twice for the same catch; (4) it flees (its pace is not capped, he is not stuck to it);
     * (5) without the Boost orb it is never caught.
     */
    @Test fun boostOrbCatchesTheFollowOrbOnlyWhenNear() {
        val far = followAfterIntro(8.0, PowerUpType.BOOST)
        stepSimulation(far, 0.0, 1.0 / 60)
        assertEquals(0, far.catches)
        val none = followAfterIntro(FOLLOW_CATCH_REACH - 0.5, null)
        stepSimulation(none, 0.0, 1.0 / 60)
        assertEquals("caught without the Boost orb", 0, none.catches)
        // (4.0.4: a little more lenient - caught from FOLLOW_CATCH_GRAB, 3.5 m - but not from farther)
        val grab = followAfterIntro(FOLLOW_CATCH_GRAB - 0.2, PowerUpType.BOOST); stepSimulation(grab, 0.0, 1.0 / 60)
        assertEquals("not caught at ${FOLLOW_CATCH_GRAB - 0.2} m", 1, grab.catches)
        val beyond = followAfterIntro(FOLLOW_CATCH_GRAB + 0.6, PowerUpType.BOOST); stepSimulation(beyond, 0.0, 1.0 / 60)
        assertEquals("caught from ${FOLLOW_CATCH_GRAB + 0.6} m", 0, beyond.catches)
        val s = followAfterIntro(FOLLOW_CATCH_REACH - 0.5, PowerUpType.BOOST)
        stepSimulation(s, 0.0, 1.0 / 60)
        assertEquals(1, s.catches)
        assertTrue(s.foCaughtT >= 0.0)                                                      // the orb's glitch first...
        assertTrue(orbCatchK(s) in 0.0..1.0 && orbCatchSpread(s) < 0.1)                      // ...starting whole, it slides apart once and together
        assertEquals("it ran before it had formed again", 0.0, s.foRunT, 1e-9)
        var maxRatio = 0.0; var glitchEnd = false; var kicked = false; var peak = 0.0
        for (i in 0 until 240) {
            stepSimulation(s, 0.0, 1.0 / 60)
            if (s.foCaughtT >= 0.0) peak = maxOf(peak, orbCatchSpread(s))
            if (s.foCaughtT < 0.0 && !glitchEnd) { glitchEnd = true; kicked = s.foKick in 0.0..0.05 && s.foRunT > FOLLOW_CATCH_RUN - 0.05 }
            if (glitchEnd) maxRatio = maxOf(maxRatio, s.fov / runnerPace(s))
        }
        assertEquals("the same catch was counted again", 1, s.catches)
        assertTrue("the glitch never ended", glitchEnd && orbCatchK(s) < 0.0)
        assertTrue("it never slid apart", peak > 0.9)
        assertEquals(0.0, orbCatchSpread(s), 1e-9)
        assertTrue("no lens kick and run when it had formed again", kicked)
        assertTrue("the orb does not flee after the catch (its pace peaked at $maxRatio x his)", maxRatio > FOLLOW_BOOST_RATIO + 0.02)
    }

    /** The ghost escape's alpha is 0 outside the escape, fades in and out inside it, and never leaves 0..1. */
    @Test fun orbGhostAlphaFadesInAndOut() {
        val s = Simulation()
        s.foGhost = 0.0
        assertEquals(0.0, orbGhostAlpha(s), eps)
        s.foGhost = FOLLOW_GHOST_TIME - 0.01   // just started
        assertTrue(orbGhostAlpha(s) < 0.05)
        s.foGhost = FOLLOW_GHOST_TIME / 2      // in the middle
        assertEquals(1.0, orbGhostAlpha(s), eps)
        s.foGhost = 0.05                       // about to end
        assertTrue(orbGhostAlpha(s) in 0.0..0.1)
        for (k in 0..220) { s.foGhost = k / 100.0; assertTrue(orbGhostAlpha(s) in 0.0..1.0) }
    }

    /** When an escape ends, the route wish that built up in the pocket is damped and the muted time starts (its gain then ramps back). */
    @Test fun escapeEndDampsTheRouteWish() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.foPlan = 0; s.foPhase = 0.0
        s.trees = listOf()
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 10.0; s.z = -20.0; s.heading = 0.0
        s.fox = 0.0; s.foz = -34.0; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        // a finished two-point (ghost) path: the next step ends it
        s.foPathX[0] = s.fox; s.foPathZ[0] = s.foz; s.foPathX[1] = s.fox; s.foPathZ[1] = s.foz - 14.0
        s.foPathN = 2; s.foPathI = 1; s.foPathT = FOLLOW_GHOST_TIME + 0.1; s.foGhost = 0.0
        s.foPlanF = 1.0
        stepSimulation(s, 0.0, 1.0 / 60)
        assertEquals(0, s.foPathN)
        assertEquals(FOLLOW_ESCAPE_TIME, s.foEscapeT, 1e-9)
        assertTrue("the wish was not damped: ${s.foPlanF}", kotlin.math.abs(s.foPlanF) < 0.5)
    }

    /** The intro hands the runner's own turning rate over to the orb, and its route ease-in does not start again from nothing. */
    @Test fun introHandsOverTheRunnersTurn() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        s.trees = treesAround(0, 0, 0.57)
        var handedOver = false
        for (i in 0 until 600) {
            stepSimulation(s, 0.6, 1.0 / 60)   // (the run starts in AWAKENING: nothing moves for the first 1.15 s)
            if (s.phase == Phase.FALLING || s.phase == Phase.FALLEN) break
            if (s.phase == Phase.RUNNING && !s.foIntro) { handedOver = true; break }
        }
        assertTrue(handedOver)
        assertTrue("foOmega=${s.foOmega}", kotlin.math.abs(s.foOmega) > 0.1)
        assertTrue(s.foAge >= FOLLOW_INTRO_AGE)
    }

    /** The three levels: tree density, how fast the pace grows, and the top pace. */
    @Test fun levelsHaveTheirTreeDensityAndPace() {
        for ((d, v) in listOf(Difficulty.EASY to doubleArrayOf(0.57, 165.0, 13.2, 8.8), Difficulty.NORMAL to doubleArrayOf(0.63, 130.0, 14.8, 9.4), Difficulty.HARD to doubleArrayOf(0.69, 100.0, 16.6, 10.2))) {   // (4.0.3: top pace -5 %, a slower climb)
            assertEquals(v[0], levelOf(d).treeGap, eps); assertEquals(v[1], levelOf(d).accel, eps); assertEquals(v[2], levelOf(d).maxSpeed, eps); assertEquals(v[3], levelOf(d).startSpeed, eps)
        }
    }

    /**
     * The intro orb's sideways dodge is a critically damped spring with a cap on its speed and acceleration: a trunk that suddenly comes into range (a jump of the
     * target) is followed without a kink in the speed, without overshoot, and settles.
     */
    @Test fun introDodgeIsASmoothSpringWithoutOvershoot() {
        for ((w, vMax, aMax) in listOf(Triple(3.0, 1.8, 5.0), Triple(3.6, 2.4, 8.0))) {
            val s = Simulation()
            val dt = 1.0 / 60
            var lastV = 0.0; var worstJerk = 0.0; var maxV = 0.0; var maxN = 0.0
            for (i in 0 until 600) {
                introNudgeSpring(s, 2.6, 0.0, dt, w, vMax, aMax)
                val v = kotlin.math.hypot(s.foIntroVX, s.foIntroVZ)
                maxV = maxOf(maxV, v); maxN = maxOf(maxN, s.foIntroNudgeX)
                worstJerk = maxOf(worstJerk, kotlin.math.abs(v - lastV) / dt); lastV = v
            }
            assertTrue("too fast: $maxV", maxV <= vMax + 1e-9)
            assertTrue("the speed jumps: $worstJerk m/s^2", worstJerk <= aMax * 1.001)
            assertTrue("overshoot: $maxN", maxN <= 2.6 + 1e-6)
            assertEquals(2.6, s.foIntroNudgeX, 0.05)
            assertEquals(0.0, s.foIntroNudgeZ, 1e-9)
        }
        val s = Simulation(); introNudgeSpring(s, 5.0, 5.0, 0.0, 3.0, 1.8, 5.0)
        assertEquals(0.0, s.foIntroNudgeX, 0.0)                                              // a zero step does nothing
    }

    @Test fun redLightAndThreatStartHalfASecondAfterTheSurviveOrbIsGone() {
        val rushEnd = SURVIVE_ORB_START + SURVIVE_ORB_TIME
        assertEquals(rushEnd + SURVIVE_RED_DELAY, LIGHTS_DIE + DARK_PAUSE, 1e-9)
        val s = Simulation()
        s.reset(Difficulty.values()[0], GameMode.SURVIVE, Phase.MENU)
        s.phase = Phase.RUNNING; s.surviveTime = rushEnd + 0.4
        assertEquals(SurviveStage.DARK, surviveStage(s))
        s.surviveTime = rushEnd + 0.55
        assertEquals(SurviveStage.RED, surviveStage(s))
    }

    @Test fun aFreeroamGateIntoSurviveBringsTheSameOrbIntro() {
        val s = Simulation()
        s.reset(Difficulty.values()[0], GameMode.FREEROAM, Phase.MENU)
        beginRun(s)
        s.phase = Phase.RUNNING; s.phaseTime = 0.0
        s.surviveTime = 0.0   // what passing a gate sets
        var seen = false; var t = 0.0
        while (t < SURVIVE_ORB_START + SURVIVE_ORB_TIME * 0.5) {
            stepSimulation(s, 0.0, 1.0 / 60); t += 1.0 / 60
            if (s.soOn) seen = true
        }
        assertTrue("the intro orb is on its way", seen)
        assertTrue("its lens kick came", s.soKicked)
    }

    /**
     * Black holes (4.1.0, 4.1.7): the holes are the same in every universe and only the world's hue changes (50-310 degrees); in the hole he
     * runs at his own pace, tossed about, steering, through the wood without a hit, and comes out where he is (no jump), the swirl let go in
     * its last seconds; the exit flash lasts on while a trunk is round him, so he never comes out stuck in one.
     */
    @Test fun aBlackHoleLetsHimOutWhereHeIs() {
        for (u in 1..20) assertTrue("universe $u hue ${universeHue(u)}", universeHue(u) in 0.9..5.4)
        assertEquals(holesAround(500.0, -300.0).map { it.id }, holesAround(500.0, -300.0).map { it.id })
        var pairs = 0
        for (gx in -5..5) for (gz in -5..5) for (h in holesAround(gx * HOLE_CELL + 110.0, gz * HOLE_CELL + 110.0).filter { it.id == "h$gx:$gz" }) {
            val f = Simulation(); f.reset(Difficulty.HARD, GameMode.FREEROAM, Phase.MENU); beginRun(f); f.phase = Phase.RUNNING
            f.distance = 600.0; f.heading = 0.7 * pairs; f.x = h.x + sin(f.heading); f.z = h.z + cos(f.heading)
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE
            fun forest() {
                val cx = floor(f.x / CELL).toInt(); val cz = floor(f.z / CELL).toInt()
                if (cx == kx && cz == kz) return
                kx = cx; kz = cz
                val ps = holesAround(f.x, f.z)
                f.trees = treesAround(cx, cz, levelOf(f.difficulty).treeGap).filter { t -> ps.all { hypot(t.x - it.x, t.z - it.z) > HOLE_CLEARING } }
            }
            forest()
            assertTrue(enterHole(f, h))
            val steer = if (pairs % 3 == 0) 1.0 else if (pairs % 3 == 1) -1.0 else 0.0
            var px = f.x; var pz = f.z; val dt = 1.0 / 60; var i = 0
            while ((f.warp >= 0 || f.warpOut >= 0) && i < 60 * 20) {
                forest(); stepSimulation(f, steer, dt); i++
                val v = hypot(f.x - px, f.z - pz) / dt
                assertTrue("${h.id}: $v m/s (a jump?)", v <= runnerPace(f) * BOOST_FAST * 1.2 + 1e-6 || f.warpOut < 0)
                px = f.x; pz = f.z
            }
            assertEquals(1, f.universe)
            assertTrue("${h.id}: the exit flash never ended", f.warpOut < 0 && f.warp < 0)
            assertEquals("${h.id}: a trunk in the hole counted as a hit", 0, f.hits)
            assertFalse("${h.id}: out of the flash inside a trunk", inATrunk(f))
            pairs++
        }
        assertTrue("no black hole in the area: $pairs", pairs >= 5)
    }
}
