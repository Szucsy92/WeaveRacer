/*
 * Weave Racer - sim/World.kt
 * The open world (0.3.0): rolling hills under the forest, and in it, one per world cell (WORLD_CELL m), a lake (with a glass tube
 * across its bottom), a rocky ridge with a tunnel through it (a waterfall over one of its mouths), or a winding canyon between rock walls
 * (waterfalls down its walls); and ramps everywhere else. Everything is deterministic (from the cell's hash), the same on every phone.
 *
 * The ground's height ([worldHeight], used as groundHeight everywhere) = the old small bumps + the hills + the ramps + the lake basins.
 * The GPU draws the same ground: the hills are the same formula in GLSL (Shaders.GROUND_FN), the ramps and lakes near the player go to
 * it as uniforms (see [rampsNear], [lakesNear]) and it applies the same formulas. The ridges and canyon walls are meshes on the ground,
 * not ground (a height field cannot hold a tunnel), and so are the water, the tube and the waterfalls.
 *
 * Here too: what a pod rides on ([surface]: ground, the water of a lake, the floor of a tube), where it may not go ([pushOut]: the rock
 * of the ridges and the canyon walls, the tube's glass), whether a tree stands ([worldKeeps]: none in the water, the rock, the tube's way
 * or in front of a ramp; the forest is thinner than the runner's) and what the camera is in ([underwater], [inTunnel]).
 * Pure Kotlin: WorldTest.
 */
package com.weaveracer.game.sim

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

const val WORLD_CELL = 220.0
/** Ramps: their length (the rise), half width and height at the lip (m). */
const val RAMP_LEN = 15.0
const val RAMP_HALF = 4.5
const val RAMP_H = 3.2
/** A lake's basin: how deep its bottom is under the water (m). */
const val LAKE_DEPTH = 7.0
/** The glass tube across a lake: its radius, and how far from its axis a pod may go in it (m). */
const val TUBE_R = 3.6
const val TUBE_ROOM = 1.6
/** A ridge: length along its tunnel, half width, height; the tunnel's half width and height (m). */
const val RIDGE_LEN = 64.0
const val RIDGE_HALF = 18.0
const val RIDGE_H = 13.0
const val TUNNEL_HALF = 5.5
const val TUNNEL_H = 7.0
/** A canyon: its length, the half width of its floor between the walls, the walls' thickness and height (m). */
const val CANYON_LEN = 130.0
const val CANYON_HALF = 8.0
const val CANYON_WALL = 9.0
const val CANYON_H = 17.0
/** The forest is thinner than the runner's: a pod at 40 m/s needs room (the lattice's share of cells with a tree). */
const val RIDE_TREES = 0.30

enum class Feature { OPEN, LAKE, RIDGE, CANYON }

/** A ramp: where its foot is, which way it rises (unit vector), so its lip is RAMP_LEN further on. */
class Ramp(val x: Double, val z: Double, val dx: Double, val dz: Double)

/** A lake: its middle, radius, the height of its water; the tube across its bottom (from (ax, az) along (dx, dz), [len] m) or none. */
class Lake(val x: Double, val z: Double, val r: Double, val level: Double, val tube: Boolean, val dx: Double, val dz: Double) {
    val tubeLen get() = 2 * r + 12
    val ax get() = x - dx * (r + 6); val az get() = z - dz * (r + 6)
}

/** A ridge with a tunnel: its middle, the tunnel's direction (unit), and whether a waterfall pours over its first mouth. */
class Ridge(val x: Double, val z: Double, val dx: Double, val dz: Double, val falls: Boolean)

/** A canyon: its middle, its direction (unit), the phase of its winding, and the places (m along it, the side) of its waterfalls. */
class Canyon(val x: Double, val z: Double, val dx: Double, val dz: Double, val phase: Double, val falls: List<Pair<Double, Int>>) {
    /** How far the floor's middle is off the straight line at [u] m along (-L/2..L/2): a slow S. */
    fun offset(u: Double) = 16.0 * sin(u / CANYON_LEN * 2 * PI + phase) * (1 - (2 * u / CANYON_LEN).pow(4))
}

/** What one world cell holds. */
class WorldCell(val feature: Feature, val ramps: List<Ramp>, val lake: Lake?, val ridge: Ridge?, val canyon: Canyon?)

object World {
    /** Off: the world is the runner's flat forest (the course race keeps its start stretch open, see [onCourse]). */
    @Volatile var courseMode = false
    private val cells = ConcurrentHashMap<Long, WorldCell>()
    private fun key(gx: Int, gz: Int) = (gx.toLong() shl 32) xor (gz.toLong() and 0xffffffffL)

    /** The cell of world cell coordinates (gx, gz) (made the first time). */
    fun cell(gx: Int, gz: Int): WorldCell = cells.getOrPut(key(gx, gz)) { make(gx, gz) }
    fun cellAt(x: Double, z: Double) = cell(floor(x / WORLD_CELL).toInt(), floor(z / WORLD_CELL).toInt())

    /** The course race keeps the world's features off its start stretch; the free ride does not: switching forgets the made cells. */
    fun useCourse(on: Boolean) { if (on != courseMode) { courseMode = on; cells.clear() } }

    /** The course race keeps the start stretch open (the grid); everywhere else the course is the open world, with its water, rock and ramps. */
    private fun onCourse(x: Double, z: Double, reach: Double) = courseMode && RaceTrack.nearStart(x, z, reach + 30)

    private fun make(gx: Int, gz: Int): WorldCell {
        val h = { salt: Int -> hash(gx, gz, salt) }
        val x0 = gx * WORLD_CELL; val z0 = gz * WORLD_CELL
        val a = h(913) * 2 * PI
        val dx = sin(a); val dz = cos(a)
        // the start (round the origin) stays open; so does the course in the course race
        var type = when {
            gx in -1..0 && gz in -1..0 -> Feature.OPEN
            h(910) < 0.27 -> Feature.LAKE
            h(910) < 0.53 -> Feature.RIDGE
            h(910) < 0.79 -> Feature.CANYON
            else -> Feature.OPEN
        }
        // its middle: far enough in that all of it (and the forest it clears round it) stays in this cell, so only this cell ever
        // shapes the ground, the rock and the trees at a point (one look-up)
        val margin = when (type) { Feature.CANYON -> 84.0; Feature.RIDGE -> 52.0; else -> 54.0 }
        val cx = x0 + margin + h(911) * (WORLD_CELL - 2 * margin); val cz = z0 + margin + h(912) * (WORLD_CELL - 2 * margin)
        if (type != Feature.OPEN && onCourse(cx, cz, 95.0)) type = Feature.OPEN
        var lake: Lake? = null; var ridge: Ridge? = null; var canyon: Canyon? = null
        when (type) {
            Feature.LAKE -> {
                val r = 30.0 + h(914) * 18.0
                lake = Lake(cx, cz, r, hillHeight(cx, cz) - 1.2, h(915) < 0.75, dx, dz)
            }
            Feature.RIDGE -> ridge = Ridge(cx, cz, dx, dz, h(916) < 0.7)
            Feature.CANYON -> {
                val falls = ArrayList<Pair<Double, Int>>()
                if (h(917) < 0.8) falls += (h(918) - 0.5) * CANYON_LEN * 0.5 to (if (h(919) < 0.5) -1 else 1)
                if (h(920) < 0.4) falls += (h(921) - 0.5) * CANYON_LEN * 0.6 to (if (h(922) < 0.5) -1 else 1)
                canyon = Canyon(cx, cz, dx, dz, h(923) * 2 * PI, falls)
            }
            Feature.OPEN -> {}
        }
        // ramps: a few in every cell, away from the feature and from each other, pointing anywhere
        val ramps = ArrayList<Ramp>()
        val n = 2 + (h(930) * 3).toInt()
        for (k in 0 until n) {
            val rx = x0 + 30 + hash(gx * 7 + k, gz, 931) * (WORLD_CELL - 60); val rz = z0 + 30 + hash(gx, gz * 7 + k, 932) * (WORLD_CELL - 60)
            val ra = hash(gx + k, gz - k, 933) * 2 * PI
            val r = Ramp(rx, rz, sin(ra), cos(ra))
            val mx = rx + r.dx * RAMP_LEN / 2; val mz = rz + r.dz * RAMP_LEN / 2
            if (type != Feature.OPEN && hypot(mx - cx, mz - cz) < (if (type == Feature.CANYON) CANYON_LEN / 2 + 30 else 80.0)) continue
            if (ramps.any { hypot(it.x - rx, it.z - rz) < 45 }) continue
            if (onCourse(mx, mz, 30.0)) continue
            // whole ramp (and its run-up) inside the cell: only its own cell ever shapes the ground
            if (rx - x0 < 28 || x0 + WORLD_CELL - rx < 28 || rz - z0 < 28 || z0 + WORLD_CELL - rz < 28) continue
            ramps += r
        }
        return WorldCell(type, ramps, lake, ridge, canyon)
    }

    // ───────── the ground ─────────

    /** The rolling hills (also in GLSL, Shaders.GROUND_FN: keep them the same): about +-9 m over some 600 m. */
    fun hillHeight(x: Double, z: Double): Double =
        6.5 * sin(x * 0.0105 + 1.3 * sin(z * 0.0071)) * cos(z * 0.0093 + 1.1 * sin(x * 0.0063)) + 2.6 * sin((x - z) * 0.0187 + 0.7)

    /** A ramp's rise at (x, z) (also in GLSL). */
    fun rampRise(r: Ramp, x: Double, z: Double): Double {
        val px = x - r.x; val pz = z - r.z
        val u = px * r.dx + pz * r.dz
        if (u <= 0 || u >= RAMP_LEN) return 0.0
        val l = abs(px * r.dz - pz * r.dx)
        if (l >= RAMP_HALF) return 0.0
        val side = ((RAMP_HALF - l) / 1.2).coerceIn(0.0, 1.0)
        return RAMP_H * (u / RAMP_LEN).pow(1.25) * side * side * (3 - 2 * side)
    }

    /** A lake's basin: [g] the ground without it; inside the lake it sinks to LAKE_DEPTH under the water (also in GLSL). */
    fun lakeBasin(k: Lake, x: Double, z: Double, g: Double): Double {
        val u = hypot(x - k.x, z - k.z) / k.r
        if (u >= 1) return g
        val t = ((1 - u) / 0.45).coerceIn(0.0, 1.0)
        val bowl = t * t * (3 - 2 * t)
        return g - (g - (k.level - LAKE_DEPTH)) * bowl
    }

    /** The ground's height at (x, z): the runner's bumps, the hills, and the ramps and lake of its cell. */
    fun height(x: Double, z: Double, bumps: Double): Double {
        var g = bumps + hillHeight(x, z)
        val c = cellAt(x, z)
        for (r in c.ramps) g += rampRise(r, x, z)
        c.lake?.let { g = lakeBasin(it, x, z, g) }
        return g
    }

    /** The ramps within [reach] m of (x, z), the nearest first, at most [max] (for the ground shader). */
    fun rampsNear(x: Double, z: Double, reach: Double, max: Int): List<Ramp> = around(x, z).flatMap { it.ramps }
        .filter { hypot(it.x - x, it.z - z) < reach }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)

    fun lakesNear(x: Double, z: Double, reach: Double, max: Int): List<Lake> = around(x, z).mapNotNull { it.lake }
        .filter { hypot(it.x - x, it.z - z) < reach + it.r }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)

    fun ridgesNear(x: Double, z: Double, reach: Double): List<Ridge> = around(x, z).mapNotNull { it.ridge }.filter { hypot(it.x - x, it.z - z) < reach + RIDGE_LEN }
    fun canyonsNear(x: Double, z: Double, reach: Double): List<Canyon> = around(x, z).mapNotNull { it.canyon }.filter { hypot(it.x - x, it.z - z) < reach + CANYON_LEN }

    /** The 3 x 3 cells round (x, z). */
    fun around(x: Double, z: Double): List<WorldCell> {
        val gx = floor(x / WORLD_CELL).toInt(); val gz = floor(z / WORLD_CELL).toInt()
        val out = ArrayList<WorldCell>(9)
        for (i in -1..1) for (j in -1..1) out += cell(gx + i, gz + j)
        return out
    }

    // ───────── what a pod rides on ─────────

    /** In the tube of [k]: (m along it from its start, m off its axis); its way is the lake's bottom. */
    fun tubeLocal(k: Lake, x: Double, z: Double): Pair<Double, Double> {
        val px = x - k.ax; val pz = z - k.az
        return (px * k.dx + pz * k.dz) to (px * k.dz - pz * k.dx)
    }

    /** Whether (x, z) is on the tube's way (within its glass, along its length). */
    fun inTubeWay(k: Lake, x: Double, z: Double): Boolean {
        if (!k.tube) return false
        val (u, l) = tubeLocal(k, x, z)
        return u in 0.0..k.tubeLen && abs(l) < TUBE_R
    }

    /** The lake whose water is at (x, z) (the ground under it below its level), or null. */
    fun waterAt(x: Double, z: Double): Lake? {
        val k = cellAt(x, z).lake ?: return null
        return if (hypot(x - k.x, z - k.z) < k.r && groundHeight(x, z) < k.level) k else null
    }

    /**
     * What a pod at (x, z) rides on: the ground, or the water of a lake over it - unless the pod is in the lake's tube ([inTube]), where
     * it rides the bottom.
     */
    fun surface(x: Double, z: Double, inTube: Boolean): Double {
        val g = groundHeight(x, z)
        if (inTube) return g
        val k = waterAt(x, z) ?: return g
        return max(g, k.level)
    }

    /**
     * Whether a pod at (x, z), height [y], [was] in a tube, is in one now: it goes in where the tube's way starts on dry land (or is
     * shallow) and stays in while it is on the way below the water.
     */
    fun tubeState(x: Double, z: Double, y: Double, was: Boolean): Boolean {
        val k = cellAt(x, z).lake ?: return false
        if (!inTubeWay(k, x, z)) return false
        val g = groundHeight(x, z)
        if (g >= k.level - 0.3) return y < k.level + 2.5   // the dry ends: in (on the ground at the mouth)
        return was                                       // under the water: as before (a pod on the water stays on it)
    }

    /** The camera at (x, y, z) is under a lake's water (in its tube): the lake, or null. */
    fun underwater(x: Double, y: Double, z: Double): Lake? {
        val k = cellAt(x, z).lake ?: return null
        return if (hypot(x - k.x, z - k.z) < k.r && y < k.level) k else null
    }

    /** How deep (0..1) the point is in a ridge's tunnel: 1 in its middle part, easing to 0 at its mouths (for the light). */
    fun inTunnel(x: Double, z: Double): Double {
        val r = cellAt(x, z).ridge ?: return 0.0
        val (u, l) = ridgeLocal(r, x, z)
        if (abs(l) > TUNNEL_HALF || abs(u) > RIDGE_LEN / 2) return 0.0
        return ((RIDGE_LEN / 2 - abs(u)) / 9.0).coerceIn(0.0, 1.0)
    }

    /** Whether (x, z), at height [y], is in a waterfall's curtain (over a ridge's first mouth, or at the foot of a canyon's fall). */
    fun inFall(x: Double, z: Double, y: Double): Boolean {
        val c = cellAt(x, z)
        c.ridge?.let { r ->
            if (!r.falls) return@let
            val (u, l) = ridgeLocal(r, x, z)
            if (abs(u + RIDGE_LEN / 2 + 0.6) < 1.6 && abs(l) < TUNNEL_HALF + 2.5 && y < groundHeight(x, z) + RIDGE_H) return true
        }
        c.canyon?.let { cy ->
            val (u, l) = canyonLocal(cy, x, z)
            for ((fu, side) in cy.falls) if (abs(u - fu) < 3.8 && l * side > CANYON_HALF - 4.5) return true
        }
        return false
    }

    fun ridgeLocal(r: Ridge, x: Double, z: Double): Pair<Double, Double> {
        val px = x - r.x; val pz = z - r.z
        return (px * r.dx + pz * r.dz) to (px * r.dz - pz * r.dx)
    }

    fun canyonLocal(c: Canyon, x: Double, z: Double): Pair<Double, Double> {
        val px = x - c.x; val pz = z - c.z
        val u = px * c.dx + pz * c.dz
        return u to ((px * c.dz - pz * c.dx) - c.offset(u))
    }

    // ───────── where a pod may not go ─────────

    /**
     * The push that takes a circle at (x, z) of radius [rad], at height [y] (its floor), out of the rock (a ridge outside its tunnel, a
     * canyon wall) or back inside a tube's glass: (dx, dz), or null when it is free. The normal of the push is the direction of the hit.
     */
    fun pushOut(x: Double, z: Double, y: Double, rad: Double, inTube: Boolean): Pair<Double, Double>? {
        val c = cellAt(x, z)
        c.ridge?.let { r ->
            val (u, l) = ridgeLocal(r, x, z)
            val hu = RIDGE_LEN / 2; val hl = RIDGE_HALF * 0.92
            if (abs(u) < hu + rad && abs(l) < hl + rad && y < groundHeight(x, z) + RIDGE_H * 0.8) {
                val inside = abs(u) < hu + rad && abs(l) < TUNNEL_HALF + 0.01
                if (inside) {
                    // in the tunnel: its walls
                    val room = TUNNEL_HALF - rad
                    if (abs(l) > room && abs(u) < hu) { val d = (room - abs(l)) * sign(l); return Pair(r.dz * d, -r.dx * d) }
                } else {
                    // the rock: out the nearest way (the side, or past the end)
                    val outL = hl + rad - abs(l); val outU = hu + rad - abs(u)
                    return if (outU < outL) Pair(r.dx * outU * sign(u), r.dz * outU * sign(u))
                    else { val d = outL * sign(l); Pair(r.dz * d, -r.dx * d) }
                }
            }
        }
        c.canyon?.let { cy ->
            val (u, l) = canyonLocal(cy, x, z)
            if (abs(u) < CANYON_LEN / 2 + rad) {
                val inner = CANYON_HALF; val outer = CANYON_HALF + CANYON_WALL
                val a = abs(l)
                if (a > inner - rad && a < outer + rad) {
                    // into the wall from the floor: back to the floor; from outside: back out
                    val d = if (a < (inner + outer) / 2) (inner - rad - a) else (outer + rad - a)
                    val dl = d * sign(l)
                    // (the lateral direction of the canyon here: its local axis is bent by the S, close enough for a push)
                    return Pair(cy.dz * dl, -cy.dx * dl)
                }
            }
        }
        c.lake?.let { k ->
            if (inTube && k.tube) {
                val (u, l) = tubeLocal(k, x, z)
                val room = TUBE_ROOM
                if (u in 0.0..k.tubeLen && abs(l) > room && groundHeight(x, z) < k.level - 0.3) {
                    val d = (room - abs(l)) * sign(l); return Pair(k.dz * d, -k.dx * d)
                }
            }
        }
        return null
    }

    private fun sign(v: Double) = if (v < 0) -1.0 else 1.0

    // ───────── the forest ─────────

    /** Whether a tree stands in the free world: none in the water, on the rock, on the tube's way, on a ramp or its run-up. */
    fun keeps(t: Tree): Boolean {
        val x = t.x; val z = t.z
        val c = cellAt(x, z)
        c.lake?.let { k -> if (hypot(x - k.x, z - k.z) < k.r + 3) return false }
        c.ridge?.let { r -> val (u, l) = ridgeLocal(r, x, z); if (abs(u) < RIDGE_LEN / 2 + 14 && abs(l) < RIDGE_HALF + 3) return false }
        c.canyon?.let { cy -> val (u, l) = canyonLocal(cy, x, z); if (abs(u) < CANYON_LEN / 2 + 16 && abs(l) < CANYON_HALF + CANYON_WALL + 3) return false }
        for (r in c.ramps) {
            val px = x - r.x; val pz = z - r.z
            val u = px * r.dx + pz * r.dz; val l = abs(px * r.dz - pz * r.dx)
            if (u > -28 && u < RAMP_LEN + 30 && l < RAMP_HALF + 4) return false
        }
        return true
    }
}

/** Whether a tree stands in the free ride (the world's clearings, and the thinner forest: see RIDE_TREES). */
fun rideKeeps(t: Tree) = World.keeps(t)
