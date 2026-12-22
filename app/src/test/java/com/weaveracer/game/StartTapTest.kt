/*
 * Weave Racer - StartTapTest.kt (unit test)
 * Tests: which taps on the menu start a run (beside the panel yes, above / below / the edges no).
 */
package com.weaveracer.game

import com.weaveracer.game.ui.startTapZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartTapTest {
    private val w = 2340f; private val h = 1080f; private val d = 3f   // a phone in landscape

    @Test fun aTapBesideThePanelStartsARun() {
        assertTrue(startTapZone(250f, 540f, w, h, d))
        assertTrue(startTapZone(2100f, 540f, w, h, d))
    }

    @Test fun aTapAboveOrBelowThePanelDoesNot() {
        assertFalse(startTapZone(w / 2, 40f, w, h, d))
        assertFalse(startTapZone(w / 2, 1050f, w, h, d))
        assertTrue(startTapZone(w / 2 + 100f, 540f, w, h, d))    // on the panel: its buttons take their own taps
    }

    @Test fun theScreenEdgesAndTheTopAndBottomBandsDoNot() {
        assertFalse(startTapZone(30f, 540f, w, h, d))            // back-gesture edge
        assertFalse(startTapZone(w - 30f, 540f, w, h, d))
        assertFalse(startTapZone(250f, 100f, w, h, d))           // status-bar band
        assertFalse(startTapZone(250f, 1000f, w, h, d))          // navigation-bar band
    }
}
