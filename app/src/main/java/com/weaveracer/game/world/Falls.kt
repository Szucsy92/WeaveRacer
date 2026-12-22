/*
 * Weave Racer - world/Falls.kt
 * Falling water, and where it comes from. A fall is asked for at a place on the way under open sky (before a cave's mouth, under a hole in its roof). From there the
 * rock is searched for on ahead: the first edge that stands over the way is the lip. The water comes down over the land behind it as a stream, goes over the edge as it
 * really runs, column by column, and falls in an arc to the ground. Where there is no edge there is no fall: water never comes from nowhere.
 */
package com.weaveracer.game.world

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A fall: the middle of its foot (x, y, z), the way's direction there, half its width, how high its lip is over the foot, and its sheet (data: across -1..1, metres along the water, half its width in m). */
class Fall(val x: Double, val y: Double, val z: Double, val dx: Double, val dz: Double, val half: Double, val drop: Double, val sheet: Solid) {
    val top get() = y + drop
}

object Falls {
    private const val COLS = 21
    private const val STREAM = 7        // rows of the stream over the land behind the lip
    private const val ARC = 16          // rows of the falling water
    private const val SEEK = 48.0       // how far ahead the lip is looked for (m)
    private const val OVER = 6.5        // an edge at least this high over the way is a lip (m)
    private const val SPEED = 2.4; private const val PULL = 13.0   // the water's pace over the lip (m/s) and how it falls (m/s2)

    fun build(l: Line, i: Int, touch: Collision): Fall? {
        val dl = sqrt(l.tx[i] * l.tx[i] + l.tz[i] * l.tz[i]); val dx = l.tx[i] / dl; val dz = l.tz[i] / dl; val y0 = l.y[i]
        /** The highest thing at [a] m ahead and [s] m to the right. */
        fun high(a: Double, s: Double): Double {
            return touch.top(l.x[i] + dx * a - dz * s, l.z[i] + dz * a + dx * s)
        }
        val half = min(l.half[i] * 0.62, 9.0)
        val lip = DoubleArray(COLS) { -1.0 }
        for (c in 0 until COLS) {
            val s = (-1 + 2.0 * c / (COLS - 1)) * half
            if (high(0.0, s) > y0 + OVER) continue   // (not under the open sky here)
            var a = 0.0
            while (a < SEEK) { if (high(a, s) > y0 + OVER) { lip[c] = a; break }; a += 0.5 }
        }
        val mid = COLS / 2; if (lip[mid] < 0) return null
        var c0 = mid; while (c0 > 0 && lip[c0 - 1] >= 0 && abs(lip[c0 - 1] - lip[c0]) < 5) c0--
        var c1 = mid; while (c1 < COLS - 1 && lip[c1 + 1] >= 0 && abs(lip[c1 + 1] - lip[c1]) < 5) c1++
        if (c1 - c0 < 6) return null
        val m = MeshMaker(Stuff.GLASS); val rows = STREAM + ARC; val n = c1 - c0 + 1
        val px = Array(rows) { DoubleArray(n) }; val py = Array(rows) { DoubleArray(n) }; val al = Array(rows) { DoubleArray(n) }
        var foot = 0.0; var footA = 0.0; var crest = 0.0
        val width = half * (c1 - c0) / (COLS - 1.0)
        for (k in 0 until n) {
            val c = c0 + k; val s = (-1 + 2.0 * c / (COLS - 1)) * half; val a = lip[c]
            // the stream: from behind, on the land, to the edge
            var run = 0.0; var oa = 0.0; var oy = 0.0
            for (r in 0 until STREAM) {
                val back = a + 0.25 + 9.0 * (1 - r / (STREAM - 1.0)); val y = high(back, s) + 0.16
                if (r > 0) run += sqrt((back - oa) * (back - oa) + (y - oy) * (y - oy)); oa = back; oy = y
                px[r][k] = back; py[r][k] = y; al[r][k] = run
            }
            // the arc: out over the edge and down to whatever is under it
            val h = py[STREAM - 1][k]; var t = 0.0; var ground = 0.0; var ea = a
            while (t < 5) { t += 0.02; ea = a + 0.25 - SPEED * t; val y = h - 0.5 * PULL * t * t; if (y < h - 2.5) { ground = high(ea - 0.4, s); if (y <= ground + 0.05) break } }
            for (r in 0 until ARC) {
                val q = (r + 1.0) / ARC; val u = t * sqrt(q); val pa = a + 0.25 - SPEED * u; val y = max(h - 0.5 * PULL * u * u, ground)
                run += sqrt((pa - oa) * (pa - oa) + (y - oy) * (y - oy)); oa = pa; oy = y
                px[STREAM + r][k] = pa; py[STREAM + r][k] = y; al[STREAM + r][k] = run
            }
            if (c == mid) { foot = ground; footA = ea; crest = h }
        }
        for (r in 0 until rows) for (k in 0 until n) {
            val s = (-1 + 2.0 * (c0 + k) / (COLS - 1)) * half; val a = px[r][k]
            m.v(l.x[i] + dx * a - dz * s, py[r][k], l.z[i] + dz * a + dx * s, -1 + 2.0 * k / (n - 1), al[r][k], width)
        }
        m.sheet(0, rows, n, false)
        val s = (-1 + (c0 + c1) / (COLS - 1.0)) * half
        return Fall(l.x[i] + dx * footA - dz * s, foot, l.z[i] + dz * footA + dx * s, dx, dz, width, crest - foot, m.done(false))
    }
}
