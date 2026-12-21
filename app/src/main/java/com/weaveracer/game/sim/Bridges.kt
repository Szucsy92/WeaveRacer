package com.weaveracer.game.sim

import kotlin.math.*

/**
 * Canyon Run's rock bridges: arched decks beside the line, solid at both feet, open under the middle, with a low parapet on each side.
 * u along the deck, l across it. Physics and mesh both come from here.
 */
class Bridge(val s: Double, val len: Double, val high: Double, val off: Double, val cross: Boolean = false, val wave: Double = 0.0, val depth: Double = 0.0) {
    val dx: Double; val dz: Double; val x: Double; val z: Double
    /** How far the middle of the deck bows outwards (a curved bridge). */
    val bend = if (cross) 0.0 else if (off < 0) -5.0 else 5.0
    private fun q(u: Double) = (2 * u / len).coerceIn(-1.0, 1.0)
    /** The deck's centre line off its chord: a bow, and on top of it an S. */
    fun bow(u: Double): Double { val q = q(u); return bend * (1 - q * q) + wave * sin(PI * q) }
    /** Half the deck's width: full at the feet, waisted and uneven in between. */
    fun half(u: Double): Double { val q = q(u); return HALF - (0.9 - 0.5 * sin(3 * PI * q)) * (1 - q * q) }
    /** How much higher the deck is [l] off its centre line: banked into the bends of the S. */
    fun lean(u: Double, l: Double) = if (wave == 0.0) 0.0 else 0.12 * sign(wave) * l * sin(PI * q(u))
    init {
        val i = RaceTrack.indexAt(s)
        val ax = RaceTrack.dxs[i]; val az = RaceTrack.dzs[i]
        // (cross: a free rock arch over the course, its deck lying across the way)
        dx = if (cross) -az else ax; dz = if (cross) ax else az
        x = RaceTrack.xs[i] - az * off; z = RaceTrack.zs[i] + ax * off
    }
    fun rise(u: Double): Double { val q = 2 * u / len; return high * max(0.0, 1 - q * q) }
    fun under(u: Double) = max(0.0, rise(u) - THICK)
    fun u(px: Double, pz: Double) = (px - x) * dx + (pz - z) * dz
    fun l(px: Double, pz: Double) = -(px - x) * dz + (pz - z) * dx - bow(u(px, pz))
    companion object { const val HALF = 4.5; const val THICK = 1.6 }
}

object Bridges {
    private var made: List<Bridge> = emptyList()
    private var key: Any? = null
    val all: List<Bridge> get() {
        if (!World.courseMode || RaceTrack.index != 3) return emptyList()
        if (key !== RaceTrack.course) {
            key = RaceTrack.course
            made = listOf(Bridge(275.0, 44.0, 4.8, 26.0, wave = 3.0, depth = 12.0), Bridge(550.0, 36.0, 4.2, -26.0, wave = -2.5, depth = 11.0), Bridge(1285.0, 60.0, 6.5, 26.0, wave = 4.0, depth = 15.0),
                // a lone arch, then three close together: a partly roofed passage
                Bridge(960.0, 58.0, 13.0, 0.0, true), Bridge(1338.0, 56.0, 12.0, 0.0, true), Bridge(1352.0, 58.0, 13.5, 0.0, true), Bridge(1366.0, 56.0, 11.5, 0.0, true))
        }
        return made
    }

    /** The depth of the ravine a side bridge spans (also in GLSL, Shaders.GROUND_FN: keep them the same). */
    fun chasm(px: Double, pz: Double): Double {
        var d = 0.0
        for (b in all) {
            if (b.cross) continue
            val u = abs(b.u(px, pz))
            if (u >= b.len * 0.42) continue
            d = max(d, b.depth * (1 - ReliefPiece.smooth(b.len * 0.1, b.len * 0.42, u)) * (1 - ReliefPiece.smooth(6.0, 16.0, abs(b.l(px, pz)))))
        }
        return d
    }
    /** The ground as it was before the ravines: what the decks are measured from. */
    fun base(px: Double, pz: Double) = groundHeight(px, pz) + chasm(px, pz)

    private fun at(px: Double, pz: Double, margin: Double) =
        all.firstOrNull { abs(it.u(px, pz)) < it.len / 2 && abs(it.l(px, pz)) < it.half(it.u(px, pz)) + margin }

    fun covers(px: Double, pz: Double) = at(px, pz, 2.0) != null

    private fun under(px: Double, pz: Double) = all.filter { abs(it.u(px, pz)) < it.len / 2 && abs(it.l(px, pz)) < it.half(it.u(px, pz)) }

    /** The highest deck that carries a body at [y], else far below (decks may cross over one another). */
    fun support(px: Double, pz: Double, y: Double): Double {
        var best = -1e9
        for (b in under(px, pz)) {
            val u = b.u(px, pz)
            val top = base(px, pz) + b.rise(u) + b.lean(u, b.l(px, pz))
            if (y >= top - CaveHill.STEP) best = max(best, top)
        }
        return best
    }

    /** The highest a body's feet may be under the lowest deck above it. */
    fun ceiling(px: Double, pz: Double, y: Double): Double {
        var low = Double.POSITIVE_INFINITY
        for (b in under(px, pz)) {
            val u = b.u(px, pz); val g = base(px, pz); val lean = b.lean(u, b.l(px, pz))
            if (y < g + b.rise(u) + lean - CaveHill.STEP) low = min(low, g + b.under(u) + lean - Cave.BODY)
        }
        return low
    }

    /** Out of an abutment's rock, or back inside the parapet. */
    fun push(px: Double, pz: Double, y: Double): Pair<Double, Double>? {
        val b = at(px, pz, CaveHill.RADIUS) ?: return null
        val u = b.u(px, pz); val l = b.l(px, pz)
        val feet = y - base(px, pz) - b.lean(u, l); val h = b.rise(u)
        val side = if (l < 0) -1.0 else 1.0
        val to = if (feet < h - CaveHill.STEP) {
            if (feet + Cave.BODY <= b.under(u)) return null
            side * (b.half(u) + CaveHill.RADIUS)
        } else {
            val inner = b.half(u) - 0.5 - CaveHill.RADIUS
            if (h < 2.0 || feet > h + 0.8 || abs(l) <= inner || abs(l) > b.half(u)) return null
            side * inner
        }
        val d = to - l
        return (-b.dz * d) to (b.dx * d)
    }
}
