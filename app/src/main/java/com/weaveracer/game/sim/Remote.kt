/*
 * Weave Racer - sim/Remote.kt
 * Another player's pod as the network brings it: a short buffer of its states (each stamped with its own race clock, which runs from
 * the same go as ours), and its place at any moment from them: drawn a little in the past ([REMOTE_DELAY]) so there are two states
 * round it to blend, and carried on along its speed for a moment when the next one is late (a lost packet, a slow link). Pure Kotlin.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.min

/** How far in the past (s of race time) a remote pod is drawn: about two packets at 30 Hz plus the usual jitter. */
const val REMOTE_DELAY = 0.10
/** How long (s) it is carried on along its speed past its last state before it stops there (and waits). */
const val REMOTE_COAST = 0.35

/**
 * One state of a remote pod: its race time [t] (s from the go), where it is, which way it points, its velocity, the laps done, the course
 * sample it is at, whether it is boosting, and its finish time (< 0 still racing).
 */
data class PodSample(
    val t: Double, val x: Double, val z: Double, val heading: Double, val vx: Double, val vz: Double,
    val lap: Int, val index: Int, val crossed: Boolean, val turbo: Boolean, val finishTime: Double,
    /** Its height (its floor: over ramps, hills, in the air). */
    val y: Double = 0.0,
)

/** The buffer of one remote pod's states, oldest first; [at] blends them for a moment. */
class RemoteTrack(private val keep: Int = 48) {
    private val buf = ArrayDeque<PodSample>()
    val last: PodSample? get() = buf.lastOrNull()
    val size get() = buf.size

    /** A state from the network: kept in time order; one older than the last is a late duplicate, dropped (UDP-like delivery). */
    fun push(p: PodSample) {
        val l = buf.lastOrNull()
        if (l != null && p.t <= l.t) return
        buf.addLast(p)
        while (buf.size > keep) buf.removeFirst()
    }

    fun clear() = buf.clear()

    /** The pod at race time [t]: blended between the two states round it, or carried on from the last one (at most [REMOTE_COAST] s). */
    fun at(t: Double): PodSample? {
        if (buf.isEmpty()) return null
        val first = buf.first()
        if (t <= first.t) return first
        val l = buf.last()
        if (t >= l.t) {
            val dt = min(t - l.t, REMOTE_COAST)
            return l.copy(t = t, x = l.x + l.vx * dt, z = l.z + l.vz * dt)
        }
        // the two states round t (a short buffer: a walk back from the end is quick)
        var k = buf.size - 1
        while (k > 0 && buf[k - 1].t > t) k--
        val a = buf[k - 1]; val b = buf[k]
        val f = ((t - a.t) / (b.t - a.t)).coerceIn(0.0, 1.0)
        var dh = b.heading - a.heading
        while (dh > PI) dh -= 2 * PI; while (dh < -PI) dh += 2 * PI
        return PodSample(
            t, a.x + (b.x - a.x) * f, a.z + (b.z - a.z) * f, a.heading + dh * f, a.vx + (b.vx - a.vx) * f, a.vz + (b.vz - a.vz) * f,
            if (f < 0.5) a.lap else b.lap, if (f < 0.5) a.index else b.index, if (f < 0.5) a.crossed else b.crossed, b.turbo,
            if (b.finishTime >= 0 && t >= b.finishTime) b.finishTime else a.finishTime,
            a.y + (b.y - a.y) * f,
        )
    }
}

/** Puts a remote rival where its track says it was at our race time [t] minus [REMOTE_DELAY]; its race (laps, finish) follows the newest state. */
fun applyRemote(rv: Rival, track: RemoteTrack, t: Double) {
    val p = track.at(t - REMOTE_DELAY) ?: return
    rv.x = p.x; rv.z = p.z; rv.heading = p.heading
    val r = rv.race
    r.y = p.y
    r.orb.nose.set(-kotlin.math.sin(p.heading), 0.0, -kotlin.math.cos(p.heading))
    r.vx = p.vx; r.vz = p.vz; r.index = p.index; r.arc = RaceTrack.line.let { l -> l.s[p.index.coerceIn(0, l.n - 1)] }; r.lap = p.lap; r.crossed = p.crossed
    rv.turboOn = p.turbo
    r.turbo = if (p.turbo) 1.0 else 0.0
    val newest = track.last ?: return
    if (newest.finishTime >= 0) { r.finished = true; r.finishTime = newest.finishTime; r.lap = maxOf(r.lap, RaceTrack.laps) }
    r.time = t
    rv.heardAt = newest.t
}

/** The player's own pod as a state to send. */
fun sampleOf(s: Simulation): PodSample {
    val r = s.race
    return PodSample(r.time, s.x, s.z, s.heading, r.vx, r.vz, r.lap, r.index, r.crossed, r.turbo > 0, if (r.finished) r.finishTime else -1.0, r.y)
}
