/*
 * Weave Racer - audio/Daze.kt
 * The dazed sound of a hit on a trunk (4.1.9): the forest music goes dull along a curve and comes back along one, with a little
 * reverb on it, as if the runner's head rang. Pure Kotlin (no Android), so it is tested on the JVM; ForestAudio runs it per sample.
 */
package com.weaveracer.game.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln

/**
 * How dazed the sound is, [t] seconds after the hit: 0 before it and after it has worn off, 1 at its deepest. It goes down along an S-curve
 * in [IN] s, stays for [HOLD] s and comes back along a slower S-curve in [OUT] s: no corner anywhere, so nothing clicks.
 */
object Daze {
    const val IN = 0.14
    const val HOLD = 0.30
    const val OUT = 1.25
    const val LENGTH = IN + HOLD + OUT
    /** The reverb's share at the deepest: a little, a ringing head, not a hall. */
    const val WET = 0.24f
    /** The music's loudness at the deepest (a hit takes a little of it away too). */
    const val LEVEL = 0.8f

    private fun s(x: Double) = x * x * x * (x * (x * 6 - 15) + 10)   // smootherstep: flat at both ends

    fun envelope(t: Double): Double = when {
        t < 0.0 || t >= LENGTH -> 0.0
        t < IN -> s(t / IN)
        t < IN + HOLD -> 1.0
        else -> 1.0 - s((t - IN - HOLD) / OUT)
    }

    /** The low-pass cutoff at depth [k] (0..1): from [openHz] to [dullHz] on a log scale, as the ear hears it. */
    fun cutoff(openHz: Float, dullHz: Float, k: Double): Float =
        exp(ln(openHz.toDouble()) + (ln(dullHz.toDouble()) - ln(openHz.toDouble())) * k).toFloat()

    /** The one-pole low-pass coefficient for [hz] at [rate]. */
    fun onePole(hz: Float, rate: Int): Float = 1f - exp(-2f * PI.toFloat() * hz / rate)
}

/**
 * A small stereo Schroeder reverb (four damped combs and two allpasses a side, the right side's delays a little longer so it is wide), for a
 * stream: one sample at a time, no allocation. Its tail is about a second. [process] takes one stereo sample and leaves the wet one in
 * [outL] / [outR]. Sized for 44.1 kHz.
 */
class DazeReverb {
    private class Comb(n: Int) {
        val buf = FloatArray(n); var i = 0; var damp = 0f
        fun step(x: Float): Float {
            val y = buf[i]
            damp += 0.45f * (y - damp)
            buf[i] = x + damp * FEEDBACK
            if (++i >= buf.size) i = 0
            return y
        }
    }
    private class AllPass(n: Int) {
        val buf = FloatArray(n); var i = 0
        fun step(x: Float): Float {
            val b = buf[i]
            val y = b - 0.5f * x
            buf[i] = x + 0.5f * b
            if (++i >= buf.size) i = 0
            return y
        }
    }
    private companion object {
        const val FEEDBACK = 0.78f
        const val SPREAD = 23
        val COMBS = intArrayOf(1116, 1277, 1422, 1557)
        val ALLPASSES = intArrayOf(556, 441)
    }
    private val combL = COMBS.map { Comb(it) }; private val combR = COMBS.map { Comb(it + SPREAD) }
    private val apL = ALLPASSES.map { AllPass(it) }; private val apR = ALLPASSES.map { AllPass(it + SPREAD) }
    var outL = 0f; private set
    var outR = 0f; private set

    fun process(l: Float, r: Float) {
        val x = (l + r) * 0.125f   // (mono in, a quarter each into the four combs' sum)
        var wl = 0f; var wr = 0f
        for (k in combL.indices) { wl += combL[k].step(x); wr += combR[k].step(x) }
        for (k in apL.indices) { wl = apL[k].step(wl); wr = apR[k].step(wr) }
        outL = wl; outR = wr
    }

    /** Silence: nothing left in the delays (when the stream starts again). */
    fun clear() {
        for (c in combL + combR) { c.buf.fill(0f); c.damp = 0f }
        for (a in apL + apR) a.buf.fill(0f)
        outL = 0f; outR = 0f
    }
}
