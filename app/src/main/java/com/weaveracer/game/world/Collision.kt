/*
 * Weave Racer - world/Collision.kt
 * The Terrain Collision System: a ball against the ground's triangles and the solids' triangles. There is no "wall" and no "slope" in it: it
 * gives back where the ball touches and which way the surface faces there, and what that means (rolled over, slid along, fallen off) follows from the
 * direction alone (see sim/OrbMotion.kt).
 */
package com.weaveracer.game.world

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where a ball touches: the point's distance from its centre, the direction from the surface to the centre, and what it is made of. */
class Touch { var dist = 1e9; val n = V3(0.0, 1.0, 0.0); var stuff: Stuff? = null; val hit get() = dist < 1e8; fun clear() { dist = 1e9; stuff = null } }

class Collision(val terrain: Terrain, solids: List<Solid>) {
    private companion object { const val CELL = 5.0 }
    private val t: FloatArray           // nine a triangle
    private val lo: FloatArray; private val hi: FloatArray   // its height range
    private val kind: ByteArray
    private val gx: Int; private val gz: Int
    private val start: IntArray; private val list: IntArray
    val triangles: Int

    init {
        val touch = solids.filter { it.touch }
        triangles = touch.sumOf { it.idx.size / 3 }
        t = FloatArray(triangles * 9); lo = FloatArray(triangles); hi = FloatArray(triangles); kind = ByteArray(triangles)
        gx = ceil((terrain.x1 - terrain.x0) / CELL).toInt() + 1; gz = ceil((terrain.z1 - terrain.z0) / CELL).toInt() + 1
        var k = 0
        for (s in touch) for (f in 0 until s.idx.size / 3) {
            for (c in 0..2) { val v = s.idx[f * 3 + c] * 3; for (a in 0..2) t[k * 9 + c * 3 + a] = s.pos[v + a] }
            lo[k] = min(t[k * 9 + 1], min(t[k * 9 + 4], t[k * 9 + 7])); hi[k] = max(t[k * 9 + 1], max(t[k * 9 + 4], t[k * 9 + 7])); kind[k] = s.stuff.ordinal.toByte(); k++
        }
        val cnt = IntArray(gx * gz + 1)
        fun cells(i: Int, f: (Int) -> Unit) {
            val o = i * 9
            val a0 = cx(min(t[o], min(t[o + 3], t[o + 6])).toDouble()); val a1 = cx(max(t[o], max(t[o + 3], t[o + 6])).toDouble())
            val b0 = cz(min(t[o + 2], min(t[o + 5], t[o + 8])).toDouble()); val b1 = cz(max(t[o + 2], max(t[o + 5], t[o + 8])).toDouble())
            for (b in b0..b1) for (a in a0..a1) f(b * gx + a)
        }
        for (i in 0 until triangles) cells(i) { cnt[it + 1]++ }
        for (i in 1..gx * gz) cnt[i] += cnt[i - 1]
        start = cnt.copyOf(); list = IntArray(cnt[gx * gz])
        val at = cnt.copyOf()
        for (i in 0 until triangles) cells(i) { list[at[it]++] = i }
    }
    private fun cx(x: Double) = floor((x - terrain.x0) / CELL).toInt().coerceIn(0, gx - 1)
    private fun cz(z: Double) = floor((z - terrain.z0) / CELL).toInt().coerceIn(0, gz - 1)

    /** The scratch of one query (so several threads may ask at once). */
    class Work { internal val q = V3(); internal val s = V3() }

    /**
     * The nearest surface to the point (x, y, z) within [r] m, into [out]; false when there is none. With [face] only surfaces that face that way
     * more than [facing] count (to find the floor under a body, or a wall beside it).
     */
    fun nearest(x: Double, y: Double, z: Double, r: Double, out: Touch, w: Work, face: V3? = null, facing: Double = 0.0): Boolean {
        out.clear()
        var best = r
        // the ground: the triangles of the grid under the ball
        val g = terrain; val st = Terrain.STEP
        val i0 = floor((x - r - g.x0) / st).toInt().coerceIn(0, g.nx - 2); val i1 = floor((x + r - g.x0) / st).toInt().coerceIn(0, g.nx - 2)
        val j0 = floor((z - r - g.z0) / st).toInt().coerceIn(0, g.nz - 2); val j1 = floor((z + r - g.z0) / st).toInt().coerceIn(0, g.nz - 2)
        for (j in j0..j1) for (i in i0..i1) {
            val k = j * g.nx + i
            val h00 = g.h[k].toDouble(); val h10 = g.h[k + 1].toDouble(); val h01 = g.h[k + g.nx].toDouble(); val h11 = g.h[k + g.nx + 1].toDouble()
            if (y - max(max(h00, h10), max(h01, h11)) > best || min(min(h00, h10), min(h01, h11)) - y > best + 40) continue
            val ax = g.x0 + i * st; val az = g.z0 + j * st
            for (f in 0..1) {
                if (f == 0) closest(x, y, z, ax, h00, az, ax + st, h10, az, ax, h01, az + st, w.q) else closest(x, y, z, ax + st, h11, az + st, ax, h01, az + st, ax + st, h10, az, w.q)
                val dx = x - w.q.x; val dy = y - w.q.y; val dz = z - w.q.z; val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (!(d < best) || d < 1e-9) continue
                val nx = dx / d; val ny = dy / d; val nz = dz / d
                if (face != null && nx * face.x + ny * face.y + nz * face.z < facing) continue
                best = d; out.dist = d; out.n.set(nx, ny, nz); out.stuff = Stuff.LAND
            }
        }
        // the solids
        if (triangles > 0) for (b in cz(z - r)..cz(z + r)) for (a in cx(x - r)..cx(x + r)) {
            val c = b * gx + a
            for (e in start[c] until start[c + 1]) {
                val i = list[e]
                if (lo[i] - y > best || y - hi[i] > best) continue
                val o = i * 9
                closest(x, y, z, t[o].toDouble(), t[o + 1].toDouble(), t[o + 2].toDouble(), t[o + 3].toDouble(), t[o + 4].toDouble(), t[o + 5].toDouble(), t[o + 6].toDouble(), t[o + 7].toDouble(), t[o + 8].toDouble(), w.q)
                val dx = x - w.q.x; val dy = y - w.q.y; val dz = z - w.q.z; val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (!(d < best) || d < 1e-9) continue
                val nx = dx / d; val ny = dy / d; val nz = dz / d
                if (face != null && nx * face.x + ny * face.y + nz * face.z < facing) continue
                best = d; out.dist = d; out.n.set(nx, ny, nz); out.stuff = STUFF[kind[i].toInt()]
            }
        }
        return out.hit
    }

    /** The highest thing at (x, z): the ground, or a solid's surface over it (m). */
    fun top(x: Double, z: Double): Double {
        var best = terrain.height(x, z)
        if (triangles > 0) {
            val c = cz(z) * gx + cx(x)
            for (e in start[c] until start[c + 1]) {
                val o = list[e] * 9
                val ax = t[o].toDouble(); val az = t[o + 2].toDouble(); val bx = t[o + 3].toDouble(); val bz = t[o + 5].toDouble(); val qx = t[o + 6].toDouble(); val qz = t[o + 8].toDouble()
                val d = (bz - qz) * (ax - qx) + (qx - bx) * (az - qz); if (d < 1e-9 && d > -1e-9) continue
                val u = ((bz - qz) * (x - qx) + (qx - bx) * (z - qz)) / d; val v = ((qz - az) * (x - qx) + (ax - qx) * (z - qz)) / d
                if (u < 0 || v < 0 || u + v > 1) continue
                val y = u * t[o + 1] + v * t[o + 4] + (1 - u - v) * t[o + 7]; if (y > best) best = y
            }
        }
        return best
    }

    /** How far (0..1) a ball of radius [r] gets from a to b before it touches anything (for the camera's arm). */
    fun sweep(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, r: Double, out: Touch, w: Work): Double {
        val len = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az))
        if (len < 1e-6) return 1.0
        // sphere tracing: it may always go on by what is free round it
        var s = 0.0
        for (i in 0 until 48) {
            val k = s / len
            val x = ax + (bx - ax) * k; val y = ay + (by - ay) * k; val z = az + (bz - az) * k
            if (y < terrain.height(x, z) + r * 0.6) return max(0.0, (s - 0.25) / len)
            val free = if (nearest(x, y, z, r + 2.0, out, w)) out.dist - r else 2.0
            if (free <= 0.02) return max(0.0, (s - 0.05) / len)
            s += max(free, 0.06)
            if (s >= len) return 1.0
        }
        return min(1.0, s / len)
    }

    /** The nearest point of a triangle to (x, y, z) (Ericson). */
    private fun closest(x: Double, y: Double, z: Double, ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, cx: Double, cy: Double, cz: Double, o: V3) {
        val abx = bx - ax; val aby = by - ay; val abz = bz - az; val acx = cx - ax; val acy = cy - ay; val acz = cz - az
        val apx = x - ax; val apy = y - ay; val apz = z - az
        val d1 = abx * apx + aby * apy + abz * apz; val d2 = acx * apx + acy * apy + acz * apz
        if (d1 <= 0 && d2 <= 0) { o.set(ax, ay, az); return }
        val bpx = x - bx; val bpy = y - by; val bpz = z - bz
        val d3 = abx * bpx + aby * bpy + abz * bpz; val d4 = acx * bpx + acy * bpy + acz * bpz
        if (d3 >= 0 && d4 <= d3) { o.set(bx, by, bz); return }
        val vc = d1 * d4 - d3 * d2
        if (vc <= 0 && d1 >= 0 && d3 <= 0) { val v = d1 / (d1 - d3); o.set(ax + abx * v, ay + aby * v, az + abz * v); return }
        val cpx = x - cx; val cpy = y - cy; val cpz = z - cz
        val d5 = abx * cpx + aby * cpy + abz * cpz; val d6 = acx * cpx + acy * cpy + acz * cpz
        if (d6 >= 0 && d5 <= d6) { o.set(cx, cy, cz); return }
        val vb = d5 * d2 - d1 * d6
        if (vb <= 0 && d2 >= 0 && d6 <= 0) { val w = d2 / (d2 - d6); o.set(ax + acx * w, ay + acy * w, az + acz * w); return }
        val va = d3 * d6 - d5 * d4
        if (va <= 0 && d4 - d3 >= 0 && d5 - d6 >= 0) { val w = (d4 - d3) / ((d4 - d3) + (d5 - d6)); o.set(bx + (cx - bx) * w, by + (cy - by) * w, bz + (cz - bz) * w); return }
        val den = 1 / (va + vb + vc); val v = vb * den; val w = vc * den
        o.set(ax + abx * v + acx * w, ay + aby * v + acy * w, az + abz * v + acz * w)
    }
}
private val STUFF = Stuff.values()
