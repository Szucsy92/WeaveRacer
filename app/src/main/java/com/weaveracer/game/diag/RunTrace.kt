/*
 * Weave Racer - diag/RunTrace.kt
 * What goes into the run diary each frame: the sample lines (Follow: gap, ahead, side, orb pace, behaviour, turning,
 * free way, the orb's and his place) and the events (behaviour changes, escapes, dashes, kicks, catches, hits, the end).
 */
package com.weaveracer.game.diag

import com.weaveracer.game.sim.*
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Writes what happens in a run into the [RunLog]: a header at the start, a line a few times a second, the events (hits, the Follow orb's
 * behaviour changes, escapes, near catches) and how the run ended. Called once a frame with the simulation; it only reads it.
 * In Follow mode a line says where the orb is relative to the runner (ahead / to the side, bearing, gap), what it does (pace against his, turn,
 * behaviour, how far its look-ahead found the way free) and whether it is heading back at him ("TOWARD"), which is what to look for when
 * it comes at the runner or goes behind him.
 */
class RunTrace(private val log: RunLog) {
    private var prevPhase = Phase.MENU
    private var inRun = false
    private var runT = 0.0
    private var nextSample = 0.0
    private var prevHits = 0
    private var prevBeh = -1
    private var prevPath = 0
    private var prevGhost = 0.0
    private var prevKick = -1.0
    private var prevCatches = 0
    private var prevIntro = false
    private var closest = 1e9
    private var prevH = 0.0; private var prevHT = 0.0; private var lastLineT = -1.0; private var trunk = "-"; private var nextCheck = 0.0

    fun flush() = log.flush()

    /** Off: nothing is sampled or written (the run in progress when it is switched off simply stops, without an END line). */
    @Volatile var enabled = true

    fun onStep(s: Simulation, dt: Double) {
        val phase = s.phase
        if (!enabled) { inRun = false; prevPhase = phase; return }
        if (!inRun && (phase == Phase.AWAKENING) && (prevPhase == Phase.MENU || prevPhase == Phase.FALLEN)) begin(s)
        prevPhase = phase
        if (!inRun) return
        if (s.pause != PauseState.NONE) return
        runT += dt
        val follow = s.mode == GameMode.FOLLOW
        if (s.hits > prevHits) { log.line(ev() + "HIT #${s.hits} at (${f1(s.x)}, ${f1(s.z)})" + (if (follow) " orb gap=${f1(gap(s))}" else "")); prevHits = s.hits }
        if (follow) followEvents(s)
        // His own way is recorded too (to learn from how he goes round trunks): where he is, how fast he turns, the nearest trunk within 5 m
        // ahead of him (edge distance / bearing). While a trunk is that near the lines come every 0.1 s, so that the whole dodge is on record.
        if (runT >= nextCheck) { nextCheck = runT + 0.1; trunk = trunkAhead(s) }
        val dense = trunk != "-" && runT - lastLineT >= 0.1
        if (runT >= nextSample || dense) {
            if (runT >= nextSample) nextSample = runT + (if (follow) SAMPLE_FOLLOW else SAMPLE_OTHER)
            lastLineT = runT
            log.line((if (follow) followLine(s) else plainLine(s)) + mine(s))
            prevH = s.heading; prevHT = runT
        }
        if (phase == Phase.FALLING || phase == Phase.FALLEN || phase == Phase.MENU) end(s)
    }

    private fun begin(s: Simulation) {
        inRun = true; runT = 0.0; nextSample = 0.0; prevHits = 0; prevBeh = -1; prevPath = 0; prevGhost = 0.0; prevKick = -1.0; prevCatches = 0; prevIntro = false; closest = 1e9; prevH = s.heading; prevHT = 0.0; lastLineT = -1.0; trunk = "-"; nextCheck = 0.0
        val lv = levelOf(s.difficulty)
        log.beginRun("mode=${s.mode} level=${s.difficulty} treeGap=${lv.treeGap} accel=${lv.accel} startSpeed=${lv.startSpeed} maxSpeed=${lv.maxSpeed}" +
            (if (s.mode == GameMode.FOLLOW) " plan=${s.foPlan} side=${f1(s.foLat0)}" else ""))
    }

    private fun end(s: Simulation) {
        inRun = false
        val why = when {
            s.mode == GameMode.FOLLOW && gap(s) > FOLLOW_FAIL - 1.0 -> "the orb was lost (gap ${f1(gap(s))} m)"
            s.hits >= MAX_IMPACTS -> "too many hits (${s.hits})"
            s.phase == Phase.MENU -> "left to the menu"
            else -> "phase ${s.phase}"
        }
        log.line("  END t=${f1(runT)} [${log.stamp()} ${log.build()}] distance=${s.distance.roundToInt()} m hits=${s.hits} reason: $why" +
            (if (s.mode == GameMode.FOLLOW) " closest sampled orb gap=${f1(closest)} m" else ""))
        log.flush()
    }

    private fun followEvents(s: Simulation) {
        if (s.foBeh != prevBeh) { if (prevBeh >= 0) log.line(ev() + "BEHAVIOUR ${name(prevBeh)} -> ${name(s.foBeh)} gap=${f1(gap(s))}"); prevBeh = s.foBeh }
        if (s.foPathN > 0 && prevPath == 0) log.line(ev() + "ESCAPE path planned (${s.foPathN} points) gap=${f1(gap(s))}")
        prevPath = s.foPathN
        if (s.foGhost > 0.0 && prevGhost <= 0.0) log.line(ev() + "GHOST escape through the trunks gap=${f1(gap(s))}")
        prevGhost = s.foGhost
        // (the lens kick has three causes; 4.0.5 names them: the intro's hand-over, the run off after a catch, and a near catch)
        if (s.foKick >= 0.0 && prevKick < 0.0) log.line(ev() + when {
            s.foIntro || s.foAge < FOLLOW_INTRO_TIME + 0.5 -> "INTRO kick (it passes him) gap=${f1(gap(s))}"
            s.foRunT > 0.0 -> "CATCH kick (it runs off) gap=${f1(gap(s))}"
            else -> "NEARLY CAUGHT gap=${f1(gap(s))}"
        })
        prevKick = s.foKick
        if (s.catches != prevCatches) { if (s.catches > prevCatches) log.line(ev() + "CAUGHT #${s.catches} (Boost orb) gap=${f1(gap(s))}"); prevCatches = s.catches }
        if (prevIntro && !s.foIntro) log.line(ev() + "INTRO over, the orb is ahead (gap=${f1(gap(s))})")
        prevIntro = s.foIntro
    }

    private fun plainLine(s: Simulation) =
        "t=${f1(runT)} d=${s.distance.roundToInt()} v=${f1(runnerPace(s))} h=${deg(s.heading)} hits=${s.hits}"

    private fun followLine(s: Simulation): String {
        val dx = s.fox - s.x; val dz = s.foz - s.z
        val g = hypot(dx, dz)
        if (!s.foIntro && g < closest) closest = g
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val ahead = dx * fx + dz * fz
        val side = dx * cos(s.heading) + dz * -sin(s.heading)               // + = to his right
        val bearing = wrap(atan2(-dx, -dz) - s.heading)                       // + = to his left (the same as the edge glow)
        val rv = runnerPace(s)
        // Heading at him: the orb's own heading against the line from it to the runner (|angle| < 60 deg: it is coming at him).
        val toward = if (g > 1e-6) -((-sin(s.foh)) * dx + (-cos(s.foh)) * dz) / g else 0.0
        val tag = (if (s.foIntro) " intro" else "") + (if (toward > 0.5 && g < 30.0 && s.foGhost <= 0.0) " TOWARD" else "") +
            (if (ahead < -3.0) " BEHIND" else "") + (if (s.foPathN > 0) " esc" else "") + (if (s.foGhost > 0.0) (if (s.foGhostThrough) " ghost-through" else " ghost") else "") + (if (s.foLostT > 0.0) " far-wait" else "") + (s.powerUp?.let { " pu=${it.name}" } ?: "") + (if (s.foEpi == 1) " turn-off" else if (s.foEpi == 2) " turn-back" else "") + (if (s.foEpi != 0 && s.foEpiBig) " BIG" else "")
        return "t=${f1(runT)} d=${s.distance.roundToInt()} v=${f1(rv)} h=${deg(s.heading)} | gap=${f1(g)} ahead=${f1(ahead)} side=${f1(side)} brg=${deg(bearing)} " +
            "ov=${f1(s.fov)}(x${"%.2f".format(if (rv > 0.0) s.fov / rv else 0.0)}) beh=${name(s.foBeh)} om=${"%+.2f".format(s.foOmega)} free=${f1(s.foFree)} hits=${s.hits}$tag" +
            " o=(${f1(s.fox)},${f1(s.foz)}) oh=${deg(s.foh)}"   // (the orb's own place and heading: a stretch of the log can be replayed from them)
    }

    private fun mine(s: Simulation): String {
        val w = if (runT > prevHT + 1e-6) wrap(s.heading - prevH) / (runT - prevHT) * 180.0 / PI else 0.0
        return " me=(${f1(s.x)},${f1(s.z)}) w=${"%+d".format(w.roundToInt())} tr=$trunk"
    }

    /** The nearest standing trunk within 5 m, in front of him: "edge distance m/bearing deg" (+ bearing = to his left), or "-". */
    private fun trunkAhead(s: Simulation): String {
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        var best = 1e9; var bear = 0.0
        for (tree in s.nearRunner.get(s, s.x, s.z)) {
            if (s.cleared.contains(tree.id)) continue
            val dx = tree.x - s.x; val dz = tree.z - s.z
            if (dx * fx + dz * fz < -0.3) continue
            val (cx, cz) = tree.collisionRadii
            val edge = hypot(dx, dz) - max(cx, cz)
            if (edge < best) { best = edge; bear = wrap(atan2(-dx, -dz) - s.heading) }
        }
        return if (best > 5.0) "-" else "${f1(best)}/${deg(bear)}"
    }

    /** The head of an event line: the run's own time and the wall-clock time ("  t=119,6 [22:08:31] "). */
    private fun ev() = "  t=${f1(runT)} [${log.clock()}] "

    private fun gap(s: Simulation) = hypot(s.fox - s.x, s.foz - s.z)
    private fun name(b: Int) = when (b) { FOLLOW_WIND -> "WIND"; FOLLOW_DRIFT -> "DRIFT"; else -> "FLEE" }
    private fun f1(x: Double) = "%.1f".format(x)
    private fun deg(r: Double) = "%+d".format((wrap(r) * 180.0 / PI).roundToInt())
    private fun wrap(a: Double): Double { var d = a; while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI; return d }

    private companion object { const val SAMPLE_FOLLOW = 0.25; const val SAMPLE_OTHER = 1.0 }
}
