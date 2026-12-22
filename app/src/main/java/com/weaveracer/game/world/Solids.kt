/*
 * Weave Racer - world/Solids.kt
 * What stands on, over and in the ground: the vaults of the caves with the mountain over them, the rock decks (bridges, ledges, upper levels), the
 * ribbons (loops, corkscrews), the glass pipes and the boulders. Each is a triangle mesh, and the SAME triangles are drawn and touched
 * ([Collision]): nothing solid is invisible and nothing seen is hollow.
 */
package com.weaveracer.game.world

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What a mesh is made of (how it is drawn, and how it is ridden). */
enum class Stuff {
    /** The mountain's rock (vaults, decks, boulders). */
    ROCK,
    /** The mountain's own surface over a cave (grass, snow, soil by its slope, like the ground). */
    LAND,
    /** A guided ribbon: it holds the orb, whichever way is up. */
    RIBBON,
    /** The glass of a pipe: it holds the orb too. */
    GLASS,
}

/** A mesh in world space. [data]: per vertex across the way (1 = its edge, 2 or more = off it), metres along it, how dark it is there (a cave), 0. */
class Solid(val stuff: Stuff, val pos: FloatArray, val nor: FloatArray, val data: FloatArray, val idx: IntArray, val touch: Boolean = true) {
    val box = FloatArray(6)
    init {
        box[0] = 1e9f; box[1] = 1e9f; box[2] = 1e9f; box[3] = -1e9f; box[4] = -1e9f; box[5] = -1e9f
        for (i in pos.indices) { val a = i % 3; if (pos[i] < box[a]) box[a] = pos[i]; if (pos[i] > box[a + 3]) box[a + 3] = pos[i] }
    }
    val count get() = pos.size / 3
}

/** Collects a mesh; normals are soft over shared vertices. */
class MeshMaker(val stuff: Stuff) {
    private var p = FloatArray(3000); private var d = FloatArray(4000); private var np = 0
    private var ix = IntArray(6000); private var ni = 0
    val size get() = np
    fun v(x: Double, y: Double, z: Double, lat: Double = 3.0, along: Double = 0.0, dark: Double = 0.0): Int {
        if (np * 3 + 3 > p.size) p = p.copyOf(p.size * 2); if (np * 4 + 4 > d.size) d = d.copyOf(d.size * 2)
        p[np * 3] = x.toFloat(); p[np * 3 + 1] = y.toFloat(); p[np * 3 + 2] = z.toFloat()
        d[np * 4] = lat.toFloat(); d[np * 4 + 1] = along.toFloat(); d[np * 4 + 2] = dark.toFloat()
        return np++
    }
    fun v(q: V3, lat: Double = 3.0, along: Double = 0.0, dark: Double = 0.0) = v(q.x, q.y, q.z, lat, along, dark)
    fun tri(a: Int, b: Int, c: Int) { if (ni + 3 > ix.size) ix = ix.copyOf(ix.size * 2); ix[ni++] = a; ix[ni++] = b; ix[ni++] = c }
    fun quad(a: Int, b: Int, c: Int, e: Int) { tri(a, b, c); tri(a, c, e) }
    /** A sheet of [rows] x [cols] vertices from vertex [first] (row by row); [flip] turns it over. */
    fun sheet(first: Int, rows: Int, cols: Int, flip: Boolean) {
        for (r in 0 until rows - 1) for (c in 0 until cols - 1) {
            val a = first + r * cols + c; val b = a + 1; val e = a + cols; val f = e + 1
            if (flip) { tri(a, b, e); tri(b, f, e) } else { tri(a, e, b); tri(b, e, f) }
        }
    }
    fun done(touch: Boolean = true): Solid {
        val pos = p.copyOf(np * 3); val idx = ix.copyOf(ni); val n = FloatArray(np * 3)
        for (t in 0 until ni / 3) {
            val a = idx[t * 3] * 3; val b = idx[t * 3 + 1] * 3; val c = idx[t * 3 + 2] * 3
            val ux = pos[b] - pos[a]; val uy = pos[b + 1] - pos[a + 1]; val uz = pos[b + 2] - pos[a + 2]
            val vx = pos[c] - pos[a]; val vy = pos[c + 1] - pos[a + 1]; val vz = pos[c + 2] - pos[a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            for (k in intArrayOf(a, b, c)) { n[k] += nx; n[k + 1] += ny; n[k + 2] += nz }
        }
        for (i in 0 until np) { val l = sqrt(n[i * 3] * n[i * 3] + n[i * 3 + 1] * n[i * 3 + 1] + n[i * 3 + 2] * n[i * 3 + 2]).coerceAtLeast(1e-9f); n[i * 3] /= l; n[i * 3 + 1] /= l; n[i * 3 + 2] /= l }
        return Solid(stuff, pos, n, d.copyOf(np * 4), idx, touch)
    }
}

object SolidBuilder {
    /** How many samples of the line a mesh holds at most: long caves and decks are cut into pieces that can be culled. */
    private const val PIECE = 32
    private const val VAULT = 17

    fun build(spec: CourseSpec, route: Route, ground: Ground): List<Solid> {
        val out = ArrayList<Solid>()
        for (l in route.lines) {
            for (r in l.runs(Way.CAVE)) cave(spec, l, r, ground, out)
            for (r in l.runs(Way.DECK)) pieces(r) { a, b, first, last -> out += deck(spec, l, a, b, r, first, last, ground) }
            for (r in l.runs(Way.RIBBON)) pieces(r) { a, b, first, last -> out += ribbon(l, a, b, first, last) }
            for (r in l.runs(Way.PIPE)) pieces(r) { a, b, _, _ -> out += pipe(l, a, b) }
        }
        return out
    }
    private inline fun pieces(r: IntRange, f: (Int, Int, Boolean, Boolean) -> Unit) { var a = r.first; while (a < r.last) { val b = min(a + PIECE, r.last); f(a, b, a == r.first, b == r.last); a = b } }

    /** A cave: the vault over the way, the mountain's surface over the trench it was dug as, and the face between the two at every opening. */
    private fun cave(spec: CourseSpec, l: Line, r: IntRange, ground: Ground, out: ArrayList<Solid>) {
        val seed = spec.country.seed
        val a0 = l.wrap(r.first); val q = V3(); val rt = V3()
        // one ring of the vault at sample i: the points from the left foot over the crown to the right foot
        fun ring(i: Int, k: Int, o: V3, push: Double): V3 {
            val t = -1.0 + 2.0 * k / (VAULT - 1); val th = t * 1.92
            l.right(i, rt); val rl = hypot(rt.x, rt.z); val rx = rt.x / rl; val rz = rt.z / rl
            val rough = 1 + 0.10 * Noise.fbm(l.s[i] / 15.0, t * 2.6 + 9, seed + 71, 3) + 0.05 * Noise.value(l.s[i] / 4.5, t * 6.0, seed + 73)
            val w = (l.half[i] + 5.0) * rough; val spring = 3.4; val up = (l.roof[i] - spring) * (1 + 0.14 * Noise.fbm(l.s[i] / 11.0, t * 2 + 40, seed + 77, 2))
            val side = w * sin(th) / 1.0; val hi = spring + up * cos(th) - (if (abs(t) > 0.82) 3.0 * (abs(t) - 0.82) / 0.18 else 0.0)
            return o.set(l.x[i] + rx * side - l.tx[i] * push, l.y[i] + hi, l.z[i] + rz * side - l.tz[i] * push)
        }
        fun top(i: Int, k: Int, o: V3, push: Double): V3 {
            val t = -1.0 + 2.0 * k / (VAULT - 1)
            l.right(i, rt); val rl = hypot(rt.x, rt.z)
            val side = t * (l.half[i] + 17.0); val x = l.x[i] + rt.x / rl * side - l.tx[i] * push; val z = l.z[i] + rt.z / rl * side - l.tz[i] * push
            val y = max(ground.bareHeight(x, z) - 0.5 * ramp(0.7, 1.0, abs(t)), l.y[i] + l.roof[i] + 1.4 - 9 * ramp(0.62, 1.0, abs(t)))
            return o.set(x, y, z)
        }
        pieces(r) { a, b, first, last ->
            val vault = MeshMaker(Stuff.ROCK)
            for (i in a..b) { val j = l.wrap(i); for (k in 0 until VAULT) vault.v(ring(j, k, q, 0.0), 3.0, l.s[j], max(0.35, l.dark[j])) }
            vault.sheet(0, b - a + 1, VAULT, false)
            out += vault.done()
            val land = MeshMaker(Stuff.LAND)
            for (i in a..b) { val j = l.wrap(i); for (k in 0 until VAULT) land.v(top(j, k, q, 0.0), 3.0, l.s[j], 0.0) }
            land.sheet(0, b - a + 1, VAULT, true)
            out += land.done()
            for (e in 0..1) {
                if (e == 0 && !first || e == 1 && !last) continue
                val j = l.wrap(if (e == 0) a else b)
                // the face over the mouth: from the vault's edge up to the mountain, broken rock, leaning back
                val face = MeshMaker(Stuff.ROCK); val u = V3(); val w = V3(); val rows = 6
                for (m in 0 until rows) for (k in 0 until VAULT) {
                    ring(j, k, u, 0.0); top(j, k, w, 0.0); val f = m / (rows - 1.0)
                    val bulge = if (m in 1 until rows - 1) 2.0 * Noise.fbm(k * 0.6, m * 0.9 + a, seed + 81, 2) + 0.8 else 0.0
                    val s = if (e == 0) -1.0 else 1.0
                    face.v(mix(u.x, w.x, f) + l.tx[j] * s * bulge, mix(u.y, w.y, f), mix(u.z, w.z, f) + l.tz[j] * s * bulge, 3.0, l.s[j], 0.0)
                }
                face.sheet(0, rows, VAULT, e == 0)
                out += face.done()
            }
        }
    }

    /** A rock deck: a level top with a low worn kerb on both sides, broken flanks, and an arch under it. */
    private fun deck(spec: CourseSpec, l: Line, a: Int, b: Int, run: IntRange, first: Boolean, last: Boolean, ground: Ground): Solid {
        val m = MeshMaker(Stuff.ROCK); val o = V3(); val seed = spec.country.seed
        val cols = 14
        fun row(i: Int, sink: Double, on: Double) {
            val h = l.half[i]; val s = l.s[i]
            val end = min((s - l.s[l.wrap(run.first)]).let { if (it < 0) it + l.length else it }, (l.s[l.wrap(run.last)] - s).let { if (it < 0) it + l.length else it })
            // thick at its feet, an arch between them; where little room is under it, a slab
            val room = l.y[i] - ground.terrain.height(l.x[i], l.z[i]); val mid = (1 - ramp(0.0, 22.0, end)) * ramp(6.0, 26.0, room)
            val slab = 0.55 + 0.45 * ramp(5.0, 12.0, room)
            fun jag(k: Int, z: Double) = z * Noise.value(s / 5.0, k * 3.7, seed + 91)
            // (across, up, lat): the top, the kerb, down the flank, the belly
            val pts = arrayOf(
                doubleArrayOf(-h, 0.0, 1.0), doubleArrayOf(-h * .5, 0.0, .5), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(h * .5, 0.0, .5), doubleArrayOf(h, 0.0, 1.0),
                doubleArrayOf(h + .55, .75 + jag(1, .18), 3.0), doubleArrayOf(h + 1.5, .55 + jag(2, .2), 3.0), doubleArrayOf(h + 1.9 + jag(3, .4), -1.6, 3.0),
                doubleArrayOf(h * .55, -3.0 * slab - 7.0 * mid + jag(4, .7), 3.0), doubleArrayOf(0.0, -2.4 * slab - 6.0 * mid + jag(5, .6), 3.0), doubleArrayOf(-h * .55, -3.0 * slab - 7.0 * mid + jag(6, .7), 3.0),
                doubleArrayOf(-h - 1.9 + jag(7, .4), -1.6, 3.0), doubleArrayOf(-h - 1.5, .55 + jag(8, .2), 3.0), doubleArrayOf(-h - .55, .75 + jag(9, .18), 3.0))
            for (p in pts) { l.point(i, p[0], p[1] + (if (abs(p[0]) <= h) l.kick(s, p[0]) else 0.0) - sink, o); o.x += l.tx[i] * on; o.y += l.ty[i] * on; o.z += l.tz[i] * on; m.v(o, p[2], s, l.dark[i]) }
        }
        var rows = 0
        if (first) { row(l.wrap(a), .7, -7.0); row(l.wrap(a), -.05, -4.0); rows += 2 }
        for (i in a..b) { row(l.wrap(i), if (first && i < a + 2 || last && i > b - 2) -.05 else .02, 0.0); rows++ }
        if (last) { row(l.wrap(b), -.05, 4.0); row(l.wrap(b), .7, 7.0); rows += 2 }
        for (r in 0 until rows - 1) for (c in 0 until cols) { val d = (c + 1) % cols; val p = r * cols; m.tri(p + c, p + d, p + cols + c); m.tri(p + d, p + cols + d, p + cols + c) }
        return m.done()
    }

    /** A ribbon: a shallow trough with lips, a hand thick; its ends dip into the ground so it grows out of it. */
    private fun ribbon(l: Line, a: Int, b: Int, first: Boolean, last: Boolean): Solid {
        val m = MeshMaker(Stuff.RIBBON); val o = V3(); val cols = 12
        fun row(i: Int, sink: Double, on: Double) {
            val h = l.half[i]
            val pts = arrayOf(
                doubleArrayOf(-h, .10, 1.0), doubleArrayOf(-h * .5, .0, .5), doubleArrayOf(0.0, .0, 0.0), doubleArrayOf(h * .5, .0, .5), doubleArrayOf(h, .10, 1.0),
                doubleArrayOf(h + 1.1, .75, 1.35), doubleArrayOf(h + 1.6, 1.7, 1.6), doubleArrayOf(h + 2.0, 1.6, 3.0), doubleArrayOf(h + .6, -.8, 3.0), doubleArrayOf(-h - .6, -.8, 3.0),
                doubleArrayOf(-h - 2.0, 1.6, 3.0), doubleArrayOf(-h - 1.6, 1.7, 1.6))
            // (the last column closes on the first through the left lip)
            for (p in pts) { l.point(i, p[0], p[1] - sink, o); o.x += l.tx[i] * on; o.y += l.ty[i] * on; o.z += l.tz[i] * on; m.v(o, p[2], l.s[i], 0.0) }
        }
        var rows = 0
        if (first) { row(l.wrap(a), 2.2, -9.0); row(l.wrap(a), -.05, -4.5); rows += 2 }   // (its end lies on the ground: the ground's own ragged edge is under it)
        for (i in a..b) { row(l.wrap(i), if (first && i < a + 2 || last && i > b - 2) -.05 else .02, 0.0); rows++ }
        if (last) { row(l.wrap(b), -.05, 4.5); row(l.wrap(b), 2.2, 9.0); rows += 2 }
        for (r in 0 until rows - 1) for (c in 0 until cols) { val d = (c + 1) % cols; val p = r * cols; m.tri(p + c, p + d, p + cols + c); m.tri(p + d, p + cols + d, p + cols + c) }
        return m.done()
    }

    /** A glass pipe; the line runs along its floor. */
    private fun pipe(l: Line, a: Int, b: Int): Solid {
        val m = MeshMaker(Stuff.GLASS); val o = V3(); val cols = 33
        for (i in a..b) { val j = l.wrap(i); for (c in 0 until cols) { val th = 2 * PI * c / (cols - 1); l.point(j, PIPE_R * sin(th), PIPE_R * (1 - cos(th)), o); m.v(o, 3.0, l.s[j], 0.0) } }
        m.sheet(0, b - a + 1, cols, false)
        return m.done()
    }

    /** A boulder: a lumpy ball squashed to (r, hr, r), sunk so [show] of its height is out of the ground; smooth enough to be rolled over. */
    fun boulder(m: MeshMaker, x: Double, y: Double, z: Double, r: Double, high: Double, sunk: Double, seed: Int, fine: Boolean, dark: Double) {
        val rows = if (fine) 7 else 5; val cols = if (fine) 14 else 9
        val first = m.size
        for (j in 0..rows) for (c in 0 until cols) {
            val ph = (j.toDouble() / rows) * PI * 0.62; val th = 2 * PI * c / cols
            val nx = sin(ph) * cos(th); val ny = cos(ph); val nz = sin(ph) * sin(th)
            val k = 1 + (if (fine) 0.07 else 0.24) * Noise.fbm(nx * 1.7 + seed, nz * 1.7 + ny * 1.3, seed, 2)
            m.v(x + nx * r * k, y - sunk + ny * high * k, z + nz * r * k, 3.0, 0.0, dark)
        }
        for (j in 0 until rows) for (c in 0 until cols) { val d = (c + 1) % cols; val p = first + j * cols; m.tri(p + c, p + d, p + cols + c); m.tri(p + d, p + cols + d, p + cols + c) }
    }
}
