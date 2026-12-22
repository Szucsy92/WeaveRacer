/*
 * Weave Racer - gl/Palette.kt
 * The forest palette (from the web build's styles.css): every colour of the game, linear-space for lighting.
 */
package com.weaveracer.game.gl

import kotlin.math.pow

/** The forest palette from styles.css. Lighting runs in linear space, output is gamma 2.2. */
object Palette {
    // Match Three.js ColorManagement's IEC 61966-2-1 sRGB transfer curve.
    // A simple pow(2.2) approximation shifts dark forest tones noticeably.
    private fun decodeSrgb(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    fun encodeSrgb(v: Float) = if (v <= 0.0031308f) 12.92f * v else 1.055f * v.coerceAtLeast(0f).pow(1f / 2.4f) - 0.055f
    fun encodeSrgb(rgb: FloatArray) = FloatArray(3) { encodeSrgb(rgb[it].coerceIn(0f, 1f)) }

    private fun lin(hex: Int) = floatArrayOf(
        decodeSrgb(((hex shr 16) and 255) / 255f),
        decodeSrgb(((hex shr 8) and 255) / 255f),
        decodeSrgb((hex and 255) / 255f),
    )

    fun srgb(hex: Int) = floatArrayOf(((hex shr 16) and 255) / 255f, ((hex shr 8) and 255) / 255f, (hex and 255) / 255f)

    val fog = lin(0x081030); val moon = lin(0x7a92ff); val lamp = lin(0xffe6b8)
    val green = lin(0x24d975); val purple = lin(0x883cdb); val lavender = lin(0xc8b8e0); val lemon = lin(0xf6ff4f)
    val trunk = lin(0xb8a58c); val ground = lin(0x9aa896); val crown = lin(0x17251c)
    // Muted forest-floor pollen: soft moss-sage and warm seed-head cream, never neon.
    val pollen = lin(0xd3d5a0); val pollenWarm = lin(0xd9bd88); val pollenDay = lin(0xe8a21c)
    // Christmas: snow, the cold tint of the sky and fog, and the colours of the bulbs on the pines.
    val snow = lin(0xf2f7ff); val xmasFog = lin(0x2a5fc0); val xmasSky = lin(0x6aa8ff)
    val bulbs = arrayOf(lin(0xff2a3a), lin(0xffc23a), lin(0x2bff6a), lin(0x3aa0ff))
    val portal = lin(0xa58cff)
    val ember = lin(0xff2a1a); val pursuer = lin(0xff1e10); val blood = lin(0x3a0605)
    // Pure blue, green and purple (strong and easy to tell apart), lemon yellow for Boost.
    val freezer = lin(0x1650ff); val ghost = lin(0x1eea4a); val shock = lin(0xa818ff); val boost = lin(0xffe81a); val secret = lin(0x7fe8d8)
    // The inner ripples of the orbs: the thin veils that flow inside the glass (Shaders.ORB_FS; they go to white where they are dense). Every orb has its own
    // colour (above) and its own ripple colour here; the default of each is the neon lemon the ripples always had.
    val freezerVeil = lin(0xeaff61); val ghostVeil = lin(0xeaff61); val shockVeil = lin(0xeaff61); val boostVeil = lin(0xeaff61)
    // The Follow orb (the red one) has its own colour and ripples as well; its colour was the gate/black-hole ember before, now they are told apart.
    val followOrb = lin(0xff1a10); val followVeil = lin(0xeaff61)   // a strong red with the lemon ripples (and the black ink, see ORB_FS)
    /** The Follow orb's colour as set in the developer settings (0xRRGGBB, sRGB; 4.2.0): written into [followOrb] in place, read live. */
    fun setFollowOrb(hex: Int) { val c = lin(hex); followOrb[0] = c[0]; followOrb[1] = c[1]; followOrb[2] = c[2] }

    // Race (0.1.0): the course's edge lights (blue on the left, amber on the right, white-hot cores), the start line, the boost pads, and
    // the pod's two engines (their exhaust, orange while boosting) with the crackling beam between them.
    val raceLeft = lin(0x8f00ff); val raceRight = lin(0xc61bff);   // (2.7.0) electric violet, and a hotter electric purple on the other side
    /** (2.7.0) The ways that fork off the course, told apart by where they go: over (a bridge, the rock), below (the ravine) and through (a cave). */
    val forkHigh = lin(0xff3df0); val forkLow = lin(0x4f6bff); val forkCover = lin(0xe6b8ff); val ringBlue = lin(0x2f8cff); val raceCore = lin(0xfff4e0)
    val raceLine = lin(0xf2f2f2); val racePad = lin(0xeaff40)
    /** The open world (0.3.0): rock, the lakes' water, the tube's glass and rings, the waterfalls' streaks and spray, the ramps' lights. */
    val rock = lin(0x7c7a74); val water = lin(0x1c619c); val glass = lin(0xbfe8f0); val ringMetal = lin(0x30343a)
    val fall = lin(0xd9eef5); val spray = lin(0xb4cdd6); val rampLight = lin(0xffc93a)
    /** Under the water (in a tube): the fog's colour. */
    val deep = lin(0x0a4a7c)

    /** The pods' engine colours by grid slot (the player's own pod keeps raceExhaust): each rival is told apart by its glow. */
    /** The orb colours a player can pick (ui.OrbChoice), in linear light; the computer orbs and the other players use them too. */
    val orbChoices: Array<FloatArray> = Array(com.weaveracer.game.ui.OrbChoice.COUNT) { lin(com.weaveracer.game.ui.OrbChoice.RGB[it]) }
    val rivalColours = arrayOf(lin(0x8fd0ff), lin(0xff5ad7), lin(0x7dff6a), lin(0xffd23a), lin(0xb07bff), lin(0xff6a4a), lin(0x4af0ff), lin(0xffffff))
    val raceExhaust = lin(0x8fd0ff); val raceTurbo = lin(0xff7a1a); val raceBeam = lin(0x7ff6ff); val raceBody = lin(0xb8c4d6)

    // Survive: the light the pursuer throws from behind him (pursuer, the flood and the ground tint), the rim it lights on the trunks
    // (pursuerRim, sRGB-like, the shader's own mix) and the motes once it is there (pursuerMotes). They follow the orb's colour (4.2.1).
    val pursuerRim = floatArrayOf(.95f, .12f, .06f); val pursuerMotes = lin(0xff2a1a)
    /** The pursuer's light in the orb's colour [hex] (0xRRGGBB, sRGB), or its own red ones when [hex] is null (the orb at its default). */
    fun setPursuer(hex: Int?) {
        val c = lin(hex ?: 0xff1e10); for (k in 0..2) pursuer[k] = c[k]
        val m = lin(hex ?: 0xff2a1a); for (k in 0..2) pursuerMotes[k] = m[k]
        if (hex == null) { pursuerRim[0] = .95f; pursuerRim[1] = .12f; pursuerRim[2] = .06f }
        else { val r = srgb(hex); for (k in 0..2) pursuerRim[k] = r[k] * .95f }
    }
    // Relics: the six sphere colours of the fairy ring, and the three odd spores that drift in a spore spiral.
    val fairy = intArrayOf(0x1650ff, 0x1eea4a, 0xa818ff, 0xff7a3d, 0xf6ff4f, 0xff6bd6).map { lin(it) }
    val spiralTrio = intArrayOf(0xff6bd6, 0x6bffe1, 0xffd36b).map { lin(it) }
    // More saturated daytime atmosphere: emerald foliage haze and a clearer blue sky.
    val dayFog = lin(0x2f8f6e); val daySky = lin(0x3d8ce6); val dayFogLight = lin(0x58bd8c); val daySkyLight = lin(0x62b0fa); val ghostGlow = lin(0xeaf6ff)
    // Distinct, vivid key-light colours: golden sunrise, warm bright noon, orange-red sunset.
    val sunDawn = lin(0xffb43a); val sunDay = lin(0xffeeb0); val sunDusk = lin(0xff3a78)

    fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * t }

    /** The odd, saturated colours the wormhole paints its relics and spores with. */
    val odd = intArrayOf(0xff6bd6, 0x6bffe1, 0xffd36b, 0x9b8cff, 0x8dff6b, 0xff7a6b, 0x6bb8ff, 0xe2ff6b).map { lin(it) }
}

/** Cheap deterministic noise, identical to the web build's rnd(). */
fun rnd(i: Double, k: Double): Double {
    val v = kotlin.math.sin(i * 127.1 + k * 311.7) * 43758.5453
    return v - kotlin.math.floor(v)
}
