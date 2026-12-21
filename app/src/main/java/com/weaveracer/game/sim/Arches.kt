package com.weaveracer.game.sim

import kotlin.math.*

/** A rock arch over the course at [s]: feet [w] m either side, crown [h] m up, rock [r] thick and [d] to either side along the way (a large [d] is a tunnel). */
class Arch(val s: Double, val w: Double, val h: Double, val r: Double, val d: Double, val seed: Double)

object Arches {
    /** Per course: slim high arches in the forest and on the serpentine, heavy ones in the gorge and canyon, and two closed tunnels. */
    private val all = listOf(
        listOf(Arch(250.0, 27.0, 16.0, 3.0, 3.0, 1.0), Arch(1000.0, 27.0, 14.0, 4.5, 18.0, 2.0)),
        listOf(Arch(240.0, 28.0, 18.0, 2.6, 2.5, 3.0), Arch(740.0, 30.0, 16.0, 3.0, 3.0, 4.0), Arch(1210.0, 27.0, 19.0, 2.4, 2.5, 5.0)),
        listOf(Arch(230.0, 26.0, 15.0, 5.0, 5.0, 6.0), Arch(720.0, 28.0, 17.0, 4.0, 4.0, 7.0)),
        listOf(Arch(420.0, 29.0, 17.0, 5.0, 4.0, 8.0), Arch(1350.0, 27.0, 15.0, 5.5, 22.0, 9.0)))

    val current: List<Arch> get() = if (World.courseMode) all.getOrElse(RaceTrack.index) { emptyList() } else emptyList()

    /** (m along from the arch's middle, m right of the line), or null away from it. */
    private fun local(a: Arch, x: Double, z: Double): Pair<Double, Double>? {
        val i = RaceTrack.indexAt(a.s)
        val px = x - RaceTrack.xs[i]; val pz = z - RaceTrack.zs[i]
        val s = px * RaceTrack.dxs[i] + pz * RaceTrack.dzs[i]
        val l = -px * RaceTrack.dzs[i] + pz * RaceTrack.dxs[i]
        return if (abs(s) < a.d + 2.0 && abs(l) < a.w + a.r + 2.0) s to l else null
    }

    /** The step that takes a pod out of a leg, or null. */
    fun push(x: Double, z: Double, y: Double): Pair<Double, Double>? {
        for (a in current) {
            val (s, l) = local(a, x, z) ?: continue
            val off = abs(l) - a.w
            val reach = a.r + 0.9
            if (abs(s) > a.d + 0.9 || abs(off) >= reach || y - groundHeight(x, z) > a.h * 0.6) continue
            val move = ((if (off < 0) -reach else reach) - off) * sign(l)
            val i = RaceTrack.indexAt(a.s)
            return -RaceTrack.dzs[i] * move to RaceTrack.dxs[i] * move
        }
        return null
    }

    fun covers(x: Double, z: Double) = current.any { local(it, x, z) != null }

    /** 0..1: the shade under a tunnel. */
    fun dark(x: Double, z: Double): Double = current.maxOfOrNull { a ->
        val p = local(a, x, z)
        if (a.d < 10.0 || p == null || abs(p.second) > a.w) 0.0 else ((a.d - abs(p.first)) / 8.0).coerceIn(0.0, 0.8)
    } ?: 0.0
}
