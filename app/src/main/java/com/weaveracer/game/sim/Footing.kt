/*
 * Weave Racer - sim/Footing.kt
 * Which ground the game stands on. In a race and in the free ride it is the course's own baked terrain; the element viewer (the runner's forest) gets a small one
 * baked from the runner's formula round what it shows. Either way there is one grid, drawn and stood on alike ([groundHeight]).
 */
package com.weaveracer.game.sim

import com.weaveracer.game.world.Terrain
import com.weaveracer.game.world.TerrainPatch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object Footing {
    /** The ground of the moment; null: the runner's formula alone (nothing is drawn yet, or a test). */
    @Volatile var terrain: Terrain? = null
        private set
    private var px = 1e9; private var pz = 1e9

    /** On the course in play. */
    fun course() { terrain = RaceTrack.world.terrain; px = 1e9 }
    /** On the runner's forest floor round (x, z): baked again only when that has moved far. */
    fun forest(x: Double, z: Double) {
        if (abs(x - px) < 60 && abs(z - pz) < 60 && terrain != null) return
        px = x; pz = z
        terrain = TerrainPatch.bake(x, z, 4) { a, b -> forestFloor(a, b) }
    }
    fun none() { terrain = null; px = 1e9 }

    /** The runner's forest floor: small bumps over rolling hills. */
    fun forestFloor(x: Double, z: Double): Double {
        val w1 = sin(x * 0.11 + sin(z * 0.07) * 2.4) * cos(z * 0.09 + sin(x * 0.05) * 2.1)
        val w2 = sin(z * 0.23 - sin(x * 0.16) * 1.8) * cos(x * 0.19 + sin(z * 0.12) * 1.4)
        val w3 = sin((x + z) * 0.47 + sin(x * 0.3) * 1.2)
        val hills = 6.5 * sin(x * 0.0105 + 1.3 * sin(z * 0.0071)) * cos(z * 0.0093 + 1.1 * sin(x * 0.0063)) + 2.6 * sin((x - z) * 0.0187 + 0.7)
        return (w1 * 1.15 + w2 * 0.55 + w3 * 0.35) * 0.3 + hills
    }
}

/** The ground's height at (x, z): on the very triangles that are drawn. */
fun groundHeight(x: Double, z: Double): Double { val t = Footing.terrain; return if (t != null) t.height(x, z) else Footing.forestFloor(x, z) }
