/*
 * Weave Racer - gl/Meshes.kt
 * The geometry of the forest and its things: trees (trunk, forks, lobed crowns, shadow bodies), ground tiles, spheres,
 * gates, relics; built once on the CPU (MeshesTest).
 */
package com.weaveracer.game.gl

import android.opengl.GLES30 as GL
import com.weaveracer.game.sim.hash
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class MeshData(val pos: FloatArray, val uv: FloatArray, val idx: ShortArray) {
    var nor: FloatArray = FloatArray(pos.size)
    val vertexCount get() = pos.size / 3

    fun computeNormals() {
        nor = FloatArray(pos.size)
        var i = 0
        while (i < idx.size) {
            val a = idx[i].toInt() and 0xFFFF; val b = idx[i + 1].toInt() and 0xFFFF; val c = idx[i + 2].toInt() and 0xFFFF
            val ux = pos[b * 3] - pos[a * 3]; val uy = pos[b * 3 + 1] - pos[a * 3 + 1]; val uz = pos[b * 3 + 2] - pos[a * 3 + 2]
            val vx = pos[c * 3] - pos[a * 3]; val vy = pos[c * 3 + 1] - pos[a * 3 + 1]; val vz = pos[c * 3 + 2] - pos[a * 3 + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            for (k in intArrayOf(a, b, c)) { nor[k * 3] += nx; nor[k * 3 + 1] += ny; nor[k * 3 + 2] += nz }
            i += 3
        }
        for (k in 0 until vertexCount) {
            val l = sqrt(nor[k * 3] * nor[k * 3] + nor[k * 3 + 1] * nor[k * 3 + 1] + nor[k * 3 + 2] * nor[k * 3 + 2])
            if (l > 1e-8f) { nor[k * 3] /= l; nor[k * 3 + 1] /= l; nor[k * 3 + 2] /= l }
        }
    }

    /** Per-face normals for a triangle soup (what three.js computes for non-indexed geometry): a faceted look. */
    fun computeFlatNormals() {
        nor = FloatArray(pos.size)
        var i = 0
        while (i + 2 < vertexCount) {
            val a = i * 3; val b = (i + 1) * 3; val c = (i + 2) * 3
            // (C - B) x (A - B), the same expression as three.js's computeVertexNormals().
            val cbx = pos[c] - pos[b]; val cby = pos[c + 1] - pos[b + 1]; val cbz = pos[c + 2] - pos[b + 2]
            val abx = pos[a] - pos[b]; val aby = pos[a + 1] - pos[b + 1]; val abz = pos[a + 2] - pos[b + 2]
            var nx = cby * abz - cbz * aby; var ny = cbz * abx - cbx * abz; var nz = cbx * aby - cby * abx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 1e-12f) { nx /= l; ny /= l; nz /= l }
            for (k in intArrayOf(a, b, c)) { nor[k] = nx; nor[k + 1] = ny; nor[k + 2] = nz }
            i += 3
        }
    }

    fun forEachVertex(f: (i: Int, p: FloatArray) -> Unit) {
        val p = FloatArray(3)
        for (i in 0 until vertexCount) {
            p[0] = pos[i * 3]; p[1] = pos[i * 3 + 1]; p[2] = pos[i * 3 + 2]
            f(i, p)
            pos[i * 3] = p[0]; pos[i * 3 + 1] = p[1]; pos[i * 3 + 2] = p[2]
        }
    }
}

object Geo {
    /** Open-ended cylinder like THREE.CylinderGeometry (no caps), y from +h/2 (top) to -h/2. */
    fun cylinder(rTop: Float, rBottom: Float, h: Float, radial: Int, hseg: Int): MeshData {
        val verts = (radial + 1) * (hseg + 1)
        val pos = FloatArray(verts * 3); val uv = FloatArray(verts * 2)
        var n = 0
        for (iy in 0..hseg) {
            val v = iy.toFloat() / hseg
            val r = v * (rBottom - rTop) + rTop
            for (ix in 0..radial) {
                val u = ix.toFloat() / radial
                val th = u * 2f * PI.toFloat()
                pos[n * 3] = r * sin(th); pos[n * 3 + 1] = -v * h + h / 2; pos[n * 3 + 2] = r * cos(th)
                uv[n * 2] = u; uv[n * 2 + 1] = 1 - v
                n++
            }
        }
        val idx = ArrayList<Short>()
        for (iy in 0 until hseg) for (ix in 0 until radial) {
            val a = iy * (radial + 1) + ix; val b = (iy + 1) * (radial + 1) + ix
            val c = (iy + 1) * (radial + 1) + ix + 1; val d = iy * (radial + 1) + ix + 1
            idx += a.toShort(); idx += b.toShort(); idx += d.toShort()
            idx += b.toShort(); idx += c.toShort(); idx += d.toShort()
        }
        return MeshData(pos, uv, idx.toShortArray()).also { it.computeNormals() }
    }

    fun icosphere(subdivisions: Int): MeshData {
        val t = (1f + sqrt(5f)) / 2f
        val v = arrayListOf(
            floatArrayOf(-1f, t, 0f), floatArrayOf(1f, t, 0f), floatArrayOf(-1f, -t, 0f), floatArrayOf(1f, -t, 0f),
            floatArrayOf(0f, -1f, t), floatArrayOf(0f, 1f, t), floatArrayOf(0f, -1f, -t), floatArrayOf(0f, 1f, -t),
            floatArrayOf(t, 0f, -1f), floatArrayOf(t, 0f, 1f), floatArrayOf(-t, 0f, -1f), floatArrayOf(-t, 0f, 1f),
        )
        for (p in v) { val l = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]); p[0] /= l; p[1] /= l; p[2] /= l }
        var f = arrayListOf(
            intArrayOf(0, 11, 5), intArrayOf(0, 5, 1), intArrayOf(0, 1, 7), intArrayOf(0, 7, 10), intArrayOf(0, 10, 11),
            intArrayOf(1, 5, 9), intArrayOf(5, 11, 4), intArrayOf(11, 10, 2), intArrayOf(10, 7, 6), intArrayOf(7, 1, 8),
            intArrayOf(3, 9, 4), intArrayOf(3, 4, 2), intArrayOf(3, 2, 6), intArrayOf(3, 6, 8), intArrayOf(3, 8, 9),
            intArrayOf(4, 9, 5), intArrayOf(2, 4, 11), intArrayOf(6, 2, 10), intArrayOf(8, 6, 7), intArrayOf(9, 8, 1),
        )
        repeat(subdivisions) {
            val cache = HashMap<Long, Int>()
            fun mid(a: Int, b: Int): Int {
                val key = (minOf(a, b).toLong() shl 32) or maxOf(a, b).toLong()
                return cache.getOrPut(key) {
                    val p = floatArrayOf((v[a][0] + v[b][0]) / 2, (v[a][1] + v[b][1]) / 2, (v[a][2] + v[b][2]) / 2)
                    val l = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]); p[0] /= l; p[1] /= l; p[2] /= l
                    v += p; v.size - 1
                }
            }
            val next = ArrayList<IntArray>()
            for (tri in f) {
                val a = mid(tri[0], tri[1]); val b = mid(tri[1], tri[2]); val c = mid(tri[2], tri[0])
                next += intArrayOf(tri[0], a, c); next += intArrayOf(tri[1], b, a); next += intArrayOf(tri[2], c, b); next += intArrayOf(a, b, c)
            }
            f = next
        }
        val pos = FloatArray(v.size * 3); val uv = FloatArray(v.size * 2)
        for (i in v.indices) {
            pos[i * 3] = v[i][0]; pos[i * 3 + 1] = v[i][1]; pos[i * 3 + 2] = v[i][2]
            uv[i * 2] = 0.5f + atan2(v[i][2], v[i][0]) / (2f * PI.toFloat()); uv[i * 2 + 1] = 0.5f - v[i][1] / 2f
        }
        val idx = ShortArray(f.size * 3) { f[it / 3][it % 3].toShort() }
        return MeshData(pos, uv, idx).also { it.computeNormals() }
    }

    /**
     * THREE.IcosahedronGeometry(1, detail): an unindexed triangle soup in three.js's exact vertex order, so that
     * the per-vertex displacement below (which is keyed by vertex index) tears and bumps it the same way. Call
     * [MeshData.computeFlatNormals] once it is displaced.
     */
    fun polyhedron(detail: Int): MeshData {
        val t = (1f + sqrt(5f)) / 2f
        val vs = floatArrayOf(
            -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t, 0f,
            0f, -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t,
            t, 0f, -1f, t, 0f, 1f, -t, 0f, -1f, -t, 0f, 1f,
        )
        val ix = intArrayOf(
            0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11, 1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9, 4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
        )
        val cols = detail + 1
        val out = ArrayList<Float>()
        fun lerp(a: FloatArray, b: FloatArray, k: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * k }
        fun push(v: FloatArray) {
            val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            out += v[0] / l; out += v[1] / l; out += v[2] / l
        }
        for (f in 0 until ix.size / 3) {
            val a = FloatArray(3) { vs[ix[f * 3] * 3 + it] }
            val b = FloatArray(3) { vs[ix[f * 3 + 1] * 3 + it] }
            val c = FloatArray(3) { vs[ix[f * 3 + 2] * 3 + it] }
            val v = Array(cols + 1) { i -> Array(cols - i + 1) { FloatArray(3) } }
            for (i in 0..cols) {
                val aj = lerp(a, c, i.toFloat() / cols)
                val bj = lerp(b, c, i.toFloat() / cols)
                val rows = cols - i
                for (j in 0..rows) v[i][j] = if (j == 0 && i == cols) aj else lerp(aj, bj, j.toFloat() / rows)
            }
            for (i in 0 until cols) {
                for (j in 0 until 2 * (cols - i) - 1) {
                    val k = j / 2
                    if (j % 2 == 0) { push(v[i][k + 1]); push(v[i + 1][k]); push(v[i][k]) }
                    else { push(v[i][k + 1]); push(v[i + 1][k + 1]); push(v[i + 1][k]) }
                }
            }
        }
        val pos = out.toFloatArray()
        val n = pos.size / 3
        return MeshData(pos, FloatArray(n * 2), ShortArray(n) { it.toShort() })
    }

    fun box(w: Float, h: Float, d: Float): MeshData {
        val hx = w / 2; val hy = h / 2; val hz = d / 2
        val faces = arrayOf(
            floatArrayOf(1f, 0f, 0f, hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz),
            floatArrayOf(-1f, 0f, 0f, -hx, -hy, -hz, -hx, -hy, hz, -hx, hy, hz, -hx, hy, -hz),
            floatArrayOf(0f, 1f, 0f, -hx, hy, hz, hx, hy, hz, hx, hy, -hz, -hx, hy, -hz),
            floatArrayOf(0f, -1f, 0f, -hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz, -hx, -hy, hz),
            floatArrayOf(0f, 0f, 1f, -hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz),
            floatArrayOf(0f, 0f, -1f, hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz),
        )
        val pos = FloatArray(24 * 3); val uv = FloatArray(24 * 2); val idx = ShortArray(36)
        val corner = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f))
        for (fi in 0..5) {
            val fc = faces[fi]
            for (k in 0..3) {
                val vi = fi * 4 + k
                pos[vi * 3] = fc[3 + k * 3]; pos[vi * 3 + 1] = fc[4 + k * 3]; pos[vi * 3 + 2] = fc[5 + k * 3]
                uv[vi * 2] = corner[k][0]; uv[vi * 2 + 1] = corner[k][1]
            }
            val b = fi * 4
            val tri = shortArrayOf(b.toShort(), (b + 1).toShort(), (b + 2).toShort(), b.toShort(), (b + 2).toShort(), (b + 3).toShort())
            tri.copyInto(idx, fi * 6)
        }
        return MeshData(pos, uv, idx).also { it.computeNormals() }
    }

    /** Horizontal unit square in the XZ plane (contact shadows). */
    fun flatQuad(): MeshData {
        val pos = floatArrayOf(-.5f, 0f, -.5f, .5f, 0f, -.5f, .5f, 0f, .5f, -.5f, 0f, .5f)
        val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        return MeshData(pos, uv, shortArrayOf(0, 2, 1, 0, 3, 2)).also { it.computeNormals() }
    }


    /** Unit square in the XY plane facing +Z (accretion veils, gate veils). */
    fun quadXY(): MeshData {
        val pos = floatArrayOf(-.5f, -.5f, 0f, .5f, -.5f, 0f, .5f, .5f, 0f, -.5f, .5f, 0f)
        val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        return MeshData(pos, uv, shortArrayOf(0, 1, 2, 0, 2, 3)).also { it.computeNormals() }
    }

    /** THREE.TorusGeometry: ring of radius R in the XY plane with tube radius r. */
    fun torus(R: Float, r: Float, radial: Int, tubular: Int): MeshData {
        val verts = (radial + 1) * (tubular + 1)
        val pos = FloatArray(verts * 3); val uv = FloatArray(verts * 2)
        var n = 0
        for (j in 0..radial) for (i in 0..tubular) {
            val u = i.toFloat() / tubular * 2f * PI.toFloat()
            val v = j.toFloat() / radial * 2f * PI.toFloat()
            pos[n * 3] = (R + r * cos(v)) * cos(u); pos[n * 3 + 1] = (R + r * cos(v)) * sin(u); pos[n * 3 + 2] = r * sin(v)
            uv[n * 2] = i.toFloat() / tubular; uv[n * 2 + 1] = j.toFloat() / radial
            n++
        }
        val idx = ArrayList<Short>()
        for (j in 1..radial) for (i in 1..tubular) {
            val a = (tubular + 1) * j + i - 1; val b = (tubular + 1) * (j - 1) + i - 1
            val c = (tubular + 1) * (j - 1) + i; val d = (tubular + 1) * j + i
            idx += a.toShort(); idx += b.toShort(); idx += d.toShort()
            idx += b.toShort(); idx += c.toShort(); idx += d.toShort()
        }
        return MeshData(pos, uv, idx.toShortArray()).also { it.computeNormals() }
    }

    // ---- the forest's own shapes (ported from ForestRunner.tsx) ------------------------------

    /** Gnarled trunk: knots, irregular section, gentle wander, buttressed root flare. */
    fun trunk(): MeshData {
        val g = cylinder(.27f, .4f, 22f, 16, 32)
        g.forEachVertex { _, p ->
            val y = p[1]
            val a = atan2(p[2], p[0])
            val knot = Math.pow(max(0.0, (sin(a * 3 + y * 1.7) * sin(y * 2.3 + a)).toDouble()), 4.0).toFloat() * .16f
            val swell = 1 + sin(a * 5 + y * .9f) * .07f + sin(a * 9 - y * .4f) * .035f + sin(a * 2 + y * .23f) * .06f + knot
            val foot = max(0f, 1 - (y + 11) / 2.6f)
            val root = 1 + foot * foot * (.75f + max(0f, cos(a * 5 + .4f)) * 1.3f)
            val wx = sin(y * .3f) * .09f + sin(y * .71f + 1.3f) * .05f
            val wz = cos(y * .26f + .7f) * .08f
            p[0] = p[0] * swell * root + wx; p[2] = p[2] * swell * root + wz; p[1] = y + 11f
        }
        g.computeNormals()
        return g
    }

    /** Surface root: lies along +x, tapers and dives into the soil. */
    fun root(): MeshData {
        val g = cylinder(.025f, .16f, 2.4f, 7, 10)
        g.forEachVertex { _, p ->
            val y = p[1] + 1.2f; val t = y / 2.4f; val flat = 1 - t * .35f
            val nx = y; val ny = p[0] * .75f * flat - t * t * .45f + sin(t * 6) * .04f; val nz = p[2] + sin(t * 5.3f) * .12f * t
            p[0] = nx; p[1] = ny; p[2] = nz
        }
        g.computeNormals()
        return g
    }

    // ---- lifelike trees (Medium and High) ----

    /**
     * Builds the triangles for a swept tube whose rows each hold (radial + 1) vertices (the last repeats the first).
     * Rows run from the first to the last ring; winding is flipped automatically so the faces look outward, and the
     * normals along the seam are welded so the surface is truly round.
     */
    private fun finishTube(pos: FloatArray, uv: FloatArray, rows: Int, radial: Int, centers: FloatArray): MeshData {
        val idx = ShortArray((rows - 1) * radial * 6)
        var k = 0
        for (iy in 0 until rows - 1) for (ix in 0 until radial) {
            val a = iy * (radial + 1) + ix; val b = (iy + 1) * (radial + 1) + ix
            val c = (iy + 1) * (radial + 1) + ix + 1; val d = iy * (radial + 1) + ix + 1
            idx[k++] = a.toShort(); idx[k++] = b.toShort(); idx[k++] = d.toShort()
            idx[k++] = b.toShort(); idx[k++] = c.toShort(); idx[k++] = d.toShort()
        }
        val m = MeshData(pos, uv, idx)
        m.computeNormals()
        var outward = 0f
        for (row in 0 until rows) for (ix in 0 until radial) {
            val v = row * (radial + 1) + ix
            outward += m.nor[v * 3] * (pos[v * 3] - centers[row * 3]) + m.nor[v * 3 + 1] * (pos[v * 3 + 1] - centers[row * 3 + 1]) +
                m.nor[v * 3 + 2] * (pos[v * 3 + 2] - centers[row * 3 + 2])
        }
        if (outward < 0f) {
            var i = 0
            while (i < idx.size) { val t = idx[i + 1]; idx[i + 1] = idx[i + 2]; idx[i + 2] = t; i += 3 }
            m.computeNormals()
        }
        for (row in 0 until rows) {
            val a = row * (radial + 1); val b = a + radial
            var nx = m.nor[a * 3] + m.nor[b * 3]; var ny = m.nor[a * 3 + 1] + m.nor[b * 3 + 1]; var nz = m.nor[a * 3 + 2] + m.nor[b * 3 + 2]
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-8f)
            nx /= l; ny /= l; nz /= l
            m.nor[a * 3] = nx; m.nor[a * 3 + 1] = ny; m.nor[a * 3 + 2] = nz
            m.nor[b * 3] = nx; m.nor[b * 3 + 1] = ny; m.nor[b * 3 + 2] = nz
        }
        return m
    }

    /**
     * Builds a tapered, gently irregular tube along a 3D centreline. Used for roots, primary limbs
     * and secondary forks. Every limb starts inside its parent surface, so no detached/floating ends
     * are exposed when the tree is rendered translucently by the ghost power-up.
     */
    private fun sweptTube(points: List<FloatArray>, radii: FloatArray, radial: Int, verticalScale: Float = 1f): MeshData {
        require(points.size >= 2 && points.size == radii.size && radial >= 3)
        val rows = points.size
        val pos = FloatArray(rows * (radial + 1) * 3)
        val uv = FloatArray(rows * (radial + 1) * 2)
        val centers = FloatArray(rows * 3)
        var n = 0
        for (row in 0 until rows) {
            val p = points[row]
            val before = points[if (row == 0) 0 else row - 1]
            val after = points[if (row == rows - 1) rows - 1 else row + 1]
            var tx = after[0] - before[0]
            var ty = after[1] - before[1]
            var tz = after[2] - before[2]
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
            tx /= tl; ty /= tl; tz /= tl
            // Pick a stable reference axis so the tube frame cannot flip on near-vertical limbs.
            val refX = 0f
            val refY = if (abs(ty) > .88f) 0f else 1f
            val refZ = if (abs(ty) > .88f) 1f else 0f
            var ux = ty * refZ - tz * refY
            var uy = tz * refX - tx * refZ
            var uz = tx * refY - ty * refX
            val ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)
            ux /= ul; uy /= ul; uz /= ul
            val vx = ty * uz - tz * uy
            val vy = tz * ux - tx * uz
            val vz = tx * uy - ty * ux
            centers[row * 3] = p[0]; centers[row * 3 + 1] = p[1]; centers[row * 3 + 2] = p[2]
            for (side in 0..radial) {
                val a = side.toFloat() / radial * 2f * PI.toFloat()
                val wobble = 1f + sin(a * 3f + row * .73f) * .035f + sin(a * 5f - row * .41f) * .018f
                val r = radii[row] * wobble
                val ca = cos(a); val sa = sin(a)
                pos[n * 3] = p[0] + (ux * ca + vx * sa) * r
                pos[n * 3 + 1] = p[1] + (uy * ca + vy * sa) * r * verticalScale
                pos[n * 3 + 2] = p[2] + (uz * ca + vz * sa) * r
                uv[n * 2] = side.toFloat() / radial
                uv[n * 2 + 1] = row.toFloat() / (rows - 1)
                n++
            }
        }
        return finishTube(pos, uv, rows, radial, centers)
    }

    /**
     * Joins already transformed sub-meshes into one static mesh. Tree components are merged once when a
     * quality tier is built, not per frame. The resulting geometry remains suitable for GLES 3.0 instancing.
     */
    private fun mergeTreeParts(parts: List<Pair<MeshData, FloatArray>>): MeshData {
        val vertices = parts.sumOf { it.first.vertexCount }
        require(vertices <= 65535) { "Merged tree mesh exceeds GLES2/3 unsigned-short index range: $vertices" }
        val indexTotal = parts.sumOf { it.first.idx.size }
        val pos = FloatArray(vertices * 3)
        val uv = FloatArray(vertices * 2)
        val mergedNormals = FloatArray(vertices * 3)
        val idx = ShortArray(indexTotal)
        var vertexBase = 0
        var indexBase = 0
        for ((data, m) in parts) {
            val sx = kotlin.math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]).coerceAtLeast(1e-8f)
            val sy = kotlin.math.sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]).coerceAtLeast(1e-8f)
            val sz = kotlin.math.sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10]).coerceAtLeast(1e-8f)
            for (v in 0 until data.vertexCount) {
                val x = data.pos[v * 3]; val y = data.pos[v * 3 + 1]; val z = data.pos[v * 3 + 2]
                val d = (vertexBase + v) * 3
                pos[d] = m[0] * x + m[4] * y + m[8] * z + m[12]
                pos[d + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
                pos[d + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
                uv[(vertexBase + v) * 2] = data.uv[v * 2]
                uv[(vertexBase + v) * 2 + 1] = data.uv[v * 2 + 1]
                val nx = data.nor[v * 3] / sx; val ny = data.nor[v * 3 + 1] / sy; val nz = data.nor[v * 3 + 2] / sz
                var tx = m[0] / sx * nx + m[4] / sy * ny + m[8] / sz * nz
                var ty = m[1] / sx * nx + m[5] / sy * ny + m[9] / sz * nz
                var tz = m[2] / sx * nx + m[6] / sy * ny + m[10] / sz * nz
                val nl = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-8f)
                tx /= nl; ty /= nl; tz /= nl
                // Normals are packed after positions by Mesh; keep the merged normal data separately below.
                mergedNormals[(vertexBase + v) * 3] = tx
                mergedNormals[(vertexBase + v) * 3 + 1] = ty
                mergedNormals[(vertexBase + v) * 3 + 2] = tz
            }
            for (j in data.idx.indices) idx[indexBase + j] = ((data.idx[j].toInt() and 0xffff) + vertexBase).toShort()
            vertexBase += data.vertexCount
            indexBase += data.idx.size
        }
        return MeshData(pos, uv, idx).also { it.nor = mergedNormals }
    }

    // ---- one-surface trees ----
    // The trunk, its root flare and the limbs are ONE connected surface: a single grid of rings, in which each limb is
    // stitched into a hole of the trunk grid (the loop around the hole is shared with the limb's first ring). There are
    // no buried collars, no overlapping tubes and no normal seams between parts, and the normals are computed once.
    //
    // Finomhangolva a Tree Mesh Studio-ban (2026-11-23 14:25). Minden érték fajonként: 0 = oak, 1 = pine, 2 = ancient.
    // A fa-paraméterek egy az egyben megegyeznek a 3D előnézetben látott beállításokkal (TreeTuning.json).

    private val TREE_HEIGHT = doubleArrayOf(6.0,  6.0,  17.0)                    // Magasság
    private val TREE_HEIGHT_RAND = doubleArrayOf(3.0,  3.0,  0.0)                   // Magasság szórása
    private val TREE_TRUNK_SCALE = doubleArrayOf(1.5225,  0.8925,  1.365)                // Törzs vastagsága
    private val TREE_TRUNK_RADIUS = doubleArrayOf(0.27,  0.27,  0.28)              // Csúcs sugara
    private val TREE_TRUNK_TAPER = doubleArrayOf(0.13,  0.13,  0.12)               // Elvékonyodás felfelé
    private val TREE_FOOT_H = doubleArrayOf(1.7,  1.7,  3.2)                        // Tő kiszélesedés magassága
    private val TREE_FOOT_FLARE = doubleArrayOf(0.38,  0.38,  0.7)                 // Tő kiszélesedés mértéke
    private val TREE_LEAN = doubleArrayOf(0.008,  0.014,  0.012)                   // Dőlés
    private val TREE_SWAY_AMT = doubleArrayOf(1.0,  1.0,  0.45)                     // Középvonal hullámzása
    private val TREE_RIDGES = intArrayOf(7,  7,  7)                                   // Gyökerek száma
    private val TREE_ROOT_SIGMA = doubleArrayOf(0.21,  0.21,  0.1995)                 // Gyökerek vastagsága
    private val TREE_ROOT_H = doubleArrayOf(1.5,  0.6,  2.2)                       // Csatlakozás magassága
    private val TREE_ROOT_ANGLE = doubleArrayOf(90.0,  90.0,  30.0)                // Csatlakozási szög
    private val TREE_ROOT_LEN = doubleArrayOf(1.09,  4.24,  0.49)                   // Gyökerek hossza
    private val TREE_ROOT_LEN_MIN = doubleArrayOf(0.4,  0.06,  2.0)                 // Legrövidebb gyökér
    private val TREE_ROOT_LEN_RAND = doubleArrayOf(0.0,  0.04,  0.31)              // Hossz szórása
    private val TREE_ROOT_H_RAND = doubleArrayOf(0.6,  0.0,  0.0)                   // Csatlakozási magasság szórása
    private val TREE_ROOT_STEEP = doubleArrayOf(6.0,  0.95,  5.5)                  // Csúcsosság
    private val TREE_ROOT_STEEP_RAND = doubleArrayOf(3.0,  3.0,  0.6)               // Csúcsosság szórása
    private val TREE_ROOT_SPREAD = doubleArrayOf(0.7,  0.22,  0.4)                  // Elhelyezés szabálytalansága
    private val TREE_BOTTOM_CAP = intArrayOf(1,  1,  1)                               // Zárt alj
    private val TREE_LIMB_COUNT = intArrayOf(5,  6,  5)                               // Ágak száma
    private val TREE_LIMBS_PER_LEVEL = intArrayOf(2,  3,  2)                          // Ágak szintenként
    private val TREE_LIMB_START = doubleArrayOf(7.2,  5.0,  9.0)                  // Első ág magassága
    private val TREE_LIMB_SPACING = doubleArrayOf(1.42,  1.4,  1.5)                // Ágak távolsága
    private val TREE_LIMB_JITTER = doubleArrayOf(0.45,  0.42,  0.5)                // Ágmagasság szórása
    private val TREE_LEVEL_JITTER = doubleArrayOf(1.4,  1.4,  1.0)                  // Szintek szórása
    private val TREE_LIMB_LEN = doubleArrayOf(1.2,  0.8,  1.16)                   // Ágak hossza
    private val TREE_LIMB_LEN_BASE = doubleArrayOf(3.0,  4.1,  3.4)                 // Alap ághossz
    private val TREE_LIMB_LEN_SLOPE = doubleArrayOf(0.0,  -0.26,  -0.08)            // Hossz változása felfelé
    private val TREE_LIMB_LEN_RAND = doubleArrayOf(1.25,  0.0,  1.0)                // Ághossz szórása
    private val TREE_LIMB_THICK = doubleArrayOf(1.47,  0.8925,  1.344)                 // Ágak vastagsága
    private val TREE_LIMB_RISE = doubleArrayOf(-0.6,  -0.6,  0.2)                  // Emelkedés (legkisebb)
    private val TREE_LIMB_RISE_RAND = doubleArrayOf(2.4,  2.4,  2.2)                // Emelkedés szórása
    private val TREE_LIMB_BEND = doubleArrayOf(1.8,  1.8,  1.2)                     // Oldalirányú hajlás
    private val TREE_LIMB_CURL = doubleArrayOf(1.1,  1.1,  0.8)                     // Kanyargás
    private val TREE_LIMB_HOLE = doubleArrayOf(0.3,  0.3,  0.34)                    // Ágtő magassága
    private val TREE_LIMB_RINGS = intArrayOf(2,  2,  3)                               // Ág gyűrűi (simaság)
    private val TREE_FORK_COUNT = intArrayOf(0,  0,  2)                               // Mellékágak ágonként
    private val TREE_FORK_START = doubleArrayOf(0.5,  0.5,  0.5)                    // Elágazás helye
    private val TREE_FORK_SPREAD = doubleArrayOf(0.35,  0.35,  0.35)               // Elágazások szórása
    private val TREE_FORK_LEN = doubleArrayOf(0.45,  0.45,  0.5)                   // Mellékág hossza
    private val TREE_FORK_THICK = doubleArrayOf(0.6,  0.6,  0.6)                    // Mellékág vastagsága
    private val TREE_FORK_ANGLE = doubleArrayOf(0.9,  0.9,  0.9)                    // Elágazási szög
    private val TREE_FORK_RISE = doubleArrayOf(0.5,  0.5,  0.45)                    // Mellékág emelkedése
    private val TREE_FLUTE = doubleArrayOf(0.04,  0.04,  0.05)                     // Hosszanti barázdák
    private val TREE_SWELL = doubleArrayOf(1.0,  1.0,  0.9)                         // Kéreg duzzanata
    private val TREE_BURL = doubleArrayOf(1.0,  1.0,  0.8)                          // Göcs mérete
    private val TREE_BARK_REPEAT = intArrayOf(2,  1,  2)                              // Kéreg-ismétlés a törzs körül (a Shaders.kt-ban lévő táblával egyezzen)
    private const val TREE_BARK_PER_M = 0.65                                       // ismétlés / méter kerület: így az ágon is négyzetes a texel
    private val TREE_RADIAL = intArrayOf(3,  3,  4)                                   // Körbeosztás (gyökerenként)
    private val TREE_FLARE_TOP = doubleArrayOf(5.0,  5.0,  6.0)                     // Sűrű gyűrűk magassága
    private val TREE_MIN_SIDES = intArrayOf(12, 12, 12, 12)                            // Legkevesebb oldal
    private val TREE_FLARE_ROWS = intArrayOf(12, 9, 12, 12)                           // Törzstő sorai
    private const val FORK_HIDE_DEPTH = .35f       // a fork is dropped only when all of it is deeper than this share of a lobe's surface radius (the frames differ by the instances' scales)
    private const val TREE_GROUND = 1.1                                    // soil level in body space (the instance sits 1.1 m low)

    /** Growable vertex and index lists for a hand-built surface. */
    private class SurfaceBuilder {
        var pos = FloatArray(1536)
        var uv = FloatArray(1024)
        var n = 0
        var idx = ShortArray(2048)
        var ni = 0
        fun vertex(x: Double, y: Double, z: Double, u: Double, v: Double): Int {
            if (n * 3 + 3 > pos.size) { pos = pos.copyOf(pos.size * 2); uv = uv.copyOf(uv.size * 2) }
            pos[n * 3] = x.toFloat(); pos[n * 3 + 1] = y.toFloat(); pos[n * 3 + 2] = z.toFloat()
            uv[n * 2] = u.toFloat(); uv[n * 2 + 1] = v.toFloat()
            return n++
        }
        fun tri(a: Int, b: Int, c: Int) {
            if (ni + 3 > idx.size) idx = idx.copyOf(idx.size * 2)
            idx[ni++] = a.toShort(); idx[ni++] = b.toShort(); idx[ni++] = c.toShort()
        }
        fun x(i: Int) = pos[i * 3].toDouble()
        fun y(i: Int) = pos[i * 3 + 1].toDouble()
        fun z(i: Int) = pos[i * 3 + 2].toDouble()
    }

    private fun dist3(a: DoubleArray, b: DoubleArray): Double {
        val x = a[0] - b[0]; val y = a[1] - b[1]; val z = a[2] - b[2]
        return sqrt(x * x + y * y + z * z)
    }

    private fun wrapAngle(x: Double) = (((x + PI) % (2 * PI)) + 2 * PI) % (2 * PI) - PI

    /**
     * Everything that makes one tree body different from the next: the stem's sway and taper, the bark's swell and a burl,
     * and for every root its place, reach, height, steepness and width. Drawn from a hash of (species, shape), so each of
     * the shapes of a species is a different tree, always the same one for the same pair.
     */
    private class TreeShape(val sp: Int, shape: Int, n: Int) {
        private val seed = sp * 16 + shape
        fun r(salt: Int) = hash(seed, 0, salt)
        val k = TREE_RIDGES[sp]
        private val ph = DoubleArray(4) { r(300 + it) * 2 * PI }
        private val swayA = (.03 + r(304) * .09) * TREE_SWAY_AMT[sp]
        private val swayB = (.02 + r(305) * .05) * TREE_SWAY_AMT[sp]
        private val swayZ = (.03 + r(306) * .08) * TREE_SWAY_AMT[sp]
        private val swayC = .03 * TREE_SWAY_AMT[sp]
        private val swell = (.04 + r(307) * .07) * TREE_SWELL[sp]
        private val burlA = r(308) * 2 * PI
        private val burlY = 5 + r(309) * 10
        private val burlH = (.10 + r(310) * .15) * TREE_BURL[sp]
        private val taper = .9 + r(311) * .25
        val topY = TREE_HEIGHT[sp] + r(312) * TREE_HEIGHT_RAND[sp]
        // Roots are thin fins: each one sits on exactly one column of the ring grid (so it is a sharp ridge, not a blob).
        private val rootPhi = DoubleArray(k)
        init {
            val used = BooleanArray(n)
            for (i in 0 until k) {
                var c = (Math.round((i + (r(210 + i) - .5) * TREE_ROOT_SPREAD[sp]) * n / k) % n).toInt()
                if (c < 0) c += n
                while (used[c]) c = (c + 1) % n
                used[c] = true
                rootPhi[i] = c.toDouble() / n * 2 * PI
            }
        }
        private val rootReach = DoubleArray(k) {
            1.6 * TREE_ROOT_LEN[sp] * (TREE_ROOT_LEN_MIN[sp] + r(230 + it) * TREE_ROOT_LEN_RAND[sp])
        }
        // How high each buttress ridge climbs the trunk, and how concave (peaked) its profile is.
        private val rootHeight = DoubleArray(k) { maxOf(.05, TREE_ROOT_H[sp] + r(260 + it) * TREE_ROOT_H_RAND[sp]) }
        private val rootSteep = DoubleArray(k) { TREE_ROOT_STEEP[sp] + r(270 + it) * TREE_ROOT_STEEP_RAND[sp] }
        private val rootSigma = (2 * PI / n) * TREE_ROOT_SIGMA[sp]
        private val rootAngleTan = sin(TREE_ROOT_ANGLE[sp] * PI / 180.0) / cos(TREE_ROOT_ANGLE[sp] * PI / 180.0)

        fun cx(y: Double) = sin(y * .3 + ph[0]) * swayA + sin(y * .71 + ph[1]) * swayB
        fun cz(y: Double) = cos(y * .26 + ph[2]) * swayZ + sin(y * .5 + ph[3]) * swayC

        /** Radius of the trunk surface at angle [a] and height [y]: bark swell, a burl, fluting, the foot flare and the root fins. */
        fun radius(a: Double, y: Double): Double {
            val r0 = (TREE_TRUNK_RADIUS[sp] + TREE_TRUNK_TAPER[sp] * (1.0 - y / 22.0)) * taper
            var sw = 1.0 + sin(a * 3 + y * .9 + ph[0]) * swell + sin(a * 2 + y * .23 + ph[1]) * swell
            val bd = wrapAngle(a - burlA)
            sw += burlH * exp(-(bd / .5) * (bd / .5) - ((y - burlY) / 1.6) * ((y - burlY) / 1.6))
            // Longitudinal bark fluting.
            val fluting = (sin(a * 16.0 + y * .3) * .45 + sin(a * 8.0 - y * .15) * .55) * TREE_FLUTE[sp]
            val foot = minOf(1.0, maxOf(0.0, 1.0 - (y - TREE_GROUND) / TREE_FOOT_H[sp]))
            val trunk = (r0 * sw + fluting) * (1.0 + foot * foot * TREE_FOOT_FLARE[sp]) * TREE_TRUNK_SCALE[sp]
            var ext = 0.0
            for (i in 0 until k) {
                val d = wrapAngle(a - rootPhi[i])
                // How far this root still reaches at height y: its crest falls from rootHeight above the soil to the soil.
                val f = maxOf(0.0, if (y >= TREE_GROUND) {
                    if (y < TREE_GROUND + rootHeight[i]) (1.0 - (y - TREE_GROUND) / rootHeight[i]).pow(rootSteep[i]) else 0.0
                } else 1.0)
                var crest = rootReach[i] * f
                if (TREE_ROOT_ANGLE[sp] < 90.0 && f > 0.0 && y > TREE_GROUND) {
                    // Joint angle: near the joint the crest may leave the trunk at most TREE_ROOT_ANGLE off vertical
                    // (a soft minimum with a cone that opens from the joint), so it never meets the trunk like a pipe.
                    val t = (y - TREE_GROUND) / rootHeight[i]
                    val cap = rootAngleTan * rootHeight[i] * (1.0 - t) / (t * t)
                    val q = crest / cap
                    crest /= (1.0 + q * q * q).pow(1.0 / 3.0)
                }
                ext = maxOf(ext, crest * exp(-(d / rootSigma) * (d / rootSigma)))
            }
            return trunk + ext
        }
    }

    /** Minimal rotation that takes unit vector [a] onto unit vector [b], applied to [v]. */
    private fun rotateOnto(v: DoubleArray, a: DoubleArray, b: DoubleArray): DoubleArray {
        var ax = a[1] * b[2] - a[2] * b[1]; var ay = a[2] * b[0] - a[0] * b[2]; var az = a[0] * b[1] - a[1] * b[0]
        val s = sqrt(ax * ax + ay * ay + az * az)
        if (s < 1e-6) return v
        ax /= s; ay /= s; az /= s
        val c = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val d = ax * v[0] + ay * v[1] + az * v[2]
        return doubleArrayOf(
            v[0] * c + (ay * v[2] - az * v[1]) * s + ax * d * (1 - c),
            v[1] * c + (az * v[0] - ax * v[2]) * s + ay * d * (1 - c),
            v[2] * c + (ax * v[1] - ay * v[0]) * s + az * d * (1 - c),
        )
    }

    /** Area-weighted vertex normals, computed once. The seam column of every ring (first and last vertex) is welded. */
    private fun gridNormals(m: MeshData, rows: Int, radial: Int) {
        val nor = FloatArray(m.pos.size)
        var i = 0
        while (i < m.idx.size) {
            val a = m.idx[i].toInt() and 0xFFFF; val b = m.idx[i + 1].toInt() and 0xFFFF; val c = m.idx[i + 2].toInt() and 0xFFFF
            val ux = m.pos[b * 3] - m.pos[a * 3]; val uy = m.pos[b * 3 + 1] - m.pos[a * 3 + 1]; val uz = m.pos[b * 3 + 2] - m.pos[a * 3 + 2]
            val vx = m.pos[c * 3] - m.pos[a * 3]; val vy = m.pos[c * 3 + 1] - m.pos[a * 3 + 1]; val vz = m.pos[c * 3 + 2] - m.pos[a * 3 + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            nor[a * 3] += nx; nor[a * 3 + 1] += ny; nor[a * 3 + 2] += nz
            nor[b * 3] += nx; nor[b * 3 + 1] += ny; nor[b * 3 + 2] += nz
            nor[c * 3] += nx; nor[c * 3 + 1] += ny; nor[c * 3 + 2] += nz
            i += 3
        }
        for (r in 0 until rows) {
            val first = r * (radial + 1); val last = first + radial
            for (k in 0..2) { val s = nor[first * 3 + k] + nor[last * 3 + k]; nor[first * 3 + k] = s; nor[last * 3 + k] = s }
        }
        for (v in 0 until m.vertexCount) {
            val l = sqrt(nor[v * 3] * nor[v * 3] + nor[v * 3 + 1] * nor[v * 3 + 1] + nor[v * 3 + 2] * nor[v * 3 + 2])
            if (l > 1e-8f) { nor[v * 3] /= l; nor[v * 3 + 1] /= l; nor[v * 3 + 2] /= l }
        }
        m.nor = nor
    }

    /**
     * The tree body (trunk, root flare, limbs and their forks) as one mesh; see the note above.
     *
     * [shape] picks one of several different trees of the species (0..15): sway, burl, roots, number and place of the limbs
     * and each limb's length, thickness, rise and curl all change with it. Each limb takes a hole in a ring pair of the
     * trunk grid and grows out of the loop around it through TREE_LIMB_RINGS rings to a tip. Forks (TREE_FORK_COUNT per
     * limb) are tapered swept tubes whose first ring sits on the limb's centre line, merged into the same mesh.
     * The shadow variant has no limbs.
     */
    fun treeBody(lifelike: Boolean, shadow: Boolean = false, variant: Int = 0, shape: Int = 0, pruneForks: Boolean = true): MeshData {
        val sp = variant.coerceIn(0, 2) // oak, pine, ancient
        val ridges = TREE_RIDGES[sp]
        val n = if (shadow) 2 * ridges else if (lifelike) maxOf(TREE_MIN_SIDES[sp], TREE_RADIAL[sp] * ridges) else maxOf(TREE_MIN_SIDES[sp], 2 * ridges)
        val ts = TreeShape(sp, shape.coerceIn(0, 15), n)
        val loopW = if (lifelike) 4 else 3

        // Limbs: heights and lengths from the tuned per-species formulas, then grouped into levels that share a pair of rows.
        val limbCount = if (shadow) 0 else TREE_LIMB_COUNT[sp]
        val per = TREE_LIMBS_PER_LEVEL[sp]
        val limbY = DoubleArray(limbCount); val limbLen = DoubleArray(limbCount)
        for (b in 0 until limbCount) {
            limbY[b] = TREE_LIMB_START[sp] + b * TREE_LIMB_SPACING[sp] + ts.r(60 + b) * TREE_LIMB_JITTER[sp]
            val raw = TREE_LIMB_LEN_BASE[sp] + b * TREE_LIMB_LEN_SLOPE[sp] + ts.r(95 + b) * TREE_LIMB_LEN_RAND[sp]
            limbLen[b] = maxOf(raw, 1.0) * TREE_LIMB_LEN[sp]
        }
        val groupFrom = ArrayList<Int>(); val groupSize = ArrayList<Int>()
        var nextLimb = 0
        while (nextLimb < limbCount) {
            val want = if (ts.r(320 + groupFrom.size) > .25) per else maxOf(1, per - 1)
            val cnt = minOf(want, limbCount - nextLimb)
            groupFrom += nextLimb; groupSize += cnt
            nextLimb += cnt
        }
        val levels = groupFrom.size

        // Rows start exactly at the soil surface. No trunk volume or buried root-ball is generated below ground;
        // only the radial root fins remain visible, spreading outward in a star pattern at ground level.
        val bottom = TREE_GROUND
        val ys = ArrayList<Double>()
        ys += bottom
        if (shadow) {
            for (y in doubleArrayOf(.5, 1.1, 1.8, 2.8, 4.2, 7.5, 14.0)) if (y > bottom + .05) ys += y
            ys += ts.topY
        } else {
            val flareTop = maxOf(TREE_FLARE_TOP[sp], TREE_GROUND + TREE_ROOT_H[sp] + TREE_ROOT_H_RAND[sp] + .4)
            // TREE_FLARE_ROWS of the 12 flare rows stay, spread evenly (the lowest and the highest always).
            val flareRows = TREE_FLARE_ROWS[sp].coerceIn(3, 12)
            val keep = BooleanArray(12)
            for (i in 0 until flareRows) keep[(i * 22 + (flareRows - 1)) / (2 * (flareRows - 1))] = true
            for ((fi, y) in doubleArrayOf(.5, .8, 1.1, 1.25, 1.45, 1.7, 2.05, 2.45, 2.95, 3.55, 4.2, 5.0).withIndex()) {
                if (!keep[fi]) continue
                val v = TREE_GROUND + (y - .5) * (flareTop - TREE_GROUND) / 4.5
                if (v > bottom + .05) ys += v
            }
        }
        val gap = TREE_LIMB_HOLE[sp]        // half the height of a limb's hole
        val levelRow = IntArray(levels)
        var prevTop = ys[ys.size - 1]
        for (l in 0 until levels) {
            var y = 0.0
            for (b in groupFrom[l] until groupFrom[l] + groupSize[l]) y += limbY[b]
            y = y / groupSize[l] + (ts.r(330 + l) - .5) * TREE_LEVEL_JITTER[sp]
            y = maxOf(y, prevTop + 2 * gap + .5 + (if (l == 0) 1.0 else 0.0))
            if ((y - gap) - ys[ys.size - 1] > 3.2) ys += (ys[ys.size - 1] + y - gap) / 2
            levelRow[l] = ys.size
            ys += y - gap; ys += y + gap
            prevTop = y + gap
        }
        if (!shadow) ys += maxOf(ts.topY, ys[ys.size - 1] + 3.0)
        ys += ys[ys.size - 1] + .7           // the stem narrows over this last row and is closed by a fan
        val rows = ys.size
        val stride = n + 1

        val sb = SurfaceBuilder()
        for (r in 0 until rows) {
            val y = ys[r]
            val wx = ts.cx(y); val wz = ts.cz(y)
            for (c in 0..n) {
                val th = c.toDouble() / n * 2 * PI
                val rr = ts.radius(th, y) * (if (r == rows - 1) .3 else 1.0)
                sb.vertex(sin(th) * rr + wx, y, cos(th) * rr + wz, c.toDouble() / n, y / 22.0)
            }
        }

        val yTop = ys[rows - 1]
        val cap = sb.vertex(ts.cx(yTop), yTop + .25, ts.cz(yTop), .5, yTop / 22.0)
        for (c in 0 until n) sb.tri((rows - 1) * stride + c, (rows - 1) * stride + c + 1, cap)

        // Limbs: cut a hole in the ring pair, then sprout TREE_LIMB_RINGS rings and a tip from the loop around it.
        val forks = ArrayList<MeshData>()
        val canopy = if (shadow || !pruneForks) emptyList() else lobeMatrices(sp)   // a fork that lies wholly inside the opaque foliage is never seen: it is not built
        val hole = BooleanArray((rows - 1) * n)
        val ringCount = maxOf(1, TREE_LIMB_RINGS[sp])
        for (l in 0 until levels) {
            val count = groupSize[l]
            val span = n / count
            val we = maxOf(1, minOf(loopW, span - 1))   // columns the hole spans (neighbours never share a vertex)
            val r0 = levelRow[l]
            for (j in 0 until count) {
                val b = groupFrom[l] + j
                // Anywhere inside this limb's own stretch of the ring, so the limbs are not evenly spread around the stem.
                val c0 = minOf(j * span + (ts.r(380 + b) * (span - we)).toInt(), n - we)
                for (c in c0 until c0 + we) hole[r0 * n + c] = true
                val kb = 2 * (we + 1)
                val loop = IntArray(kb)
                for (i in 0..we) { loop[i] = r0 * stride + c0 + i; loop[we + 1 + i] = (r0 + 1) * stride + c0 + we - i }
                var px = 0.0; var py = 0.0; var pz = 0.0
                for (v in loop) { px += sb.x(v); py += sb.y(v); pz += sb.z(v) }
                px /= kb; py /= kb; pz /= kb
                // Outward (horizontal) direction at the hole, and its sideways direction.
                var nx = px - ts.cx(py); var nz = pz - ts.cz(py)
                val nl = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-9)
                nx /= nl; nz /= nl
                val n0 = doubleArrayOf(nx, 0.0, nz)
                val sx = -nz; val sz = nx
                val len = limbLen[b] * (.9 + ts.r(340 + b) * .8)
                val rise = TREE_LIMB_RISE[sp] + ts.r(350 + b) * TREE_LIMB_RISE_RAND[sp]   // some limbs droop, some reach up
                val bend = (ts.r(360 + b) - .5) * TREE_LIMB_BEND[sp]
                val curl = (ts.r(365 + b) - .5) * TREE_LIMB_CURL[sp]
                val thick = (.55 + ts.r(370 + b) * .4) * TREE_LIMB_THICK[sp]
                // Centre line: ringCount rings and a tip. It bends sideways, curls and rises or droops.
                val along = DoubleArray(ringCount + 1) { if (it == ringCount) 1.0 else .14 + it * .82 / ringCount }
                fun lineAt(s: Double): DoubleArray {
                    val side = bend * s.pow(1.5) + curl * sin(s * 2.8)
                    return doubleArrayOf(px + nx * (s * len) + sx * side, py + rise * s.pow(1.8) - .15 * (1.0 - s), pz + nz * (s * len) + sz * side)
                }
                val cx = DoubleArray(ringCount + 1); val cy = DoubleArray(ringCount + 1); val cz = DoubleArray(ringCount + 1)
                for (j2 in 0..ringCount) { val q = lineAt(along[j2]); cx[j2] = q[0]; cy[j2] = q[1]; cz[j2] = q[2] }
                val tx = DoubleArray(ringCount + 1); val ty = DoubleArray(ringCount + 1); val tz = DoubleArray(ringCount + 1)
                for (j2 in 0..ringCount) {
                    val a = minOf(j2 + 1, ringCount); val z = maxOf(j2 - 1, 0)
                    var dx = cx[a] - cx[z]; var dy = cy[a] - cy[z]; var dz = cz[a] - cz[z]
                    val dl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-9)
                    dx /= dl; dy /= dl; dz /= dl
                    tx[j2] = dx; ty[j2] = dy; tz[j2] = dz
                }
                // The hole is taller than wide; the rings are rounded off towards the tip.
                var sMin = 1e9; var sMax = -1e9; var yMin = 1e9; var yMax = -1e9
                var holeR = 0.0
                for (v in loop) {
                    val sd = (sb.x(v) - px) * sx + (sb.z(v) - pz) * sz
                    sMin = minOf(sMin, sd); sMax = maxOf(sMax, sd)
                    yMin = minOf(yMin, sb.y(v)); yMax = maxOf(yMax, sb.y(v))
                    val ex = sb.x(v) - px; val ey = sb.y(v) - py; val ez = sb.z(v) - pz
                    holeR += sqrt(ex * ex + ey * ey + ez * ez)
                }
                holeR /= kb
                val round = minOf(1.0, (sMax - sMin) * 1.15 / maxOf(1e-6, yMax - yMin))
                val ring = Array(ringCount) { IntArray(kb) }
                val rp = Array(ringCount) { Array(kb) { DoubleArray(3) } }
                for (j2 in 0 until ringCount) {
                    val vScale = if (j2 == 0) (1.0 + round) / 2 else round
                    val ringScale = (.8 - .76 * j2 / ringCount) * thick
                    for (i in 0 until kb) {
                        val lv = loop[i]
                        val rv = rotateOnto(
                            doubleArrayOf((sb.x(lv) - px) * ringScale, (sb.y(lv) - py) * vScale * ringScale, (sb.z(lv) - pz) * ringScale),
                            n0, doubleArrayOf(tx[j2], ty[j2], tz[j2]))
                        rp[j2][i][0] = cx[j2] + rv[0]; rp[j2][i][1] = cy[j2] + rv[1]; rp[j2][i][2] = cz[j2] + rv[2]
                    }
                }
                // Bark UVs of the limb. The hole loop's own UVs only span a few trunk columns, which smeared the bark
                // about 4-5x around the limb. The new rings get a wrap of their own instead: a whole number of tile
                // repeats around the limb (so it closes), at the trunk's texel density, with the seam on the underside.
                var meanU = 0.0
                for (v in loop) meanU += sb.uv[v * 2]
                meanU /= kb
                val rep = TREE_BARK_REPEAT[sp]
                val seam = we / 2
                val arc = DoubleArray(kb)
                var per = 0.0
                for (t in 1 until kb) {
                    per += dist3(rp[0][(seam + t - 1) % kb], rp[0][(seam + t) % kb])
                    arc[(seam + t) % kb] = per
                }
                per = maxOf(1e-6, per + dist3(rp[0][(seam + kb - 1) % kb], rp[0][seam]))
                val reps = minOf(rep, maxOf(1, Math.round(per * TREE_BARK_PER_M).toInt()))
                val du = reps.toDouble() / rep
                val u0 = (meanU - du / 2).coerceIn(0.0, 1.0 - du)
                val vC = py / 22.0
                for (j2 in 0 until ringCount) {
                    for (i in 0 until kb) {
                        ring[j2][i] = sb.vertex(rp[j2][i][0], rp[j2][i][1], rp[j2][i][2], u0 + arc[i] / per * du, vC + along[j2] * len / 22.0)
                    }
                }
                val tip = sb.vertex(cx[ringCount], cy[ringCount], cz[ringCount], u0 + du / 2, vC + len / 22.0)
                // The loop runs counter-clockwise seen from outside, so the faces built in loop order already face outward.
                val rings = arrayOf(loop) + ring
                for (j2 in 0 until ringCount) {
                    val lower = rings[j2]; val upper = rings[j2 + 1]
                    for (i in 0 until kb) {
                        val i2 = (i + 1) % kb
                        sb.tri(lower[i], lower[i2], upper[i]); sb.tri(lower[i2], upper[i2], upper[i])
                    }
                }
                val lastRing = ring[ringCount - 1]
                for (i in 0 until kb) sb.tri(lastRing[i], lastRing[(i + 1) % kb], tip)

                // Forks: tapered tubes whose first ring sits on the limb's centre line (embedded in the limb).
                val forkCount = TREE_FORK_COUNT[sp]
                if (!shadow && forkCount > 0) {
                    fun limbRadiusAt(s: Double): Double {
                        val sl = along[ringCount - 1]
                        if (s >= sl) return holeR * (.8 - .76 * (ringCount - 1) / ringCount) * thick * maxOf(0.0, (1 - s) / (1 - sl))
                        val j2 = maxOf(0, minOf(ringCount - 2, Math.floor((s - .14) * ringCount / .82).toInt()))
                        val sa = along[j2]; val sb2 = along[j2 + 1]
                        val t = maxOf(0.0, minOf(1.0, (s - sa) / (sb2 - sa)))
                        val ra = .8 - .76 * j2 / ringCount; val rb = .8 - .76 * (j2 + 1) / ringCount
                        return holeR * (ra + (rb - ra) * t) * thick
                    }
                    for (f in 0 until forkCount) {
                        val salt = 400 + b * 8 + f
                        val off = if (forkCount > 1) f.toDouble() / (forkCount - 1) - .5 else 0.0
                        val s = minOf(.92, maxOf(.1, TREE_FORK_START[sp] + off * TREE_FORK_SPREAD[sp] + (ts.r(salt) - .5) * .08))
                        val base = lineAt(s)
                        val ahead = lineAt(minOf(1.0, s + .02))
                        var dx = ahead[0] - base[0]; var dy = ahead[1] - base[1]; var dz = ahead[2] - base[2]
                        val dl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-9)
                        dx /= dl; dy /= dl; dz /= dl
                        var qx = -dz; var qz = dx
                        val ql = sqrt(qx * qx + qz * qz).coerceAtLeast(1e-9)
                        qx /= ql; qz /= ql
                        val sign = (if (f % 2 == 0) 1.0 else -1.0) * (if (ts.r(salt + 1) < .5) -1.0 else 1.0)
                        var ex = dx + qx * TREE_FORK_ANGLE[sp] * sign; var ey = dy + TREE_FORK_RISE[sp]; var ez = dz + qz * TREE_FORK_ANGLE[sp] * sign
                        val el = sqrt(ex * ex + ey * ey + ez * ez).coerceAtLeast(1e-9)
                        ex /= el; ey /= el; ez /= el
                        val fl = TREE_FORK_LEN[sp] * len * (1.0 - s * .5) * (.8 + ts.r(salt + 2) * .4)
                        val pts = ArrayList<FloatArray>(4)
                        for (k2 in doubleArrayOf(0.0, .3, .65, 1.0)) {
                            pts += floatArrayOf(
                                (base[0] + ex * fl * k2 + dx * fl * .15 * k2 * k2).toFloat(),
                                (base[1] + ey * fl * k2 + dy * fl * .15 * k2 * k2).toFloat(),
                                (base[2] + ez * fl * k2 + dz * fl * .15 * k2 * k2).toFloat())
                        }
                        if (canopy.isNotEmpty() && pts.all { deepInCanopy(canopy, it) }) continue
                        val fr = limbRadiusAt(s) * TREE_FORK_THICK[sp]
                        val fork = sweptTube(pts, floatArrayOf(fr.toFloat(), (fr * .72).toFloat(), (fr * .42).toFloat(), .012f), if (lifelike) 8 else 5)
                        // The tube's own UVs run 0..1 over a fork that is only about a metre long (7 tiles along it, 14x too
                        // dense): one tile around, and the tile height follows the fork's real length.
                        val forkV0 = py / 22.0 + s * len / 22.0
                        for (q in 0 until fork.vertexCount) {
                            fork.uv[q * 2] = fork.uv[q * 2] / rep
                            fork.uv[q * 2 + 1] = (forkV0 + fork.uv[q * 2 + 1] * fl / 22.0).toFloat()
                        }
                        forks += fork
                    }
                }
            }
        }

        // The trunk grid itself (the quads under the limbs are the holes). Rows run upward, so this order faces outward.
        for (r in 0 until rows - 1) for (c in 0 until n) {
            if (hole[r * n + c]) continue
            val a = r * stride + c; val b = (r + 1) * stride + c
            val c2 = (r + 1) * stride + c + 1; val d = r * stride + c + 1
            sb.tri(a, d, b); sb.tri(b, d, c2)
        }

        val surface = MeshData(sb.pos.copyOf(sb.n * 3), sb.uv.copyOf(sb.n * 2), sb.idx.copyOf(sb.ni))
        gridNormals(surface, rows, n)
        // The whole body leans together (a little differently for every shape), so the limbs stay attached to the stem.
        val lean = TREE_LEAN[sp] * (.4 + ts.r(313) * 1.8)
        val m = FloatArray(16)
        Mat.compose(m, 0, 0.0, 0.0, 0.0, lean * (ts.r(314) * 2 - 1), 0.0, -lean * (ts.r(315) * 2 - 1), Mat.XYZ, 1.0, 1.0, 1.0)
        val parts = ArrayList<Pair<MeshData, FloatArray>>()
        parts += surface to m
        for (f in forks) parts += f to m
        if (TREE_BOTTOM_CAP[sp] > 0) {
            // Bottom cap: a flat fan over a copy of the lowest ring, facing down, so the body cannot be seen into from below.
            val cp = FloatArray((n + 2) * 3); val cu = FloatArray((n + 2) * 2); val ci = ShortArray(n * 3)
            for (c in 0..n) {
                cp[c * 3] = surface.pos[c * 3]; cp[c * 3 + 1] = surface.pos[c * 3 + 1]; cp[c * 3 + 2] = surface.pos[c * 3 + 2]
                cu[c * 2] = surface.uv[c * 2]; cu[c * 2 + 1] = surface.uv[c * 2 + 1]
            }
            val y0 = ys[0]
            cp[(n + 1) * 3] = ts.cx(y0).toFloat(); cp[(n + 1) * 3 + 1] = y0.toFloat(); cp[(n + 1) * 3 + 2] = ts.cz(y0).toFloat()
            cu[(n + 1) * 2] = .5f; cu[(n + 1) * 2 + 1] = (y0 / 22.0).toFloat()
            for (c in 0 until n) { ci[c * 3] = (c + 1).toShort(); ci[c * 3 + 1] = c.toShort(); ci[c * 3 + 2] = (n + 1).toShort() }
            val capMesh = MeshData(cp, cu, ci)
            val cn = FloatArray(cp.size)
            for (v in 0 until n + 2) cn[v * 3 + 1] = -1f
            capMesh.nor = cn
            parts += capMesh to m
        }
        val merged = mergeTreeParts(parts)
        // Pack this species into its own horizontal atlas tile. Keep a tiny inset at both edges so
        // bilinear filtering and mipmaps cannot bleed the neighbouring species into this bark.
        // The shader decodes the tile and applies the existing 1.5x horizontal repeat inside it.
        for (v in 0 until merged.vertexCount) {
            val localU = merged.uv[v * 2].coerceIn(0f, 1f)
            merged.uv[v * 2] = ((sp + 0.001f + localU * 0.998f) / 3f)
        }
        return merged
    }

    /** How far a crown lump bulges in the unit-sphere direction (x, y, z); the lumpiness [crown] applies to every vertex. */
    private fun crownRadius(x: Float, y: Float, z: Float): Float {
        val n = sin(x * 5.1f + y * 2.3f) * sin(z * 4.7f - y * 3.1f) * .16f + sin(x * 11 + z * 9) * .05f
        val lump = sin(x * 2.1f + 1.3f) * sin(z * 1.7f + y * 2.6f) * .32f + sin(y * 7.7f + x * 6.1f) * cos(z * 8.3f) * .12f
        return max(.35f, 1 + n + lump)
    }

    /** True when the world point lies well inside the lumpy surface of the lobe placed by [m] (a crown transform). */
    private fun insideLobe(m: FloatArray, x: Float, y: Float, z: Float, depth: Float = .9f): Boolean {
        val dx = x - m[12]; val dy = y - m[13]; val dz = z - m[14]
        // Columns of m are the lobe's axes scaled by its size: the local coordinate along each is dot(axis, d) / |axis|^2.
        val lx = (m[0] * dx + m[1] * dy + m[2] * dz) / (m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        val ly0 = (m[4] * dx + m[5] * dy + m[6] * dz) / (m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        val lz = (m[8] * dx + m[9] * dy + m[10] * dz) / (m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
        val ly = ly0 / (if (ly0 < 0f) .45f else .8f)   // undo the squash crown() puts on the lower and upper half
        val rho = sqrt(lx * lx + ly * ly + lz * lz)
        if (rho < 1e-6f) return true
        if (rho > 1.7f) return false                    // beyond the largest bulge
        return rho < crownRadius(lx / rho, ly / rho, lz / rho) * depth
    }

    /**
     * Drops the triangles of a merged canopy that lie inside another lobe: all three corners and the centre of the triangle
     * must be inside some other lobe's surface, so what remains is the outer skin of the union. Those faces were never
     * visible (the crowns are opaque and back-face culled) but cost vertex work and overdraw. Vertices that are no longer
     * used are dropped too; positions, normals and UVs of the rest are unchanged.
     */
    private fun pruneBuriedCrowns(merged: MeshData, parts: List<Pair<MeshData, FloatArray>>): MeshData {
        if (parts.size < 2) return merged
        val indexBase = IntArray(parts.size)
        var ib = 0
        for (p in parts.indices) { indexBase[p] = ib; ib += parts[p].first.idx.size }
        fun buried(p: Int, x: Float, y: Float, z: Float): Boolean {
            for (q in parts.indices) if (q != p && insideLobe(parts[q].second, x, y, z)) return true
            return false
        }
        val keep = ShortArray(merged.idx.size)
        var kept = 0
        for (p in parts.indices) {
            var j = 0
            val count = parts[p].first.idx.size
            while (j < count) {
                val a = merged.idx[indexBase[p] + j].toInt() and 0xFFFF
                val b = merged.idx[indexBase[p] + j + 1].toInt() and 0xFFFF
                val c = merged.idx[indexBase[p] + j + 2].toInt() and 0xFFFF
                val ax = merged.pos[a * 3]; val ay = merged.pos[a * 3 + 1]; val az = merged.pos[a * 3 + 2]
                val bx = merged.pos[b * 3]; val by = merged.pos[b * 3 + 1]; val bz = merged.pos[b * 3 + 2]
                val cx = merged.pos[c * 3]; val cy = merged.pos[c * 3 + 1]; val cz = merged.pos[c * 3 + 2]
                val hidden = buried(p, ax, ay, az) && buried(p, bx, by, bz) && buried(p, cx, cy, cz) &&
                    buried(p, (ax + bx + cx) / 3f, (ay + by + cy) / 3f, (az + bz + cz) / 3f)
                if (!hidden) { keep[kept++] = a.toShort(); keep[kept++] = b.toShort(); keep[kept++] = c.toShort() }
                j += 3
            }
        }
        if (kept == merged.idx.size) return merged
        val remap = IntArray(merged.vertexCount) { -1 }
        var used = 0
        for (k in 0 until kept) { val v = keep[k].toInt() and 0xFFFF; if (remap[v] < 0) remap[v] = used++ }
        val pos = FloatArray(used * 3); val uv = FloatArray(used * 2); val nor = FloatArray(used * 3)
        for (v in remap.indices) {
            val r = remap[v]
            if (r < 0) continue
            pos[r * 3] = merged.pos[v * 3]; pos[r * 3 + 1] = merged.pos[v * 3 + 1]; pos[r * 3 + 2] = merged.pos[v * 3 + 2]
            uv[r * 2] = merged.uv[v * 2]; uv[r * 2 + 1] = merged.uv[v * 2 + 1]
            nor[r * 3] = merged.nor[v * 3]; nor[r * 3 + 1] = merged.nor[v * 3 + 1]; nor[r * 3 + 2] = merged.nor[v * 3 + 2]
        }
        val idx = ShortArray(kept) { remap[keep[it].toInt() and 0xFFFF].toShort() }
        return MeshData(pos, uv, idx).also { it.nor = nor }
    }

    /** The placement (a crown transform each) of the lobes of one species' canopy: the single source of the canopy's shape. */
    private fun lobeMatrices(variant: Int): List<FloatArray> {
        val out = ArrayList<FloatArray>(7)
        fun h(salt: Int) = hash(variant, 0, salt)
        val leanDir = .73
        val leanAmt = doubleArrayOf(.018, .045, .012)[variant.coerceIn(0, 2)]
        val lx = cos(leanDir) * leanAmt
        val lz = sin(leanDir) * leanAmt
        fun ox(hh: Double) = -hh * lz
        fun oz(hh: Double) = hh * lx
        fun add(x: Double, y: Double, z: Double, rx: Double, ry: Double, rz: Double, sx: Double, sy: Double, sz: Double) {
            val m = FloatArray(16)
            Mat.compose(m, 0, x, y, z, rx, ry, rz, Mat.YXZ, sx, sy, sz)
            out += m
        }
        if (variant == 1) {
            // Pine: five compact overlapping tiers form a readable conical crown.
            for (tier in 0 until 5) {
                val y = 7.8 + tier * 2.75
                val radius = 4.45 - tier * .70
                add((h(20 + tier) - .5) * .28, y, (h(30 + tier) - .5) * .28,
                    .025, h(40 + tier) * PI * 2, .025, radius, 1.55 - tier * .10, radius * .94)
            }
            return out
        }
        // Oak and ancient: broad broken crowns, with extra spread and irregularity on the old tree.
        val ancient = variant == 2
        val lobeCount = if (ancient) 7 else 6
        add(ox(18.0), 18.0 + h(71) * 1.2, oz(18.0), .12, h(83) * PI * 2, -.08,
            if (ancient) 4.0 else 3.35, if (ancient) 2.65 else 3.0, if (ancient) 4.1 else 3.45)
        for (c in 0 until lobeCount) {
            val angle = c / lobeCount.toDouble() * PI * 2 + h(74 + c) * .48
            val spread = (if (ancient) 3.1 else 2.7) + h(81 + c) * (if (ancient) 1.65 else 1.25)
            val y = (if (ancient) 12.0 else 11.5) + h(71 + c * 3) * 2.5
            val r = (if (ancient) 3.1 else 2.65) + h(73 + c) * (if (ancient) 1.25 else .95)
            add(ox(y) + cos(angle) * spread, y, oz(y) + sin(angle) * spread,
                (h(83 + c) - .5) * .75, angle, (h(77 + c) - .5) * .75,
                r * (.84 + h(85 + c) * .30), r * (.72 + h(87 + c) * .28), r * (.84 + h(79 + c) * .30))
        }
        return out
    }

    /** Species-specific foliage silhouettes joined into one low-overdraw canopy mesh, without the faces buried inside the neighbouring lobes. */
    fun treeCanopy(nearSubdivisions: Int, farSubdivisions: Int? = null, variant: Int = 0): MeshData {
        val crownMesh = if (farSubdivisions == null) crown(nearSubdivisions, false)
            else crownLod(nearSubdivisions, farSubdivisions)
        val parts = lobeMatrices(variant).map { crownMesh to it }
        return pruneBuriedCrowns(mergeTreeParts(parts), parts)
    }

    /**
     * A whole tree of few faces for the distance: the same lobes at the same places as [treeCanopy] (level 1: every lobe an icosahedron, 2: an octahedron), and a plain
     * stem. Seven floats a vertex: position, 0 for the stem / 1 for the crown, normal. In the crown's own space (the stem's girth is set in the shader).
     */
    fun farTree(variant: Int, level: Int): Pair<FloatArray, ShortArray> {
        val crown = if (level <= 1) treeCanopy(2, 0, variant) else {
            val o = MeshData(floatArrayOf(1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f), FloatArray(12), shortArrayOf(0, 2, 4, 4, 2, 1, 1, 2, 5, 5, 2, 0, 4, 3, 0, 1, 3, 4, 5, 3, 1, 0, 3, 5))
            o.forEachVertex { _, v -> val k = crownRadius(v[0], v[1], v[2]) * 1.12f; v[0] *= k; v[1] *= k * (if (v[1] < 0) .45f else .8f); v[2] *= k }
            o.computeNormals(); mergeTreeParts(lobeMatrices(variant).map { o to it })
        }
        val sides = if (level <= 1) 5 else 3; val n = crown.vertexCount; val v = FloatArray((n + sides * 2) * 7); val ix = ShortArray(crown.idx.size + sides * 6)
        for (i in 0 until n) { for (a in 0..2) { v[i * 7 + a] = crown.pos[i * 3 + a]; v[i * 7 + 4 + a] = crown.nor[i * 3 + a] }; v[i * 7 + 3] = 1f }
        val high = if (variant == 1) 17f else 11.5f
        for (k in 0 until sides) for (e in 0..1) {
            val th = 2 * PI * k / sides; val r = if (e == 0) .62f else .20f; val o = (n + k * 2 + e) * 7
            v[o] = (cos(th) * r).toFloat(); v[o + 1] = if (e == 0) .2f else high; v[o + 2] = (sin(th) * r).toFloat(); v[o + 4] = cos(th).toFloat(); v[o + 6] = sin(th).toFloat()
        }
        crown.idx.copyInto(ix); var at = crown.idx.size
        for (k in 0 until sides) { val a = n + k * 2; val b = n + (k + 1) % sides * 2; for (q in intArrayOf(a, a + 1, b, b, a + 1, b + 1)) ix[at++] = q.toShort() }
        return v to ix
    }

    /** True when the point is deep inside the canopy of this species (its lobes as drawn, [FORK_HIDE_DEPTH] of the surface radius). */
    private fun deepInCanopy(lobes: List<FloatArray>, p: FloatArray): Boolean {
        for (m in lobes) if (insideLobe(m, p[0], p[1], p[2], FORK_HIDE_DEPTH)) return true
        return false
    }

    /**
     * The far crown: the triangles of [far] subdivisions, but the positions, normals and texture coordinates of the [near] crown at
     * the vertices the two levels share (the vertices of the lower level come first, in the same order). The lumps and the shading
     * therefore agree with the near crown; only the fine sampling between the shared vertices is dropped.
     */
    fun crownLod(near: Int, far: Int): MeshData {
        val hi = crown(near, false)
        val lo = icosphere(far)
        val n = lo.vertexCount
        val m = MeshData(hi.pos.copyOf(n * 3), hi.uv.copyOf(n * 2), lo.idx)
        m.nor = hi.nor.copyOf(n * 3)
        return m
    }

    /** Lumpy leaf mass; CROWN_SUBDIVISIONS keeps the instance count affordable on phones. */
    fun crown(subdivisions: Int, flat: Boolean = true): MeshData {
        val g = if (flat) polyhedron(subdivisions) else icosphere(subdivisions)
        g.forEachVertex { _, v ->
            val k = crownRadius(v[0], v[1], v[2])
            v[0] *= k; v[1] *= k; v[2] *= k
            v[1] *= if (v[1] < 0) .45f else .8f
        }
        if (flat) g.computeFlatNormals() else g.computeNormals()
        return g
    }
}

/** Static geometry plus a streaming per-instance matrix buffer. */
class Mesh(data: MeshData, private val instanceCapacity: Int) {
    private val vao = IntArray(1)
    private val instVbo = IntArray(1)
    private val vbo = IntArray(2)
    private val indexCount = data.idx.size

    /** The local bounding box of the geometry: x0, y0, z0, x1, y1, z1. */
    val bounds = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE).also { b ->
        for (i in 0 until data.vertexCount) for (a in 0..2) {
            val v = data.pos[i * 3 + a]
            if (v < b[a]) b[a] = v
            if (v > b[a + 3]) b[a + 3] = v
        }
    }

    init {
        GL.glGenVertexArrays(1, vao, 0)
        GL.glGenBuffers(2, vbo, 0)
        GL.glGenBuffers(1, instVbo, 0)
        GL.glBindVertexArray(vao[0])

        val inter = GlUtil.floatBuffer(data.vertexCount * 8)
        for (i in 0 until data.vertexCount) {
            inter.put(data.pos, i * 3, 3); inter.put(data.nor, i * 3, 3); inter.put(data.uv, i * 2, 2)
        }
        inter.position(0)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, vbo[0])
        GL.glBufferData(GL.GL_ARRAY_BUFFER, inter.capacity() * 4, inter, GL.GL_STATIC_DRAW)
        GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, 32, 0)
        GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, 32, 12)
        GL.glEnableVertexAttribArray(2); GL.glVertexAttribPointer(2, 2, GL.GL_FLOAT, false, 32, 24)

        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, instVbo[0])
        GL.glBufferData(GL.GL_ARRAY_BUFFER, instanceCapacity * 64, null, GL.GL_STREAM_DRAW)
        for (k in 0..3) {
            GL.glEnableVertexAttribArray(3 + k)
            GL.glVertexAttribPointer(3 + k, 4, GL.GL_FLOAT, false, 64, k * 16)
            GL.glVertexAttribDivisor(3 + k, 1)
        }

        val idx = ByteBuffer.allocateDirect(indexCount * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        idx.put(data.idx).position(0)
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, vbo[1])
        GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, indexCount * 2, idx, GL.GL_STATIC_DRAW)
        GL.glBindVertexArray(0)
    }

    /** Frees the GPU buffers (used when a quality tier swaps meshes). */
    fun release() {
        GL.glDeleteVertexArrays(1, vao, 0)
        GL.glDeleteBuffers(2, vbo, 0)
        GL.glDeleteBuffers(1, instVbo, 0)
        if (singleVao != 0) { GL.glDeleteVertexArrays(1, intArrayOf(singleVao), 0); singleVao = 0 }
    }

    // A second VAO over the same vertex and index buffers with the four instance attributes switched OFF: a single instance
    // is then passed as constant vertex attributes (the matrix columns) and drawn without any instance buffer, so there is no
    // per-draw buffer re-specification at all. Created on first use.
    private var singleVao = 0

    private fun bindSingleVao() {
        if (singleVao == 0) {
            val id = IntArray(1)
            GL.glGenVertexArrays(1, id, 0)
            singleVao = id[0]
            GL.glBindVertexArray(singleVao)
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, vbo[0])
            GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, 32, 0)
            GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, 32, 12)
            GL.glEnableVertexAttribArray(2); GL.glVertexAttribPointer(2, 2, GL.GL_FLOAT, false, 32, 24)
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, vbo[1])
        } else {
            GL.glBindVertexArray(singleVao)
        }
    }

    /** Draws one instance from a 4x4 column-major matrix (16 floats at [offset]). */
    fun drawOne(m: FloatArray, offset: Int = 0) {
        bindSingleVao()
        for (k in 0..3) GL.glVertexAttrib4fv(3 + k, m, offset + k * 4)
        GL.glDrawElements(GL.GL_TRIANGLES, indexCount, GL.GL_UNSIGNED_SHORT, 0)
        GL.glBindVertexArray(0)
    }

    private fun drawOne(matrices: FloatBuffer) {
        bindSingleVao()
        for (k in 0..3) { matrices.position(k * 4); GL.glVertexAttrib4fv(3 + k, matrices) }
        matrices.position(0)
        GL.glDrawElements(GL.GL_TRIANGLES, indexCount, GL.GL_UNSIGNED_SHORT, 0)
        GL.glBindVertexArray(0)
    }

    fun draw(matrices: FloatBuffer, count: Int) {
        if (count <= 0) return
        val n = minOf(count, instanceCapacity)
        if (n == 1) {
            matrices.position(0); matrices.limit(16)
            drawOne(matrices)
            matrices.limit(matrices.capacity())
            return
        }
        matrices.position(0); matrices.limit(n * 16)
        GL.glBindVertexArray(vao[0])
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, instVbo[0])
        // Re-specify (orphan) the store with the new matrices instead of patching it: the GPU may still be reading last frame's
        // copy, and glBufferSubData on a buffer in flight can stall the driver on tiling mobile GPUs.
        GL.glBufferData(GL.GL_ARRAY_BUFFER, n * 64, matrices, GL.GL_STREAM_DRAW)
        GL.glDrawElementsInstanced(GL.GL_TRIANGLES, indexCount, GL.GL_UNSIGNED_SHORT, 0, n)
        GL.glBindVertexArray(0)
        matrices.limit(matrices.capacity())
    }
}
