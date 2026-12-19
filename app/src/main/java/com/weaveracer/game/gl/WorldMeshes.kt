/*
 * Weave Racer - gl/WorldMeshes.kt
 * The shapes of the open world's features (sim/World.kt), built once per feature on the CPU: a hill with its way through it (1.5.0: the
 * ridge's, and the two the lake's glass tube starts and ends in: a long smooth skin with a gentle foot, a cutting leading to each portal
 * with its two walls, the arch of the way, and the mouths' faces), a canyon's two rock walls along its S, a lake's glass tube along its
 * bottom, and the water's disk. Each sits on the ground (groundHeight at every vertex). The rock is roughened with a deterministic noise
 * (only above 2 m: the foot is smooth, it is what the pod meets), so every hill and wall is different and the light picks out its facets.
 *
 * Every surface's normals point out of the solid (or, for the tunnel and the cutting's walls, into the open), and every triangle is
 * wound to face where its normals point: the lit shader flips the normal of a back face, so the winding must agree.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.sim.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin


object WorldGeo {
    /** A small builder: vertices with a direction their normal must face (towards [dirs]), quads and triangles. */
    private class B {
        val p = ArrayList<Float>(); val want = ArrayList<Float>(); val idx = ArrayList<Int>()
        fun v(x: Double, y: Double, z: Double, wx: Double, wy: Double, wz: Double): Int {
            p += x.toFloat(); p += y.toFloat(); p += z.toFloat(); want += wx.toFloat(); want += wy.toFloat(); want += wz.toFloat()
            return p.size / 3 - 1
        }
        fun tri(a: Int, b: Int, c: Int) { idx += a; idx += b; idx += c }
        fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

        /** The mesh: smooth normals turned to their wanted side, and every triangle wound to face that side. */
        fun build(): MeshData {
            val pos = p.toFloatArray()
            val ix = idx.toIntArray()
            val n = pos.size / 3
            // the winding: each triangle faces the average wanted direction of its corners
            var t = 0
            while (t < ix.size) {
                val a = ix[t]; val b = ix[t + 1]; val c = ix[t + 2]
                val ux = pos[b * 3] - pos[a * 3]; val uy = pos[b * 3 + 1] - pos[a * 3 + 1]; val uz = pos[b * 3 + 2] - pos[a * 3 + 2]
                val vx = pos[c * 3] - pos[a * 3]; val vy = pos[c * 3 + 1] - pos[a * 3 + 1]; val vz = pos[c * 3 + 2] - pos[a * 3 + 2]
                val gx = uy * vz - uz * vy; val gy = uz * vx - ux * vz; val gz = ux * vy - uy * vx
                var wx = 0f; var wy = 0f; var wz = 0f
                for (k in intArrayOf(a, b, c)) { wx += want[k * 3]; wy += want[k * 3 + 1]; wz += want[k * 3 + 2] }
                if (gx * wx + gy * wy + gz * wz < 0) { ix[t + 1] = c; ix[t + 2] = b }
                t += 3
            }
            val d = MeshData(pos, FloatArray(n * 2), ShortArray(ix.size) { ix[it].toShort() })
            d.computeNormals()
            // and the smooth normals on their wanted side (a seam between surfaces can average to a wrong one)
            for (k in 0 until n) {
                val dot = d.nor[k * 3] * want[k * 3] + d.nor[k * 3 + 1] * want[k * 3 + 1] + d.nor[k * 3 + 2] * want[k * 3 + 2]
                if (dot < 0) { d.nor[k * 3] = -d.nor[k * 3]; d.nor[k * 3 + 1] = -d.nor[k * 3 + 1]; d.nor[k * 3 + 2] = -d.nor[k * 3 + 2] }
            }
            return d
        }
    }

    /** Rock noise: a few sines of the world position, -1..1 (the same rock from every side, on every phone). */
    private fun rock(x: Double, y: Double, z: Double): Double =
        (sin(x * 0.31 + y * 0.17) * cos(z * 0.27 - y * 0.21) * 0.6 + sin(x * 0.83 - z * 0.71 + y * 0.5) * 0.3 + sin((x + z) * 1.9 + y * 1.3) * 0.1)

    /** The height of a hill's skin at (x, z) = local (u, l): the plain + its rise (rough only above 2 m), or under the plain where it ends. */
    fun skinY(h: Hill, u: Double, l: Double, x: Double, z: Double): Double {
        val r = h.rise(u, l)
        if (r <= 0.0) return groundHeight(x, z) - 0.6
        val k = ((r - 2.0) / 6.0).coerceIn(0.0, 1.0)
        val rough = 1.0 + 0.14 * rock(x, r * 0.5, z) * (k * k * (3 - 2 * k))
        return groundHeight(x, z) + r * rough + 0.1
    }

    /**
     * A hill with its way: rows along it (a row at each mouth), columns across (left foot .. the way's edge, three over the way, the way's
     * edge .. right foot). The skin covers the whole way where it is roofed and is cut out of it over the cutting, whose walls go down the
     * way's two edges; the arch lines the roofed part and the mouths' faces join it to the skin.
     */
    fun hill(h: Hill): MeshData {
        val b = B()
        val rx = h.dz; val rz = -h.dx              // across: the way's right
        val us = ArrayList<Double>()
        val nc = ceil(h.cut / 4.0).toInt().coerceAtLeast(1)
        val nr = ceil(2 * h.half / 4.0).toInt().coerceAtLeast(1)
        for (i in 0..nc) us += -h.reach + h.cut * i / nc            // -reach .. -half
        for (i in 1..nr) us += -h.half + 2 * h.half * i / nr        // (-half .. half]
        for (i in 1..nc) us += h.half + h.cut * i / nc              // (half .. reach]
        val n = us.size
        fun roofed(u: Double) = abs(u) <= h.half + 1e-9
        val q = doubleArrayOf(0.0, 0.05, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.96, 1.0)   // from the way's edge out to the foot
        val nq = q.size
        val cols = nq + 3 + nq
        // the skin
        val g = Array(n) { IntArray(cols) { -1 } }
        for (i in 0 until n) {
            val u = us[i]; val w = h.widthAt(u)
            for (j in 0 until cols) {
                if (j >= nq && j < nq + 3 && !roofed(u)) continue
                val l = when {
                    j < nq -> -(h.way + (w - h.way) * q[nq - 1 - j])
                    j < nq + 3 -> (j - nq - 1) * h.way / 2
                    else -> h.way + (w - h.way) * q[j - nq - 3]
                }
                val px = h.x + h.dx * u + rx * l; val pz = h.z + h.dz * u + rz * l
                g[i][j] = b.v(px, skinY(h, u, l, px, pz), pz, 0.0, 1.0, 0.0)
            }
        }
        for (i in 0 until n - 1) {
            val both = roofed(us[i]) && roofed(us[i + 1])
            for (j in 0 until cols - 1) {
                if (j >= nq - 1 && j <= nq + 2 && !both) continue          // over the cutting there is no skin across the way
                b.quad(g[i][j], g[i + 1][j], g[i + 1][j + 1], g[i][j + 1])
            }
        }
        // the cutting's walls: down the way's two edges, facing into the way
        for (i in 0 until n - 1) {
            if (!(us[i + 1] <= -h.half + 1e-9 || us[i] >= h.half - 1e-9)) continue
            for (s in intArrayOf(-1, 1)) {
                val wantX = -s * rx; val wantZ = -s * rz
                val vs = IntArray(4)
                for (k in 0..1) {
                    val u = us[i + k]; val l = s * h.way
                    val px = h.x + h.dx * u + rx * l; val pz = h.z + h.dz * u + rz * l
                    vs[k * 2] = b.v(px, skinY(h, u, l, px, pz), pz, wantX, 0.0, wantZ)
                    vs[k * 2 + 1] = b.v(px, groundHeight(px, pz) - 0.6, pz, wantX, 0.0, wantZ)
                }
                b.quad(vs[0], vs[1], vs[3], vs[2])
            }
        }
        // the arch of the roofed part (its face looks in, towards the way's axis) and the mouths' faces (looking out along the way)
        val arcs = 18
        fun arch(u: Double, k: Int): DoubleArray {
            val th = PI * k / arcs
            val l = h.way * cos(th)
            val px = h.x + h.dx * u + rx * l; val pz = h.z + h.dz * u + rz * l
            val sn = sin(th)
            val ih = if (k == 0 || k == arcs) -0.2 else h.arch * sn.pow(0.75) * (1 + 0.04 * rock(px, sn * 5, pz))
            return doubleArrayOf(px, groundHeight(px, pz) + ih, pz)
        }
        val roofRows = (0 until n).filter { roofed(us[it]) }
        val ring = HashMap<Int, IntArray>()
        for (i in roofRows) {
            val u = us[i]
            val ax = h.x + h.dx * u; val az = h.z + h.dz * u
            val ay = groundHeight(ax, az) + 3.5
            ring[i] = IntArray(arcs + 1) { k -> val p = arch(u, k); b.v(p[0], p[1], p[2], ax - p[0], ay - p[1], az - p[2]) }
        }
        for (a in 0 until roofRows.size - 1) {
            val r0 = ring[roofRows[a]]!!; val r1 = ring[roofRows[a + 1]]!!
            for (k in 0 until arcs) b.quad(r0[k], r0[k + 1], r1[k + 1], r1[k])
        }
        for (end in 0..1) {
            val i = if (end == 0) roofRows.first() else roofRows.last()
            val sgn = if (end == 0) -1.0 else 1.0
            val u = us[i]
            val o = IntArray(arcs + 1); val m = IntArray(arcs + 1)
            for (k in 0..arcs) {
                val l = h.way * cos(PI * k / arcs)
                val px = h.x + h.dx * u + rx * l; val pz = h.z + h.dz * u + rz * l
                o[k] = b.v(px, skinY(h, u, l, px, pz), pz, h.dx * sgn, 0.0, h.dz * sgn)
                val p = arch(u, k)
                m[k] = b.v(p[0], p[1], p[2], h.dx * sgn, 0.0, h.dz * sgn)
            }
            for (k in 0 until arcs) b.quad(o[k], o[k + 1], m[k + 1], m[k])
        }
        return b.build()
    }

    /** A canyon's two walls: each a rough rock band (its inner face steep, its top uneven, its outer side falling to the ground). */
    fun canyon(c: Canyon): MeshData {
        val b = B()
        val rx = c.dz; val rz = -c.dx
        val stations = 53
        // the cross-section (m out from the floor's middle, m up), from the floor up the inner face, over the top, down the outside
        val prof = arrayOf(0.0 to -0.6, 0.3 to 4.0, 0.0 to 8.5, 0.6 to 13.0, 1.4 to 1.0, 4.5 to 1.06, CANYON_WALL - 2.5 to 0.96, CANYON_WALL to 0.55, CANYON_WALL + 3.5 to -0.6)
        for (side in intArrayOf(-1, 1)) {
            val grid = Array(stations) { IntArray(prof.size) }
            val mid = Array(stations) { DoubleArray(3) }
            val pts = Array(stations) { Array(prof.size) { DoubleArray(3) } }
            for (i in 0 until stations) {
                val u = -CANYON_LEN / 2 + CANYON_LEN * i / (stations - 1)
                val off = c.offset(u)
                val endK = 1 - (abs(u) / (CANYON_LEN / 2)).pow(8)
                for ((k, pr) in prof.withIndex()) {
                    val (o, hRaw) = pr
                    val lat = off + side * (CANYON_HALF + o)
                    val bx = c.x + c.dx * u + rx * lat; val bz = c.z + c.dz * u + rz * lat
                    // heights: the profile's own for the face, the wall's height (with its roughness) for the top
                    val h = when {
                        hRaw < 0 -> hRaw
                        hRaw <= 1.2 && k in 4..7 -> CANYON_H * hRaw * endK * (1 + 0.12 * rock(bx, 3.0, bz))
                        else -> hRaw * endK
                    }
                    val jitter = 0.7 * rock(bx * 1.3, h * 0.7, bz * 1.3)
                    val x = bx + rx * side * jitter; val z = bz + rz * side * jitter
                    pts[i][k] = doubleArrayOf(x, groundHeight(bx, bz) + h, z)
                }
                // the inside of the wall's section (for the normals' side)
                val ml = off + side * (CANYON_HALF + CANYON_WALL * 0.5)
                val mx = c.x + c.dx * u + rx * ml; val mz = c.z + c.dz * u + rz * ml
                mid[i] = doubleArrayOf(mx, groundHeight(mx, mz) + CANYON_H * 0.4 * endK, mz)
            }
            for (i in 0 until stations) for (k in prof.indices) {
                val p = pts[i][k]; val m = mid[i]
                grid[i][k] = b.v(p[0], p[1], p[2], p[0] - m[0], p[1] - m[1], p[2] - m[2])
            }
            for (i in 0 until stations - 1) for (k in 0 until prof.size - 1) b.quad(grid[i][k], grid[i + 1][k], grid[i + 1][k + 1], grid[i][k + 1])
            // the two ends: a fan from the section's inside
            for (end in intArrayOf(0, stations - 1)) {
                val sgn = if (end == 0) -1.0 else 1.0
                val m = mid[end]
                val centre = b.v(m[0], m[1], m[2], c.dx * sgn, 0.0, c.dz * sgn)
                val ring = IntArray(prof.size) { k -> val p = pts[end][k]; b.v(p[0], p[1], p[2], c.dx * sgn, 0.0, c.dz * sgn) }
                for (k in 0 until prof.size - 1) b.tri(centre, ring[k], ring[k + 1])
                b.tri(centre, ring[prof.size - 1], ring[0])
            }
        }
        return b.build()
    }

    /** A lake's glass tube: a cylinder of TUBE_R round its way, its axis TUBE_AXIS over the ground under it: half buried in the lake's bottom. */
    fun tube(k: Lake): MeshData {
        val b = B()
        val n = (k.tubeLen / 2.5).toInt() + 1; val seg = 20
        val rx = k.dz; val rz = -k.dx
        val ring = Array(n) { IntArray(seg + 1) }
        for (i in 0 until n) {
            val u = k.tubeLen * i / (n - 1)
            val ax = k.ax + k.dx * u; val az = k.az + k.dz * u
            val ay = groundHeight(ax, az) + TUBE_AXIS
            for (j in 0..seg) {
                val a = 2 * PI * j / seg
                val l = cos(a) * TUBE_R; val h = sin(a) * TUBE_R
                val x = ax + rx * l; val z = az + rz * l
                ring[i][j] = b.v(x, ay + h, z, x - ax, h, z - az)
            }
        }
        for (i in 0 until n - 1) for (j in 0 until seg) b.quad(ring[i][j], ring[i + 1][j], ring[i + 1][j + 1], ring[i][j + 1])
        return b.build()
    }

    /** The water: a flat disk of radius 1 at height 0, facing up (scaled to a lake's radius, placed at its level). */
    fun disk(): MeshData {
        val b = B()
        val seg = 48
        val c = b.v(0.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        val rim = IntArray(seg) { j -> val a = 2 * PI * j / seg; b.v(cos(a), 0.0, sin(a), 0.0, 1.0, 0.0) }
        for (j in 0 until seg) b.tri(c, rim[j], rim[(j + 1) % seg])
        return b.build()
    }

    /** The places of the tube's rings (every 6 m): axis point and height. */
    fun tubeRings(k: Lake): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var u = 3.0
        while (u < k.tubeLen - 2) {
            val ax = k.ax + k.dx * u; val az = k.az + k.dz * u
            out += doubleArrayOf(ax, groundHeight(ax, az) + TUBE_AXIS, az)
            u += 6.0
        }
        return out
    }

}
