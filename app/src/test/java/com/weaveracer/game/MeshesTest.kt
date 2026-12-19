/*
 * Weave Racer - MeshesTest.kt (unit test)
 * Tests: the trees' geometry (forks hidden in the foliage left out, the rest unchanged).
 */
package com.weaveracer.game

import com.weaveracer.game.gl.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trees' geometry: forks hidden inside the foliage are not built, and nothing else about the body or the shadow changes. Pure geometry, no GL. */
class MeshesTest {
    /** Fewer or equal triangles, never more than a fifth gone (forks are small), and the body below the crown is unchanged. */
    @Test fun forksInsideTheFoliageAreLeftOutAndTheRestStays() {
        for (sp in 0..2) for (shape in 0 until 4) {
            val full = Geo.treeBody(false, variant = sp, shape = shape, pruneForks = false)
            val cut = Geo.treeBody(false, variant = sp, shape = shape)
            assertTrue("species $sp shape $shape: not smaller", cut.idx.size <= full.idx.size)
            assertTrue("species $sp shape $shape: too much gone (${cut.idx.size} of ${full.idx.size})", cut.idx.size >= full.idx.size * 8 / 10)
            var lowFull = 0; var lowCut = 0
            for (v in 0 until full.vertexCount) if (full.pos[v * 3 + 1] < 6f) lowFull++
            for (v in 0 until cut.vertexCount) if (cut.pos[v * 3 + 1] < 6f) lowCut++
            assertEquals("species $sp shape $shape: the body below the crown changed", lowFull, lowCut)
        }
    }

    /** The shadow body is never pruned. */
    @Test fun shadowBodyIsNotPruned() {
        for (sp in 0..2) {
            val a = Geo.treeBody(true, shadow = true, variant = sp, shape = 1)
            val b = Geo.treeBody(true, shadow = true, variant = sp, shape = 1, pruneForks = false)
            assertEquals(a.idx.size, b.idx.size)
        }
    }
}
