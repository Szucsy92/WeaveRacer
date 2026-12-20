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
/** The tube's axis over the lake's floor (m): the tube is half buried in it (1.5.0; it was 3.0 and the pipe lay on the floor). */
const val TUBE_AXIS = 1.3
/** The hills the tube starts and ends in (1.5.0): the roofed part's half length, the cutting beyond it, the half width of the foot, the height, the way's half width and arch (m). */
const val TUBE_HILL_HALF = 4.0
const val TUBE_HILL_CUT = 12.0
const val TUBE_HILL_WIDE = 16.0
const val TUBE_HILL_H = 9.0
const val TUBE_WAY = 3.9
const val TUBE_ARCH = 5.2
/** A ridge's hill (1.5.0): the length of its tunnel, the half width of its foot, its height, the cutting leading to each portal; the tunnel's half width and height (m). */
const val RIDGE_LEN = 64.0
const val RIDGE_HALF = 40.0
const val RIDGE_H = 13.0
const val RIDGE_CUT = 34.0
const val TUNNEL_HALF = 5.5
const val TUNNEL_H = 7.0
/** A hill's flank is a bank a pod may ride up to this high (m); above it, it is rock (the pod is stopped, a hard hit crashes it). */
const val HILL_RIDE = 1.0
/** A canyon: its length, the half width of its floor between the walls, the walls' thickness and height (m). */
const val CANYON_LEN = 130.0
const val CANYON_HALF = 8.0
const val CANYON_WALL = 9.0
const val CANYON_H = 17.0
/**
 * The forest is thinner than the runner's: a pod at 40 m/s needs room (the lattice's share of cells with a tree). 1.5.0: 0.20 in a grove,
 * and [forestShare] thins it to [GLADE_MIN] of that in the glades, so there are open stretches to speed over and groves to weave in.
 */
const val RIDE_TREES = 0.20
const val GLADE_MIN = 0.12
/** 1.8.0: the world's own (random) ramps keep this far (m) off the course's middle line in the course race: the jumps on the course are laid out by hand (Tracks.kt). */
const val COURSE_RAMP_FREE = 62.0

enum class Feature { OPEN, LAKE, RIDGE, CANYON }

/** A ramp: where its foot is, which way it rises (unit vector), so its lip is RAMP_LEN further on. */
class Ramp(val x: Double, val z: Double, val dx: Double, val dz: Double)

/** A lake: its middle, radius, the height of its water; the tube across its bottom (from (ax, az) along (dx, dz), [len] m) or none. */
class Lake(val x: Double, val z: Double, val r: Double, val level: Double, val tube: Boolean, val dx: Double, val dz: Double) {
    val tubeLen get() = 2 * r + 12
    val ax get() = x - dx * (r + 6); val az get() = z - dz * (r + 6)
    /** The two hills the tube starts and ends in (1.5.0): its first and last 8 m are their tunnels, so it is dug into the shore's foot. */
    val hills: List<Hill> = if (!tube) emptyList() else listOf(TUBE_HILL_HALF, 2 * r + 12 - TUBE_HILL_HALF).map { u ->
        Hill(x - dx * (r + 6) + dx * u, z - dz * (r + 6) + dz * u, dx, dz, TUBE_HILL_HALF, TUBE_HILL_CUT, TUBE_HILL_WIDE, TUBE_HILL_H, TUBE_WAY, TUBE_ARCH, 14.0)
    }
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
    // (1.8.0: the tunnels of the courses, see Tracks.kt, have measures of their own: shorter, wider, higher)
    half: Double = RIDGE_LEN / 2, cut: Double = RIDGE_CUT, wide: Double = RIDGE_HALF, high: Double = RIDGE_H,
    way: Double = TUNNEL_HALF, arch: Double = TUNNEL_H, lane: Double = 20.0,
) {
    val hill = Hill(x, z, dx, dz, half, cut, wide, high, way, arch, lane)
}

/** A canyon: its middle, its direction (unit), the phase of its winding, and the places (m along it, the side) of its waterfalls. */
class Canyon(val x: Double, val z: Double, val dx: Double, val dz: Double, val phase: Double, val falls: List<Pair<Double, Int>>) {
    /** How far the floor's middle is off the straight line at [u] m along (-L/2..L/2): a slow S. */
    fun offset(u: Double) = 16.0 * sin(u / CANYON_LEN * 2 * PI + phase) * (1 - (2 * u / CANYON_LEN).pow(4))
}

/** A course tunnel's hill, and the lane in front of it, lie within this distance (m) of its middle. */
const val COURSE_TUNNEL_BOX = 84.0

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

    /** Counts the times the world was made again (the course race's course changed): the renderer's lists of what is near are stale when it moves. */
    @Volatile var version = 0; private set
    private var courseId = -1

    /**
     * The course race keeps the world's features off its start stretch and its whole course, and has the course's own jump ramps and tunnels; the
     * free ride does not: switching forgets the made cells (1.8.0: so does a change of the course, see [RaceTrack.select]: call that first).
     */
    fun useCourse(on: Boolean) {
        val id = RaceTrack.id
        if (on != courseMode || (on && id != courseId)) { courseMode = on; courseId = if (on) id else -1; cells.clear(); version++ }
    }

    /** The course race keeps the start stretch open (the grid); everywhere else the course is the open world, with its water, rock and ramps. */
    private fun onCourse(x: Double, z: Double, reach: Double) = courseMode && RaceTrack.nearStart(x, z, reach + 30)

    /**
     * 1.7.3: in the course race a ridge, a canyon or a lake (rock and glass the pod cannot climb: it stood at 1-2 km/h in front of a hill's
     * flank) never stands where the course leads. The reach is the farthest the feature's footprint goes from its middle (ridge 77 m, canyon 73 m,
     * a lake with its tube's hills 68 m) plus how far the course's own relief reaches ([CourseRelief.REACH]) and a margin. The ramps do not mind: they are ground, a pod rides them.
     */
    private fun blocksCourse(x: Double, z: Double, type: Feature): Boolean {
        if (!courseMode) return false
        val extent = when (type) { Feature.RIDGE -> 80.0; Feature.CANYON -> 76.0; Feature.LAKE -> 72.0; Feature.OPEN -> return false }
        return RaceTrack.nearCourse(x, z, extent + CourseRelief.REACH + 4.0)   // (1.7.4: clear of the course's own hills and gorges too)
    }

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
        val margin = when (type) { Feature.CANYON -> 84.0; Feature.RIDGE -> 90.0; Feature.LAKE -> 84.0; else -> 54.0 }
        val cx = x0 + margin + h(911) * (WORLD_CELL - 2 * margin); val cz = z0 + margin + h(912) * (WORLD_CELL - 2 * margin)
        if (type != Feature.OPEN && (onCourse(cx, cz, 95.0) || blocksCourse(cx, cz, type))) type = Feature.OPEN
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
            if (onCourse(mx, mz, 30.0)) continue
            if (courseMode && RaceTrack.nearCourse(mx, mz, COURSE_RAMP_FREE)) continue   // (1.8.0: the jumps on the course are the course's own)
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
        if (courseMode) {
            g += CourseRelief.rise(x, z)   // (1.7.4: the course's own hills and gorges; also in GLSL, Shaders.GROUND_FN)
            val cr = RaceTrack.ramps       // (1.8.0: and its jump ramps: the same formula as the others, in the same uniforms for the GPU)
            for (k in cr.indices) g += rampRise(cr[k], x, z)
        }
        c.lake?.let { g = lakeBasin(it, x, z, g) }
        return g
    }

    /** The ramps within [reach] m of (x, z), the nearest first, at most [max] (for the ground shader). */
    fun rampsNear(x: Double, z: Double, reach: Double, max: Int): List<Ramp> {
        val all = ArrayList<Ramp>()
        for (c in around(x, z)) all += c.ramps
        if (courseMode) all += RaceTrack.ramps
        return all.filter { hypot(it.x - x, it.z - z) < reach }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)
    }

    fun lakesNear(x: Double, z: Double, reach: Double, max: Int): List<Lake> = around(x, z).mapNotNull { it.lake }
        .filter { hypot(it.x - x, it.z - z) < reach + it.r }.sortedBy { hypot(it.x - x, it.z - z) }.take(max)

    fun ridgesNear(x: Double, z: Double, reach: Double): List<Ridge> {
        val out = around(x, z).mapNotNull { it.ridge }.filter { hypot(it.x - x, it.z - z) < reach + RIDGE_LEN }
        if (!courseMode) return out
        return out + RaceTrack.tunnels.filter { hypot(it.x - x, it.z - z) < reach + COURSE_TUNNEL_REACH }
    }

    /** The course's tunnel whose hill (and the lane in front of its mouths) holds (x, z), or null (the course race only). */
    fun courseTunnelAt(x: Double, z: Double): Ridge? {
        if (!courseMode) return null
        val ts = RaceTrack.tunnels
        for (k in ts.indices) {
            val r = ts[k]
            val dx = x - r.x; val dz = z - r.z
            if (dx * dx + dz * dz < COURSE_TUNNEL_BOX * COURSE_TUNNEL_BOX) return r
        }
        return null
    }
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
        val r = cellAt(x, z).ridge ?: courseTunnelAt(x, z) ?: return 0.0
        val (u, l) = ridgeLocal(r, x, z)
        if (abs(l) > r.hill.way || abs(u) > r.hill.half) return 0.0
        return ((r.hill.half - abs(u)) / 9.0).coerceIn(0.0, 1.0)
    }

    /** Whether (x, z), at height [y], is in a waterfall's curtain (over a ridge's first mouth, or at the foot of a canyon's fall). */
    fun inFall(x: Double, z: Double, y: Double): Boolean {
        val c = cellAt(x, z)
        c.ridge?.let { r ->
            if (!r.falls) return@let
            // the stream comes down the hill's flank and ends at its foot: the pod rides through its spray there
            val hl = r.hill
            val u = hl.along(x, z); val l = hl.across(x, z)
            if (abs(u - r.fallU) < 3.8 && l * r.fallSide > 0 && abs(abs(l) - (hl.widthAt(u) - 3.0)) < 4.0) return true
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
     * The push that takes a circle at (x, z) of radius [rad], at height [y] (its floor), out of the rock (a hill's flank, a canyon wall) or
     * back inside a hill's way or a tube's glass: (dx, dz), or null when it is free. The normal of the push is the direction of the hit.
     */
    fun pushOut(x: Double, z: Double, y: Double, rad: Double, inTube: Boolean): Pair<Double, Double>? {
        val c = cellAt(x, z)
        (c.ridge ?: courseTunnelAt(x, z))?.let { r -> hillPush(r.hill, x, z, y, rad)?.let { return it } }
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
            for (h in k.hills) hillPush(h, x, z, y, rad)?.let { return it }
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

    /**
     * Hill [h] against a circle at (x, z), radius [rad], floor at [y]. In the way, while the way's walls are higher than a pod may climb
     * ([HILL_RIDE]) it is kept inside them. Outside it, the flank is a bank up to [HILL_RIDE] high and rock above: a pod that has reached the
     * rock (counting its radius along the slope) is taken back down the slope to where it just clears it. A pod over the hill (flying) is free.
     */
    private fun hillPush(h: Hill, x: Double, z: Double, y: Double, rad: Double): Pair<Double, Double>? {
        val u = h.along(x, z); val l = h.across(x, z)
        val a = abs(u); val b = abs(l)
        if (a >= h.reach + rad || b >= h.wide + rad) return null
        val s = sign(l)
        if (b <= h.way) {
            if (a < h.reach && b > h.way - rad && h.rise(u, h.way) > HILL_RIDE) {
                val d = (h.way - rad - b) * s
                return Pair(h.dz * d, -h.dx * d)
            }
            return null
        }
        val r0 = h.rise(u, l)
        if (r0 <= 0.0 && a >= h.reach) return null
        if (y > groundHeight(x, z) + r0 + 0.3) return null
        val e = 0.8
        val gu = (h.rise(u + e, l) - h.rise(u - e, l)) / (2 * e)
        val gl = (h.rise(u, l + e) - h.rise(u, l - e)) / (2 * e)
        val g = hypot(gu, gl)
        val eff = r0 + rad * g
        if (eff <= HILL_RIDE) return null
        val du: Double; val dl: Double
        if (g < 0.03) {
            // on a crown (only from deep inside the hill, e.g. after a landing): out across, the short way
            du = 0.0; dl = s * (h.widthAt(u) - b + rad)
        } else {
            val step = (eff - HILL_RIDE) / g + 0.02
            du = -gu / g * step; dl = -gl / g * step
        }
        return Pair(h.dx * du + h.dz * dl, h.dz * du - h.dx * dl)
    }

    private fun sign(v: Double) = if (v < 0) -1.0 else 1.0

    // ───────── the forest ─────────

    /**
     * Whether a tree stands in the free world: none in the water, on a hill or in front of its portals, on a canyon, on a ramp or its
     * run-up; and (free ride only) the forest thins out into glades by [forestShare], so there is room to speed.
     */
    fun keeps(t: Tree): Boolean {
        val x = t.x; val z = t.z
        val c = cellAt(x, z)
        c.lake?.let { k ->
            if (hypot(x - k.x, z - k.z) < k.r + 3) return false
            for (h in k.hills) if (h.clears(h.along(x, z), h.across(x, z))) return false
        }
        (c.ridge ?: courseTunnelAt(x, z))?.let { r -> val h = r.hill; if (h.clears(h.along(x, z), h.across(x, z))) return false }
        c.canyon?.let { cy -> val (u, l) = canyonLocal(cy, x, z); if (abs(u) < CANYON_LEN / 2 + 16 && abs(l) < CANYON_HALF + CANYON_WALL + 3) return false }
        for (r in c.ramps) if (inFrontOfRamp(r, x, z)) return false
        if (courseMode) { val cr = RaceTrack.ramps; for (k in cr.indices) if (inFrontOfRamp(cr[k], x, z)) return false }
        if (!courseMode && hash(floor(x / CELL).toInt(), floor(z / CELL).toInt(), 4411) > forestShare(x, z)) return false
        return true
    }

    /** Whether (x, z) is on a ramp, its run-up or its landing: no tree stands there. */
    private fun inFrontOfRamp(r: Ramp, x: Double, z: Double): Boolean {
        val px = x - r.x; val pz = z - r.z
        val u = px * r.dx + pz * r.dz; val l = abs(px * r.dz - pz * r.dx)
        return u > -28 && u < RAMP_LEN + 30 && l < RAMP_HALF + 4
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
