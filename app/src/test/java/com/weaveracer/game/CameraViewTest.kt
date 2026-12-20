/*
 * Weave Racer - CameraViewTest.kt
 * The race camera setting (1.9.2): Woodland's own eye is the default, the close view has the orb just ahead of the eye, the far view is 1.2.0's chase camera.
 */
package com.weaveracer.game

import com.weaveracer.game.data.Settings
import com.weaveracer.game.sim.CameraView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraViewTest {
    @Test fun woodlandIsTheDefault() = assertEquals(CameraView.WOODLAND, Settings().cameraView)

    @Test fun theViewsGoFromTheEyeInTheOrbToTheOldChaseCamera() {
        assertEquals(0.0, CameraView.WOODLAND.back, 0.0)
        assertTrue(CameraView.NEAR.back > 1.8 && CameraView.NEAR.up > 3.5 && CameraView.NEAR.back < CameraView.CHASE.back)
        assertEquals(6.5, CameraView.CHASE.back, 0.0)
        assertEquals(5.5, CameraView.CHASE.up, 0.0)
        assertTrue(CameraView.WOODLAND.up < CameraView.NEAR.up && CameraView.NEAR.up < CameraView.CHASE.up)
    }
}
