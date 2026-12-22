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
 * 1.5.0: a ridge, and the two ends of a lake's glass tube, are HILLS now ([Hill]): a long hill with a gentle foot (no more slab on the
 * plain), a cutting that leads into each portal, and the way (the tunnel, the tube) through it. The ground under it is still the plain's
 * (the pod rides it), the hill is a mesh over it whose outline the pod meets as a bank ([hillPush]); the forest comes up to its foot.
 * 1.9.6: nothing sticks out any more. A hill's skin and a canyon's walls are ground a pod RIDES OVER ([skinAt], [surface]): the flank is a slope, the crown a
 * crest it flies off. Only the way through a hill (its walls) and the inner face of a canyon wall guide a pod that is down in them. Ramps are twice as wide.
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
/** (1.9.6: twice as wide as before, it was 4.5: a ramp is 18 m across) */
const val RAMP_HALF = 9.0
/** How wide (m) a ramp's side shoulder is: it falls from the full rise to nothing over this (was 1.2; scaled with the width). */
const val RAMP_EDGE = 2.4
const val RAMP_H = 3.2
/** A lake's basin: how deep its bottom is under the water (m). (2.1.0: 33 m, three times the 11 m it was) */
const val LAKE_DEPTH = 33.0
/** (2.1.0) The share of the lake's radius the bank takes to fall to the bottom: all of it, so three times the depth is not three times the slope (it was 0.45). */
const val LAKE_BANK = 1.0
/**
 * The glass tube across a lake (2.2.0: a pipe a pod rolls round in, all the way round). Its radius (m, twice the 7.2 it was in 2.0), and the
 * lane the course keeps in it. The pipe lies on the bed (its axis [TUBE_AXIS] over it: the radius and 0.6 m of play) on a flat pad at the
 * water's level, so on land it is a pipe on the ground, over the lake it follows the bowl down. The pod's centre rides [TUBE_RIDE] from the axis.
 */
const val TUBE_R = 11.52
const val TUBE_ROOM = 6.4
const val TUBE_END = 14.0   // how far past its mouths the pad holds the pod to the pipe's line
const val TUBE_AXIS = 12.12
const val MOUTH_ZONE = 12.0
const val SHORE_JUMP = 3.5   // the lip round a course lake (m)
const val SHORE_WIDE = 14.0  // its slope, to each side (m)
const val CAVE_OUT = 24.0   // how far the cave reaches out in front of a mouth (m)
const val FUNNEL_LEN = 60.0
const val FUNNEL_HALF = 12.0
const val FUNNEL_FLARE = 0.3
const val TUBE_RIDE = 9.5
/** A ridge's hill (1.5.0): the length of its tunnel, the half width of its foot, its height, the cutting leading to each portal; the tunnel's half width and height (m). */
const val RIDGE_LEN = 64.0
const val RIDGE_HALF = 40.0
const val RIDGE_H = 13.0
const val RIDGE_CUT = 34.0
const val TUNNEL_HALF = 5.5
const val TUNNEL_H = 7.0
/** 1.9.6: a hill's flank is ground the pod rides over. This is how high the walls of the way through it (a tunnel, a cutting) must be (m) before they guide a pod that is down in the way. */
const val HILL_RIDE = 1.0
/**
 * A canyon: its length, the half width of its floor between the walls and the walls' height (m). 1.9.6: a wall is ground, not a slab standing on it:
 * from the floor's edge an inner face rises [CANYON_FACE] m wide (the pod on the floor is guided along it), a top of [CANYON_TOP] m, and on the
 * outside a long bank of [CANYON_SLOPE] m a pod rides up and over; [CANYON_WALL] is the whole width of a wall.
 */
const val CANYON_LEN = 130.0
const val CANYON_HALF = 8.0
const val CANYON_FACE = 3.0
const val CANYON_TOP = 4.0
const val CANYON_SLOPE = 24.0
const val CANYON_WALL = CANYON_FACE + CANYON_TOP + CANYON_SLOPE
const val CANYON_H = 17.0
/** 1.9.6: the hills' and walls' skin lies this much over the plain where it is more than half a metre high (and eases in from nothing), so it never z-fights with the ground. */
const val SKIN_LIFT = 0.1
/** 1.9.6: over a hill's roofed way the pod is on the roof when it is within this of the roof's skin (m), else it is in the way under it. */
const val ROOF_LAYER = 3.0
/**
 * The forest is thinner than the runner's: a pod at 40 m/s needs room (the lattice's share of cells with a tree). 1.5.0: 0.20 in a grove,
 * and [forestShare] thins it to [GLADE_MIN] of that in the glades, so there are open stretches to speed over and groves to weave in.
 */
const val RIDE_TREES = 0.20
const val GLADE_MIN = 0.12

enum class Feature { OPEN, LAKE, RIDGE, CANYON }

/** A ramp: where its foot is, which way it rises (unit vector), so its lip is RAMP_LEN further on. */
class Ramp(val x: Double, val z: Double, val dx: Double, val dz: Double)

/** A lake: its middle, radius, the height of its water; the tube across its bottom (from (ax, az) along (dx, dz), [len] m) or none. */
class Lake(val x: Double, val z: Double, val r: Double, val level: Double, val tube: Boolean, val dx: Double, val dz: Double, val tubeScale: Double = 1.0) {
    val tubeLen get() = (2 * r + 12) * tubeScale
    val ax get() = x - dx * tubeLen / 2; val az get() = z - dz * tubeLen / 2
    /** (2.2.0: the tube no longer starts and ends in hills: it is a pipe on a flat pad.) */
    val hills: List<Hill> = emptyList()
}

/**
 * A hill with a way through it (a tunnel, or the start of a lake's tube): its middle (x, z), the way's direction (dx, dz) (unit), the
 * roofed part's half length [half], the cutting [cut] m long beyond each end of it, the half width of its foot [wide], its height [high],
 * the way's half width [way] and the height of the arch over it, and [lane], how far past the cutting's end the forest keeps off.
 * u runs along the way, l across it (positive to the (dz, -dx) side).
 */
class Hill(val x: Double, val z: Double, val dx: Double, val dz: Double, val half: Double, val cut: Double, val wide: Double,
           val high: Double, val way: Double, val arch: Double, val lane: Double) {
    val reach get() = half + cut
    /** The crown across: a little wider than the way. */
    val flat get() = way + 2.5
    fun along(px: Double, pz: Double) = (px - x) * dx + (pz - z) * dz
    fun across(px: Double, pz: Double) = (px - x) * dz - (pz - z) * dx

    /** The half width of the foot [u] m along: full over the roofed part, narrowing over the cutting. */
    fun widthAt(u: Double): Double {
        val a = abs(u)
        if (a <= half) return wide
        val t = ((a - half) / cut).coerceIn(0.0, 1.0)
        return wide * (1.0 - 0.35 * (t * t * (3 - 2 * t)))
    }

    /**
     * How high the hill's surface is over the plain at (u, l): the crown (over the roofed part, a little lower towards its mouths), a
     * gentle foot, and over the cutting the end runs down to nothing. (The way's own floor is the plain: it is dug out of this.)
     */
    fun rise(u: Double, l: Double): Double {
        val a = abs(u)
        if (a >= reach) return 0.0
        val w = widthAt(u)
        val b = abs(l)
        if (b >= w) return 0.0
        val fu = if (a <= half) 1.0 - 0.23 * (a / half) * (a / half)
        else { val t = (a - half) / cut; 0.77 * (1.0 - t * t * (3 - 2 * t)) }
        val fl = if (b <= flat) 1.0 - 0.12 * (b / flat) * (b / flat)
        else { val t = (b - flat) / (w - flat); 0.88 * (1.0 - t * t * (3 - 2 * t)) }
        return high * fu * fl
    }

    /** Whether the forest keeps off (u, l): the hill, and the lane in front of each cutting. */
    fun clears(u: Double, l: Double): Boolean =
        (abs(u) < reach + 4 && abs(l) < wide + 3) || (abs(u) < reach + lane && abs(l) < way + 4)
}

/**
 * A ridge: a hill with a tunnel through it, and whether a waterfall comes down its flank ([fallSide]: which one, -1/+1; [fallU]: where
 * along it, m from its middle).
 */
class Ridge(
    val x: Double, val z: Double, val dx: Double, val dz: Double, val falls: Boolean, val fallSide: Int = 1, val fallU: Double = 0.0,
    // (1.8.0: the tunnels of the courses, see Courses.kt, have measures of their own: wider ways, some shorter and higher)
    half: Double = RIDGE_LEN / 2, cut: Double = RIDGE_CUT, wide: Double = RIDGE_HALF, high: Double = RIDGE_H,
    way: Double = TUNNEL_HALF, arch: Double = TUNNEL_H, lane: Double = 20.0,
) {
    val hill = Hill(x, z, dx, dz, half, cut, wide, high, way, arch, lane)
}

/** How far a canyon's floor middle is off the straight line [u] m along (-L/2..L/2): a slow S of amplitude [amp] (the free ride's is 16 m). */
fun canyonOffset(amp: Double, phase: Double, u: Double) = amp * sin(u / CANYON_LEN * 2 * PI + phase) * (1 - (2 * u / CANYON_LEN).pow(4))

/** A canyon: its middle, its direction (unit), the phase of its winding, and the places (m along it, the side) of its waterfalls. */
class Canyon(val x: Double, val z: Double, val dx: Double, val dz: Double, val phase: Double, val falls: List<Pair<Double, Int>>, val amp: Double = 16.0) {
    /** How far the floor's middle is off the straight line at [u] m along (-L/2..L/2): a slow S. */
    fun offset(u: Double) = canyonOffset(amp, phase, u)
}

/**
 * What one world cell holds. In the free ride at most one lake, ridge or canyon (the lists have one); in the course race a course's elements
 * are put in every cell their footprint reaches (World.makeCourseCell), so a cell may hold more than one, and the same element is in several.
 */
class WorldCell(val feature: Feature, val ramps: List<Ramp>, val lakes: List<Lake>, val ridges: List<Ridge>, val canyons: List<Canyon>) {
    val lake: Lake? get() = lakes.firstOrNull()
    val ridge: Ridge? get() = ridges.firstOrNull()
    val canyon: Canyon? get() = canyons.firstOrNull()
}

object World {
    /** Off: the free ride's open world. On: the course race's world, the elements of [RaceTrack.course] and nothing else (1.8.0). */
    @Volatile var courseMode = false
    private val cells = ConcurrentHashMap<Long, WorldCell>()
    private fun key(gx: Int, gz: Int) = (gx.toLong() shl 32) xor (gz.toLong() and 0xffffffffL)

    /** The cell of world cell coordinates (gx, gz) (made the first time). */
    fun cell(gx: Int, gz: Int): WorldCell = cells.getOrPut(key(gx, gz)) { make(gx, gz) }
    fun cellAt(x: Double, z: Double) = cell(floor(x / WORLD_CELL).toInt(), floor(z / WORLD_CELL).toInt())

    /** The course race has the course's own elements and nothing else; the free ride the open world: switching forgets the made cells. */
    fun useCourse(on: Boolean) { if (on != courseMode) { courseMode = on; cells.clear() } }

    /** A new course was chosen (RaceTrack.select): the cells made from the old one are forgotten. */
    fun courseChanged() { cells.clear() }

    /**
     * 1.8.0: a cell of the course race: the course's elements whose footprint (the circle that holds the element, with the forest it clears
     * round it) reaches the cell, and nothing else. An element is in every cell it reaches, so at any point its own cell holds all that shapes it.
     */
    private fun makeCourseCell(gx: Int, gz: Int): WorldCell {
        val c = RaceTrack.course
        val x0 = gx * WORLD_CELL; val z0 = gz * WORLD_CELL
        fun touches(x: Double, z: Double, rad: Double): Boolean {
            val nx = x.coerceIn(x0, x0 + WORLD_CELL); val nz = z.coerceIn(z0, z0 + WORLD_CELL)
            return hypot(x - nx, z - nz) < rad
        }
        val ramps = c.ramps.filter { touches(it.x + it.dx * RAMP_LEN / 2, it.z + it.dz * RAMP_LEN / 2, 48.0) }
        val ridges = c.ridges.filter { touches(it.x, it.z, 100.0) }
        val canyons = c.canyons.filter { touches(it.x, it.z, 100.0) }
        val lakes = c.lakes.filter { touches(it.x, it.z, max(it.r + 50.0, it.tubeLen / 2 + 44.0)) }
        val type = when {
            lakes.isNotEmpty() -> Feature.LAKE
            ridges.isNotEmpty() -> Feature.RIDGE
            canyons.isNotEmpty() -> Feature.CANYON
            else -> Feature.OPEN
        }
        return WorldCell(type, ramps, lakes, ridges, canyons)
    }

    private fun make(gx: Int, gz: Int): WorldCell {
        if (courseMode) return makeCourseCell(gx, gz)
        val h = { salt: Int -> hash(gx, gz, salt) }
        val x0 = gx * WORLD_CELL; val z0 = gz * WORLD_CELL
        val a = h(913) * 2 * PI
        val dx = sin(a); val dz = cos(a)
        // the start (round the origin) stays open
        var type = when {
            gx in -1..0 && gz in -1..0 -> Feature.OPEN
            h(910) < 0.27 -> Feature.LAKE
            h(910) < 0.53 -> Feature.RIDGE
            h(910) < 0.79 -> Feature.CANYON
            else -> Feature.OPEN
        }
        // its middle: far enough in that all of it (and the forest it clears round it) stays in this cell, so only this cell ever
        // shapes the ground, the rock and the trees at a point (one look-up)
        val margin = when (type) { Feature.CANYON -> 84.0; Feature.RIDGE -> 90.0; Feature.LAKE -> 84.0; else -> 54.0 }
        val cx = x0 + margin + h(911) * (WORLD_CELL - 2 * margin); val cz = z0 + margin + h(912) * (WORLD_CELL - 2 * margin)
        var lake: Lake? = null; var ridge: Ridge? = null; var canyon: Canyon? = null
        when (type) {
            Feature.LAKE -> {
                val r = 30.0 + h(914) * 18.0
                lake = Lake(cx, cz, r, hillHeight(cx, cz) - 1.2, h(915) < 0.75, dx, dz)
            }
            Feature.RIDGE -> ridge = Ridge(cx, cz, dx, dz, h(916) < 0.7, if (h(917) < 0.5) -1 else 1, (h(918) - 0.5) * 40.0)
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
            val nearFeature = when (type) {
                Feature.CANYON -> hypot(mx - cx, mz - cz) < CANYON_LEN / 2 + 30
                Feature.RIDGE -> ridge!!.hill.let { hl -> abs(hl.along(mx, mz)) < hl.reach + 25 && abs(hl.across(mx, mz)) < hl.wide + 25 }
                Feature.LAKE -> hypot(mx - cx, mz - cz) < 95.0
                Feature.OPEN -> false
            }
            if (nearFeature) continue
            if (ramps.any { hypot(it.x - rx, it.z - rz) < 45 }) continue
            // whole ramp (and its run-up) inside the cell: only its own cell ever shapes the ground
            if (rx - x0 < 28 || x0 + WORLD_CELL - rx < 28 || rz - z0 < 28 || z0 + WORLD_CELL - rz < 28) continue
            ramps += r
        }
        return WorldCell(type, ramps, listOfNotNull(lake), listOfNotNull(ridge), listOfNotNull(canyon))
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
        val side = ((RAMP_HALF - l) / RAMP_EDGE).coerceIn(0.0, 1.0)
        return RAMP_H * (u / RAMP_LEN).pow(1.25) * side * side * (3 - 2 * side)
    }

    /** A lake's basin: [g] the ground without it; inside the lake it sinks to LAKE_DEPTH under the water (also in GLSL). */
    /** Course lakes are 5x deeper and their tube makes an S under the water; free-ride lakes are unchanged. */
    val lakeDepth get() = if (courseMode) 200.0 else LAKE_DEPTH
    val tubeBendAmp get() = if (courseMode) 30.0 else 0.0
    /** The S: the pipe's sideways offset [up] m from the lake's middle. Zero, with zero slope, at both ends. Also in GLSL. */
    fun tubeBend(k: Lake, up: Double): Double {
        val t = up / (0.75 * k.r)
        if (abs(t) >= 1.0) return 0.0
        return tubeBendAmp * kotlin.math.sin(Math.PI * t) * (1 + kotlin.math.cos(Math.PI * t)) / 1.3
    }
    fun tubeSlope(k: Lake, u: Double) = tubeBend(k, u - k.tubeLen / 2 + 0.5) - tubeBend(k, u - k.tubeLen / 2 - 0.5)
    /** The bed's rise per metre along the tube at [u]. */
    fun tubeGrade(k: Lake, u: Double) = (tubeAxisY(k, u + 0.5) - tubeAxisY(k, u - 0.5))
    /** The pipe's frame at [u]: axis point, way, right and up, each (x, y, z); the cross-section is square to the way. */
    fun tubeFrame(k: Lake, u: Double): Array<DoubleArray> {
        val b = tubeBend(k, u - k.tubeLen / 2); val sl = tubeSlope(k, u); val g = tubeGrade(k, u)
        val h = kotlin.math.hypot(1.0, sl)
        val ax = (k.dx + k.dz * sl) / h; val az = (k.dz - k.dx * sl) / h
        val gh = g / h; val n = kotlin.math.hypot(1.0, gh)
        return arrayOf(doubleArrayOf(k.ax + k.dx * u + k.dz * b, tubeAxisY(k, u), k.az + k.dz * u - k.dx * b),
            doubleArrayOf(ax / n, gh / n, az / n), doubleArrayOf(-az, 0.0, ax), doubleArrayOf(-ax * gh / n, 1 / n, -az * gh / n))
    }
    fun axisDistance(k: Lake, x: Double, y: Double, z: Double, start: Double): Double {
        var u = start; var d = 0.0
        repeat(5) {
            val (p, way) = tubeFrame(k, u)
            val qx = x - p[0]; val qy = y - p[1]; val qz = z - p[2]
            d = kotlin.math.sqrt(qx * qx + qy * qy + qz * qz)
            u += 0.8 * (qx * way[0] + qy * way[1] + qz * way[2])
        }
        return d
    }
    /** No snow or spores here: inside the glass. */
    fun sheltered(x: Double, y: Double, z: Double): Boolean = cellAt(x, z).lakes.any { k ->
        if (!k.tube) false else {
            val (u, l) = tubeLocal(k, x, z)
            val out = if (u < 0.0) -u else u - k.tubeLen
            (out in 0.0..CAVE_OUT && kotlin.math.hypot(l, y - tubeAxisY(k, u.coerceIn(0.0, k.tubeLen))) < TUBE_R + 3.0) ||
            u > 0.0 && u < k.tubeLen && axisDistance(k, x, y, z, u) < TUBE_R
        }
    }

    /** The bed is dug out under the pipe, so the ground never comes into it. Also in GLSL. */
    fun trough(k: Lake, x: Double, z: Double, g: Double): Double {
        if (!k.tube || !courseMode) return g
        val (u, l) = tubeLocal(k, x, z)
        if (u < 0.0 || u > k.tubeLen || abs(l) >= TUBE_R + 14.0) return g
        val floor = tubeAxisY(k, u) - TUBE_R * kotlin.math.hypot(1.0, tubeGrade(k, u)) - 1.2
        if (g <= floor) return g
        return g + (floor - g) * (1 - smoothUnit((abs(l) - TUBE_R - 1.0) / 13.0))
    }

    /** A rounded lip along a course lake's edge. Also in GLSL. */
    fun shore(k: Lake, x: Double, z: Double): Double {
        if (!courseMode || !k.tube) return 0.0
        val e = abs(hypot(x - k.x, z - k.z) - k.r) / SHORE_WIDE
        if (e >= 1.0) return 0.0
        val (_, l) = tubeLocal(k, x, z)
        return SHORE_JUMP * (1 - smoothUnit(e)) * smoothUnit((abs(l) - 32.0) / 18.0)
    }

    /** The low, smooth banks leading into the mouths: ground, never a wall. Also in GLSL. */
    fun bank(k: Lake, x: Double, z: Double): Double {
        if (!courseMode || !k.tube) return 0.0
        val (u, l) = tubeLocal(k, x, z)
        val out = if (u < k.tubeLen / 2) -u else u - k.tubeLen
        if (out <= 0.0 || out >= FUNNEL_LEN) return 0.0
        val c = (abs(l) - FUNNEL_HALF - FUNNEL_FLARE * out) / 18.0
        if (c <= 0.0 || c >= 1.0) return 0.0
        val w = kotlin.math.sin(Math.PI * c)
        return 3.0 * w * w * smoothUnit(out / 12.0) * (1 - smoothUnit(out / FUNNEL_LEN))
    }

    fun lakeBasin(k: Lake, x: Double, z: Double, g: Double): Double {
        val u = hypot(x - k.x, z - k.z) / k.r
        if (u >= 1) return g
        val t = ((1 - u) / LAKE_BANK).coerceIn(0.0, 1.0)
        val bowl = t * t * (3 - 2 * t)
        val dunes = if (courseMode) 5.0 * kotlin.math.sin(x * .07) * kotlin.math.sin(z * .09) + 1.8 * kotlin.math.sin(x * .21 + z * .13) else 0.0
        return g - (g - (k.level - lakeDepth)) * bowl + dunes * bowl
    }

    /** The ground's height at (x, z): the runner's bumps, the hills, and the ramps and lake of its cell. */
    fun height(x: Double, z: Double, bumps: Double): Double {
        var g = bumps + hillHeight(x, z)
        val c = cellAt(x, z)
        for (r in c.ramps) g += rampRise(r, x, z)
        if (courseMode) {   // (the course's own hills and gorges; also in GLSL, Shaders.GROUND_FN)
            val cr = RaceTrack.course
            for (p in cr.reliefs) g += p.rise(x, z)
            cr.polar?.let { g += PolarGround.rise(it, cr.polarRelief, x, z) }
        }
        for (k in c.lakes) g = trough(k, x, z, lakeBasin(k, x, z, flattenTube(k, x, z, g))) + shore(k, x, z) + bank(k, x, z)
        return g
    }

    /**
     * (2.2.0) The pad the tube lies on: the ground is brought to the water's level in a strip along the tube (full to the glass's width + 4 m, gone
     * at + 24 m; along it full to 4 m past the ends, gone at 28 m), so the bed in the lake is the bowl and on land the pipe lies on level ground.
     * Also in GLSL (Shaders.GROUND_FN): keep them the same.
     */
    fun flattenTube(k: Lake, x: Double, z: Double, g: Double): Double {
        if (!k.tube) return g
        val px = x - k.x; val pz = z - k.z
        val up = px * k.dx + pz * k.dz
        val u = abs(up); val l = abs(px * k.dz - pz * k.dx - tubeBend(k, up))
        val w = (1 - smoothUnit((l - (TUBE_R + 4.0)) / 20.0)) * (1 - smoothUnit((u - (k.tubeLen / 2 + 4.0)) / 24.0))
        return g + (k.level - g) * w
    }
    private fun smoothUnit(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }

    /** The bed the tube lies on, [up] m from the lake's middle along the tube (signed): the lake's bowl, level with the water beyond the lake's edge. */
    fun tubeBed(k: Lake, up: Double): Double {
        val v = abs(up) / k.r
        if (v >= 1.0) return k.level
        val t = ((1 - v) / LAKE_BANK).coerceIn(0.0, 1.0)
        return k.level - lakeDepth * t * t * (3 - 2 * t)
    }
    /** The tube's axis height [u] m from its start. */
    fun tubeAxisY(k: Lake, u: Double) = tubeBed(k, u - k.tubeLen / 2) + TUBE_AXIS

    /** The ramps within [reach] m of (x, z), the nearest first, at most [max] (for the ground shader). */
    fun rampsNear(x: Double, z: Double, reach: Double, max: Int): List<Ramp> = around(x, z).flatMap { it.ramps }.distinct()
        .filter { hypot(it.x - x, it.z - z) < reach }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)

    fun lakesNear(x: Double, z: Double, reach: Double, max: Int): List<Lake> = around(x, z).flatMap { it.lakes }.distinct()
        .filter { hypot(it.x - x, it.z - z) < reach + it.r }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)

    fun ridgesNear(x: Double, z: Double, reach: Double): List<Ridge> = around(x, z).flatMap { it.ridges }.distinct().filter { hypot(it.x - x, it.z - z) < reach + RIDGE_LEN }
    fun canyonsNear(x: Double, z: Double, reach: Double): List<Canyon> = around(x, z).flatMap { it.canyons }.distinct().filter { hypot(it.x - x, it.z - z) < reach + CANYON_LEN }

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
        val u = px * k.dx + pz * k.dz
        return u to (px * k.dz - pz * k.dx - tubeBend(k, u - k.tubeLen / 2))
    }

    /** Whether (x, z) is on the tube's way (within its glass, along its length). */
    fun inTubeWay(k: Lake, x: Double, z: Double): Boolean {
        if (!k.tube) return false
        val (u, l) = tubeLocal(k, x, z)
        return u in 0.0..k.tubeLen && abs(l) < TUBE_R
    }

    /** The lake whose water is at (x, z) (the ground under it below its level), or null. */
    fun waterAt(x: Double, z: Double): Lake? {
        for (k in cellAt(x, z).lakes) if (hypot(x - k.x, z - k.z) < k.r && groundHeight(x, z) < k.level) return k
        return null
    }

    private fun smooth01(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }

    /** How high the skin lies over the plain where a hill or a wall rises [r] m: the rise, lifted a hair so it never z-fights with the ground (eased in from nothing). */
    fun skinOver(r: Double) = r + SKIN_LIFT * minOf(1.0, r / 0.5)

    /** A canyon wall's rise (m) [o] m out from the floor's edge: the inner face, the top, and the long bank down on the outside (1.9.6). */
    fun canyonWall(o: Double): Double = when {
        o <= 0.0 -> 0.0
        o < CANYON_FACE -> CANYON_H * smooth01(o / CANYON_FACE)
        o < CANYON_FACE + CANYON_TOP -> CANYON_H
        o < CANYON_WALL -> CANYON_H * (1 - smooth01((o - CANYON_FACE - CANYON_TOP) / CANYON_SLOPE))
        else -> 0.0
    }

    /** The share (0..1) of its height a canyon's wall has [u] m along it: it runs down to nothing at the two ends. */
    fun canyonEnd(u: Double): Double = (1.0 - (2 * abs(u) / CANYON_LEN).pow(8)).coerceIn(0.0, 1.0)

    /**
     * 1.9.6: a hill's skin and a canyon wall's are ground a pod rides on, not rock that stops it. This is how high that surface lies over the
     * plain at (x, z) ([g] the plain's height there), or -1 where there is none: past the hill, in an open cutting, on a canyon's floor. Over a
     * hill's roofed way the pod is either under the roof (down in the way: no skin for it) or on it, by its height [y].
     */
    fun skinAt(x: Double, z: Double, y: Double = Double.POSITIVE_INFINITY, g: Double = groundHeight(x, z)): Double {
        val c = cellAt(x, z)
        var best = -1.0
        for (r in c.ridges) best = max(best, hillSkin(r.hill, x, z, y, g))
        for (k in c.lakes) for (h in k.hills) best = max(best, hillSkin(h, x, z, y, g))
        for (cy in c.canyons) best = max(best, canyonSkin(cy, x, z))
        return best
    }

    private fun hillSkin(h: Hill, x: Double, z: Double, y: Double, g: Double): Double {
        val u = h.along(x, z); val l = h.across(x, z)
        val a = abs(u); val b = abs(l)
        if (a >= h.reach || b >= h.wide) return -1.0
        val r = h.rise(u, l)
        if (r <= 0.0) return -1.0
        val top = skinOver(r)
        if (b < h.way) {
            if (a > h.half) return -1.0                    // the open cutting: the way is dug out, the floor is the plain
            if (y < g + top - ROOF_LAYER) return -1.0      // down in the way, under its roof
        }
        return top
    }

    private fun canyonSkin(cy: Canyon, x: Double, z: Double): Double {
        val (u, l) = canyonLocal(cy, x, z)
        if (abs(u) >= CANYON_LEN / 2) return -1.0
        val o = abs(l) - CANYON_HALF
        if (o <= 0.0) return -1.0                          // the floor
        val r = canyonWall(o) * canyonEnd(u)
        return if (r <= 0.0) -1.0 else skinOver(r)
    }

    /**
     * What a pod at (x, z), at height [y], rides on: the ground, a hill's or a canyon wall's skin (1.9.6: it rides over them, nothing stops it),
     * or the water of a lake over it - unless the pod is in the lake's tube ([inTube]), where it rides the bottom.
     */
    fun surface(x: Double, z: Double, inTube: Boolean, y: Double = Double.POSITIVE_INFINITY): Double {
        val g = groundHeight(x, z)
        if (inTube) return g
        val cave = Cave.local(x, z)
        val base = max(g + max(max(0.0, skinAt(x, z, y, g)), if (cave == null) 0.0 else Cave.hill.support(cave.first, cave.second, y - g)), Bridges.support(x, z, y))
        var top = base
        if (courseMode) for (t in cellAt(x, z).lakes) {
            if (!t.tube) continue
            val (u, l) = tubeLocal(t, x, z)
            if (u <= MOUTH_ZONE || u >= t.tubeLen - MOUTH_ZONE || abs(l) >= TUBE_R) continue
            val roof = tubeAxisY(t, u) + kotlin.math.sqrt(TUBE_R * TUBE_R - l * l) * kotlin.math.hypot(1.0, tubeGrade(t, u))
            if (y >= roof - 2.5) top = max(top, roof)
        }
        val k = waterAt(x, z) ?: return top
        return max(top, k.level)
    }

    /**
     * Whether a pod at (x, z), height [y], is in a tube: over the pipe's length and inside its width, and below its top (2.2.0: the whole pipe is
     * the way, dry land or lake; a pod above it rides over it and drops in). [was] is not needed any more.
     */
    fun tubeState(x: Double, z: Double, y: Double, was: Boolean): Boolean {
        for (k in cellAt(x, z).lakes) {
            if (!k.tube) continue
            val (u, l) = tubeLocal(k, x, z)
            if (u < 0.0 || u > k.tubeLen || abs(l) >= TUBE_R) continue
            if (courseMode && !was && u > MOUTH_ZONE && u < k.tubeLen - MOUTH_ZONE) return false
            return y < tubeAxisY(k, u) + TUBE_R * kotlin.math.hypot(1.0, tubeGrade(k, u))
        }
        return false
    }

    /** The lake whose pipe holds a pod at (x, z) (in its length, inside its width): the lake and how far along the pipe it is, or null. */
    fun pipeAt(x: Double, z: Double): Pair<Lake, Double>? {
        for (k in cellAt(x, z).lakes) {
            if (!k.tube) continue
            val (u, l) = tubeLocal(k, x, z)
            if (u < 0.0 || u > k.tubeLen || abs(l) >= TUBE_R) continue
            return k to u
        }
        return null
    }

    /** The eye (x, y, z) of a pod at (px, pz), kept inside the glass it is in or behind: the same point when no tube is concerned. */
    fun tubeEye(px: Double, pz: Double, inTube: Boolean, x: Double, y: Double, z: Double): Triple<Double, Double, Double> {
        for (k in cellAt(px, pz).lakes) {
            if (!k.tube) continue
            val (pu, pl) = tubeLocal(k, px, pz)
            val (u, l) = tubeLocal(k, x, z)
            val near = abs(pl) < TUBE_ROOM + 1.0 && pu > -TUBE_END && pu < k.tubeLen + TUBE_END
            val eyeIn = u > 0.0 && u < k.tubeLen && abs(l) < TUBE_R
            if (!near || !(inTube || eyeIn)) continue
            val cl = l.coerceIn(-TUBE_ROOM, TUBE_ROOM)
            val nx = x + k.dz * (cl - l); val nz = z - k.dx * (cl - l)
            val bed = groundHeight(nx, nz)
            val top = bed + TUBE_AXIS + kotlin.math.sqrt(TUBE_R * TUBE_R - cl * cl) - 1.6
            return Triple(nx, y.coerceIn(bed + 0.8, top), nz)
        }
        return Triple(x, y, z)
    }

    /** The camera at (x, y, z) is under a lake's water (in its tube): the lake, or null. */
    fun underwater(x: Double, y: Double, z: Double): Lake? {
        for (k in cellAt(x, z).lakes) if (hypot(x - k.x, z - k.z) < k.r && y < k.level) return k
        return null
    }

    /** How deep (0..1) the point is in a ridge's tunnel: 1 in its middle part, easing to 0 at its mouths (for the light). */
    fun inTunnel(x: Double, z: Double, y: Double = Double.NEGATIVE_INFINITY): Double {
        for (r in cellAt(x, z).ridges) {
            val (u, l) = ridgeLocal(r, x, z)
            if (abs(l) > r.hill.way || abs(u) > r.hill.half) continue
            // (1.9.6: a pod riding over the roof is not in the tunnel)
            if (y > groundHeight(x, z) + r.hill.rise(u, l) - ROOF_LAYER) return 0.0
            return ((r.hill.half - abs(u)) / 9.0).coerceIn(0.0, 1.0)
        }
        return 0.0
    }

    /** Whether (x, z), at height [y], is in a waterfall's curtain (over a ridge's first mouth, or at the foot of a canyon's fall). */
    fun inFall(x: Double, z: Double, y: Double): Boolean {
        val c = cellAt(x, z)
        for (r in c.ridges) {
            if (!r.falls) continue
            // the stream comes down the hill's flank and ends at its foot: the pod rides through its spray there
            val hl = r.hill
            val u = hl.along(x, z); val l = hl.across(x, z)
            if (abs(u - r.fallU) < 3.8 && l * r.fallSide > 0 && abs(abs(l) - (hl.widthAt(u) - 3.0)) < 4.0) return true
        }
        for (cy in c.canyons) {
            val (u, l) = canyonLocal(cy, x, z)
            // (1.9.6: at the foot of the wall's face; a pod riding the bank or the top is not in the spray)
            for ((fu, side) in cy.falls) if (abs(u - fu) < 3.8 && l * side > CANYON_HALF - 4.5 && l * side < CANYON_HALF + 1.0) return true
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
     * The push that takes a circle at (x, z) of radius [rad], at height [y] (its floor), out of the rock (a hill's flank, a canyon wall) or
     * back inside a hill's way or a tube's glass: (dx, dz), or null when it is free. The normal of the push is the direction of the hit.
     */
    fun pushOut(x: Double, z: Double, y: Double, rad: Double, inTube: Boolean): Pair<Double, Double>? {
        if (inTube) for (k in cellAt(x, z).lakes) {
            if (!k.tube) continue
            val (u, l) = tubeLocal(k, x, z)
            if (u > -TUBE_END && u < k.tubeLen + TUBE_END && abs(l) < TUBE_R + 2.0) {
                if (abs(l) <= TUBE_R - 0.5) return null
                val d = (TUBE_R - 0.5 - abs(l)) * sign(l); return Pair(k.dz * d, -k.dx * d)
            }
        }
        if (!inTube) for (k in cellAt(x, z).lakes) {   // (2.2.0) the glass is a wall from outside: a pod on the ground goes in at the mouths, not through the side
            if (!k.tube) continue
            val (u, l) = tubeLocal(k, x, z)
            if (u < 0.0 || u > k.tubeLen || abs(l) >= TUBE_R + rad) continue
            if (abs(l) < TUBE_R && (!courseMode || u <= MOUTH_ZONE || u >= k.tubeLen - MOUTH_ZONE || y >= tubeAxisY(k, u) + TUBE_R - 3.0)) continue
            if (y >= tubeAxisY(k, u) + TUBE_R - 1.0) continue
            val d = (TUBE_R + rad - abs(l)) * sign(l); return Pair(k.dz * d, -k.dx * d)
        }
        Cave.push(x, z, y)?.let { return it }
        Arches.push(x, z, y)?.let { return it }
        Bridges.push(x, z, y)?.let { return it }
        val c = cellAt(x, z)
        for (r in c.ridges) hillPush(r.hill, x, z, y, rad)?.let { return it }
        for (cy in c.canyons) {
            // (1.9.6) only the inner face of a wall guides a pod that is down on the floor; a pod on the top or the bank outside rides over
            val (u, l) = canyonLocal(cy, x, z)
            if (abs(u) < CANYON_LEN / 2) {
                val wallH = CANYON_H * canyonEnd(u)
                val a = abs(l)
                if (wallH > HILL_RIDE && a > CANYON_HALF - rad && a < CANYON_HALF + CANYON_FACE && y < groundHeight(x, z) + wallH * 0.5) {
                    val dl = (CANYON_HALF - rad - a) * sign(l)
                    return Pair(cy.dz * dl, -cy.dx * dl)
                }
            }
        }
        for (k in c.lakes) {
            for (h in k.hills) hillPush(h, x, z, y, rad)?.let { return it }
        }
        return null
    }

    /**
     * Hill [h] against a circle at (x, z), radius [rad], floor at [y] (1.9.6). The hill is ground: its flank and its crown are ridden over (see
     * [skinAt]), nothing there stops a pod. Only the way through it has walls: while they are higher than a pod may climb ([HILL_RIDE]) a pod down
     * in the way is kept inside them (guided along them, not stopped). A pod on the skin (over the roof, or on the cutting's rim) is free to ride on or fall in.
     */
    private fun hillPush(h: Hill, x: Double, z: Double, y: Double, rad: Double): Pair<Double, Double>? {
        val u = h.along(x, z); val l = h.across(x, z)
        val a = abs(u); val b = abs(l)
        if (a >= h.reach || b > h.way || b <= h.way - rad) return null
        val edge = h.rise(u, h.way)
        if (edge <= HILL_RIDE) return null
        if (y > groundHeight(x, z) + edge - 1.0) return null
        val d = (h.way - rad - b) * sign(l)
        return Pair(h.dz * d, -h.dx * d)
    }

    private fun sign(v: Double) = if (v < 0) -1.0 else 1.0

    // ───────── the forest ─────────

    /**
     * Whether a tree stands in the free world: none in the water, on a hill or in front of its portals, on a canyon, on a ramp or its
     * run-up; and (free ride only) the forest thins out into glades by [forestShare], so there is room to speed.
     */
    fun keeps(t: Tree): Boolean {
        val x = t.x; val z = t.z
        if (Bridges.covers(x, z)) return false
        if (Arches.covers(x, z)) return false
        val cave = Cave.local(x, z)
        if (cave != null && cave.first > -Cave.APRON - 5 && cave.first < Cave.LEN + 10 && abs(cave.second) < 50) return false
        val c = cellAt(x, z)
        for (k in c.lakes) {
            if (hypot(x - k.x, z - k.z) < k.r + 3) return false
            if (k.tube) { val (u, l) = tubeLocal(k, x, z); if (u > -12.0 && u < k.tubeLen + 12.0 && abs(l) < TUBE_R + 10.0) return false }   // (the pipe's way, 2.2.0)
        }
        for (r in c.ridges) { val h = r.hill; if (h.clears(h.along(x, z), h.across(x, z))) return false }
        for (cy in c.canyons) { val (u, l) = canyonLocal(cy, x, z); if (abs(u) < CANYON_LEN / 2 + 16 && abs(l) < CANYON_HALF + CANYON_WALL + 3) return false }
        for (r in c.ramps) {
            val px = x - r.x; val pz = z - r.z
            val u = px * r.dx + pz * r.dz; val l = abs(px * r.dz - pz * r.dx)
            if (u > -28 && u < RAMP_LEN + 30 && l < RAMP_HALF + 4) return false
        }
        if (!courseMode && hash(floor(x / CELL).toInt(), floor(z / CELL).toInt(), 4411) > forestShare(x, z)) return false
        return true
    }

    /**
     * How much of the lattice's trees stand at (x, z), 0..1: a slow pattern of groves (1) and glades ([GLADE_MIN], a few trees left),
     * about 150-250 m across. Deterministic, so every phone has the same woods.
     */
    fun forestShare(x: Double, z: Double): Double {
        val n = sin(x * 0.0145 + 1.7 * sin(z * 0.0061)) * cos(z * 0.0121 - 1.3 * sin(x * 0.0053))
        val t = ((n + 0.25) / 0.6).coerceIn(0.0, 1.0)
        return GLADE_MIN + (1.0 - GLADE_MIN) * t * t * (3 - 2 * t)
    }
}

/** Whether a tree stands in the free ride (the world's clearings, and the thinner forest: see RIDE_TREES). */
fun rideKeeps(t: Tree) = World.keeps(t)
