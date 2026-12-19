/*
 * Weave Racer - gl/WorldMeshes.kt
 * The shapes of the open world's features (sim/World.kt), built once per feature on the CPU: a ridge's rock with its tunnel (an outer
 * rugged hump and an inner arch swept along the tunnel, closed at both mouths), a canyon's two rock walls along its S, a lake's glass
 * tube along its bottom, and the water's disk. Each sits on the ground (groundHeight at every vertex). The rock is roughened with a
 * deterministic noise, so every ridge and wall is different and the light picks out its facets.
 *
 * Every surface's normals point out of the solid (or, for the tunnel and the canyon floor's side, into the open), and every triangle is
 * wound to face where its normals point: the lit shader flips the normal of a back face, so the winding must agree.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.sim.*
import kotlin.math.PI
import kotlin.math.abs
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

    /** A ridge: its rugged hump (out to RIDGE_HALF, up to RIDGE_H) with the tunnel's arch through it, and the two mouths' faces. */
    fun ridge(r: Ridge): MeshData {
        val b = B()
        val rx = r.dz; val rz = -r.dx              // to the right of the tunnel's way
        val stations = 33; val arcs = 18
        val outer = Array(stations) { IntArray(arcs + 1) }; val inner = Array(stations) { IntArray(arcs + 1) }
        val outerPt = Array(stations) { Array(arcs + 1) { DoubleArray(3) } }; val innerPt = Array(stations) { Array(arcs + 1) { DoubleArray(3) } }
        for (i in 0 until stations) {
            val u = -RIDGE_LEN / 2 + RIDGE_LEN * i / (stations - 1)
            val cx = r.x + r.dx * u; val cz = r.z + r.dz * u
            for (k in 0..arcs) {
                val th = PI * k / arcs
                val c = cos(th); val sn = sin(th)
                // the hump: wider and lower at the mouths' edges, rough everywhere
                val endK = 1 - 0.25 * (abs(u) / (RIDGE_LEN / 2)).pow(6)
                val lat = RIDGE_HALF * c * (1 + 0.07 * rock(cx, th * 9, cz))
                val ox = cx + rx * lat; val oz = cz + rz * lat
                val h = if (k == 0 || k == arcs) -0.6 else RIDGE_H * endK * sn.pow(0.7) * (1 + 0.14 * rock(ox, sn * 7, oz))
                val oy = groundHeight(ox, oz) + h
                outerPt[i][k] = doubleArrayOf(ox, oy, oz)
                // the arch: smoother
                val il = TUNNEL_HALF * c
                val ix = cx + rx * il; val iz = cz + rz * il
                val ih = if (k == 0 || k == arcs) -0.2 else TUNNEL_H * sn.pow(0.75) * (1 + 0.04 * rock(ix, sn * 5, iz))
                innerPt[i][k] = doubleArrayOf(ix, groundHeight(ix, iz) + ih, iz)
            }
        }
        // the hump's surface faces out (away from the tunnel's axis), the arch's faces in (towards it)
        for (i in 0 until stations) for (k in 0..arcs) {
            val o = outerPt[i][k]; val n = innerPt[i][k]
            val ax = r.x + r.dx * (-RIDGE_LEN / 2 + RIDGE_LEN * i / (stations - 1)); val az = r.z + r.dz * (-RIDGE_LEN / 2 + RIDGE_LEN * i / (stations - 1))
            val ay = groundHeight(ax, az) + 2.0
            outer[i][k] = b.v(o[0], o[1], o[2], o[0] - ax, o[1] - ay, o[2] - az)
            inner[i][k] = b.v(n[0], n[1], n[2], ax - n[0], ay + 1.5 - n[1], az - n[2])
        }
        for (i in 0 until stations - 1) for (k in 0 until arcs) {
            b.quad(outer[i][k], outer[i + 1][k], outer[i + 1][k + 1], outer[i][k + 1])
            b.quad(inner[i][k], inner[i][k + 1], inner[i + 1][k + 1], inner[i + 1][k])
        }
        // the mouths: the rock between the hump and the arch, facing out along the tunnel
        for (end in intArrayOf(0, stations - 1)) {
            val sgn = if (end == 0) -1.0 else 1.0
            val o = IntArray(arcs + 1); val n = IntArray(arcs + 1)
            for (k in 0..arcs) {
                val a = outerPt[end][k]; val c = innerPt[end][k]
                o[k] = b.v(a[0], a[1], a[2], r.dx * sgn, 0.0, r.dz * sgn)
                n[k] = b.v(c[0], c[1], c[2], r.dx * sgn, 0.0, r.dz * sgn)
            }
            for (k in 0 until arcs) b.quad(o[k], o[k + 1], n[k + 1], n[k])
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

    /** A lake's glass tube: a cylinder of TUBE_R round its way, its axis 3 m over the ground under it (on the lake's bottom). */
    fun tube(k: Lake): MeshData {
        val b = B()
        val n = (k.tubeLen / 2.5).toInt() + 1; val seg = 20
        val rx = k.dz; val rz = -k.dx
        val ring = Array(n) { IntArray(seg + 1) }
        for (i in 0 until n) {
            val u = k.tubeLen * i / (n - 1)
            val ax = k.ax + k.dx * u; val az = k.az + k.dz * u
            val ay = groundHeight(ax, az) + 3.0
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
            out += doubleArrayOf(ax, groundHeight(ax, az) + 3.0, az)
            u += 6.0
        }
        return out
    }

}
