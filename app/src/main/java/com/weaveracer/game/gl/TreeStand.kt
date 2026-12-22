/*
 * Weave Racer - gl/TreeStand.kt
 * How a tree stands: its species, its girth, its turn, its lean, how deep it is seated. One place for it, because a tree is drawn in two ways, whole when it is near
 * (GameRenderer) and of a few faces when it is far (CourseRenderer), and the two have to stand in exactly the same spot in exactly the same pose: then the one can
 * dissolve into the other and nothing moves, sinks or changes its shape.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.sim.hash
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

object TreeStand {
    const val SHAPES = 4
    val GIRTH = doubleArrayOf(.8, .9, 1.15)

    private fun h(x: Double, z: Double, salt: Int) = hash(floor(x).toInt(), floor(z).toInt(), salt)
    fun species(x: Double, z: Double) = floor(h(x, z, 200) * 3).toInt().coerceIn(0, 2)
    fun shape(x: Double, z: Double) = floor(h(x, z, 300) * SHAPES).toInt().coerceIn(0, SHAPES - 1)

    /**
     * Puts the tree at (x, z) into [m]: the body's matrix at [at], the crown's at [at] + 32 (and a flat one for its contact shadow between them, at + 16).
     * The body keeps its -1.1 m anchor and is seated on the lowest ground under its roots, so no root tip hangs in the air on a slope.
     */
    fun compose(m: FloatArray, at: Int, x: Double, z: Double, scale: Double, ground: (Double, Double) -> Double) {
        val gy = ground(x, z)
        val low = minOf(ground(x + scale, z), ground(x - scale, z), ground(x, z + scale), ground(x, z - scale))
        val base = gy - 1.1 - (gy - low + .06).coerceIn(0.0, .9)
        val sp = species(x, z); val girth = GIRTH[sp] * scale
        val lean = if (sp == 2) .03 else .015; val dir = h(x, z, 201) * PI * 2
        val lx = cos(dir) * lean; val lz = sin(dir) * lean; val yaw = h(x, z, 5) * 6
        // No two trees are scaled alike: the trunk and roots are oval (random width and depth, turned by the yaw), a little taller or shorter.
        // The stem is as high as its crown needs it (so no top floats over a stem that is too short), with its root flare still at the ground.
        val high = scale * (.86 + h(x, z, 314) * .30)
        Mat.compose(m, at, x, base + 1.1 * (1 - high), z, lx, yaw, lz, Mat.XYZ, girth * (.86 + h(x, z, 310) * .30), high, girth * (.86 + h(x, z, 311) * .30))
        Mat.compose(m, at + 16, x, gy + .05, z, 0.0, 0.0, 0.0, Mat.XYZ, 3.4 * scale, 1.0, 3.4 * scale)
        val wide = scale * (.88 + h(x, z, 313) * .26)
        Mat.compose(m, at + 32, x, base, z, lx, yaw, lz, Mat.XYZ, wide, high, wide)
    }
}
