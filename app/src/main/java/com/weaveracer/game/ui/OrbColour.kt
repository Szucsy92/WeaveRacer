/*
 * Weave Racer - ui/OrbColour.kt
 * The Follow orb's colour scale of the developer settings (4.2.0): one slider, from the orb's own red round the whole colour wheel
 * back to red, then on to white. Pure Kotlin (no Android), so it is tested on the JVM.
 */
package com.weaveracer.game.ui

import kotlin.math.abs
import kotlin.math.roundToInt

object OrbColour {
    /** Where the colour wheel ends and the run to white starts on the scale (0..1). */
    const val WHEEL = 0.9f
    /** The default: the orb's own red, 0xff1a10 (hue 2.5 degrees, saturation 0.937, full brightness). */
    const val DEFAULT = 0f
    private const val HUE0 = 2.5103f            // (26 - 16) / (255 - 16) * 60
    private const val SAT = 1f - 16f / 255f

    /**
     * The colour (0xRRGGBB, sRGB) at [pos] on the scale, 0..1: 0 is the orb's own red, the wheel goes on through orange, yellow, green,
     * cyan, blue, purple and pink and comes round to red at [WHEEL], and the last stretch whitens it to pure white at 1.
     */
    fun rgb(pos: Float): Int {
        val p = pos.coerceIn(0f, 1f)
        val hue = (HUE0 + (if (p < WHEEL) p / WHEEL else 1f) * 360f) % 360f
        val sat = if (p < WHEEL) SAT else SAT * (1f - (p - WHEEL) / (1f - WHEEL))
        return hsv(hue, sat, 1f)
    }

    /** HSV (hue in degrees, saturation and value 0..1) to 0xRRGGBB. */
    fun hsv(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = v - c
        val (r, g, b) = when ((h / 60f).toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255)
        return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** [n] colours along the scale, for drawing it as the slider's track. */
    fun stops(n: Int): IntArray = IntArray(n) { rgb(it / (n - 1f)) }
}

/**
 * The five colours a player's orb can have (Weave Racer 1.2.0). The choice is kept in the settings (an index), sent to the other players
 * in a race with friends, and used for the computer orbs too (they take the ones left). Pure Kotlin, tested on the JVM.
 */
object OrbChoice {
    /** 0xRRGGBB, sRGB: red (the Follow orb's own), blue, green, gold, violet. */
    val RGB = intArrayOf(0xff1a10, 0x2ea8ff, 0x3dff6a, 0xffc21a, 0xb04bff)
    val NAMES = listOf("Red", "Blue", "Green", "Gold", "Violet")
    const val COUNT = 5
    /** The launcher icon of each colour: the activity-alias names in the manifest (one is enabled at a time; MainActivity.syncLauncherIcon). */
    val ALIASES = listOf("IconRed", "IconBlue", "IconGreen", "IconGold", "IconViolet")
    fun clamp(i: Int) = i.coerceIn(0, COUNT - 1)
    fun rgb(i: Int) = RGB[clamp(i)]
}
