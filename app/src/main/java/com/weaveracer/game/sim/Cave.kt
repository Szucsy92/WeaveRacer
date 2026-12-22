package com.weaveracer.game.sim

import kotlin.math.*

/** The Gorge Run's cave: [CaveHill] laid along the course between [S0] and S0 + [LEN]. Physics and mesh both come from here. */
object Cave {
    private class Site(val s0: Double, val hill: CaveHill)
    /** Per course: the Gorge Run's great cave, and a short plain tunnel-cave on the Forest Loop. */
    private val gorge = Site(430.0, CaveHill(0.0, 160.0, holes = listOf(RoofHole(100.0, -1.8, 11.0, 6.5), RoofHole(55.0, 1.5, 7.5, 5.5), RoofHole(135.0, 1.0, 7.5, 5.5)), apron = 30.0, kicker = 93.7, moreKickers = listOf(52.2, 132.2), side = true,
        halls = listOf(RoofHole(72.0, 13.0, 11.0, 7.0), RoofHole(118.0, 12.0, 8.0, 6.0), RoofHole(45.0, 12.0, 10.0, 7.0), RoofHole(137.0, -11.0, 9.0, 6.0)),
        passages = listOf(Passage(listOf(30.0 to 8.0, 46.0 to 25.0, 108.0 to 25.0, 128.0 to 9.0), 3.8))))
    private val forest = Site(760.0, CaveHill(0.0, 100.0, mouth = 6.0, crest = 6.5, wide = 0.8,
        holes = listOf(RoofHole(55.0, 0.0, 6.0, 4.5)), halls = listOf(RoofHole(40.0, 11.0, 8.0, 5.0), RoofHole(70.0, -11.0, 8.0, 5.0)),
        passages = listOf(Passage(listOf(20.0 to -6.0, 35.0 to -20.0, 68.0 to -20.0, 82.0 to -6.0), 3.0))))
    /** Canyon Run: a rock bridge on the hill's crest; through it below, or up the side ramp and over it. */
    private val canyon = Site(1490.0, CaveHill(0.0, 60.0, mouth = 8.0, crest = 9.0, apron = 30.0, holes = listOf(RoofHole(34.0, -1.0, 7.0, 4.5))))
    private val site get() = when (RaceTrack.index) { 0 -> forest; 3 -> canyon; else -> gorge }
    val S0 get() = site.s0
    val LEN get() = site.hill.s1
    val hill get() = site.hill
    const val APRON = 30.0
    val active get() = World.courseMode && (RaceTrack.index == 2 || RaceTrack.index == 0 || RaceTrack.index == 3)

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
        val sky = (hill.holes.minOfOrNull { hypot((s - it.s) / it.rs, (l - it.l) / it.rl) } ?: 2.0)
        return mouth * (sky - 0.6).coerceIn(0.0, 1.0)
    }
}
