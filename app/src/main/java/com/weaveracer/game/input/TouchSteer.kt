/*
 * Weave Racer - input/TouchSteer.kt
 * Touch steering: where a finger holds the screen becomes a steering target (TouchSteerTest).
 */
package com.weaveracer.game.input

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/**
 * Touch steering, scaled to behave like the tilt (see updateTilt / getSteering): the finger is a small joystick laid down where it touches, as the
 * tilt's neutral is the pose the phone was in. The drag from there is the "tilt": proportional and linear, the same 6 % dead zone, clamped at full
 * (a little slack beyond it, as a tilt past 25 deg is still full), then followed by a spring like the hand and the sensor lag behind a tilt.
 * Dragging right turns right, left turns left, so either side of the screen steers both ways with one thumb. The only thing a tilt does not have is
 * a small lean toward the side a finger went down on (it fades as the drag takes over; TOUCH_HOLD_BASE = 0 switches it off).
 */
const val TOUCH_FULL_DRAG_DP = 48f     // a drag this far (dp) from the anchor is full steering (a tilt of 25 deg is full on the phone)
const val TOUCH_DEADZONE = 0.06        // the same share of the throw the tilt ignores (getSteering: 0.06), but eased in, not a step
const val TOUCH_ANCHOR_SLACK = 1.35f   // the drag may go this far beyond full (still full steering) before the anchor trails the finger
const val TOUCH_HOLD_BASE = 0.25       // holding alone, on one side, leans up to this much (0..1) toward that side ...
const val TOUCH_HOLD_RAMP_S = 0.3      // ...over this long (s); a drag takes it off again (it is gone at half a drag)
const val TOUCH_OMEGA_UP = 16.0        // how quickly the steering follows more of it (1/s, a critically damped spring: ~0.3 s to settle)
const val TOUCH_OMEGA_DOWN = 16.0      // ...and how quickly it lets go: as fast as it builds up (a tilt comes back as fast as it goes)
const val TOUCH_OMEGA_CROSS = 15.0     // ...and goes over to the other side (a full sweep from one side to the other: a touch gentler so it does not snap)

/** One finger as the UI sees it: the side it went down on ([side] -1 left / +1 right), its drag from the anchor in dp (+ = right), and since when it is down. */
class TouchHold(val side: Int, val dragDp: Float, val sinceMs: Long)

/** The finger's anchor: where it went down, trailing the finger once it is dragged further than [slackPx] from it. */
class TouchFinger(val side: Int, x0: Float, val since: Long) {
    var anchor = x0; private set
    var x = x0; private set
    fun move(nx: Float, slackPx: Float) {
        x = nx
        if (x - anchor > slackPx) anchor = x - slackPx else if (anchor - x > slackPx) anchor = x + slackPx
    }
    fun dragDp(density: Float) = (x - anchor) / density
}

private fun smooth01(x: Double): Double { val t = x.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

/** The wanted turn of a finger, signed (-1 left .. +1 right). */
fun touchTarget(hold: TouchHold?, nowMs: Long): Double {
    if (hold == null) return 0.0
    val heldS = max(0L, nowMs - hold.sinceMs) / 1000.0
    val d = (hold.dragDp / TOUCH_FULL_DRAG_DP).toDouble().coerceIn(-1.0, 1.0)   // the finger's "tilt", -1..1
    val drag = if (abs(d) < TOUCH_DEADZONE) 0.0 else sign(d) * (abs(d) - TOUCH_DEADZONE) / (1.0 - TOUCH_DEADZONE)
    val lean = hold.side * TOUCH_HOLD_BASE * smooth01(heldS / TOUCH_HOLD_RAMP_S) * (1.0 - min(1.0, abs(drag) / 0.5))
    return (lean + drag).coerceIn(-1.0, 1.0)
}

class TouchSteer {
    private var x = 0.0
    private var v = 0.0

    fun reset() { x = 0.0; v = 0.0 }

    /**
     * Follows [target] (-1..1) for [dt] seconds; returns the steering to use (-1..1). [pace] is how much faster than usual the runner is going (the
     * Boost orb: 1.35): the spring is that much quicker, so the lag costs the same distance in metres, not 35 % more of the way to a trunk.
     */
    fun step(target: Double, dt: Double, pace: Double = 1.0): Double {
        val omega = when {
            target * x < -1e-6 -> TOUCH_OMEGA_CROSS
            abs(target) < abs(x) -> TOUCH_OMEGA_DOWN
            else -> TOUCH_OMEGA_UP
        } * pace.coerceIn(0.5, 2.0)
        var left = min(dt, 0.05)
        while (left > 1e-9) {
            val h = min(left, 1.0 / 240)
            v += (omega * omega * (target - x) - 2 * omega * v) * h
            x += v * h
            left -= h
        }
        x = x.coerceIn(-1.0, 1.0)
        if (target == 0.0 && abs(x) < 0.01 && abs(v) < 0.05) reset()
        return x   // linear, like the tilt
    }
}
