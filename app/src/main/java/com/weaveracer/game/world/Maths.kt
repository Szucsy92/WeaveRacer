/*
 * Weave Racer - world/Maths.kt
 * Small shared maths of the world package: easing curves, 3-vector helpers on plain doubles, and gradient noise (deterministic, the same on
 * every phone). The world package has no Android and no game imports, so it can be lifted into another project as it is (docs/world.md).
 */
package com.weaveracer.game.world

import kotlin.math.floor
import kotlin.math.sqrt

/** 0 at [a], 1 at [b], smooth in between (a may be greater than b). */
fun ramp(a: Double, b: Double, x: Double): Double {
    if (a == b) return if (x < a) 0.0 else 1.0
    val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}
fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t

/** A point or a direction in space. Mutable, so the inner loops allocate nothing. */
class V3(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0, @JvmField var z: Double = 0.0) {
    fun set(a: Double, b: Double, c: Double): V3 { x = a; y = b; z = c; return this }
    fun set(o: V3): V3 { x = o.x; y = o.y; z = o.z; return this }
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun len() = sqrt(x * x + y * y + z * z)
    /** Unit length; [fallback] (up) when it has no length at all. */
    fun unit(): V3 { val l = len(); if (l > 1e-12) { x /= l; y /= l; z /= l } else { x = 0.0; y = 1.0; z = 0.0 }; return this }
    fun add(o: V3, k: Double): V3 { x += o.x * k; y += o.y * k; z += o.z * k; return this }
    fun scale(k: Double): V3 { x *= k; y *= k; z *= k; return this }
    /** this = a x b */
    fun cross(a: V3, b: V3): V3 { val cx = a.y * b.z - a.z * b.y; val cy = a.z * b.x - a.x * b.z; val cz = a.x * b.y - a.y * b.x; x = cx; y = cy; z = cz; return this }
    /** Takes the part along the unit vector [n] out. */
    fun flatten(n: V3): V3 { val d = dot(n); return add(n, -d) }
    /** Turns it by [angle] about the unit axis [k] (Rodrigues; right-handed). */
    fun turn(k: V3, angle: Double): V3 {
        val c = kotlin.math.cos(angle); val s = kotlin.math.sin(angle)
        val d = dot(k) * (1 - c)
        val cx = k.y * z - k.z * y; val cy = k.z * x - k.x * z; val cz = k.x * y - k.y * x
        return set(x * c + cx * s + k.x * d, y * c + cy * s + k.y * d, z * c + cz * s + k.z * d)
    }
    fun copy() = V3(x, y, z)
    override fun toString() = "(%.2f, %.2f, %.2f)".format(x, y, z)
}

/** Smooth gradient noise on a lattice, about -1..1, and sums of it. */
object Noise {
    fun lattice(x: Int, z: Int, seed: Int): Double {
        var h = x * 374761393 + z * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff) / 1073741823.5 - 1.0
    }
    fun value(x: Double, z: Double, seed: Int): Double {
        val fx = floor(x); val fz = floor(z)
        val ix = fx.toInt(); val iz = fz.toInt()
        val tx = x - fx; val tz = z - fz
        val u = tx * tx * tx * (tx * (tx * 6 - 15) + 10); val v = tz * tz * tz * (tz * (tz * 6 - 15) + 10)
        fun g(ax: Int, az: Int, dx: Double, dz: Double): Double { val h = lattice(ax, az, seed) * Math.PI; return kotlin.math.cos(h) * dx + kotlin.math.sin(h) * dz }
        val a = g(ix, iz, tx, tz); val b = g(ix + 1, iz, tx - 1, tz); val c = g(ix, iz + 1, tx, tz - 1); val d = g(ix + 1, iz + 1, tx - 1, tz - 1)
        return (a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v) * 1.45
    }
    /** [octaves] layers, each half as strong and twice as fine, turned against each other so the lattice does not show; about -1..1. */
    fun fbm(x: Double, z: Double, seed: Int, octaves: Int): Double {
        var px = x; var pz = z; var amp = 0.5; var s = 0.0; var sum = 0.0
        for (i in 0 until octaves) {
            s += amp * value(px, pz, seed + i * 101); sum += amp
            val nx = px * 1.62 - pz * 1.18 + 13.7; pz = px * 1.18 + pz * 1.62 + 7.3; px = nx
            amp *= 0.5
        }
        return s / sum
    }
    /** Sharp crests and round valleys (mountain ridges), 0..1. */
    fun ridged(x: Double, z: Double, seed: Int, octaves: Int): Double {
        var px = x; var pz = z; var amp = 0.5; var s = 0.0; var sum = 0.0; var w = 1.0
        for (i in 0 until octaves) {
            val r = 1 - kotlin.math.abs(value(px, pz, seed + i * 101)); val v = r * r * w
            s += amp * v; sum += amp; w = v.coerceIn(0.0, 1.0)
            val nx = px * 1.62 - pz * 1.18 + 13.7; pz = px * 1.18 + pz * 1.62 + 7.3; px = nx
            amp *= 0.5
        }
        return s / sum
    }
    /** 0..1, a fixed random number for an integer key. */
    fun dice(a: Int, b: Int, salt: Int) = (lattice(a, b, salt * 7919 + 17) + 1) / 2
}
