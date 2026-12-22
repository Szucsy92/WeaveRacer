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
        val r = radius(kotlin.math.atan2(b, a))
        return a * a + b * b < r * r
    }
    private fun radius(t: Double) = 1.0 + 0.12 * sin(3 * t) + 0.07 * sin(5 * t + 1.0)
    /** The point of the rock's ragged contour at angle [t], as (s, l): the mesh's rim and the physics share it. */
    fun rim(t: Double) = (s + rs * radius(t) * kotlin.math.cos(t)) to (l + rl * radius(t) * sin(t))
}

/** A side passage: a flat-floored way of half width [half] along the (s, l) points. */
class Passage(val pts: List<Pair<Double, Double>>, val half: Double) {
    private val parts = pts.zipWithNext()
    fun contains(s: Double, l: Double) = parts.any { (a, b) ->
        val ds = b.first - a.first; val dl = b.second - a.second
        val t = (((s - a.first) * ds + (l - a.second) * dl) / (ds * ds + dl * dl)).coerceIn(0.0, 1.0)
        kotlin.math.hypot(s - a.first - ds * t, l - a.second - dl * t) < half + 0.35 * sin(s * 0.7 + l * 0.5)
    }
}

class CaveHill(
    val s0: Double, val s1: Double,
    val mouth: Double = 6.0, val crest: Double = 7.0, val roof: Double = 1.2,
    val holes: List<RoofHole> = emptyList(),
    /** The length of the ramp up to the roof beside the first mouth, l 9..27 (0: none). */
    val apron: Double = 0.0,
    /** Where the lip of the jump inside the cave is, under the opening (< 0: none). */
    val kicker: Double = -1.0,
    /** Further jump lips, under the other openings. */
    val moreKickers: List<Double> = emptyList(),
    /** The share of the full width of the main way. */
    val wide: Double = 1.0,
    /** A narrow side way that leaves the main one, runs behind a rock pillar and joins it again. */
    val side: Boolean = false,
    /** Side halls off the main way (ragged ellipses), each with a low rock ledge for a floor. */
    val halls: List<RoofHole> = emptyList(),
    val passages: List<Passage> = emptyList(),
) {
    private fun u(s: Double) = (s - s0) / (s1 - s0)
    private fun hall(s: Double): Double { val a = sin(PI * u(s).coerceIn(0.0, 1.0)); return a * a }
    fun centre(s: Double) = 2.5 * sin(2 * PI * u(s))

    /** The upper surface: a long hill, cliffs at the two mouths, soft sides. */
    fun top(s: Double, l: Double): Double {
        if (s < s0 && s > s0 - apron) return mouth * (s - s0 + apron) / apron * ReliefPiece.smooth(9.0, 13.0, l) * (1 - ReliefPiece.smooth(23.0, 27.0, l))
        if (s < s0 || s > s1) return 0.0
        val body = (mouth + (crest - mouth) * hall(s)) * (1 - ReliefPiece.smooth(18.0, 48.0, abs(l)))
        // Both ends run out into the ground over 24 m, so the hill is no slab with cut-off sides: only the corridor itself keeps its
        // face (the portal, where the cave opens); beside it the rock slopes down to the ground it grows from.
        val ends = ReliefPiece.smooth(0.0, 24.0, s - s0) * ReliefPiece.smooth(0.0, 24.0, s1 - s)
        return body * (1 + (ends - 1) * ReliefPiece.smooth(9.0, 20.0, abs(l - centre(s))))
    }
    /** Inside the cave's footprint (asymmetric, irregular walls, a wider hall in the middle). */
    fun inCave(s: Double, l: Double): Boolean {
        if (s < s0 || s > s1) return false
        val d = l - centre(s)
        val half = if (d < 0) 8.0 + 4.0 * hall(s) + sin(s * 0.17) else 7.0 + 3.0 * hall(s) + sin(s * 0.29)
        return abs(d) < half * wide + 0.5 * sin(s * 0.83) * sin(s * 0.47) || inSide(s, l) || halls.any { it.contains(s, l) } || passages.any { it.contains(s, l) }
    }
    fun sideCentre(s: Double): Double { val a = sin(PI * ((u(s) - 0.15) / 0.7)); return centre(s) - 22.0 * a * a }
    private fun inSide(s: Double, l: Double) = side && u(s) > 0.15 && u(s) < 0.85 && abs(l - sideCentre(s)) < 3.5 + 0.5 * sin(s * 0.37)
    fun ceiling(s: Double, l: Double) = max(3.2, min(top(s, l) - roof, mouth - roof + 2.0 * hall(s) + 0.6 * sin(s * 0.21 + l * 0.4) + 0.3 * sin(s * 0.9 + l * 0.7) * sin(s * 0.5 - l * 1.1)) - hanging(s, l))
    private fun hanging(s: Double, l: Double): Double {
        val a = max(0.0, sin(s * 0.55) * sin(l * 0.7 + s * 0.13))
        val slab = max(0.0, sin(s * 1.3 - l * 0.4) * sin(l * 1.6 + s * 0.6))   // small broken blocks
        return (1.2 * a * a * a + 0.35 * slab) * ReliefPiece.smooth(5.0, 8.0, abs(l - centre(s)))
    }
    fun open(s: Double, l: Double) = holes.any { it.contains(s, l) }

    /** The cave's floor: flat, but for the curved jump whose lip (3 m) sends a pod of about 25 m/s or more out through the opening. */
    fun floor(s: Double, l: Double) = max(jump(s, l), ledge(s, l))
    /** A hall's ledge: 0.8 m high, with a slope all round that a pod rides up. */
    fun ledge(s: Double, l: Double) = halls.maxOfOrNull { 0.8 * (1 - ReliefPiece.smooth(0.3, 0.8, kotlin.math.hypot((s - it.s) / it.rs, (l - it.l) / it.rl))) } ?: 0.0
    val lips = (listOf(kicker) + moreKickers).filter { it >= 0 }
    private fun jump(s: Double, l: Double): Double { var j = 0.0; for (i in lips.indices) j = max(j, ramp(lips[i], s, l)); return j }
    private fun ramp(kicker: Double, s: Double, l: Double): Double {
        if (kicker < 0 || s < kicker - 13.0 || s > kicker) return 0.0
        val k = (s - kicker + 13.0) / 13.0
        return 3.4 * k * k * ReliefPiece.smooth(-11.0, -8.0, l) * (1 - ReliefPiece.smooth(5.0, 8.0, l))
    }
    /** The surface that carries a body whose feet were at [feet]: never jumps between levels. */
    fun support(s: Double, l: Double, feet: Double): Double {
        val t = top(s, l)
        if (!inCave(s, l)) return t
        if (open(s, l)) return floor(s, l)
        return if (feet >= t - STEP) t else floor(s, l)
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
    companion object { const val STEP = 0.9; const val RADIUS = 0.9 }
}
