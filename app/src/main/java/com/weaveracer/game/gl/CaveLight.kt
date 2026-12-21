package com.weaveracer.game.gl

import com.weaveracer.game.sim.*

/** The cave for the lit shader: capsules under the rock (A: x, z, half width, ceiling y; B: x, z, daylight at each end) and the openings. */
object CaveLight {
    const val SEGS = 20
    val a = FloatArray(SEGS * 4); val b = FloatArray(SEGS * 4)
    val holeA = FloatArray(12); val holeB = FloatArray(12)
    /** x, z, radius of the whole cave (radius 0: no cave). */
    val bound = FloatArray(4)
    var count = 0; private set
    private var built: CaveHill? = null

    private fun world(s: Double, l: Double): Pair<Double, Double> {
        val i = RaceTrack.indexAt(Cave.S0 + s)
        val off = Cave.S0 + s - RaceTrack.along[i]
        return (RaceTrack.xs[i] + RaceTrack.dxs[i] * off - RaceTrack.dzs[i] * l) to (RaceTrack.zs[i] + RaceTrack.dzs[i] * off + RaceTrack.dxs[i] * l)
    }

    fun update() {
        if (!Cave.active) { bound[2] = 0f; count = 0; built = null; return }
        val h = Cave.hill
        if (built === h) return
        built = h
        a.fill(0f); b.fill(0f); holeA.fill(0f); holeB.fill(0f)
        var n = 0
        fun seg(s0: Double, l0: Double, s1: Double, l1: Double, half: Double) {
            val (x0, z0) = world(s0, l0); val (x1, z1) = world(s1, l1)
            val sm = (s0 + s1) / 2; val lm = (l0 + l1) / 2
            val k = n * 4
            a[k] = x0.toFloat(); a[k + 1] = z0.toFloat(); a[k + 2] = half.toFloat(); a[k + 3] = (groundHeight((x0 + x1) / 2, (z0 + z1) / 2) + h.ceiling(sm, lm) + 0.6).toFloat()
            b[k] = x1.toFloat(); b[k + 1] = z1.toFloat()
            b[k + 2] = (1.0 - minOf(s0, Cave.LEN - s0) / 12.0).coerceIn(0.0, 1.0).toFloat()
            b[k + 3] = (1.0 - minOf(s1, Cave.LEN - s1) / 12.0).coerceIn(0.0, 1.0).toFloat()
            n++
        }
        val ds = Cave.LEN / 8
        for (i in 0 until 8) {
            val s0 = i * ds; val s1 = s0 + ds
            seg(s0, h.centre(s0), s1, h.centre(s1), (if (i == 0 || i == 7) 9.0 else 12.0) * (if (Cave.LEN < 120.0) 0.8 else 1.0))
        }
        if (h.side) for (i in 0 until 4) {
            val s0 = Cave.LEN * (0.15 + 0.175 * i); val s1 = s0 + Cave.LEN * 0.175
            seg(s0, h.sideCentre(s0), s1, h.sideCentre(s1), 4.0)
        }
        for (p in h.passages.take(1)) for ((a0, a1) in p.pts.zipWithNext().take(3)) seg(a0.first, a0.second, a1.first, a1.second, p.half + 0.5)
        for (o in h.halls.take(4)) seg(o.s - (o.rs - o.rl), o.l, o.s + (o.rs - o.rl), o.l, o.rl)
        for ((i, o) in h.holes.take(3).withIndex()) {
            val (x, z) = world(o.s, o.l)
            val t = RaceTrack.indexAt(Cave.S0 + o.s)
            holeA[i * 4] = x.toFloat(); holeA[i * 4 + 1] = z.toFloat(); holeA[i * 4 + 2] = (groundHeight(x, z) + h.top(o.s, o.l) - h.roof / 2).toFloat(); holeA[i * 4 + 3] = o.rs.toFloat()
            holeB[i * 4] = RaceTrack.dxs[t].toFloat(); holeB[i * 4 + 1] = RaceTrack.dzs[t].toFloat(); holeB[i * 4 + 2] = o.rl.toFloat()
        }
        val (cx, cz) = world(Cave.LEN / 2, 0.0)
        bound[0] = cx.toFloat(); bound[1] = cz.toFloat(); bound[2] = (Cave.LEN / 2 + 30.0).toFloat()
        count = n
        bound[3] = (0 until n).maxOfOrNull { a[it * 4 + 3] } ?: 0f
    }
}
