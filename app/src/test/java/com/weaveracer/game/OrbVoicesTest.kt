/*
 * Weave Racer - OrbVoicesTest.kt
 * The hum of the orbs (audio/OrbVoices.kt): higher with the speed, the own one softer with it, the others heard from their side, louder near, higher closing in;
 * five makes that differ, each a loop without a seam.
 */
package com.weaveracer.game

import com.weaveracer.game.audio.OrbEar
import com.weaveracer.game.audio.OrbVoices
import com.weaveracer.game.audio.VoiceCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class OrbVoicesTest {
    @Test fun thePitchClimbsAndTheOwnHumStepsBack() {
        var p = 0.0; var l = 9.0
        for (i in 0..10) { val k = i / 10.0; val q = OrbEar.pitch(k); assertTrue(q > p); p = q; val m = OrbEar.ownLevel(k, false); assertTrue(m <= l); l = m }
        assertTrue(OrbEar.pitch(1.0) > OrbEar.pitch(0.0) * 1.8); assertTrue(OrbEar.ownLevel(1.0, false) < OrbEar.ownLevel(0.0, false) * 0.5)
    }

    @Test fun theOthersAreHeardWhereTheyAre() {
        val right = OrbEar.other(1, 8.0, 0.0, 0.0, 0.0, 0.8, false)!!; assertTrue(right.right > right.left * 2)
        val left = OrbEar.other(1, -8.0, 0.0, 0.0, 0.0, 0.8, false)!!; assertTrue(left.left > left.right * 2)
        val near = OrbEar.other(1, 0.0, 6.0, 0.0, 0.0, 0.8, false)!!; val far = OrbEar.other(1, 0.0, 60.0, 0.0, 0.0, 0.8, false)!!; assertTrue(near.left > far.left * 4)
        assertTrue("closing in", OrbEar.other(1, 0.0, 30.0, 0.0, 20.0, 0.8, false)!!.pitch > OrbEar.other(1, 0.0, 30.0, 0.0, -20.0, 0.8, false)!!.pitch)
        assertTrue("duller behind", OrbEar.other(1, 0.0, -10.0, 0.0, 0.0, 0.8, false)!!.cut < OrbEar.other(1, 0.0, 10.0, 0.0, 0.0, 0.8, false)!!.cut)
        assertNull(OrbEar.other(1, 0.0, 200.0, 0.0, 0.0, 0.8, false))
    }

    @Test fun fiveMakesEachALoopWithoutASeam() {
        val rate = 24000
        for (k in 0 until OrbVoices.KINDS) {
            val t = OrbVoices.table(k, rate); var step = 0f; for (i in 1 until t.size - 1) step = max(step, abs(t[i] - t[i - 1]))
            assertTrue("a click at the seam", abs(t[t.size - 1] - t[t.size - 2]) <= step * 1.05f)
            for (j in 0 until k) { val u = OrbVoices.table(j, rate); var ab = 0.0; var aa = 0.0; var bb = 0.0; for (i in t.indices) { ab += t[i] * u[i]; aa += t[i] * t[i]; bb += u[i] * u[i] }; assertTrue("makes $j and $k are alike", abs(ab) / sqrt(aa * bb) < 0.8) }
        }
    }

    @Test fun aVoiceComesAndGoesSoftly() {
        val v = OrbVoices(24000); val n = 480; val l = FloatArray(n); val r = FloatArray(n)
        v.set(arrayOf(VoiceCue(0, 1.2, 0.5, 0.5, 2500.0))); var peak = 0f; repeat(60) { l.fill(0f); r.fill(0f); v.render(n, l, r); for (x in l) peak = max(peak, abs(x)) }
        assertTrue("it is heard: $peak", peak > 300f); assertTrue("and does not clip: $peak", peak < 20000f)
        v.set(arrayOf(null)); repeat(120) { l.fill(0f); r.fill(0f); v.render(n, l, r) }
        assertTrue(v.silent); assertEquals(0.0, v.level(0), 1e-3)
    }
}
