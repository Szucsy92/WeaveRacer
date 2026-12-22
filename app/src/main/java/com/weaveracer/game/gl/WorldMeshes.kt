/*
 * Weave Racer - gl/WorldMeshes.kt
 * The shapes of the open world's features (sim/World.kt), built once per feature on the CPU: a hill with its way through it (1.5.0: the
 * ridge's, and the two the lake's glass tube starts and ends in: a long smooth skin with a gentle foot, a cutting leading to each portal
 * with its two walls, the arch of the way, and the mouths' faces), a canyon's two rock walls along its S, a lake's glass tube along its
 * bottom, and the water's disk. Each sits on the ground (groundHeight at every vertex). The rock is roughened with a deterministic noise
 * (only above 2 m: the foot is smooth, it is what the pod meets), so every hill and wall is different and the light picks out its facets.
 *
 * 1.9.6: the hills' skin and the canyon walls are GROUND now (sim/World.kt, skinAt: the pod rides over them), so they look like it: the same heights the pod
 * rides (no roughness), the ground's own world-space texture coordinates (the same maps and the same scale as the ground shader's: no seam, no difference
 * from outside) and the ground's material (the renderer draws them with it).
 *
 * Every surface's normals point out of the solid (or, for the tunnel and the cutting's walls, into the open), and every triangle is
 * wound to face where its normals point: the lit shader flips the normal of a back face, so the winding must agree.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.sim.CAVE_OUT
import com.weaveracer.game.sim.FUNNEL_LEN
import com.weaveracer.game.sim.FUNNEL_HALF
import com.weaveracer.game.sim.FUNNEL_FLARE
import kotlin.math.sign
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
        fun tri(a: Int, b: Int, c: Int) { if (a != b && b != c && a != c) { idx += a; idx += b; idx += c } }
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
            // the ground's texture coordinates: world x, z over 4.5 m, exactly the ground shader's (GROUND_VS: vUv = w / 4.5), so the maps run on from the
            // ground into the hill without a seam. A steep face (a wall) would smear them: there they run along the face and up it instead.
            for (k in 0 until n) {
                val x = pos[k * 3]; val y = pos[k * 3 + 1]; val z = pos[k * 3 + 2]
                val nx = d.nor[k * 3]; val ny = d.nor[k * 3 + 1]; val nz = d.nor[k * 3 + 2]
                val flat = kotlin.math.hypot(nx, nz)
                if (abs(ny) >= 0.55f || flat < 1e-4f) { d.uv[k * 2] = x / 4.5f; d.uv[k * 2 + 1] = z / 4.5f }
                else { val tx = -nz / flat; val tz = nx / flat; d.uv[k * 2] = (x * tx + z * tz) / 4.5f; d.uv[k * 2 + 1] = y / 4.5f }
            }
            return d
        }
    }

    /** Rock noise: a few sines of the world position, -1..1 (the same rock from every side, on every phone). */
    private fun rock(x: Double, y: Double, z: Double): Double =
        (sin(x * 0.31 + y * 0.17) * cos(z * 0.27 - y * 0.21) * 0.6 + sin(x * 0.83 - z * 0.71 + y * 0.5) * 0.3 + sin((x + z) * 1.9 + y * 1.3) * 0.1)

    /**
     * The height of a hill's skin at (x, z) = local (u, l): exactly what a pod rides (World.skinAt: the plain + the rise, lifted a hair), or under the
     * plain where the hill ends. (1.9.6: no roughness any more: the skin is ground, smooth, and the pod rides what is drawn.)
     */
    fun skinY(h: Hill, u: Double, l: Double, x: Double, z: Double): Double {
        val r = h.rise(u, l)
        if (r <= 0.0) return groundHeight(x, z) - 0.6
        return groundHeight(x, z) + World.skinOver(r)
    }

    /**
     * A hill with its way: rows along it (a row at each mouth), columns across (left foot .. the way's edge, three over the way, the way's
     * edge .. right foot). The skin covers the whole way where it is roofed and is cut out of it over the cutting, whose walls go down the
     * way's two edges; the arch lines the roofed part and the mouths' faces join it to the skin.
     */
    /** A rock bridge: deck, parapets, ragged flanks and arched underside; each face its own strip, so the edges stay hard. */
    fun bridge(br: Bridge, far: Boolean = false): MeshData {
        val b = B()
        val n = (br.len / (if (far) 6 else 2)).toInt()
        fun section(u: Double): List<Pair<Double, Double>> {
            val h = br.rise(u); val lo = br.under(u); val rim = h + 0.7 * minOf(1.0, h / 2.0); val w = br.half(u)
            val rough = 0.45 * kotlin.math.sin(u * 0.9) * kotlin.math.sin(u * 0.37 + 1.0)
            return listOf(-w - 0.4 - rough to lo, -w to rim, -w + 0.5 to rim, -w + 0.5 to h, w - 0.5 to h, w - 0.5 to rim, w to rim, w + 0.4 + rough to lo).map { it.first to it.second + br.lean(u, it.first) }
        }
        for (k in 0 until 8) {
            val rows = (0..n).map { i ->
                val u = -br.len / 2 + br.len * i / n
                val sec = section(u); val a = sec[k]; val c = sec[(k + 1) % 8]
                val nl = -(c.second - a.second); val ny = c.first - a.first
                val e = 0.25; val before = section(u - e); val after = section(u + e)
                val turn = (br.bow(u + e) - br.bow(u - e)) / (2 * e)
                fun v(p: Pair<Double, Double>, j: Int): Int {
                    fun yAt(v: Double, h: Double) = Bridges.base(br.x + br.dx * v - br.dz * (p.first + br.bow(v)), br.z + br.dz * v + br.dx * (p.first + br.bow(v))) + h
                    val slope = (yAt(u + e, after[j].second) - yAt(u - e, before[j].second)) / (2 * e)
                    val nu = -(ny * slope + nl * turn)
                    val across = p.first + br.bow(u)
                    val x = br.x + br.dx * u - br.dz * across; val z = br.z + br.dz * u + br.dx * across
                    return b.v(x, Bridges.base(x, z) + p.second, z, br.dx * nu - br.dz * nl, ny, br.dz * nu + br.dx * nl)
                }
                v(a, k) to v(c, (k + 1) % 8)
            }
            for (i in 0 until n) b.quad(rows[i].first, rows[i + 1].first, rows[i + 1].second, rows[i].second)
        }
        return b.build()
    }

    /** The cave: the roof's top with the opening left out, the ceiling, and the walls and cliffs down to the ground. */
    fun cave(far: Boolean = false): MeshData {
        val b = B()
        val h = Cave.hill
        val ss = if (far) 40 else 80; val ls = if (far) 32 else 64
        val seen = HashMap<List<Double>, Int>()
        fun at(s: Double, l: Double, y: Double, wy: Double, ws: Double = 0.0, wl: Double = 0.0): Int {
            val i = RaceTrack.indexAt(Cave.S0 + s)
            val off = Cave.S0 + s - RaceTrack.along[i]
            val x = RaceTrack.xs[i] + RaceTrack.dxs[i] * off - RaceTrack.dzs[i] * l
            val z = RaceTrack.zs[i] + RaceTrack.dzs[i] * off + RaceTrack.dxs[i] * l
            return seen.getOrPut(listOf(s, l, y, wy, ws, wl)) { b.v(x, groundHeight(x, z) + y, z, RaceTrack.dxs[i] * ws - RaceTrack.dzs[i] * wl, wy, RaceTrack.dzs[i] * ws + RaceTrack.dxs[i] * wl) }
        }
        val ds = Cave.LEN / ss; val dl = 96.0 / ls
        fun solid(i: Int, j: Int) = !h.inCave((i + .5) * ds, -48 + (j + .5) * dl)
        for (i in 0 until ss) for (j in 0 until ls) {
            val s0 = i * ds; val s1 = s0 + ds; val l0 = -48 + j * dl; val l1 = l0 + dl
            val sm = s0 + ds / 2; val lm = l0 + dl / 2
            val inside = !solid(i, j)
            // a corner inside the opening is pulled onto its contour; only a cell wholly inside is left out
            val corners = listOf(s0 to l0, s1 to l0, s1 to l1, s0 to l1)
            val cut = corners.all { h.open(it.first, it.second) }
            fun snap(p: Pair<Double, Double>): Pair<Double, Double> {
                val o = h.holes.firstOrNull { it.contains(p.first, p.second) } ?: return p
                return o.rim(kotlin.math.atan2((p.second - o.l) / o.rl, (p.first - o.s) / o.rs))
            }
            fun sheet(wy: Double, y: (Double, Double) -> Double) {
                val v = corners.map { val (s, l) = snap(it); at(s, l, y(s, l), wy) }
                b.quad(v[0], v[1], v[2], v[3])
            }
            if (!cut) sheet(1.0) { s, l -> h.top(s, l) }
            if (inside && !cut) {   // lit by its own slope, so the lumps and blocks of the rock show
                val e = 0.3
                val v = corners.map { val (s, l) = snap(it); at(s, l, h.ceiling(s, l), -1.0, (h.ceiling(s + e, l) - h.ceiling(s - e, l)) / (2 * e), (h.ceiling(s, l + e) - h.ceiling(s, l - e)) / (2 * e)) }
                b.quad(v[0], v[1], v[2], v[3])
            }
            // walls between the cave and the rock, cliffs at the two ends
            fun wall(sa: Double, la: Double, sb: Double, lb: Double, hi: (Double, Double) -> Double, ws: Double = 0.0, wl: Double = 0.0) {
                    val bands = if (far) 1 else 3
                    fun p(sp: Double, lp: Double, k: Int): Int {
                        val y = hi(sp, lp) * k / bands
                        val deep = if (k == 0 || k == bands) 0.0 else wl * (0.35 + 0.35 * kotlin.math.sin(sp * 1.3 + k * 2.1))
                        return at(sp, lp - deep, y, 0.0, ws, wl)
                    }
                    for (k in 0 until bands) b.quad(p(sa, la, k), p(sb, lb, k), p(sb, lb, k + 1), p(sa, la, k + 1))
            }
            if (inside && j > 0 && solid(i, j - 1)) wall(s0, l0, s1, l0, { s, l -> h.ceiling(s, l) }, wl = 1.0)
            if (inside && j < ls - 1 && solid(i, j + 1)) wall(s0, l1, s1, l1, { s, l -> h.ceiling(s, l) }, wl = -1.0)
            for ((edge, end) in listOf(0 to s0, ss - 1 to s1)) if (i == edge) {
                if (!inside) wall(end, l0, end, l1, { s, l -> h.top(s, l) }, ws = if (edge == 0) -1.0 else 1.0)
                else {
                    val out = if (edge == 0) -1.0 else 1.0
                    b.quad(at(end, l0, h.ceiling(end, l0), 0.0, out), at(end, l1, h.ceiling(end, l1), 0.0, out), at(end, l1, h.top(end, l1), 0.0, out), at(end, l0, h.top(end, l0), 0.0, out))
                }
            }
        }
        // the rim of each opening: the rock's inner wall from the roof's top down to the ceiling
        val rimN = if (far) 24 else 48
        for (o in h.holes) for (k in 0 until rimN) {
            val (sa, la) = o.rim(2 * Math.PI * k / rimN); val (sb, lb) = o.rim(2 * Math.PI * (k + 1) / rimN)
            fun rv(s: Double, l: Double, up: Boolean) = at(s, l, if (up) h.top(s, l) else h.ceiling(s, l), 0.0, o.s - s, o.l - l)
            b.quad(rv(sa, la, true), rv(sb, lb, true), rv(sb, lb, false), rv(sa, la, false))
        }
        // the jump inside
        for (lip in h.lips) for (i in 0 until 8) for (j in 0 until 13) {
            val s0 = lip - 13.0 + 13.0 * i / 8; val s1 = lip - 13.0 + 13.0 * (i + 1) / 8
            val l0 = -8.0 + j; val l1 = l0 + 1.0
            b.quad(at(s0, l0, h.floor(s0, l0), 1.0), at(s1, l0, h.floor(s1, l0), 1.0), at(s1, l1, h.floor(s1, l1), 1.0), at(s0, l1, h.floor(s0, l1), 1.0))
        }
        // the halls' ledges
        for (o in h.halls) for (i in 0 until 12) for (j in 0 until 12) {
            val s0 = o.s + o.rs * (i - 6) / 7; val s1 = o.s + o.rs * (i - 5) / 7
            val l0 = o.l + o.rl * (j - 6) / 7; val l1 = o.l + o.rl * (j - 5) / 7
            if (h.inCave((s0 + s1) / 2, (l0 + l1) / 2)) b.quad(at(s0, l0, h.ledge(s0, l0) + 0.02, 1.0), at(s1, l0, h.ledge(s1, l0) + 0.02, 1.0), at(s1, l1, h.ledge(s1, l1) + 0.02, 1.0), at(s0, l1, h.ledge(s0, l1) + 0.02, 1.0))
        }
        // the ramp up to the roof
        val na = 10; val nl = 9
        if (h.apron > 0) for (i in 0 until na) for (j in 0 until nl) {
            val s0 = -Cave.APRON + Cave.APRON * i / na; val s1 = s0 + Cave.APRON / na - if (i == na - 1) 0.001 else 0.0
            val l0 = 9.0 + 2.0 * j; val l1 = l0 + 2.0
            b.quad(at(s0, l0, h.top(s0, l0), 1.0), at(s1, l0, h.top(s1, l0), 1.0), at(s1, l1, h.top(s1, l1), 1.0), at(s0, l1, h.top(s0, l1), 1.0))
        }
        return b.build()
    }

    /** A ragged rock arch: a squared-off ring swept from foot to foot; [far] has a quarter of the triangles. */
    fun arch(a: Arch, far: Boolean): MeshData {
        val b = B()
        val n = if (far) 16 else 32; val m = if (far) 8 else 16
        val c = RaceTrack.indexAt(a.s)
        val dx = RaceTrack.dxs[c]; val dz = RaceTrack.dzs[c]
        fun ground(l: Double) = groundHeight(RaceTrack.xs[c] - dz * l, RaceTrack.zs[c] + dx * l)
        val left = ground(-a.w); val right = ground(a.w)
        val ids = Array(n + 1) { i ->
            val t = -0.12 + (PI + 0.24) * i / n
            IntArray(m) { j ->
                val f = 2 * PI * j / m
                val rough = 1.0 + 0.2 * sin(5 * t + a.seed) * sin(3 * f + a.seed) + 0.12 * sin(11 * t + 2 * f)
                val out = a.r * rough * cos(f)
                val along = a.d * sign(sin(f)) * abs(sin(f)).pow(0.4) * (1.0 + 0.08 * sin(7 * t + a.seed))
                val l = (a.w + out) * cos(t)
                val y = left + (right - left) * (1 - cos(t)) / 2 + (a.h + out) * sin(t)
                b.v(RaceTrack.xs[c] + dx * along - dz * l, y, RaceTrack.zs[c] + dz * along + dx * l,
                    -dz * cos(t) * cos(f) + dx * sin(f), sin(t) * cos(f), dx * cos(t) * cos(f) + dz * sin(f))
            }
        }
        for (i in 0 until n) for (j in 0 until m) b.quad(ids[i][j], ids[i + 1][j], ids[i + 1][(j + 1) % m], ids[i][(j + 1) % m])
        return b.build()
    }

    /** A rounded hill over a tube's mouth, two closed banks leading in, and (with [end] 0) the lake bed's boulders. */
    fun tubeMouth(k: Lake, end: Int): MeshData {
        val b = B()
        val dir = if (end == 0) 1.0 else -1.0
        val mouth = if (end == 0) 0.0 else k.tubeLen
        fun at(u: Double, l: Double, y: Double, ny: Double = 1.0) = b.v(k.ax + k.dx * u + k.dz * l, y, k.az + k.dz * u - k.dx * l, k.dz * l * .05, ny, -k.dx * l * .05)
        // the cave: it starts CAVE_OUT in front of the mouth, flared, meets the glass at the mouth and hugs it on inwards
        val n = 32; val m = 16
        val cy = World.tubeAxisY(k, mouth)
        fun ring(out: Double, rad: (Double) -> Double, up: Double) = IntArray(n + 1) { i ->
            val t = -0.2 + (PI + 0.4) * i / n
            val rr = rad(t)
            at(mouth - dir * out, rr * cos(t), cy + rr * sin(t), up * sin(t))
        }
        fun join(p: IntArray, q: IntArray) { for (i in 0 until n) b.quad(p[i], q[i], q[i + 1], p[i + 1]) }
        // inside: from the front to the mouth
        val inner = Array(9) { j ->
            val out = CAVE_OUT * (1 - j / 8.0)
            val flare = (out / CAVE_OUT).pow(2)
            ring(out, { t -> TUBE_R + 0.4 + 4.0 * flare + 0.35 * flare * sin(9 * t + j) }, -1.0)
        }
        for (j in 0 until 8) { join(inner[j], inner[j + 1]); join(inner[j + 1], inner[j]) }
        // outside: a rounded rock back over it all, down to the ground behind the mouth
        val outer = Array(m + 1) { j ->
            val q = j.toDouble() / m
            val out = CAVE_OUT - (CAVE_OUT + 18.0) * q
            val flare = (out.coerceAtLeast(0.0) / CAVE_OUT).pow(2)
            val swell = sin(PI * (0.14 + 0.86 * q))
            ring(out, { t -> TUBE_R + 0.6 + 4.0 * flare + swell * (7.0 + 1.6 * sin(5 * t + end) * sin(7 * q) + 0.8 * sin(13 * t + 9 * q)) }, 1.0)
        }
        join(inner[0], outer[0])   // the front lip
        for (j in 0 until m) join(outer[j], outer[j + 1])
        // the banks: a hump across, falling to nothing at the far end
        for (side in intArrayOf(-1, 1)) {
            val rows = Array(33) { i ->
                val q = i / 32.0
                val out = FUNNEL_LEN * q
                val u = mouth - dir * out
                val tall = 11.0 * cos(PI / 2 * q).pow(1.4) * (1 + 0.18 * sin(17 * q + side))
                IntArray(9) { j ->
                    val c = j / 8.0
                    val l = side * (FUNNEL_HALF + FUNNEL_FLARE * out + 13.0 * c)
                    val x = k.ax + k.dx * u + k.dz * l; val zz = k.az + k.dz * u - k.dx * l
                    at(u, l, groundHeight(x, zz) - 0.4 + tall * sin(PI * c).pow(1.3), 1.0)
                }
            }
            for (i in 0 until 32) for (j in 0 until 8) b.quad(rows[i][j], rows[i + 1][j], rows[i + 1][j + 1], rows[i][j + 1])
        }
        if (end == 0) for (r in 0 until 70) {
            val u = k.tubeLen * (0.1 + 0.8 * ((r * 0.618) % 1.0))
            val l = (if (r % 2 == 0) 1 else -1) * (TUBE_R + 9.0 + (r * 37 % 61)) + World.tubeBend(k, u - k.tubeLen / 2)
            val size = 2.0 + (r * 13 % 7)
            val x = k.ax + k.dx * u + k.dz * l; val zz = k.az + k.dz * u - k.dx * l
            val g = groundHeight(x, zz)
            val top = at(u, l, g + size * 0.9)
            val foot = IntArray(7) { i ->
                val t = 2 * PI * i / 7
                val rr = size * (1 + 0.35 * sin(3 * t + r))
                at(u + rr * cos(t), l + rr * sin(t), g - 0.8, 0.3)
            }
            for (i in 0 until 7) b.tri(foot[i], foot[(i + 1) % 7], top)
        }
        return b.build()
    }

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

    /**
     * A canyon's two walls (1.9.6: ground, ridden over): from the floor's edge an inner face, a top, and a long bank down on the outside, with the same
     * heights World.canyonWall gives a pod's ride; they run down to nothing at the ends and the foot goes under the plain.
     */
    fun canyon(c: Canyon): MeshData {
        val b = B()
        val rx = c.dz; val rz = -c.dx
        val stations = 53
        // the cross-section: m out from the floor's edge. Close together up the face, wider over the top and down the bank
        val offs = ArrayList<Double>()
        for (o in doubleArrayOf(0.0, 0.4, 0.9, 1.5, 2.2, 3.0, 4.0, 5.5, CANYON_FACE + CANYON_TOP)) offs += o
        for (i in 1..10) offs += CANYON_FACE + CANYON_TOP + CANYON_SLOPE * i / 10
        for (side in intArrayOf(-1, 1)) {
            val grid = Array(stations) { IntArray(offs.size) }
            for (i in 0 until stations) {
                val u = -CANYON_LEN / 2 + CANYON_LEN * i / (stations - 1)
                val off = c.offset(u)
                val endK = World.canyonEnd(u)
                for ((k, o) in offs.withIndex()) {
                    val lat = off + side * (CANYON_HALF + o)
                    val px = c.x + c.dx * u + rx * lat; val pz = c.z + c.dz * u + rz * lat
                    val r = World.canyonWall(o) * endK
                    val y = if (r <= 0.0) groundHeight(px, pz) - 0.6 else groundHeight(px, pz) + World.skinOver(r)
                    // the face looks into the canyon, the top up, the bank out and up
                    val toFloor = if (o < CANYON_FACE + CANYON_TOP * 0.5) 2.0 else -0.3
                    grid[i][k] = b.v(px, y, pz, -side * rx * toFloor, 1.0, -side * rz * toFloor)
                }
            }
            for (i in 0 until stations - 1) for (k in 0 until offs.size - 1) b.quad(grid[i][k], grid[i + 1][k], grid[i + 1][k + 1], grid[i][k + 1])
        }
        return b.build()
    }

    /** A lake's glass tube: a cylinder of TUBE_R round its way, its axis TUBE_AXIS over the ground under it: half buried in the lake's bottom. */
    fun tube(k: Lake): MeshData {
        val b = B()
        val n = (k.tubeLen / 1.0).toInt() + 1; val seg = 64
        val rx = k.dz; val rz = -k.dx
        val ring = Array(n) { IntArray(seg + 1) }
        for (i in 0 until n) {
            val (p, _, rt, up) = World.tubeFrame(k, k.tubeLen * i / (n - 1))
            for (j in 0..seg) {
                val a = 2 * PI * j / seg
                val l = cos(a) * TUBE_R; val h = sin(a) * TUBE_R
                val ox = rt[0] * l + up[0] * h; val oy = up[1] * h; val oz = rt[2] * l + up[2] * h
                ring[i][j] = b.v(p[0] + ox, p[1] + oy, p[2] + oz, ox, oy, oz)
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
        var u = 12.0
        while (u < k.tubeLen - 6) { out += doubleArrayOf(u); u += 12.0 }
        return out
    }

}
