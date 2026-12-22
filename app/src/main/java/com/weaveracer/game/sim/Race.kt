/*
 * Weave Racer - sim/Race.kt
 * The race: glass orbs on a course of the shared world (package world), against computer orbs and other players' ones (REMOTE, placed from the network, see
 * RemoteTrack). The engines' feel (thrust, brake, the pace it keeps by itself, the boost), the trunks, the orbs against each other, the computer
 * pilots, the way back onto the course, laps or a run to a finish, the standings. How an orb moves over the ground is OrbMotion's business.
 * Pure Kotlin: no Android, tested on the JVM (RaceTest, CourseWorldTest, RivalsTest).
 */
package com.weaveracer.game.sim

import com.weaveracer.game.world.CourseCatalog
import com.weaveracer.game.world.CourseWorld
import com.weaveracer.game.world.CourseWorlds
import com.weaveracer.game.world.Line
import com.weaveracer.game.world.PAD_HALF
import com.weaveracer.game.world.PAD_LEN
import com.weaveracer.game.world.V3
import com.weaveracer.game.world.Way
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

const val RACE_COUNTDOWN = 3.0      // (s) 3, 2, 1, go: the pod hums and waits
const val RACE_ACCEL = 14.0         // (m/s2) thrust at a standstill, once the pedal has been down a while; it falls off towards the top speed
const val RACE_ACCEL_BASE = 6.0     // (m/s2) the thrust at the first touch of the pedal: gentle...
const val RACE_THRUST_RAMP = 1.8    // (s) ...growing to RACE_ACCEL while the pedal is held down (the acceleration is dynamic)
// The computer pods' living line (1.4.0), after the Follow orb of Woodland (its constants, FOLLOW_*, are reused; these only scale them to a pod at 40 m/s on a wide course)
const val AI_WISH_TO_HEADING = 0.22 // (s) the route's turning wish (rad/s, as the Follow orb's) becomes a bias on the heading it aims at (rad): wish x this
const val AI_EPI_SCALE = 0.40       // the turn episodes (a turn off the line and back by as much) are this share of the Follow orb's size
const val AI_SLEW_OPEN = 2.6        // (1/s) in the open the steering changes at most this fast (in steering units): arcs start and end gently
const val AI_SLEW_BLOCKED = 7.0     // ... and this fast when a trunk is close ahead (a dodge may not be late)
const val RACE_CRUISE_ACCEL = 8.0   // (m/s2) with no pedal the pod runs on by itself, up to the Woodland pace (see [raceCruise]) when it is below it. Above the pace the speed reached is KEPT: only the brake takes it down (and a climb)
const val RACE_BRAKE_SOFT = 16.0    // (m/s2) the player's brake: gentle, the pod can be accelerated back at once...
const val RACE_BRAKE_FLOOR = 0.5    // ...and it never brakes under this share of the Woodland pace (it does not stop)
const val RACE_TURN = FREEROAM_TURN // (rad/s) how fast the pod turns at full steering: the runner's own
const val POD_RADIUS = ORB_R        // (m) the pod is one sphere for the trunks and the rock
const val WALL_GUIDE = 6.0          // (1/s) a wall (a trunk, rock, glass) guides the pod: while it touches one the nose swings along it at this rate
const val TREE_FX_MIN = 2.5         // (m/s) from this closing speed on, a touch between pods glitches both orbs and kicks the lens
const val TREE_GLITCH_MIN = 8.0     // (m/s) from this speed into a trunk on, the touch glitches the orb
const val TREE_CRASH = 16.0         // (m/s) into a trunk: a hard hit that counts as a crash (a small kick of the camera, no speed lost to it)
const val ROCK_KICK = 11.0          // (m/s) into rock or glass: the camera kicks and it counts as a crash
const val RACE_CRASH_COOL = 0.45    // (s) a second crash cannot count sooner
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
/** Off the course: this far over the way's edge (m), or this deep under it, for this long (s), and the orb is set back onto it. */
const val LOST_SIDE = 34.0
const val LOST_DEEP = 13.0
const val LOST_TIME = 2.2
/** How far (m) from the first sample of a run its start line lies (the grid stands before it). */
const val RUN_START = 46.0

/**
 * The race camera (a setting, 1.9.2): how far behind the orb it rides at rest [back] and how high over it [up] (m); at speed it falls back and the view opens
 * (see CameraRig). WOODLAND: the eye in the orb (it is not drawn then). NEAR: the orb just ahead. CHASE: the wide view.
 */
enum class CameraView(val back: Double, val up: Double) { WOODLAND(0.0, 0.75), NEAR(3.6, 1.9), CHASE(6.0, 3.1) }

/** The pod's top speed by difficulty (m/s): ~122, ~137 and ~151 km/h. Down a mountain it goes over it. */
fun raceTop(d: Difficulty) = when (d) { Difficulty.EASY -> 37.4; Difficulty.NORMAL -> 41.8; Difficulty.HARD -> 46.2 }   // 1.9.1: 10 % over the old 34 / 38 / 42

/** The course in play. Everything on the game's side (physics, camera, renderer, sound) reads the one built world here. */
object RaceTrack {
    @Volatile private var w: CourseWorld? = null
    /** The built world of the course in play (the first course's, until one is chosen). */
    val world: CourseWorld get() = w ?: synchronized(this) { w ?: CourseWorlds.get(0).also { w = it } }
    val index get() = world.index
    val name: String get() = world.spec.name
    val line: Line get() = world.main
    val length get() = line.length
    val size get() = line.n
    val laps get() = world.spec.laps
    val closed get() = world.spec.closed
    /** Counts the courses selected (the renderer uploads the new world when it changes). */
    @Volatile var epoch = 0
        private set
    /** Plays course [i]: its world is built the first time. */
    @Synchronized fun select(i: Int) { val k = CourseCatalog.norm(i); if (w?.index == k) return; w = CourseWorlds.get(k); epoch++ }
    /** The start line and the finish line along the main line (m): the same place on a ring. */
    val start get() = if (closed) 0.0 else RUN_START
    val goal get() = world.goal
    /** The whole way of a race (m). */
    val total get() = if (closed) length * laps else goal - start
}

/** The course the player picked on the start card (ui/CourseCards): the engine races it. -1: not picked, the next in order. Set from the UI thread, read by the engine when a race starts. */
object CoursePick { @Volatile var index = -1 }

/** The state of one pod's race (the player's in [Simulation.race], a rival's in its own). */
class RaceState {
    /** Its body: how it moves, which way is up, where on the course it is. */
    val orb = OrbState()
    var vx: Double get() = orb.v.x; set(a) { orb.v.x = a }
    var vy: Double get() = orb.v.y; set(a) { orb.v.y = a }
    var vz: Double get() = orb.v.z; set(a) { orb.v.z = a }
    /** The height of its foot (its middle is [ORB_R] over it). */
    var y: Double get() = orb.y; set(a) { orb.y = a }
    val air: Double get() = orb.air
    var countdown = RACE_COUNTDOWN         // > 0 before the start (the player's; the rivals start with it)
    var time = 0.0                         // (s) since the start
    var lap = 0                            // laps done
    var lapStart = 0.0                     // time at the start of this lap
    var lastLap = -1.0; var bestLap = -1.0
    var finished = false; var finishTime = -1.0; var coast = 0.0
    var arc = 0.0                          // how far along the main line it is (m)
    var lastArc = 0.0                      // ...at the last look (to see it cross the line)
    var index = 0                          // the same as a sample of the main line (what the network carries)
    var halfway = false                    // this lap has been past the far side (no lap counts from reversing over the line)
    var crossed = false                    // over the line once (from the grid)
    var turbo = 0.0                        // (s) left of a boost
    var lastPad = -1
    var crashes = 0; var crashCool = 0.0
    var lastCrash = -99.0                  // time of the last crash (for the camera, the sound, the haptics)
    var steerNow = 0.0                     // the steering of the last step (-1..1, + = right)
    var onPad = false
    var driveT = 0.0                       // (s) the accelerator has been held down without a break (the thrust grows with it; a computer pod has it at full)
    var hurt = 0.0                         // (s) left of the hurt of a hit from another pod: the top speed is down meanwhile (see podBumps)
    var landAt = -99.0; var landV = 0.0    // the moment and strength of its last landing
    var bounceAt = -99.0; var bounceK = 0.0   // the last hard touch of rock (the lens effect reads it)
    /** (s) left of the splash of a waterfall or of water it went through (the screen blurs with it). */
    var splash = 0.0
    // the way back onto the course: the last good place, and how long it has been off it or stuck
    var goodLine = 0; var goodAt = 0; var lostT = 0.0; var stuckX = 0.0; var stuckZ = 0.0; var stuckY = 0.0; var stuckT = 0.0
    /** Counts the times it was set back (the camera cuts there instead of flying over). */
    var resets = 0

    val speed get() = orb.speed
    fun reset() {
        orb.v.set(0.0, 0.0, 0.0); orb.up.set(0.0, 1.0, 0.0); orb.air = 0.0; orb.on = null; orb.placed = false; orb.hit = 0.0; orb.landed = 0.0
        countdown = RACE_COUNTDOWN; time = 0.0; lap = 0; lapStart = 0.0; lastLap = -1.0; bestLap = -1.0
        finished = false; finishTime = -1.0; coast = 0.0; arc = 0.0; index = 0; halfway = false; crossed = false; turbo = 0.0; lastPad = -1
        crashes = 0; crashCool = 0.0; lastCrash = -99.0; onPad = false; hurt = 0.0; driveT = 0.0; steerNow = 0.0
        landAt = -99.0; landV = 0.0; bounceAt = -99.0; bounceK = 0.0; splash = 0.0; lostT = 0.0; stuckT = 0.0; goodLine = 0; goodAt = 0; resets++
    }

    /** How far round the race this pod is (m from the start line, laps included; negative on the grid). Two pods compare by this; a finished pod by its finish time. */
    fun progress(): Double {
        val t = RaceTrack
        if (!t.closed) return arc - t.start
        return if (!crossed) (if (arc > t.length / 2) arc - t.length else arc) else lap * t.length + arc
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

/** A rival pod. A computer one is driven by [stepRace]; a remote one is placed by [applyRemote]. */
class Rival(val spec: RivalSpec) : PodBody {
    override var x = 0.0; override var z = 0.0; override var heading = 0.0
    override val race = RaceState().also { it.driveT = 99.0 }   // (a computer pod always has its full thrust)
    /** Its line across the way (-1..1 of its half width), drifting slowly: the computer pods do not all drive in single file. */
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

private val work = MotionWork()
private val drive = OrbMotion.Drive()
private val tmpA = V3(); private val tmpB = V3()

/** Puts a pod on the course at sample [i] of line [li], [side] m right of it, pointing along it at [speed] m/s. */
fun putOnLine(b: PodBody, li: Int, i: Int, side: Double, speed: Double) {
    val w = RaceTrack.world; val l = w.route.lines[li]; val o = b.race.orb
    l.point(i, side, 0.0, tmpA)
    o.up.set(l.ux[i], l.uy[i], l.uz[i]); o.nose.set(l.tx[i], l.ty[i], l.tz[i])
    b.x = tmpA.x; b.z = tmpA.z
    val on = if (l.way[i] == Way.GROUND || l.way[i] == Way.CAVE) max(tmpA.y, w.terrain.height(tmpA.x, tmpA.z)) else tmpA.y
    o.y = on + 0.02 + l.kick(l.s[i], side)
    o.v.set(o.nose).scale(speed); o.air = 0.0; o.on = null
    o.spot.line = li; o.spot.i = i; o.spot.side = side; o.placed = true
    b.heading = atan2(-o.nose.x, -o.nose.z)
    val r = b.race
    r.arc = l.main[i]; r.lastArc = r.arc; r.index = w.main.at(r.arc); r.goodLine = li; r.goodAt = i; r.lostT = 0.0; r.stuckT = 0.0; r.stuckX = b.x; r.stuckZ = b.z; r.stuckY = o.y
}

/** The grid: slot 0 and 1 side by side 12 m behind the line, 2 and 3 a row further back (9 m), and so on; left, right, left, right. */
fun gridPlace(b: PodBody, slot: Int) {
    val t = RaceTrack; val back = 12.0 + (slot / 2) * 9.0
    putOnLine(b, 0, t.line.at(if (t.closed) t.length - back else t.start - back), if (slot % 2 == 0) -2.8 else 2.8, 0.0)
}

/**
 * Puts the player's pod and the rivals ([Simulation.raceField]) on the grid of the course, pointing the way to go; the player at [Simulation.raceSlot].
 * The free ride (the same worlds, no laps and no rivals but friends) has no countdown alone.
 */
fun placeOnGrid(s: Simulation) {
    val ride = s.mode == GameMode.RIDE
    RaceTrack.select(s.trackId)
    Footing.course()
    s.race.reset()
    gridPlace(s, s.raceSlot)
    if (ride && s.raceField.isEmpty()) s.race.countdown = 0.0
    s.rivals.clear()
    for (spec in s.raceField) { val r = Rival(spec); r.race.driveT = 99.0; gridPlace(r, spec.slot); s.rivals += r }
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

/** The pace the player's pod runs at with no pedal: Woodland's own (the difficulty's start speed, rising with the distance to its top pace: [levelOf]). The accelerator comes on top of it. */
fun raceCruise(s: Simulation): Double {
    val lv = levelOf(s.difficulty)
    return min(lv.maxSpeed, lv.startSpeed + s.distance / lv.accel)
}

/** One frame of the race ([dt] already scaled). The computer pods move too. */
fun stepRace(s: Simulation, steering: Double, dt: Double) {
    val r = s.race
    if (r.countdown > 0) {
        r.countdown -= dt
        if (r.countdown > 0) return
        r.countdown = 0.0
    }
    val count = max(1, kotlin.math.ceil(dt / ORB_STEP - 1e-9).toInt())
    val sub = dt / count
    val top = raceTop(s.difficulty)
    tick(r, dt)
    val ride = s.mode == GameMode.RIDE
    // the pedals: the pod runs on by itself at the Woodland pace (raceCruise); the right side of the screen accelerates on top of that (the thrust grows while it is held), the left brakes gently
    val pedal = if (s.brake) -1.0 else if (s.throttle) 1.0 else 0.0
    r.driveT = if (pedal > 0.0) r.driveT + dt else 0.0
    val cruise = raceCruise(s)
    val steer = if (r.finished) lineSteer(s, 0.0, 26.0, 1.8) * 0.8 else steering
    for (n in 0 until count) {
        engines(r, steer, top, pedal, cruise)
        OrbMotion.step(s, r.orb, drive, sub, RaceTrack.world, work)
        val o = r.orb
        if (o.landed > 3.0) { r.landAt = s.elapsed; r.landV = o.landed }
        if (o.splash) r.splash = 0.7
        if (o.hit > 2.5) { r.bounceAt = s.elapsed; r.bounceK = (o.hit / 14.0).coerceIn(0.0, 1.0) }
        if (o.hit > ROCK_KICK && r.crashCool <= 0) crashed(s, if (o.hitN.x * cos(s.heading) - o.hitN.z * sin(s.heading) >= 0) 1 else -1)
        s.distance += r.speed * sub
        podCrash(s, sub)
        podBumps(s)
    }
    for (rv in s.rivals) if (rv.caughtT >= 0.0) { rv.caughtT += dt; if (rv.caughtT >= FOLLOW_CATCH_FX) rv.caughtT = -1.0 }
    s.stride += r.speed * dt * 0.35   // (the hover's hum and sway run on this)
    throughFalls(s)
    backOnCourse(s, dt, cruise)
    if (ride) return   // (no laps, no pads)
    progress(s, s)
    for (rv in s.rivals) {
        if (rv.spec.kind != RivalKind.AI) continue
        val rr = rv.race
        tick(rr, dt)
        val skill = rv.spec.skill
        val rtop = raceTop(s.difficulty) * (0.90 + 0.12 * skill) * rv.life.pace(rr.time)
        rv.lane = aiLane(rr.time, rv.spec.slot, skill)
        aiGather(s, rv)
        aiPlan(rv, skill, dt)
        for (n in 0 until count) {
            engines(rr, rv.aiSteer, rtop, if (rr.finished) 0.0 else rv.aiDrive, 13.0)
            OrbMotion.step(rv, rr.orb, drive, sub, RaceTrack.world, work)
            aiTrunks(rv, sub)
        }
        backOnCourse(rv, dt, cruise)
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
}

/** What the pedals and the state of the race make of the engines for the next step (into [drive]). [pedal]: 1 the accelerator, 0 neither, -1 the brake. */
private fun engines(r: RaceState, steer: Double, top: Double, pedal: Double, cruise: Double) {
    r.steerNow = steer
    val d = drive
    d.steer = steer; d.turn = RACE_TURN
    val turbo = if (r.turbo > 0) RACE_TURBO else 1.0
    d.top = top * turbo * (if (r.hurt > 0) POD_HURT_TOP else 1.0)
    d.push = 0.0; d.brake = 0.0; d.brakeTo = 0.0; d.cruise = cruise; d.cruisePush = RACE_CRUISE_ACCEL
    if (r.finished) { d.brake = 7.0; d.brakeTo = 7.0; d.cruise = 0.0; return }
    if (pedal < 0 && r.turbo <= 0) { d.brake = RACE_BRAKE_SOFT; d.brakeTo = cruise * RACE_BRAKE_FLOOR; d.cruise = cruise * RACE_BRAKE_FLOOR; return }
    if (pedal > 0 || r.turbo > 0) { val u = ease01(r.driveT / RACE_THRUST_RAMP); d.push = (if (r.turbo > 0) RACE_ACCEL * RACE_TURBO else RACE_ACCEL_BASE + (RACE_ACCEL - RACE_ACCEL_BASE) * u) }
}

/** Through a waterfall's sheet: the splash. */
private fun throughFalls(s: Simulation) {
    val r = s.race
    for (f in RaceTrack.world.placed.falls) {
        val dx = s.x - f.x; val dz = s.z - f.z
        if (abs(dx * f.dx + dz * f.dz) < 1.6 && hypot(dx, dz) < f.half && r.y < f.top) r.splash = max(r.splash, 0.9)
    }
}

/**
 * Off the course for a while (over its edge, down a ravine, on another arm of it), or stuck: back onto it, rolling, at the last place it was on (past
 * the drop it fell into, so it is not sent into it again). While it is on the way the place is kept.
 */
private fun backOnCourse(b: PodBody, dt: Double, pace: Double) {
    val r = b.race; val o = r.orb; val w = RaceTrack.world; val sp = o.spot; val l = w.route.lines[sp.line]
    val arc = w.route.arc(sp)
    var ahead = arc - r.arc; if (w.spec.closed) { if (ahead > w.main.length / 2) ahead -= w.main.length else if (ahead < -w.main.length / 2) ahead += w.main.length }
    val astray = abs(ahead) > 130.0
    val drop = l.way[sp.i] == Way.AIR || l.way[sp.i] == Way.DECK
    val off = astray || abs(sp.side) > l.half[sp.i] + LOST_SIDE || sp.over < -LOST_DEEP && o.air <= 0.0 || sp.over < -LOST_DEEP * 2.2
    val deep = drop && sp.over < -6.0 && o.air <= 0.0
    if (!off && !deep) {
        r.arc = arc; r.index = w.main.at(arc)
        r.lostT = 0.0
        if (o.air <= 0.0 && !drop && abs(sp.side) < l.half[sp.i]) { r.goodLine = sp.line; r.goodAt = sp.i }
    } else r.lostT += dt * (if (deep || astray || sp.over < -LOST_DEEP * 2.2) 3.0 else 1.0)
    r.stuckT += dt
    if (abs(b.x - r.stuckX) + abs(b.z - r.stuckZ) + abs(o.y - r.stuckY) > 5.0) { r.stuckT = 0.0; r.stuckX = b.x; r.stuckZ = b.z; r.stuckY = o.y }
    if (r.lostT < LOST_TIME && r.stuckT < 1.3) return
    if (r.finished) return
    val g = w.route.lines[r.goodLine]; var i = r.goodAt
    // on past what it fell from (a jump missed is a jump paid for with time, not a trap)
    var k = 0
    while (k < 60 && (0..6).any { val j = g.wrap(i + it); g.way[j] == Way.AIR || g.ring[j] || g.kicks.any { q -> val e = q.s - g.s[j]; e > -4 && e < q.run + 6 } }) { i = g.wrap(i + 3); k++ }
    putOnLine(b, r.goodLine, g.wrap(i + 3), 0.0, max(pace, 14.0))
    r.resets++
}

/** The player's pod has crashed ([side] which way it was thrown): the camera kicks, the count goes up. */
private fun crashed(s: Simulation, side: Int) {
    val r = s.race
    r.crashes++; r.crashCool = RACE_CRASH_COOL; r.lastCrash = s.elapsed
    s.hits++
    s.impact = IMPACT_DURATION
    s.impactSide = side
}

/** The angle (rad, + to the right) from a pod's nose to a point in space, as the pod sees it (its own up). */
private fun bearing(b: PodBody, px: Double, py: Double, pz: Double): Double {
    val o = b.race.orb
    tmpA.set(px - b.x, py - o.y - ORB_R, pz - b.z).flatten(o.up)
    tmpB.cross(o.nose, o.up)
    return atan2(tmpA.dot(tmpB), tmpA.dot(o.nose))
}

/** The steering towards a point [ahead] m (and a third of a second) on along the line it is on, [lane] (-1..1 of the half width) across it. */
fun lineSteer(b: PodBody, lane: Double, ahead: Double, gain: Double): Double {
    val sp = b.race.orb.spot; val l = RaceTrack.world.route.lines[sp.line]
    val j = l.at(l.s[sp.i] + ahead + b.race.speed * 0.30)
    l.point(j, lane * l.half[j], 0.0, tmpB); val x = tmpB.x; val y = tmpB.y; val z = tmpB.z
    return (bearing(b, x, y, z) * gain).coerceIn(-1.0, 1.0)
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

/** A computer pod's line across the way (-1..1) at its race time: slow waves, a little different for each. */
fun aiLane(time: Double, slot: Int, skill: Double): Double {
    val a = 0.52 - 0.16 * skill
    return (sin(time * (0.16 + 0.03 * slot) + slot * 1.7) * a + sin(time * 0.43 + slot * 2.9) * a * 0.35).coerceIn(-0.72, 0.72)
}

private const val AI_CLEAR = 1.7    // (m) beside a trunk's bark that a computer pod wants to keep clear
private const val AI_PROBE = 4.0    // (m) between the points it tries along a way

/** The trunks round and ahead of a computer pod, a few seconds of way. */
private fun aiGather(s: Simulation, rv: Rival) {
    val list = rv.near; list.clear()
    if (rv.race.orb.held) return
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

/** How far (m, up to [len]) a straight way from the pod towards [h] runs before a trunk stands on it; [len] when it is clear. */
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
        d += AI_PROBE
    }
    return len
}

/**
 * The computer pilot's plan for the frame: it aims for a point on its way ahead, on its own lane, with the Follow orb's living winding on top (none in a loop, a pipe
 * or the air); where trunks stand it takes the clearest of seven ways round that. At a fork each pilot makes up its mind anew every lap.
 */
private fun aiPlan(rv: Rival, skill: Double, dt: Double) {
    val rr = rv.race; val o = rr.orb; val w = RaceTrack.world; val route = w.route
    val ahead = 15.0 + 8.0 * skill; val gain = 1.9 + 0.7 * skill
    val sp = o.spot; val here = route.lines[sp.line]
    var li = sp.line; var from = here.s[sp.i]
    if (li == 0) for ((k, b) in route.branches.withIndex()) {
        val a = b.main[0]; val c = b.main[b.n - 1]
        if (rr.arc > a - 5 && rr.arc < (a + c) / 2 && hash(rv.spec.slot * 31 + rr.lap, k, 7717) < 0.42) { li = k + 1; from = b.s[route.atMain(b, rr.arc)] }
    }
    val l = route.lines[li]
    val j = l.at(from + ahead + rr.speed * 0.30)
    var lane = rv.lane
    // a kicker on one side of the way: lined up for it, or clear past it
    for (q in l.kicks) if (q.half > 0) { var e = q.s - from; if (l.closed && e < 0) e += l.length; if (e in 0.0..110.0) lane = (if (rv.spec.slot % 2 == 0) q.lane else -q.lane) / l.half[j] }
    l.point(j, (lane * l.half[j]).coerceIn(-(l.half[j] - 2.2), l.half[j] - 2.2), 0.0, tmpB)
    val x = tmpB.x; val y = tmpB.y; val z = tmpB.z
    var turn = bearing(rv, x, y, z)
    var free = 60.0; var blocked = false
    if (!o.held && o.up.y > 0.8) {
        val edge = 1.0 - ease01((abs(sp.side) / here.half[sp.i] - 0.45) / 0.35)
        turn -= rv.life.bias(dt, rr.time, rv.life.free, edge) * (if (o.air > 0) 0.0 else ease01((here.half[sp.i] - 7.0) / 7.0))
        if (rv.near.isNotEmpty()) {
            val len = (rr.speed * 1.1).coerceIn(14.0, 46.0)
            var best = turn; var bestCost = Double.MAX_VALUE
            for (k in -3..3) {
                val t = turn + k * 0.16; val f = aiBlocked(rv, rv.heading - t, len)
                val cost = (len - f) * 1.5 + abs(k) * 1.4 + abs(t) * 3.0
                if (cost < bestCost) { bestCost = cost; best = t; free = f }
            }
            turn = best; blocked = free < len * 0.5
        }
    }
    rv.life.free = free
    rv.aiSteer = rv.life.slewed((turn * gain).coerceIn(-1.0, 1.0), dt, blocked || o.held || here.half[sp.i] < 9)
    rv.aiDrive = 1.0
}

/** A computer pod against the trunks it has gathered. */
private fun aiTrunks(rv: Rival, sub: Double) {
    for (t in rv.near) trunk(rv, t, sub)
}

/** One orb against one trunk: out of the bark and rolled off along it ([OrbMotion.roll]). The speed into it (m/s), 0 when they do not touch. */
private fun trunk(b: PodBody, t: Tree, sub: Double): Double {
    val (ax, az) = t.collisionRadii
    val need = (ax + az) * 0.5 + POD_RADIUS
    val dx = b.x - t.x; val dz = b.z - t.z
    if (abs(dx) >= need || abs(dz) >= need) return 0.0
    val d = hypot(dx, dz)
    if (d >= need) return 0.0
    val o = b.race.orb; val g = RaceTrack.world.terrain.height(t.x, t.z)
    if (o.y > g + 15.0 * t.scale || o.y < g - 4.0) return 0.0
    val nx = if (d > 1e-6) dx / d else 1.0; val nz = if (d > 1e-6) dz / d else 0.0
    b.x += nx * (need - d); b.z += nz * (need - d)
    val hit = OrbMotion.roll(o, nx, nz, b.race.steerNow, sub, work)
    if (hit > 0) b.heading = atan2(-o.nose.x, -o.nose.z)
    return hit
}

/** A touch of weight (a trunk, another pod): the orb slides apart in glitch and the lens kicks at the same moment (the Woodland catch, the kick not held back until the glitch is over). */
private fun podTouchFx(s: Simulation) {
    if (s.foCaughtT < 0.0) s.foCaughtT = 0.0
    s.foKick = 0.0
}

/**
 * The player's orb against the trunks near it: it rolls off the bark and keeps its speed. Only a hard touch ([TREE_GLITCH_MIN]) is felt: the orb slides apart
 * in glitch; a harder one ([TREE_CRASH]) counts as a crash, kicks the camera and buzzes.
 */
private fun podCrash(s: Simulation, sub: Double) {
    val r = s.race
    for (t in s.nearRunner.get(s, s.x, s.z)) {
        val n = trunk(s, t, sub)
        if (n > TREE_GLITCH_MIN && r.crashCool <= 0) {
            r.crashCool = RACE_CRASH_COOL
            if (s.foCaughtT < 0.0) s.foCaughtT = 0.0   // the orb's glitch (the lens keeps still: 3.0.0)
            if (n > TREE_CRASH) {
                r.crashes++; r.lastCrash = s.elapsed
                s.hits++
                s.impact = IMPACT_DURATION; s.impactSide = if ((s.x - t.x) * cos(s.heading) - (s.z - t.z) * sin(s.heading) >= 0) 1 else -1
            }
        }
    }
}

/** Where on the course a pod is: laps, the line, the pads, the finish; for the player ([s] given) the result after the coast. */
private fun progress(b: PodBody, s: Simulation?) {
    val r = b.race; val t = RaceTrack
    val at = r.arc
    if (t.closed) {
        val len = t.length
        if (at > len * 0.4 && at < len * 0.6) r.halfway = true
        // over the line (from the end of the course into its start). The first time is from the grid: the clock already runs from the go, so lap 1 is timed from the
        // go. After that a lap counts only with the far side done (no lap from reversing over the line).
        if (r.lastArc > len * 0.9 && at < len * 0.1) {
            if (!r.crossed) r.crossed = true
            else if (r.halfway && !r.finished) lapDone(r, t.laps)
            r.halfway = false
        }
    } else {
        if (!r.crossed && at >= t.start) r.crossed = true
        if (r.crossed && !r.finished && at >= t.goal) lapDone(r, 1)
    }
    r.lastArc = at
    // boost pads: running over one starts a boost (each pad once per pass)
    r.onPad = false
    val sp = r.orb.spot
    if (r.orb.air <= 0.0) for ((k, p) in t.world.placed.pads.withIndex()) {
        if (p.line != sp.line) continue
        val l = t.world.route.lines[p.line]; var d = l.s[sp.i] - p.s
        if (l.closed) { if (d > l.length / 2) d -= l.length else if (d < -l.length / 2) d += l.length }
        if (abs(d) < PAD_LEN / 2 && abs(sp.side - p.lane) < PAD_HALF + 0.8) { r.onPad = true; if (r.lastPad != k) { r.turbo = RACE_TURBO_TIME; r.lastPad = k } }
        else if (abs(d) > 60 && r.lastPad == k) r.lastPad = -1
    }
    // after the finish the player's pod coasts on, then the result shows (the menu, with the times); the computer pods still out there get the time they are heading for
    if (s != null && r.finished && r.coast >= RACE_FINISH_COAST && s.phase == Phase.RUNNING) {
        finishAiRivals(s)
        s.phase = Phase.FALLEN; s.phaseTime = 0.0
    }
}

private fun lapDone(r: RaceState, laps: Int) {
    val lapTime = r.time - r.lapStart
    r.lastLap = lapTime
    if (r.bestLap < 0 || lapTime < r.bestLap) r.bestLap = lapTime
    r.lap++
    r.lapStart = r.time
    if (r.lap >= laps) { r.finished = true; r.finishTime = r.time }
}

/** The computer pods still racing when the player's race is over: the time each would come in at, at the pace it has kept so far. */
fun finishAiRivals(s: Simulation) {
    for (rv in s.rivals) {
        val r = rv.race
        if (rv.spec.kind != RivalKind.AI || r.finished) continue
        val done = r.progress().coerceAtLeast(1.0); val pace = (done / max(r.time, 1.0)).coerceIn(10.0, 60.0)
        r.finishTime = r.time + (RaceTrack.total - done).coerceAtLeast(0.0) / pace
        r.finished = true; r.lap = RaceTrack.laps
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
    return sorted.mapIndexed { k, e -> Standing(e.id, e.name, k + 1, if (e.r.finished) e.r.finishTime else -1.0, min(e.r.lap, RaceTrack.laps), e.me, e.colour, e.out) }
}

/** m:ss.cc for a time in seconds ("-" when there is none yet). */
fun raceClock(t: Double): String {
    if (t < 0) return "-"
    val cs = (t * 100).toLong()
    val m = cs / 6000; val sec = (cs / 100) % 60; val c = cs % 100
    return "$m:${sec.toString().padStart(2, '0')}.${c.toString().padStart(2, '0')}"
}
