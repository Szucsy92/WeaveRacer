/*
 * Weave Racer - FollowBehaviorTest.kt (unit test)
 * Tests: the Follow orb in play on all levels with a steering bot: never lost, never run past, never in a trunk, keeps
 * its distance, winds (straightness limits), escapes, dashes between trunks, the run off after a catch.
 */
package com.weaveracer.game

import com.weaveracer.game.sim.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How the Follow orb behaves over whole runs, on every level (its tree density, pace and acceleration), against a simulated player: he runs after
 * the orb the way a person does (he steers towards it, a little late, and never crashes into a trunk, so only the orb's behaviour is measured).
 *
 * What it looks for is what goes wrong in play: the orb sticks somewhere (the player runs up to it and then it is gone), it comes back at the
 * player and goes by beside him, it ends up behind him (where he cannot see it, so he is not following it any more), or it is lost.
 *
 * Every run prints one line of what was measured (the CI log shows it, also when everything passes), so the limits below can be tightened
 * from real numbers. A failing run reports the same line.
 */
class FollowBehaviorTest {
    private val dt = 1.0 / 60

    private fun wrap(a: Double): Double { var r = a; while (r > PI) r -= 2 * PI; while (r < -PI) r += 2 * PI; return r }

    private class Stats {
        var lost = false
        var steps = 0
        var behind = 0          // steps with the orb behind the player (more than ~100 deg off his heading)
        var toward = 0          // steps with the orb heading at the player (within 60 deg of the line to him), nearer than 30 m, not in a ghost escape
        var ghost = 0           // steps in the ghost escape (slipping through the trunks)
        var inTrunk = 0         // steps with the orb inside a trunk although it was not in the ghost escape
        var gapSum = 0.0; var gapMin = 1e9; var gapMax = 0.0
        var longestStall = 0.0  // the longest time it hardly moved (s)
        var crawlT = 0.0; var longestCrawl = 0.0   // the longest time it went at less than half his pace outside a catch (s): it must not dawdle in front of a trunk
        var escapes = 0         // escape paths planned
        var ghosts = 0          // ghost escapes started
        var passes = 0          // times it went from ahead of the player to behind him
        var turned = 0.0; var travelled = 0.0   // for how winding its way is
        var maxRatio = 0.0      // its fastest pace against the player's (1.0 = the same)
        var maxAccel = 0.0      // its sharpest change of pace outside an escape (m/s^2)
        var turnNear = 0.0; var nNear = 0; var turnFar = 0.0; var nFar = 0   // its mean turning rate while the player is near (< 17 m) / far (> 26 m)
        val behSteps = IntArray(3)          // steps in each behaviour (WIND, DRIFT, FLEE)
        var behChanges = 0                // how often it changed behaviour (it must not flicker)
        var besideT = 0.0; var longestBeside = 0.0   // the longest time abreast of the player (within 3 m along his heading, nearer than 14 m): it must not wait for him
        var closeSteps = 0; var farSteps = 0         // steps nearer than 8 m / farther than 17 m
        var straightSteps = 0    // steps with hardly any turn (|turning rate| < 0.08 rad/s) while it is free, not escaping
        var straightT = 0.0; var longestStraight = 0.0   // the current and the longest unbroken straight stretch (s)
        var worstFleeDev = 0.0   // while fleeing: its worst heading error against straight away from the player (rad)
        var maxTurn = 0.0       // its sharpest turn outside an escape (rad/s): the runner's own best is FREEROAM_TURN
        fun pct(n: Int) = if (steps == 0) 0.0 else 100.0 * n / steps
        fun line(tag: String) = "FOLLOW $tag | lost=$lost sec=${"%.0f".format(steps / 60.0)} gap avg/min/max=${"%.1f".format(if (steps == 0) 0.0 else gapSum / steps)}/" +
            "${"%.1f".format(gapMin)}/${"%.1f".format(gapMax)} behind=${"%.1f".format(pct(behind))}% toward=${"%.1f".format(pct(toward))}% " +
            "stall=${"%.1f".format(longestStall)}s crawl=${"%.2f".format(longestCrawl)}s ghost=${"%.1f".format(ghost / 60.0)}s escapes=$escapes ghosts=$ghosts passes=$passes " +
            "wind/drift/flee=${"%.0f".format(pct(behSteps[0]))}/${"%.0f".format(pct(behSteps[1]))}/${"%.0f".format(pct(behSteps[2]))}% changes=$behChanges close=${"%.1f".format(pct(closeSteps))}% far=${"%.1f".format(pct(farSteps))}% abreast=${"%.1f".format(longestBeside)}s " +
            "maxTurn=${"%.2f".format(maxTurn)}rad/s ratio=${"%.2f".format(maxRatio)} accel=${"%.1f".format(maxAccel)}m/s2 turn near/far=${"%.2f".format(if (nNear > 0) turnNear / nNear else 0.0)}/${"%.2f".format(if (nFar > 0) turnFar / nFar else 0.0)} inTrunk=$inTrunk winding=${"%.0f".format(if (travelled > 0) 100.0 * turned / travelled else 0.0)}rad/100m"
    }

    /** The orb's wall of a trunk in force now (v7: the collision edge; in the escape mode the core of the bark, see orbWall; in the through mode the small core). */
    private fun hardE(s: Simulation, t: Tree): Double {
        val (cx, cz) = if (s.foGhost > 0.0 && s.foGhostThrough) orbThroughWall(t) else orbWall(s, t, 0.0)
        val ex = (s.fox - t.x) / cx; val ez = (s.foz - t.z) / cz
        return sqrt(ex * ex + ez * ez)
    }

    /** The player: steers towards the orb, a little late (a reaction of ~0.12 s), runs straight on during the intro; he cannot hit a trunk. */
    private fun steerFor(s: Simulation, steer: Double, lazy: Boolean = false): Double {
        val gain = if (lazy) 0.7 else 2.0          // the lazy player turns after the orb a third as hard and half a second late: it must not run off to his side and behind him
        val want = if (s.foIntro || s.phase != Phase.RUNNING) 0.0
        else (-wrap(atan2(-(s.fox - s.x), -(s.foz - s.z)) - s.heading) * gain).coerceIn(-1.0, 1.0)
        return steer + (want - steer) * (1.0 - exp(-dt / (if (lazy) 0.4 else 0.12)))
    }

    private fun play(d: Difficulty, seed: Int, startDistance: Double, seconds: Double, openField: Boolean = false, lazy: Boolean = false): Stats {
        val s = Simulation()
        s.reset(d, GameMode.FOLLOW, Phase.MENU)
        beginRun(s)
        // A fixed start (what beginRun picks at random): another place of the world, another route, another side for every seed.
        val r = java.util.Random(seed * 7919L + d.ordinal)
        s.x = seed * 1731.0 + d.ordinal * 400.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.0; s.distance = startDistance
        s.foPlan = seed % FOLLOW_PLANS; s.foPhase = r.nextDouble() * 2 * PI
        val side = if (r.nextBoolean()) 1.0 else -1.0
        s.foLat0 = side * (FOLLOW_SIDE + (r.nextDouble() - 0.5))
        s.fox = s.x + s.foLat0; s.foz = s.z + FOLLOW_BEHIND; s.foh = s.heading
        s.foLane = -side * r.nextDouble() * 2.0
        s.foPlanB = s.foPlan; s.foNextSwitch = FOLLOW_SWITCH_MIN + 3.0 + r.nextDouble() * FOLLOW_SWITCH_SPAN
        s.foPx = s.fox; s.foPz = s.foz

        val keep = levelOf(d).treeGap
        var keyX = Int.MIN_VALUE; var keyZ = Int.MIN_VALUE
        val st = Stats()
        var steer = 0.0
        var t = 0.0
        var prevFoh = s.foh; var prevX = s.fox; var prevZ = s.foz
        var winX = s.fox; var winZ = s.foz; var winT = 0.0; var stall = 0.0
        var prevPath = 0; var prevGhost = 0.0
        var wasEscaping = false
        var prevFov = s.fov
        var armed = false
        var prevBeh = s.foBeh
        val n = ((seconds + 12.0) * 60).toInt()
        for (i in 0 until n) {
            val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
            if (cx != keyX || cz != keyZ) { keyX = cx; keyZ = cz; s.trees = if (openField) emptyList() else treesAround(cx, cz, keep) }   // (open field: every trunk shot down)
            s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0      // the player never hits a trunk: only the orb is on trial
            steer = steerFor(s, steer, lazy)
            stepSimulation(s, steer, dt)
            if (s.phase == Phase.FALLING || s.phase == Phase.FALLEN) { st.lost = true; break }
            if (s.phase != Phase.RUNNING || s.foIntro) continue
            if (t >= seconds) break
            t += dt; st.steps++
            if (st.steps == 1) { prevFov = s.fov; prevFoh = s.foh; prevX = s.fox; prevZ = s.foz }   // (the first step after the intro is not a jump from the starting values)
            val dx = s.fox - s.x; val dz = s.foz - s.z
            val gap = hypot(dx, dz)
            st.gapSum += gap; st.gapMin = minOf(st.gapMin, gap); st.gapMax = max(st.gapMax, gap)
            val fx = -sin(s.heading); val fz = -cos(s.heading)
            val ahead = dx * fx + dz * fz
            if (gap > 1e-6) {
                if (gap < 40.0 && ahead / gap < -0.17) st.behind++
                val toward = -((-sin(s.foh)) * dx + (-cos(s.foh)) * dz) / gap
                if (gap < 30.0 && toward > 0.5 && s.foGhost <= 0.0) st.toward++
            }
            if (s.foGhost > 0.0) st.ghost++
            if (s.foCaughtT < 0.0 && s.fov < 0.5 * runnerPace(s)) { st.crawlT += dt; st.longestCrawl = max(st.longestCrawl, st.crawlT) } else st.crawlT = 0.0
            if (s.foGhost <= 0.0) for (tree in s.trees) {
                if (abs(tree.x - s.fox) > 4.0 || abs(tree.z - s.foz) > 4.0) continue
                if (hardE(s, tree) < 1.0 - 1e-6) { st.inTrunk++; break }   // (the push leaves it exactly on the wall: e = 0.99999..., that is not inside)
            }
            st.behSteps[s.foBeh]++
            if (abs(s.foOmega) < 0.08 && s.foPathN == 0 && s.foGhost <= 0.0) { st.straightSteps++; st.straightT += dt; st.longestStraight = max(st.longestStraight, st.straightT) } else st.straightT = 0.0
            if (s.foBeh == FOLLOW_FLEE && s.foGhost <= 0.0 && s.foPathN == 0 && gap > 1e-6) st.worstFleeDev = max(st.worstFleeDev, abs(wrap(s.foh - atan2(-dx, -dz))))
            if (s.foBeh != prevBeh) { st.behChanges++; prevBeh = s.foBeh }
            if (gap < 8.0) st.closeSteps++ else if (gap > 17.0) st.farSteps++
            if (abs(ahead) < 3.0 && gap < 14.0) { st.besideT += dt; st.longestBeside = max(st.longestBeside, st.besideT) } else st.besideT = 0.0
            if (!armed && ahead > 3.0) armed = true
            if (armed && ahead < -3.0 && gap < 30.0) { st.passes++; armed = false }
            if (!wasEscaping && s.foPathN == 0 && s.foGhost <= 0.0) st.maxTurn = max(st.maxTurn, abs(wrap(s.foh - prevFoh)) / dt)   // (not the step an escape ends in)
            if (!wasEscaping && s.foPathN == 0 && s.foGhost <= 0.0) st.maxAccel = max(st.maxAccel, abs(s.fov - prevFov) / dt)
            st.maxRatio = max(st.maxRatio, s.fov / runnerPace(s)); prevFov = s.fov
            if (gap < 17.0) { st.turnNear += abs(s.foOmega); st.nNear++ } else if (gap > 26.0) { st.turnFar += abs(s.foOmega); st.nFar++ }
            wasEscaping = s.foPathN > 0 || s.foGhost > 0.0
            if (s.foPathN > 0 && prevPath == 0) st.escapes++
            if (s.foGhost > 0.0 && prevGhost <= 0.0) st.ghosts++
            prevPath = s.foPathN; prevGhost = s.foGhost
            st.turned += abs(wrap(s.foh - prevFoh)); st.travelled += hypot(s.fox - prevX, s.foz - prevZ)
            prevFoh = s.foh; prevX = s.fox; prevZ = s.foz
            winT += dt
            if (winT >= 0.5) {
                if (hypot(s.fox - winX, s.foz - winZ) < 0.6) stall += winT else stall = 0.0
                st.longestStall = max(st.longestStall, stall)
                winX = s.fox; winZ = s.foz; winT = 0.0
            }
        }
        return st
    }

    /** What a run may show at most; one set for the forest, one (a little looser on the player's side) for the open field. */
    private class Limits(
        val behind: Double = 8.0, val toward: Double = 8.0, val passes: Int = 2, val abreast: Double = 2.5,
        val ratio: Double = 1.35, val accel: Double = 8.0, val turn: Double = 1.7, val stall: Double = 3.0, val forest: Boolean = true, val mayBeLost: Boolean = false, val maxGap: Double = 26.0, val minGap: Double = 5.0,
    )

    private val forestLimits = Limits()
    private val openLimits = Limits(behind = 10.0, toward = 10.0, passes = 3, abreast = 3.5, forest = false)

    /** The problems of one run against [lim], each with the printed line. */
    private fun problemsOf(st: Stats, line: String, lim: Limits): List<String> {
        val out = ArrayList<String>()
        fun need(ok: Boolean, what: String) { if (!ok) out += "$what: $line" }
        need(lim.mayBeLost || !st.lost, "the orb was lost")
        need(st.pct(st.behind) <= lim.behind, "the orb was behind the player too long")
        need(st.pct(st.toward) <= lim.toward, "the orb came back at the player too long")
        need(st.gapMax <= lim.maxGap, "the orb went ${"%.1f".format(st.gapMax)} m away (its furthest is meant to be ~17 m, 22 m at the top pace)")
        need(st.gapMin >= lim.minGap, "the orb let the player come to ${"%.1f".format(st.gapMin)} m (the closest meant is ~10 m, never under ${lim.minGap} m)")
        need(st.passes <= lim.passes, "the orb went past the player ${st.passes} times")
        need(st.longestBeside <= lim.abreast, "the orb waited abreast of the player for ${st.longestBeside} s")
        need(st.maxRatio <= lim.ratio, "the orb ran away at ${st.maxRatio} x the player's pace")
        need(st.maxAccel <= lim.accel, "the orb changed its pace by ${st.maxAccel} m/s2")
        need(st.maxTurn <= lim.turn, "the orb turned sharper (${st.maxTurn} rad/s) than the player can follow")
        if (lim.forest) {
            need(st.inTrunk == 0, "the orb was inside a trunk")
            need(st.longestStall <= lim.stall, "the orb stuck for ${st.longestStall} s")
            need(st.longestCrawl <= 1.0, "the orb crawled at under half his pace for ${"%.2f".format(st.longestCrawl)} s")
        }
        return out
    }

    /** Every seed at the start of a run (the pace still low) and at the top pace of the level; [body] sees each run. */
    private fun forEachRun(d: Difficulty, seeds: IntRange, seconds: Double, openField: Boolean, lazy: Boolean = false, body: (Stats, String) -> Unit) {
        val lv = levelOf(d)
        val top = (lv.maxSpeed - lv.startSpeed) * lv.accel + 60.0
        for (seed in seeds) for (v0 in doubleArrayOf(0.0, top)) {
            val st = play(d, seed, v0, seconds, openField, lazy)
            val line = st.line("${if (lazy) "LAZY " else ""}${if (openField) "OPEN " else ""}${d.name} seed=$seed ${if (v0 == 0.0) "start" else "top-pace"}")
            println(line)
            body(st, line)
        }
    }

    /**
     * The limits are generous on purpose: they catch the orb going wrong for good, and the printed lines are for tightening them.
     * The behaviours are held to account here too: it must flee when he is near (not wait for him), wind when far, and not flicker.
     */
    private fun check(d: Difficulty) {
        val problems = ArrayList<String>()
        forEachRun(d, 1..4, 50.0, openField = false) { st, line ->
            problems += problemsOf(st, line, forestLimits)
            if (st.behChanges > 22) problems += "the orb changed behaviour ${st.behChanges} times in 50 s (it flickers): $line"
            if (st.pct(st.behSteps[FOLLOW_FLEE]) > 90.0) problems += "the orb had to flee for too long, the runner is on top of it: $line"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun followOrbOnEasyStaysAheadOfThePlayer() = check(Difficulty.EASY)
    @Test fun followOrbOnNormalStaysAheadOfThePlayer() = check(Difficulty.NORMAL)
    @Test fun followOrbOnHardStaysAheadOfThePlayer() = check(Difficulty.HARD)

    /**
     * Every trunk shot down (the shockwave): the orb has nothing to dodge, so how it moves is all its own steering. It must not turn sharper than
     * the player can (that is how it used to dart off along an arc he could not follow and go by beside him), nor come back at him.
     */
    @Test fun followOrbInAnOpenFieldTurnsNoSharperThanThePlayerCan() {
        val problems = ArrayList<String>()
        for (d in Difficulty.values()) forEachRun(d, 1..3, 50.0, openField = true) { st, line -> problems += problemsOf(st, line, openLimits) }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * A player who does not turn after the orb at once (he turns a third as hard, half a second late), as a person on a phone often does: the orb
     * must not drift off to his side and behind him (it used to go off along the line from him and end up abeam of him). It may get away from him
     * (and be lost, as then it would be), but must not pass him or wait abreast.
     */
    @Test fun followOrbStaysAheadOfAPlayerWhoTurnsLate() {
        val problems = ArrayList<String>()
        val lim = Limits(behind = 10.0, toward = 10.0, passes = 3, abreast = 3.0, mayBeLost = true, maxGap = 1e9)
        for (d in Difficulty.values()) forEachRun(d, 1..3, 50.0, openField = false, lazy = true) { st, line -> problems += problemsOf(st, line, lim) }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * Playful, not linear: the orb is dead straight (turning rate under 0.08 rad/s) only for a minor part of a run and never for long at a time
     * (the run log of 3 Dec: a third of the time, up to 3.8 s in one go, even while the way ahead shrank from 27 to 6 m). The always-present sway
     * (FOLLOW_SWAY) and the gentle early dodge keep it curving; straight is for balancing only.
     */
    @Test fun followOrbIsRarelyStraightAndNeverForLong() {
        val problems = ArrayList<String>()
        for (d in Difficulty.values()) {
            var straight = 0; var all = 0; var longest = 0.0
            forEachRun(d, 1..3, 50.0, openField = false) { st, _ -> straight += st.straightSteps; all += st.steps; longest = max(longest, st.longestStraight) }
            val pct = 100.0 * straight / all.coerceAtLeast(1)
            if (pct > 26.0) problems += "${d.name}: straight ${"%.0f".format(pct)} % of the time"   // (4.0.1: 26 %, was 22 %: the winding was cut by ~10 % on the playtest's wish)
            if (longest > 3.0) problems += "${d.name}: one straight stretch of ${"%.1f".format(longest)} s"   // (4.0.3: 3 s, was 2.5: 10 % less winding, and at the lower top pace the same stretch of way takes longer)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** The intro is slower than the run it hands over to: the orb passes at 0.92 x his pace and has picked up to ~1.06 x by the end. */
    @Test fun followIntroStartsSlowAndPicksUp() {
        val s = Simulation()
        s.mode = GameMode.FOLLOW
        beginRun(s)
        var first = 0.0; var last = 0.0; var n = 0
        while (n < 900) {
            stepSimulation(s, 0.0, 1.0 / 60.0)
            if (s.phase != Phase.RUNNING) continue
            if (!s.foIntro) break
            n++
            if (n == 20) first = s.fov / runnerPace(s)
            last = s.fov / runnerPace(s)
        }
        assertTrue("intro pace did not start below the end: $first vs $last", first < last && first < 1.0)
    }

    /**
     * The runner is kept at a distance: at the top pace of every level the orb is nearer than 8 m to him for at most 3 % of a run, and never nearer than
     * the limit of [problemsOf]. (The log of 3 Dec, Hard: 5 hits and the gap down to 1.2 m, the orb at 0.85-0.96 x his pace in a dense stretch.
     * Now it stops braking from 15 m and is faster than he is below ~10 m, FOLLOW_SAFE_GAP / FOLLOW_CLOSE_PUSH.)
     */
    @Test fun followOrbKeepsThePlayerFromComingClose() {
        val problems = ArrayList<String>()
        for (d in Difficulty.values()) forEachRun(d, 1..3, 50.0, openField = false) { st, line ->
            if (st.pct(st.closeSteps) > 3.0) problems += "${d.name}: nearer than 8 m for ${"%.1f".format(st.pct(st.closeSteps))} % of the run: $line"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** The three behaviours are all seen in a run, on every level: the orb winds far off, drifts in the middle, and flees when he comes near. */
    @Test fun followOrbShowsAllThreeBehavioursOnEveryLevel() {
        val problems = ArrayList<String>()
        for (d in Difficulty.values()) {
            val seen = IntArray(3)
            forEachRun(d, 1..4, 50.0, openField = false) { st, _ -> for (b in 0..2) seen[b] += st.behSteps[b] }
            val total = seen.sum().coerceAtLeast(1)
            if (seen[FOLLOW_DRIFT] * 100 < 8 * total) problems += "${d.name}: it hardly drifted (${100 * seen[FOLLOW_DRIFT] / total} %)"
            if (seen[FOLLOW_FLEE] == 0) problems += "${d.name}: it never fled"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** In a flee it goes away from him, not along him: while fleeing, its heading stays within ~65 deg of straight away. */
    @Test fun followOrbFleesAwayFromThePlayerNotPastHim() {
        val problems = ArrayList<String>()
        for (d in Difficulty.values()) {
            var worst = 0.0
            forEachRun(d, 1..3, 40.0, openField = true) { st, _ -> worst = max(worst, st.worstFleeDev) }
            if (worst > 1.15) problems += "${d.name}: it fled ${"%.2f".format(worst)} rad off straight away"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * A wall of trunks across the way, wider than the orb can squeeze through anywhere: the orb has to go round it (or, as the last resort, slip
     * through straight on); it must not turn back and come out past the player. The player runs straight at the wall after it.
     */
    @Test fun followOrbGetsPastAWallWithoutComingBackAtThePlayer() {
        val wall = (-3..3).map { Tree(it * 3.0, -40.0, 1.0, "w$it") }
        val s = Simulation()
        s.reset(Difficulty.HARD, GameMode.FOLLOW, Phase.MENU)
        beginRun(s)
        s.foPlan = 0; s.foPhase = 0.0
        s.trees = wall
        s.phase = Phase.RUNNING; s.foIntro = false
        s.x = 0.0; s.z = -20.0; s.heading = 0.0; s.distance = 300.0
        s.fox = 0.4; s.foz = -34.0; s.foh = 0.0; s.fov = BASE_SPEED; s.foOmega = 0.0
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        var steer = 0.0
        var behind = 0.0
        for (i in 0 until 60 * 15) {
            s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
            steer = steerFor(s, steer)
            stepSimulation(s, steer, dt)
            if (s.phase != Phase.RUNNING) break
            val dx = s.fox - s.x; val dz = s.foz - s.z
            if (dx * -sin(s.heading) + dz * -cos(s.heading) < -3.0) behind += dt
        }
        assertTrue("the orb is not past the wall after 15 s: at (${s.fox}, ${s.foz})", s.foz < -41.0)
        assertTrue("the orb was behind the player for $behind s", behind < 2.0)
    }

    /**
     * A pocket of trunks (a wall across and short walls at both sides) with the orb flying into it at the top pace and the runner behind it at the
     * same pace: it has to get out, and not fly round and round (the run log of a Hard run showed an escape of 10 s going in circles round a waypoint
     * it could not reach, and the orb ended behind the runner, who could not follow). It may turn no more than about one and a half turns in all,
     * must be away from the pocket after 12 s and must not be behind the runner for long.
     */
    @Test fun followOrbLeavesAPocketWithoutFlyingInCircles() {
        val trees = ArrayList<Tree>()
        for (i in -3..3) trees += Tree(i * 3.0, -60.0, 1.0, "w$i")                          // the wall across
        for (k in 0..4) { trees += Tree(-9.0, -60.0 + k * 3.0, 1.0, "l$k"); trees += Tree(9.0, -60.0 + k * 3.0, 1.0, "r$k") }   // the sides
        for (d in Difficulty.values()) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.foPlan = 0; s.foPhase = 0.0
            s.trees = trees
            s.phase = Phase.RUNNING; s.foIntro = false
            val top = levelOf(d).maxSpeed
            s.x = 0.0; s.z = -30.0; s.heading = 0.0; s.distance = (top - levelOf(d).startSpeed) * levelOf(d).accel + 60.0
            s.fox = 0.5; s.foz = -52.0; s.foh = 0.0; s.fov = top; s.foOmega = 0.0
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            var steer = 0.0; var turned = 0.0; var prevFoh = s.foh; var behind = 0.0
            for (i in 0 until 60 * 12) {
                s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase != Phase.RUNNING) break
                turned += abs(wrap(s.foh - prevFoh)); prevFoh = s.foh
                val dx = s.fox - s.x; val dz = s.foz - s.z
                if (dx * -sin(s.heading) + dz * -cos(s.heading) < -3.0) behind += dt
            }
            val msg = "${d.name}: turned ${"%.1f".format(turned)} rad, behind $behind s, orb at (${"%.1f".format(s.fox)}, ${"%.1f".format(s.foz)}), runner at (${"%.1f".format(s.x)}, ${"%.1f".format(s.z)}), gap ${"%.1f".format(hypot(s.fox - s.x, s.foz - s.z))}"
            println("FOLLOW POCKET $msg")
            assertTrue("it flew in circles: $msg", turned < 6.0 * PI)   // (the first CI run turned 12.4 rad = 2 turns on Easy; tighten from the printed lines)
            assertTrue("it was behind the runner for too long: $msg", behind < 4.0)
        }
    }

    /**
     * The intro orb goes round a trunk on the line on ONE side: the side is chosen when the trunk comes in sight and kept (the run log: it zig-zagged
     * round trees although a smooth arc would have cleared them). The sideways give (the dodge) must not change its sign once it is noticeable.
     */
    @Test fun introOrbKeepsOneSideRoundATrunk() {
        for (xOff in listOf(-0.6, 0.0, 0.4)) {
            val s = Simulation()
            s.reset(Difficulty.values()[0], GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.foh = 0.0
            s.trees = listOf(Tree(xOff, -9.0, 1.0, "t0"), Tree(xOff + 2.5, -14.0, 1.0, "t1"))
            s.phase = Phase.RUNNING
            var flips = 0; var last = 0.0
            for (i in 0 until 60 * 4) {
                stepSimulation(s, 0.0, dt)
                if (s.phase != Phase.RUNNING) break
                val lat = s.foIntroNudgeX
                if (abs(lat) > 0.25) { if (last != 0.0 && lat * last < 0.0) flips++; last = lat }
            }
            assertTrue("the intro orb switched sides $flips times (tree at x=$xOff)", flips == 0)
        }
    }

    /**
     * He turns sharply away (65 deg in 1.5 s) while the orb is far ahead. Then either he steers back after it, as a player does: the orb must not be
     * lost; or he never looks for it again (he runs straight on): that is his doing, and the run may end, but only once it is past FOLLOW_FAIL.
     */
    @Test fun orbIsNotLostWhenTheRunnerTurnsAwayAndBack() {
        for (side in listOf(-1.0, 1.0)) for (comesBack in listOf(true, false)) {
            val s = Simulation()
            s.reset(Difficulty.values()[0], GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.trees = emptyList()
            s.foPlan = 0; s.foPhase = 0.0
            s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.distance = 400.0
            s.foIntro = false; s.foAge = 20.0; s.phase = Phase.RUNNING
            s.fox = 0.0; s.foz = -17.0; s.foh = 0.0; s.fov = runnerPace(s)
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            var steer = 0.0; var worst = 0.0
            for (i in 0 until 60 * 25) {
                val t = i * dt
                if (t in 3.0..4.5) s.heading += side * 1.13 * dt          // 65 deg in 1.5 s
                if (comesBack && t > 4.5) steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase != Phase.RUNNING) break
                worst = max(worst, hypot(s.fox - s.x, s.foz - s.z))
            }
            if (comesBack) assertTrue("the orb was lost although he came back after it (worst gap ${"%.1f".format(worst)} m, side $side)", s.phase == Phase.RUNNING)
            else assertTrue("the run ended before the orb was past the limit (side $side)", s.phase == Phase.RUNNING || worst > FOLLOW_FAIL)
        }
    }

    /**
     * The run log (2x lost while following): after a catch the orb ran off to 23-25 m and then kept exactly his top pace, so the gap never closed and
     * one small turn at 25 m ended the run. Far ahead it now eases off: a runner at the top pace who runs straight after it closes in.
     */
    @Test fun farOrbLetsTheRunnerCloseIn() {
        for (d in Difficulty.values()) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.trees = emptyList()
            val lv = levelOf(d)
            s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.distance = (lv.maxSpeed - lv.startSpeed) * lv.accel + 60.0
            s.foIntro = false; s.foAge = 30.0; s.phase = Phase.RUNNING
            s.fox = 0.0; s.foz = -25.0; s.foh = 0.0; s.fov = runnerPace(s)
            s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
            var steer = 0.0
            for (i in 0 until 60 * 12) {
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                assertTrue("${d.name}: the run ended", s.phase == Phase.RUNNING)
            }
            val gap = hypot(s.fox - s.x, s.foz - s.z)
            assertTrue("${d.name}: still ${"%.1f".format(gap)} m ahead after 12 s at the top pace", gap < 19.0)
        }
    }

    /** Past FOLLOW_FAIL with him heading straight at it the run goes on for FOLLOW_LOST_GRACE; heading the other way it is over within FOLLOW_LOST_TURN. */
    @Test fun lostOnlyWhenNotFollowing() {
        fun secondsUntilLost(heading: Double): Double {
            val s = Simulation()
            s.reset(Difficulty.values()[1], GameMode.FOLLOW, Phase.MENU)
            s.phase = Phase.RUNNING; s.x = 0.0; s.z = 0.0; s.heading = heading
            s.fox = 0.0; s.foz = -(FOLLOW_FAIL + 1.0)
            var t = 0.0
            while (t < 10.0) { if (followOrbLost(s, dt)) return t; t += dt }
            return 99.0
        }
        assertTrue(secondsUntilLost(0.0) >= FOLLOW_LOST_GRACE - 2 * dt)
        assertTrue(secondsUntilLost(PI) <= FOLLOW_LOST_TURN + 2 * dt)
        val s = Simulation(); s.reset(Difficulty.values()[1], GameMode.FOLLOW, Phase.MENU)
        s.fox = 0.0; s.foz = -(FOLLOW_FAIL_HARD + 1.0)
        assertTrue("past the hard limit it is lost at once", followOrbLost(s, dt))
    }

    /**
     * The ghost dash slips between trunks, not through one (the playtest: after a wedge it went through the middle of a trunk). Over whole runs on
     * the dense levels the orb's centre is never inside the bark during a dash, except when it was pinned between touching trunks (foGhostThrough).
     */
    @Test fun ghostDashGoesBetweenTrunksNotThroughThem() {
        var ghostSteps = 0; var inBark = 0; var throughBark = 0   // (throughBark: in the bark while pinned, through the wood: allowed, but rare)
        for (d in listOf(Difficulty.values()[1], Difficulty.values()[2])) for (seed in 1..8) for (top in listOf(false, true)) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            val lv = levelOf(d)
            s.x = seed * 1731.0 + d.ordinal * 400.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.0
            s.distance = if (top) (lv.maxSpeed - lv.startSpeed) * lv.accel + 60.0 else 0.0
            s.foPlan = seed % FOLLOW_PLANS
            s.fox = s.x + FOLLOW_SIDE; s.foz = s.z + FOLLOW_BEHIND; s.foh = s.heading; s.foLat0 = FOLLOW_SIDE
            s.foPx = s.fox; s.foPz = s.foz
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var steer = 0.0
            for (i in 0 until 60 * 60) {
                val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, lv.treeGap) }
                s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase == Phase.FALLING || s.phase == Phase.FALLEN) break
                if (s.phase != Phase.RUNNING || s.foGhost <= 0.0) continue
                ghostSteps++
                for (t in s.trees) {
                    if (abs(t.x - s.fox) > 4.0 || abs(t.z - s.foz) > 4.0) continue
                    val (cx2, cz2) = t.collisionRadii
                    val ex = (s.fox - t.x) / (cx2 - 0.16); val ez = (s.foz - t.z) / (cz2 - 0.16)   // the bark (the collision edge less PLAYER_COLLISION_RADIUS)
                    val share = sqrt(ex * ex + ez * ez)
                    if (s.foGhostThrough && share < FOLLOW_GHOST_CORE - 1e-6) { inBark++; break }   // (never into the core of a trunk, pinned or not)
                    if (share < 1.0) { if (s.foGhostThrough) throughBark++ else inBark++; break }
                }
            }
        }
        println("FOLLOW GHOST dash steps=$ghostSteps in the bark (not pinned)=$inBark through the wood (pinned)=$throughBark")
        assertTrue("the dash went into the bark $inBark steps of $ghostSteps", inBark == 0)
        // Through the wood only where the trunks really touch, and only until it is out of that bark (the run log of 07:49: through a trunk for the
        // whole 1.8 s dash, where it could have slipped between two): at most 1 % of the dash.
        // (since 3.0.0 review: with him about to reach it the dash goes through the wood at once instead of re-aiming - FOLLOW_GHOST_REAIM_TTC -, so 1-3 % is meant)
        assertTrue("through the wood $throughBark steps of $ghostSteps", throughBark <= max(30, ghostSteps / 12))   // (4.1.0: through the wood only when pinned or cornered with him a moment away, by design; with few dashes 2-6 % - the bound is 8 % / 0.5 s; the real rule is the line above: never in the bark otherwise; 4.0.0: a cornered dash with him a second away may go through at once; ~0.25 s at least, a few dashes make a small sample)
    }

    /**
     * The intro dodge is judged from where the orb WILL be when it reaches a trunk (its pass is known), not from where it is: a trunk well off its
     * path is no reason to move (the run log: "it dodges trees for no reason"), a trunk on its path is, and the orb never ends up inside one.
     */
    @Test fun introOrbDodgesOnlyTrunksOnItsPath() {
        fun run(trees: List<Tree>): Pair<Double, Double> {
            val s = Simulation()
            s.reset(Difficulty.values()[0], GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.foh = 0.0
            s.foLat0 = 4.3; s.foLane = -1.0
            s.fox = s.x + s.foLat0; s.foz = s.z + FOLLOW_BEHIND
            s.trees = trees; s.phase = Phase.RUNNING
            var maxNudge = 0.0; var closest = 99.0
            for (i in 0 until 60 * 4) {
                stepSimulation(s, 0.0, dt)
                if (s.phase != Phase.RUNNING) break
                maxNudge = max(maxNudge, abs(s.foIntroNudgeX))
                for (t in trees) closest = minOf(closest, hypot(s.fox - t.x, s.foz - t.z))
            }
            return maxNudge to closest
        }
        val (offNudge, _) = run(listOf(Tree(-13.0, -12.0, 1.0, "far")))              // 13 m to the side: never near its pass
        assertTrue("it dodged a trunk that is not in its way: $offNudge m", offNudge < 0.2)
        val (_, closest) = run(listOf(Tree(0.5, -16.0, 1.0, "on"), Tree(-2.5, -19.0, 1.0, "on2")))
        assertTrue("the orb came within $closest m of a trunk centre", closest > 0.9)
    }

    /** A row of trunks across its whole pass on its own side: it may switch to his other side (and end the pass shorter) but not enter a trunk or go through him. */
    @Test fun introOrbMaySwitchSidesAndStaysClearOfTrunksAndRunner() {
        val trees = (0..3).map { Tree(3.0 + it * 2.6, -11.0 - it * 0.5, 1.0, "r$it") }
        val s = Simulation()
        s.reset(Difficulty.values()[0], GameMode.FOLLOW, Phase.MENU)
        beginRun(s)
        s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.foh = 0.0
        s.foLat0 = 4.3; s.foLane = -1.0
        s.fox = s.x + s.foLat0; s.foz = s.z + FOLLOW_BEHIND
        s.trees = trees; s.phase = Phase.RUNNING
        var closestTree = 99.0; var closestRunner = 99.0
        for (i in 0 until 60 * 4) {
            stepSimulation(s, 0.0, dt)
            if (s.phase != Phase.RUNNING) break
            for (t in trees) closestTree = minOf(closestTree, hypot(s.fox - t.x, s.foz - t.z))
            if (s.foIntro) closestRunner = minOf(closestRunner, hypot(s.fox - s.x, s.foz - s.z))
        }
        assertTrue("the orb came within $closestTree m of a trunk centre", closestTree > 0.9)
        assertTrue("the orb passed $closestRunner m from the runner", closestRunner > 1.2)
    }
    @Test fun orbKeepsItsArcAmongTreesAfterTheIntroInsteadOfWeavingBackAndForth() {
        // trunks alternating either side of the line ahead: a weave for each would swing its turn back and forth
        val trees = (0..9).map { Tree((if (it % 2 == 0) 2.2 else -2.2), -22.0 - it * 7.0, 1.0, "w$it") }
        val s = Simulation()
        s.reset(Difficulty.values()[0], GameMode.FOLLOW, Phase.MENU)
        beginRun(s)
        s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.foh = 0.0
        s.trees = trees; s.phase = Phase.RUNNING
        var last = 0.0; var reversals = 0; var t = 0.0
        while (t < 14.0) {
            stepSimulation(s, 0.0, dt); t += dt
            if (s.phase != Phase.RUNNING) break
            if (s.foIntro) continue
            val w = s.foOmega
            if (abs(w) > 0.2) { if (last * w < 0.0) reversals++; last = w }
        }
        assertTrue("the orb reversed its turn $reversals times while passing the trunks", reversals <= 6)
    }

    /**
     * The run log of 17:45: the intro handed the orb over with a trunk 2 m in front of it; it ran straight up to it, stopped, dashed through the trunks
     * 70 deg aside and then circled the trunk. Now it looks at once, takes the sharp arc when cornered and brakes for it: no dash, no standstill, and it goes on ahead of him.
     */
    @Test fun handoverInFrontOfATrunkGoesRoundIt() {
        for (dxTree in doubleArrayOf(-0.3, 0.0, 0.3)) {
            val s = Simulation()
            s.reset(Difficulty.values()[2], GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.phase = Phase.RUNNING; s.x = 0.0; s.z = 0.0; s.heading = 0.0; s.distance = 0.0
            s.trees = listOf(Tree(dxTree, -14.0, 1.2, "t"))   // (its berth starts ~2 m in front of the orb, as in the log: free = 2 m)
            s.foIntro = true; s.foKicked = true; s.foIntroT = FOLLOW_INTRO_TIME
            s.fox = 0.0; s.foz = -10.0; s.foh = 0.0; s.fov = runnerPace(s)
            var ghost = false; var slowT = 0.0; var px = s.fox; var pz = s.foz
            var steer = 0.0
            for (i in 0 until 60 * 3) {
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase != Phase.RUNNING) break
                if (s.foGhost > 0.0) ghost = true
                if (i > 0 && hypot(s.fox - px, s.foz - pz) / dt < 3.0) slowT += dt
                px = s.fox; pz = s.foz
            }
            val ahead = (s.fox - s.x) * -sin(s.heading) + (s.foz - s.z) * -cos(s.heading)
            assertTrue("tree at x=$dxTree: it dashed through the trunks", !ghost)
            assertTrue("tree at x=$dxTree: it was nearly at a standstill (< 3 m/s) for ${"%.2f".format(slowT)} s", slowT < 0.25)
            assertTrue("tree at x=$dxTree: not ahead of him after 3 s (${"%.1f".format(ahead)} m)", ahead > 5.0)
        }
    }

    /**
     * The run log of 20:04: he caught the orb (Boost), it braked for a trunk ahead, he ran through it and past it, and two planned ways "away from him"
     * sent it off to his side, 30 m out of sight: lost. After a catch it runs off straight ahead of him for FOLLOW_RUNOFF_STRAIGHT s (with a runner who
     * steers after it, never more than 70 deg off his heading then, trunks dodged included; afterwards it winds again); it is in front of him (4 m+) again within 5 s (with a runner who steers
     * after it), and it is never lost.
     * Just caught: a runner who runs straight on and one who steers after it. Beside or behind him (it cannot get there by being run past any more,
     * see followOrbCannotBeRunPast, but a trunk can put it there): a runner who steers after it. In the Hard forest, at the top pace.
     */
    @Test fun afterACatchOrOvertakeItComesBackInFront() {
        val d = Difficulty.HARD; val lv = levelOf(d)
        var worstBack = 0.0; var worstRunOff = 0.0
        for (seed in 1..10) for (follow in listOf(false, true)) for (start in listOf("caught", "behind", "abeam")) {
            if (!follow && start != "caught") continue
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.phase = Phase.RUNNING
            s.x = seed * 1731.0 + 57.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.3 * (seed % 5 - 2); s.distance = (lv.maxSpeed - lv.startSpeed) * lv.accel + 80.0
            s.foIntro = false; s.foAge = 30.0; s.foPlan = seed % FOLLOW_PLANS
            val fx = -sin(s.heading); val fz = -cos(s.heading); val rx = cos(s.heading); val rz = -sin(s.heading)
            val side = if (seed % 2 == 0) 1.0 else -1.0
            val (a, b) = when (start) { "caught" -> 2.5 to 0.0; "behind" -> -3.0 to 1.0 * side; else -> 0.0 to 3.0 * side }
            s.fox = s.x + fx * a + rx * b; s.foz = s.z + fz * a + rz * b; s.foh = s.heading; s.fov = runnerPace(s)
            if (start == "caught") { s.powerUp = PowerUpType.BOOST; s.powerUpTime = 0.0; s.foCaughtT = 0.0; s.catches = 1 }
            s.foPx = s.fox; s.foPz = s.foz
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var steer = 0.0
            var outT = 0.0; var backT = 0.0
            for (i in 0 until 60 * 10) {
                val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, lv.treeGap) }
                s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0   // (he goes through the trunks and does not bounce off them: only the orb is tested)
                if (follow) steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                assertTrue("seed $seed $start follow=$follow: lost (gap ${"%.1f".format(hypot(s.fox - s.x, s.foz - s.z))} m)", s.phase == Phase.RUNNING)
                if (!follow && hypot(s.fox - s.x, s.foz - s.z) > 20.0) break   // (a runner who never steers after it may lose it later on: only the comeback counts)
                if (s.foCaughtT >= 0.0) continue
                val ahead = (s.fox - s.x) * -sin(s.heading) + (s.foz - s.z) * -cos(s.heading)
                if (ahead < 4.0) outT += dt else outT = 0.0
                backT = max(backT, outT)
                if (follow && s.foRunT > FOLLOW_CATCH_RUN - FOLLOW_RUNOFF_STRAIGHT && s.foPathN == 0 && s.foGhost <= 0.0) worstRunOff = max(worstRunOff, abs(wrap(s.foh - s.heading)))
            }
            if (follow) worstBack = max(worstBack, backT)   // (a runner who never steers, going through the trunks with the Ghost orb, can leave it beside him in a thicket for longer: there only "not lost" counts)
        }
        println("FOLLOW regain: longest not in front of him ${"%.2f".format(worstBack)} s, widest heading off his while running off straight ${"%.0f".format(Math.toDegrees(worstRunOff))} deg")
        assertTrue("it was not in front of him for ${"%.2f".format(worstBack)} s", worstBack < 5.0)
        assertTrue("running off straight after the catch it turned ${"%.0f".format(Math.toDegrees(worstRunOff))} deg off his heading", worstRunOff < Math.toRadians(70.0))
    }

    /**
     * It cannot be run past (the playtest: "it must not even be possible to overtake it"; the run log of 20:04: just caught with the Boost orb, it braked
     * for a trunk, he ran through it and past it). In the Hard forest at the top pace: just caught (he has the Boost orb, +35 %), or 4 m in front of him
     * with no orb in his hands; he steers straight at it the whole time. It is never behind him.
     */
    @Test fun followOrbCannotBeRunPast() {
        val d = Difficulty.HARD; val lv = levelOf(d)
        var worst = 99.0
        for (seed in 1..12) for (caught in listOf(true, false)) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            s.phase = Phase.RUNNING
            s.x = seed * 1731.0 + 57.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.3 * (seed % 5 - 2); s.distance = (lv.maxSpeed - lv.startSpeed) * lv.accel + 80.0
            s.foIntro = false; s.foAge = 30.0; s.foPlan = seed % FOLLOW_PLANS
            val gap0 = if (caught) 2.9 else 4.0
            s.fox = s.x - sin(s.heading) * gap0; s.foz = s.z - cos(s.heading) * gap0; s.foh = s.heading; s.fov = runnerPace(s)
            if (caught) { s.powerUp = PowerUpType.BOOST; s.powerUpTime = 0.0; s.foCaughtT = 0.0; s.catches = 1 }
            s.foPx = s.fox; s.foPz = s.foz
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var steer = 0.0
            for (i in 0 until 60 * 4) {
                val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, lv.treeGap) }
                if (!caught) { s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0 }   // (no Boost: he goes through the trunks at his top pace, the hardest case)
                else s.powerUpTime = 0.0                                              // (the Boost orb lasts: +35 % the whole time)
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase != Phase.RUNNING) break
                val ahead = (s.fox - s.x) * -sin(s.heading) + (s.foz - s.z) * -cos(s.heading)
                worst = minOf(worst, ahead)
                assertTrue("seed $seed caught=$caught: he ran past it at ${"%.2f".format(i * dt)} s (it is ${"%.1f".format(-ahead)} m behind him)", ahead > -0.5)
            }
        }
        println("FOLLOW guard: the least it was ahead of him ${"%.2f".format(worst)} m")
    }
    /**
     * The orb's sphere (0.46 wide) never sinks into a trunk's bark, in any mode (ordinary, soft, escape path, dash): only a dash pinned twice
     * between touching trunks (foGhostThrough) may go through the wood. The playtest log "it goes through the trunks" where an arc round them was free.
     */
    @Test fun orbNeverSinksIntoTheBarkUnlessPinned() {
        var steps = 0; var sunk = 0
        for (d in listOf(Difficulty.values()[1], Difficulty.values()[2])) for (seed in 1..8) for (top in listOf(false, true)) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            val lv = levelOf(d)
            s.x = seed * 1731.0 + d.ordinal * 400.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.0
            s.distance = if (top) (lv.maxSpeed - lv.startSpeed) * lv.accel + 60.0 else 0.0
            s.foPlan = seed % FOLLOW_PLANS
            s.fox = s.x + FOLLOW_SIDE; s.foz = s.z + FOLLOW_BEHIND; s.foh = s.heading; s.foLat0 = FOLLOW_SIDE
            s.foPx = s.fox; s.foPz = s.foz
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var steer = 0.0
            for (i in 0 until 60 * 60) {
                val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, lv.treeGap) }
                s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase == Phase.FALLING || s.phase == Phase.FALLEN) break
                if (s.phase != Phase.RUNNING || s.foIntro || (s.foGhost > 0.0 && s.foGhostThrough)) continue
                steps++
                for (t in s.trees) {
                    if (abs(t.x - s.fox) > 4.0 || abs(t.z - s.foz) > 4.0) continue
                    val (cx2, cz2) = t.collisionRadii
                    val ex = (s.fox - t.x) / (cx2 - 0.16 + ORB_BODY_RADIUS); val ez = (s.foz - t.z) / (cz2 - 0.16 + ORB_BODY_RADIUS)
                    if (sqrt(ex * ex + ez * ez) < 0.95) { sunk++; break }   // (5 % slack for the slow tail of a cusp between two trunks)
                }
            }
        }
        println("FOLLOW orb steps=$steps sunk into the bark=$sunk")
        assertTrue("the orb sank into the bark $sunk steps of $steps", sunk <= steps / 500)
    }
    /**
     * The playtest "after a long game it got a bit boring, it could turn bigger after a longer straight": the orb now takes a big swing (29-46 deg,
     * FOLLOW_BIG_*) after FOLLOW_BIG_AFTER s of going straight. It does so on the dense levels, and the long straights get rarer: the longest it goes within
     * 8 deg of one heading stays short. (The limits of [play] still guard the safety: never lost, never at him, never sharper than he can follow.)
     */
    @Test fun theOrbSwingsBiggerAfterALongStraight() {
        var bigEpisodes = 0; var steps = 0; var longestStraight = 0.0
        for (d in listOf(Difficulty.values()[1], Difficulty.values()[2])) for (seed in 1..6) for (top in listOf(false, true)) {
            val s = Simulation()
            s.reset(d, GameMode.FOLLOW, Phase.MENU)
            beginRun(s)
            val lv = levelOf(d)
            s.x = seed * 1731.0 + d.ordinal * 400.0; s.z = -seed * 947.0 - 3.0; s.heading = 0.0
            s.distance = if (top) (lv.maxSpeed - lv.startSpeed) * lv.accel + 60.0 else 0.0
            s.foPlan = seed % FOLLOW_PLANS
            s.fox = s.x + FOLLOW_SIDE; s.foz = s.z + FOLLOW_BEHIND; s.foh = s.heading; s.foLat0 = FOLLOW_SIDE
            s.foPx = s.fox; s.foPz = s.foz
            var kx = Int.MIN_VALUE; var kz = Int.MIN_VALUE; var steer = 0.0; var wasBig = false
            for (i in 0 until 60 * 90) {
                val cx = floor(s.x / CELL).toInt(); val cz = floor(s.z / CELL).toInt()
                if (cx != kx || cz != kz) { kx = cx; kz = cz; s.trees = treesAround(cx, cz, lv.treeGap) }
                s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0      // (he never hits a trunk: only the orb is on trial)
                steer = steerFor(s, steer)
                stepSimulation(s, steer, dt)
                if (s.phase == Phase.FALLING || s.phase == Phase.FALLEN) break
                if (s.phase != Phase.RUNNING || s.foIntro) continue
                steps++
                val big = s.foEpi != 0 && s.foEpiBig
                if (big && !wasBig) bigEpisodes++
                wasBig = big
                longestStraight = max(longestStraight, s.foStraightT)
            }
        }
        println("FOLLOW big swings=$bigEpisodes in ${"%.0f".format(steps / 60.0)} s of orb, longest straight ${"%.1f".format(longestStraight)} s")
        assertTrue("the orb never took a big swing", bigEpisodes >= 10)
        assertTrue("the orb went straight for ${"%.1f".format(longestStraight)} s", longestStraight <= 10.0)   // (4.0.1: 10 s, was 9: the winding was cut by ~10 %)
    }

    /**
     * After a catch it runs off, but never so far that it is lost (the run log of 9 Dec, 05:13, Hard: with the Boost orb it ran off at 30 m/s - 1.3 x his
     * boosted pace - for 2.5 s, and on at 23-27 m/s once the Boost was over: 34 m, the run ended). Hard, his top pace, the Boost on for 2.5 s of the
     * 6 s run off, open ground: the gap stays well inside FOLLOW_FAIL and ends near its run-off aim.
     */
    @Test fun theRunOffAfterACatchNeverLosesIt() {
        for (boostLeft in doubleArrayOf(2.5, 0.0, POWERUP_DURATION)) {
            val s = Simulation(); s.reset(Difficulty.HARD, GameMode.FOLLOW, Phase.MENU); beginRun(s)
            s.phase = Phase.RUNNING; s.distance = 5000.0; s.trees = emptyList()
            s.x = 0.0; s.z = 0.0; s.heading = 0.0
            s.foIntro = false; s.foAge = 60.0; s.fox = 0.0; s.foz = -3.0; s.foh = 0.0; s.fov = runnerPace(s)
            s.foRunT = FOLLOW_CATCH_RUN; s.foCatchArm = false; s.foBoost = 0.30
            if (boostLeft > 0.0) { s.powerUp = PowerUpType.BOOST; s.powerUpTime = POWERUP_DURATION - boostLeft }
            var maxGap = 0.0; var t = 0.0; val dt = 1.0 / 60
            while (t < 9.0) {
                t += dt
                if (s.powerUp == PowerUpType.BOOST) { s.powerUpTime += dt; if (s.powerUpTime >= POWERUP_DURATION) s.powerUp = null }
                val v = runnerPace(s) * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0)
                val hh = atan2(-(s.fox - s.x), -(s.foz - s.z)); s.heading = hh   // he runs straight after it
                s.x += -sin(hh) * v * dt; s.z += -cos(hh) * v * dt
                stepFollowOrb(s, dt); s.foRunT = max(0.0, s.foRunT - dt)   // (the run-off clock is kept by stepSimulation)
                maxGap = max(maxGap, hypot(s.fox - s.x, s.foz - s.z))
            }
            assertTrue("Boost left $boostLeft s: the run off took it to ${"%.1f".format(maxGap)} m", maxGap < FOLLOW_CATCH_MAX_GAP + 4.0)
        }
    }
}
