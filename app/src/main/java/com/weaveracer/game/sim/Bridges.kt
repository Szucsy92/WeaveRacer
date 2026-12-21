package com.weaveracer.game.sim

import kotlin.math.*

/**
 * Canyon Run's rock bridges: arched decks beside the line, solid at both feet, open under the middle, with a low parapet on each side.
 * u along the deck, l across it. Physics and mesh both come from here.
 */
class Bridge(val s: Double, val len: Double, val high: Double, val off: Double) {
    val dx: Double; val dz: Double; val x: Double; val z: Double
    init {
        val i = RaceTrack.indexAt(s)
        dx = RaceTrack.dxs[i]; dz = RaceTrack.dzs[i]
        x = RaceTrack.xs[i] - dz * off; z = RaceTrack.zs[i] + dx * off
    }
    fun rise(u: Double): Double { val q = 2 * u / len; return high * max(0.0, 1 - q * q) }
    fun under(u: Double) = max(0.0, rise(u) - THICK)
    fun u(px: Double, pz: Double) = (px - x) * dx + (pz - z) * dz
    fun l(px: Double, pz: Double) = -(px - x) * dz + (pz - z) * dx
    companion object { const val HALF = 4.5; const val THICK = 1.6 }
}

object Bridges {
    private var made: List<Bridge> = emptyList()
    private var key: Any? = null
    val all: List<Bridge> get() {
        if (!World.courseMode || RaceTrack.index != 3) return emptyList()
        if (key !== RaceTrack.course) {
            key = RaceTrack.course
            made = listOf(Bridge(275.0, 44.0, 4.8, 14.0), Bridge(550.0, 36.0, 4.2, -14.0), Bridge(1285.0, 60.0, 6.5, 14.0))
        }
        return made
    }

    private fun at(px: Double, pz: Double, margin: Double) =
        all.firstOrNull { abs(it.u(px, pz)) < it.len / 2 && abs(it.l(px, pz)) < Bridge.HALF + margin }

    fun covers(px: Double, pz: Double) = at(px, pz, 2.0) != null

    /** The deck's height for a body at [y] that is on it, else far below. */
    fun support(px: Double, pz: Double, y: Double): Double {
        val b = at(px, pz, 0.0) ?: return -1e9
        val top = groundHeight(px, pz) + b.rise(b.u(px, pz))
        return if (y >= top - CaveHill.STEP) top else -1e9
    }

    /** The highest a body's feet may be under the deck. */
    fun ceiling(px: Double, pz: Double, y: Double): Double {
        val b = at(px, pz, 0.0) ?: return Double.POSITIVE_INFINITY
        val u = b.u(px, pz); val g = groundHeight(px, pz)
        return if (y >= g + b.rise(u) - CaveHill.STEP) Double.POSITIVE_INFINITY else g + b.under(u) - Cave.BODY
    }

    /** Out of an abutment's rock, or back inside the parapet. */
    fun push(px: Double, pz: Double, y: Double): Pair<Double, Double>? {
        val b = at(px, pz, CaveHill.RADIUS) ?: return null
        val u = b.u(px, pz); val l = b.l(px, pz)
        val feet = y - groundHeight(px, pz); val h = b.rise(u)
        val side = if (l < 0) -1.0 else 1.0
        val to = if (feet < h - CaveHill.STEP) {
            if (feet + Cave.BODY <= b.under(u)) return null
            side * (Bridge.HALF + CaveHill.RADIUS)
        } else {
            val inner = Bridge.HALF - 0.5 - CaveHill.RADIUS
            if (h < 2.0 || feet > h + 0.8 || abs(l) <= inner || abs(l) > Bridge.HALF) return null
            side * inner
        }
        val d = to - l
        return (-b.dz * d) to (b.dx * d)
    }
}
