/*
 * Weave Racer - world/LakeMask.kt
 * Where a lake's surface really is: not inside a glass pipe that runs through it. For every spot of the surface, how far it is from the pipe's wall (inside: less than
 * nothing), as a small picture the water's shader reads. The water stands round the glass, never in it.
 */
package com.weaveracer.game.world

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** [data]: n x n bytes from (x0, z0), [step] m apart; 128 + [SCALE] x the metres from the glass. */
class LakeMask(val x0: Double, val z0: Double, val step: Double, val n: Int, val data: ByteArray) {
    /** The distance from the glass at (x, z) (m; under 0 inside the pipe), at most 7.9. */
    fun at(x: Double, z: Double): Double {
        val i = Math.round((x - x0) / step).toInt().coerceIn(0, n - 1); val j = Math.round((z - z0) / step).toInt().coerceIn(0, n - 1)
        return ((data[j * n + i].toInt() and 255) - 128) / SCALE
    }

    companion object {
        const val SCALE = 16.0
        private const val STEP = 0.75

        fun bake(route: Route, lake: LakeSpec): LakeMask {
            val r = lake.radius + 26; val n = (2 * r / STEP).toInt() + 2; val x0 = lake.x - r; val z0 = lake.z - r
            val far = FloatArray(n * n) { 7.9f }; val a = V3(); val b = V3()
            for (l in route.lines) for (i in 0 until l.n - 1) {
                if (l.way[i] != Way.PIPE) continue
                l.point(i, 0.0, PIPE_R, a); l.point(l.wrap(i + 1), 0.0, PIPE_R, b)
                if (min(abs(a.y - lake.level), abs(b.y - lake.level)) > PIPE_R + 9) continue
                val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z; val d2 = dx * dx + dy * dy + dz * dz; val w = PIPE_R + 9
                val i0 = max(0, ((min(a.x, b.x) - w - x0) / STEP).toInt()); val i1 = min(n - 1, ((max(a.x, b.x) + w - x0) / STEP).toInt() + 1)
                val j0 = max(0, ((min(a.z, b.z) - w - z0) / STEP).toInt()); val j1 = min(n - 1, ((max(a.z, b.z) + w - z0) / STEP).toInt() + 1)
                for (j in j0..j1) for (q in i0..i1) {
                    val x = x0 + q * STEP - a.x; val y = lake.level - a.y; val z = z0 + j * STEP - a.z
                    val t = ((x * dx + y * dy + z * dz) / d2).coerceIn(0.0, 1.0)
                    val ex = x - dx * t; val ey = y - dy * t; val ez = z - dz * t
                    val d = (sqrt(ex * ex + ey * ey + ez * ez) - PIPE_R).toFloat()
                    if (d < far[j * n + q]) far[j * n + q] = d
                }
            }
            return LakeMask(x0, z0, STEP, n, ByteArray(n * n) { (128 + far[it] * SCALE).toInt().coerceIn(0, 255).toByte() })
        }
    }
}
