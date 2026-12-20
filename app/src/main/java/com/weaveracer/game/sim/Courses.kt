/*
 * Weave Racer - sim/Courses.kt
 * The courses (1.8.0, 1.9.0): eight routes on the map: four of straights and arcs (laid out here) and four curved ones (closed curves round the origin; see [PolarShape]), each with its own character, chosen at random for every game. A course is a closed line of
 * straights and arcs (corners rounded by a fillet), and the world's elements stand ON it, laid along its straights, so the way through
 * each is clear: the ramps (the jumps), the ridges with their tunnels (a waterfall over one mouth), a winding canyon (the line follows
 * its S), a lake whose glass tube the line dives into, and the ground itself: hills the line climbs over and gorges it runs through
 * ([ReliefPiece]: the height field rises, nothing is rock). In the course race the world has nothing else (World.makeCourseCell).
 *
 * A course is built from its [CourseSpec] ([Courses.build]) and handed to [RaceTrack.select]. Positions along it are arc lengths (m)
 * from the start line. Pure Kotlin: CoursesTest.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A corner of the middle line (a vertex of its polygon) and the radius of the arc that rounds it (0: a plain point of the line). */
class Corner(val x: Double, val z: Double, val r: Double)
/** Ramps across the course at [s] m: one at each lateral offset of [lanes] (m, + to the right of the way of travel). */
class RampSpec(val s: Double, val lanes: DoubleArray)
/** A tunnel through a ridge at [s]. [big]: the roomy tunnel of the curved courses (a wide way, laid on the chord of the line), else the narrow one of the straight ones. */
class RidgeSpec(val s: Double, val falls: Boolean, val big: Boolean = false)
class LakeSpec(val s: Double, val r: Double)
/** A hill (the ground rises over the course) or a gorge (banks rise on both sides of it): its middle [s], half length, height. */
class ReliefSpec(val s: Double, val half: Double, val height: Double, val gorge: Boolean)
/** A canyon on the straight after corner [after], its middle [t] m from that corner's vertex; the line follows its S. */
class CanyonSpec(val after: Int, val t: Double, val phase: Double, val falls: List<Pair<Double, Int>>)

/** One wave of a curved course's radius: amp * sin(k t + phase) (as a share of r0). */
class Harmonic(val amp: Double, val k: Int, val phase: Double)

/** A curved course: the closed curve r(t) = r0 (1 + sum amp sin(k t + phase)) round the origin, t the angle (up to four waves). The start line is at t = 0. */
class PolarShape(val r0: Double, val harm: List<Harmonic>) {
    fun radius(t: Double): Double { var s = 1.0; for (h in harm) s += h.amp * sin(h.k * t + h.phase); return r0 * s }
    /** dr/dt. */
    fun radiusSlope(t: Double): Double { var s = 0.0; for (h in harm) s += h.amp * h.k * cos(h.k * t + h.phase); return r0 * s }
}

/** A hill or a gorge of a curved course: the angle of its middle round the origin (rad), half its length along the course (m), its height (m), and which. It follows the curve. */
class PolarRelief(val center: Double, val half: Double, val height: Double, val gorge: Boolean)

class CourseSpec(
    val name: String,
    /** The corners of a course of straights and arcs; empty for a curved ([polar]) one. */
    val corners: List<Corner>,
    /** The start line: [startOff] m after the end of corner [startAfter]'s arc. */
    val startAfter: Int, val startOff: Double,
    val pads: DoubleArray,
    val canyons: List<CanyonSpec> = emptyList(),
    val ramps: List<RampSpec> = emptyList(),
    val ridges: List<RidgeSpec> = emptyList(),
    val lakes: List<LakeSpec> = emptyList(),
    val reliefs: List<ReliefSpec> = emptyList(),
    /** A curved course (instead of corners), and its hills and gorges (which follow the curve). */
    val polar: PolarShape? = null,
    val polarRelief: List<PolarRelief> = emptyList(),
)

/**
 * A piece of the course's own ground, straight: its middle (x, z), its direction (dx, dz) (unit), half length [half] along it and [height].
 * A hill: full over a crest of [HILL_CREST] of the half length, flanks running down to nothing at the half length; across, full to [HILL_FLAT] m
 * off the line, nothing at [HILL_WIDE]. A gorge: the floor (the line's own plain ground) to [BANK_FROM] m off the line, then a bank rising to
 * [BANK_TO], on to [BANK_DOWN] and falling to nothing at [BANK_END]. Also in GLSL (Shaders.GROUND_FN, courseRise): keep them the same.
 */
class ReliefPiece(val x: Double, val z: Double, val dx: Double, val dz: Double, val half: Double, val height: Double, val gorge: Boolean) {
    fun rise(px: Double, pz: Double): Double {
        val qx = px - x; val qz = pz - z
        val u = abs(qx * dx + qz * dz)
        if (u >= half) return 0.0
        val l = abs(qx * dz - qz * dx)
        if (l >= RELIEF_REACH) return 0.0
        return if (!gorge) height * (1 - smooth(HILL_CREST * half, half, u)) * (1 - smooth(HILL_FLAT, HILL_WIDE, l))
        else height * (1 - smooth(GORGE_CREST * half, half, u)) * smooth(BANK_FROM, BANK_TO, l) * (1 - smooth(BANK_DOWN, BANK_END, l))
    }

    companion object {
        const val HILL_CREST = 0.30
        const val HILL_FLAT = 14.0
        const val HILL_WIDE = 52.0
        const val GORGE_CREST = 0.35
        const val BANK_FROM = 24.0
        const val BANK_TO = 48.0
        const val BANK_DOWN = 56.0
        const val BANK_END = 84.0
        const val RELIEF_REACH = 90.0
        /** How many pieces the ground shader holds. */
        const val MAX = 8
        fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
    }
}
private fun smooth(a: Double, b: Double, x: Double) = ReliefPiece.smooth(a, b, x)

/** A built course: the middle line sampled evenly ([Courses.SAMPLES] samples), and everything standing on it. */
class Course(
    val name: String,
    val xs: DoubleArray, val zs: DoubleArray, val dxs: DoubleArray, val dzs: DoubleArray,
    val length: Double,
    /** How far from the line the edge glow runs at each sample (m): narrower where the way is (a tunnel, a canyon, a tube). */
    val edge: DoubleArray,
    /** The boost pads: their middles, arc lengths from the start line (m). */
    val pads: DoubleArray,
    val ramps: List<Ramp>, val ridges: List<Ridge>, val canyons: List<Canyon>, val lakes: List<Lake>, val reliefs: List<ReliefPiece>,
    /** A curved course: its shape and its curved hills and gorges (the straight ones are in [reliefs]); null for a course of straights and arcs. */
    val polar: PolarShape? = null, val polarRelief: List<PolarRelief> = emptyList(),
)

/** The ground of a curved course: hills and gorges that follow its curve (also in GLSL, Shaders.GROUND_FN: keep them the same). */
object PolarGround {
    /** At most this many waves in a curved course's radius, and hills and gorges on it (the ground shader's arrays). */
    const val MAX_WAVES = 4
    const val MAX_FEATURES = 8
    /** The ground's rise over the plain at (x, z) (m, never negative). */
    fun rise(shape: PolarShape, feats: List<PolarRelief>, x: Double, z: Double): Double {
        val t = atan2(z, x); val r = shape.radius(t); val rp = shape.radiusSlope(t)
        val q = sqrt(r * r + rp * rp)
        val al = abs((hypot(x, z) - r) * r / q)    // how far across the course, close enough to the true distance
        if (al > ReliefPiece.RELIEF_REACH) return 0.0
        var g = 0.0
        for (f in feats) {
            var dt = t - f.center
            dt -= 2 * PI * floor((dt + PI) / (2 * PI))
            val a = abs(dt) * q                       // how far along it
            val len = f.half
            if (a >= len) continue
            g += if (!f.gorge) f.height * (1 - smooth(ReliefPiece.HILL_CREST * len, len, a)) * (1 - smooth(ReliefPiece.HILL_FLAT, ReliefPiece.HILL_WIDE, al))
            else f.height * (1 - smooth(ReliefPiece.GORGE_CREST * len, len, a)) * smooth(ReliefPiece.BANK_FROM, ReliefPiece.BANK_TO, al) *
                (1 - smooth(ReliefPiece.BANK_DOWN, ReliefPiece.BANK_END, al))
        }
        return g
    }
}

object Courses {
    const val SAMPLES = 1600
    /** The amplitude of a course canyon's S (m): gentler than the free ride's 16, a pod at speed must take it. */
    const val CANYON_AMP = 5.0
    private const val CANYON_STEP = 5.0
    /** The way of a straight course's ridge is wider than the free ride's: a pod at speed must find its portal. */
    const val LINE_TUNNEL_WAY = 7.0
    const val LINE_TUNNEL_ARCH = 7.5
    /** The roomy tunnels of the curved courses: the roofed part's half length, the cutting beyond it, the half width of the foot, the height, the way's half width and its arch, the lane the forest keeps off (m). */
    const val BIG_TUNNEL_HALF = 24.0
    const val BIG_TUNNEL_CUT = 22.0
    const val BIG_TUNNEL_WIDE = 36.0
    const val BIG_TUNNEL_HIGH = 15.0
    const val BIG_TUNNEL_WAY = 13.0
    const val BIG_TUNNEL_ARCH = 9.5
    const val BIG_TUNNEL_LANE = 24.0
    /** A big tunnel is laid on the chord of the course this far (m) each side of its middle. */
    const val BIG_TUNNEL_REACH = BIG_TUNNEL_HALF + BIG_TUNNEL_CUT

    private fun c(x: Double, z: Double, r: Double) = Corner(x, z, r)
    private fun lanes(vararg l: Double) = l

    /**
     * 1.9.6: a ramp is twice as wide (RAMP_HALF 9, 18 m across), so three abreast no longer fit the 45 m course: a row of three becomes two wide ones,
     * two stand at least 20 m apart (no overlap), and none reaches past the verge.
     */
    private fun rampLanes(l: DoubleArray): DoubleArray {
        var lanes = if (l.size >= 3) doubleArrayOf(-11.5, 11.5) else l
        if (lanes.size == 2 && abs(lanes[1] - lanes[0]) < 20.0) { val m = (lanes[0] + lanes[1]) / 2; lanes = doubleArrayOf(m - 10.0, m + 10.0) }
        val lim = RACE_HALF_WIDTH - RAMP_HALF - 0.5
        return DoubleArray(lanes.size) { lanes[it].coerceIn(-lim, lim) }
    }

    val specs: List<CourseSpec> = listOf(
        // 1: jumps in plenty, a hill to climb over and a gorge to run through, on a big rounded rectangle
        CourseSpec("Jump Park",
            corners = listOf(c(-380.0, -210.0, 100.0), c(380.0, -210.0, 100.0), c(380.0, 210.0, 100.0), c(-380.0, 210.0, 100.0)),
            startAfter = 0, startOff = 130.0,
            pads = doubleArrayOf(410.0, 790.0, 1290.0, 1700.0, 1895.0),
            ramps = listOf(
                RampSpec(130.0, lanes(-13.0, 0.0, 13.0)), RampSpec(650.0, lanes(-9.0)), RampSpec(720.0, lanes(9.0)),
                RampSpec(1360.0, lanes(-12.0, 0.0, 12.0)), RampSpec(1440.0, lanes(-12.0, 0.0, 12.0)),
                RampSpec(1730.0, lanes(13.0)), RampSpec(1790.0, lanes(-13.0)), RampSpec(1850.0, lanes(13.0))),
            reliefs = listOf(ReliefSpec(300.0, 80.0, 9.0, false), ReliefSpec(1130.0, 110.0, 9.0, true))),
        // 2: a winding canyon with waterfalls, a gorge, a hill and jumps, on a kidney of a course
        CourseSpec("Canyon Run",
            corners = listOf(c(-430.0, -120.0, 90.0), c(-60.0, -270.0, 100.0), c(420.0, -170.0, 100.0), c(380.0, 160.0, 90.0), c(-20.0, 60.0, 100.0), c(-330.0, 230.0, 90.0)),
            startAfter = 0, startOff = 100.0,
            pads = doubleArrayOf(165.0, 580.0, 885.0, 1080.0, 1790.0),
            canyons = listOf(CanyonSpec(1, 245.0, 1.1, listOf(-25.0 to 1, 30.0 to -1))),
            ramps = listOf(RampSpec(110.0, lanes(-12.0, 12.0)), RampSpec(830.0, lanes(-13.0, 0.0, 13.0)), RampSpec(1820.0, lanes(-12.0, 12.0)), RampSpec(1885.0, lanes(0.0))),
            reliefs = listOf(ReliefSpec(1210.0, 110.0, 8.5, true), ReliefSpec(1520.0, 80.0, 9.0, false))),
        // 3: two tunnels through ridges (a waterfall over one mouth), two hills and a jump out into the open, on a hexagon
        CourseSpec("Tunnel Ridge",
            corners = listOf(c(-300.0, -250.0, 110.0), c(300.0, -250.0, 110.0), c(480.0, 0.0, 110.0), c(300.0, 250.0, 110.0), c(-300.0, 250.0, 110.0), c(-480.0, 0.0, 110.0)),
            startAfter = 0, startOff = 100.0,
            pads = doubleArrayOf(150.0, 560.0, 1200.0, 1995.0),
            ridges = listOf(RidgeSpec(300.0, true), RidgeSpec(1450.0, false)),
            ramps = listOf(RampSpec(1700.0, lanes(-12.0, 12.0)), RampSpec(1780.0, lanes(0.0))),
            reliefs = listOf(ReliefSpec(577.0, 70.0, 8.5, false), ReliefSpec(888.0, 70.0, 10.0, false))),
        // 4: a lake whose glass tube the course dives into, hills, a gorge and jumps, on a pentagon
        CourseSpec("Lake Dive",
            corners = listOf(c(-400.0, -90.0, 100.0), c(-40.0, -270.0, 110.0), c(400.0, -130.0, 100.0), c(330.0, 210.0, 100.0), c(-230.0, 230.0, 100.0)),
            startAfter = 0, startOff = 100.0,
            pads = doubleArrayOf(130.0, 290.0, 730.0, 1060.0, 1410.0),
            lakes = listOf(LakeSpec(1235.0, 36.0)),
            ramps = listOf(RampSpec(760.0, lanes(-13.0, 0.0, 13.0)), RampSpec(830.0, lanes(0.0))),
            reliefs = listOf(ReliefSpec(403.0, 80.0, 9.0, false), ReliefSpec(1655.0, 90.0, 8.0, true))),
        // 5-8: four curved courses (closed curves round the origin, the waves of their radius their own): hills, gorges, tunnels and jumps laid along them
        // 5: the classic round, tuned: hills and gorges alternating, a tunnel on its one long straight, jump rows between them
        CourseSpec("Forest Loop", corners = emptyList(), startAfter = 0, startOff = 0.0,
            polar = PolarShape(255.0, listOf(Harmonic(0.20, 2, 0.6), Harmonic(0.09, 3, 2.1), Harmonic(0.05, 5, 4.0))),
            polarRelief = listOf(
                PolarRelief(0.856, 70.0, 9.0, false), PolarRelief(2.030, 95.0, 8.5, true), PolarRelief(2.855, 80.0, 10.0, false),
                PolarRelief(3.695, 110.0, 9.0, true), PolarRelief(4.516, 75.0, 8.0, false), PolarRelief(5.313, 100.0, 9.5, true)),
            ramps = listOf(RampSpec(150.0, lanes(-12.0, 0.0, 12.0)), RampSpec(595.0, lanes(-8.0, 8.0)), RampSpec(1140.0, lanes(0.0)), RampSpec(1500.0, lanes(-10.0, 10.0))),
            ridges = listOf(RidgeSpec(395.0, false, big = true)),
            pads = doubleArrayOf(100.0, 560.0, 1095.0, 1450.0)),
        // 6: three lobes, three long gorges with a tunnel between each
        CourseSpec("Gorge Run", corners = emptyList(), startAfter = 0, startOff = 0.0,
            polar = PolarShape(245.0, listOf(Harmonic(0.16, 3, 0.4), Harmonic(0.10, 2, 1.3), Harmonic(0.05, 4, 3.0))),
            polarRelief = listOf(PolarRelief(0.797, 90.0, 9.5, true), PolarRelief(2.784, 110.0, 10.0, true), PolarRelief(4.697, 110.0, 10.0, true)),
            ramps = listOf(RampSpec(362.0, lanes(-9.0, 9.0)), RampSpec(895.0, lanes(0.0)), RampSpec(1130.0, lanes(-9.0, 9.0))),
            ridges = listOf(RidgeSpec(490.0, false, big = true), RidgeSpec(1020.0, false, big = true), RidgeSpec(1440.0, false, big = true)),
            pads = doubleArrayOf(335.0, 870.0, 1105.0, 1500.0)),
        // 7: a wavy round, short steep hills for crests to fly off, jump rows between them
        CourseSpec("Wave Hopper", corners = emptyList(), startAfter = 0, startOff = 0.0,
            polar = PolarShape(250.0, listOf(Harmonic(0.12, 4, 0.9), Harmonic(0.16, 2, 2.4), Harmonic(0.05, 6, 1.0))),
            polarRelief = listOf(
                PolarRelief(0.801, 50.0, 7.0, false), PolarRelief(1.771, 55.0, 7.5, false), PolarRelief(2.831, 50.0, 7.0, false),
                PolarRelief(3.558, 60.0, 8.0, true), PolarRelief(4.430, 50.0, 7.0, false), PolarRelief(5.235, 55.0, 7.5, false)),
            ramps = listOf(
                RampSpec(150.0, lanes(-12.0, 0.0, 12.0)), RampSpec(350.0, lanes(-8.0, 8.0)), RampSpec(610.0, lanes(-12.0, 0.0, 12.0)), RampSpec(880.0, lanes(0.0)),
                RampSpec(1110.0, lanes(-8.0, 8.0)), RampSpec(1320.0, lanes(-12.0, 0.0, 12.0)), RampSpec(1505.0, lanes(-8.0, 8.0))),
            pads = doubleArrayOf(115.0, 320.0, 580.0, 850.0, 1080.0, 1290.0)),
        // 8: an egg with one long straight: two tunnels in a row on it, one more before it, hills and gorges round the rest
        CourseSpec("Tunnel Drive", corners = emptyList(), startAfter = 0, startOff = 0.0,
            polar = PolarShape(235.0, listOf(Harmonic(0.30, 2, 3.3), Harmonic(0.07, 3, 0.5), Harmonic(0.04, 5, 2.0))),
            polarRelief = listOf(PolarRelief(1.025, 55.0, 8.5, false), PolarRelief(2.282, 90.0, 9.0, true), PolarRelief(4.944, 80.0, 8.0, false), PolarRelief(5.521, 60.0, 8.0, true)),
            ramps = listOf(RampSpec(120.0, lanes(-10.0, 10.0)), RampSpec(700.0, lanes(0.0)), RampSpec(1130.0, lanes(-8.0, 8.0)), RampSpec(1395.0, lanes(0.0))),
            ridges = listOf(RidgeSpec(335.0, false, big = true), RidgeSpec(850.0, false, big = true), RidgeSpec(1010.0, false, big = true)),
            pads = doubleArrayOf(85.0, 640.0, 1100.0, 1330.0)),
    )

    val count get() = specs.size
    fun name(i: Int) = specs[i].name
    /** The course numbered [i] (any number: it wraps round). */
    fun norm(i: Int): Int = ((i % count) + count) % count

    /** The course of the next game: random, but never the one [avoid] (the one just played), so two games in a row differ. */
    fun pickNext(avoid: Int, random: kotlin.random.Random = kotlin.random.Random): Int {
        if (count <= 1) return 0
        if (avoid !in 0 until count) return random.nextInt(count)   // (none played yet: any at all)
        val k = random.nextInt(count - 1)
        return if (k >= avoid) k + 1 else k
    }

    fun build(index: Int): Course = build(specs[index.coerceIn(0, specs.size - 1)])

    private class Node(val x: Double, val z: Double, val r: Double, val corner: Int)

    fun build(spec: CourseSpec): Course {
        val n = SAMPLES
        val canyonFrame = ArrayList<DoubleArray>()   // per canyon: its middle (x, z) and direction (dx, dz)
        val px = ArrayList<Double>(); val pz = ArrayList<Double>()
        val exitAt = IntArray(spec.corners.size.coerceAtLeast(1))
        val polar = spec.polar
        if (polar != null) {
            // a curved course: the curve itself, finely, from the angle 0 (the start line)
            val m = 6400
            for (i in 0 until m) { val t = 2 * PI * i / m; val r = polar.radius(t); px += r * cos(t); pz += r * sin(t) }
        } else {
            // 1. the nodes: the corners, and after a corner whose straight holds a canyon, the points of the canyon's S
            val nodes = ArrayList<Node>()
            for ((k, cn) in spec.corners.withIndex()) {
                nodes += Node(cn.x, cn.z, cn.r, k)
                for (cy in spec.canyons) if (cy.after == k) {
                    val nx = spec.corners[(k + 1) % spec.corners.size]
                    val l = hypot(nx.x - cn.x, nx.z - cn.z); val dx = (nx.x - cn.x) / l; val dz = (nx.z - cn.z) / l
                    val cx = cn.x + dx * cy.t; val cz = cn.z + dz * cy.t
                    canyonFrame += doubleArrayOf(cx, cz, dx, dz)
                    var u = -CANYON_LEN / 2
                    while (u <= CANYON_LEN / 2 + 1e-9) {
                        val off = canyonOffset(CANYON_AMP, cy.phase, u)
                        nodes += Node(cx + dx * u + dz * off, cz + dz * u - dx * off, 0.0, -1)
                        u += CANYON_STEP
                    }
                }
            }
            // 2. the polyline: straights, and an arc of the corner's radius at every corner (tangent to both its straights)
            val m = nodes.size
            for (i in 0 until m) {
                val cn = nodes[i]; val p = nodes[(i + m - 1) % m]; val q = nodes[(i + 1) % m]
                if (cn.r <= 0.0) {
                    px += cn.x; pz += cn.z
                    if (cn.corner >= 0) exitAt[cn.corner] = px.size - 1
                    continue
                }
                val l1 = hypot(p.x - cn.x, p.z - cn.z); val v1x = (p.x - cn.x) / l1; val v1z = (p.z - cn.z) / l1
                val l2 = hypot(q.x - cn.x, q.z - cn.z); val v2x = (q.x - cn.x) / l2; val v2z = (q.z - cn.z) / l2
                val th = acos((v1x * v2x + v1z * v2z).coerceIn(-1.0, 1.0))      // the angle between the two straights, at the corner
                val tl = cn.r / tan(th / 2)                                      // how far from the corner the arc touches them
                val lim = minOf(l1 * (if (p.r > 0) 0.5 else 1.0), l2 * (if (q.r > 0) 0.5 else 1.0))
                require(tl <= lim + 1e-6) { "${spec.name}: the arc at corner $i does not fit its straights ($tl > $lim)" }
                val ax = cn.x + v1x * tl; val az = cn.z + v1z * tl
                val bx = cn.x + v2x * tl; val bz = cn.z + v2z * tl
                val bl = hypot(v1x + v2x, v1z + v2z)
                val d = cn.r / sin(th / 2)
                val ox = cn.x + (v1x + v2x) / bl * d; val oz = cn.z + (v1z + v2z) / bl * d   // the arc's middle
                val a0 = atan2(az - oz, ax - ox); val a1 = atan2(bz - oz, bx - ox)
                var da = a1 - a0
                while (da > PI) da -= 2 * PI
                while (da < -PI) da += 2 * PI
                val steps = max(2, (abs(da) * cn.r / 2.0).toInt())
                for (s in 0..steps) { val a = a0 + da * s / steps; px += ox + cn.r * cos(a); pz += oz + cn.r * sin(a) }
                if (cn.corner >= 0) exitAt[cn.corner] = px.size - 1
            }
        }
        // 3. even samples along it, from the start line
        val np = px.size
        val cum = DoubleArray(np + 1)
        for (i in 0 until np) { val j = (i + 1) % np; cum[i + 1] = cum[i] + hypot(px[j] - px[i], pz[j] - pz[i]) }
        val total = cum[np]
        val s0 = if (polar != null) 0.0 else cum[exitAt[spec.startAfter]] + spec.startOff
        val xs = DoubleArray(n); val zs = DoubleArray(n)
        for (k in 0 until n) {
            val s = (s0 + total * k / n) % total
            var lo = 0; var hi = np - 1
            while (lo < hi) { val mid = (lo + hi + 1) / 2; if (cum[mid] <= s) lo = mid else hi = mid - 1 }
            val j = (lo + 1) % np
            val segLen = cum[lo + 1] - cum[lo]
            val t = if (segLen > 1e-9) (s - cum[lo]) / segLen else 0.0
            xs[k] = px[lo] + (px[j] - px[lo]) * t; zs[k] = pz[lo] + (pz[j] - pz[lo]) * t
        }
        val dxs = DoubleArray(n); val dzs = DoubleArray(n)
        for (i in 0 until n) {
            val a = (i + n - 1) % n; val b = (i + 1) % n
            val dx = xs[b] - xs[a]; val dz = zs[b] - zs[a]; val l = hypot(dx, dz)
            dxs[i] = dx / l; dzs[i] = dz / l
        }
        val ds = total / n
        fun at(s: Double) = (((s / ds).roundToInt() % n) + n) % n
        // 4. what stands on it
        val ramps = ArrayList<Ramp>(); val ridges = ArrayList<Ridge>(); val lakes = ArrayList<Lake>(); val reliefs = ArrayList<ReliefPiece>()
        val canyons = ArrayList<Canyon>()
        val edge = DoubleArray(n) { RACE_EDGE }
        for (rs in spec.ramps) {
            val i = at(rs.s)
            for (lane in rampLanes(rs.lanes)) ramps += Ramp(xs[i] - dzs[i] * lane, zs[i] + dxs[i] * lane, dxs[i], dzs[i])
        }
        for (rg in spec.ridges) {
            val i = at(rg.s)
            if (rg.big) {
                // a roomy tunnel laid on the chord between the two ends of its reach (the curve stays within a few metres of it)
                val i0 = at(rg.s - BIG_TUNNEL_REACH); val i1 = at(rg.s + BIG_TUNNEL_REACH)
                var cx = xs[i1] - xs[i0]; var cz = zs[i1] - zs[i0]
                val cl = hypot(cx, cz); cx /= cl; cz /= cl
                ridges += Ridge((xs[i0] + xs[i1]) / 2, (zs[i0] + zs[i1]) / 2, cx, cz, rg.falls, 1, 8.0,
                    half = BIG_TUNNEL_HALF, cut = BIG_TUNNEL_CUT, wide = BIG_TUNNEL_WIDE, high = BIG_TUNNEL_HIGH,
                    way = BIG_TUNNEL_WAY, arch = BIG_TUNNEL_ARCH, lane = BIG_TUNNEL_LANE)
                narrow(edge, ds, i, BIG_TUNNEL_HALF, BIG_TUNNEL_CUT, BIG_TUNNEL_WAY - 1.2)
            } else {
                ridges += Ridge(xs[i], zs[i], dxs[i], dzs[i], rg.falls, 1, 8.0, way = LINE_TUNNEL_WAY, arch = LINE_TUNNEL_ARCH)
                narrow(edge, ds, i, RIDGE_LEN / 2, RIDGE_CUT, LINE_TUNNEL_WAY - 1.2)
            }
        }
        for (lk in spec.lakes) {
            val i = at(lk.s)
            lakes += Lake(xs[i], zs[i], lk.r, World.hillHeight(xs[i], zs[i]) - 1.2, true, dxs[i], dzs[i])
            narrow(edge, ds, i, lk.r + 6.0, 30.0, TUBE_WAY - 1.1)
        }
        for ((ci, cy) in spec.canyons.withIndex()) {
            val f = canyonFrame[ci]
            canyons += Canyon(f[0], f[1], f[2], f[3], cy.phase, cy.falls, CANYON_AMP)
            var best = 0; var bd = Double.MAX_VALUE
            for (i in 0 until n) { val d = hypot(xs[i] - f[0], zs[i] - f[1]); if (d < bd) { bd = d; best = i } }
            narrow(edge, ds, best, CANYON_LEN / 2, 25.0, CANYON_HALF - 1.2)
        }
        for (rl in spec.reliefs) {
            val i = at(rl.s)
            reliefs += ReliefPiece(xs[i], zs[i], dxs[i], dzs[i], rl.half, rl.height, rl.gorge)
        }
        require(reliefs.size <= ReliefPiece.MAX) { "${spec.name}: too many pieces of relief for the ground shader" }
        require((polar?.harm?.size ?: 0) <= PolarGround.MAX_WAVES && spec.polarRelief.size <= PolarGround.MAX_FEATURES) { "${spec.name}: too much curved relief for the ground shader" }
        return Course(spec.name, xs, zs, dxs, dzs, total, edge, spec.pads.copyOf(), ramps, ridges, canyons, lakes, reliefs, polar, spec.polarRelief)
    }

    /** The edge glow runs [way] m off the line over [half] m each side of sample [i], then opens out to RACE_EDGE over [open] m. */
    private fun narrow(edge: DoubleArray, ds: Double, i: Int, half: Double, open: Double, way: Double) {
        val n = edge.size
        val span = ((half + open) / ds).toInt() + 1
        for (k in -span..span) {
            val u = abs(k) * ds
            val w = if (u <= half) way else way + (RACE_EDGE - way) * smooth(half, half + open, u)
            val j = ((i + k) % n + n) % n
            if (w < edge[j]) edge[j] = w
        }
    }
}
