/*
 * Weave Racer - sim/CameraRig.kt
 * The Dynamic Camera System: an eye on a springy arm behind the orb, in space. It lives on the same course, ground and solids as the orb:
 *  - its up is the orb's (softly), so it goes round a loop and up a pipe's wall with it;
 *  - the arm falls back and the view opens with the speed and with a push on, and closes up when it brakes; it leans into the corners;
 *  - it looks a little ahead along the course, not only where the nose points, so the next stretch comes into the picture before the orb turns;
 *  - it never goes through anything: the arm is swept against the very triangles that are drawn, comes in fast and goes out gently, and under a low
 *    roof it comes down before the roof is there (the caves are built wide and high enough for it: CourseSpec).
 * Pure Kotlin: CameraRigTest flies it over every course.
 */
package com.weaveracer.game.sim

import com.weaveracer.game.world.Collision
import com.weaveracer.game.world.CourseWorld
import com.weaveracer.game.world.Touch
import com.weaveracer.game.world.V3
import com.weaveracer.game.world.Way
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class CameraRig {
    val eye = V3(); val target = V3(); val up = V3(0.0, 1.0, 0.0)
    /** The view's height angle (degrees), and its roll (rad). */
    var fov = REST_FOV; private set
    var roll = 0.0; private set
    /** How far behind the orb it is now (m), and how dark it is where it is (0..1). */
    var boom = 0.0; private set
    var dark = 0.0; private set
    /** The way it looks, seen from above (rad, the game's heading). */
    private val dir = V3(0.0, 0.0, -1.0)
    private var arm = 1.0; private var stretch = 0.0; private var lean = 0.0; private var cut = -1; private var lastSpeed = 0.0; private var push = 0.0; private var rise = 0.0
    private val a = V3(); private val b = V3(); private val c = V3(); private val touch = Touch(); private val w = Collision.Work()

    companion object {
        const val REST_FOV = 68.0
        const val FAST_FOV = 21.0
        /** The eye keeps this far from everything (m): more than the near plane and its corners. */
        const val CLEAR = 0.45
    }

    /**
     * One frame. [look] turns the view round the orb (rad; the menu's drag), [steer] -1..1, [top] the orb's top speed, [now] the game's clock; [trees] the trunks near.
     */
    fun update(body: PodBody, world: CourseWorld, view: CameraView, dt: Double, steer: Double, look: Double, top: Double, now: Double, trees: List<Tree>) {
        val r = body.race; val o = r.orb; val sp = o.speed
        val fresh = cut != r.resets
        val k = (sp / top).coerceIn(0.0, 1.5)
        val line = world.route.lines[o.spot.line]; val si = o.spot.i
        // ---- up: the orb's, softly
        val q = if (fresh) 1.0 else 1 - exp(-(if (o.held) 11.0 else if (o.air > 0) 3.0 else 6.5) * dt)
        // on the ground and in the air it leans only half as far as the ground does (a whole banked turn on its side would be hard to read); where the orb is held, all the way
        a.set(o.up); if (!o.held && line.way[si] != Way.PIPE && a.y > 0.2) { a.scale(0.5); a.y += 0.5; a.unit() }
        up.set(up.x + (a.x - up.x) * q, up.y + (a.y - up.y) * q, up.z + (a.z - up.z) * q).unit()
        // ---- the way it looks: the nose, drawn to where the course goes
        a.set(o.nose)
        if (sp > 6 && look == 0.0) {
            val j = line.at(line.s[si] + 20.0 + sp * 0.75)
            line.point(j, 0.35 * o.spot.side.coerceIn(-line.half[j], line.half[j]), 1.0, b)
            b.x -= body.x; b.y -= o.y + ORB_R; b.z -= body.z
            val d = b.len()
            if (d in 8.0..90.0 && !o.held && !line.ring[j]) { b.scale(1 / d); if (b.dot(a) > 0.35) a.scale(1 - 0.40).add(b, 0.40) }
            // in the air it looks a little the way it falls
            if (o.air > 0.05) a.y += (o.v.y / max(sp, 10.0)) * 0.25
        }
        a.unit()
        if (look != 0.0) a.turn(up, look)
        val g = if (fresh) 1.0 else 1 - exp(-(if (o.held) 13.0 else 8.5) * dt)
        dir.set(dir.x + (a.x - dir.x) * g, dir.y + (a.y - dir.y) * g, dir.z + (a.z - dir.z) * g).unit()
        // ---- the arm: longer with the speed, thrown back by a push on, thrown in by the brake
        val accel = if (dt > 1e-6) ((sp - lastSpeed) / dt).coerceIn(-40.0, 40.0) else 0.0; lastSpeed = sp
        push += (accel - push) * min(1.0, dt * 4.0)
        val want = 0.24 * k * k + (push / 26.0).coerceIn(-0.24, 0.42) + (if (r.turbo > 0) 0.16 else 0.0)
        stretch += (want - stretch) * min(1.0, dt * 3.2)
        fov += (REST_FOV + FAST_FOV * min(k * k, 1.5) + (if (r.turbo > 0) 5.0 else 0.0) - fov) * (if (fresh) 1.0 else min(1.0, dt * 3.0))
        val back = view.back * (1 + stretch); val high = view.up * (1 + 0.10 * k)
        // ---- where the eye is: over the orb, then back along the view; each stretch as far as it is free
        val px = body.x; val py = o.y + ORB_R; val pz = body.z
        // under a roof (its own, or the one a little further on) it rides lower
        val ahead = line.at(line.s[si] + 6.0 + sp * 0.25)
        val low = line.way[si] == Way.PIPE || line.roof[si] > 0 && line.roof[si] < 11 || line.roof[ahead] > 0 && line.roof[ahead] < 11
        rise += ((if (low) 0.72 else 1.0) - rise) * (if (fresh) 1.0 else min(1.0, dt * 3.0))
        val h = high * rise
        val u = world.collision.sweep(px, py, pz, px + up.x * h, py + up.y * h, pz + up.z * h, CLEAR, touch, w)
        val ox = px + up.x * h * u; val oy = py + up.y * h * u; val oz = pz + up.z * h * u
        a.set(dir).flatten(up); if (a.len() < 1e-3) a.set(o.nose); a.unit()
        val free = if (back < 0.05) 1.0 else world.collision.sweep(ox, oy, oz, ox - a.x * back, oy - a.y * back, oz - a.z * back, CLEAR, touch, w)
        if (fresh || free < arm) arm = if (fresh) free else max(free, arm - dt * 9.0).let { if (it > free + 0.02) free else it } else arm += (free - arm) * min(1.0, dt * 2.2)
        boom = back * arm
        eye.set(ox - a.x * boom, oy - a.y * boom, oz - a.z * boom)
        for (t in trees) {   // beside a trunk, not in it
            val dx = eye.x - t.x; val dz = eye.z - t.z; if (abs(dx) > 3 || abs(dz) > 3) continue
            val (rx, rz) = t.collisionRadii; val need = (rx + rz) * 0.5 + CLEAR; val d2 = dx * dx + dz * dz
            if (d2 < need * need && d2 > 1e-6) { val d = kotlin.math.sqrt(d2); eye.x = t.x + dx / d * need; eye.z = t.z + dz / d * need }
        }
        val floor = world.terrain.height(eye.x, eye.z) + 0.5; if (eye.y < floor) eye.y = floor
        // ---- the hum of the speed, the dip of a landing
        val hum = (sin(now * (19 + 14 * k)) * 0.006 + sin(now * (31 + 20 * k)) * 0.004) * (0.2 + k) * 0.6
        val since = now - r.landAt; val dip = if (since in 0.0..0.42) -sin(since / 0.42 * PI) * min(1.0, r.landV / 16.0) * 0.32 else 0.0
        eye.add(up, (hum + dip) * min(1.0, 0.3 + boom))
        // ---- what it looks at: over the orb, down the course
        val over = if (view.back <= 0) 0.75 else 0.55
        target.set(px + dir.x * 17 + up.x * over, py + dir.y * 17 + up.y * over, pz + dir.z * 17 + up.z * over)
        lean += (steer - lean) * min(1.0, dt * 7.0)
        roll = -lean * 0.075 * (0.4 + 0.6 * min(k, 1.0))
        val lit = world.darkAt(o.spot); dark += (lit - dark) * (if (fresh) 1.0 else min(1.0, dt * 3.5))
        cut = r.resets
    }
}
