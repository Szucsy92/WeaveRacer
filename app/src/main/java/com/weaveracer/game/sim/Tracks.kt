/*
 * Weave Racer - sim/Tracks.kt
 * The four courses of the course race (1.8.0). Each is a closed curve in polar form, r(t) = r0 (1 + sum amp sin(k t + phase)) (up to four
 * waves, RaceTrack samples it), with its own character:
 *
 *   0  Forest Loop   the classic round: hills and gorges alternating, a tunnel on its one long straight, jump rows between them
 *   1  Gorge Run     three long gorges (banks on both sides), a tunnel between each, kickers at the gorges' exits
 *   2  Jump Park     a wavy round of short steep hills and jump rows (one, two or three ramps wide), pads feeding the jumps, one gorge
 *   3  Tunnel Drive  three tunnels (two in a row on the long straight), hills and gorges between them, jumps at the exits
 *
 * What a course holds (all of it is laid out along the course; the start stretch, from 130 m before the line to 90 m after it, stays flat and open):
 *  - [ReliefSpec]: a hill or a gorge made of the ground itself (see CourseRelief: the height field rises, a pod rides all of it);
 *  - [RampRow]: jump ramps across the course (World: the ramps' own formula, the same ground function on the GPU);
 *  - tunnels: a hill with a way through it (a [Ridge] of the open world, wider than the world's own) on a straight stretch, the course runs through it;
 *  - boost pads, as metres from the line.
 * The courses are picked at random for each race ([Tracks.random]); in a race with friends the host picks and the number goes out with the
 * invitation (net/Protocol.kt, RaceRules.track).
 * Pure Kotlin: TracksTest.
 */
package com.weaveracer.game.sim

import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** One wave of a course's radius: amp * sin(k t + phase) (as a share of r0). */
class Harmonic(val amp: Double, val k: Int, val phase: Double)

/** A hill or a gorge of the course's ground: the angle of its middle round the origin (rad), half its length along the course (m), its height (m), and which. */
class ReliefSpec(val center: Double, val halfLen: Double, val height: Double, val gorge: Boolean)

/** A row of jump ramps across the course: [at] m from the start line along the course (where the feet are), one ramp for each of [lats] (m right of the middle line). */
class RampRow(val at: Double, val lats: DoubleArray)

class TrackDef(
    val name: String,
    val r0: Double,
    val harm: List<Harmonic>,
    val relief: List<ReliefSpec>,
    val ramps: List<RampRow>,
    /** The middles of the tunnels, as metres from the start line along the course. */
    val tunnels: DoubleArray,
    /** The boost pads' middles, as metres from the start line along the course. */
    val pads: DoubleArray,
) {
    /** The course's radius at the angle [t] (m). */
    fun radius(t: Double): Double { var s = 1.0; for (h in harm) s += h.amp * sin(h.k * t + h.phase); return r0 * s }
    /** dr/dt. */
    fun radiusSlope(t: Double): Double { var s = 0.0; for (h in harm) s += h.amp * h.k * cos(h.k * t + h.phase); return r0 * s }
}

/** The tunnels of the courses: the roofed part's half length, the cutting beyond it, the half width of the foot, the height, the way's half width and its arch (m). */
const val COURSE_TUNNEL_HALF = 24.0
const val COURSE_TUNNEL_CUT = 22.0
const val COURSE_TUNNEL_WIDE = 36.0
const val COURSE_TUNNEL_HIGH = 15.0
const val COURSE_TUNNEL_WAY = 13.0
const val COURSE_TUNNEL_ARCH = 9.5
const val COURSE_TUNNEL_LANE = 24.0
/** How far (m) from a tunnel's middle the straight line it is laid on is taken from the course. */
const val COURSE_TUNNEL_REACH = COURSE_TUNNEL_HALF + COURSE_TUNNEL_CUT

object Tracks {
    val all: List<TrackDef> = listOf(
        // 0: the classic course (the first one), tuned: shorter hills and gorges so that there is room for a tunnel and jump rows between them
        TrackDef(
            "Forest Loop", 255.0,
            listOf(Harmonic(0.20, 2, 0.6), Harmonic(0.09, 3, 2.1), Harmonic(0.05, 5, 4.0)),
            listOf(
                ReliefSpec(0.856, 70.0, 9.0, false), ReliefSpec(2.030, 95.0, 8.5, true), ReliefSpec(2.855, 80.0, 10.0, false),
                ReliefSpec(3.695, 110.0, 9.0, true), ReliefSpec(4.516, 75.0, 8.0, false), ReliefSpec(5.313, 100.0, 9.5, true),
            ),
            listOf(
                RampRow(150.0, doubleArrayOf(-12.0, 0.0, 12.0)), RampRow(595.0, doubleArrayOf(-8.0, 8.0)),
                RampRow(1140.0, doubleArrayOf(0.0)), RampRow(1500.0, doubleArrayOf(-10.0, 10.0)),
            ),
            doubleArrayOf(395.0),
            doubleArrayOf(100.0, 560.0, 1095.0, 1450.0),
        ),
        // 1: three lobes, three long gorges with a tunnel between each
        TrackDef(
            "Gorge Run", 245.0,
            listOf(Harmonic(0.16, 3, 0.4), Harmonic(0.10, 2, 1.3), Harmonic(0.05, 4, 3.0)),
            listOf(ReliefSpec(0.797, 90.0, 9.5, true), ReliefSpec(2.784, 110.0, 10.0, true), ReliefSpec(4.697, 110.0, 10.0, true)),
            listOf(RampRow(362.0, doubleArrayOf(-9.0, 9.0)), RampRow(895.0, doubleArrayOf(0.0)), RampRow(1130.0, doubleArrayOf(-9.0, 9.0))),
            doubleArrayOf(490.0, 1020.0, 1440.0),
            doubleArrayOf(335.0, 870.0, 1105.0, 1500.0),
        ),
        // 2: a wavy round, short steep hills for crests to fly off, jump rows between them
        TrackDef(
            "Jump Park", 250.0,
            listOf(Harmonic(0.12, 4, 0.9), Harmonic(0.16, 2, 2.4), Harmonic(0.05, 6, 1.0)),
            listOf(
                ReliefSpec(0.801, 50.0, 7.0, false), ReliefSpec(1.771, 55.0, 7.5, false), ReliefSpec(2.831, 50.0, 7.0, false),
                ReliefSpec(3.558, 60.0, 8.0, true), ReliefSpec(4.430, 50.0, 7.0, false), ReliefSpec(5.235, 55.0, 7.5, false),
            ),
            listOf(
                RampRow(150.0, doubleArrayOf(-12.0, 0.0, 12.0)), RampRow(350.0, doubleArrayOf(-8.0, 8.0)), RampRow(610.0, doubleArrayOf(-12.0, 0.0, 12.0)),
                RampRow(880.0, doubleArrayOf(0.0)), RampRow(1110.0, doubleArrayOf(-8.0, 8.0)), RampRow(1320.0, doubleArrayOf(-12.0, 0.0, 12.0)),
                RampRow(1505.0, doubleArrayOf(-8.0, 8.0)),
            ),
            doubleArrayOf(),
            doubleArrayOf(115.0, 320.0, 580.0, 850.0, 1080.0, 1290.0),
        ),
        // 3: an egg with one long straight: two tunnels in a row on it, one more before it, hills and gorges round the rest
        TrackDef(
            "Tunnel Drive", 235.0,
            listOf(Harmonic(0.30, 2, 3.3), Harmonic(0.07, 3, 0.5), Harmonic(0.04, 5, 2.0)),
            listOf(ReliefSpec(1.025, 55.0, 8.5, false), ReliefSpec(2.282, 90.0, 9.0, true), ReliefSpec(4.944, 80.0, 8.0, false), ReliefSpec(5.521, 60.0, 8.0, true)),
            listOf(RampRow(120.0, doubleArrayOf(-10.0, 10.0)), RampRow(700.0, doubleArrayOf(0.0)), RampRow(1130.0, doubleArrayOf(-8.0, 8.0)), RampRow(1395.0, doubleArrayOf(0.0))),
            doubleArrayOf(335.0, 850.0, 1010.0),
            doubleArrayOf(85.0, 640.0, 1100.0, 1330.0),
        ),
    )

    val count get() = all.size

    /** The course numbered [i] (any number: it wraps round). */
    fun of(i: Int): TrackDef = all[norm(i)]
    fun norm(i: Int): Int = ((i % all.size) + all.size) % all.size

    /** A course for the next race: any but [previous] (a negative [previous]: any at all). */
    fun random(previous: Int, rnd: Random = Random.Default): Int {
        if (previous < 0 || previous >= all.size) return rnd.nextInt(all.size)
        return (previous + 1 + rnd.nextInt(all.size - 1)) % all.size
    }
}
