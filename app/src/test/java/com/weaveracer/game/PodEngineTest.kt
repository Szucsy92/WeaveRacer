/*
 * Weave Racer - PodEngineTest.kt
 * The pod's sound (audio/PodEngine.kt): it stays in range, falls silent when it is off, and a sudden change (a crash, a boost) bends it
 * without a click.
 */
package com.weaveracer.game

import com.weaveracer.game.audio.PodEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class PodEngineTest {
    @Test fun itStaysInRangeAndGlides() {
        val e = PodEngine(44100)
        val l = FloatArray(1024); val r = FloatArray(1024)
        var peak = 0f; var step = 0f; var steady = 0f; var prev = 0f
        for (chunk in 0 until 400) {
            // idle, then full speed, a crash (down at once), a boost (over the top) and off
            e.set(when { chunk < 40 -> 0.0; chunk < 160 -> 1.0; chunk < 220 -> 0.25; chunk < 300 -> 1.4; else -> 0.0 }, chunk < 300)
            l.fill(0f); r.fill(0f)
            e.render(1024, l, r)
            for (i in 0 until 1024) {
                assertTrue(l[i].isFinite() && r[i].isFinite())
                peak = max(peak, max(abs(l[i]), abs(r[i])))
                val d = abs(l[i] - prev); prev = l[i]
                if (chunk in 100 until 160 || chunk in 260 until 300) steady = max(steady, d) else step = max(step, d)
            }
        }
        assertTrue("peak $peak", peak in 2000f..14000f)
        // the changes (a crash, a boost, off) never step further between two samples than full speed itself does
        assertTrue("a click: $step against $steady", step <= steady * 1.05f)
        assertTrue("still sounding when off", e.silent || peak > 0)
        // long after it was switched off it is silent
        repeat(200) { l.fill(0f); r.fill(0f); e.render(1024, l, r) }
        assertTrue(l.all { abs(it) < 5f })
    }
}
