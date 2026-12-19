/*
 * Weave Racer - DazeTest.kt
 * The dazed sound of a hit (audio/Daze.kt, 4.1.9): the curves have no corner or jump, the reverb rings a little and dies away, and the
 * whole chain, run as ForestAudio runs it (chunks, per-sample glides), makes no click: no step between two samples beyond what the music has.
 */
package com.weaveracer.game

import com.weaveracer.game.audio.Daze
import com.weaveracer.game.audio.DazeReverb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class DazeTest {
    @Test fun theCurveGoesDownAndComesBackWithoutACorner() {
        assertEquals(0.0, Daze.envelope(-0.01), 0.0)
        assertEquals(0.0, Daze.envelope(0.0), 1e-12)
        assertEquals(1.0, Daze.envelope(Daze.IN + Daze.HOLD / 2), 0.0)
        assertEquals(0.0, Daze.envelope(Daze.LENGTH), 0.0)
        // no jump (the steepest 1 ms step is small) and no corner (the slope changes smoothly) anywhere
        var last = 0.0; var lastSlope = 0.0; var steepest = 0.0; var bend = 0.0
        var t = 0.0
        while (t < Daze.LENGTH + 0.1) {
            val k = Daze.envelope(t)
            val slope = (k - last) / 0.001
            steepest = max(steepest, abs(k - last)); bend = max(bend, abs(slope - lastSlope))
            last = k; lastSlope = slope; t += 0.001
        }
        assertTrue("a jump of $steepest in 1 ms", steepest < 0.02)
        assertTrue("a corner: the slope changed by $bend per ms", bend < 0.5)
        // dull at the deepest (log scale), open at none
        assertEquals(4000f, Daze.cutoff(4000f, 220f, 0.0), 0.01f)
        assertEquals(220f, Daze.cutoff(4000f, 220f, 1.0), 0.01f)
    }

    @Test fun theReverbRingsALittleAndDiesAway() {
        val v = DazeReverb()
        v.process(10000f, 10000f)
        var peak = 0f; var late = 0f
        for (i in 1 until 44100 * 3) {
            v.process(0f, 0f)
            assertTrue(v.outL.isFinite() && v.outR.isFinite())
            if (i < 44100) peak = max(peak, abs(v.outL)) else if (i > 44100 * 2) late = max(late, abs(v.outL))
        }
        assertTrue("no ring: $peak", peak > 50f)
        assertTrue("it rings on: $late", late < 5f)
        v.clear(); v.process(0f, 0f)
        assertEquals(0f, v.outL, 0f)
    }

    /** The loop thread's own way (ForestAudio): one-pole low-pass, daze glided per sample within 1024-frame chunks, two hits close together. */
    @Test fun theChainMakesNoClick() {
        val rate = 44100; val chunk = 1024
        val verb = DazeReverb()
        var lp = 0f; var k = 0.0; var verbOn = false
        val hits = doubleArrayOf(0.5, 1.2)   // the second in the first one's way back
        fun dazeAt(t: Double): Double {
            var d = 0.0
            for (h in hits) if (t >= h) d = max(d, Daze.envelope(t - h))
            return d
        }
        var prev = 0f; var dryStep = 0f; var wetStep = 0f
        var n = 0
        val gain = 0.45f
        while (n < rate * 5) {
            val t1 = (n + chunk).toDouble() / rate
            val k0 = k; val k1 = dazeAt(t1); k = k1
            val a0 = Daze.onePole(Daze.cutoff(4000f, 220f, k0), rate)
            val aStep = (Daze.onePole(Daze.cutoff(4000f, 220f, k1), rate) - a0) / chunk
            val w0 = (Daze.WET * k0).toFloat(); val wS = ((Daze.WET * k1).toFloat() - w0) / chunk
            val l0 = (1.0 - (1.0 - Daze.LEVEL) * k0).toFloat(); val lS = ((1.0 - (1.0 - Daze.LEVEL) * k1).toFloat() - l0) / chunk
            val ringing = k0 > 0 || k1 > 0 || hits.any { t1 >= it && t1 - it < Daze.LENGTH + 2.0 }
            if (ringing && !verbOn) verb.clear()
            verbOn = ringing
            var a = a0; var w = w0; var lv = l0
            for (i in 0 until chunk) {
                val x = (8000 * sin(2 * PI * 330.0 * (n + i) / rate) + 4000 * sin(2 * PI * 97.0 * (n + i) / rate)).toFloat()
                lp += a * (x - lp)
                var m = lp * gain
                val dry = m
                if (verbOn) { verb.process(m, m); m = m * lv + verb.outL * w }
                a += aStep; w += wS; lv += lS
                if (n + i > 0) {
                    val step = abs(m - prev)
                    if (verbOn) wetStep = max(wetStep, step) else dryStep = max(dryStep, step)
                }
                prev = m
                if (n + i == 0) prev = dry
            }
            n += chunk
        }
        // the dazed stretch never steps between two samples more than the music itself does at full brightness (and a little reverb)
        assertTrue("a click: $wetStep against the music's own $dryStep", wetStep <= dryStep * 1.15f)
    }
}
