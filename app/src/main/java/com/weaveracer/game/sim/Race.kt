/*
 * Weave Racer - sim/Race.kt
 * The race: twin-engine hover pods on a closed course through the misty forest. The course is a smooth closed curve with a corridor cleared
 * of trees; a pod has thrust, a top speed, grip (it drifts in hard turns and loses speed doing it), boost pads; the player's pod crashes
 * into trunks (it bounces off and loses most of its speed, the race goes on). Up to seven rivals share the course: computer pods (AI, driven
 * here) and other players' pods (REMOTE, placed from the network, see RemoteTrack). Grid, countdown, laps, lap times, standings.
 * Pure Kotlin: no Android, tested on the JVM (RaceTest, RivalsTest).
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

const val RACE_LAPS = 3
const val RACE_COUNTDOWN = 3.0      // (s) 3, 2, 1, go: the pod hums and waits
const val RACE_HALF_WIDTH = 22.5    // (m) half the course's width (three times the first 7.5): the forest and the ramps stand on it too; the rock and the water do not (1.7.3: off the whole course), and the start stretch is kept open
const val RACE_EDGE = RACE_HALF_WIDTH - 0.9   // (m) where the edge glow runs, off the middle line
const val RACE_GLOW_ALPHA = 0.55    // (0..1) brightness of the edge glow's sprites (1.7.1: was .16, far too faint)
const val RACE_GLOW_GAP = 2.4       // (m) between two sprites of the edge glow along the course (close enough to run into one strip)
const val RACE_ACCEL = 11.0         // (m/s2) thrust at a standstill, once the pedal has been down a while; it falls off towards the top speed
const val RACE_ACCEL_BASE = 4.0     // (m/s2) the thrust at the first touch of the pedal: gentle, like Woodland's pace...
const val RACE_THRUST_RAMP = 2.5    // (s) ...growing to RACE_ACCEL while the pedal is held down (the acceleration is dynamic)
const val RACE_BRAKE = 26.0         // (m/s2) the brake (the left side of the screen)
// The computer pods' living line (1.4.0), after the Follow orb of Woodland (its constants, FOLLOW_*, are reused; these only scale them to a pod at 40 m/s on a wide course)
const val AI_WISH_TO_HEADING = 0.30 // (s) the route's turning wish (rad/s, as the Follow orb's) becomes a bias on the heading it aims at (rad): wish x this
const val AI_EPI_SCALE = 0.55       // the turn episodes (a turn off the line and back by as much) are this share of the Follow orb's size
const val AI_SLEW_OPEN = 2.0        // (1/s) in the open the steering changes at most this fast (the Follow orb's turn acceleration, FOLLOW_TURN_ACCEL, in steering units): arcs start and end gently
const val AI_SLEW_BLOCKED = 6.0     // ... and this fast when a trunk or rock is close ahead (a dodge may not be late)
const val AI_EDGE_FROM = 11.0       // (m) from the middle line on, the winding fades out (full at 18 m): it never winds into the verge
const val RACE_CRUISE_ACCEL = 6.0   // (m/s2) with no pedal the pod runs on by itself, up to the Woodland pace (see [raceCruise]) when it is below it: this is how fast it gets there from a standstill or after a brake. Above the pace it keeps whatever speed it has
// (1.9.1: no coast: with no pedal the speed reached is KEPT. Only the brake takes it down, and only as far as the brake takes it; below the Woodland pace the pod runs on by itself again.)
const val RACE_BRAKE_SOFT = 14.0    // (m/s2) the player's brake: gentle, the pod can be accelerated back at once...
const val RACE_BRAKE_FLOOR = 0.5    // ...and it never brakes under this share of the Woodland pace (it does not stop)
const val RACE_TURN = FREEROAM_TURN // (rad/s) how fast the pod turns at full steering: the runner's own (1.6.0; it was 1.35 with a drift on top)
const val RACE_AIR_TURN = 1.0       // the share of it in the air (1.9.6: all of it, a jump is steered like the ground; it was 0.8, and 0.45 before)
const val RACE_GRIP = 2.6           // (1/s) (old: the air's grip, see RACE_AIR_GRIP)
const val RACE_AIR_GRIP = 7.0       // (1/s) 1.9.6: in the AIR the way the pod goes swings round to where it points at this rate, with its speed kept (it was RACE_GRIP * 0.1: a jump flew straight on whatever the steering did)
const val RACE_AIR_THRUST = 0.7     // 1.9.6: the share of the thrust the engines still give in the air (it was 0.3)
const val RACE_AIR_BRAKE = 0.6      // ... and of the brake (it was 0.2)
const val POD_RADIUS = 0.9          // (m) the pod is one sphere for trunks and rock: the orb is drawn 0.85 m in radius (RIVAL_ORB_SIZE), plus its glass. Nothing sticks out of it (since 1.3.1 the old engines 4.2 m ahead are gone)
const val POD_ROCK_MARGIN = 0.1     // (m) the rock and the glass keep the sphere's middle this much further than its radius
const val TREE_GLIDE_TIME = 0.8     // (s) after a touch of a trunk the pod's way (its velocity) is allowed to differ from where it points, and swings back to it at TREE_GLIDE_GRIP, with the speed kept (1.9.1: the Woodland bounce: nothing is lost)
const val TREE_GLIDE_GRIP = 8.0     // (1/s) how fast the way swings round to where the nose points during that glide (exp(-k t))
const val WALL_GUIDE = 6.0          // (1/s) a wall (a trunk, a hill's flank, a canyon wall, the glass) guides the pod (1.7.0): while it touches one the nose swings along it at this rate, and nothing is thrown back
const val TREE_FX_MIN = 2.5         // (m/s) from this closing speed on, a touch between pods glitches both orbs and kicks the lens (as a catch does in Woodland)
const val TREE_GLITCH_MIN = 8.0     // (m/s) from this speed into a trunk on, the touch glitches the orb and kicks the lens (it was 2.5 for the trunks, then 4: every brush fired it)
const val TREE_CRASH = 14.0         // (m/s) into a trunk: a hard hit that counts as a crash (camera kick only: it costs no speed)
const val ROCK_KICK = 10.0          // (m/s) into rock or glass: the camera kicks and it counts as a crash (no speed is lost: the pod slides on)
const val RACE_CRASH_COOL = 0.45    // (s) a second crash cannot count sooner
const val RACE_PAD_LEN = 12.0       // (m) a boost pad's length along the course
const val RACE_PAD_HALF = 6.5       // (m) and half its width (the course is three times as wide)
const val RACE_TURBO = 1.32         // the boost: top speed and thrust x this...
const val RACE_TURBO_TIME = 2.4     // (s) ...for this long
const val RACE_FINISH_COAST = 3.0   // (s) after the line the pod coasts, then the result
const val POD_CONTACT = 1.9         // (m) two pods touch when their orbs are this near (an orb is 0.85 m in radius, plus its glass)
const val POD_BUMP_BOUNCE = 0.3     // the share of the closing speed that bounces back
const val POD_BUMP_HARD = 4.0       // (m/s) from this closing speed on a touch is a hit: the catch slide, the lens kick, the loss of speed
const val POD_BUMP_COOL = 0.6       // (s) a pair can hit each other again only after this
const val POD_BUMP_VERT = 1.6       // (m) pods that far apart in height fly over each other
const val POD_LOSS_RAM = 0.06       // the share of its speed the pod that rams loses in a full hit...
const val POD_LOSS_HIT = 0.24       // ...and the pod that is rammed (a pod in between loses a share in between)
const val POD_HURT_TIME = 1.2       // (s) the pod that was rammed hurts for this long (at the hardest hit): its top speed is down by...
const val POD_HURT_TOP = 0.90       // ...this share
const val POD_GRAVITY = 20.0        // (m/s2) a little more than the world's: a pod's flight off a ramp is short and lively

/**
 * The race camera (a setting, 1.9.2). [back] m behind the orb, [up] m over its ground, and the eye looks at [look] m over the ground ahead.
 * WOODLAND: the runner's own eye, in the orb (it is not drawn then). NEAR: the orb just ahead of the eye, from higher up. CHASE: the chase camera, higher than 1.2.0's (1.9.3).
 * The fog is pushed out by the camera's real distance plus a little more in every view (GameRenderer.racePush), so it is further than Woodland's in all.
 */
enum class CameraView(val back: Double, val up: Double, val look: Double) {
    WOODLAND(0.0, 1.6, 1.6), NEAR(3.2, 3.8, 0.0), CHASE(6.5, 5.5, 1.0)   // (1.9.3: Close and Far sit higher, so the view reaches over the orb and what is before it; the eye looks down more to keep the orb in the picture)
}

/** The pod's top speed by difficulty (m/s): ~122, ~137 and ~151 km/h, at a metre over the forest floor between the trunks. */
fun raceTop(d: Difficulty) = when (d) { Difficulty.EASY -> 37.4; Difficulty.NORMAL -> 41.8; Difficulty.HARD -> 46.2 }   // 1.9.1: 10 % over the old 34 / 38 / 42

/**
 * The course in play (1.8.0: one of [Courses], chosen at random for each game, see [select]): its middle line sampled evenly (1600 samples,
 * about a metre apart), what stands on it ([course]) and the boost pads. Positions along it are kept as arc length (m from the start
 * line); [nearest] finds the nearest sample, near a hint first (the pod's last one), else by a coarse grid. The arrays are filled in place
 * when a course is selected: everything else reads them as they are now.
 */
object RaceTrack {
    private const val N = Courses.SAMPLES
    const val GRID = 24.0
    val xs = DoubleArray(N); val zs = DoubleArray(N); val along = DoubleArray(N + 1)
    /** The unit direction of travel at each sample. */
    val dxs = DoubleArray(N); val dzs = DoubleArray(N)
    /** How far from the line the edge glow runs at each sample (m; narrower in a tunnel, a canyon, a tube). */
    val edge = DoubleArray(N)
    var length = 1.0
        private set
    /** The boost pads: their middles, as arc lengths along the course. */
    var pads = DoubleArray(0)
        private set
    /** The course in play: its elements, and its number among [Courses.specs]. */
    var course: Course = Courses.build(0)
        private set
    var index = 0
        private set
    /** The name of the course in play. */
    val name: String get() = course.name
    /** Counts the courses selected (renderers rebuild what they hold of the old one when it changes). */
    @Volatile var epoch = 0
        private set
    private val grid = HashMap<Long, IntArray>()
    private var startSamples = IntArray(0)

    init { select(0) }

    /** Plays course [i] (0 until [Courses.count]): the samples, the grid, the pads and the world's cells are all made over. */
    @Synchronized fun select(i: Int) {
        val k = i.coerceIn(0, Courses.count - 1)
        if (k == index && epoch > 0) return   // (already the one in play: nothing to make over)
        val c = Courses.build(k)
        course = c; index = k
        for (j in 0 until N) { xs[j] = c.xs[j]; zs[j] = c.zs[j]; dxs[j] = c.dxs[j]; dzs[j] = c.dzs[j]; edge[j] = c.edge[j] }
        var acc = 0.0
        for (j in 0 until N) {
            along[j] = acc
            val nx = (j + 1) % N
            acc += hypot(xs[nx] - xs[j], zs[nx] - zs[j])
        }
        along[N] = acc
        length = acc
        pads = c.pads
        val cells = HashMap<Long, MutableList<Int>>()
        for (j in 0 until N) {
            val gx = floor(xs[j] / GRID).toInt(); val gz = floor(zs[j] / GRID).toInt()
            cells.getOrPut(key(gx, gz)) { ArrayList() }.add(j)
        }
        grid.clear()
        for ((key, v) in cells) grid[key] = v.toIntArray()
        val a0 = indexAt(length - 90.0); val b0 = indexAt(60.0)
        val cnt = ((b0 - a0) % N + N) % N
        startSamples = IntArray(cnt + 1) { (a0 + it) % N }
        World.courseChanged()
        epoch++
    }

    private fun key(gx: Int, gz: Int) = (gx.toLong() shl 32) xor (gz.toLong() and 0xffffffffL)
    val size get() = N

    /** Whether (x, z) is within [reach] m of the start stretch: the world keeps its features, and the forest its trees, off it. */
    fun nearStart(x: Double, z: Double, reach: Double): Boolean {
        if (hypot(x - xs[0], z - zs[0]) > reach + 150.0) return false
        val r2 = reach * reach
        for (i in startSamples) { val dx = xs[i] - x; val dz = zs[i] - z; if (dx * dx + dz * dz < r2) return true }
        return false
    }

    /**
     * Whether (x, z) is within [reach] m of the course's middle line ANYWHERE along it (1.7.3; [nearStart] is only the start stretch): the
     * world keeps its rock and water (ridges, canyons, lakes) off the whole course, so nothing it leads into stops the pod.
     */
    fun nearCourse(x: Double, z: Double, reach: Double): Boolean {
        val gx = floor(x / GRID).toInt(); val gz = floor(z / GRID).toInt()
        val n = ceil(reach / GRID).toInt()
        val r2 = reach * reach
        for (i in -n..n) for (j in -n..n) {
            val list = grid[key(gx + i, gz + j)] ?: continue
            for (k in list) { val dx = xs[k] - x; val dz = zs[k] - z; if (dx * dx + dz * dz < r2) return true }
        }
        return false
    }

    /** The heading (the game's convention: 0 looks down -z, it grows turning left) of the way along the course at sample [i]. */
    fun headingAt(i: Int) = atan2(-dxs[i], -dzs[i])

    /** The nearest sample to (x, z), searched from [hint] (+-60 samples) when it is given, else over the grid round the point. */
    fun nearest(x: Double, z: Double, hint: Int = -1): Int {
        var best = -1; var bd = Double.MAX_VALUE
        if (hint >= 0) {
            for (k in -60..60) {
                val i = ((hint + k) % N + N) % N
                val d = (xs[i] - x) * (xs[i] - x) + (zs[i] - z) * (zs[i] - z)
                if (d < bd) { bd = d; best = i }
            }
            if (bd < 40.0 * 40.0) return best
        }
        val gx = floor(x / GRID).toInt(); val gz = floor(z / GRID).toInt()
        for (r in 0..40) {
            for (i in -r..r) for (j in -r..r) {
                if (max(abs(i), abs(j)) != r) continue
                val list = grid[key(gx + i, gz + j)] ?: continue
                for (n in list) {
                    val d = (xs[n] - x) * (xs[n] - x) + (zs[n] - z) * (zs[n] - z)
                    if (d < bd) { bd = d; best = n }
                }
            }
            if (best >= 0 && sqrt(bd) < (r - 1) * GRID) break
        }
        return if (best >= 0) best else 0
    }

    /** How far (x, z) is from the course's middle line (m), for anything within [reach] of it; farther points give [reach] or more. */
    fun distance(x: Double, z: Double, reach: Double = 30.0): Double {
        val gx = floor(x / GRID).toInt(); val gz = floor(z / GRID).toInt()
        val r = (reach / GRID).toInt() + 1
        var bd = Double.MAX_VALUE
        for (i in -r..r) for (j in -r..r) {
            val list = grid[key(gx + i, gz + j)] ?: continue
            for (n in list) {
                val d = (xs[n] - x) * (xs[n] - x) + (zs[n] - z) * (zs[n] - z)
                if (d < bd) bd = d
            }
        }
        return if (bd == Double.MAX_VALUE) reach + 1 else sqrt(bd)
    }

    /** Signed sideways offset of (x, z) from the middle line at sample [i]: > 0 to the right of the way of travel. */
    fun lateral(x: Double, z: Double, i: Int): Double {
        // right of the direction (dx, dz) is (-dz, dx) in this world (x right, z towards the viewer at heading 0)
        return (x - xs[i]) * -dzs[i] + (z - zs[i]) * dxs[i]
    }

    /** The sample at arc length [s] (m, wrapped round the course). */
    fun indexAt(s: Double): Int {
        val w = ((s % length) + length) % length
        var lo = 0; var hi = N - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (along[m] <= w) lo = m else hi = m - 1 }
        return lo
    }

    /** The tightest radius of the middle line (m), over a few samples (the course's hardest corner). */
    fun tightestRadius(): Double {
        var least = Double.MAX_VALUE
        val step = 6
        for (i in 0 until N) {
            val a = (i + N - step) % N; val b = (i + step) % N
            val h1 = atan2(dxs[a], dzs[a]); val h2 = atan2(dxs[b], dzs[b])
            var d = h2 - h1; while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
            val arc = along[(i + step) % N].let { if ((i + step) >= N) it + length else it } - along[a].let { if (i - step < 0) it - length else it }
            if (abs(d) > 1e-6) least = min(least, arc / abs(d))
        }
        return least
    }
}

/** The state of one pod's race (the player's in [Simulation.race], a rival's in its own). */
class RaceState {
    var vx = 0.0; var vz = 0.0             // the pod's velocity (m/s): it can point elsewhere than the pod (a drift)
    var countdown = RACE_COUNTDOWN         // > 0 before the start (the player's; the rivals start with it)
    var time = 0.0                         // (s) since the start
    var lap = 0                            // laps done
    var lapStart = 0.0                     // time at the start of this lap
    var lastLap = -1.0; var bestLap = -1.0
    var finished = false; var finishTime = -1.0; var coast = 0.0
    var index = 0                          // the nearest course sample (a search hint)
    var halfway = false                    // this lap has been past the far side (no lap counts from reversing over the line)
    var crossed = false                    // over the line once (from the grid)
    var turbo = 0.0                        // (s) left of a boost
    var lastPad = -1
    var crashes = 0; var crashCool = 0.0
    var lastCrash = -99.0                  // time of the last crash (for the camera, the sound, the haptics)
    var glide = 0.0                         // (s) left of the glide after a touch of a trunk: the way may differ from the nose, the speed is kept (see podPhysics)
    var steerNow = 0.0                     // the steering of the last substep (-1..1, + = right): a wall hit dead-on is slid along on that side
    var slip = 0.0                         // the sideways speed right now (m/s): the drift's strength, for the sound and the camera
    var onPad = false
    var driveT = 0.0                       // (s) the accelerator has been held down without a break (the thrust grows with it; a computer pod has it at full)
    var hurt = 0.0                         // (s) left of the hurt of a hit from another pod: the top speed is down meanwhile (see podBumps)
    // the height (0.3.0): the pod's floor height, its vertical speed, the ground under it a substep ago (its rate launches it off a
    // ramp's lip), how long it has been in the air, the moment and strength of its last landing, and whether it is in a lake's tube
    var y = 0.0; var vy = 0.0; var groundPrev = 0.0; var air = 0.0
    var landAt = -99.0; var landV = 0.0
    var bounceAt = -99.0; var bounceK = 0.0   // the last roll back off a wall (the lens effect reads it)
    var inTube = false
    /** (2.2.0) Rolling in a lake's glass tube (see [Tube]): whether it is, the angle round the pipe (0 floor, pi roof, + to the right), the nose's angle off the way, the speed, the way (+1 with the course). */
    var stuckX = 0.0; var stuckZ = 0.0; var stuckAt = 0.0; var slowX = 0.0; var slowZ = 0.0; var slowAt = 0.0; var exitRoll = 0.0; var tubeU = 0.0; var tubeLake: Lake? = null; var tubeOn = false; var tubeTh = 0.0; var tubeAl = 0.0; var tubeV = 0.0; var tubeDir = 1.0
    /** (s) left of the splash of a waterfall it went through (the screen blurs with it). */
    var splash = 0.0

    val speed get() = hypot(vx, vz)
    fun reset() {
        vx = 0.0; vz = 0.0; countdown = RACE_COUNTDOWN; time = 0.0; lap = 0; lapStart = 0.0; lastLap = -1.0; bestLap = -1.0
        finished = false; finishTime = -1.0; coast = 0.0; index = 0; halfway = false; crossed = false; turbo = 0.0; lastPad = -1
        crashes = 0; crashCool = 0.0; lastCrash = -99.0; slip = 0.0; onPad = false; hurt = 0.0; driveT = 0.0; glide = 0.0
        y = 0.0; vy = 0.0; groundPrev = 0.0; air = 0.0; landAt = -99.0; landV = 0.0; inTube = false; splash = 0.0
        tubeOn = false; tubeTh = 0.0; tubeAl = 0.0; tubeV = 0.0; tubeDir = 1.0
    }

    /** On the ground at (x, z): the height and the ground's memory set there (at a placement, nothing launches or drops it). */
    fun settle(x: Double, z: Double) { inTube = false; tubeOn = false; y = World.surface(x, z, false); groundPrev = y; vy = 0.0; air = 0.0 }

    /**
     * How far round the race this pod is (m from the start line, laps included): before its first time over the line (on the grid) it is
     * the little way still to go to it, negative. Two pods compare by this; a finished pod by its finish time.
     */
    fun progress(): Double {
        val at = RaceTrack.along[index]
        return if (!crossed) (if (at > RaceTrack.length / 2) at - RaceTrack.length else at) else lap * RaceTrack.length + at
    }
}

/** A pod on the course: where it is, which way it points, and its race. The player's is the [Simulation] itself; a rival is a [Rival]. */
interface PodBody {
    var x: Double
    var z: Double
    var heading: Double
    val race: RaceState
}

/** How many colours an orb can have (the player's choice, sent to the others in a race with friends; see ui.OrbChoice). */
const val ORB_COLOURS = 5

enum class RivalKind { AI, REMOTE }

/**
 * Who races besides the player: an id (a remote player's device id, or "ai1".."ai7"), a name, the place on the grid ([slot], 0 = the
 * front left), the colour of its orb ([colour], 0 until [ORB_COLOURS]) and, for a computer pod, how good it is
 * ([skill], 0..1: its top speed share and how cleanly it takes the corners).
 */
data class RivalSpec(val id: String, val name: String, val kind: RivalKind, val slot: Int, val colour: Int, val skill: Double = 0.8)

private fun ease01(u: Double): Double { val c = u.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }

/**
 * The living line of a computer pod: the Follow orb's way of moving, taken from Woodland and bent to a race. Like the orb it has
 *  - a route: three characters (followCurve: winding, weaving, wide slow arcs), each a sum of slow waves, crossfaded into another every 5-11 s, never the same twice in a row;
 *  - a sway on top of it, always present, and a quick small weave, so it is never dead straight; all of it low-passed, no sharp wish;
 *  - turn episodes: now and then, in the open, it turns off its line by a little and turns back by exactly as much; after a long straight, a bigger swing;
 *  - a pace that breathes: slow waves of speed that never add up to much;
 *  - a steering that changes only so fast (the arcs start and end gently).
 * What differs from the orb: it is not led by a runner but by the course, so all of this is a bias on the heading it aims at (it is still kept on the course by
 * the line it follows and clear of the trunks by its look-ahead, aiPlan), and every pod has its own seed, phases and liveliness, so no two move alike.
 */
class AiLife(private val seed: Int) {
    private val key = seed and 0xffff
    private var plan = (hash(key, 12, 502) * FOLLOW_PLANS).toInt().coerceAtMost(FOLLOW_PLANS - 1)
    private var phase = hash(key, 11, 501) * 2 * PI
    private var planB = 0; private var phaseB = 0.0; private var blendT = -1.0; private var seg = 0
    private var nextSwitch = FOLLOW_SWITCH_MIN + hash(key, 13, 503) * FOLLOW_SWITCH_SPAN
    /** How lively this pod is (0.8 .. 1.2 of the pattern): the winding and the episodes are scaled by it. */
    val liveliness = 0.8 + 0.4 * hash(key, 14, 504)
    private val paceA = hash(key, 15, 505) * 2 * PI
    private val paceB = hash(key, 16, 506) * 2 * PI
    private var planF = 0.0
    private var age = 0.0
    private var epiState = 0; private var epiOff = 0.0; private var epiGoal = 0.0; private var epiRate = 0.0; private var epiHold = 0.0
    private var epiN = 0; private var epiClock = FOLLOW_EPI_PAUSE * 2 + hash(key, 17, 507) * FOLLOW_EPI_PAUSE_SPAN; private var epiBig = false
    private var straightT = 0.0
    /** The steering as it is after the slew limit (-1..1). */
    var steer = 0.0

    /** The pace's breathing: about +-6 % in slow waves (the Follow orb's `live` and its rhythm), each pod on its own phase. */
    fun pace(t: Double) = 1.0 + 0.04 * sin(0.53 * t + paceA) + 0.02 * sin(1.31 * t + paceB) + 0.02 * sin(FOLLOW_RHYTHM_W * 0.5 * t + 1.7 * paceA)

    /**
     * The bias (rad) on the heading the pod aims at, for the frame: [t] its race time, [free] how far the way ahead was free last frame (m), [edge] 1 in the
     * middle of the course down to 0 at its verge.
     */
    fun bias(dt: Double, t: Double, free: Double, edge: Double): Double {
        age += dt
        if (blendT < 0.0 && t >= nextSwitch) {
            seg++
            planB = (plan + 1 + (hash(seg, key, 4711) * (FOLLOW_PLANS - 1)).toInt().coerceAtMost(FOLLOW_PLANS - 2)) % FOLLOW_PLANS
            phaseB = hash(seg, key, 9173) * 2 * PI
            blendT = 0.0
        }
        var mix = 0.0
        if (blendT >= 0.0) {
            blendT += dt
            mix = ease01(blendT / FOLLOW_BLEND)
            if (blendT >= FOLLOW_BLEND) {
                plan = planB; phase = phaseB; blendT = -1.0; mix = 0.0
                nextSwitch = t + FOLLOW_SWITCH_MIN + hash(seg, key, 3319) * FOLLOW_SWITCH_SPAN
            }
        }
        val route = (1.0 - mix) * followCurve(plan, t, phase) + (if (mix > 0.0) mix * followCurve(planB, t, phaseB) else 0.0)
        val mood = 1.0 + 0.2 * sin(0.13 * t + phase) + 0.1 * sin(0.37 * t + 2.0 * phase)
        val ramp = ease01((age - 1.0) / 8.0)    // calm at the start, the winding comes with the pace
        val open = 0.6 + 0.4 * ease01((free - 6.0) / 20.0)
        val wish = (route * mood * FOLLOW_ROUTE_GAIN + 0.05 * sin(2.3 * t + phase * 2.1) + 0.03 * sin(3.9 * t + phase)) * ramp * open
        val sway = FOLLOW_SWAY * (0.6 * sin(FOLLOW_SWAY_W * t + phase * 3.1) + 0.4 * sin(1.9 * FOLLOW_SWAY_W * t + phase * 1.7 + 1.3)) *
            ease01((free - 8.0) / 12.0) * ramp * 0.8
        planF += (wish + sway - planF) * min(1.0, dt * FOLLOW_PLAN_EASE)
        // the turn episode: off the line by a little, a short hold, back by exactly as much (a big swing after a long straight)
        epiClock -= dt
        when (epiState) {
            0 -> if (epiClock <= 0.0 && ramp > 0.9 && free > FOLLOW_EPI_FREE) {
                epiN++
                epiBig = straightT > FOLLOW_BIG_AFTER && free > FOLLOW_BIG_FREE
                val size = (if (epiBig) FOLLOW_BIG_MIN + hash(epiN, key, 6101) * FOLLOW_BIG_SPAN else FOLLOW_EPI_MIN + hash(epiN, key, 6102) * FOLLOW_EPI_SPAN) * AI_EPI_SCALE
                epiGoal = (if (hash(epiN, key, 6103) < 0.5) -1.0 else 1.0) * size
                epiRate = if (epiBig) FOLLOW_BIG_RATE else FOLLOW_EPI_RATE
                epiState = 1
            }
            1 -> {
                val step = epiRate * dt
                if (abs(epiGoal - epiOff) <= step) { epiOff = epiGoal; epiState = 2; epiHold = if (epiBig) FOLLOW_BIG_HOLD_MIN + hash(epiN, key, 6104) * FOLLOW_BIG_HOLD_SPAN else 0.15 }
                else epiOff += if (epiGoal > epiOff) step else -step
                if (free < FOLLOW_EPI_FREE * 0.6) epiState = 3
            }
            2 -> { epiHold -= dt; if (epiHold <= 0.0 || free < FOLLOW_EPI_FREE * 0.6) epiState = 3 }
            else -> {
                val step = epiRate * dt
                if (abs(epiOff) <= step) {
                    epiOff = 0.0; epiState = 0
                    epiClock = (if (epiBig) FOLLOW_BIG_PAUSE + hash(epiN, key, 6105) * FOLLOW_BIG_PAUSE_SPAN else FOLLOW_EPI_PAUSE + hash(epiN, key, 6106) * FOLLOW_EPI_PAUSE_SPAN)
                    if (epiBig) straightT = 0.0
                } else epiOff += if (epiOff > 0) -step else step
            }
        }
        return (planF * AI_WISH_TO_HEADING + epiOff) * liveliness * edge
    }

    /** The steering the plan wants, [raw] (-1..1), as it goes out: it changes only so fast ([slew] per second). Also keeps the count of how long it has been straight. */
    fun slewed(raw: Double, dt: Double, blocked: Boolean): Double {
        val slew = if (blocked) AI_SLEW_BLOCKED else AI_SLEW_OPEN
        steer += (raw - steer).coerceIn(-slew * dt, slew * dt)
        if (abs(steer) < 0.12 && epiState == 0) straightT += dt else if (abs(steer) >= 0.12) straightT = 0.0
        return steer
    }

    /** How far the way ahead was free in the last plan (m): the bias reads it next frame. */
    var free = 60.0
}

/** A rival pod. A computer one is driven by [stepRace] (it follows its own line, no trunks); a remote one is placed by [applyRemote]. */
class Rival(val spec: RivalSpec) : PodBody {
    override var x = 0.0; override var z = 0.0; override var heading = 0.0
    override val race = RaceState().also { it.driveT = 99.0 }   // (a computer pod always has its full thrust)
    /** Its line across the course (m right of the middle), drifting slowly: the computer pods do not all drive in single file. */
    var lane = 0.0
    /** A remote pod: its last known turbo, and when the network last heard of it (s of race time; < 0 never). */
    var turboOn = false
    var heardAt = -1.0
    /** A remote pod that left the race (or was not heard of for long): it stays where it was and counts last. */
    var out = false
    /** Seconds since it was hit by the player's pod (the catch slide of its orb, see [podSlide]; < 0 not hit) and the moment (s of the race) of the last hit between us. */
    var caughtT = -1.0
    var bumpAt = -99.0
    /** A computer pod's weave: the trunks near it (collected once a frame), the steering and the pedal its plan gives (see [aiPlan]). */
    val near = ArrayList<Tree>(48)
    var aiSteer = 0.0
    var aiDrive = 1.0
    /** Its living line and pace (see [AiLife]): its own seed, so no two pods move alike. */
    val life = AiLife(spec.id.hashCode())
    val id get() = spec.id
    val name get() = spec.name
}

/** The grid: slot 0 and 1 side by side 12 m behind the line, 2 and 3 a row further back (12 m), and so on; left, right, left, right. */
fun gridSpot(slot: Int): Triple<Double, Double, Double> {
    val back = 12.0 + (slot / 2) * 12.0
    val lat = if (slot % 2 == 0) -2.8 else 2.8
    val i = RaceTrack.indexAt(RaceTrack.length - back)
    val rx = -RaceTrack.dzs[i]; val rz = RaceTrack.dxs[i]
    return Triple(RaceTrack.xs[i] + rx * lat, RaceTrack.zs[i] + rz * lat, RaceTrack.headingAt(i))
}

/** The free ride's start: side by side in pairs near the world's origin (open ground), pointing north (-z). */
fun rideSpot(slot: Int): Triple<Double, Double, Double> = Triple(if (slot % 2 == 0) -3.0 else 3.0, (slot / 2) * 12.0, 0.0)

/**
 * Puts the player's pod and the rivals ([Simulation.raceField]) on the grid (the course's, or the free ride's start), pointing the way
 * to go; the player at [Simulation.raceSlot]. The free ride has no countdown alone (with friends it has: they start together).
 */
fun placeOnGrid(s: Simulation) {
    val ride = s.mode == GameMode.RIDE
    if (!ride) RaceTrack.select(s.trackId)   // (1.8.0: the course of this race: picked at random by the engine, or the host's)
    World.useCourse(!ride)
    val spot = { slot: Int -> if (ride) rideSpot(slot) else gridSpot(slot) }
    val (x, z, h) = spot(s.raceSlot)
    s.x = x; s.z = z; s.heading = h
    s.race.reset()
    s.race.index = RaceTrack.nearest(x, z)
    s.race.settle(x, z)
    if (ride && s.raceField.isEmpty()) s.race.countdown = 0.0
    s.rivals.clear()
    for (spec in s.raceField) {
        val r = Rival(spec)
        val (rx, rz, rh) = spot(spec.slot)
        r.x = rx; r.z = rz; r.heading = rh
        r.race.index = RaceTrack.nearest(rx, rz)
        r.race.settle(rx, rz)
        r.lane = if (spec.slot % 2 == 0) -2.0 else 2.0
        s.rivals += r
    }
}

/** A field of [n] computer pods (1..7) behind the player (slot 0): a spread of skill round the difficulty, all different colours. */
fun aiField(n: Int, d: Difficulty, avoid: Int = -1): List<RivalSpec> {
    // the orbs' colours: the player's own one is left out, so the computer orbs are never mistaken for it
    val free = (0 until ORB_COLOURS).filter { it != avoid }
    val names = listOf("Vex", "Orla", "Brann", "Ishu", "Kade", "Nimra", "Talo")
    val base = when (d) { Difficulty.EASY -> 0.62; Difficulty.NORMAL -> 0.74; Difficulty.HARD -> 0.86 }
    return (1..n.coerceIn(1, 7)).map { k ->
        val skill = (base + (if (k % 2 == 0) -0.06 else 0.06) * ((k + 1) / 2) / 2.0).coerceIn(0.4, 1.0)
        RivalSpec("ai$k", names[k - 1], RivalKind.AI, slot = k, colour = free[(k - 1) % free.size], skill = skill)
    }
}

/** Whether a tree is kept in the Race mode: all of them, the course is forest too, except on the start stretch (the grid and the way to the line stay open). */
fun raceKeeps(t: Tree) = !RaceTrack.nearStart(t.x, t.z, RACE_HALF_WIDTH + 2.0)

/** The pace the player's pod runs at with no pedal: Woodland's own (the difficulty's start speed, rising with the distance to its top pace: [levelOf]). The accelerator comes on top of it. */
fun raceCruise(s: Simulation): Double {
    val lv = levelOf(s.difficulty)
    return min(lv.maxSpeed, lv.startSpeed + s.distance / lv.accel)
}

/** One frame of the race ([dt] already scaled), substepped at 240 Hz: the pod is fast and the trunks are thin. The computer pods move too. */
fun stepRace(s: Simulation, steering: Double, dt: Double) {
    val r = s.race
    if (r.countdown > 0) {
        r.countdown -= dt
        if (r.countdown > 0) return
        r.countdown = 0.0
    }
    val count = max(1, kotlin.math.ceil(dt * 240).toInt())
    val sub = dt / count
    val top = raceTop(s.difficulty)
    tick(r, dt)
    val ride = s.mode == GameMode.RIDE
    // the pedals: the pod runs on by itself at the Woodland pace (raceCruise); the right side of the screen accelerates on top of that (the thrust grows while it is held), the left brakes gently
    val drive = if (s.brake) -1.0 else if (s.throttle) 1.0 else 0.0
    r.driveT = if (drive > 0.0) r.driveT + dt else 0.0
    for (n in 0 until count) {
        val steer = if (r.finished) autoSteer(s) * 0.6 else steering
        podPhysics(s, steer, sub, top, drive, raceCruise(s))
        val hit = podWorld(s, sub, s.elapsed)
        if (hit > ROCK_KICK && r.crashCool <= 0) crashed(s, 1)
        s.distance += r.speed * sub
        podCrash(s, sub)
        podBumps(s)
    }
    unstick(s, ride, raceCruise(s))
    for (rv in s.rivals) if (rv.caughtT >= 0.0) { rv.caughtT += dt; if (rv.caughtT >= FOLLOW_CATCH_FX) rv.caughtT = -1.0 }
    s.stride += r.speed * dt * 0.35   // (the hover's hum and sway run on this)
    if (ride) { r.index = RaceTrack.nearest(s.x, s.z, r.index); return }   // (no course in the free ride: no laps, no pads)
    progress(s, s)
    // the computer pods: their own line, their own pace (they keep clear of the trunks by their line, so they never crash)
    for (rv in s.rivals) {
        if (rv.spec.kind != RivalKind.AI) continue
        val rr = rv.race
        tick(rr, dt)
        val skill = rv.spec.skill
        val rtop = raceTop(s.difficulty) * (0.90 + 0.12 * skill) * rv.life.pace(rr.time)
        // its line wanders across the course, a little different for each (the course is wide); and it weaves between the trunks and the rock on the way
        rv.lane = aiLane(rr.time, rv.spec.slot, skill)
        if (rv.race.inTube) rv.lane = rv.lane.coerceIn(-TUBE_ROOM, TUBE_ROOM)   // (2.2.0: in the glass tube it keeps to the bottom of it)
        if (Cave.active) {
            val cs = RaceTrack.along[rr.index] - Cave.S0
            if (cs > -90 && cs < Cave.LEN) rv.lane = Cave.hill.centre(cs.coerceAtLeast(0.0)) + rv.lane.coerceIn(-4.0, 4.0)
        }
        // the bridges: every third pilot takes the deck (lined up before its foot), the others pass clear of its abutments
        val at = RaceTrack.along[rr.index]
        Bridges.all.firstOrNull { !it.cross && at > it.s - it.len / 2 - 40.0 && at < it.s + it.len / 2 + 5.0 }?.let { br ->
            val side = if (br.off < 0) -1.0 else 1.0
            val clear = abs(br.off) - 15.0
            if (rv.spec.slot % 3 == 0) rv.lane = br.off + br.bow(at - br.s)
            else if (rv.spec.slot % 3 == 1) rv.lane = Routes.all.firstOrNull { it.level == RouteLevel.LOW && it.covers(at) }?.lane?.invoke(at) ?: (clear * side)
            else if (rv.lane * side > clear) rv.lane = clear * side
        }
        val ahead = 22.0 + 10 * skill; val gain = 1.7 + 0.8 * skill
        aiGather(s, rv)
        aiPlan(s, rv, ahead, gain, rv.lane, dt)
        for (n in 0 until count) {
            val steer = if (rr.finished) autoSteer(rv, ahead = ahead, gain = gain, lane = rv.lane) * 0.6 else rv.aiSteer
            podPhysics(rv, steer, sub, rtop, if (rr.finished) 1.0 else rv.aiDrive)
            podWorld(rv, sub, s.elapsed)
            aiTrunks(rv, sub)
        }
        unstick(rv, false, raceCruise(s))
        progress(rv, null)
    }
    rivalBumps(s)
}

/** The clock of one pod's race: it runs until the finish, then the coast after it; the boost and the crash cool-down run down. */
private fun tick(r: RaceState, dt: Double) {
    if (!r.finished) r.time += dt else r.coast += dt
    r.turbo = max(0.0, r.turbo - dt)
    r.crashCool = max(0.0, r.crashCool - dt)
    r.splash = max(0.0, r.splash - dt)
    r.hurt = max(0.0, r.hurt - dt)
    r.glide = max(0.0, r.glide - dt)
}

/** One substep of a pod: steering, thrust towards [top] (x the boost), grip and drift, the move. After the finish it slows. */
fun podPhysics(b: PodBody, steer: Double, sub: Double, top: Double, drive: Double = 1.0, cruise: Double = 0.0) {
    val r = b.race
    r.steerNow = steer
    val turbo = if (r.turbo > 0) RACE_TURBO else 1.0
    val grounded = r.air <= 0.0
    // in the air it still turns (1.9.6: as on the ground) and the engines push a little less (there is nothing to push against)
    val held = r.tubeLake
    val pipe = if (r.tubeOn && held != null) held to r.tubeU else if (r.inTube) World.pipeAt(b.x, b.z) else null   // (2.2.0: in a lake's glass tube the pod rolls round it, see Tube)
    if (pipe != null) { if (!r.tubeOn) Tube.begin(b, pipe.first); Tube.turn(r, steer, sub) }
    else { r.tubeOn = false; b.heading -= steer * RACE_TURN * sub * (if (grounded) 1.0 else RACE_AIR_TURN) }
    val fx = -sin(b.heading); val fz = -cos(b.heading)     // where the pod points
    // the speed along and across where it points
    var along = if (pipe != null) r.tubeV else r.vx * fx + r.vz * fz
    var across = if (pipe != null) 0.0 else r.vx * fz - r.vz * fx
    // thrust: strong from standstill, nothing at the top speed (the boost raises both); coasting after the finish it slows
    val lim = top * turbo * (if (r.hurt > 0) POD_HURT_TOP else 1.0)
    // After a touch of a trunk (the Woodland bounce, 1.9.1) the way the pod goes is the bark's, not its nose's: for a moment all of its speed is one number
    // (the thrust, the brake and the cruise work on that), and at the end of the substep it is split again, the angle between the way and the nose
    // shrinking at TREE_GLIDE_GRIP. So a trunk never takes speed: the pod is turned along the bark, not stopped by it.
    val gliding = grounded && r.glide > 0.0 && !r.finished
    val phi0 = if (gliding) atan2(across, along) else 0.0
    if (gliding) { along = hypot(along, across); across = 0.0 }
    // [drive] 1 = the accelerator (the thrust is gentle at first and grows while it is held), 0 = neither: no thrust and no drag, the speed is kept,
    // -1..0 = the brake. A boost pad's thrust comes whatever the pedal does.
    val u = (r.driveT / RACE_THRUST_RAMP).coerceIn(0.0, 1.0)
    val thrust = if (r.turbo > 0) RACE_ACCEL else RACE_ACCEL_BASE + (RACE_ACCEL - RACE_ACCEL_BASE) * u * u * (3 - 2 * u)
    val dr = if (r.turbo > 0 && drive >= 0.0) 1.0 else drive
    if (r.finished) along -= along * 0.45 * sub
    else if (dr < 0.0) {
        // the brake: with a cruise pace (the player's pod) it is gentle and keeps the pod rolling, otherwise (rivals) it is the full brake
        val floor = if (cruise > 0.0) cruise * RACE_BRAKE_FLOOR else 0.0
        val dec = if (cruise > 0.0) RACE_BRAKE_SOFT else RACE_BRAKE
        if (along > floor) along = max(floor, along + dr * dec * sub * (if (grounded) 1.0 else RACE_AIR_BRAKE))
    }
    else if (along > lim) along -= (along - lim) * 1.5 * sub
    else if (dr > 0.0) along += thrust * turbo * (1 - (along / lim).let { it * it }) * sub * dr * (if (grounded) 1.0 else RACE_AIR_THRUST)
    // the cruise pace (the player's pod): below the Woodland pace it runs on by itself up to it, whatever the accelerator does (so after a brake it
    // picks up again by itself). Above it nothing takes the speed away (1.9.1): with the accelerator let go the speed reached is kept; only the brake
    // lowers it, and only for as long as it is held.
    if (cruise > 0.0 && !r.finished && dr >= 0.0) {
        if (along < cruise) along = min(cruise, along + RACE_CRUISE_ACCEL * sub * (if (grounded) 1.0 else RACE_AIR_THRUST))
    }
    // the way it goes (1.6.0, as the runner moves: his speed is along his heading, always): ON THE GROUND there is no sideways speed at all, so no drift
    // and no heavy turn: the way the pod goes is the way it points, at once. (A bounce off a trunk or another pod leaves its sideways part behind: it is
    // the speed along the new heading that is kept.) In the air there is no grip: it flies on the way it was going, the nose turning meanwhile.
    if (gliding) {
        val phi = phi0 * exp(-TREE_GLIDE_GRIP * sub)
        val sp = along
        along = sp * cos(phi); across = sp * sin(phi)
    }
    else if (grounded) across = 0.0
    else {
        // 1.9.6: in the air the pod is steered too. Its way swings round to the nose at RACE_AIR_GRIP with the speed kept (it used to fly straight on
        // whatever the steering did, only the nose turned), so a jump can be aimed: turn in the air and it lands where it points.
        val sp = hypot(along, across)
        if (sp > 1e-6) { val phi = atan2(across, along) * exp(-RACE_AIR_GRIP * sub); along = sp * cos(phi); across = sp * sin(phi) }
    }
    if (pipe != null) { r.tubeV = along; r.slip = 0.0; Tube.move(b, pipe.first, sub); return }
    r.slip = abs(across)
    r.vx = fx * along + fz * across
    r.vz = fz * along - fx * across
    b.x += r.vx * sub; b.z += r.vz * sub
}

/**
 * A wall guides the pod (1.7.0: the game is a wall-guided one, nothing stops or throws it back). [nx], [nz] is the wall's normal (unit, out of the wall).
 * The speed into the wall is taken out and nothing comes back, no speed is lost, and the nose swings along the wall (at [WALL_GUIDE] per second, stronger than
 * the steering into it) to the side it was already heading; a dead-on touch goes the way it is steered (to the right if not at all). So the pod runs
 * along the trunk, the hill or the canyon wall instead of standing against it. Returns the speed that was into the wall (m/s).
 */
private fun slideAlong(b: PodBody, nx: Double, nz: Double, sub: Double, keepSpeed: Boolean = false): Double {
    val r = b.race
    val into = r.vx * nx + r.vz * nz
    val speed0 = hypot(r.vx, r.vz)
    var hit = 0.0
    if (into < 0) { r.vx -= into * nx; r.vz -= into * nz; hit = -into }
    val fx = -sin(b.heading); val fz = -cos(b.heading)
    var tx = -nz; var tz = nx
    val dot = tx * fx + tz * fz
    if (abs(dot) < 0.05) {
        val side = if (r.steerNow < 0) -1.0 else 1.0
        if ((tx * cos(b.heading) - tz * sin(b.heading)) * side < 0) { tx = -tx; tz = -tz }
    } else if (dot < 0) { tx = -tx; tz = -tz }
    var dh = atan2(-tx, -tz) - b.heading
    while (dh > PI) dh -= 2 * PI
    while (dh < -PI) dh += 2 * PI
    b.heading += dh * min(1.0, WALL_GUIDE * sub)
    // A trunk (keepSpeed, 1.9.1): the Woodland bounce loses nothing. The speed into the bark is not taken out of the pod's pace but turned along the bark:
    // all of it goes on along the tangent, and the pod glides (see podPhysics) while its nose swings round after it.
    if (keepSpeed && hit > 0.0) {
        val s = if (r.vx * tx + r.vz * tz >= 0.0) 1.0 else -1.0
        r.vx = tx * speed0 * s; r.vz = tz * speed0 * s
        r.glide = TREE_GLIDE_TIME
    }
    return hit
}

/**
 * The pod against the world, one substep: the rock and the glass push it out (the speed into them reflected softly), it goes into or
 * out of a lake's tube, and its height: on the ground (or water, or the tube's floor) it rides it, taking the ground's rate as its own
 * vertical speed, so where the ground falls away (a ramp's lip, a crest) it flies on under gravity until it comes down. Returns how hard
 * it hit the rock (m/s into it), 0 for none.
 */
/** Less than 3 m in a second, whatever holds it (rock, trunk, slope, glass): back onto the way, rolling. */
fun unstick(b: PodBody, ride: Boolean, pace: Double) {
    val r = b.race
    val now = r.time
    if (hypot(b.x - r.stuckX, b.z - r.stuckZ) > 3.0 || now < r.stuckAt) { r.stuckX = b.x; r.stuckZ = b.z; r.stuckAt = now }
    // bouncing to and fro in a corner moves more than 3 m each time, so a longer look as well: under 10 m in 3 s
    if (hypot(b.x - r.slowX, b.z - r.slowZ) > 10.0 || now < r.slowAt) { r.slowX = b.x; r.slowZ = b.z; r.slowAt = now }
    if (now - r.stuckAt < 1.0 && now - r.slowAt < 3.0) return
    val v = max(pace, 12.0)
    if (r.tubeOn) { r.tubeAl = 0.0; r.tubeV = v }
    else {
        if (ride) { b.heading += PI; b.x -= sin(b.heading) * 6.0; b.z -= cos(b.heading) * 6.0 }
        else {
            val i = (RaceTrack.nearest(b.x, b.z, r.index) + 6) % RaceTrack.size
            b.x = RaceTrack.xs[i]; b.z = RaceTrack.zs[i]
            b.heading = atan2(-RaceTrack.dxs[i], -RaceTrack.dzs[i])
        }
        r.settle(b.x, b.z)
        r.vx = -sin(b.heading) * v; r.vz = -cos(b.heading) * v
    }
    r.stuckX = b.x; r.stuckZ = b.z; r.stuckAt = now
    r.slowX = b.x; r.slowZ = b.z; r.slowAt = now
}

/**
 * A wall, steep or leaning: the pod glances off it and rolls on forward along it, with a low hop (an arc, a third of a ramp's jump), never
 * thrown back. [sp0] is its speed before the hit: a glancing hit keeps nearly all of it, a head-on one about half, turned along the wall.
 */
private fun rockBounce(b: PodBody, nx: Double, nz: Double, hit: Double, sp0: Double, now: Double) {
    val r = b.race
    if (hit < 2.5 || sp0 < 1e-6 || now - r.bounceAt < 0.25) return
    val k = (hit / 14.0).coerceIn(0.0, 1.0)
    val fx = -sin(b.heading); val fz = -cos(b.heading)
    var tx = -nz; var tz = nx
    val d = tx * fx + tz * fz
    if (abs(d) < 0.05) {
        val side = if (r.steerNow < 0) -1.0 else 1.0
        if ((tx * cos(b.heading) - tz * sin(b.heading)) * side < 0) { tx = -tx; tz = -tz }
    } else if (d < 0) { tx = -tx; tz = -tz }
    val keep = 0.92 - 0.35 * (hit / sp0).coerceIn(0.0, 1.0)
    r.vx = tx * sp0 * keep; r.vz = tz * sp0 * keep
    r.vy = max(r.vy, 2.5 + 3.5 * k)   // 0.3 to 0.9 m high at this gravity
    r.y += 0.06                        // off the ground, so the next step flies and does not take the ground's own rate
    r.bounceAt = now; r.bounceK = k
}

fun podWorld(b: PodBody, sub: Double, now: Double): Double {
    val r = b.race
    var hit = 0.0
    if (r.tubeOn) {   // (2.2.0) rolling in the glass: the glass is its floor, its walls and its roof; only whether it is still in is asked
        r.inTube = r.tubeU > 0.0 && r.tubeU < (r.tubeLake?.tubeLen ?: 0.0)
        if (!r.inTube) {   // out of the mouth: flying from where it was, on the floor, a wall or the roof
            r.tubeOn = false; r.exitRoll = r.tubeTh
            r.groundPrev = World.surface(b.x, b.z, false, r.y); r.vy = r.vy.coerceIn(-8.0, 8.0); r.air = 0.05
        }
        return 0.0
    }
    // continuous check: a step that ends in the open but went through rock is taken back (pushOut sees only where it ends)
    Cave.local(b.x, b.z)?.let { (ns, nl) ->
        val px = b.x - r.vx * sub; val pz = b.z - r.vz * sub
        val (s, l) = Cave.local(px, pz) ?: return@let
        val feet = r.y - groundHeight(px, pz)
        val v = hypot(r.vx, r.vz)
        if (v > 1e-6 && !Cave.hill.blocked(s, l, feet, Cave.BODY) && !Cave.hill.blocked(ns, nl, feet, Cave.BODY) &&
            !Cave.hill.passes(s, l, feet, ns, nl, feet, Cave.BODY)) {
            b.x = px; b.z = pz
            hit = slideAlong(b, -r.vx / v, -r.vz / v, sub); rockBounce(b, -r.vx / v, -r.vz / v, hit, v, now)
        }
    }
    val push = World.pushOut(b.x, b.z, r.y, POD_RADIUS + POD_ROCK_MARGIN, r.inTube)
    if (push != null) {
        val (px, pz) = push
        val l = hypot(px, pz)
        // out of the rock a little at a time (never a jump of metres): the pod is eased off the wall along its normal
        val ease = if (l > 0.6) 0.6 / l else 1.0
        b.x += px * ease; b.z += pz * ease
        if (l > 1e-9) { val sp0 = hypot(r.vx, r.vz); hit = slideAlong(b, px / l, pz / l, sub); rockBounce(b, px / l, pz / l, hit, sp0, now) }   // (wall-guided, 1.7.0: it runs on along the rock, nothing is thrown back or lost)
    }
    r.inTube = World.tubeState(b.x, b.z, r.y, r.inTube)
    if (World.inFall(b.x, b.z, r.y)) r.splash = 0.9
    val ground = World.surface(b.x, b.z, r.inTube, r.y)   // (1.9.6: hills and canyon walls are ridden over: the pod's height says whether it is on a hill's roof or in its way under it)
    if (r.y <= ground + 0.03) {
        if (r.air > 0.12 && r.vy < -3.0) { r.landAt = now; r.landV = -r.vy }   // a landing (the camera and the sound take it)
        // on it: the ground's own rate is the pod's vertical speed (up a ramp it climbs at the ramp's rate, and keeps it past the lip)
        r.vy = ((ground - r.groundPrev) / sub).coerceIn(-25.0, 25.0)
        r.y = ground
        r.air = 0.0
    } else {
        r.vy -= POD_GRAVITY * sub
        r.y += r.vy * sub
        r.air += sub
        if (r.y < ground) r.y = ground   // (comes down next substep with its speed as the landing)
    }
    r.groundPrev = ground
    Cave.local(b.x, b.z)?.let { (cs, cl) ->
        val g = groundHeight(b.x, b.z)
        val lim = g + Cave.hill.headLimit(cs, cl, r.y - g, Cave.BODY)
        if (r.y > lim) { r.y = max(ground, lim); if (r.vy > 0) r.vy = 0.0 }
    }
    val deck = Bridges.ceiling(b.x, b.z, r.y)
    if (r.y > deck) { r.y = max(ground, deck); if (r.vy > 0) r.vy = 0.0 }
    return hit
}

/** The player's pod has crashed ([side] which way it was thrown): the camera kicks, the count goes up. */
private fun crashed(s: Simulation, side: Int) {
    val r = s.race
    r.crashes++; r.crashCool = RACE_CRASH_COOL; r.lastCrash = s.elapsed
    s.hits++
    s.impact = IMPACT_DURATION
    s.impactSide = side
}

/**
 * The steering the computer pods use (and any pod after the finish): towards a point on its line ahead ([lane] m right of the middle),
 * in proportion to the angle.
 */
fun autoSteer(b: PodBody, ahead: Double = 26.0, gain: Double = 2.2, lane: Double = 0.0): Double {
    val i = RaceTrack.nearest(b.x, b.z, b.race.index)
    val j = RaceTrack.indexAt(RaceTrack.along[i] + ahead + b.race.speed * 0.35)
    val tx = RaceTrack.xs[j] - RaceTrack.dzs[j] * lane; val tz = RaceTrack.zs[j] + RaceTrack.dxs[j] * lane
    val want = atan2(-(tx - b.x), -(tz - b.z))
    var d = want - b.heading
    while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
    return (-d * gain).coerceIn(-1.0, 1.0)
}

/** 0..1..0 through the catch slide of a pod's orb ([t] s since the hit, < 0 for none): the same slide apart and together as a caught Follow orb ([orbCatchSpread]). */
fun podSlide(t: Double): Double = if (t < 0.0) 0.0 else sin(PI * (t / FOLLOW_CATCH_FX).coerceIn(0.0, 1.0)).let { it * it }

/**
 * The player's pod against every rival's, one substep: the pods are solid, they cannot pass through each other. They are pushed apart (half each; a
 * remote pod does its own half on its own device, from the same positions) and bounce a little. A hard enough touch is a hit and hurts both: the
 * pod that rams loses a little speed, the pod that is rammed loses more and hurts for a while (its top speed is down). Who rams is who closes on
 * the other the faster along the line between them. The hit is the Woodland catch: the orbs slide apart in green and purple and together again
 * (the player's: [Simulation.foCaughtT], which then kicks the lens with the orb's sound; a rival's: [Rival.caughtT]).
 */
private fun podBumps(s: Simulation) {
    val me = s.race
    for (rv in s.rivals) {
        if (rv.out) continue
        val rr = rv.race
        if (abs(me.y - rr.y) > POD_BUMP_VERT) continue
        val dx = s.x - rv.x; val dz = s.z - rv.z
        val d = hypot(dx, dz)
        if (d >= POD_CONTACT) continue
        // the line between them, from the rival to the player (dead on top of each other: across the player's heading)
        val nx = if (d > 1e-6) dx / d else cos(s.heading)
        val nz = if (d > 1e-6) dz / d else -sin(s.heading)
        val ai = rv.spec.kind == RivalKind.AI
        val push = (POD_CONTACT - d) * 0.5
        s.x += nx * push; s.z += nz * push
        if (ai) { rv.x -= nx * push; rv.z -= nz * push }
        val rel = (me.vx - rr.vx) * nx + (me.vz - rr.vz) * nz   // < 0: closing on each other
        if (rel >= 0) continue
        // how fast each closes on the other (the speed along the line towards the other), before the bounce
        val aMe = max(0.0, -(me.vx * nx + me.vz * nz)); val aRv = max(0.0, rr.vx * nx + rr.vz * nz)
        val ramMe = if (aMe + aRv > 1e-6) aMe / (aMe + aRv) else 0.5   // my share of the ramming: 1 = I ram, 0 = I am rammed
        val j = -(1 + POD_BUMP_BOUNCE) * rel * 0.5
        me.vx += j * nx; me.vz += j * nz
        if (ai) { rr.vx -= j * nx; rr.vz -= j * nz }
        val hit = -rel
        if (hit < TREE_FX_MIN || s.elapsed - rv.bumpAt < POD_BUMP_COOL) continue
        rv.bumpAt = s.elapsed
        // the catch: both orbs slide apart in glitch and the lens kicks with it, as for a trunk (a touch of weight is enough; nothing more once a pod has finished and coasts: it is only in the way)
        podTouchFx(s)
        rv.caughtT = 0.0
        if (hit < POD_BUMP_HARD || me.finished || rr.finished) continue   // (only a hard hit hurts)
        val k = (hit / 14.0).coerceIn(0.35, 1.0)
        val lossMe = k * (POD_LOSS_RAM + (POD_LOSS_HIT - POD_LOSS_RAM) * (1 - ramMe))
        me.vx *= 1 - lossMe; me.vz *= 1 - lossMe
        if (ramMe < 0.5) me.hurt = POD_HURT_TIME * k
        if (ai) {
            val lossRv = k * (POD_LOSS_RAM + (POD_LOSS_HIT - POD_LOSS_RAM) * ramMe)
            rr.vx *= 1 - lossRv; rr.vz *= 1 - lossRv
            if (ramMe >= 0.5) rr.hurt = POD_HURT_TIME * k
        }
    }
}

/** The computer pods against each other and against the remote ones (nothing passes through anything): pushed apart and bounced; a remote pod is not ours to move. No damage. */
private fun rivalBumps(s: Simulation) {
    val n = s.rivals.size
    for (i in 0 until n) for (k in i + 1 until n) {
        val a = s.rivals[i]; val b = s.rivals[k]
        val aAi = a.spec.kind == RivalKind.AI; val bAi = b.spec.kind == RivalKind.AI
        if ((!aAi && !bAi) || a.out || b.out) continue
        if (abs(a.race.y - b.race.y) > POD_BUMP_VERT) continue
        val dx = a.x - b.x; val dz = a.z - b.z
        val d = hypot(dx, dz)
        if (d >= POD_CONTACT) continue
        val nx = if (d > 1e-6) dx / d else 1.0; val nz = if (d > 1e-6) dz / d else 0.0
        val wa = if (aAi && bAi) 0.5 else if (aAi) 1.0 else 0.0   // the share of the way apart that a moves (b moves the rest)
        val push = POD_CONTACT - d
        a.x += nx * push * wa; a.z += nz * push * wa
        b.x -= nx * push * (1 - wa); b.z -= nz * push * (1 - wa)
        val rel = (a.race.vx - b.race.vx) * nx + (a.race.vz - b.race.vz) * nz
        if (rel >= 0) continue
        val j = -(1 + POD_BUMP_BOUNCE) * rel
        a.race.vx += j * nx * wa; a.race.vz += j * nz * wa
        b.race.vx -= j * nx * (1 - wa); b.race.vz -= j * nz * (1 - wa)
    }
}

/** A computer pod's line across the course (m right of the middle) at its race time: slow waves, wide (the course is), a little different for each. */
fun aiLane(time: Double, slot: Int, skill: Double): Double {
    val a = 11.0 - 3.0 * skill
    val v = sin(time * (0.16 + 0.03 * slot) + slot * 1.7) * a + sin(time * 0.43 + slot * 2.9) * a * 0.35
    return v.coerceIn(-(RACE_HALF_WIDTH - 4.0), RACE_HALF_WIDTH - 4.0)
}

private const val AI_CLEAR = 1.7    // (m) beside a trunk's bark that a computer pod wants to keep clear
private const val AI_PROBE = 4.0    // (m) between the points it tries along a way

/** The trunks round and ahead of a computer pod, a few seconds of way: from the forest that is loaded (none where the player is far off: nothing is there to weave round). */
private fun aiGather(s: Simulation, rv: Rival) {
    val list = rv.near; list.clear()
    val reach = (rv.race.speed * 1.1).coerceIn(14.0, 46.0) + 10.0
    val r2 = reach * reach
    val fx = -sin(rv.heading); val fz = -cos(rv.heading)
    val all = s.trees
    for (i in all.indices) {
        val t = all[i]
        val ex = t.x - rv.x; val ez = t.z - rv.z
        if (ex * ex + ez * ez <= r2 && ex * fx + ez * fz > -6.0) list.add(t)
    }
}

/** How far (m, up to [len]) a straight way from the pod towards [h] runs before a trunk or rock stands on it; [len] when it is clear. */
private fun aiBlocked(rv: Rival, h: Double, len: Double): Double {
    val fx = -sin(h); val fz = -cos(h)
    var d = AI_PROBE
    while (d <= len) {
        val px = rv.x + fx * d; val pz = rv.z + fz * d
        for (t in rv.near) {
            val (ax, az) = t.collisionRadii
            val need = (ax + az) * 0.5 + POD_RADIUS + AI_CLEAR
            val dx = px - t.x; val dz = pz - t.z
            if (dx * dx + dz * dz < need * need) return d
        }
        if (World.pushOut(px, pz, rv.race.y, POD_RADIUS + 3.0, false) != null) return d
        d += AI_PROBE
    }
    return len
}

/**
 * The computer pod's plan for the frame: it aims for its line ahead ([lane]) as [autoSteer] does, but tries seven ways round that heading and takes the
 * one that is clear the farthest (a small price on leaving the line and on swinging the nose), so it winds between the trunks instead of driving at
 * them; with no way clear for a while it eases off the accelerator. The steering and the pedal are left in [Rival.aiSteer] and [Rival.aiDrive].
 */
private fun aiPlan(s: Simulation, rv: Rival, ahead: Double, gain: Double, lane: Double, dt: Double) {
    val rr = rv.race
    val i = RaceTrack.nearest(rv.x, rv.z, rr.index)
    val j = RaceTrack.indexAt(RaceTrack.along[i] + ahead + rr.speed * 0.35)
    // (1.8.0: where the way is narrow, in a tunnel, a canyon or a glass tube, the line keeps to the middle of it)
    val way = RaceTrack.edge[j]
    val lane = lane.coerceIn(-max(0.0, way - 1.5), max(0.0, way - 1.5))
    val tx = RaceTrack.xs[j] - RaceTrack.dzs[j] * lane; val tz = RaceTrack.zs[j] + RaceTrack.dxs[j] * lane
    // the living line: the Follow orb's winding as a bias on where it aims (fading out towards the verge of the course)
    val here = RaceTrack.edge[i]
    val from = min(AI_EDGE_FROM, here * 0.5)
    val edge = 1.0 - ease01((abs(RaceTrack.lateral(rv.x, rv.z, i)) - from) / max(1.0, min(7.0, here * 0.35)))
    val want = atan2(-(tx - rv.x), -(tz - rv.z)) + rv.life.bias(dt, rr.time, rv.life.free, edge)
    var best = want; var bestFree = 1e9; var bestCost = Double.MAX_VALUE
    val len = (rr.speed * 1.1).coerceIn(14.0, 46.0)
    for (k in -3..3) {
        val dh = k * 0.2
        val h = want + dh
        val free = if (rv.near.isEmpty()) len else aiBlocked(rv, h, len)
        var swing = h - rv.heading
        while (swing > PI) swing -= 2 * PI; while (swing < -PI) swing += 2 * PI
        val cost = (len - free) * 1.5 + abs(dh) * 8.0 + abs(swing) * 3.0
        if (cost < bestCost) { bestCost = cost; best = h; bestFree = free }
    }
    var d = best - rv.heading
    while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
    rv.life.free = bestFree.coerceAtMost(len * 1.5)
    rv.aiSteer = rv.life.slewed((-d * gain).coerceIn(-1.0, 1.0), dt, bestFree < len * 0.5)
    rv.aiDrive = if (bestFree < len * 0.45 && rr.speed > 12.0) -0.5 else 1.0
}

/** A computer pod against the trunks it has gathered: out of the trunk, and on along it (wall-guided, like the player's pod). */
private fun aiTrunks(rv: Rival, sub: Double) {
    for (t in rv.near) {
        val (ax, az) = t.collisionRadii
        val need = (ax + az) * 0.5 + POD_RADIUS
        val dx = rv.x - t.x; val dz = rv.z - t.z
        val d = hypot(dx, dz)
        if (d >= need) continue
        val nx = if (d > 1e-6) dx / d else 1.0; val nz = if (d > 1e-6) dz / d else 0.0
        rv.x += nx * (need - d); rv.z += nz * (need - d)
        slideAlong(rv, nx, nz, sub, keepSpeed = true)
    }
}

/** A touch of weight (a trunk, another pod): the orb slides apart in glitch and the lens kicks at the same moment (the Woodland catch, the kick not held back until the glitch is over). */
private fun podTouchFx(s: Simulation) {
    if (s.foCaughtT < 0.0) s.foCaughtT = 0.0
    s.foKick = 0.0
}

/**
 * The player's orb (one sphere, POD_RADIUS) against the trunks near it. Wall-guided (1.7.0): a trunk does not stop it or throw it back: it is
 * pushed out of the bark and runs on along it ([slideAlong]), with all the speed along the bark. Only a hard touch ([TREE_GLITCH_MIN]) is felt, as in
 * Woodland: the orb slides apart in glitch ([Simulation.foCaughtT]) and then the lens kicks ([Simulation.foKick]); a harder one ([TREE_CRASH]) also
 * counts as a crash, kicks the camera and buzzes (it costs no speed).
 */
private fun podCrash(s: Simulation, sub: Double) {
    val r = s.race
    val rx = cos(s.heading); val rz = -sin(s.heading)
    val near = s.nearRunner.get(s, s.x, s.z)
    for (t in near) {
        val (ax, az) = t.collisionRadii
        val trunk = (ax + az) * 0.5
        val dx = s.x - t.x; val dz = s.z - t.z
        val d = hypot(dx, dz)
        val need = trunk + POD_RADIUS
        if (d >= need) continue
        val nx = if (d > 1e-6) dx / d else rx; val nz = if (d > 1e-6) dz / d else rz
        // out of the trunk, and on along its bark
        s.x += nx * (need - d); s.z += nz * (need - d)
        val n = slideAlong(s, nx, nz, sub, keepSpeed = true)
        if (n > TREE_GLITCH_MIN && r.crashCool <= 0) {
            r.crashCool = RACE_CRASH_COOL
            podTouchFx(s)   // the orb's glitch and the lens kick, together
            if (n > TREE_CRASH) {
                r.crashes++; r.lastCrash = s.elapsed
                s.hits++
                s.impact = IMPACT_DURATION
                s.impactSide = if (nx * rx + nz * rz >= 0) 1 else -1
            }
        }
    }
}

/** Where on the course a pod is: laps, the line, the pads, the finish; for the player ([s] given) the result after the coast. */
private fun progress(b: PodBody, s: Simulation?) {
    val r = b.race
    val before = r.index
    val i = RaceTrack.nearest(b.x, b.z, before)
    r.index = i
    val n = RaceTrack.size
    if (i in (n * 2 / 5) until (n * 3 / 5)) r.halfway = true
    // over the line (from the end of the course into its start). The first time is from the grid: the clock already runs from the go,
    // so lap 1 is timed from the go. After that a lap counts only with the far side done (no lap from reversing over the line).
    if (before > n * 9 / 10 && i < n / 10) {
        if (!r.crossed) r.crossed = true
        else if (r.halfway && !r.finished) {
            val lapTime = r.time - r.lapStart
            r.lastLap = lapTime
            if (r.bestLap < 0 || lapTime < r.bestLap) r.bestLap = lapTime
            r.lap++
            r.lapStart = r.time
            if (r.lap >= RACE_LAPS) { r.finished = true; r.finishTime = r.time }
        }
        r.halfway = false
    }
    // boost pads: running over one starts a boost (each pad once per pass)
    r.onPad = false
    val at = RaceTrack.along[i]
    for ((k, p) in RaceTrack.pads.withIndex()) {
        var d = at - p
        if (d > RaceTrack.length / 2) d -= RaceTrack.length
        if (d < -RaceTrack.length / 2) d += RaceTrack.length
        if (abs(d) < RACE_PAD_LEN / 2 && abs(RaceTrack.lateral(b.x, b.z, i)) < RACE_PAD_HALF) {
            r.onPad = true
            if (r.lastPad != k) { r.turbo = RACE_TURBO_TIME; r.lastPad = k }
        }
    }
    // after the finish the player's pod coasts on, then the result shows (the menu, with the times); the computer pods still out
    // there finish their race at once (the same driving, run ahead), so the result is complete
    if (s != null && r.finished && r.coast >= RACE_FINISH_COAST && s.phase == Phase.RUNNING) {
        finishAiRivals(s)
        s.phase = Phase.FALLEN; s.phaseTime = 0.0
    }
}

/** The computer pods still racing when the player's race is over: their race is run on to its end (no trunks: quick), for the result. */
fun finishAiRivals(s: Simulation) {
    val dt = 1.0 / 60
    val top = raceTop(s.difficulty)
    for (rv in s.rivals) {
        if (rv.spec.kind != RivalKind.AI) continue
        var guard = 0
        val rtop = top * (0.90 + 0.12 * rv.spec.skill)
        while (!rv.race.finished && guard++ < 60 * 900) {
            tick(rv.race, dt)
            for (n in 0 until 4) podPhysics(rv, autoSteer(rv, ahead = 22.0 + 10 * rv.spec.skill, gain = 1.7 + 0.8 * rv.spec.skill, lane = rv.lane), dt / 4, rtop)
            progress(rv, null)
        }
    }
}

/**
 * One line of the standings: who, the place (1 = leading), the finish time (< 0 still racing), the laps done, whether it is the player,
 * its colour, and whether it left the race.
 */
data class Standing(val id: String, val name: String, val place: Int, val finishTime: Double, val lap: Int, val me: Boolean, val colour: Int, val out: Boolean = false)

/** The standings now: finished pods by their time, then the rest by how far round they are, then those out of the race. */
fun standings(s: Simulation, myName: String = "You", myColour: Int = s.raceSlot): List<Standing> {
    class E(val id: String, val name: String, val r: RaceState, val me: Boolean, val colour: Int, val out: Boolean)
    val all = ArrayList<E>()
    all += E("me", myName, s.race, true, myColour, false)
    for (rv in s.rivals) all += E(rv.id, rv.name, rv.race, false, rv.spec.colour, rv.out)
    val sorted = all.sortedWith(compareBy<E>({ if (it.out) 2 else if (it.r.finished) 0 else 1 }, { if (it.r.finished) it.r.finishTime else -it.r.progress() }))
    return sorted.mapIndexed { k, e -> Standing(e.id, e.name, k + 1, if (e.r.finished) e.r.finishTime else -1.0, min(e.r.lap, RACE_LAPS), e.me, e.colour, e.out) }
}

/** m:ss.cc for a time in seconds ("-" when there is none yet). */
fun raceClock(t: Double): String {
    if (t < 0) return "-"
    val cs = (t * 100).toLong()
    val m = cs / 6000; val sec = (cs / 100) % 60; val c = cs % 100
    return "$m:${sec.toString().padStart(2, '0')}.${c.toString().padStart(2, '0')}"
}
