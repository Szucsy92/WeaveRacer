/*
 * Weave Racer - audio/PodEngine.kt
 * The pod's sound (0.1.0): two engines, a little out of tune with each other (one each side), whose pitch climbs with the speed, and the
 * rush of the air, brighter and louder the faster it goes. Synthesised sample by sample from a small wave table (no sin() per sample);
 * pitch and level glide, so a crash or a boost bends the sound without a click. Pure Kotlin, tested on the JVM (PodEngineTest).
 */
package com.weaveracer.game.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

class PodEngine(private val rate: Int) {
    private companion object {
        const val TABLE = 2048
        const val IDLE_HZ = 46.0      // the hum at a standstill...
        const val TOP_HZ = 132.0      // ...and at the top speed (a boost pushes it over)
        const val GLIDE_S = 0.09      // how quickly the pitch follows
        const val LEVEL_S = 0.25      // and the level
        const val DETUNE = 1.013      // the right engine against the left one: a slow beat
        const val GAIN = 5200f        // the engines' loudness at full level (16-bit scale)
        const val AIR = 2600f         // the air's
    }
    // a rich wave: a few harmonics through a soft clip (a growl, not a buzz), one cycle
    private val wave = FloatArray(TABLE + 1).also { w ->
        for (i in 0..TABLE) {
            val p = 2 * PI * i / TABLE
            val v = sin(p) + 0.55 * sin(2 * p + 0.3) + 0.35 * sin(3 * p + 1.1) + 0.22 * sin(5 * p + 0.4) + 0.12 * sin(7 * p + 2.0)
            w[i] = (tanh(1.6 * v) / tanh(1.6 * 2.24)).toFloat()
        }
    }
    private var ph1 = 0.0; private var ph2 = 0.37
    private var hz = IDLE_HZ; private var level = 0.0; private var air = 0.0
    private var targetHz = IDLE_HZ; private var targetLevel = 0.0; private var targetAir = 0.0
    private var lpL = 0f; private var lpR = 0f; private var airCut = 0.05f
    private var seed = 0x2545F491
    private val kHz = 1 - exp(-1.0 / (GLIDE_S * rate)); private val kLv = 1 - exp(-1.0 / (LEVEL_S * rate))

    /**
     * What it should sound like: [speed] the share of the top speed (0..1.4 with a boost), [on] whether it runs at all (off in the menu,
     * with the sound off, paused). The values glide there.
     */
    fun set(speed: Double, on: Boolean) {
        val k = speed.coerceIn(0.0, 1.45)
        targetHz = IDLE_HZ + (TOP_HZ - IDLE_HZ) * k
        targetLevel = if (on) 0.45 + 0.55 * k.coerceAtMost(1.0) else 0.0
        targetAir = if (on) k * k else 0.0
        airCut = (0.02 + 0.10 * k).toFloat().coerceAtMost(0.16f)
    }

    val silent get() = level < 1e-4 && air < 1e-4 && targetLevel == 0.0

    private fun at(p: Double): Float {
        val x = p * TABLE; val i = x.toInt(); val f = (x - i).toFloat()
        return wave[i] + (wave[i + 1] - wave[i]) * f
    }

    /** Adds [n] stereo samples to [l] / [r] (16-bit scale floats). */
    fun render(n: Int, l: FloatArray, r: FloatArray) {
        for (i in 0 until n) {
            hz += (targetHz - hz) * kHz
            level += (targetLevel - level) * kLv
            air += (targetAir - air) * kLv
            ph1 += hz / rate; if (ph1 >= 1) ph1 -= 1
            ph2 += hz * DETUNE / rate; if (ph2 >= 1) ph2 -= 1
            val e1 = at(ph1); val e2 = at(ph2)
            // the air: white noise through a low-pass that opens with the speed, a little different each side
            seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
            val nz = (seed and 0xffff) / 32768f - 1f
            lpL += airCut * (nz - lpL); lpR += airCut * 0.9f * (nz - lpR)
            val lv = level.toFloat(); val av = air.toFloat()
            l[i] += (e1 * 0.75f + e2 * 0.35f) * lv * GAIN + lpL * av * AIR * 3f
            r[i] += (e2 * 0.75f + e1 * 0.35f) * lv * GAIN + lpR * av * AIR * 3f
        }
    }
}
