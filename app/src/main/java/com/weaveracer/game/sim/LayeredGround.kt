/*
 * Weave Racer - sim/LayeredGround.kt
 * Several walkable surfaces at one place: a hill with a cave carved in it and a real opening in the roof.
 * Course-local coordinates: s along the line (m), l across it (m), y above the plain (m). Pure Kotlin.
 * One description for physics and (later) for the mesh, so the two cannot differ.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class RoofHole(val s: Double, val l: Double, val rs: Double, val rl: Double) {
    fun contains(ps: Double, pl: Double): Boolean {
        val a = (ps - s) / rs; val b = (pl - l) / rl
        return a * a + b * b < 1.0
    }
}

class CaveHill(
    val s0: Double, val s1: Double,
    val mouth: Double = 6.0, val crest: Double = 7.0, val roof: Double = 1.2,
    val holes: List<RoofHole> = emptyList(),
    /** The length of the ramp up to the roof beside the first mouth, l 9..27 (0: none). */
    val apron: Double = 0.0,
) {
    private fun u(s: Double) = (s - s0) / (s1 - s0)
    private fun hall(s: Double): Double { val a = sin(PI * u(s).coerceIn(0.0, 1.0)); return a * a }
    fun centre(s: Double) = 2.5 * sin(2 * PI * u(s))

    /** The upper surface: a long hill, cliffs at the two mouths, soft sides. */
    fun top(s: Double, l: Double): Double {
        if (s < s0 && s > s0 - apron) return mouth * (s - s0 + apron) / apron * ReliefPiece.smooth(9.0, 13.0, l) * (1 - ReliefPiece.smooth(23.0, 27.0, l))
        if (s < s0 || s > s1) return 0.0
        return (mouth + (crest - mouth) * hall(s)) * (1 - ReliefPiece.smooth(18.0, 48.0, abs(l)))
    }
    /** Inside the cave's footprint (asymmetric, irregular walls, a wider hall in the middle). */
    fun inCave(s: Double, l: Double): Boolean {
        if (s < s0 || s > s1) return false
        val d = l - centre(s)
        val half = if (d < 0) 8.0 + 4.0 * hall(s) + sin(s * 0.17) else 7.0 + 3.0 * hall(s) + sin(s * 0.29)
        return abs(d) < half
    }
    fun ceiling(s: Double, l: Double) = min(top(s, l) - roof, mouth - roof + 2.0 * hall(s) + 0.6 * sin(s * 0.21 + l * 0.4))
    fun open(s: Double, l: Double) = holes.any { it.contains(s, l) }

    /** The surface that carries a body whose feet were at [feet]: never jumps between levels. */
    fun support(s: Double, l: Double, feet: Double): Double {
        val t = top(s, l)
        if (!inCave(s, l)) return t
        if (open(s, l)) return 0.0
        return if (feet >= t - STEP) t else 0.0
    }
    /** The highest the feet of a body [h] tall may be under the rock (infinite in the open). */
    fun headLimit(s: Double, l: Double, feet: Double, h: Double): Double =
        if (!inCave(s, l) || open(s, l) || feet >= top(s, l) - STEP) Double.POSITIVE_INFINITY else ceiling(s, l) - h
    /** Whether a body would stand in rock: a wall, a cliff, or the edge of the roof. */
    fun blocked(s: Double, l: Double, feet: Double, h: Double, r: Double = RADIUS): Boolean =
        rock(s, l, feet, h) || rock(s + r, l, feet, h) || rock(s - r, l, feet, h) || rock(s, l + r, feet, h) || rock(s, l - r, feet, h)
    private fun rock(s: Double, l: Double, feet: Double, h: Double): Boolean {
        val t = top(s, l)
        if (feet >= t - STEP) return false
        if (!inCave(s, l)) return true
        return !open(s, l) && feet + h > ceiling(s, l)
    }
    /** Whether the straight move gets through, checked every half metre so that speed cannot tunnel through rock. */
    fun passes(s: Double, l: Double, y: Double, ns: Double, nl: Double, ny: Double, h: Double): Boolean {
        val n = max(1, (max(max(abs(ns - s), abs(nl - l)), abs(ny - y)) / 0.5).toInt() + 1)
        return (1..n).none { val k = it.toDouble() / n; blocked(s + (ns - s) * k, l + (nl - l) * k, y + (ny - y) * k, h) }
    }
    companion object { const val STEP = 0.9; const val RADIUS = 0.6 }
}
