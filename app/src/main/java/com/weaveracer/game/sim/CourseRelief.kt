/*
 * Weave Racer - sim/CourseRelief.kt
 * The course race's own ground (1.7.4): hills the course climbs over and gorges it runs through, made of the GROUND ITSELF (the height
 * field rises), laid out along the course. Not meshes standing on the ground: a pod rides every part of it, nothing is rock, and the
 * camera, the trees, the edge glow and the shadows all read the same height. (1.8.0: each of the four courses, see Tracks.kt, has its own set
 * of them; this reads the course in use, [RaceTrack.def].)
 *
 * The course is a closed curve in polar form, r(t) with t the angle round the origin (RaceTrack), so how far a point is across the course
 * and how far along it is have a closed form (no search): across l = (rho - r(t)) * r / sqrt(r^2 + r'(t)^2), the metres per radian along
 * q = sqrt(r^2 + r'(t)^2). (The error against the true distance is a few metres at most, and it does not matter: the ground is whatever
 * this function says, the same on the CPU here and on the GPU in Shaders.GROUND_FN. Keep the two the same.)
 *
 * Two kinds of feature along a course: a HILL (the ground rises over the course, a crest the pod rides over) and a GORGE (the floor is
 * the course's own ground, banks rise on both sides of it). The start stretch stays flat. Pure Kotlin: CourseReliefTest.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

object CourseRelief {
    /** At most this many hills and gorges on a course (the ground shader's arrays), and waves in its radius. */
    const val MAX_FEATURES = 8
    const val MAX_WAVES = 4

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

    /** The course in use: its radius function r(t) = r0 (1 + sum of its waves) and dr/dt. */
    fun radius(t: Double) = RaceTrack.def.radius(t)
    fun radiusSlope(t: Double) = RaceTrack.def.radiusSlope(t)

    /** The number of hills and gorges of the course in use. */
    val COUNT get() = RaceTrack.def.relief.size

    private fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

    /** How far (x, z) is across the course from its middle line (m, + outwards), approximately. */
    fun across(x: Double, z: Double): Double {
        val d = RaceTrack.def
        val t = atan2(z, x); val r = d.radius(t); val rp = d.radiusSlope(t)
        return (hypot(x, z) - r) * r / sqrt(r * r + rp * rp)
    }

    /** The ground's rise over the plain at (x, z) (m, never negative). */
    fun rise(x: Double, z: Double): Double {
        val d = RaceTrack.def
        val t = atan2(z, x); val r = d.radius(t); val rp = d.radiusSlope(t)
        val q = sqrt(r * r + rp * rp)
        val al = abs((hypot(x, z) - r) * r / q)
        if (al > REACH) return 0.0
        var g = 0.0
        val fs = d.relief
        for (k in fs.indices) {
            val f = fs[k]
            var dt = t - f.center
            dt -= 2 * PI * floor((dt + PI) / (2 * PI))
            val a = abs(dt) * q
            val len = f.halfLen
            if (a >= len) continue
            g += if (!f.gorge)
                f.height * (1 - smooth(HILL_CREST * len, len, a)) * (1 - smooth(HILL_FLAT, HILL_WIDE, al))
            else
                f.height * (1 - smooth(GORGE_CREST * len, len, a)) * smooth(BANK_FROM, BANK_TO, al) * (1 - smooth(BANK_DOWN, BANK_END, al))
        }
        return g
    }
}
