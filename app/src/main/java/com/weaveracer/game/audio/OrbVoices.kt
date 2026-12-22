/*
 * Weave Racer - audio/OrbVoices.kt
 * The Audio System of the race: every orb hums. The hum is the Follow orb's of Woodland Weave Run (OrbDrone: a low, slowly pulsing sum of a few sines through a soft
 * clip), and each orb has its own make of it: other partials, another beat, another pitch. The pitch climbs with the speed and sinks with it. The
 * player's own hum steps back as it speeds up (the rush is in the picture, the ear is free for the others); the others are heard where they are: from their side,
 * louder as they come near, duller behind, higher closing in and lower going away. Pure Kotlin, tested on the JVM (OrbVoicesTest).
 */
package com.weaveracer.game.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** What one orb should sound like now: whose make ([kind]), its pitch (1 = at rest), how loud on each side, and how dull (the low-pass, Hz). */
class VoiceCue(val kind: Int, val pitch: Double, val left: Double, val right: Double, val cut: Double)

/** How the ear hears an orb: pure arithmetic from where it is and how it moves. */
object OrbEar {
    /** The farthest an orb is heard (m). */
    const val REACH = 95.0
    private const val SOUND = 343.0
    /** The pitch at a share of the top speed (0 standing .. 1 .. a boost): nearly an octave and a half up. */
    fun pitch(k: Double) = 0.92 + 1.18 * k.coerceIn(0.0, 1.5).pow(0.85)
    /** The own hum: full at rest and in the first pull away, down to a third at speed; a boost lets it through for a moment. */
    fun ownLevel(k: Double, boost: Boolean): Double { val c = k.coerceIn(0.0, 1.0); val s = c * c * (3 - 2 * c); return (0.62 - 0.40 * s) * (if (boost) 1.35 else 1.0) }
    fun own(kind: Int, k: Double, boost: Boolean): VoiceCue { val l = ownLevel(k, boost); return VoiceCue(kind, pitch(k), l, l, 2600.0) }

    /**
     * Another orb: [right], [ahead], [up] where it is from the listener's nose (m), [closing] how fast the two draw together (m/s), [k] its share of the top speed.
     */
    fun other(kind: Int, right: Double, ahead: Double, up: Double, closing: Double, k: Double, boost: Boolean): VoiceCue? {
        val d = sqrt(right * right + ahead * ahead + up * up)
        if (d >= REACH) return null
        val far = (1 - d / REACH).let { it * it }
        val near = 1 / (1 + (d / 9.0) * (d / 9.0))
        val level = (0.16 * far + 0.95 * near) * (0.75 + 0.25 * min(k, 1.0)) * (if (boost) 1.25 else 1.0)
        // the side it is on; beside the ear it is all on that side, right on top of the listener in the middle
        val pan = (right / max(d, 0.5)).coerceIn(-1.0, 1.0) * min(1.0, d / 2.5)
        val a = (pan * 0.92 + 1) * PI / 4
        val behind = max(0.0, -ahead / max(d, 0.5))
        val shift = (SOUND / (SOUND - closing.coerceIn(-90.0, 90.0) * 1.6)).coerceIn(0.70, 1.55)
        val cut = (3400.0 * (1 - 0.55 * behind) / (1 + d / 60.0)).coerceIn(300.0, 3400.0)
        return VoiceCue(kind, pitch(k) * shift, level * sqrt(2.0) * cos(a), level * sqrt(2.0) * sin(a), cut)
    }
}

class OrbVoices(private val rate: Int) {
    companion object {
        /** How many makes there are: one for each orb colour (ui.OrbChoice). */
        const val KINDS = 5
        const val VOICES = 8
        private const val SECONDS = 2
        private const val GAIN = 5200.0
        /** The makes, all grown from the Follow orb's partials (Hz to amplitude; whole numbers of half hertz, so the loops close). */
        private val MAKES = arrayOf(
            // the Follow orb's own
            arrayOf(34.0 to .55, 36.0 to .52, 52.0 to .45, 70.0 to .75, 104.0 to .70, 140.0 to .36, 208.0 to .18, 280.0 to .07),
            // deep and slow
            arrayOf(29.0 to .60, 30.0 to .55, 44.0 to .50, 60.0 to .85, 90.0 to .62, 120.0 to .40, 180.0 to .12),
            // bright, a fifth on top
            arrayOf(38.0 to .45, 41.0 to .42, 78.0 to .70, 117.0 to .62, 156.0 to .42, 234.0 to .26, 312.0 to .12),
            // hollow: only the odd ones
            arrayOf(32.0 to .50, 34.5 to .46, 66.0 to .85, 198.0 to .40, 330.0 to .16, 462.0 to .06),
            // a purr: three close together
            arrayOf(35.0 to .45, 38.0 to .45, 72.0 to .60, 76.0 to .55, 80.0 to .50, 148.0 to .34, 222.0 to .16))
        private val tables = arrayOfNulls<FloatArray>(KINDS)
        private var tablesRate = 0
        /** One make's loop, [SECONDS] long, -1..1, with no seam. */
        @Synchronized fun table(kind: Int, rate: Int): FloatArray {
            if (tablesRate != rate) { tables.fill(null); tablesRate = rate }
            return tables[kind] ?: make(kind, rate).also { tables[kind] = it }
        }
        private fun make(kind: Int, rate: Int): FloatArray {
            val ps = MAKES[kind]; val n = rate * SECONDS; val sum = ps.sumOf { it.second }; val out = FloatArray(n + 1); val m = ps.size
            val c = DoubleArray(m) { 1.0 }; val s = DoubleArray(m); val dc = DoubleArray(m) { cos(2 * PI * ps[it].first / rate) }; val ds = DoubleArray(m) { sin(2 * PI * ps[it].first / rate) }
            for (i in 0 until n) {
                var v = 0.0
                for (j in 0 until m) { v += ps[j].second * s[j]; val q = c[j] * dc[j] - s[j] * ds[j]; s[j] = s[j] * dc[j] + c[j] * ds[j]; c[j] = q }
                out[i] = (tanh(2.2 * v / sum) / tanh(2.2)).toFloat()
            }
            out[n] = out[0]
            return out
        }
    }
    private class Voice { var kind = 0; var at = 0.0; var pitch = 1.0; var l = 0.0; var r = 0.0; var cut = 2000.0; var lp = 0f; var cue: VoiceCue? = null }
    private val voices = Array(VOICES) { Voice() }
    private val glide = 1 - exp(-1.0 / (0.07 * rate)); private val fade = 1 - exp(-1.0 / (0.12 * rate))

    /** The orbs heard now, each always in its own slot (null: not heard). The voices glide there. */
    fun set(cues: Array<VoiceCue?>) { for (i in voices.indices) voices[i].cue = cues.getOrNull(i) }
    val silent get() = voices.all { it.cue == null && it.l < 1e-4 && it.r < 1e-4 }

    /** Adds [n] stereo samples to [l] / [r] (16-bit scale). */
    fun render(n: Int, l: FloatArray, r: FloatArray) {
        for (v in voices) {
            val c = v.cue
            if (c == null && v.l < 1e-4 && v.r < 1e-4) { v.l = 0.0; v.r = 0.0; continue }
            if (c != null && c.kind != v.kind && v.l + v.r < 1e-3) v.kind = c.kind.mod(KINDS)   // (a new make only while it is silent)
            if (c != null && v.l + v.r < 1e-4) { v.pitch = c.pitch; v.cut = c.cut }
            val t = table(v.kind, rate); val size = t.size - 1
            val toL = if (c == null || c.kind.mod(KINDS) != v.kind) 0.0 else c.left; val toR = if (c == null || c.kind.mod(KINDS) != v.kind) 0.0 else c.right
            val toP = c?.pitch ?: v.pitch; val toC = c?.cut ?: v.cut
            v.cut += (toC - v.cut) * min(1.0, n * 6.0 / rate); val a = (1 - exp(-2 * PI * v.cut / rate)).toFloat()
            for (i in 0 until n) {
                v.pitch += (toP - v.pitch) * glide; v.l += (toL - v.l) * fade; v.r += (toR - v.r) * fade
                v.at += v.pitch; if (v.at >= size) v.at -= size
                val k = v.at.toInt(); val f = (v.at - k).toFloat(); val x = t[k] + (t[k + 1] - t[k]) * f
                v.lp += a * (x - v.lp)
                l[i] += (v.lp * v.l * GAIN).toFloat(); r[i] += (v.lp * v.r * GAIN).toFloat()
            }
        }
    }
    /** How loud a voice is now (for the tests). */
    fun level(i: Int) = abs(voices[i].l) + abs(voices[i].r)
}
