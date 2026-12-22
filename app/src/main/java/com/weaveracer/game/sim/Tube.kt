/*
 * Weave Racer - sim/Tube.kt
 * (2.2.0) A pod in a lake's glass tube rolls on the glass like a ball in a pipe: it can go all the way round (the tube is dry inside).
 *
 * The pod's place in the pipe is its distance along it ([u]) and the angle [th] round the axis: 0 is the bottom, + towards the pilot's right,
 * pi the roof. Its nose is the angle [al] off the pipe's way, towards the pilot's right as well: the steering turns it (the pod climbs the wall
 * on the side it turns to and goes on round while it is held), and with the steering let go it swings back along the pipe and stays at the
 * place it has reached. The pod's speed is one number ([RaceState.tubeV]); how it divides between along and round is the nose's angle. The
 * pod's world place (x, z, y) is worked out from (u, th), so the physics is the same on the floor, the wall and the roof.
 * Near the end it leaves by, the pod is settled to the floor ([SETTLE]), so nobody comes out of the mouth upside down.
 * Pure Kotlin: LakeTubeTest.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

object Tube {
    /** How far over the pod's floor height its orb's centre is drawn (m): the orb's centre is where the pod is on the glass. */
    const val LIFT = 1.4
    /** The most the nose may be turned off the pipe's way (rad): the pod cannot turn round in the pipe. */
    const val MAX_YAW = 1.25
    /** The last stretch before the pipe's exit (m), over which the pod is settled to the floor. */
    const val SETTLE = 30.0
    /** How fast the nose swings back along the pipe when it is not steered (per second). */
    const val STRAIGHTEN = 2.6

    fun wrap(a: Double): Double { var t = a; while (t > PI) t -= 2 * PI; while (t < -PI) t += 2 * PI; return t }

    /** The pod's centre (x, z, y) at [u] m along the pipe of [k], angle [th] round it, [dir] +1 along the course, -1 against it. */
    fun centre(k: Lake, u: Double, th: Double, dir: Double): DoubleArray {
        val (p, _, rt, up) = World.tubeFrame(k, u)
        val side = dir * TUBE_RIDE * sin(th); val rise = -TUBE_RIDE * cos(th)
        return doubleArrayOf(p[0] + rt[0] * side + up[0] * rise, p[2] + rt[2] * side + up[2] * rise, p[1] + up[1] * rise)
    }

    /** The pod has come into the pipe: where round it, how fast, which way, and its nose, taken from how it was going. */
    fun begin(b: PodBody, k: Lake) {
        val r = b.race
        val (u0, l) = World.tubeLocal(k, b.x, b.z)
        r.tubeU = u0; r.tubeLake = k
        val v = hypot(r.vx, r.vz)
        r.tubeDir = if (r.vx * k.dx + r.vz * k.dz >= 0.0) 1.0 else -1.0
        r.tubeV = v
        r.tubeTh = asin((-l * r.tubeDir / TUBE_RIDE).coerceIn(-1.0, 1.0))
        val fx = -sin(b.heading); val fz = -cos(b.heading)
        val along = (fx * k.dx + fz * k.dz) * r.tubeDir
        val right = (fx * -k.dz + fz * k.dx) * r.tubeDir
        r.tubeAl = atan2(right, along).coerceIn(-MAX_YAW, MAX_YAW)
        r.tubeOn = true
    }

    /** The steering in the pipe: it turns the nose off the way (right is +); let go, the nose comes back along it. */
    fun turn(r: RaceState, steer: Double, sub: Double) {
        r.tubeAl += steer * RACE_TURN * sub
        if (abs(steer) < 0.05) r.tubeAl *= exp(-STRAIGHTEN * sub)
        r.tubeAl = r.tubeAl.coerceIn(-MAX_YAW, MAX_YAW)
    }

    /** One substep along and round the pipe at the pod's speed; sets the pod's place, heading and velocity from it. */
    fun move(b: PodBody, k: Lake, sub: Double) {
        val r = b.race
        val u0 = r.tubeU
        val dir = r.tubeDir
        val v = r.tubeV
        val u = u0 + dir * v * cos(r.tubeAl) * sub
        var th = r.tubeTh + v * sin(r.tubeAl) * sub / TUBE_RIDE
        // the way out: settled to the floor over the last stretch (the nose comes back too)
        val exitD = if (dir > 0) k.tubeLen - u else u
        if (exitD < SETTLE) {
            val w = (1.0 - exitD / SETTLE).coerceIn(0.0, 1.0)
            val t0 = wrap(th)
            th = t0 - t0 * min(1.0, (1.5 + 9.0 * w) * w * sub * 6.0)
            r.tubeAl -= r.tubeAl * min(1.0, 4.0 * w * sub)
        }
        th = wrap(th)
        r.tubeTh = th; r.tubeU = u
        val c = centre(k, u, th, dir)
        val y = c[2] - LIFT
        r.vy = ((y - r.y) / sub).coerceIn(-60.0, 60.0)
        // the nose over the ground: along the pipe and round it (the round part's horizontal share is cos th)
        val sl = World.tubeSlope(k, u); val sn = hypot(1.0, sl)
        val ax = (k.dx + k.dz * sl) / sn; val az = (k.dz - k.dx * sl) / sn   // the bent pipe's way here
        val fx = ax * dir; val fz = az * dir
        val rx = -az * dir; val rz = ax * dir
        val nx = fx * cos(r.tubeAl) + rx * cos(th) * sin(r.tubeAl)
        val nz = fz * cos(r.tubeAl) + rz * cos(th) * sin(r.tubeAl)
        val nl = hypot(nx, nz).coerceAtLeast(1e-9)
        r.vx = nx / nl * v; r.vz = nz / nl * v
        b.heading = atan2(-nx, -nz)
        b.x = c[0]; b.z = c[1]; r.y = y; r.groundPrev = y; r.air = 0.0
    }
}
