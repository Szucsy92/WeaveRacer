/*
 * Weave Racer - audio/OrbDrone.kt
 * The Follow orb's voice: a sub-bass drone synthesized into a seamless loop table, its loudness and pan following the
 * orb's distance and bearing (pure logic tested by OrbDroneTest).
 */
package com.weaveracer.game.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The Follow orb's voice: a low sub-bass drone, heard louder when the orb is near and quieter as it draws away.
 *
 * It is not a sample: it is built once from a few sines (the excerpt it imitates has its energy at ~34, 36 and 52 Hz, with weaker partials at 70-104 Hz that a phone
 * speaker can actually play; 34 and 36 Hz beat against each other twice a second, which is the slow pulse). Every frequency is a whole number of cycles in the
 * [SECONDS]-long table, so the table loops with no seam and no click, and the game just reads it round and round (see ForestAudio's loop thread).
 * The cost: one table of ~176 KB, built once (a few ms, by rotating phasors, not by calling sin per sample), and one add, multiply and a table-lookup limiter per sample while the orb is on screen. No extra thread, no extra AudioTrack.
 */
object OrbDrone {
    const val SECONDS = 2
    private const val DRIVE = 2.0   // how hard the soft clip is driven (1.7.2: was 3.0; less buzz from the clipping)
    /** Highest level the drone reaches relative to the table's full scale (it sits under the forest, not on top of it). */
    const val MAX_LEVEL = 0.6f   // (1.7.2: was 0.9)
    /** Gap (m) at which it is loudest, and the gap at which it has faded out: beyond it nothing is heard, so at its usual cruise gap (8.5-13 m) it is hardly there (about 12 % at 10 m), and it swells as it comes near. */
    const val NEAR_M = 3.0
    const val FAR_M = 16.0

    private val partials = arrayOf(      // Hz, amplitude
        34.0 to 0.8, 36.0 to 0.76, 52.0 to 0.5, 70.0 to 0.7, 104.0 to 0.65, 140.0 to 0.32, 208.0 to 0.16, 280.0 to 0.06,   // (1.7.2: the upper partials softened)
    )

    /** Mono 16-bit PCM at [rate] Hz, [SECONDS] long, peak under 90 % of full scale, and periodic: the sample after the last one is the first one again. */
    fun table(rate: Int): ShortArray {
        val n = rate * SECONDS
        val sum = partials.sumOf { it.second }
        // a soft clip (tanh) adds the harmonics of the sub tones: what a phone speaker, which cannot play 34 Hz, still reproduces
        val peak = tanh(DRIVE)
        val out = ShortArray(n)
        // The sines come from a rotation (a complex number turned by a fixed angle each sample) instead of a sin() call per partial per sample:
        // the same values to ~1e-12, about ten times cheaper. Index [partials.size] is the slow swell.
        val m = partials.size
        val cs = DoubleArray(m + 1) { 1.0 }; val sn = DoubleArray(m + 1)
        val cd = DoubleArray(m + 1) { cos(2 * PI * (if (it < m) partials[it].first else 1.0 / SECONDS) / rate) }
        val sd = DoubleArray(m + 1) { sin(2 * PI * (if (it < m) partials[it].first else 1.0 / SECONDS) / rate) }
        val amp = DoubleArray(m) { partials[it].second / sum }
        for (i in 0 until n) {
            var v = 0.0
            for (j in 0 until m) v += amp[j] * sn[j]
            // a slow swell, one cycle per table, so it breathes instead of sitting still
            val swell = 0.85 + 0.15 * sn[m]
            out[i] = (tanh(DRIVE * v * swell) / peak * 0.9 * 32767).toInt().toShort()
            for (j in 0..m) { val c = cs[j] * cd[j] - sn[j] * sd[j]; sn[j] = sn[j] * cd[j] + cs[j] * sd[j]; cs[j] = c }
        }
        return out
    }

    private var cached: ShortArray? = null
    private var cachedRate = 0

    /** [table], built once and kept: a restarted audio thread does not build it again. */
    @Synchronized fun sharedTable(rate: Int): ShortArray {
        val c = cached
        if (c != null && cachedRate == rate) return c
        return table(rate).also { cached = it; cachedRate = rate }
    }

    // tanh from a lookup table with linear interpolation (error under 2e-6): the limiter runs per sample, twice, while the drone sounds.
    private const val LUT_RANGE = 4.0
    private const val LUT_N = 2048
    private val tanhLut = FloatArray(LUT_N + 2) { tanh((it.toDouble() / LUT_N * 2 - 1) * LUT_RANGE).toFloat() }

    /** tanh(x), to within 2e-6 for |x| up to 4 and clamped to +-1 beyond (the real tanh is within 0.0007 of that there). */
    fun fastTanh(x: Float): Float {
        if (x >= LUT_RANGE) return 1f
        if (x <= -LUT_RANGE) return -1f
        val p = (x / LUT_RANGE.toFloat() + 1f) * (LUT_N / 2f)
        val i = p.toInt(); val f = p - i
        return tanhLut[i] + (tanhLut[i + 1] - tanhLut[i]) * f
    }

    /** The very quiet tail: how far it still reaches (m), and its share of the level; it eases out to nothing there (zero slope), so there is no cut. */
    const val TAIL_M = 36.0
    private const val TAIL_GAIN = 0.08
    /** After a catch, while the orb runs off ([fx] 1 -> 0): the range grows by this much (m) and it is this much louder. */
    private const val RUN_RANGE = 10.0
    private const val RUN_LOUDER = 0.5
    private const val MAX = 2.2f
    /** The surge at the moment of a catch and again as it sets off: it lasts [BURST_S], is [BURST_GAIN] louder on top of whatever the level is, and adds [BURST_ADD] so it is heard from a few metres off too. */
    const val BURST_S = 0.3
    private const val BURST_GAIN = 0.35
    private const val BURST_ADD = 0.25

    /**
     * How loud the orb is for a gap in metres: a core that is hardly there at the cruise gap and swells clearly as it comes near (0 at [FAR_M], u^2.8), plus a
     * quiet tail that eases out to nothing at [TAIL_M] (the orb is still faintly heard, and the sound never ends in a cut); 1.08 at [NEAR_M] or nearer.
     * [burst] 0..1 is the short surge at the catch and at the set-off ([burst] function). [fx] 0..1 is the catch and the run-off after it: louder by up to 50 %, and heard [RUN_RANGE] m farther.
     */
    fun level(gap: Double, fx: Double = 0.0, burst: Double = 0.0): Float {
        val k = fx.coerceIn(0.0, 1.0)
        val b = burst.coerceIn(0.0, 1.0)
        val u = ((FAR_M + 4.0 * k - gap) / (FAR_M + 4.0 * k - NEAR_M)).coerceIn(0.0, 1.0)
        val v = ((TAIL_M + RUN_RANGE * k - gap) / (TAIL_M + RUN_RANGE * k - NEAR_M)).coerceIn(0.0, 1.0)
        return min(MAX, ((u.pow(2.8) + TAIL_GAIN * v * v) * (1.0 + RUN_LOUDER * k) * (1.0 + BURST_GAIN * b) + BURST_ADD * b).toFloat())
    }

    /** 0..1..0 over [BURST_S] s from the moment [t] = 0: a quick rise (0.04 s) and a curved fall; 0 before and after. */
    fun burst(t: Double): Double = if (t < 0.0 || t >= BURST_S) 0.0 else if (t < 0.04) t / 0.04 else (1.0 - (t - 0.04) / (BURST_S - 0.04)).pow(1.5)

    /** Survive, with the red light on: the orb is behind him, unseen. [CHASE_BASE] of the level while the light is calm (0: silent), up to 1 when a tree hit (threat 1) makes it flare, and back down as the light does. */
    const val CHASE_BASE = 0.0
    fun chaseLevel(red: Double, threat: Double): Float = (red.coerceIn(0.0, 1.0) * (CHASE_BASE + (1 - CHASE_BASE) * threat.coerceIn(0.0, 1.0))).toFloat()

    /**
     * Placing it in space. The pan [-1 (left) .. 1 (right)] is turned into an equal-power pair of gains (the total power is the same everywhere, centre = 1 and 1,
     * the side it is on up to ~1.4 and the other ear down to ~0.2 at the extreme), and the ear on the far side hears it up to [MAX_LAG] samples (~0.45 ms,
     * about what a head does) later. A low drone is placed mostly by the level difference; the delay is what makes it sit outside the head on headphones.
     */
    const val MAX_LAG = 20
    private const val PAN_REACH = 0.8
    private fun angle(pan: Float) = (pan.coerceIn(-1f, 1f) * PAN_REACH + 1.0) * PI / 4.0
    fun leftGain(pan: Float): Float = (sqrt2 * cos(angle(pan))).toFloat()
    fun rightGain(pan: Float): Float = (sqrt2 * sin(angle(pan))).toFloat()
    /** Samples the left ear is late by: the orb is on the right (pan > 0), so the left ear is the far one. */
    fun lagLeft(pan: Float): Int = if (pan > 0f) Math.round(pan.coerceIn(0f, 1f) * MAX_LAG) else 0
    fun lagRight(pan: Float): Int = if (pan < 0f) Math.round((-pan).coerceIn(0f, 1f) * MAX_LAG) else 0
    private val sqrt2 = kotlin.math.sqrt(2.0)

    /** -1 (left) .. 1 (right): which side the orb is on, from the runner's right-hand component of the vector to it. */
    fun pan(rightComponent: Double, gap: Double): Float = if (gap < 1e-6) 0f else (rightComponent / gap).coerceIn(-1.0, 1.0).toFloat()
}
