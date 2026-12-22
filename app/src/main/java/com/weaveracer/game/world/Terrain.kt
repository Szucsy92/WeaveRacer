/*
 * Weave Racer - world/Terrain.kt
 * The Terrain System: the ground of a course as ONE baked height grid. The renderer uploads this very grid and draws its triangles, the physics touches
 * the same triangles ([Terrain.height] interpolates on them), the trees are seated on it: what is seen is what is ridden. There is no second
 * formula anywhere, on the CPU or in a shader.
 *
 * [TerrainBuilder] makes it from the course's line: the country between the ways is spread from the line's own heights (so a course that climbs 300 m
 * stands on a mountain, not on stilts), rolls and ridges away from the way, and is brought exactly to the way under it.
 */
package com.weaveracer.game.world

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

class Terrain(val x0: Double, val z0: Double, val nx: Int, val nz: Int) {
    companion object {
        /** The grid's step (m), and how many steps a chunk has (the renderer draws and culls by chunks). */
        const val STEP = 2.0
        const val CHUNK = 32
        /** How [lat] counts: this value is the edge of the way, 255 is twice its half width or more. */
        const val EDGE = 127.5
    }
    /** The height at every node (row by row, z then x). */
    val h = FloatArray(nx * nz)
    /** Four bytes a node for the ground's look: how far across the way (0 the line, [EDGE] its edge), how dark (a cave), how worn (the way), how damp (hollows). */
    val look = ByteArray(nx * nz * 4)
    var low = 0.0; var high = 0.0
    val x1 get() = x0 + (nx - 1) * STEP
    val z1 get() = z0 + (nz - 1) * STEP

    fun node(i: Int, j: Int) = h[j.coerceIn(0, nz - 1) * nx + i.coerceIn(0, nx - 1)].toDouble()

    /** The ground's height at (x, z): on the triangle that is drawn there. Past the rim the edge goes on. */
    fun height(x: Double, z: Double): Double {
        val a = ((x - x0) / STEP).coerceIn(0.0, nx - 1.0001); val b = ((z - z0) / STEP).coerceIn(0.0, nz - 1.0001)
        val i = a.toInt(); val j = b.toInt(); val fx = a - i; val fz = b - j
        val k = j * nx + i
        val p10 = h[k + 1].toDouble(); val p01 = h[k + nx].toDouble()
        return if (fx + fz <= 1) { val p00 = h[k].toDouble(); p00 + (p10 - p00) * fx + (p01 - p00) * fz }
        else { val p11 = h[k + nx + 1].toDouble(); p11 + (p01 - p11) * (1 - fx) + (p10 - p11) * (1 - fz) }
    }
    /** The ground's soft normal at (x, z) (from the slopes over one step each way): what the eye sees shaded, and what an orb rolls by. */
    fun normal(x: Double, z: Double, out: V3): V3 {
        val e = STEP * 0.75
        return out.set(height(x - e, z) - height(x + e, z), 2 * e, height(x, z - e) - height(x, z + e)).unit()
    }
    fun inside(x: Double, z: Double) = x > x0 + 1 && x < x1 - 1 && z > z0 + 1 && z < z1 - 1
    /** The look bytes as drawn (nearest node). */
    fun dark(x: Double, z: Double): Double { val i = ((x - x0) / STEP + .5).toInt().coerceIn(0, nx - 1); val j = ((z - z0) / STEP + .5).toInt().coerceIn(0, nz - 1); return (look[(j * nx + i) * 4 + 1].toInt() and 255) / 255.0 }
}

/** The ground and the country it was made from ([bare]: before the ways were cut into it, for the tops of the caves and the trees). */
class Ground(val terrain: Terrain, val bare: FloatArray) {
    fun bareHeight(x: Double, z: Double): Double {
        val t = terrain
        val a = ((x - t.x0) / Terrain.STEP).coerceIn(0.0, t.nx - 1.0001); val b = ((z - t.z0) / Terrain.STEP).coerceIn(0.0, t.nz - 1.0001)
        val i = a.toInt(); val j = b.toInt(); val fx = a - i; val fz = b - j; val k = j * t.nx + i
        return (bare[k] * (1 - fx) + bare[k + 1] * fx) * (1 - fz) + (bare[k + t.nx] * (1 - fx) + bare[k + t.nx + 1] * fx) * fz
    }
}

/** A small ground of its own from a formula: [chunks] x [chunks] chunks round (x, z), no way on it. */
object TerrainPatch {
    fun bake(x: Double, z: Double, chunks: Int, f: (Double, Double) -> Double): Terrain {
        val block = Terrain.CHUNK * Terrain.STEP; val n = chunks * Terrain.CHUNK + 1
        val t = Terrain(floor(x / block - chunks / 2.0 + 0.5) * block, floor(z / block - chunks / 2.0 + 0.5) * block, n, n)
        for (j in 0 until n) for (i in 0 until n) { t.h[j * n + i] = f(t.x0 + i * Terrain.STEP, t.z0 + j * Terrain.STEP).toFloat(); val k = (j * n + i) * 4; t.look[k] = -1; t.look[k + 3] = 90 }
        t.low = t.h.min().toDouble(); t.high = t.h.max().toDouble()
        return t
    }
}

object TerrainBuilder {
    private const val MARGIN = 170.0
    private const val COARSE = 8          // the country is spread on every 8th node
    private const val REACH = 78.0        // how far from the line the ground may be brought to it (m)

    fun build(spec: CourseSpec, route: Route): Ground {
        var ax = 1e9; var bx = -1e9; var az = 1e9; var bz = -1e9
        for (l in route.lines) for (i in 0 until l.n) { ax = min(ax, l.x[i]); bx = max(bx, l.x[i]); az = min(az, l.z[i]); bz = max(bz, l.z[i]) }
        val block = Terrain.CHUNK * Terrain.STEP
        val x0 = floor((ax - MARGIN) / block) * block; val z0 = floor((az - MARGIN) / block) * block
        val nx = ceil((bx + MARGIN - x0) / block).toInt() * Terrain.CHUNK + 1; val nz = ceil((bz + MARGIN - z0) / block).toInt() * Terrain.CHUNK + 1
        val t = Terrain(x0, z0, nx, nz)
        val bare = country(spec, route, t)
        cut(route, t, bare)
        var lo = 1e9; var hi = -1e9
        for (v in t.h) { if (v < lo) lo = v.toDouble(); if (v > hi) hi = v.toDouble() }
        t.low = lo; t.high = hi
        return Ground(t, bare)
    }

    /** The land as if no way had been cut into it. */
    private fun country(spec: CourseSpec, route: Route, t: Terrain): FloatArray {
        val c = spec.country
        val cx = (t.nx - 1) / COARSE + 1; val cz = (t.nz - 1) / COARSE + 1
        // the heights the line has every 30 m: the land goes through them
        val px = ArrayList<Double>(); val py = ArrayList<Double>(); val pz = ArrayList<Double>()
        for (l in route.lines) { var i = 0; while (i < l.n) { if (!l.ring[i] && (l.way[i] == Way.GROUND || l.way[i] == Way.CAVE)) { px += l.x[i]; py += l.y[i]; pz += l.z[i] }; i += 15 } }
        val base = DoubleArray(cx * cz); val away = DoubleArray(cx * cz)
        val np = px.size
        val ox = px.toDoubleArray(); val oy = py.toDoubleArray(); val oz = pz.toDoubleArray()
        for (j in 0 until cz) for (i in 0 until cx) {
            val x = t.x0 + i * COARSE * Terrain.STEP; val z = t.z0 + j * COARSE * Terrain.STEP
            var s = 0.0; var w = 0.0; var d0 = 1e18
            for (k in 0 until np) { val dx = ox[k] - x; val dz = oz[k] - z; val d2 = dx * dx + dz * dz; if (d2 < d0) d0 = d2; val q = d2 + 500.0; val g = 1.0 / (q * q); s += oy[k] * g; w += g }
            base[j * cx + i] = s / w; away[j * cx + i] = sqrt(d0)
        }
        val whole = soft(base, cx, cz, t); val off = soft(away, cx, cz, t)
        val out = FloatArray(t.nx * t.nz)
        for (j in 0 until t.nz) for (i in 0 until t.nx) {
            val x = t.x0 + i * Terrain.STEP; val z = t.z0 + j * Terrain.STEP
            val d = max(0.0, off[j * t.nx + i].toDouble())
            // the land comes to life away from the way (near it, only a little: a rolling verge)
            val live = 0.16 + 0.84 * ramp(14.0, 95.0, d)
            val round = Noise.fbm(x / c.scale, z / c.scale, c.seed, 4)
            val sharp = if (c.crag > 0) Noise.ridged(x / (c.scale * 1.3), z / (c.scale * 1.3), c.seed + 7, 4) * 2 - 0.7 else 0.0
            var y = whole[j * t.nx + i] + c.relief * mix(round, sharp, c.crag) * live
            for (l in spec.lands) { val q = hypot(x - l.x, z - l.z) / l.radius; if (q < 1) { val k = 1 - q * q; y += l.height * (if (l.sharp > 1) k.pow(l.sharp) else k * k * (3 - 2 * k)) * (0.85 + 0.3 * sharp * 0.5) } }
            // the rim of the map: the land climbs to it, so the world ends in hills
            val e = min(min(i, t.nx - 1 - i), min(j, t.nz - 1 - j)) * Terrain.STEP
            y += c.rim * (1 - ramp(0.0, MARGIN - 30, e)) * (0.7 + 0.5 * Noise.value(x / 90, z / 90, c.seed + 5))
            out[j * t.nx + i] = y.toFloat()
        }
        for (l in spec.lakes) each(t, l.x, l.z, l.radius + 30) { k, x, z ->
            val q = hypot(x - l.x, z - l.z) / l.radius; val y = out[k].toDouble()
            out[k] = (if (q < 1) mix(l.level + 1.2, l.level - l.depth, (1 - q * q).pow(0.8) * (1 - 0.10 * Noise.fbm(x / 30, z / 30, c.seed + 3, 3)))
                else mix(y, l.level + 1.2, 1 - ramp(1.0, 1.0 + 30 / l.radius, q))).toFloat()
        }
        // the massifs over the caves: the mountain stands over the roof, thick enough to carry it
        for (l in route.lines) {
            val runs = ArrayList<IntRange>(); var a = -1
            for (i in 0 until l.n) { val cave = l.roof[i] > 0; if (cave && a < 0) a = i; if (a >= 0 && (!cave || i == l.n - 1)) { runs += a..(i - 1); a = -1 } }
            for (r in runs) mound(t, l, r, out, c.seed)
        }
        // the ravines
        val m = route.main
        class Cut(val i0: Int, val i1: Int, val depth: Double, val reach: Double)
        val cuts = spec.ravines.map { Cut(m.atKnot(it.from), m.atKnot(it.to), it.depth, it.reach) } +
            spec.jumps.filter { it.depth > 0 }.map { j -> val i = m.atKnot(j.at); Cut(i, m.at(m.s[i] + j.gap), j.depth, j.reach) }
        for ((ri, r) in cuts.withIndex()) {
            val i0 = r.i0; val i1 = r.i1; val mid = m.wrap((i0 + i1) / 2)
            val dl = hypot(m.tx[mid], m.tz[mid]); val dx = m.tx[mid] / dl; val dz = m.tz[mid] / dl
            val hx = (m.x[i0] + m.x[i1]) / 2; val hz = (m.z[i0] + m.z[i1]) / 2
            val a = hypot(m.x[i1] - m.x[i0], m.z[i1] - m.z[i0]) / 2
            val floorY = min(m.y[i0], m.y[i1]) - r.depth
            each(t, hx, hz, r.reach + a + 20) { k, x, z ->
                val u = (x - hx) * dx + (z - hz) * dz; val v = (x - hx) * -dz + (z - hz) * dx
                // its walls wander away from the line and it opens out, then it climbs and closes: a valley cut by water, no trench
                val far = abs(v)
                val wob = 16.0 * Noise.fbm(v / 34, ri * 9.1, c.seed + 21, 3) * ramp(8.0, 40.0, far) + 0.25 * v * Noise.dice(ri, 1, c.seed) * (if (ri % 2 == 0) 1 else -1)
                val open = a + 16 * ramp(10.0, 60.0, far) * (0.4 + 0.9 * Noise.value(v / 45, ri + 4.4, c.seed + 9)) * (1 - ramp(0.5, 1.0, far / r.reach))
                val edge = open * (1 - 0.7 * ramp(0.55, 1.0, far / r.reach)) - abs(u + wob)
                val steep = mix(6.5, 20.0, ramp(16.0, 70.0, far))
                val w = ramp(-steep * 0.25, steep, edge) * (1 - ramp(0.40, 1.0, far / r.reach + 0.08 * Noise.value(u / 20, v / 20, c.seed + 2)))
                if (w > 0) out[k] = min(out[k].toDouble(), mix(out[k].toDouble(), floorY + 4 * Noise.fbm(x / 14, z / 14, c.seed + 33, 2), w)).toFloat()
            }
        }
        return out
    }

    /** The coarse grid spread over the fine one with a cubic, rows first, then columns (no creases). */
    private fun soft(a: DoubleArray, cx: Int, cz: Int, t: Terrain): FloatArray {
        val w = Array(COARSE) { val f = it.toDouble() / COARSE; doubleArrayOf(((-f + 2) * f - 1) * f / 2, ((3 * f - 5) * f * f + 2) / 2, ((-3 * f + 4) * f + 1) * f / 2, (f - 1) * f * f / 2) }
        val row = DoubleArray(t.nx * cz)
        for (j in 0 until cz) for (i in 0 until t.nx) { val c = i / COARSE; val q = w[i % COARSE]; var v = 0.0; for (k in 0..3) v += q[k] * a[j * cx + (c + k - 1).coerceIn(0, cx - 1)]; row[j * t.nx + i] = v }
        val out = FloatArray(t.nx * t.nz)
        for (j in 0 until t.nz) { val c = j / COARSE; val q = w[j % COARSE]; for (i in 0 until t.nx) { var v = 0.0; for (k in 0..3) v += q[k] * row[(c + k - 1).coerceIn(0, cz - 1) * t.nx + i]; out[j * t.nx + i] = v.toFloat() } }
        return out
    }

    private inline fun each(t: Terrain, x: Double, z: Double, r: Double, f: (Int, Double, Double) -> Unit) {
        val i0 = max(0, floor((x - r - t.x0) / Terrain.STEP).toInt()); val i1 = min(t.nx - 1, ceil((x + r - t.x0) / Terrain.STEP).toInt())
        val j0 = max(0, floor((z - r - t.z0) / Terrain.STEP).toInt()); val j1 = min(t.nz - 1, ceil((z + r - t.z0) / Terrain.STEP).toInt())
        for (j in j0..j1) for (i in i0..i1) { val px = t.x0 + i * Terrain.STEP; val pz = t.z0 + j * Terrain.STEP; if ((px - x) * (px - x) + (pz - z) * (pz - z) <= r * r) f(j * t.nx + i, px, pz) }
    }

    private fun mound(t: Terrain, l: Line, r: IntRange, out: FloatArray, seed: Int) {
        val near = HashMap<Int, DoubleArray>()   // node -> (distance squared, sample)
        for (i in r step 2) each(t, l.x[i], l.z[i], 84.0) { k, x, z ->
            val d = (x - l.x[i]) * (x - l.x[i]) + (z - l.z[i]) * (z - l.z[i])
            val o = near[k]; if (o == null) near[k] = doubleArrayOf(d, i.toDouble()) else if (d < o[0]) { o[0] = d; o[1] = i.toDouble() }
        }
        for ((k, v) in near) {
            val i = v[1].toInt(); val d = sqrt(v[0])
            val x = t.x0 + (k % t.nx) * Terrain.STEP; val z = t.z0 + (k / t.nx) * Terrain.STEP
            // past its ends the mountain falls off in front of the mouth, along its sides it runs out gently
            val dl = hypot(l.tx[i], l.tz[i]).coerceAtLeast(0.2); val ox = x - l.x[i]; val oz = z - l.z[i]
            val out1 = (ox * l.tx[i] + oz * l.tz[i]) / dl * (if (i <= r.first + 1) -1 else 1); val end = i <= r.first + 1 || i >= r.last - 2
            val wild = 6 * Noise.fbm(x / 22, z / 22, seed + 61, 2)
            val side = if (end) abs(-ox * l.tz[i] + oz * l.tx[i]) / dl else d
            val w = (1 - ramp(l.half[i] + 14.0, 84.0, side + wild)) * (if (end) 1 - ramp(4.0, 40.0, out1 + wild * 0.6) else 1.0)
            if (w <= 0) continue
            val top = l.y[i] + l.roof[i] + 9.0 + 9.0 * (0.5 + 0.5 * Noise.fbm(x / 38, z / 38, seed + 57, 3))
            if (top > out[k]) out[k] = mix(out[k].toDouble(), top, w).toFloat()
        }
    }

    /** Brings the ground to the ways, and writes what the ground looks like there. */
    private fun cut(route: Route, t: Terrain, bare: FloatArray) {
        val size = t.nx * t.nz
        // for every node the nearest place on up to three different stretches of the course (two levels, two arms of a switchback, a fork)
        val slots = 3
        val dist = FloatArray(size * slots) { 1e9f }; val who = IntArray(size * slots) { -1 }
        for ((li, l) in route.lines.withIndex()) for (i in 0 until l.n) {
            if (l.ring[i]) continue
            each(t, l.x[i], l.z[i], REACH) { k, x, z ->
                val d = hypot(x - l.x[i], z - l.z[i]).toFloat()
                var slot = -1
                for (s in 0 until slots) { val w = who[k * slots + s]; if (w >= 0 && w / Route.STRIDE == li) { var g = abs(l.s[i] - l.s[w % Route.STRIDE]); if (l.closed) g = min(g, l.length - g); if (g < 90) { slot = s; break } } }
                if (slot < 0) { var worst = 0; for (s in 1 until slots) if (dist[k * slots + s] > dist[k * slots + worst]) worst = s; slot = worst }
                if (d < dist[k * slots + slot]) { dist[k * slots + slot] = d; who[k * slots + slot] = li * Route.STRIDE + i }
            }
        }
        // how far (m) every place of a line is from where the ground carries it (0 on the ground): the violet edge runs out over the first metres of a pipe, a ribbon or a bridge
        val off = route.lines.map { l -> val d = DoubleArray(l.n) { if (l.way[it] == Way.GROUND || l.way[it] == Way.CAVE) 0.0 else 1e9 }
            for (turn in 0..1) { for (i in 0 until l.n) { val e = l.wrap(i - 1); d[i] = min(d[i], d[e] + LINE_STEP) }; for (i in l.n - 1 downTo 0) { val e = l.wrap(i + 1); d[i] = min(d[i], d[e] + LINE_STEP) } }; d }
        val f = DoubleArray(slots); val w = DoubleArray(slots); val q = DoubleArray(slots)
        for (k in 0 until size) {
            val x = t.x0 + (k % t.nx) * Terrain.STEP; val z = t.z0 + (k / t.nx) * Terrain.STEP
            val b = bare[k].toDouble()
            var c = 0; var lat = 2.0; var dark = 0.0; var under = 1e9
            for (s in 0 until slots) {
                val p = who[k * slots + s]; if (p < 0) continue
                val l = route.lines[p / Route.STRIDE]; val i = p % Route.STRIDE
                val wy = l.way[i]
                if (wy != Way.GROUND && wy != Way.CAVE && wy != Way.PIPE) {
                    // under a deck, a ribbon or a leap the ground keeps clear of it
                    val d = dist[k * slots + s]; val clear = l.half[i] + 3.0; val gone = off[p / Route.STRIDE][i]
                    if (gone < 20 && wy != Way.AIR) lat = min(lat, d / l.half[i] + ramp(1.0, 9.0, gone) * 2)
                    if (d < clear + 14) under = min(under, l.y[i] - (if (wy == Way.AIR) 4.0 else 3.2) + 26 * ramp(clear, clear + 14, d.toDouble()))
                    continue
                }
                // the exact foot on the line between the samples, and how far across
                val dl = hypot(l.tx[i], l.tz[i]).coerceAtLeast(0.2); val dx = l.tx[i] / dl; val dz = l.tz[i] / dl
                val ox = x - l.x[i]; val oz = z - l.z[i]
                val along = ox * dx + oz * dz; val side = -ox * dz + oz * dx
                // past the end of the ground (the next sample is a drop or a deck): nothing of it reaches on
                val nxt = l.wrap(i + (if (along > 0) 1 else -1))
                if (abs(along) > 1.3) { val nw = l.way[nxt]; if ((nw == Way.AIR || nw == Way.DECK || nw == Way.RIBBON) && !l.ring[nxt]) continue; if (!l.closed && nxt == i) { if (abs(along) > 40) continue } }
                val half = l.half[i]; val a = abs(side)
                val held = side.coerceIn(-half - 3, half + 3)
                val slope = l.ty[i] / dl
                val kick = l.kick(l.s[i] + along.coerceIn(-1.0, 1.0), side)
                val tilt = -(l.ux[i] * -dz + l.uz[i] * dx) / max(l.uy[i], 0.3)
                var y = l.y[i] + slope * along.coerceIn(-2.0, 2.0) + tilt * held + kick
                val pipe = wy == Way.PIPE
                // before a pipe's mouth the ground takes the pipe's own shape: a chute that leads into it
                val bowl = l.mouth[i]
                if (bowl > 0) { val e = min(a, PIPE_R * 0.88); y += bowl * (PIPE_R - sqrt(PIPE_R * PIPE_R - e * e)) }
                if (pipe) {   // the ground lies under the glass; at its ends it cradles it, so the chute goes over into the pipe with no step
                    val near = 1 - ramp(4.0, 26.0, off[p / Route.STRIDE][i]); val e = min(a, PIPE_R * 0.88)
                    y = l.y[i] + slope * along.coerceIn(-2.0, 2.0) - 1.2 + near * (PIPE_R - sqrt(PIPE_R * PIPE_R - e * e))
                    lat = min(lat, a / half + ramp(1.0, 9.0, off[p / Route.STRIDE][i]) * 2)
                }
                val rest = if (pipe) 11.0 else half + 1.0 + 2.5 * bowl
                // the verge: a soft shoulder first, then the bank. A deep cutting gets a wider one, so it stays a hillside and no slab
                val deep = abs(b - y); val sh = l.shoulder[i]
                val span = if (l.roof[i] > 0) sh else sh * (0.75 + min(1.4, deep / 40.0)) * (1 + 0.25 * Noise.fbm(x / 17, z / 17, 77, 2))
                f[c] = y
                w[c] = 1 - rampUp((max(a - rest, if (abs(along) > 2) hypot(max(a - rest, 0.0), abs(along)) else 0.0)) / max(span, 4.0))
                q[c] = a / half
                if (!pipe) lat = min(lat, if (abs(along) > 2.5) 2.0 else a / half)
                if (l.dark[i] > 0 && w[c] > 0.02) dark = max(dark, l.dark[i])
                c++
            }
            var y = b
            if (c > 0) {
                var top = 0.0; var sum = 0.0; var acc = 0.0
                for (s in 0 until c) { val e = q[s] * q[s] * q[s]; val g = w[s] * w[s] / (0.004 + e * e); sum += g; acc += g * f[s]; top = max(top, w[s]) }
                if (sum > 0) y = mix(b, acc / sum, top)
            }
            t.h[k] = min(y, under).toFloat()
            t.look[k * 4] = (lat * Terrain.EDGE).coerceIn(0.0, 255.0).toInt().toByte()
            t.look[k * 4 + 1] = (dark * 255).toInt().toByte()
        }
        // a leap's edge: beside it nothing of the bank stands up over it as a tooth. What was the ground a few metres before it goes on level with the ramp
        for (l in route.lines) for (i in 1 until l.n - 1) {
            if (l.way[i] == Way.AIR || l.way[l.wrap(i + 1)] != Way.AIR) continue
            val dl = hypot(l.tx[i], l.tz[i]).coerceAtLeast(0.2); val dx = l.tx[i] / dl; val dz = l.tz[i] / dl
            val back = 9.0; val half = l.half[i]; val from = l.wrap(i - (back / LINE_STEP).toInt()); val low = l.y[from] + l.kick(l.s[from], 0.0)
            val wide = half + 44.0; val r = (wide / Terrain.STEP).toInt() + 2; val ci = ((l.x[i] - t.x0) / Terrain.STEP).toInt(); val cj = ((l.z[i] - t.z0) / Terrain.STEP).toInt()
            val cap = ArrayList<Pair<Int, Float>>()
            for (j in max(0, cj - r)..min(t.nz - 1, cj + r)) for (q in max(0, ci - r)..min(t.nx - 1, ci + r)) {
                val x = t.x0 + q * Terrain.STEP; val z = t.z0 + j * Terrain.STEP; val ox = x - l.x[i]; val oz = z - l.z[i]
                val along = ox * dx + oz * dz; val side = -ox * dz + oz * dx
                if (along < -back || along > 14 || abs(side) > wide) continue
                val base = t.height(x - dx * (along + back), z - dz * (along + back))
                val si = l.wrap(i + (along.coerceAtMost(0.0) / LINE_STEP).toInt())
                val rise = (l.y[si] + l.kick(l.s[si], 0.0) - low) * (1 - ramp(half + 2, half + 16, abs(side)))
                cap += (j * t.nx + q) to (base + max(rise, 0.0) + 0.25).toFloat()
            }
            for ((k, h) in cap) if (t.h[k] > h) t.h[k] = h
        }
        // how damp and how worn: hollows gather, the way is trodden
        for (j in 0 until t.nz) for (i in 0 until t.nx) {
            val k = j * t.nx + i; val r = 4
            val mean = (t.node(i - r, j) + t.node(i + r, j) + t.node(i, j - r) + t.node(i, j + r)) / 4
            val la = t.look[k * 4].toInt() and 255
            t.look[k * 4 + 2] = ((1 - ramp(0.55, 1.25, la / Terrain.EDGE)) * 255).toInt().toByte()
            t.look[k * 4 + 3] = (((mean - t.h[k]) * 0.16 + 0.35).coerceIn(0.0, 1.0) * 255).toInt().toByte()
        }
    }
    /** From the verge up the bank: soft at the foot, then steady, soft at the top. */
    private fun rampUp(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }
}
