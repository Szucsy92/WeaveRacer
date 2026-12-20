/*
 * Weave Racer - sim/CourseRelief.kt
 * The course race's own ground (1.7.4): hills the course climbs over and gorges it runs through, made of the GROUND ITSELF (the height
 * field rises), laid out along the course. Not meshes standing on the ground: a pod rides every part of it, nothing is rock, and the
 * camera, the trees, the edge glow and the shadows all read the same height.
 *
 * The course is a closed curve in polar form, r(t) with t the angle round the origin (RaceTrack), so how far a point is across the course
 * and how far along it is have a closed form (no search): across l = (rho - r(t)) * r / sqrt(r^2 + r'(t)^2), the metres per radian along
 * q = sqrt(r^2 + r'(t)^2). (The error against the true distance is a few metres at most, and it does not matter: the ground is whatever
 * this function says, the same on the CPU here and on the GPU in Shaders.GROUND_FN. Keep the two the same.)
 *
 * Six features round the loop, alternating: a HILL (the ground rises over the course, a crest the pod rides over) and a GORGE (the floor is
 * the course's own ground, banks rise on both sides of it). The start stretch stays flat. Pure Kotlin: CourseReliefTest.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

object CourseRelief {
    /** The course's radius function (the same as RaceTrack's own): r(t) = R0 (1 + .20 sin(2t + .6) + .09 sin(3t + 2.1) + .05 sin(5t + 4)). */
    const val R0 = 255.0
    fun radius(t: Double) = R0 * (1 + 0.20 * sin(2 * t + 0.6) + 0.09 * sin(3 * t + 2.1) + 0.05 * sin(5 * t + 4.0))
    /** dr/dt. */
    fun radiusSlope(t: Double) = R0 * (0.40 * cos(2 * t + 0.6) + 0.27 * cos(3 * t + 2.1) + 0.25 * cos(5 * t + 4.0))

    /** The features: the angle of each one's middle (rad), its half length along the course (m) and its height (m); even = hill, odd = gorge. */
    val CENTER = doubleArrayOf(1.00, 1.90, 2.80, 3.70, 4.60, 5.45)
    val HALF_LEN = doubleArrayOf(80.0, 120.0, 90.0, 120.0, 80.0, 110.0)
    val HEIGHT = doubleArrayOf(9.0, 8.5, 10.0, 9.0, 8.0, 9.5)
    val COUNT get() = CENTER.size

    /** Hill: flat crest this share of the half length, flanks run down to nothing at the half length; across: full to [HILL_FLAT] m, nothing at [HILL_WIDE]. */
    const val HILL_CREST = 0.30
    const val HILL_FLAT = 14.0
    const val HILL_WIDE = 52.0
    /** Gorge: flat crest this share; the banks start [BANK_FROM] m off the course's line (its floor is plain ground), top out at [BANK_TO], run on to [BANK_DOWN] and fall to nothing at [BANK_END]. */
    const val GORGE_CREST = 0.35
    const val BANK_FROM = 24.0
    const val BANK_TO = 48.0
    const val BANK_DOWN = 56.0
    const val BANK_END = 84.0
    /** Nothing of the relief lies farther than this from the course's line (m). */
    const val REACH = 90.0

    private fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

    /** How far (x, z) is across the course from its middle line (m, + outwards), approximately. */
    fun across(x: Double, z: Double): Double {
        val t = atan2(z, x); val r = radius(t); val rp = radiusSlope(t)
        return (hypot(x, z) - r) * r / sqrt(r * r + rp * rp)
    }

    /** The ground's rise over the plain at (x, z) (m, never negative). */
    fun rise(x: Double, z: Double): Double {
        val t = atan2(z, x); val r = radius(t); val rp = radiusSlope(t)
        val q = sqrt(r * r + rp * rp)
        val al = abs((hypot(x, z) - r) * r / q)
        if (al > REACH) return 0.0
        var g = 0.0
        for (k in CENTER.indices) {
            var dt = t - CENTER[k]
            dt -= 2 * PI * floor((dt + PI) / (2 * PI))
            val a = abs(dt) * q
            val len = HALF_LEN[k]
            if (a >= len) continue
            g += if (k % 2 == 0)
                HEIGHT[k] * (1 - smooth(HILL_CREST * len, len, a)) * (1 - smooth(HILL_FLAT, HILL_WIDE, al))
            else
                HEIGHT[k] * (1 - smooth(GORGE_CREST * len, len, a)) * smooth(BANK_FROM, BANK_TO, al) * (1 - smooth(BANK_DOWN, BANK_END, al))
        }
        return g
    }
}
