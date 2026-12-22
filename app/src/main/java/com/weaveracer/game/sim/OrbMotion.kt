/*
 * Weave Racer - sim/OrbMotion.kt
 * The Surface Traversal System: how an orb moves over whatever it touches. It is a ball in space with a nose; the ground's shape, its slope, the way its
 * surface faces and the orb's own speed decide everything, there is no list of "walls" and "slopes":
 *  - the pull of the earth along the surface speeds it up downhill and holds it back uphill, so a steep bank is climbed with speed or rolled back from;
 *  - where the ground falls away faster than the orb falls, it flies; where the ground comes back, it lands and rolls on;
 *  - what faces it steeply turns it aside along itself and takes speed by how squarely it was hit: a graze costs next to nothing;
 *  - a ribbon and a pipe hold it, whichever way is up.
 * Pure Kotlin, no Android, nothing of the race in it: CourseWorldTest and OrbMotionTest ride it.
 */
package com.weaveracer.game.sim

import com.weaveracer.game.world.Collision
import com.weaveracer.game.world.CourseWorld
import com.weaveracer.game.world.PIPE_R
import com.weaveracer.game.world.Spot
import com.weaveracer.game.world.Stuff
import com.weaveracer.game.world.Terrain
import com.weaveracer.game.world.Touch
import com.weaveracer.game.world.V3
import com.weaveracer.game.world.Way
import com.weaveracer.game.world.ramp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The orb's radius (m): what touches, and what is drawn (GameRenderer.RIVAL_ORB_SIZE is a hair smaller). */
const val ORB_R = 0.9
/** The pull of the earth (m/s2): a little more than the real one, so a leap is long but lively. */
const val ORB_GRAVITY = 22.0
/** The longest step of the motion (s): at 60 m/s half the orb's radius. */
const val ORB_STEP = 1.0 / 120.0
/** The share of a slope's pull the orb feels along the ground (the rest is what its engines hold). */
private const val SLOPE = 0.78
/** On a ribbon and in a pipe the slope pulls less, and the ribbon never lets it get slower than this (m/s). */
private const val HELD_SLOPE = 0.40
private const val HELD_PACE = 24.0
/** How fast the way it goes swings round to the nose (1/s): on the ground nearly at once (no drift), in the air slower. */
private const val GRIP_GROUND = 15.0
private const val GRIP_AIR = 5.0
/** How quickly its up follows the ground's (1/s), and the world's in the air. */
private const val UP_GROUND = 16.0
private const val UP_AIR = 2.2
/** The most of its speed a dead-square hit takes. */
private const val WALL_LOSS = 0.42

/** Where an orb is and how it moves. The place itself (x, z) is the body's; [y] is its foot (the middle is [ORB_R] over it). */
class OrbState {
    val v = V3()
    /** The nose (unit, square to [up]), and up as the orb feels it. */
    val nose = V3(0.0, 0.0, -1.0); val up = V3(0.0, 1.0, 0.0)
    var y = 0.0
    /** (s) without ground under it; 0 on the ground. */
    var air = 0.0
    /** What it rolls on (null in the air), and whether that holds it. */
    var on: Stuff? = null
    val held get() = on == Stuff.RIBBON || on == Stuff.GLASS
    /** Its place on the course. */
    val spot = Spot(); var placed = false
    /** What the last step ran into: the speed into it (m/s), the direction out of it; and how hard it came down (m/s, 0: it did not). */
    var hit = 0.0; val hitN = V3(); var landed = 0.0
    var splash = false
    val speed get() = v.len()
}

/** The scratch of the motion (one per thread that moves orbs). */
class MotionWork { /** The ground it presses on in this step. */ val under = V3(); val touch = Touch(); val probe = Touch(); val w = Collision.Work(); val a = V3(); val b = V3(); val n = V3() }

object OrbMotion {
    /** What drives it for one step. */
    class Drive {
        /** -1 (left) .. 1 (right). */
        var steer = 0.0
        /** (m/s2) along the nose; and the speed (m/s) towards which it fades out. */
        var push = 0.0; var top = 40.0
        /** (m/s2) against the way it goes, down to the speed [brakeTo]. */
        var brake = 0.0; var brakeTo = 0.0
        /** The pace it keeps by itself (m/s) and how fast it gets there (m/s2). */
        var cruise = 0.0; var cruisePush = 0.0
        var turn = 1.5
    }

    fun step(b: PodBody, o: OrbState, d: Drive, dt: Double, world: CourseWorld, work: MotionWork) {
        val n = max(1, kotlin.math.ceil(dt / ORB_STEP - 1e-9).toInt()); val h = dt / n
        o.hit = 0.0; o.landed = 0.0; o.splash = false
        for (i in 0 until n) sub(b, o, d, h, world, work)
        // the heading the rest of the game knows: the nose seen from above (kept while the nose points at the sky)
        val f = o.nose; val flat = f.x * f.x + f.z * f.z
        if (flat > 0.02 && o.up.y > 0.1) b.heading = atan2(-f.x, -f.z)
    }

    private fun sub(b: PodBody, o: OrbState, d: Drive, h: Double, world: CourseWorld, k: MotionWork) {
        val v = o.v; val f = o.nose; val up = o.up
        val route = world.route; val sp = o.spot
        route.find(b.x, o.y + ORB_R, b.z, sp, o.placed); o.placed = true
        val line = route.lines[sp.line]; val si = sp.i
        val ground = o.air <= 0.0
        // ---- the nose
        f.turn(up, -d.steer * d.turn * h).flatten(up).unit()
        if (o.held) {
            // the ribbon guides it: hands off, the nose swings on along the way (a pipe lets it roll round as it is steered)
            k.a.set(line.tx[si], line.ty[si], line.tz[si]).flatten(up).unit()
            val back = if (k.a.dot(f) < 0) -1.0 else 1.0
            val g = (if (o.on == Stuff.RIBBON) 7.0 else 2.6) * (1 - 0.65 * abs(d.steer)) * h
            f.add(k.a, back * g).flatten(up).unit()
            if (o.on == Stuff.RIBBON) {   // and holds it off its lips
                line.right(si, k.b); val side = sp.side / line.half[si]
                val pull = -side * abs(side) * 26.0 * h; v.add(k.b, pull)
            }
        }
        // ---- the forces along the ground
        if (ground) {
            val slope = if (o.held) HELD_SLOPE else SLOPE
            // the earth's pull, less what the ground carries
            k.a.set(0.0, -ORB_GRAVITY * slope, 0.0).flatten(up)
            v.add(k.a, h)
            // on the ground the speed is one number: where the ground bends, the way bends with it and nothing is lost
            val was = v.len(); v.flatten(up); val now = v.len(); if (now > 0.6 * was && now > 1e-6) v.scale(was / now)
            var along = v.dot(f); val sideX = v.x - f.x * along; val sideY = v.y - f.y * along; val sideZ = v.z - f.z * along
            val side = sqrt(sideX * sideX + sideY * sideY + sideZ * sideZ)
            if (along > 0) {
                // it goes where it points, at once, and loses nothing by it: the speed is one number, only its direction swings
                val sp0 = sqrt(along * along + side * side); val phi = atan2(side, along) * exp(-GRIP_GROUND * h)
                along = pace(sp0, d, h, o.held)
                val s = along * kotlin.math.sin(phi); val c = along * kotlin.math.cos(phi)
                if (side > 1e-9) v.set(f.x * c + sideX / side * s, f.y * c + sideY / side * s, f.z * c + sideZ / side * s) else v.set(f.x * c, f.y * c, f.z * c)
            } else {
                // rolling back off a bank: the engines push against it
                val q = pace(along, d, h, o.held); val s = exp(-3.0 * h)
                v.set(f.x * q + sideX * s, f.y * q + sideY * s, f.z * q + sideZ * s)
            }
        } else {
            v.y -= ORB_GRAVITY * h
            // steered in the air: the way over the ground swings round to the nose with its speed
            val hv = sqrt(v.x * v.x + v.z * v.z); val hf = sqrt(f.x * f.x + f.z * f.z)
            if (hv > 1.0 && hf > 0.2) {
                val g = 1 - exp(-GRIP_AIR * h)
                var nx = v.x + (f.x / hf * hv - v.x) * g; var nz = v.z + (f.z / hf * hv - v.z) * g
                val q = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-9); val w = pace(hv, d, h * 0.6, false)
                nx *= w / q; nz *= w / q; v.x = nx; v.z = nz
            }
        }
        // ---- the move
        var x = b.x + v.x * h; var y = o.y + ORB_R + v.y * h; var z = b.z + v.z * h
        // ---- what it touches: out of it, and the speed into it taken by what the surface is to the orb
        val t = k.touch
        var floor = false; var press = 0.35
        for (i in 0 until 4) {
            if (!world.collision.nearest(x, y, z, ORB_R, t, k.w)) break
            val n = t.n; val into = -v.dot(n); val pen = ORB_R - t.dist
            x += n.x * pen; y += n.y * pen; z += n.z * pen
            val holds = t.stuff == Stuff.RIBBON || t.stuff == Stuff.GLASS
            val flat = if (holds) max(n.dot(up), if (o.held) 0.0 else n.y) else n.y
            if (into > 0) {
                val wall = 1 - ramp(0.38, 0.62, flat)
                if (wall < 0.5) {
                    val sp0 = v.len()
                    v.add(n, into)
                    if (o.air > 0.10) { if (into > 2.5) o.landed = max(o.landed, into) }
                    else { val l = v.len(); val q = into / max(sp0, 1e-6); if (l > 1e-3) v.scale(sp0 * (1 - 0.30 * q * q) / l) }   // rolling into a slope: up it, with nearly all of the speed
                    // what it presses on is what it rolls on
                    if (into > press) { press = into; k.under.set(n); o.on = t.stuff }
                    floor = true
                } else {
                    if (into > o.hit) { o.hit = into; o.hitN.set(n) }
                    glance(o, n, into, d.steer, h, k)
                }
            } else if (flat > 0.5) floor = true
        }
        // the ground is under everything: whatever happened, it is never below it
        val g0 = world.terrain.height(x, z)
        if (y < g0 + ORB_R * 0.35) { y = g0 + ORB_R; if (v.y < 0) v.y = 0.0; floor = true }
        // the water carries it (a pipe under it is dry)
        var wet = false
        val lake = if (world.spec.lakes.isEmpty()) null else world.waterAt(x, z)
        if (lake != null && y < lake.level + ORB_R && !inPipe(world, sp, x, y, z, k)) {
            if (o.air > 0.05 || !o.splash && o.on != null) o.splash = o.air > 0.05
            y = lake.level + ORB_R; if (v.y < 0) { if (o.air > 0.10 && -v.y > 2.5) o.landed = max(o.landed, -v.y); v.y = 0.0 }; wet = true; floor = true
        }
        // ---- is there still ground under it? It stays on as long as the ground falls away no faster than the orb would
        val p = k.probe
        var on: Stuff? = null
        val pressed = press > 0.35; if (pressed) { k.n.set(k.under); on = o.on }
        k.a.set(up); if (!o.held && !floor) k.a.set(0.0, 1.0, 0.0)
        if (pressed) { }
        else if (wet) { on = Stuff.LAND; k.n.set(0.0, 1.0, 0.0) }
        else if (world.collision.nearest(x, y, z, ORB_R + 0.55, p, k.w, k.a, 0.42)) {
            val gap = p.dist - ORB_R; val leave = v.dot(p.n); val holds = p.stuff == Stuff.RIBBON || p.stuff == Stuff.GLASS
            val may = if (holds) 40.0 else 1.25 * ORB_GRAVITY * Terrain.STEP / max(v.len(), 8.0)
            if (floor || gap < 0.03 || ground && leave < may) {
                if (gap > 0 && leave < may && p.n.dot(up) > 0.86) {
                    x -= p.n.x * gap; y -= p.n.y * gap; z -= p.n.z * gap; v.add(p.n, -leave)
                    if (world.collision.nearest(x, y, z, ORB_R, t, k.w)) { val pen = ORB_R - t.dist; x += t.n.x * pen; y += t.n.y * pen; z += t.n.z * pen }   // (not into something else beside it)
                }
                on = p.stuff; k.n.set(p.n)
                // over the ground the soft normal: it rolls over the grid's facets without a tremble
                if (p.stuff == Stuff.LAND && abs(y - ORB_R - world.terrain.height(x, z)) < 0.8) { world.terrain.normal(x, z, k.b); if (k.b.dot(k.n) > 0.8) k.n.add(k.b, 1.5).unit() }
            }
        }
        if (on != null) { o.on = on; o.air = 0.0; follow(up, k.n, 1 - exp(-UP_GROUND * (1 + v.len() / 30) * h), k.b) }
        else { o.on = null; o.air += h; follow(up, k.b.set(0.0, 1.0, 0.0), 1 - exp(-UP_AIR * h), k.a) }
        f.flatten(up); if (f.len() < 1e-3) f.set(v).flatten(up); f.unit()
        b.x = x; b.z = z; o.y = y - ORB_R
    }

    /** [up] turned towards [to]; straight over (upside down after a loop missed) it goes round by its side. */
    private fun follow(up: V3, to: V3, k: Double, tmp: V3) { if (up.dot(to) < -0.98) { tmp.set(up.y, -up.x, up.z * 0.5); up.add(tmp, 0.1) }; val tx = to.x; val ty = to.y; val tz = to.z; up.set(up.x + (tx - up.x) * k, up.y + (ty - up.y) * k, up.z + (tz - up.z) * k).unit() }

    /** The speed after [h] s of the engines, the brake and the air. */
    private fun pace(s: Double, d: Drive, h: Double, held: Boolean): Double {
        var a = s
        if (d.brake > 0) { if (a > d.brakeTo) a = max(d.brakeTo, a - d.brake * h) }
        else if (d.push > 0 && a < d.top) a += d.push * (1 - (max(a, 0.0) / d.top).let { it * it }) * h
        // over its top speed (down a mountain) the air holds it back, gently
        if (a > d.top) a -= (a - d.top) * 0.55 * h
        val least = if (d.brake > 0) d.brakeTo else d.cruise   // (braked, it still creeps on: it never stands, not even up a hill)
        if (a < least) a = min(least, a + (d.cruisePush + if (a < 0) 6.0 else 0.0) * h)
        if (held && a < HELD_PACE) a = min(HELD_PACE, a + 30.0 * h)
        return a
    }

    /** Along a wall: the speed into it is turned along it; the squarer the hit the more is lost, and it springs off a hand's breadth. */
    private fun glance(o: OrbState, n: V3, into: Double, steer: Double, h: Double, k: MotionWork) {
        val v = o.v; val sp = v.len(); if (sp < 1e-6) return
        val c = k.a.set(v).add(n, into)   // what goes along it
        if (n.y < -0.35) { v.set(c); return }   // a roof: only down again
        val square = (into / sp).coerceIn(0.0, 1.0)
        var l = c.len()
        if (l < 0.12 * sp) {   // dead on: the way it is steered (to the right when it is not)
            c.cross(n, o.up); if (c.dot(k.b.cross(o.nose, o.up)) * (if (steer < 0) -1.0 else 1.0) < 0) c.scale(-1.0); l = c.len().coerceAtLeast(1e-6)
        }
        val keep = sp * (1 - WALL_LOSS * square * square)
        v.set(c).scale(keep / l).add(n, min(2.2, into * 0.18))
        // the nose swings along with it
        c.scale(1 / l)
        o.nose.add(c, (if (o.nose.dot(c) < -0.2) 0.0 else 1.0) * (WALL_GUIDE * h + 0.35 * square)).flatten(o.up).unit()
    }

    /** Against a trunk or another orb: a wall that stands upright, but the orb rolls off it and keeps its speed. */
    fun roll(o: OrbState, nx: Double, nz: Double, steer: Double, h: Double, k: MotionWork): Double {
        val v = o.v; val into = -(v.x * nx + v.z * nz); if (into <= 0) return 0.0
        val sp = sqrt(v.x * v.x + v.z * v.z); var tx = v.x + nx * into; var tz = v.z + nz * into; var l = sqrt(tx * tx + tz * tz)
        if (l < 0.10 * sp) { val s = if (steer < 0) -1.0 else 1.0; tx = -nz * s; tz = nx * s; if ((tx * -o.nose.z + tz * o.nose.x) * s < 0) { tx = -tx; tz = -tz }; l = 1.0 }
        val square = into / max(sp, 1e-6); val keep = sp   // (a trunk takes no speed: it turns the orb, as it always did)
        v.x = tx / l * keep + nx * min(2.5, into * 0.22); v.z = tz / l * keep + nz * min(2.5, into * 0.22)
        k.a.set(tx / l, 0.0, tz / l); if (o.nose.dot(k.a) > -0.2) o.nose.add(k.a, WALL_GUIDE * h + 0.30 * square).flatten(o.up).unit()
        return into
    }

    private fun inPipe(w: CourseWorld, s: Spot, x: Double, y: Double, z: Double, k: MotionWork): Boolean {
        val l = w.route.lines[s.line]; if (l.way[s.i] != Way.PIPE) return false
        l.point(s.i, 0.0, PIPE_R, k.b); val dx = x - k.b.x; val dy = y - k.b.y; val dz = z - k.b.z
        val a = dx * l.tx[s.i] + dy * l.ty[s.i] + dz * l.tz[s.i]
        return dx * dx + dy * dy + dz * dz - a * a < (PIPE_R + 0.4) * (PIPE_R + 0.4)
    }
}
