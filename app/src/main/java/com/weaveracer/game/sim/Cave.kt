package com.weaveracer.game.sim

import kotlin.math.*

/** The Gorge Run's cave: [CaveHill] laid along the course between [S0] and S0 + [LEN]. Physics and mesh both come from here. */
object Cave {
    const val S0 = 430.0
    const val LEN = 160.0
    const val APRON = 30.0
    val hill = CaveHill(0.0, LEN, holes = listOf(RoofHole(100.0, -1.8, 9.0, 5.0)), apron = APRON)
    val active get() = World.courseMode && RaceTrack.index == 2

    /** (s along the cave, l right of the line), or null away from it. */
    fun local(x: Double, z: Double): Pair<Double, Double>? {
        if (!active) return null
        var best = -1; var bd = 60.0 * 60.0
        for (i in 0 until RaceTrack.along.size - 1) {
            val a = RaceTrack.along[i]
            if (a < S0 - APRON - 10 || a > S0 + LEN + 20) continue
            val d = (x - RaceTrack.xs[i]).pow(2) + (z - RaceTrack.zs[i]).pow(2)
            if (d < bd) { bd = d; best = i }
        }
        if (best < 0) return null
        val px = x - RaceTrack.xs[best]; val pz = z - RaceTrack.zs[best]
        val dx = RaceTrack.dxs[best]; val dz = RaceTrack.dzs[best]
        return (RaceTrack.along[best] - S0 + px * dx + pz * dz) to (-px * dz + pz * dx)
    }

    /** The smallest step that takes a pod at height [y] over the plain out of the rock, or null when it is free. */
    fun push(x: Double, z: Double, y: Double): Pair<Double, Double>? {
        val (s, l) = local(x, z) ?: return null
        val feet = y - groundHeight(x, z)
        if (!hill.blocked(s, l, feet, BODY)) return null
        val i = RaceTrack.indexAt(S0 + s)
        val dx = RaceTrack.dxs[i]; val dz = RaceTrack.dzs[i]
        for (k in 1..48) for ((a, c) in listOf(0.0 to 1.0, 0.0 to -1.0, -1.0 to 0.0, 1.0 to 0.0)) {
            val d = k * 0.25
            if (!hill.blocked(s + a * d, l + c * d, feet, BODY)) return (dx * a - dz * c) * d to (dz * a + dx * c) * d
        }
        return null
    }
    const val BODY = 1.2

    /** 0..1: how dark it is at (x, z) for a body at height [y]: under the rock, fading in over 12 m from the mouths, daylight under the opening. */
    fun dark(x: Double, z: Double, y: Double): Double {
        val (s, l) = local(x, z) ?: return 0.0
        if (!hill.inCave(s, l) || y - groundHeight(x, z) >= hill.top(s, l) - CaveHill.STEP) return 0.0
        val mouth = (min(s, LEN - s) / 12.0).coerceIn(0.0, 1.0)
        val sky = hill.holes.minOf { hypot((s - it.s) / it.rs, (l - it.l) / it.rl) }
        return mouth * (sky - 0.6).coerceIn(0.0, 1.0)
    }
}
