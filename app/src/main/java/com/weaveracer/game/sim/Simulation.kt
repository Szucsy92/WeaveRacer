/*
 * Weave Racer - sim/Simulation.kt
 * Pure game logic, no Android imports (SimulationTest, FollowBehaviorTest, ...): levels and paces, the world (forest
 * layout, terrain, secrets, gates, black holes), collisions, power-ups, the run step, the Follow orb (intro, behaviours,
 * pace, look-ahead steering, escapes, catches), the Survive orb, tilt calibration and the day cycle. Sections are
 * marked with '// ---- name ----' banners.
 */
package com.weaveracer.game.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

// ---------------------------------------------------------------------------------------------
// Pure game logic. No Android imports: this file is covered by JVM unit tests (see SimulationTest).
// ---------------------------------------------------------------------------------------------

const val CELL = 6.0
const val RADIUS = 13
const val RACE_RADIUS = 15   // the pod modes' window of trees (cells): the fog is further out there (see GameRenderer.racePush), and the pod is fast
const val FOG_END = 38.0
const val IMPACT_DURATION = 0.5
const val MAX_IMPACTS = 5   // the 5th tree hit ends the run: four can be survived
const val PAUSE_SLOW = 0.7
const val RESUME_TIME = 1.3
const val EXIT_TIME = 0.9

enum class PauseState { NONE, SLOWING, PAUSED, RESUMING, EXITING }
enum class Phase { MENU, AWAKENING, RUNNING, FALLING, FALLEN }
enum class Difficulty { EASY, NORMAL, HARD }
enum class GameMode { CLASSIC, SURVIVE, FREEROAM, FOLLOW, RACE, RIDE }   // (RACE: the pod race on the course, RIDE: the free ride in the open world; Race.kt, World.kt)

/** The two modes of Weave Racer: a pod (the others are the runner's). */
val GameMode.pod get() = this == GameMode.RACE || this == GameMode.RIDE
enum class PowerUpType { FREEZER, GHOST, SHOCKWAVE, BOOST }
enum class ForestMood { MANUAL, AUTO }
/** The Christmas theme: AUTO turns it on from 24 December to 31 December by itself; ON / OFF force it (for testing). */
enum class ChristmasMode { AUTO, ON, OFF }
enum class SecretType { SPIRAL, RING }
enum class SurviveStage { LIT, DYING, DARK, RED }

class Tree(val x: Double, val z: Double, val scale: Double, val id: String) {
    private var radii: Pair<Double, Double>? = null
    // Calculated once, on first use by a collision check (the shadow ring's trees are never collided with).
    val collisionRadii: Pair<Double, Double> get() = radii ?: treeCollisionRadii(this).also { radii = it }
}
/**
 * The trees close to one moving point (the runner, or the Follow orb), kept between steps. [get] returns a list that holds every tree within
 * [need] metres of the point asked about, in the order of [Simulation.trees]: a loop over it with its own distance test visits the same trees
 * in the same order as the loop over all of them did, so nothing in the behaviour changes, but on a dozen trees instead of the whole window.
 * The list is gathered again only when the point is more than [slack] metres from where it was gathered, or the forest itself was replaced.
 */
class NearTrees(private val reach: Double, private val slack: Double) {
    /** How far from the asked-about point every tree is guaranteed to be in the list. */
    val need: Double get() = reach - slack
    private val list = ArrayList<Tree>(48)
    private var cx = 0.0; private var cz = 0.0
    private var rev = -1

    fun get(s: Simulation, x: Double, z: Double): List<Tree> {
        val dx = x - cx; val dz = z - cz
        if (rev != s.treesRev || dx * dx + dz * dz > slack * slack) {
            list.clear()
            val r2 = reach * reach
            val all = s.trees
            for (i in all.indices) {
                val t = all[i]
                val ex = t.x - x; val ez = t.z - z
                if (ex * ex + ez * ez <= r2) list.add(t)
            }
            cx = x; cz = z; rev = s.treesRev
        }
        return list
    }
}
class PowerUp(var x: Double, var z: Double, val type: PowerUpType, val id: String)
class Secret(val x: Double, val z: Double, val type: SecretType, val id: String)
class Gate(val x: Double, val z: Double, val angle: Double, val id: String)
/** A black hole: it tosses him about for a while and he comes out where he is, in the next universe; the holes are the same in every one (4.1.0). */
class BlackHole(val x: Double, val z: Double, val id: String)
/** A ring lying flat on the ground: dive in head first, come out on the far side upright, in the other time of day. */
class DayGate(val x: Double, val z: Double, val id: String)
class Spore(
    val x: Double,
    val z: Double,
    val groundY: Double,
    val h: Double,
    val phase: Double,
    val strength: Double,
)

class Point(val x: Double, val z: Double)

const val POWERUP_START = 100.0
const val POWERUP_DURATION = 5.0

/** The Ghost's x-ray of the orbs at the very end of the effect (it starts at 1): see [ghostXray]. */
const val GHOST_XRAY_END_DIM = 0.35

/**
 * How strongly the power-up orbs and the Follow orb are seen through the wood (0..1). Only while the Ghost is on, when the trees are see-through: it dims
 * from 1 to [GHOST_XRAY_END_DIM] as the effect runs out and goes with the trees' own fade [ghostK] (the engine's, eased over the last 1.6 s), so it never
 * pops off. Without the Ghost it is 0: the orbs are never seen through a trunk otherwise.
 */
fun ghostXray(ghostK: Double, powerUp: PowerUpType?, powerUpTime: Double): Double {
    if (ghostK <= 0.0) return 0.0
    val left = if (powerUp == PowerUpType.GHOST) ((POWERUP_DURATION - powerUpTime) / POWERUP_DURATION).coerceIn(0.0, 1.0) else 0.0
    return ghostK.coerceAtMost(1.0) * (GHOST_XRAY_END_DIM + (1.0 - GHOST_XRAY_END_DIM) * left)
}
const val BOOST_FAST = 1.30    // the lemon-yellow Boost orb: +30 % on his pace (4.0.2; was 1.35, before that 1.25) (whatever it is at the moment) for POWERUP_DURATION, and the Follow orb's with him
const val CLASSIC_TURN = 1.7   // Classic and Survive: how fast the heading turns at full steering (rad/s); there is no limit to the heading any more, he may go any way
const val FREEZER_SLOW = 0.55   // the Freezer orb slows the runner to this share of his pace (and the Follow orb with him)
const val POWERUP_GAP = 120.0
const val SHOCKWAVE_FULL = FOG_END + 6
const val SHOCKWAVE_REACH = 0.75
const val SHOCKWAVE_AHEAD = SHOCKWAVE_FULL * SHOCKWAVE_REACH
const val SHOCKWAVE_SIDE = 7.0
const val SHOCKWAVE_SPREAD = 1.25
const val SHOCKWAVE_WAVE = 1.5
const val SHOCKWAVE_SPEED = SHOCKWAVE_AHEAD / SHOCKWAVE_WAVE
const val SHOCKWAVE_GAP = 1.6
const val SHOCKWAVE_RINGS = 3
val SHOCKWAVE_LOOKAHEAD = doubleArrayOf(0.45, 0.72, 1.0)
const val SHOCKWAVE_DISSOLVE = 0.8
const val SHOCKWAVE_COMMIT = 0.35

const val SURVIVE_DARK_AT = 10.0
const val LIGHTS_DIE = 1.2
const val SURVIVE_RED_DELAY = 0.5   // the red light and the threat sound start this long (s) after the orb has rushed by and is gone
const val SURVIVE_ORB_START = 0.45  // Survive intro: the red orb comes at him from ahead from this survive time on (s), in the dying light...
const val SURVIVE_ORB_SPEED = 0.75   // the pace of the Survive orb against the old one (it came in too fast): the same path, 1/0.75 of the time
const val SURVIVE_ORB_TIME = 2.5 / SURVIVE_ORB_SPEED    // ...weaves between the trunks, rushes past him on one side and is gone behind him half a second before the dark pause ends (s); then the red glow and the threat sound start
const val DARK_PAUSE = SURVIVE_ORB_START + SURVIVE_ORB_TIME + SURVIVE_RED_DELAY - LIGHTS_DIE   // (the dark lasts until the orb is gone, plus the calm)
const val SURVIVE_ORB_FAR = 38.0    // it starts this far ahead of him (m, at the edge of the fog), and ends this far behind
const val SURVIVE_ORB_SHOW = 26.0   // the lens kick and its sound fire when it is this far ahead (m)
const val SURVIVE_ORB_BEAM = 2.7    // how far abeam of him it passes (m)
const val FREEROAM_TURN = 1.5

// Follow mode: a red orb leads the way, the runner has to keep up with it wherever it goes.
const val GHOST_EXIT_MAX = 1.0   // the Ghost orb lasts this much longer (s) at most while he is still inside a trunk when it runs out

const val FOLLOW_START = 14.0   // the orb's distance ahead of the runner at the start (m)
const val FOLLOW_GAP = 8.5      // the gap it keeps when all goes well: it slows when the runner falls behind, hurries when he closes in
const val FOLLOW_PLANS = 3      // how many different routes the orb can take (one is chosen at the start of every run, never the same twice in a row)
const val FOLLOW_FAIL = 34.0    // farther behind than this and the orb is lost: the run is over (m)...
const val FOLLOW_LOST_CONE = 1.05   // ...but only when he is not following it: while it is within this (rad, 60 deg) of his heading he is after it, and it waits for him...
const val FOLLOW_LOST_GRACE = 3.0   // ...for this long (s) beyond FOLLOW_FAIL (it slows hard meanwhile, so a runner who keeps after it is back in range well before)...
const val FOLLOW_LOST_TURN = 0.5    // ...while a runner who is not heading at it loses it after this long (s) beyond FOLLOW_FAIL (a dodge of a trunk is not a turn away)...
const val FOLLOW_FAIL_HARD = 44.0   // ...and farther than this it is lost whatever he does (m)
// Far ahead it eases off so he can come back to it (the run log: after a catch it ran off to 23-25 m and then kept exactly his top pace for 80 s,
// the gap never closed, and a small turn at 25 m ended the run although he was right behind it). Its pace floor (his own pace near him) drops:
const val FOLLOW_FAR_SPAN = 9.0     // ...from FOLLOW_SAFE_GAP over this many m (m)...
const val FOLLOW_FAR_EASE = 0.10    // ...by this share of his pace (at 24 m it goes 0.90 x his pace: he gains 1.5 m/s at the top speed)...
const val FOLLOW_RETURN_FROM = 26.0 // ...and from this gap (m) on, nearing FOLLOW_FAIL, by this much more over 6 m: it comes back to him
const val FOLLOW_RETURN_EASE = 0.08
const val FOLLOW_CATCH = 7.4    // closer than this and the orb is "nearly caught": lens kick, and it darts off in a new direction (m)
const val FOLLOW_BOOST_RATIO = 1.00   // while the runner has the Boost orb the Follow orb does not sprint away from him: its pace is at most this share of his normal pace (he is 30 % faster, so he can catch it; 4.0.4: 1.00, was 1.04 - a little easier to catch)
const val FOLLOW_CATCH_FX = 0.25      // (was 0.5) a catch: the orb slides apart once in green and purple glitch and together again, for this long (s); it keeps pace with him meanwhile
const val FOLLOW_CATCH_REARM = 12.0   // after a catch it can be caught again only once the gap has been this large (m)...
const val FOLLOW_CATCH_RUN = 6.0      // ...and once it has formed again (the lens kicks then) it runs for its life for this long (s), the Boost cap off...
const val FOLLOW_CATCH_FAR = 14.0     // ...aiming this much farther ahead than its cruise gap (m)...
const val FOLLOW_CATCH_SPRINT = 0.30  // ...up to this much faster than he really goes (share of his pace, the Boost orb's included)...
const val FOLLOW_RUNOFF_BRAKE = 2.5  // (m/s2) the run off after a catch eases down to his pace by its aim at this rate
const val FOLLOW_FAR_DEC = 10.0      // farther than it wants to be it may brake this hard (m/s2): when his Boost ran out it went on at its boosted pace for 2 s (+8 m)
const val FOLLOW_CATCH_MAX_GAP = 22.0 // ...but never aiming farther than this (m), and past its aim no faster than he is (4.0.1: the run log of 05:13 had it
                                      // run off at 30 m/s - 1.3 x his boosted pace - for 2.5 s, to 34 m: lost)
const val FOLLOW_CATCH_COOLDOWN = 3.5   // seconds before it can be nearly caught again
const val FOLLOW_TURN_RATE = 1.5     // the fastest it turns while running (rad/s): what the runner can do himself (FREEROAM_TURN at full steering), so its arcs look like his
const val FOLLOW_TURN_ACCEL = 2.2    // and how fast its turning rate may change (rad/s^2): arcs start and end gently, never as a kink
const val FOLLOW_SWING = 3.0         // how quickly a dart swings it round (1/s): a curve of about half a second, not a snap
const val FOLLOW_SWITCH_MIN = 5.0    // the orb changes its route character every FOLLOW_SWITCH_MIN .. +FOLLOW_SWITCH_SPAN seconds...
const val FOLLOW_SWITCH_SPAN = 6.5
const val FOLLOW_BLEND = 4.5         // ...by crossfading into the next plan over this long (s), so a new character never shows as a kink
const val FOLLOW_ROUTE_GAIN = 0.68    // how much of the route waves' turning wish is used: at 1.0 their headings swung +-80 deg and more (0.8 rad/s at 0.55 rad/s), which looked as winding; 0.45 keeps the character, with gentle arcs
const val FOLLOW_PLAN_EASE = 2.1     // how quickly the route's turning wish is low-passed (1/s): no sudden wish, no sharp turn
const val FOLLOW_SNAP_RATE = 1.8     // the fastest a dart / escape swing turns the heading (rad/s)
const val FOLLOW_RHYTHM = 3.0        // the gap it wants swings by this much (m, up to 1.45 x with the slow wave) round the cruise gap: it comes in and drifts out again, about every 12 s
const val FOLLOW_RHYTHM_W = 0.5      // ...at this angular speed (rad/s); a slow wave of the old kind (0.17) rides on it
const val FOLLOW_DEEPEN = 1.8        // after the intro the orb eases this much farther ahead (m) over ~9 s, as if it went deeper into the forest
const val FOLLOW_FAST_CATCH = 0.5    // at full speed the "nearly caught" distance is this much larger (share): a fast game does not let him come as close
const val FOLLOW_FAST_GAP = 2.5      // ...and the gap the orb keeps is this much larger (m)
const val FOLLOW_GRID_CELL = 0.5     // the escape planner's grid: cell size (m)...
const val FOLLOW_GRID_N = 72         // ...and cells along a side (a 36 m window round the orb)
const val FOLLOW_PATH_MAX = 160      // the most waypoints of an escape path
const val FOLLOW_CLEAR = 0.70   // how far outside a trunk's collision edge the orb's centre always stays (m): the orb is only .46 wide, so it never touches the bark
const val FOLLOW_STUCK_CHECK = 0.4   // it is wedged when it has hardly moved over this many seconds although it is going at speed (shorter still in a fast game)
const val FOLLOW_LOOP_CHECK = 3.0    // it is going round in circles (a pocket of trunks it keeps circling in) when it got hardly anywhere over this many seconds...
const val FOLLOW_LOOP_RATIO = 0.2    // ...i.e. its net displacement is below this share of the path it covered meanwhile
const val FOLLOW_ESCAPE_TIME = 1.0   // after a wedge / loop escape its route waves are muted for this long (s), so it does not steer straight back into the pocket
const val FOLLOW_INTRO_AGE = 0.6     // foAge at the end of the intro (s): the route's ease-in (2.5 s) and the deepening start a little way in, so the first seconds do not feel like searching
// The turn episode: now and then, in the open, it turns off its course by about 12-45 deg (less near the runner) and then turns back by exactly as much (to the heading it had, not to
// the middle of anything), so it plays right and left without ever drifting away or coming at the runner.
const val FOLLOW_BAY_FREE = 8.0       // the way ahead is a bay when its free length is below this (m) for...
const val FOLLOW_GHOST_MAX = 3.0    // the dash never lasts longer than this (s), even while it is still inside a trunk's berth
const val FOLLOW_POCKET_N = 3        // the third planned way out of a pocket within FOLLOW_POCKET_WINDOW seconds of the last one is a dash through the trunks instead
const val FOLLOW_POCKET_WINDOW = 3.5
const val FOLLOW_GHOST_REST = 3.0   // after a dash another one is not the first resort for this long (s): a planned way out is tried first
const val FOLLOW_BAY_TIME = 0.3       // ...this long (s)
const val FOLLOW_SWAY = 0.41        // the always-present sway of its steering wish (rad/s)
const val FOLLOW_SWAY_W = 1.25       // its angular frequency (rad/s)
const val FOLLOW_W_GENTLE = 0.9      // a gentle arc is preferred to a sharp one when both are free: dodges start early and stay curved (was none)
const val FOLLOW_SAFE_GAP = 15.0     // from this gap (m) down the orb stops braking (bends, trunks ahead, escape paths) and starts to pick up pace; full push at FOLLOW_SAFE_GAP - 5
const val FOLLOW_CLOSE_PUSH = 0.14   // the pace it goes faster than the runner at full push (share): the gap grows again at once, the closest he comes stays ~10 m
const val FOLLOW_OPEN_TURN = 1.1     // the sharpest turn (rad/s) it takes while the way ahead is free (his own 90th percentile is ~1.0)
const val FOLLOW_EPI_RATE = 0.36      // the turning wish while it turns off and back (rad/s)
const val FOLLOW_EPI_MIN = 0.25       // the size of a turn off the course (rad, ~16 deg; x0.7 near the runner, x1.3 far from him)...
const val FOLLOW_EPI_SPAN = 0.18     // ...up to this much more
const val FOLLOW_EPI_PAUSE = 3.0      // the pause between two episodes (s)...
const val FOLLOW_EPI_PAUSE_SPAN = 4.5 // ...up to this much more
const val FOLLOW_EPI_GAP = 19.0       // no episode starts (and a running one ends) farther from him than this (m): the orb must not be able to get lost by one
const val FOLLOW_EPI_FREE = 20.0      // an episode starts only when the way ahead is free this far (m)
const val FOLLOW_EPI_BACK_MAX = 4.5   // the way back may take this long at most (s)
// The big swing (v11, the playtest "a bit boring after a long game: it could turn bigger after a longer straight"): once it has gone (nearly) straight for
// FOLLOW_BIG_AFTER s, it takes a turn episode of 29-46 deg instead of the usual 16-28, holds it only briefly and comes back to the heading it had. It starts only
// where the way ahead is free far and he is not close, never in a flee, an escape or while he has the Boost orb to catch it, so it is playful, not dangerous.
const val FOLLOW_STRAIGHT_BAND = 0.14  // it counts as going straight while its heading stays within this (rad, 8 deg) of where the count started
const val FOLLOW_BIG_AFTER = 2.2       // ...for this long (s)
const val FOLLOW_BIG_MIN = 0.45        // the size of a big swing (rad, 29 deg)...
const val FOLLOW_BIG_SPAN = 0.27       // ...up to this much more (46 deg)
const val FOLLOW_BIG_RATE = 0.54       // the turning wish while it swings off and back (rad/s; the runner's own liveliest is ~1.0)
const val FOLLOW_BIG_FREE = 26.0       // it starts only when the way ahead is free this far (m)
const val FOLLOW_BIG_GAP_MIN = 12.0    // ...and the runner is at least this far behind it (m)
const val FOLLOW_BIG_HOLD_MIN = 0.3    // it holds the new heading this long (s), plus up to FOLLOW_BIG_HOLD_SPAN far from him
const val FOLLOW_BIG_HOLD_SPAN = 0.9
const val FOLLOW_BIG_PAUSE = 3.0       // the next big swing is not due for this long (s), plus up to FOLLOW_BIG_PAUSE_SPAN (was 4.5 + 4.0: straights of 10-13 s were left, the pause was what held it back)
const val FOLLOW_BIG_PAUSE_SPAN = 3.0
const val FOLLOW_BIG_AGE = 6.0         // a big swing may come this soon (s) after the start (the small episodes wait 12 s): the first long straight came before 12 s
const val FOLLOW_WEAVE = 0.18          // the open-stretch weave: its turning rate amplitude (rad/s)
// (4.0.1: the winding is cut by ~10 %, the playtest's wish: FOLLOW_SWAY 0.46, FOLLOW_EPI_RATE 0.4, _MIN 0.28, _SPAN 0.2, FOLLOW_BIG_MIN 0.50,
// _SPAN 0.30, _RATE 0.60, FOLLOW_WEAVE 0.2 were all taken to 0.9 x)
const val FOLLOW_WEAVE_PERIOD = 3.4     // and its period (s)
const val FOLLOW_BIG_PULL_CUT = 0.8    // while it swings, the pull back to "straight away from him" is cut by this share (it would cancel a 30-45 deg swing)
const val FOLLOW_ESCAPE_PLAN_KEEP = 0.3   // the share of the route's low-passed turning wish that is kept when an escape ends: what built up in the pocket must not pull it back in
const val FOLLOW_GHOST_TTC = 0.4     // a pocket is not left by a planned way when the runner needs less than this long (s) to reach the orb: it slips straight on (the run log: planned at 8.5 m, he ran past)
const val FOLLOW_CORNER_LINE = 2.5   // ...and when even the dash's line runs into bark this near (m), it goes through the wood at once
const val FOLLOW_GHOST_PAST_W = 30.0  // a dash heading that would let him run past it (see ghostHeading): its cost per share of his pace it falls short
const val FOLLOW_CATCH_LET = 1.2    // (s) with the Boost on and him this near in time, no dash: it may be caught
const val FOLLOW_CORNER_TTC = 1.0   // cornered (way ahead blocked, hardly getting on) with him this near in time (s): the dash at once
const val FOLLOW_GHOST_REAIM_TTC = 0.9  // a dash pinned in the bark aims again only if he needs longer than this (s) to reach it; else it goes through the wood at once
const val FOLLOW_GHOST_SWITCH = 0.35  // ...and a way already being flown turns into the same straight dash when he gets that near
const val FOLLOW_CATCH_REACH = 3.0   // (m) he is "at" it (the dash and pocket checks count from here)
const val FOLLOW_CATCH_GRAB = 3.5    // (m) with the Boost orb he has caught it when the gap is this small (4.0.4: was the reach, 3.0 - a little more lenient)
const val FOLLOW_GHOST_SWING = 0.7  // the dash heads at most this far (rad, ~40 deg) off the way it faces: before 1.2, which threw it 11 m sideways in the run log
// The dash slips between two trunks that stand too close for its usual berth, never through the middle of one (the playtest: after a wedge it went
// through a trunk, where it had been stuck it could have gone between two). Its centre stays this far outside the bark (m): the orb (0.46 wide)
// brushes the bark on both sides of a narrow gap, so the slip is hardly seen. Only where the trunks really touch (it is pinned, see the wedge check)
// does it go through the wood.
const val FOLLOW_GHOST_SKIN = 0.06
const val FOLLOW_GHOST_CLEAR = FOLLOW_GHOST_SKIN - 0.16   // the berth (foClear) it keeps during the dash: the collision edge is PLAYER_COLLISION_RADIUS (0.16) outside the bark
const val FOLLOW_GHOST_PINNED = 0.3  // the dash got on less than this share of its pace in a wedge-check window: it is pinned (was 0.45, and at once)
const val FOLLOW_GHOST_OUT = 0.1     // out of the bark this long (s), a dash that went through the wood slips between the trunks again
const val FOLLOW_CLEAR_RETURN = 1.5  // after an escape its berth grows back to FOLLOW_CLEAR this fast (m/s), so it is eased off the bark, not shoved
// ---- v10: the escape mode ("soft"). The ordinary run is v7's: the trunk's collision edge plus a wide berth, the 11 arcs, the usual turning. The finer
// model below is used only for an ESCAPE: after a catch while the orb is still near the runner, and when it is wedged, in a bay, crawling or going round
// in circles (there it is the first thing tried, before a planned way out and before the dash). In it the orb's wall is the CORE of a trunk (FOLLOW_CORE of
// its bark radius, without the runner's collision margin) plus a smaller berth: it sinks into the bark between two close trunks, never into the middle of one.
// Every value below has a v7 twin (FOLLOW_CLEAR, FOLLOW_MARGIN, FOLLOW_GHOST_CLEAR, FOLLOW_W_GENTLE, FOLLOW_SNAP_RATE, FOLLOW_GUARD_GAP, the arcs) it moves from.
const val ORB_BODY_RADIUS = 0.23      // the drawn orb is 0.46 wide: its centre is never nearer to the bark than this (m), whatever the mode (see orbWall)
const val FOLLOW_CORE = 0.80          // the core of a trunk (share of its bark radius) that the orb never enters in the soft mode
const val FOLLOW_SOFT_CLEAR = 0.45    // the hard berth outside the core in the soft mode (m)
const val FOLLOW_SOFT_MARGIN = 0.50   // the berth outside the core it counts a way as free with in the soft mode (m)
const val FOLLOW_SOFT_GHOST_CLEAR = 0.10   // the dash's berth outside the core in the soft mode (m)
const val FOLLOW_COMFORT = 1.10       // the berth it would like to keep when it can (soft mode): only a cost (FOLLOW_W_COMFORT), never a wall
const val FOLLOW_W_COMFORT = 1.6
const val FOLLOW_SOFT_W_GENTLE = 1.2  // soft mode: a gentle arc is preferred even more (v7: FOLLOW_W_GENTLE)
const val FOLLOW_SOFT_SNAP_RATE = 1.0 // soft mode: the fastest a swing turns the heading (rad/s; v7: FOLLOW_SNAP_RATE)
const val FOLLOW_SNAP_MAX = 1.2       // the most a touch of a trunk stores as a swing (rad) ...
const val FOLLOW_SOFT_SNAP_MAX = 0.6  // ... in the soft mode
const val FOLLOW_SOFT_GUARD_GAP = 8.0 // soft mode: it cannot be run past inside this gap (m; v7: FOLLOW_GUARD_GAP)
const val FOLLOW_LAT_ACC = 12.0       // soft mode, in the open: its sideways acceleration (m/s^2) is at most this: turning rate <= this / pace
const val FOLLOW_LAT_ACC_ROOM = 18.0  // soft mode, a trunk within 20 m but room to turn (the full rate is for being cornered only)
const val FOLLOW_SOFT_GAP = 18.0      // after a catch the soft mode holds while the orb is nearer to the runner than this (m)
const val FOLLOW_SOFT_HOLD = 0.6      // ... and this long (s) after the reason is gone; a planned way out and a dash hold it as well
const val FOLLOW_SOFT_TIME = 2.5      // the first try when wedged: the soft mode for at least this long (s)
const val FOLLOW_SOFT_FREE = 8.0      // the first try worked when the way ahead is free at least this far (m, or 0.75 s of its pace)
const val FOLLOW_SOFT_OUT = 1.0       // the soft mode fades out at this rate (1/s): the berth widens again gradually, no shove
// Pinned twice in a dash (the trunks really touch), it may sink into the bark of the pair, but never into the middle of one: its centre stays outside a
// core of this share of each trunk's bark radius (the playtest, 972 m: it went through the wood like a ghost). Head-on at a core it turns up to
// FOLLOW_GHOST_ROUND (rad) off the way it flies and runs round it.
const val FOLLOW_GHOST_CORE = 0.55
const val FOLLOW_GHOST_ROUND = 0.4
const val FOLLOW_GHOST_TIME = 1.8    // how long the last-resort escape may slip through trunks (s); its path ends exactly then
const val FOLLOW_NO_BACK = 1.7       // while the runner is within FOLLOW_NO_BACK_RANGE, an escape never aims more than this far (rad, ~97 deg) off the way straight away from him
const val FOLLOW_AWAY_PULL = 2.0     // its steering is pulled back towards "straight away from the runner" (rad/s per rad) once its heading is more than ~20 deg off that, so it never turns back to meet him
const val FOLLOW_MATCH = 0.85        // the orb never turns sharper than this share of what the runner can (FREEROAM_TURN at his pace, scaled by how fast it goes against him): its arc must be one he can follow. Its ordinary steering, a dart's swing and a slide round a trunk share this one budget (they used to add up to twice the runner's rate, so he could not follow a dart and it went by beside him); an escape out of a pocket is exempt
const val FOLLOW_RATIO_MIN = 0.95    // its pace against the runner's: never below this (below ~0.9 it was waiting for him and he ran up to it and past it)...
const val FOLLOW_RATIO_MAX = 1.22    // ...and never above this (it used to sprint away at 1.5-2.7 x and be lost; nothing goes that much faster than the one it leads)
// The three behaviours of the Follow orb, chosen by its distance from the runner (with hysteresis, so it never flickers between them):
//   FOLLOW_WIND  (far)   it winds, with the route waves at their full strength, and keeps the cruise gap;
//   FOLLOW_DRIFT (middle) it lets him come closer: a straight, calm way at his pace (never slower: it does not wait for him);
//   FOLLOW_FLEE  (near)  it flees straight away from him, harder the nearer he is, opening the gap again; no weave, no turning back, never past him.
const val FOLLOW_WIND = 0
const val FOLLOW_DRIFT = 1
const val FOLLOW_FLEE = 2
const val FOLLOW_FLEE_IN = 1.15     // it starts to flee nearer than this share of the catch distance...
const val FOLLOW_FLEE_OUT = 1.6    // ...and stops when he is farther than this share
const val FOLLOW_WIND_IN = 3.0     // it starts to wind when the gap is more than this above the cruise gap (m)...
const val FOLLOW_WIND_OUT = 1.0    // ...and stops when it is less than this above it
const val FOLLOW_DRIFT_GAP = 1.25   // in DRIFT it aims for this share of the catch distance: it lets him close in to about here
const val FOLLOW_FLEE_GAP = 2.0    // in FLEE it aims for the cruise gap plus this (m)
const val FOLLOW_LEAD_FROM = 0.35   // the aim is bent towards the runner's heading once the orb is more than this many rad off it...
const val FOLLOW_LEAD_GAIN = 1.0    // ...by this much per rad beyond that...
const val FOLLOW_LEAD_WIDE = 0.8     // the extra bend (rad) allowed far from him...
const val FOLLOW_LEAD_WIDE_FROM = 17.0 // ...from this gap (m) on
const val FOLLOW_LEAD_MAX = 0.6     // ...and by 0.6 rad (35 deg) at most
const val FOLLOW_FLEE_AWAY = 1.0   // in FLEE the look-ahead charges this much more for a heading off "straight away from the runner"
const val FOLLOW_GAP_GAIN = 0.04     // how much its pace follows the gap: 1 m short of the gap it wants is +4 % (1 m too far, -4 %); quick enough to follow the rhythm above
const val FOLLOW_BEND = 0.18         // it eases up to this much into a bend (share of the pace), as a runner does
const val FOLLOW_ACC = 3.5           // the most it speeds up (m/s^2) and...
const val FOLLOW_DEC = 5.0           // ...slows down (m/s^2): a pace that is eased in and out, never a jump
const val FOLLOW_SPEED_TAU = 0.5     // the time constant (s) with which its pace follows the wanted pace, inside those limits
const val FOLLOW_LOOK0 = 10.0        // how far ahead it looks for trunks: this much (m) plus FOLLOW_LOOK1 per m/s of its pace (at most FOLLOW_LOOK_MAX): it sees a bay long before it is in it
const val FOLLOW_LOOK1 = 1.8
const val FOLLOW_LOOK_MAX = 34.0
const val FOLLOW_LAG = 0.5           // a turn it picks takes this long (s) to build up (its turning rate follows with a lag): the look-ahead plays its arcs with that lag
const val FOLLOW_MARGIN = 0.80       // the berth (m) it plans with round every trunk (the hard berth, FOLLOW_CLEAR, is a little smaller)
const val FOLLOW_W_OPEN = 1.4        // (in an open spell) a way that keeps FOLLOW_OPEN_BERTH clear of every trunk is worth this much more than one that grazes them
const val FOLLOW_OPEN_BERTH = 1.6    // ...the berth (x the trunk's margin wall) that counts as clear
const val FOLLOW_OPEN_SHARE = 0.55   // the share of open spells...
const val FOLLOW_OPEN_SPELL = 5.0    // ...each lasting this long (s)...
const val FOLLOW_OPEN_SPAN = 5.0     // ...plus up to this much
const val FOLLOW_W_FREE = 8.0        // what a way is worth: how far it is free (most), ...
const val FOLLOW_W_AWAY = 1.2        // ...how little it leads back towards the runner, ...
const val FOLLOW_W_PLAN = 0.6        // ...how well it fits the route's wish, ...
const val FOLLOW_W_REVERSE = 1.6     // turning the other way than the turn it is on costs this much (a dodge round one trunk is not followed by a swing back for the next: it keeps its arc)
const val FOLLOW_W_DEEP = 3.0        // ...how deep an arc that ends at a trunk would go into its berth (a graze is nearly free, straight into it costs this much), ...
const val FOLLOW_CORNER_FREE = 4.0  // the best arc is free for less than this (m, or half a second of its pace): it is cornered and takes the sharpest free-most arc
const val FOLLOW_W_STEADY = 0.8      // ...and how little it changes the turn it is on
const val FOLLOW_REPLAN = 0.2        // it chooses its turn again this often (s)
const val FOLLOW_OMEGA_TAU = 0.32    // its turning rate follows the chosen turn with this time constant (s)
const val FOLLOW_ROLL_MAX = 220      // the most trunks the look-ahead takes into account
const val FOLLOW_WALL_DEC = 7.5      // with no free arc round a trunk close ahead it brakes this hard at most (m/s^2)...
const val FOLLOW_WALL_PLAN = 6.0     // ...to the pace at which, braking this hard (m/s^2), it would stop just short of the bark...
const val FOLLOW_WALL_MIN_V = 1.5    // ...plus this (m/s): slow enough for a tight arc round it, never a dead stop
const val FOLLOW_WALL_ROOM = 0.5     // it brakes for a trunk only while its best arc is free at least this far (m)...
const val FOLLOW_WALL_TIME = 0.8     // ...and for this long (s) at most in a row
const val FOLLOW_CRAWL_RATIO = 0.5   // slower than this share of his pace...
const val FOLLOW_CRAWL_TIME = 0.6    // ...for this long (s): it is crawling, and plans a way out (or dashes)
const val FOLLOW_REGAIN_AHEAD = 2.0  // less than this far ahead of him (m)...
const val FOLLOW_REGAIN_BRG = 1.3    // ...or more than this off his heading (rad, ~75 deg): it is beside or behind him, out of sight, and comes back in front
const val FOLLOW_REGAIN_LEAD = 10.0  // it aims at a point this far (m, plus the gap; 14-30 m) ahead of him on his way...
const val FOLLOW_REGAIN_SIDE = 2.5   // ...this far (m) to the side it is on, so it overtakes him beside him, never across his face
const val FOLLOW_REGAIN_SPRINT = 1.2 // ...at this x his pace at least
const val FOLLOW_RUNOFF_WISH = 0.15  // the share of the route's turns while it runs off straight after a catch (it goes straight ahead of him)...
const val FOLLOW_RUNOFF_STRAIGHT = 1.8 // ...for this long (s) after it has formed again; then over FOLLOW_RUNOFF_EASE (s) its winding comes back for the rest of the run off
const val FOLLOW_RUNOFF_EASE = 0.8
const val FOLLOW_GUARD_GAP = 6.0    // in front of him and nearer than this (m), unless it is his to catch, it cannot be run past:...
const val FOLLOW_GUARD_RATIO = 1.12 // ...it goes this much faster than he really goes (his Boost included)...
const val FOLLOW_GUARD_ACC = 8.0    // ...speeding up this hard at most (m/s^2, the most a runner can; at the catch itself it takes his pace at once, hidden by the glitch), with no braking for anything
const val FOLLOW_PATH_BACK = 1.5     // a way out never leads farther back along his way than this (m) from where the orb is...
const val FOLLOW_PATH_MAX_OFF = 1.3  // ...and it is given up once it has turned the orb more than this (rad, 75 deg) off his heading
const val FOLLOW_AWAY_MAX_OFF = 1.05 // its "away" heading is never more than this (rad, 60 deg) off his heading (40 deg kept it in sight, but squeezed it into the trunks more often)
const val FOLLOW_PATH_GIVE_UP = 0.4   // a way out it cannot turn into (its target stays > 1 rad off its heading this long, s) is given up: before 0.9 s, which was a lap round the trunk
const val FOLLOW_ESCAPE_TURN = 0.45   // (was 0.6: the run log of 17:45 had it circling a trunk at 2.15 rad/s for 1.5 s) an escape may turn this much faster than FOLLOW_TURN_RATE (rad/s, more in a fast game): still the arc of a runner, not a snap...
const val FOLLOW_ESCAPE_GAIN = 1.9   // how hard an escape steers at the way it follows (turning rate per rad of error; was 2.5: it snapped to full turn at a small error, which read as robotic)
const val FOLLOW_BLOCKED = 3.5       // the free way ahead is this short or shorter (m): it is blocked, and an escape is planned at once, not after the quiet time
const val FOLLOW_ESCAPE_ACCEL = 4.0  // ...and its turning rate changes this fast at most (rad/s^2)
const val FOLLOW_NO_BACK_TIGHT = 0.8   // the escape first looks for a way within this (rad, ~46 deg) of straight away; only if there is none does it widen to FOLLOW_NO_BACK
const val FOLLOW_ESCAPE_BACK_COST = 1.2    // an escape path pays this much extra (x the step) for a step towards the runner: going back out the way it came in costs 2.2 x, the way on 1 x
const val FOLLOW_ESCAPE_RUNNER_CLEAR = 5.0  // (m) an escape path never goes closer than this to the runner, and never behind the line across him (see orbPlanEscape): it cannot slip past him
const val FOLLOW_NO_BACK_RANGE = 30.0  // (m) so it never slips past him and ends up behind where he cannot see it; if that leaves no way out, the last resort (ghost, straight away) takes it
const val FOLLOW_PIN_WINDOWS = 3     // pinned (see FOLLOW_PINNED) this many wedge checks in a row (~1 s; the planned way out of the first check did not get it out): the dash, at once
const val FOLLOW_PINNED = 0.15       // it is pinned, not merely slow, when it covered less than this share of the expected path over the wedge check
// The intro: the orb starts behind the runner, off to the right or the left, and overtakes him up to its start point (FOLLOW_START ahead).
// It is played in the runner's own frame (ahead / to the side of wherever he is heading), so whichever way he turns meanwhile, the orb still
// races past beside him and ends up in front of him.
const val FOLLOW_BEHIND = 9.0   // how far behind the runner it starts (m)
const val FOLLOW_SIDE = 4.0     // and how far to the side (m)
const val FOLLOW_PASS = 2.4     // how far to the side it is while it passes him, close enough to be in the picture (m)
const val FOLLOW_INTRO_END = 10.0    // how far ahead of the runner the intro ends (m): it is over soon after the orb has run past him, not 14 m out
const val FOLLOW_INTRO_TIME = 3.3   // the whole overtaking (s): was 2.07, the extra 0.5 s is spent beside the runner (FOLLOW_BESIDE_FROM..TO)
const val FOLLOW_BESIDE_FROM = 0.7   // it is level with the runner's back (2 m behind him) from here (s)
const val FOLLOW_BESIDE_TO = 1.95    // and 2 m in front of him at this moment (s): the slow, visible part of the pass (0.85 s, was 0.33 s)
const val FOLLOW_SHOW = 1.0    // it enters the picture when it is this far ahead of the runner: the lens kick and the sound start then (m)

const val SECRET_CELL = 180
const val SECRET_CHANCE = 0.324   // 10 / km² (180 m cells)
const val SPIRAL_SHARE = 0.55    // the rest are fairy rings
const val SECRET_REACH = 6.0     // found as soon as the runner is within 6 m of the relic (not at its centre)
const val SECRET_CLEARING = 6.0

const val GATE_CELL = 400        // one cell of the gate lattice, in metres
const val GATE_CHANCE = 0.48     // the chance that a cell holds a gate: 3 / km² (400 m cells)
const val GATE_HALF = 3.6
const val GATE_DEPTH = 0.9
const val GATE_CLEARING = 6.5
const val GATE_REARM = 9.0
const val GATE_KICK_TIME = 1.6   // the lens kick when a gate is passed (into or out of Survive)

const val DAYGATE_CELL = 320         // one cell of the day-gate lattice, in metres
const val DAYGATE_CHANCE = 0.512     // the chance that a cell holds a day gate: 5 / km² (320 m cells)
const val DAYGATE_TRIGGER = 4.1      // the dive starts as soon as the runner is this close to the middle (at the ring itself)
const val DAYGATE_CLEARING = 14.0    // no trees within this of the middle: room on both sides of the ring
const val DAYGATE_REARM = 12.0       // the same gate works again after the runner has been this far from it
const val DAYGATE_TIME = 0.75        // the whole fall through the ring, in seconds (the world switches half way)

/**
 * Developer tuning: how often each thing turns up, as a multiplier of the built-in rate (1.0 = as designed, 0 = never).
 * Set from the Developer tab of the settings; read by the generators below.
 */
object Tuning {
    @Volatile var powerUps = 1.0     // all power-ups together (a master factor; the Developer settings set the three below)
    @Volatile var freezer = 1.0
    @Volatile var ghost = 1.0
    @Volatile var shockwave = 1.0
    @Volatile var boost = 1.0
    @Volatile var dayGates = 1.0
    @Volatile var surviveGates = 1.0
    @Volatile var blackHoles = 1.0
    @Volatile var secrets = 1.0
    /** Share of the forest's density: 1 = as built, 0 = no trees (the developer slider; every forest source: the woods, the free ride, the shadow ring). */
    @Volatile var trees = 1.0
}

const val HOLE_CELL = 220
const val HOLE_CHANCE = 0.242   // 5 / km² (220 m cells)
const val HOLE_SEE = 160.0
const val HOLE_RADIUS = 2.2
const val HOLE_HEIGHT = 2.6
const val HOLE_CORE = 2.3
const val HOLE_CLEARING = 10.0
const val WARP_DURATION = 10.0   // (s) how long a black hole lasts
const val WARP_FADE_IN = 0.7
const val WARP_FADE_OUT = 1.0
const val WARP_EXIT_TIME = 1.4
const val WARP_EXIT_LONGEST = 5.0   // (s) the exit flash (through the wood) lasts on while a trunk is round him, at most this long

class Level(val treeGap: Double, val accel: Double, val maxSpeed: Double, val startSpeed: Double = BASE_SPEED)

fun levelOf(d: Difficulty) = when (d) {
    // (4.0.3: the top pace -5 % and a slower climb, the start paces kept: Easy 13.8 / 155, Normal 15.6 / 120, Hard 17.5 / 90 before - at 17.5 m/s, 22.75
    // with the Boost, the Hard runs ended on 5 hits and the orb had little room to find a way)
    Difficulty.EASY -> Level(0.57, 165.0, 13.2, startSpeed = 8.8)
    Difficulty.NORMAL -> Level(0.63, 130.0, 14.8, startSpeed = 9.4)
    Difficulty.HARD -> Level(0.69, 100.0, 16.6, startSpeed = 10.2)
}

const val BASE_SPEED = 9.4
const val STRIDE_RATE = 11.0
const val STRIDE_MAX_MUL = 1.55

fun strideMultiplier(speed: Double) = min(STRIDE_MAX_MUL, max(0.5, speed / BASE_SPEED))

/** Deterministic world hash. Int arithmetic wraps exactly like JavaScript's `| 0` and Math.imul. */
fun hash(x: Int, z: Int, salt: Int = 0): Double {
    var h = x * 374761393 + z * 668265263 + salt * 982451653
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967295.0
}

fun groundHeight(x: Double, z: Double): Double {
    val w1 = sin(x * 0.11 + sin(z * 0.07) * 2.4) * cos(z * 0.09 + sin(x * 0.05) * 2.1)
    val w2 = sin(z * 0.23 - sin(x * 0.16) * 1.8) * cos(x * 0.19 + sin(z * 0.12) * 1.4)
    val w3 = sin((x + z) * 0.47 + sin(x * 0.3) * 1.2)
    // (Weave Racer: the open world's hills, ramps and lake basins on top, see World.height)
    return World.height(x, z, (w1 * 1.15 + w2 * 0.55 + w3 * 0.35) * 0.3) - Bridges.chasm(x, z)
}

private fun fl(v: Double) = floor(v).toInt()

// ---- survive / lights -------------------------------------------------------------------------

fun surviveOn(s: Simulation) = s.mode == GameMode.SURVIVE || (s.mode == GameMode.FREEROAM && s.surviveTime >= 0)

fun surviveStage(s: Simulation): SurviveStage {
    if (!surviveOn(s) || s.surviveTime < 0) return SurviveStage.LIT
    if (s.surviveTime < LIGHTS_DIE) return SurviveStage.DYING
    if (s.surviveTime < LIGHTS_DIE + DARK_PAUSE) return SurviveStage.DARK
    return SurviveStage.RED
}

fun forestLightsAround(x: Double, z: Double): List<Point> {
    val cx = fl(x / 84); val cz = fl(z / 84)
    return List(9) { i ->
        val gx = cx + i % 3 - 1; val gz = cz + i / 3 - 1
        Point(gx * 84.0 + 20, gz * 84.0 + 42)
    }
}

fun fixedForestLights(x: Double, z: Double) = listOf(Point(x, z - 100))

fun forestLightsFor(mode: GameMode, x: Double, z: Double) =
    if (mode == GameMode.FREEROAM) forestLightsAround(x, z) else fixedForestLights(x, z)

// ---- power-ups --------------------------------------------------------------------------------

fun shockwaveReach(ring: Int, speed: Double): Double {
    val share = SHOCKWAVE_LOOKAHEAD[min(ring, SHOCKWAVE_LOOKAHEAD.size - 1)]
    return (SHOCKWAVE_AHEAD * share) / (1 + max(0.0, speed) / SHOCKWAVE_SPEED)
}

/** The distance between two power-ups: the built-in gap divided by the developer rate (never, at rate 0). */
/**
 * How often power-ups come, as a multiple of the built-in rate: with the four kinds at 1 it is 1; each kind adds a quarter of it, so a kind at 0
 * never comes and one at 2 comes twice as often as it did (the kinds are chosen in proportion to their rates, see [placePowerUp]).
 */
fun powerUpRate(): Double = Tuning.powerUps * (max(0.0, Tuning.freezer) + max(0.0, Tuning.ghost) + max(0.0, Tuning.shockwave) + max(0.0, Tuning.boost)) / 4.0

fun powerUpGap(): Double = POWERUP_GAP / max(powerUpRate(), 1e-6)

fun canSpawnPowerUp(s: Simulation, lastSpawn: Double, hasLiveOrb: Boolean) =
    !s.mode.pod && powerUpRate() > 0.0 && s.phase == Phase.RUNNING && s.distance >= POWERUP_START && s.powerUp == null && !hasLiveOrb &&
        (lastSpawn == 0.0 || s.distance - lastSpawn >= powerUpGap())

fun placePowerUp(x: Double, z: Double, index: Int, generation: Int, heading: Double = 0.0): PowerUp? {
    if (hash(index, generation, 31) > 0.4) return null
    // The kind, in proportion to the rates of the four (all equal: a quarter each).
    val w = doubleArrayOf(max(0.0, Tuning.freezer), max(0.0, Tuning.ghost), max(0.0, Tuning.shockwave), max(0.0, Tuning.boost))
    var r = hash(index, generation, 32) * w.sum()
    var k = w.size - 1
    for (i in w.indices) { if (r < w[i]) { k = i; break }; r -= w[i] }
    val type = PowerUpType.values()[k]
    val side = (hash(index, generation, 33) - .5) * 14
    val ahead = 28 + hash(index, generation, 34) * 22
    return PowerUp(
        x + side * cos(heading) - ahead * sin(heading),
        z - side * sin(heading) - ahead * cos(heading),
        type, "p$index:$generation",
    )
}

fun collectPowerUp(s: Simulation, p: PowerUp): Boolean {
    if (s.phase != Phase.RUNNING || s.powerUp != null) return false
    if (hypot(s.x - p.x, s.z - p.z) > 1.1) return false
    s.powerUp = p.type
    s.powerUpTime = 0.0
    s.waveSpeed = runSpeed(s)
    if (p.type == PowerUpType.SHOCKWAVE) sweepShockwave(s)
    return true
}

// ---- secrets, gates -----------------------------------------------------------------------------

fun secretsAround(x: Double, z: Double): List<Secret> {
    val cx = fl(x / SECRET_CELL); val cz = fl(z / SECRET_CELL)
    val out = ArrayList<Secret>()
    for (i in -1..1) for (j in -1..1) {
        val gx = cx + i; val gz = cz + j
        if (gx == 0 && gz == 0) continue
        if (hash(gx, gz, 300) > SECRET_CHANCE * Tuning.secrets) continue
        out += Secret(
            gx * SECRET_CELL + 15 + hash(gx, gz, 301) * (SECRET_CELL - 30),
            gz * SECRET_CELL + 15 + hash(gx, gz, 302) * (SECRET_CELL - 30),
            if (hash(gx, gz, 303) < SPIRAL_SHARE) SecretType.SPIRAL else SecretType.RING,
            "s$gx:$gz",
        )
    }
    return out
}

fun discoverSecret(s: Simulation, secret: Secret): Boolean {
    if (s.mode != GameMode.FREEROAM || s.phase != Phase.RUNNING || s.found.contains(secret.id)) return false
    if (hypot(s.x - secret.x, s.z - secret.z) > SECRET_REACH) return false
    s.found.add(secret.id)
    s.foundAt[secret.id] = s.elapsed
    return true
}

fun gatesAround(x: Double, z: Double): List<Gate> {
    val cx = fl(x / GATE_CELL); val cz = fl(z / GATE_CELL)
    val out = ArrayList<Gate>()
    for (i in -1..1) for (j in -1..1) {
        val gx = cx + i; val gz = cz + j
        if (gx == 0 && gz == 0) continue
        if (hash(gx, gz, 500) > GATE_CHANCE * Tuning.surviveGates) continue
        out += Gate(
            gx * GATE_CELL + 15 + hash(gx, gz, 501) * (GATE_CELL - 30),
            gz * GATE_CELL + 15 + hash(gx, gz, 502) * (GATE_CELL - 30),
            hash(gx, gz, 503) * PI, "g$gx:$gz",
        )
    }
    return out
}

fun dayGatesAround(x: Double, z: Double): List<DayGate> {
    // The rate: the chance of a cell holding a gate. Above 1 (every cell has one) the cells shrink instead, so the gates keep getting denser.
    val rate = DAYGATE_CHANCE * Tuning.dayGates
    val chance = min(1.0, rate)
    val cell = if (rate > 1.0) DAYGATE_CELL / sqrt(rate) else DAYGATE_CELL.toDouble()
    val margin = min(20.0, cell * 0.1)
    val cx = fl(x / cell); val cz = fl(z / cell)
    val upright = gatesAround(x, z)
    val out = ArrayList<DayGate>()
    for (i in -1..1) for (j in -1..1) {
        val gx = cx + i; val gz = cz + j
        if (gx == 0 && gz == 0) continue
        if (hash(gx, gz, 520) > chance) continue
        val px = gx * cell + margin + hash(gx, gz, 521) * (cell - 2 * margin)
        val pz = gz * cell + margin + hash(gx, gz, 522) * (cell - 2 * margin)
        if (upright.any { hypot(px - it.x, pz - it.z) < 40.0 }) continue   // never on top of a survive gate
        out += DayGate(px, pz, "d$gx:$gz")
    }
    return out
}

/** Reaching the ring starts the dive: the runner falls forward into the middle and comes out on the far edge, facing back. */
fun enterDayGate(s: Simulation, gate: DayGate): Boolean {
    if (s.mode != GameMode.FREEROAM || s.phase != Phase.RUNNING || s.dive >= 0 || s.warp >= 0) return false
    val dx = s.x - gate.x; val dz = s.z - gate.z
    val d = hypot(dx, dz)
    if (s.lastDayGate == gate.id) {
        if (d > DAYGATE_REARM) s.lastDayGate = ""
        return false
    }
    if (d > DAYGATE_TRIGGER) return false
    s.lastDayGate = gate.id
    s.dive = 0.0; s.diveFlipped = false
    s.diveX0 = s.x; s.diveZ0 = s.z
    s.diveX1 = 2 * gate.x - s.x; s.diveZ1 = 2 * gate.z - s.z   // straight through the middle to the opposite point of the ring
    s.diveH0 = s.heading
    s.pushX = 0.0; s.pushZ = 0.0
    return true
}

/**
 * The fall through a day gate. The runner never turns over: he runs on, falls face first into the middle of the hole (first half), and at the
 * middle the WORLD switches over (the other time of day, the camera's pitch comes back from the other side) and the movement vector is turned
 * exactly 180 degrees: from there he comes up out of the ground and runs back the way he came (second half), to the opposite point of the ring.
 */
private fun stepDive(s: Simulation, dt: Double) {
    s.dive += dt
    // The lens kick runs in real time for the same GATE_KICK_TIME as everywhere else (this step replaces the normal one, which advances it).
    if (s.diveKick >= 0) { s.diveKick += dt; if (s.diveKick >= GATE_KICK_TIME) s.diveKick = -1.0 }
    val u = min(1.0, s.dive / DAYGATE_TIME)
    // One smooth move from the edge, through the middle of the ring (at u = .5, where the speed is highest: no stop in the middle), to the far edge.
    val e = smooth(u)
    s.x = s.diveX0 + (s.diveX1 - s.diveX0) * e; s.z = s.diveZ0 + (s.diveZ1 - s.diveZ0) * e
    if (!s.diveFlipped && u >= 0.5) {
        s.diveFlipped = true
        // The other world is the world now. In Survive (it starts at night) the gate has its own day / night, so the time outside is untouched.
        if (surviveOn(s)) s.surviveDay = !s.surviveDay else s.daySide += 1
        s.heading = s.diveH0 + PI      // the movement vector turns by exactly 180 degrees; nothing else turns
        s.diveKick = 0.0               // the elastic fisheye kick (the lens only: no flash, no colour split), at the moment of passing
    }
    if (u >= 1.0) {
        s.dive = -1.0
        s.pushX = 0.0; s.pushZ = 0.0
    }
}

fun passGate(s: Simulation, gate: Gate): Boolean {
    if (s.mode != GameMode.FREEROAM || s.phase != Phase.RUNNING) return false
    val dx = s.x - gate.x; val dz = s.z - gate.z
    if (s.lastGate == gate.id) {
        if (hypot(dx, dz) > GATE_REARM) s.lastGate = ""
        return false
    }
    val lateral = dx * cos(gate.angle) - dz * sin(gate.angle)
    val normal = dx * sin(gate.angle) + dz * cos(gate.angle)
    if (abs(lateral) > GATE_HALF || abs(normal) > GATE_DEPTH) return false
    s.lastGate = gate.id
    s.gateKick = 0.0
    if (s.surviveTime >= 0) s.surviveTime = -1.0
    else { s.surviveTime = 0.0; s.surviveDay = false; s.soSide = nextSurviveSide(); s.soKicked = false }   // (with its own red-orb intro every time)
    return true
}

// ---- universes, black holes -------------------------------------------------------------------

/**
 * The colour of a universe: a rotation of the hue of the world, 50-310 degrees (as before 4.1.0). The power-ups and orbs are drawn with the
 * rotation taken out (GameRenderer.keepHue): they keep their own colours in every universe (4.1.7).
 */
fun universeHue(universe: Int) = if (universe <= 0) 0.0 else 0.9 + hash(universe, 3, 810) * 4.5

/** The black hole of lattice cell ([gx], [gz]), or null. The holes are the same in every universe (4.1.0). */
private fun holeAt(gx: Int, gz: Int): BlackHole? {
    if (gx == 0 && gz == 0) return null
    if (hash(gx, gz, 700) > HOLE_CHANCE * Tuning.blackHoles) return null
    return BlackHole(gx * HOLE_CELL + 25 + hash(gx, gz, 701) * (HOLE_CELL - 50), gz * HOLE_CELL + 25 + hash(gx, gz, 702) * (HOLE_CELL - 50), "h$gx:$gz")
}

/** The black holes round (x, z): the 3 x 3 cells of the lattice (the same in every universe). */
fun holesAround(x: Double, z: Double): List<BlackHole> {
    val cx = fl(x / HOLE_CELL); val cz = fl(z / HOLE_CELL)
    val out = ArrayList<BlackHole>()
    for (i in -1..1) for (j in -1..1) holeAt(cx + i, cz + j)?.let { out += it }
    return out
}

private fun smooth(t: Double) = t * t * (3 - 2 * t)

fun warpEnvelope(s: Simulation): Double {
    if (s.warp < 0 || s.warp >= WARP_DURATION) return 0.0
    return smooth(min(1.0, s.warp / WARP_FADE_IN)) * smooth(min(1.0, (WARP_DURATION - s.warp) / WARP_FADE_OUT))
}

fun enterHole(s: Simulation, hole: BlackHole): Boolean {
    if (s.mode != GameMode.FREEROAM || s.phase != Phase.RUNNING || s.warp >= 0 || s.warpOut >= 0) return false
    if (hypot(s.x - hole.x, s.z - hole.z) > HOLE_CORE) return false
    s.warp = 0.0
    s.warpHole = hole.id
    s.warpFrom = Point(hole.x, hole.z)
    s.warpOut = -1.0
    return true
}

/**
 * One substep in a black hole (4.1.6: the way of before 4.1.0 again): he runs at his own pace (Boost and Freezer too) with a +-20 % pulse,
 * the swirl tosses him left and right and he steers as anywhere else; through the wood, no hits. [t] is the time in the hole at the end of
 * this substep.
 */
private fun stepWarpWay(s: Simulation, t: Double, sub: Double, steering: Double, turnRate: Double) {
    val chaos = warpEnvelope(s)
    val speed = runnerPace(s) * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0) * (1 + chaos * 0.2 * sin(t * 3.1))
    s.heading += chaos * (sin(t * 2.1) * cos(t * 0.73 + 1.3) * 0.7 + sin(t * 5.3) * 0.25) * sub
    s.heading -= steering * turnRate * sub
    s.pushX *= exp(-7 * sub); s.pushZ *= exp(-7 * sub)
    s.x += (-sin(s.heading) * speed + s.pushX) * sub
    s.z += (-cos(s.heading) * speed + s.pushZ) * sub
    s.distance += speed * sub
    s.stride += strideMultiplier(speed) * STRIDE_RATE * sub
}

/**
 * Out of the hole (4.1.7): he comes out where he is, in the same forest (only its colours change with the universe), so in the hole's last
 * seconds, as the swirl lets go, he sees where he will land and can steer clear of a trunk. In the exit flash he still goes through the
 * wood, and if a trunk is round him when it ends, it lasts on until he is clear (at most WARP_EXIT_LONGEST, then he is set beside it).
 */
fun exitWarp(s: Simulation) {
    s.warp = -1.0
    s.warpOut = 0.0
    s.pushX = 0.0; s.pushZ = 0.0
    s.universe += 1
    s.universeAt = s.elapsed
    s.cleared.clear(); s.clearedAt.clear()
    s.cell = ""
}

/** The nearest spot to [p] (spiralling outwards) that is clear of every trunk, so the runner never comes out inside a tree. */
private fun freeSpot(p: Point, treeGap: Double): Point {
    val trees = treesAround(fl(p.x / CELL), fl(p.z / CELL), treeGap)
    fun free(x: Double, z: Double) = trees.none {
        val (rx, rz) = it.collisionRadii
        val nx = (x - it.x) / (rx + 0.8); val nz = (z - it.z) / (rz + 0.8)
        nx * nx + nz * nz < 1.0
    }
    if (free(p.x, p.z)) return p
    var r = 1.5
    while (r <= 18.0) {
        for (k in 0 until 16) {
            val a = k * PI / 8
            val x = p.x + cos(a) * r; val z = p.z + sin(a) * r
            if (free(x, z)) return Point(x, z)
        }
        r += 1.5
    }
    return p
}

/** Whether a trunk is round him (within its collision radii and a little more): the exit flash is not over until none is. */
fun inATrunk(s: Simulation): Boolean {
    val near = s.nearRunner.get(s, s.x, s.z)
    for (k in near.indices) {
        val t = near[k]; val (rx, rz) = t.collisionRadii
        val nx = (s.x - t.x) / (rx + 0.6); val nz = (s.z - t.z) / (rz + 0.6)
        if (nx * nx + nz * nz < 1.0) return true
    }
    return false
}

// ---- world generation -------------------------------------------------------------------------

/**
 * Every tree of the lattice is built once and kept: the engine asks for the window again at every cell border and the renderer for its bigger
 * shadow ring, which used to make a new [Tree] and a new id string for each of ~1 500 trees every time (garbage, and a hitch on a phone).
 * A tree depends only on its cell, so the same object serves every request; [treesAround] still applies its own [keep] share. An open-addressing
 * table on primitive keys, so a lookup allocates nothing; when it is full it is simply emptied (the trees already handed out stay valid).
 */
private object TreeStore {
    private const val CAPACITY = 1 shl 15
    private const val LIMIT = CAPACITY / 2
    private val keys = LongArray(CAPACITY)
    private val values = arrayOfNulls<Tree>(CAPACITY)
    private var count = 0

    /** The tree of cell ([gx], [gz]); null where the cell has none (the clearing round the start). */
    @Synchronized
    fun tree(gx: Int, gz: Int): Tree? {
        val key = (gx.toLong() shl 32) or (gz.toLong() and 0xFFFFFFFFL)
        var i = ((key * -7046029254386353131L) ushr 49).toInt()
        while (true) {
            val v = values[i] ?: break
            if (keys[i] == key) return v
            i = (i + 1) and (CAPACITY - 1)
        }
        val built = build(gx, gz) ?: return null
        if (count >= LIMIT) {
            java.util.Arrays.fill(values, null); count = 0
            i = ((key * -7046029254386353131L) ushr 49).toInt()
            while (values[i] != null) i = (i + 1) and (CAPACITY - 1)
        }
        keys[i] = key; values[i] = built; count++
        return built
    }

    private fun build(gx: Int, gz: Int): Tree? {
        val x = gx * CELL + hash(gx, gz, 1) * CELL
        val z = gz * CELL + hash(gx, gz, 2) * CELL
        if (x * x + z * z < 12 * 12) return null
        return Tree(x, z, 0.75 + hash(gx, gz, 3) * 0.9, "$gx:$gz")
    }

    // 1.9.7: which cells keep their tree. The old rule (each cell on its own, hash(gx, gz) <= keep) put trunks at random, so some stood almost
    // touching while other stretches were empty. Now every cell offers a tree with a mark and the cells are taken in the order of their marks, as in
    // random sequential packing: a tree stays unless a tree of a lower mark that itself stays is within [spacing] m of it (1.9.8: it first was only
    // "unless any lower mark is near", which packs less and leaves the trees nearer). Every tree is at least [spacing] m from every other, the number
    // follows [forestSpacing], and it is still a pure function of the cells (a mark only looks at lower marks, so it ends), so every phone has the
    // same woods and the windows join without a seam.
    private var spacing = -1.0
    private val kept = HashMap<Long, Boolean>()

    @Synchronized
    fun survives(gx: Int, gz: Int, d: Double): Boolean {
        if (d != spacing) { spacing = d; kept.clear() }
        if (kept.size > 60000) kept.clear()
        return stays(gx, gz, d)
    }

    private fun stays(gx: Int, gz: Int, d: Double): Boolean {
        val key = (gx.toLong() shl 32) or (gz.toLong() and 0xFFFFFFFFL)
        kept[key]?.let { return it }
        val r = ceil(d / CELL).toInt()
        val mark = hash(gx, gz, 9)
        val x = gx * CELL + hash(gx, gz, 1) * CELL
        val z = gz * CELL + hash(gx, gz, 2) * CELL
        var ok = true
        loop@ for (a in -r..r) for (b in -r..r) {
            if (a == 0 && b == 0) continue
            val nx = gx + a; val nz = gz + b
            if (hash(nx, nz, 9) >= mark) continue
            val x2 = nx * CELL + hash(nx, nz, 1) * CELL
            val z2 = nz * CELL + hash(nx, nz, 2) * CELL
            if (x2 * x2 + z2 * z2 < 12 * 12) continue   // (a tree the start's clearing removed stands nowhere: it keeps nobody off)
            val dx = x - x2; val dz = z - z2
            if (dx * dx + dz * dz < d * d && stays(nx, nz, d)) { ok = false; break@loop }
        }
        kept[key] = ok
        return ok
    }
}

private val SPACING_DENS = doubleArrayOf(0.861, 0.723, 0.57, 0.446, 0.351, 0.281, 0.193, 0.139, 0.082)   // trees per cell the packing leaves ...
private val SPACING_DIST = doubleArrayOf(3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 10.0, 12.0, 16.0)                 // ... when no two may be nearer than this (m), every cell offering one

/** 1.9.8: the forest is spread this much wider than the count alone asks for (the distances x this, so about 1 / this^2 of the trees): the woods are airier. */
const val FOREST_SPREAD = 1.15

/** The spacing (m) at which the packing leaves [keep] trees per cell (measured; it falls as 1/d^2). */
fun forestBaseSpacing(keep: Double): Double {
    val k = keep.coerceAtLeast(0.005)
    val n = SPACING_DENS.size
    if (k >= SPACING_DENS[0]) return SPACING_DIST[0] * sqrt(SPACING_DENS[0] / k)
    if (k <= SPACING_DENS[n - 1]) return min(40.0, SPACING_DIST[n - 1] * sqrt(SPACING_DENS[n - 1] / k))
    for (i in 0 until n - 1) {
        if (k <= SPACING_DENS[i] && k >= SPACING_DENS[i + 1]) {
            val t = (SPACING_DENS[i] - k) / (SPACING_DENS[i] - SPACING_DENS[i + 1])
            return SPACING_DIST[i] + t * (SPACING_DIST[i + 1] - SPACING_DIST[i])
        }
    }
    return SPACING_DIST[n - 1]
}

/**
 * The least distance (m) between two trunks in a forest of [keep] trees per cell (1 = a tree in every 6 m cell): the spacing that leaves [keep] trees,
 * widened by [FOREST_SPREAD], so there are somewhat fewer trees than [keep] and each stands further from the next.
 */
fun forestSpacing(keep: Double): Double = min(48.0, forestBaseSpacing(keep) * FOREST_SPREAD)

/** [skipInner] >= 0 leaves out the cells within that many of the centre (the caller already has them). */
fun treesAround(cx: Int, cz: Int, keep: Double = 0.57, radius: Int = RADIUS, skipInner: Int = -1): List<Tree> {
    // The developer slider scales every forest source, including the free ride and the shadow ring.
    val effectiveKeep = (keep * Tuning.trees.coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)
    if (effectiveKeep <= 0.0) return emptyList()
    val side = 2 * radius + 1
    val trees = ArrayList<Tree>((side * side * effectiveKeep).toInt() + 16)
    val spacing = forestSpacing(effectiveKeep)   // (1.9.7: no two trunks nearer than this)
    for (i in -radius..radius) for (j in -radius..radius) {
        if (i >= -skipInner && i <= skipInner && j >= -skipInner && j <= skipInner) continue
        val gx = cx + i; val gz = cz + j
        if (!TreeStore.survives(gx, gz, spacing)) continue
        trees += TreeStore.tree(gx, gz) ?: continue
    }
    return trees
}

// ---- the simulation state ---------------------------------------------------------------------

class Simulation : PodBody {
    override var x = 0.0; override var z = 0.0; override var heading = 0.0; var distance = 0.0; var elapsed = 0.0; var phaseTime = 0.0
    /** The pod's pedals (Weave Racer: the right side of the screen is the accelerator, the left the brake; the engine sets them each frame). With neither the speed is kept. */
    var throttle = true; var brake = false
    var phase = Phase.MENU; var hits = 0; var cooldown = 0.0; var impact = 0.0; var impactSide = 1
    var pushX = 0.0; var pushZ = 0.0; var lastTree = ""; var cell = ""
    var trees: List<Tree> = emptyList()
        set(value) { field = value; treesRev++ }
    /** Counts the times [trees] was replaced: the near-tree lists below are stale when it moves. */
    var treesRev = 0; private set
    // The trees that can matter to the runner (his trunk collisions: no trunk reaches him from farther than ~2.2 m) and to the Follow orb
    // (its push-out of trunks and intro berth, and, wide, the steering corridor and the escape searches). Rebuilt only when the point has
    // moved a few metres, not every step. Gathered on demand: nothing here needs resetting.
    val nearRunner = NearTrees(8.0, 3.0)    // every tree within 5 m of the runner
    val nearOrb = NearTrees(18.0, 4.0)      // ... within 14 m of the orb
    val wideOrb = NearTrees(48.0, 6.0)      // ... within 42 m of the orb
    var difficulty = Difficulty.EASY; var stride = 0.0
    var pause = PauseState.NONE; var pauseTime = 0.0
    /** The Race mode's state: the pod's velocity, the clock, the laps (see Race.kt). */
    override val race = RaceState()
    /** The rival pods of this race (built from [raceField] on the grid), who they are, and the player's place on the grid. */
    val rivals = ArrayList<Rival>()
    var raceField: List<RivalSpec> = emptyList()
    /** The course of the course race (1.8.0: a number among [Courses]; the engine picks one at random for each race, a race with friends has the host's). */
    var trackId = 0
    var raceSlot = 0
    var mode = GameMode.CLASSIC; var powerUp: PowerUpType? = null; var powerUpTime = 0.0; var waveSpeed = BASE_SPEED
    var threat = 0.0
    val cleared = LinkedHashSet<String>(); val clearedAt = HashMap<String, Double>()
    var surviveTime = -1.0; var surviveDay = false; var lastGate = ""; val found = ArrayList<String>()
    val foundAt = HashMap<String, Double>()   // when (s.elapsed) each relic of this run was found
    var gateKick = -1.0   // seconds since the gate was passed; < 0 when idle
    // the black hole: the time in it (-1: none), the exit flash, the hole's id, where he went in and where he comes out, and his pace as it
    // took him (stepWarpWay never carries him slower than near it)
    var warp = -1.0; var warpOut = -1.0; var warpHole = ""; var warpFrom = Point(0.0, 0.0)
    var universe = 0; var universeAt = 0.0
    // Follow mode: the orb's place, heading, speed and turning rate (rad/s, smoothed: it never turns in a corner).
    var fox = 0.0; var foz = -FOLLOW_START; var foh = 0.0; var fov = BASE_SPEED; var foOmega = 0.0
    var foKick = -1.0; var foCool = 0.0; var foSnap = 0.0   // near-catch: seconds since its lens kick (< 0 idle), cooldown left, heading swing still to apply (rad)
    val foIntroSides = HashMap<String, Double>(); var foIntroDelta = 0.0; var foIntroDeltaF = 0.0
    var foIntro = false; var foKicked = false; var foIntroT = 0.0; var foLane = 0.0; var foLat0 = 0.0; var foIntroNudgeX = 0.0; var foIntroNudgeZ = 0.0; var foIntroVX = 0.0; var foIntroVZ = 0.0
    var foIntroGlide = false; var foIntroGX = 0.0; var foIntroGZ = 0.0; var foIntroGVX = 0.0; var foIntroGVZ = 0.0   // the intro orb's glide: how far it is off its nominal pass (m, world axes) and how fast that is changing, see glideIntroOrb
    // Where the Follow/Survive orb is DRAWN (see updateOrbDraw): its offset from the runner, smoothed, so a hard push out of a trunk's berth is a short round move, not a pop.
    var foDrawOn = false; var foDrawRX = 0.0; var foDrawRZ = 0.0; var foDrawVX = 0.0; var foDrawVZ = 0.0
    val foDrawX: Double get() = if (foDrawOn) x + foDrawRX else fox
    val foDrawZ: Double get() = if (foDrawOn) z + foDrawRZ else foz
    // (the intro's own state above: running, lens kick fired, its length so far (s), the lane (to the runner's right) it settles in, where it starts to the side (+ right))
    var foStuckT = 0.0; var foPx = 0.0; var foPz = -FOLLOW_START   // wedge check: time and place of the last sample
    var foFrozen = false   // the orb's speed has been cut with the runner's Freezer orb
    // Survive intro: the red orb that comes at the runner from ahead, rushes past on one side and is gone (it uses fox/foz and the intro nudge above).
    var soOn = false; var soKicked = false; var soSide = 1.0
    // Follow mode, the Boost orb: how many times the runner has caught the orb this run, the time since the last catch (< 0 idle), whether it may be caught again, and how long it still runs for its life.
    var catches = 0; var foCaughtT = -1.0; var foCatchArm = true; var foRunT = 0.0
    var foGoal = 0.0; var foPlanT = 0.0; var foFree = 99.0   // the turning rate the look-ahead chose, the time to the next choice, and how far the way it chose is free (m)
    val foRoll = DoubleArray(8 * FOLLOW_ROLL_MAX)   // scratch for the look-ahead: x, z, the berth ellipse (2) and the depth already inside it, for every trunk (no allocation per step)
    var foBias = 1.0   // which way it goes round a trunk that is dead ahead (+ left, - right), and for how long that choice holds (s)
    var foPocketN = 0; var foPocketLast = -99.0   // how many times in a row it has planned its way out of a pocket (and when last): the third time in a short while it slips through instead
    var foEscapeT = 0.0   // time left of the muted route after a wedge / loop escape (s)
    var foSlid = false    // the heading has already been turned by a trunk contact in this step (see keepOrbOutOfTrunksOnce): one swing per step, not one per pass
    var foLoopT = 0.0; var foLoopX = 0.0; var foLoopZ = 0.0; var foLoopPath = 0.0   // loop check: time, place at the start of the window, path covered in it
    val foNear = ArrayList<Tree>(64)              // scratch for keepOrbOutOfTrunks: the standing trunks round the orb, filtered once per call
    var foPlanB = 0; var foPhaseB = 0.0; var foBlendT = -1.0; var foNextSwitch = 9.0; var foSeg = 0   // the plan it is crossfading into (blend time < 0: idle), when the next switch starts, how many so far
    var foBayT = 0.0; var foBayLast = -99.0; var foRunH = Double.NaN; var foEnergy = 0.5; var foPulse = 0.0; var foLeadDir = 0.0; var foLeadT = -99.0; var foLeadHold = 0.0   // his heading last step, how lively his steering has been (slow), its quick shadow (for the light), a turn of his worth following and when it was, how long he has been turning
    var foGhostH = 0.0; var foEpiHold = 0.6; var foEpiW = 0.0; var foEpi = 0; var foEpiT = 0.0; var foEpiH0 = 0.0; var foEpiDir = 1.0; var foEpiAmt = 0.0; var foEpiNext = 0.0; var foEpiN = 0; var foStraightT = 0.0; var foStrH = 0.0; var foBigNext = 0.0; var foEpiBig = false   // turn episode: phase (0 none, 1 off, 2 back), time in phase, heading before, side, size, next start, count
    var foPlanF = 0.0; var foGapGoal = 0.0; var foAlert = 0.0; var foAssist = 0.0; var foAge = 0.0; var foSnapV = 0.0; var foBoost = 0.0; var foBeh = FOLLOW_DRIFT   // (foBeh: which of the three behaviours it is in)  low-passed route wish, seconds since the intro ended, swing rate (rad/s), burst of speed left (share)
    // The escape: a way out of a pocket of trunks is planned on a grid (see orbPlanEscape) and followed as a smooth curve.
    val foPathX = DoubleArray(FOLLOW_PATH_MAX); val foPathZ = DoubleArray(FOLLOW_PATH_MAX)
    var foPathErrT = 0.0; var foGhostEnd = -99.0; var foPathN = 0; var foPathI = 0; var foPathT = 0.0; var foPathTry = 0   // waypoints, the one it is heading for, seconds on the path, how roomy a way it may take (0..2)
    var foOpenK = 0.0; var foOpenWant = 0.0; var foOpenT = 0.0; var foOpenN = 0   // the open-way taste (see FOLLOW_W_OPEN): its strength, its aim, the time to its next turn, a counter
    var foSoftT = 0.0; var foSoftK = 0.0   // the escape (soft) mode: time left (s) and how much of it is in force (0 = v7's ordinary run, 1 = the whole escape model)
    var foClear = FOLLOW_CLEAR; var foGhost = 0.0                           // its present berth round a trunk (m), and the last-resort time it may slip through trunks (s)
    var foGhostThrough = false   // the dash found the trunks touching (pinned between them): only then does it go through the wood itself
    var foGhostPinN = 0          // wedge checks in the dash in which it was pinned (1: it aims again; 2: through the wood)
    var foGhostOutT = 0.0        // how long (s) it has been out of the bark while going through the wood
    var foLostT = 0.0            // how long (s) it has been farther than FOLLOW_FAIL from him (see followOrbLost)
    var foWallT = 0.0            // how long (s) it has been braking for a trunk close ahead (see the pace in stepFollowOrb)
    var foCrawlT = 0.0           // how long (s) it has been going at less than FOLLOW_CRAWL_RATIO of his pace
    var foPathOff0 = 0.0         // how far off his heading it faced when its present way out was planned (rad)
    var foPinN = 0               // wedge-check windows in a row in which it has not got anywhere at all
    var foSlowWin = 0.0          // how long (s, whole wedge-check windows) it has really got on at less than that (held back by a trunk, whatever its pace)
    var foPlan = 0; var foPhase = 0.0   // the route the orb takes this run, and where in its waves it starts (kept over a reset: beginRun picks the next)
    // Day gates: [dive] is the seconds into the fall through the ring (< 0 when idle); [daySide] counts the passes (each flips day and night).
    var diveKick = -1.0   // seconds since the world switched over in a day gate (its lens kick, nothing else); < 0 when idle
    var dive = -1.0; var diveFlipped = false; var daySide = 0; var lastDayGate = ""
    var diveX0 = 0.0; var diveZ0 = 0.0; var diveX1 = 0.0; var diveZ1 = 0.0; var diveH0 = 0.0

    /** Resets every field to its start-of-run value, keeping the given difficulty / mode / elapsed time. */
    fun reset(difficulty: Difficulty = this.difficulty, mode: GameMode = this.mode, phase: Phase = Phase.MENU, elapsed: Double = 0.0) {
        x = 0.0; z = 0.0; heading = 0.0; distance = 0.0; this.elapsed = elapsed; phaseTime = 0.0
        this.phase = phase; hits = 0; cooldown = 0.0; impact = 0.0; impactSide = 1
        pushX = 0.0; pushZ = 0.0; lastTree = ""; cell = ""; trees = emptyList()
        this.difficulty = difficulty; stride = 0.0
        pause = PauseState.NONE; pauseTime = 0.0
        this.mode = mode; powerUp = null; powerUpTime = 0.0; waveSpeed = BASE_SPEED
        threat = 0.0; cleared.clear(); clearedAt.clear()
        surviveTime = -1.0; surviveDay = false; lastGate = ""; found.clear(); foundAt.clear(); gateKick = -1.0
        warp = -1.0; warpOut = -1.0; warpHole = ""; warpFrom = Point(0.0, 0.0)
        universe = 0; universeAt = 0.0
        fox = 0.0; foz = -FOLLOW_START; foh = 0.0; fov = BASE_SPEED; foOmega = 0.0
        foKick = -1.0; foCool = 0.0; foSnap = 0.0
        foStuckT = 0.0; foPx = 0.0; foPz = -FOLLOW_START; foBias = 1.0; foGoal = 0.0; foPlanT = 0.0; foFree = 99.0; foFrozen = false
        foBeh = FOLLOW_DRIFT; foBayT = 0.0; foBayLast = -99.0; foPocketN = 0; foPocketLast = -99.0; foRunH = Double.NaN; foEnergy = 0.5; foPulse = 0.0; foLeadDir = 0.0; foLeadT = -99.0; foLeadHold = 0.0; foEpi = 0; foEpiW = 0.0; foEpiT = 0.0; foStraightT = 0.0; foStrH = 0.0; foBigNext = 0.0; foEpiBig = false; foEpiNext = 14.0; foEpiN = 0; foGapGoal = 0.0; foAlert = 0.0; foEscapeT = 0.0; foLoopT = 0.0; foLoopX = 0.0; foLoopZ = 0.0; foLoopPath = 0.0
        foIntroSides.clear(); foIntroDelta = 0.0; foIntroDeltaF = 0.0
        foIntro = false; foKicked = false; foIntroT = 0.0; foLane = 0.0; foLat0 = 0.0; foIntroNudgeX = 0.0; foIntroNudgeZ = 0.0; foIntroVX = 0.0; foIntroVZ = 0.0
        foIntroGlide = false; foIntroGX = 0.0; foIntroGZ = 0.0; foIntroGVX = 0.0; foIntroGVZ = 0.0
        foDrawOn = false; foDrawRX = 0.0; foDrawRZ = 0.0; foDrawVX = 0.0; foDrawVZ = 0.0
        soOn = false; soKicked = false
        catches = 0; foCaughtT = -1.0; foCatchArm = true; foRunT = 0.0
        foOpenK = 0.0; foOpenWant = 0.0; foOpenT = 0.0; foOpenN = 0
        foPlanB = foPlan; foPhaseB = 0.0; foBlendT = -1.0; foNextSwitch = 9.0; foSeg = 0; foPlanF = 0.0; foAssist = 0.0; foPathN = 0; foPathI = 0; foPathT = 0.0; foPathTry = 0; foPathErrT = 0.0; foGhostEnd = -99.0; foClear = FOLLOW_CLEAR; foSoftT = 0.0; foSoftK = 0.0; foGhost = 0.0; foGhostThrough = false; foGhostPinN = 0; foGhostOutT = 0.0; foLostT = 0.0; foWallT = 0.0; foCrawlT = 0.0; foSlowWin = 0.0; foPinN = 0; foAge = 0.0; foSnapV = 0.0; foBoost = 0.0
        dive = -1.0; diveFlipped = false; daySide = 0; lastDayGate = ""; diveKick = -1.0
        race.reset()
        if (mode.pod) placeOnGrid(this)   // (the menu too shows the pod on the grid)
    }
}

fun beginRun(s: Simulation) {
    s.reset(s.difficulty, s.mode, Phase.AWAKENING)
    if (s.mode == GameMode.FOLLOW) {
        // A different route every run: one of FOLLOW_PLANS (never the one just taken), started at another point of its waves. The orb comes
        // from behind, from the right or the left, and overtakes the runner up to its start point (the intro, see stepFollowOrb).
        val r = kotlin.random.Random
        s.foPlan = (s.foPlan + 1 + r.nextInt(FOLLOW_PLANS - 1)) % FOLLOW_PLANS
        s.foPhase = r.nextDouble() * 2 * PI
        val side = if (r.nextBoolean()) 1.0 else -1.0
        s.foLat0 = side * (FOLLOW_SIDE + (r.nextDouble() - 0.5))
        s.fox = s.x + s.foLat0                   // heading 0 at the start: to the right is +x, behind is +z
        s.foz = s.z + FOLLOW_BEHIND
        s.foh = s.heading
        s.fov = levelOf(s.difficulty).startSpeed
        s.foLane = -side * r.nextDouble() * 2.0  // it ends up on the other side of the runner's path, or near it
        s.foIntro = true
        s.foPlanB = s.foPlan; s.foNextSwitch = FOLLOW_SWITCH_MIN + 9.0 + r.nextDouble() * FOLLOW_SWITCH_SPAN
    }
}

/**
 * The turning rate (rad/s) the orb wants at time [t], for route [plan]: three different characters, each a sum of slow waves so that the
 * path is always a smooth curve, and none of them favours a side. 0 winds about, 1 weaves from side to side, 2 swings in wide slow arcs.
 */
fun followCurve(plan: Int, t: Double, ph: Double): Double = when (plan) {
    1 -> 0.80 * sin(0.55 * t + ph) + 0.25 * sin(1.30 * t + ph * 1.7)
    2 -> 0.70 * sin(0.18 * t + ph) + 0.35 * sin(0.47 * t + ph * 0.6) + 0.10 * sin(1.7 * t)
    else -> 0.45 * sin(0.31 * t + ph) + 0.30 * sin(0.77 * t + ph * 0.5) + 0.18 * sin(1.9 * t + ph * 1.9)
}

fun runSpeed(s: Simulation): Double {
    val level = levelOf(s.difficulty)
    return min(level.maxSpeed, level.startSpeed + s.distance / level.accel)
}

// ---- collisions -------------------------------------------------------------------------------

// Ground-level trunk radii reconstructed from Meshes.treeBody() and GameRenderer.treeProp().
// Root fins are deliberately excluded: they remain visible but do not form an invisible collision wall.
private val TREE_TRUNK_RADIUS_AT_GRADE = doubleArrayOf(0.827, 0.485, 0.914)
private val TREE_GIRTH = doubleArrayOf(0.8, 0.9, 1.15)
private const val PLAYER_COLLISION_RADIUS = 0.16

/** Elliptical trunk footprint using the same per-tree width/depth scales as the rendered body. */
private fun treeCollisionRadii(tree: Tree): Pair<Double, Double> {
    val x = fl(tree.x); val z = fl(tree.z)
    val species = (hash(x, z, 200) * 3.0).toInt().coerceIn(0, 2)
    val trunkX = TREE_TRUNK_RADIUS_AT_GRADE[species] * TREE_GIRTH[species] * tree.scale *
        (0.86 + hash(x, z, 310) * 0.30)
    val trunkZ = TREE_TRUNK_RADIUS_AT_GRADE[species] * TREE_GIRTH[species] * tree.scale *
        (0.86 + hash(x, z, 311) * 0.30)
    return (trunkX + PLAYER_COLLISION_RADIUS) to (trunkZ + PLAYER_COLLISION_RADIUS)
}

/** Whether the runner is inside the collision footprint of a standing trunk (the Ghost orb lets him be). */
fun runnerInsideTrunk(s: Simulation): Boolean {
    for (tree in s.nearRunner.get(s, s.x, s.z)) {
        if (s.cleared.contains(tree.id)) continue
        val (rx, rz) = tree.collisionRadii
        val nx = (s.x - tree.x) / rx; val nz = (s.z - tree.z) / rz
        if (nx * nx + nz * nz < 1.0) return true
    }
    return false
}

fun collide(s: Simulation, tree: Tree): Boolean {
    if (s.phase != Phase.RUNNING) return false
    if (s.powerUp == PowerUpType.GHOST || s.warp >= 0 || s.warpOut >= 0) return false   // no hits inside the hole or in its exit flash: he goes through the wood
    if (s.cleared.contains(tree.id)) return false
    val dx = s.x - tree.x; val dz = s.z - tree.z
    val (radiusX, radiusZ) = tree.collisionRadii
    val nx = dx / radiusX; val nz = dz / radiusZ
    val ellipseDist2 = nx * nx + nz * nz
    if (ellipseDist2 >= 1.0) return false

    // Resolve only the small overlap accumulated during this 120 Hz substep.
    // Keep the heading untouched: a trunk hit should make the player lean/slide,
    // not spin the camera or snap the player to a distant position.
    val dist = hypot(dx, dz)
    val ux = if (dist > 0.001) dx / dist
             else if (hash(fl(tree.x), fl(tree.z), 7) > 0.5) 1.0 else -1.0
    val uz = if (dist > 0.001) dz / dist else 0.0
    val penetration = if (dist > 0.001) (dist / sqrt(ellipseDist2) - dist).coerceAtMost(0.07) else 0.07
    s.x += ux * penetration
    s.z += uz * penetration

    // Push toward the contacted side in world space. The damped impulse is
    // intentionally gentle and decays in step(), producing a visible slide
    // instead of the old abrupt lateral kick.
    val rightX = cos(s.heading)
    val rightZ = -sin(s.heading)
    val side = if (ux * rightX + uz * rightZ >= 0.0) 1.0 else -1.0
    val impulse = 1.25
    s.pushX += rightX * side * impulse
    s.pushZ += rightZ * side * impulse
    if (s.cooldown > 0 || s.lastTree == tree.id) return false
    s.hits++
    s.cooldown = 0.9
    s.lastTree = tree.id
    s.impact = IMPACT_DURATION
    s.impactSide = side.toInt()
    if (s.hits >= MAX_IMPACTS) { s.phase = Phase.FALLING; s.phaseTime = 0.0 }
    if (surviveOn(s)) s.threat = 1.0
    return true
}

// ---- shockwave ----------------------------------------------------------------------------------

fun inShockwave(s: Simulation, x: Double, z: Double): Boolean {
    val dx = x - s.x; val dz = z - s.z
    val along = -dx * sin(s.heading) - dz * cos(s.heading)
    val lateral = dx * cos(s.heading) - dz * sin(s.heading)
    return along > -1 && along < SHOCKWAVE_FULL && abs(lateral) < SHOCKWAVE_SIDE + max(0.0, along) * SHOCKWAVE_SPREAD
}

class ShockHit(val at: Double, val boundary: Boolean)

fun shockwaveHit(s: Simulation, along: Double): ShockHit? {
    val v = s.waveSpeed
    val now = if (s.powerUp == PowerUpType.SHOCKWAVE) s.powerUpTime else 0.0
    var best = Double.POSITIVE_INFINITY; var swept = 0.0
    for (i in 0 until SHOCKWAVE_RINGS) {
        val born = i * SHOCKWAVE_GAP; val reach = shockwaveReach(i, v); val end = born + reach / SHOCKWAVE_SPEED
        if (now >= end) { swept = max(swept, reach); continue }
        if (now > born) swept = max(swept, SHOCKWAVE_SPEED * (now - born))
        val meet = (along + v * now + SHOCKWAVE_SPEED * born) / (SHOCKWAVE_SPEED + v)
        if (meet >= max(now, born) - 1e-9 && meet <= end) best = min(best, meet)
    }
    if (along <= swept + 1e-9) return ShockHit(now, true)
    return if (best.isFinite()) ShockHit(best, false) else null
}

fun sweepShockwave(s: Simulation) {
    val now = if (s.powerUp == PowerUpType.SHOCKWAVE) s.powerUpTime else 0.0
    for (o in s.trees) {
        if (s.cleared.contains(o.id) || !inShockwave(s, o.x, o.z)) continue
        val along = -(o.x - s.x) * sin(s.heading) - (o.z - s.z) * cos(s.heading)
        val hit = shockwaveHit(s, along) ?: continue
        if (hit.at - now > SHOCKWAVE_COMMIT) continue
        val spread = hash(fl(o.x * 7), fl(o.z * 7), 31) * (if (hit.boundary) 0.25 else 0.08)
        s.cleared.add(o.id)
        s.clearedAt[o.id] = s.elapsed + max(0.0, hit.at - now) + spread
    }
}

// ---- pause ------------------------------------------------------------------------------------

fun requestPause(s: Simulation): Boolean {
    if (s.phase != Phase.RUNNING && s.phase != Phase.AWAKENING) return false
    if (s.pause != PauseState.NONE && s.pause != PauseState.RESUMING) return false
    s.pause = PauseState.SLOWING; s.pauseTime = 0.0
    return true
}

fun requestResume(s: Simulation): Boolean {
    if (s.pause != PauseState.SLOWING && s.pause != PauseState.PAUSED) return false
    s.pause = PauseState.RESUMING; s.pauseTime = 0.0
    return true
}

fun requestExit(s: Simulation): Boolean {
    if (s.pause == PauseState.NONE || s.pause == PauseState.EXITING) return false
    s.pause = PauseState.EXITING; s.pauseTime = 0.0
    return true
}

fun timeScale(s: Simulation): Double {
    val p = s.pauseTime
    return when (s.pause) {
        PauseState.SLOWING -> 1 - smooth(min(1.0, p / PAUSE_SLOW))
        PauseState.RESUMING -> min(1.0, p / RESUME_TIME).pow(2)
        PauseState.NONE -> 1.0
        else -> 0.0
    }
}

// ---- the step ---------------------------------------------------------------------------------

fun stepSimulation(s: Simulation, steering: Double, delta: Double) {
    val real = min(delta, 0.05)
    if (s.pause != PauseState.NONE) {
        s.pauseTime += real
        if (s.pause == PauseState.SLOWING && s.pauseTime >= PAUSE_SLOW) { s.pause = PauseState.PAUSED; s.pauseTime = 0.0 }
        else if (s.pause == PauseState.RESUMING && s.pauseTime >= RESUME_TIME) { s.pause = PauseState.NONE; s.pauseTime = 0.0 }
        else if (s.pause == PauseState.EXITING && s.pauseTime >= EXIT_TIME) {
            s.reset(s.difficulty, s.mode, Phase.MENU, s.elapsed)
            return
        }
    }
    val dt = real * timeScale(s)
    s.elapsed += dt
    s.phaseTime += dt
    s.impact = max(0.0, s.impact - dt)
    s.cooldown = max(0.0, s.cooldown - dt)
    if (s.powerUp != null) {
        s.powerUpTime += dt
        // The Ghost orb does not run out while he is inside a trunk (it would shove him out sideways and count a hit): it lasts until he is out, GHOST_EXIT_MAX at most.
        val stillInside = s.powerUp == PowerUpType.GHOST && s.powerUpTime < POWERUP_DURATION + GHOST_EXIT_MAX && runnerInsideTrunk(s)
        if (s.powerUpTime >= POWERUP_DURATION && !stillInside) { s.powerUp = null; s.powerUpTime = 0.0 }
    }
    if (s.warp >= 0 && s.phase == Phase.RUNNING) {
        s.warp += dt
        if (s.warp >= WARP_DURATION) exitWarp(s)
    }
    if (s.diveKick >= 0) { s.diveKick += dt; if (s.diveKick >= GATE_KICK_TIME) s.diveKick = -1.0 }
    if (s.gateKick >= 0) {
        s.gateKick += dt
        if (s.gateKick >= GATE_KICK_TIME) s.gateKick = -1.0
    }
    if (s.foKick >= 0) { s.foKick += dt; if (s.foKick >= GATE_KICK_TIME) s.foKick = -1.0 }
    if (s.foCaughtT >= 0) {
        s.foCaughtT += dt
        // formed again: now the lens kicks (and its sound) and it scurries off, farther than a near catch would send it
        if (s.foCaughtT >= FOLLOW_CATCH_FX) {
            s.foCaughtT = -1.0
            if (!s.mode.pod) s.foKick = 0.0   // (the pod modes kick the lens together with the glitch, see podTouchFx)
            s.foCool = FOLLOW_CATCH_RUN + FOLLOW_CATCH_COOLDOWN   // one lens kick: no near-catch kick while it scurries off
            s.foRunT = FOLLOW_CATCH_RUN
            s.foBoost = max(s.foBoost, 0.30)
        }
    }
    s.foRunT = max(0.0, s.foRunT - dt)
    s.foCool = max(0.0, s.foCool - dt)
    if (s.warpOut >= 0) {
        s.warpOut += dt   // (it ends after he has moved: see the end of stepSimulation)
    }
    if (surviveOn(s) && (s.phase == Phase.FALLING || s.phase == Phase.FALLEN)) s.threat = 1.0
    else s.threat = max(0.0, s.threat - dt)
    if (s.phase == Phase.AWAKENING && s.phaseTime >= 1.15) { s.phase = Phase.RUNNING; s.phaseTime = 0.0 }
    if (s.phase == Phase.FALLING && s.phaseTime >= 2.8) { s.phase = Phase.FALLEN; s.phaseTime = 2.8 }
    val surviveBefore = s.surviveTime
    if (s.mode == GameMode.SURVIVE) {
        if (s.surviveTime >= 0) s.surviveTime += dt
        else if (s.phase == Phase.RUNNING && s.distance > SURVIVE_DARK_AT) s.surviveTime = 0.0
    } else if (s.mode == GameMode.FREEROAM && s.surviveTime >= 0) {
        s.surviveTime += dt
    }
    // The Survive intro: the pursuer announces itself. As the lights die the red orb comes at the runner from ahead, weaves between the trunks and rushes
    // past him on one side (the Follow mode's lens kick and sound as it comes into view); it is gone behind him when the red glow starts, which then
    // always shines from behind him, as if the orb chased him. The side alternates from run to run (see nextSurviveSide). It is placed after he has moved.
    if (surviveBefore < 0 && s.surviveTime >= 0) { s.soSide = nextSurviveSide(); s.soKicked = false }
    if (s.phase != Phase.RUNNING) return
    if (s.dive >= 0) { stepDive(s, dt); return }   // falling through a day gate: no steering, no collisions
    if (s.mode.pod) { stepRace(s, steering, dt); return }   // the pod race: its own physics (Race.kt)
    val level = levelOf(s.difficulty)
    // The heading is free in every mode: there is no limit to it (Classic and Survive used to hold it within 37.5 degrees of straight on).
    val turnRate = if (s.mode == GameMode.FREEROAM || s.mode == GameMode.FOLLOW) FREEROAM_TURN else CLASSIC_TURN
    val free = s.mode == GameMode.FREEROAM
    if (s.mode == GameMode.FOLLOW) stepFollowOrb(s, dt)
    val count = ceil(dt / (1.0 / 120)).toInt()
    if (count <= 0) return
    val sub = dt / count
    if (s.powerUp == PowerUpType.SHOCKWAVE) sweepShockwave(s)
    // in a black hole: tossed about at his own pace, steering, through the wood (stepWarpWay); the clock runs above
    if (s.warp >= 0) for (i in 0 until count) { if (s.phase == Phase.RUNNING) stepWarpWay(s, s.warp - dt + (i + 1) * sub, sub, steering, turnRate) }
    else for (i in 0 until count) {
        if (s.phase != Phase.RUNNING) break
        val speed = min(level.maxSpeed, level.startSpeed + s.distance / level.accel) *
            (if (s.powerUp == PowerUpType.FREEZER) FREEZER_SLOW else 1.0) * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0)
        s.heading -= steering * turnRate * sub
        s.pushX *= exp(-7 * sub)
        s.pushZ *= exp(-7 * sub)
        s.x += (-sin(s.heading) * speed + s.pushX) * sub
        s.z += (-cos(s.heading) * speed + s.pushZ) * sub
        s.distance += speed * sub
        s.stride += strideMultiplier(speed) * STRIDE_RATE * sub
        // Only a trunk within a couple of metres can be touched: those, in the order of the forest, instead of all of them in every substep.
        val near = s.nearRunner.get(s, s.x, s.z)
        for (k in near.indices) collide(s, near[k])
    }
    if (s.mode == GameMode.FOLLOW && s.foIntro) placeIntroOrb(s, dt)   // the intro orb is placed relative to the runner, after he has moved
    // (Freeroam: the same intro whenever a gate takes the runner into Survive; outside it the call only keeps the orb off)
    if (s.mode == GameMode.SURVIVE || s.mode == GameMode.FREEROAM) placeSurviveOrb(s, dt)
    if (followOrbShown(s)) updateOrbDraw(s, dt) else s.foDrawOn = false   // (last: after every move of the orb this step)
    if (s.mode == GameMode.FOLLOW && s.phase == Phase.RUNNING && followOrbLost(s, dt)) {
        s.phase = Phase.FALLING; s.phaseTime = 0.0      // the orb is lost
    }
    // the exit flash of a black hole ends once he is clear of every trunk where he now is (at most WARP_EXIT_LONGEST, then he is set beside it)
    if (s.warpOut >= WARP_EXIT_TIME) {
        if (!inATrunk(s)) s.warpOut = -1.0
        else if (s.warpOut >= WARP_EXIT_LONGEST) { val p = freeSpot(Point(s.x, s.z), levelOf(s.difficulty).treeGap); s.x = p.x; s.z = p.z; s.warpOut = -1.0 }
    }
    if (free && s.warp < 0 && s.phase == Phase.RUNNING) {
        for (hole in holesAround(s.x, s.z)) if (enterHole(s, hole)) break
    }
}

// ---- Follow orb: lost, his pace ------------------------------------------------------------
/**
 * Whether the Follow orb is lost (the run is over). Farther than [FOLLOW_FAIL] alone is not enough: a runner who is right after it (it is within
 * [FOLLOW_LOST_CONE] of his heading) gets [FOLLOW_LOST_GRACE] seconds, while the orb slows hard to let him close in (see the pace in stepFollowOrb):
 * the playtest had the run end with him following it at its own pace. A runner who has turned away from it loses it after [FOLLOW_LOST_TURN] s,
 * and past [FOLLOW_FAIL_HARD] it is lost at once.
 */
fun followOrbLost(s: Simulation, dt: Double): Boolean {
    val dx = s.fox - s.x; val dz = s.foz - s.z
    val gap = hypot(dx, dz)
    if (gap <= FOLLOW_FAIL) { s.foLostT = 0.0; return false }
    s.foLostT += dt
    val bearing = abs(wrapPi(atan2(-dx, -dz) - s.heading))
    val grace = if (bearing < FOLLOW_LOST_CONE) FOLLOW_LOST_GRACE else FOLLOW_LOST_TURN
    return gap > FOLLOW_FAIL_HARD || s.foLostT > grace
}

/**
 * The orb of the Follow mode. It goes on at the runner's own pace, a little quicker, a little slower, as a living thing would (slow
 * waves of speed that never add up to much), and its path is a smooth curve: its turning rate is a sum of slow waves, low-passed, so the
 * heading changes continuously. It steers round the trunks it comes to, and keeps a gap the runner can hold: it slows when he lags.
 */
/** The runner's pace as the level and the Freezer orb set it (not the Boost orb's: the Follow orb does not speed up with it, that is how he can catch it): the pace the Follow orb keeps, so that it slows when he is slowed. */
fun runnerPace(s: Simulation): Double {
    val level = levelOf(s.difficulty)
    return min(level.maxSpeed, level.startSpeed + s.distance / level.accel) * (if (s.powerUp == PowerUpType.FREEZER) FREEZER_SLOW else 1.0)
}

// ---- Follow orb: the step (behaviour, pace, catch, steering, escapes, safety nets) ---------
fun stepFollowOrb(s: Simulation, dt: Double) {
    val t = s.elapsed
    val runner = runnerPace(s)
    val gap = hypot(s.fox - s.x, s.foz - s.z)
    s.foSlid = false
    // The intro: the orb overtakes the runner in the runner's own frame (see placeIntroOrb, called once he has moved) and settles at its start
    // point. The lens kick (and its sound) fires as it comes into the picture. When the time is up it is handed over to its own steering.
    if (s.foIntro && s.foIntroT >= FOLLOW_INTRO_TIME) {
        s.foIntro = false
        s.foh = s.heading; s.foOmega *= 0.5; s.fov = runner       // hand over without an abrupt turn-rate reset (foOmega is the runner's own, see placeIntroOrb)
        s.foAge = FOLLOW_INTRO_AGE                                 // the route's ease-in does not start again from nothing: the orb has been running beside him
        s.foFrozen = s.powerUp == PowerUpType.FREEZER
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
        restartLoopWindow(s); s.foEscapeT = 0.0
        s.foPlanT = 0.0; s.foGoal = s.foOmega
        s.foSnap = 0.0; s.foSnapV = 0.0                            // a swing left over from touching a trunk during the intro must not be played out as a turn after it
        // A trunk right in front of it at the handover (the run log of 17:45: free = 2 m, it went straight on, stopped at the bark and then had to dash):
        // it looks at once (it is cornered: the sharp arc, and it brakes for it, see orbLookAhead and the pace), not 0.2 s later.
        orbLookAhead(s, atan2(-(s.fox - s.x), -(s.foz - s.z)), 0.0, FOLLOW_MATCH * FREEROAM_TURN)
        s.foPlanT = FOLLOW_REPLAN
    }
    if (s.foIntro) {
        s.foIntroT += dt
        val t0 = min(s.foIntroT, FOLLOW_INTRO_TIME)
        val u = (t0 / FOLLOW_INTRO_TIME).coerceIn(0.0, 1.0)
        val side = if (s.foLat0 >= 0.0) 1.0 else -1.0
        val introAheadNow = introPassOffset(u, side, s.foLat0, s.foLane).first
        if (!s.foKicked && introAheadNow >= FOLLOW_SHOW) { s.foKicked = true; s.foKick = 0.0 }
        s.foh = s.heading   // (foOmega is not reset here: placeIntroOrb keeps it at the runner's own turning rate, for the handover)
        s.fov = runner * (0.92 + 0.14 * smooth01(u) + 0.06 * sin(PI * u))   // slower while it passes, then it picks up
        return
    }
    // Caught: with the Boost orb in his hands, and near enough, he has it. Never for good: it slides apart in glitch (the renderer, foCaughtT), the lens
    // kicks, the count goes up, and the near-catch rule applies in full: it flees (a push of pace, FOLLOW_CATCH_RUN seconds without the Boost cap), and
    // it cannot be caught again before the gap has been FOLLOW_CATCH_REARM.
    if (s.powerUp == PowerUpType.BOOST && s.foCatchArm && s.foCaughtT < 0.0 && gap < FOLLOW_CATCH_GRAB) {
        s.catches++
        s.foCaughtT = 0.0; s.foCatchArm = false   // the slide apart and together first; the lens kick and the run come when it has formed again
        // It takes his real pace at once (the jump is hidden by the glitch of the catch): before, it was still at 1.04 x his normal pace while he went
        // 1.25 x with the Boost orb, and he ran through it and past it (the run log of 20:04).
        s.fov = max(s.fov, runner * BOOST_FAST)
        s.foCool = FOLLOW_CATCH_COOLDOWN
    }
    if (!s.foCatchArm && gap > FOLLOW_CATCH_REARM) s.foCatchArm = true
    // The escape (soft) mode: after a catch while it is still near him, on a planned way out and in a dash, and for the first try when it is wedged (softFirst).
    // Otherwise it is off and everything is v7's. It comes in at once, it fades out over FOLLOW_SOFT_OUT.
    if (((s.foCaughtT >= 0.0 || s.foRunT > 0.0) && gap < FOLLOW_SOFT_GAP) || s.foPathN > 0 || s.foGhost > 0.0) s.foSoftT = max(s.foSoftT, FOLLOW_SOFT_HOLD)
    if (s.foSoftT > 0.0) { s.foSoftT = max(0.0, s.foSoftT - dt); s.foSoftK = 1.0 } else s.foSoftK = max(0.0, s.foSoftK - FOLLOW_SOFT_OUT * dt)
    // The open-way taste (4.0.1, the playtest: "not into the trees every time"): for spells of FOLLOW_OPEN_SPELL..+_SPAN s it either likes the open
    // (a way that keeps clear of the trunks is worth more: FOLLOW_W_OPEN) or does not mind threading between them, by turns; FOLLOW_OPEN_SHARE of the
    // spells are open ones. (a fixed sequence per run from its route phase: no randomness of its own)
    s.foOpenT -= dt
    if (s.foOpenT <= 0.0) {
        s.foOpenN++
        fun h(k: Int) = (sin(s.foPhase * 7.31 + s.foOpenN * 12.9898 + k * 78.233) * 43758.5453).let { it - floor(it) }
        s.foOpenWant = if (h(0) < FOLLOW_OPEN_SHARE) 1.0 else 0.0
        s.foOpenT = FOLLOW_OPEN_SPELL + h(1) * FOLLOW_OPEN_SPAN
    }
    s.foOpenK += (s.foOpenWant - s.foOpenK) * min(1.0, dt / 1.2)
    // The Freezer orb is the runner's: it cuts his pace at once, and the Follow orb's with it (and gives it back at once when it runs out), so
    // the gap neither grows nor shrinks; it is not eased over half a second.
    val frozen = s.powerUp == PowerUpType.FREEZER
    if (frozen != s.foFrozen) { s.fov *= if (frozen) FREEZER_SLOW else 1.0 / FREEZER_SLOW; s.foFrozen = frozen }
    // How he steers (his turning rate): a slow measure of how lively he is, a quick one for the orb's light, and the start of a turn he sticks to.
    // None of it steers the orb directly: it only sets how often and how big its own turn episodes are, and which side the next one starts to.
    val wr = if (s.foRunH.isNaN() || dt <= 1e-6) 0.0 else wrapPi(s.heading - s.foRunH) / dt
    s.foRunH = s.heading
    s.foEnergy += (min(1.4, abs(wr) / 0.9) - s.foEnergy) * min(1.0, dt / 6.0)
    s.foPulse += (min(1.0, abs(wr) / 1.0) - s.foPulse) * min(1.0, dt / 0.6)
    if (abs(wr) > 0.5) {
        s.foLeadHold = if (s.foLeadHold * wr >= 0.0) s.foLeadHold + sign(wr) * dt else sign(wr) * dt
        if (abs(s.foLeadHold) > 0.6) { s.foLeadDir = sign(s.foLeadHold); s.foLeadT = t }
    } else s.foLeadHold = 0.0
    // The faster the game, the less he is allowed to come close: the orb keeps a larger gap, hurries sooner and harder, and darts from farther off.
    val lvl = levelOf(s.difficulty)
    val fast = ((min(lvl.maxSpeed, lvl.startSpeed + s.distance / lvl.accel) - lvl.startSpeed) / (lvl.maxSpeed - lvl.startSpeed)).coerceIn(0.0, 1.0)
    val catchD = FOLLOW_CATCH * (1.0 + FOLLOW_FAST_CATCH * fast)
    // Its pace: the runner's pace times a ratio that follows the gap (it hurries when he closes in, eases when he lags, within FOLLOW_RATIO_MIN..MAX),
    // breathes a little, eases into a bend, and gets a small push when nearly caught; the pace follows that through a lag and limits on its change,
    // so it speeds up and slows down as a runner does: never a jump, never by more than the runner could follow.
    val turnCap = FOLLOW_MATCH * FREEROAM_TURN * (s.fov / runner).coerceIn(0.7, 1.3)
    val live = 1.0 + 0.04 * sin(0.53 * t + 0.7) + 0.02 * sin(1.31 * t + 2.2)
    val cruiseGap = max(0.8 * catchD, FOLLOW_GAP + FOLLOW_FAST_GAP * fast + FOLLOW_DEEPEN * smooth01((s.foAge - 1.0) / 8.0) +
        FOLLOW_RHYTHM * (sin(FOLLOW_RHYTHM_W * t + 1.7 * s.foPhase) + 0.45 * sin(0.17 * t + s.foPhase)))   // (never nearer than 0.8 x the catch distance)
    // Which behaviour: by the distance, with a gap between going in and coming out of each (hysteresis). After a pocket escape it is not flung back
    // into a flee: the choice is made from where it is, as always.
    s.foBeh = when {
        s.foBeh == FOLLOW_FLEE && gap > max(min(FOLLOW_FLEE_OUT * catchD, cruiseGap + FOLLOW_WIND_IN - 0.5), FOLLOW_FLEE_IN * catchD + 0.6) -> FOLLOW_DRIFT
        s.foBeh != FOLLOW_FLEE && gap < FOLLOW_FLEE_IN * catchD -> FOLLOW_FLEE
        s.foBeh == FOLLOW_DRIFT && gap > cruiseGap + FOLLOW_WIND_IN -> FOLLOW_WIND
        s.foBeh == FOLLOW_WIND && gap < cruiseGap + FOLLOW_WIND_OUT -> FOLLOW_DRIFT
        else -> s.foBeh
    }
    val gapGoalNow = if (s.foRunT > 0.0) min(cruiseGap + FOLLOW_CATCH_FAR, FOLLOW_CATCH_MAX_GAP)   // after a catch: off, well ahead (not too far)
        else when (s.foBeh) { FOLLOW_WIND -> cruiseGap; FOLLOW_FLEE -> cruiseGap + FOLLOW_FLEE_GAP; else -> FOLLOW_DRIFT_GAP * catchD }
    // The goal glides to the new behaviour's value instead of jumping, so a change of behaviour is never a jerk in the pace.
    s.foGapGoal = if (s.foGapGoal <= 0.0) gapGoalNow else s.foGapGoal + (gapGoalNow - s.foGapGoal) * min(1.0, dt * 2.5)
    val gapGoal = s.foGapGoal
    // Alert: grows from 0 at 1.6 x the catch distance to 1 at the catch reach; drives the orb's light (rises fast, falls slowly).
    val alertWant = ((1.6 * catchD - gap) / (1.6 * catchD - FOLLOW_CATCH_REACH)).coerceIn(0.0, 1.0)
    s.foAlert += (alertWant - s.foAlert) * min(1.0, dt * (if (alertWant > s.foAlert) 6.0 else 1.5))
    // Quiet help, never a harder run: while the runner lags far behind (from ~16 m) the orb calms down and slows a little more, and goes
    // back to normal, slowly, once he is back in range.
    val assistWant = ((gap - 16.0) / 13.0).coerceIn(0.0, 1.0)
    s.foAssist += (assistWant - s.foAssist) * min(1.0, dt * (if (assistWant > s.foAssist) 0.25 else 0.12))
    if (gap < catchD) s.foBoost = max(s.foBoost, ((catchD - gap) / catchD).coerceIn(0.0, 1.0) * 0.10)
    s.foBoost *= exp(-1.1 * dt)
    // The closer he is (from FOLLOW_SAFE_GAP), the less it brakes for a bend or a trunk ahead (the log: in a dense stretch it ran at 0.85-0.96 x his pace
    // for 4 s, with no free way, and he came from 15 m to 1.2 m), and below ~10 m it is faster than he is: the closest he comes stays about 10 m.
    val catchable = orbCatchable(s)
    val runnerTrue = runner * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0)   // his real pace, the Boost orb's +25 % included
    val regaining = orbRegaining(s) && s.foCaughtT < 0.0
    val close = if (catchable) 0.0 else orbCloseness(gap)   // (with the Boost orb in his hands it does not hurry away: he may catch it)
    val brake = 1.0 - close
    // Far ahead it eases off, and more so nearing FOLLOW_FAIL: the floor of its pace (his own pace, from FOLLOW_SAFE_GAP down) drops with the gap, so he
    // can come back to it at his top speed (before, the floor was his pace at every gap: once 25 m ahead it stayed 25 m ahead for good).
    val ease = FOLLOW_FAR_EASE * smooth01((gap - FOLLOW_SAFE_GAP) / FOLLOW_FAR_SPAN) + FOLLOW_RETURN_EASE * smooth01((gap - FOLLOW_RETURN_FROM) / 6.0)
    val ratio0 = (1.0 + FOLLOW_GAP_GAIN * (gapGoal - gap)).coerceIn(FOLLOW_RATIO_MIN - ease, FOLLOW_RATIO_MAX) * live * (1.0 + s.foBoost) *
        (1.0 - 0.10 * s.foAssist) * (1.0 - FOLLOW_BEND * min(1.0, abs(s.foOmega) / turnCap) * brake) *
        (1.0 - (0.12 * smooth01((10.0 - s.foFree) / 8.0) + 0.15 * smooth01((5.0 - s.foFree) / 4.0)) * brake)   // a trunk close ahead on its way: it eases off gradually (up to 12 %) and goes round it, no snap
    val ratio = max(ratio0, 1.0 + FOLLOW_CLOSE_PUSH * close - ease)   // (close is 0 wherever ease is not: below FOLLOW_SAFE_GAP the floor is his pace, as before)
    val target = when {
        // while it slides apart and together it keeps his pace (with the Boost orb), so it stays just in front of him
        // (a little faster than he really is: at his pace exactly, any trunk on its way let him run through it, the run log of 20:04)
        s.foCaughtT >= 0.0 -> runnerTrue * FOLLOW_GUARD_RATIO
        // beside or behind him (he ran past it): it hurries back in front of him along his way, whatever the gap says (see orbAwayHeading); not the
        // run off after a catch at 1.3 x his boosted pace, which, aimed aside, only carried it off faster (20 m/s, 40 m in 2.5 s in the tests)
        // (far off - he has turned away from it - the sprint fades out to the far pace: the run log of 9 Dec, 05:13, with him turned 40 deg off, it
        // "regained" at 1.2 x his pace from 20 m to 37 m and was lost)
        regaining -> (FOLLOW_REGAIN_SPRINT + (1.0 - ease - FOLLOW_REGAIN_SPRINT) * smooth01((gap - FOLLOW_SAFE_GAP) / 6.0)).let { sp ->
            runner * max(min(ratio, sp + 0.1), sp) }
        // scurrying off: against the pace he really has (with the Boost orb), so the gap really opens
        // (once past its aim it eases off like anywhere else: before, the floor of 1.0 x his boosted pace held it at 23-30 m/s to 34 m)
        // (and by the gap alone, braking in time: it goes no faster than it can come down to his pace by its aim at FOLLOW_RUNOFF_BRAKE; the gap gain
        // and the catch's kick (foBoost) let it arrive at +7 m/s and overshoot by 8 m)
        // (his Boost running out within the next second is foreseen: it then drops his pace by a quarter at once, and the orb came down too late)
        s.foRunT > 0.0 -> (s.foGapGoal - gap).let { err ->
            val rt = if (s.powerUp == PowerUpType.BOOST) runner * (1.0 + (BOOST_FAST - 1.0) * smooth01(POWERUP_DURATION - s.powerUpTime)) else runner
            if (err > 0.0) rt + min(FOLLOW_CATCH_SPRINT * rt, sqrt(2.0 * FOLLOW_RUNOFF_BRAKE * err))
            else rt * (1.0 - (1.0 - FOLLOW_RATIO_MIN + ease) * smooth01(-err / 3.0))
        }
        else -> runner * ratio.coerceIn(0.7, if (catchable) FOLLOW_BOOST_RATIO else FOLLOW_RATIO_MAX + 0.08)
    }
    // No way round a trunk close ahead at this pace (every arc it can turn ends at the bark: foFree is short): it brakes as a runner would, to a pace
    // at which its arc is tight enough, instead of running up to the bark and stopping dead there (the run log of 17:45, right after the intro).
    // Only while there is an arc with some room (with none at all, free = 0, braking only made it crawl at 1.5 m/s for 4 s in front of the trunk: the
    // run log of 18:40, he ran past it and lost it behind him; then the bay check below plans a way out instead), and for FOLLOW_WALL_TIME at most.
    val stopV = sqrt(2.0 * FOLLOW_WALL_PLAN * max(0.0, s.foFree - 0.4)) + FOLLOW_WALL_MIN_V
    // And only when it is cornered (the best arc ends within FOLLOW_CORNER_FREE / half a second), never with him near (close > 0), and never in a catch or the
    // run off after it: the run log of 20:04 had it braking for a trunk 11-17 m ahead right after the catch (0.85 x his pace), he ran through it and past it.
    val cornered = s.foFree < max(FOLLOW_CORNER_FREE, 0.5 * s.fov)
    val walled = s.foPathN == 0 && cornered && close <= 0.0 && s.foCaughtT < 0.0 && s.foRunT <= 0.0 && !regaining &&
        s.foFree >= FOLLOW_WALL_ROOM && s.foWallT < FOLLOW_WALL_TIME && stopV < target
    s.foWallT = if (walled) s.foWallT + dt else max(0.0, s.foWallT - 0.5 * dt)
    // It cannot be run past: in front of him and within FOLLOW_GUARD_GAP (and not his to catch: no Boost orb, or just caught) it goes faster than he
    // really goes, and gets there quickly (FOLLOW_GUARD_ACC); no braking for a bend, a trunk or anything else. (The run log of 20:04: just caught, it
    // braked for a trunk 11 m ahead, he ran through it and past it, and then it never got in front of him again.)
    val aheadOfHim = (s.fox - s.x) * -sin(s.heading) + (s.foz - s.z) * -cos(s.heading)
    val guard = !catchable && gap < orbGuardGap(s) && aheadOfHim > -0.5
    val target2 = if (guard) max(target, runnerTrue * FOLLOW_GUARD_RATIO) else if (walled) stopV else target
    s.fov += ((target2 - s.fov) * min(1.0, dt / (if (walled || guard) 0.12 else FOLLOW_SPEED_TAU)))
        .coerceIn(-(if (walled) FOLLOW_WALL_DEC else if (gap > s.foGapGoal + 2.0 && s.foBeh != FOLLOW_FLEE) FOLLOW_FAR_DEC else FOLLOW_DEC) * dt,
            (if (guard) FOLLOW_GUARD_ACC else FOLLOW_ACC) * dt)

    // The Ghost orb is the runner's privilege: whatever power-up he has, the Follow orb never goes through a trunk.
    // Its route: the plan's slow waves, plus a quick small weave on top so that it never looks as if it ran on rails.
    s.foEscapeT = max(0.0, s.foEscapeT - dt)
    // Variety inside a run: every few seconds the route crossfades into another of the plans (another phase, too), and its strength breathes.
    // All of it goes through a low-pass and an ease-in after the intro, so the orb is livelier without a single sharp move.
    s.foAge += dt
    if (s.foBlendT < 0.0 && t >= s.foNextSwitch) {
        s.foSeg++
        val key = (s.foPhase * 1000.0).toInt()
        s.foPlanB = (s.foPlan + 1 + (hash(s.foSeg, key, 4711) * (FOLLOW_PLANS - 1)).toInt().coerceAtMost(FOLLOW_PLANS - 2)) % FOLLOW_PLANS
        s.foPhaseB = hash(s.foSeg, key, 9173) * 2 * PI
        s.foBlendT = 0.0
    }
    var mix = 0.0
    if (s.foBlendT >= 0.0) {
        s.foBlendT += dt
        mix = smooth01(s.foBlendT / FOLLOW_BLEND)
        if (s.foBlendT >= FOLLOW_BLEND) {
            s.foPlan = s.foPlanB; s.foPhase = s.foPhaseB; s.foBlendT = -1.0; mix = 0.0
            s.foNextSwitch = t + FOLLOW_SWITCH_MIN + hash(s.foSeg, (s.foPhase * 1000.0).toInt(), 3319) * FOLLOW_SWITCH_SPAN
        }
    }
    val route = (1.0 - mix) * followCurve(s.foPlan, t, s.foPhase) + (if (mix > 0.0) mix * followCurve(s.foPlanB, t, s.foPhaseB) else 0.0)
    val mood = 1.0 + 0.2 * sin(0.13 * t + s.foPhase) + 0.1 * sin(0.37 * t + 2.0 * s.foPhase)
    val ramp = smooth01((s.foAge - 1.0) / 11.0)   // the weave grows in slowly after the intro (full after ~12 s): the start is calm, the winding comes with the pace (the run log: a zigzag at the start was ugly)
    // The weave grows with the distance: close to the runner it goes straight (he must see where it is going), far from him it winds.
    val open = 0.6 + 0.4 * smooth01((s.foFree - 6.0) / 20.0)   // winds more where the way is open, calmer where trunks are near
    val zig = open * when (s.foBeh) { FOLLOW_WIND -> 1.15; FOLLOW_DRIFT -> 0.95; else -> 0.55 }   // the weave: full when it winds far off, a little in the middle, none when it flees
    val wish = (route * mood * FOLLOW_ROUTE_GAIN + 0.05 * sin(2.3 * t + s.foPhase * 2.1) + 0.03 * sin(3.9 * t + s.foPhase)) * ramp * zig
    // The sway: a slow, always-present wave on top of the route (period ~6 s and ~3.5 s, ~20 deg), also while it flees, so it is rarely dead straight;
    // it fades near trunks (the look-ahead has the say there) and is only for balance-straight moments to be absent.
    val sway = FOLLOW_SWAY * (0.6 * sin(FOLLOW_SWAY_W * t + s.foPhase * 3.1) + 0.4 * sin(1.9 * FOLLOW_SWAY_W * t + s.foPhase * 1.7 + 1.3)) *
        smooth01((s.foFree - 8.0) / 12.0) * ramp * (if (s.foBeh == FOLLOW_FLEE) 1.0 else 0.8)
    s.foPlanF += (wish + sway - s.foPlanF) * min(1.0, dt * FOLLOW_PLAN_EASE)
    // It never turns its route back towards the runner: a wish that would swing it round to face him is damped (up to 55 %), whichever
    // side he is on. It is a brake on the way back only; nothing pushes it towards him or the way he turns, so he cannot steer it. A lagging
    // runner (foAssist) also gets a calmer route.
    val lineH = atan2(-(s.fox - s.x), -(s.foz - s.z))
    // "Straight away" along the line from the runner would carry it more and more to the side when he does not turn after it (he runs straight on,
    // it goes off along the line, ends up abeam of him and then behind): the aim is bent towards the way he is heading once the orb is more than
    // ~20 deg off his heading, by up to 35 deg. It still goes away from him; it just stays ahead of where he is going.
    val bearing = wrapPi(lineH - s.heading)
    // Far from him (the run log: he turned 65 deg in 1.5 s, the orb went on along its line, ended abeam and then behind at 34 m: "lost") the aim may
    // bend much further towards his heading: from FOLLOW_LEAD_WIDE_FROM m up to FOLLOW_LEAD_MAX + FOLLOW_LEAD_WIDE by FOLLOW_LEAD_WIDE_FROM + 9 m.
    // (and right after a catch it keeps to the way he is heading, at any gap: while it slides apart and for FOLLOW_RUNOFF_STRAIGHT s of its run off it goes
    // straight ahead of him, so he sees where it went; then its winding comes back, eased in, for the rest of the run off: runOff 1 -> 0)
    val runOff = if (s.foCaughtT >= 0.0) 1.0 else if (s.foRunT > 0.0)
        1.0 - smooth01((FOLLOW_CATCH_RUN - s.foRunT - FOLLOW_RUNOFF_STRAIGHT) / FOLLOW_RUNOFF_EASE) else 0.0
    val leadMax = FOLLOW_LEAD_MAX + FOLLOW_LEAD_WIDE * max(runOff, smooth01((gap - FOLLOW_LEAD_WIDE_FROM) / 9.0))
    // Beside or behind him its aim is a point ahead of him on his way (orbAwayHeading), never "away along the line from him", which pointed back or
    // aside and carried it off out of his sight (the run log of 20:04: run past after the catch, it went off 30 m to his side).
    val awayH0 = if (regaining) orbAwayHeading(s)
        else lineH - (if (bearing > 0.0) 1.0 else -1.0) * min((FOLLOW_LEAD_GAIN + (1.0 - FOLLOW_LEAD_GAIN) * runOff) * max(0.0, abs(bearing) - FOLLOW_LEAD_FROM * (1.0 - runOff)), leadMax)
    // And never far off his way: its "away" is at most FOLLOW_AWAY_MAX_OFF off his heading. Beside him, "straight away along the line from him" pointed
    // out sideways (74 deg in the tests): it went off out of his sight at its full pace and was lost. Now it winds within his view and stays in front.
    val awayH = s.heading + wrapPi(awayH0 - s.heading).coerceIn(-FOLLOW_AWAY_MAX_OFF, FOLLOW_AWAY_MAX_OFF)
    val dAway = wrapPi(s.foh - awayH)
    val flexMax = 0.5 + 0.4 * ((22.0 - gap) / 10.0).coerceIn(0.0, 1.0)   // the closer the runner (from 22 m), the harder a wish that turns it back to him is damped (55 % -> 90 %)
    val flex = if (s.foPlanF * dAway > 0.0) 1.0 - flexMax * smooth01((abs(dAway) - 0.5) / 0.7) else 1.0
    // Right after a catch it does not change its direction: it runs off straight ahead of him for FOLLOW_RUNOFF_STRAIGHT s (the route's turns and the
    // turn episodes wait), so he sees where it went; then it winds again for the rest of the run off (the playtest: straight all the way was too tame).
    val plan = s.foPlanF * flex * (1.0 - 0.28 * s.foAssist) * (1.0 - (1.0 - FOLLOW_RUNOFF_WISH) * runOff)
    // Its aim is to go away from the runner, never back towards him: once its heading is more than ~20 deg off the way straight away from him, a
    // turn back to that way grows with the error (a smooth pull, no switch), so a dodge or a wish cannot leave it coming at him.
    val pull = -FOLLOW_AWAY_PULL * dAway * smooth01((abs(dAway) - 0.35) / 0.6) * (1.0 - (if (s.foEpiBig && s.foEpi != 0) FOLLOW_BIG_PULL_CUT else 0.0))
    s.foGhost = max(0.0, s.foGhost - dt)
    if (s.foPathN > 0) {
        followEscapePath(s, dt, runner, fast)
    } else {
        // Just out of a pocket: the route waves are muted so it does not turn straight back in, and they come back as a ramp (0.25 -> 1), not a step.
        val planGain = if (s.foEscapeT > 0.0) 0.25 + 0.75 * smooth01(1.0 - s.foEscapeT / FOLLOW_ESCAPE_TIME) else 1.0
        // The trunks: every FOLLOW_REPLAN s it plays a set of arcs (turns it could take, each with the lag it would build up with) a good way ahead and
        // takes the one that is free the longest, leads least back towards the runner and fits the route's wish and its present turn: so it
        // avoids a trunk in good time and never runs into a bay it could not get out of (every way out of it would be short).
        s.foPlanT -= dt
        if (s.foPlanT <= 0.0) { s.foPlanT = FOLLOW_REPLAN; val epi = if (runOff > 0.5) 0.0 else followTurnEpisode(s, t, FOLLOW_REPLAN, awayH, gap)
            // (while a big swing is on, the route's own wave is cut as the pull is: a route wave the other way cancelled the swing, and the orb went on straight for 10-13 s)
            val bigCut = if (s.foEpiBig && s.foEpi != 0) 1.0 - FOLLOW_BIG_PULL_CUT else 1.0
            orbLookAhead(s, awayH, plan * planGain * bigCut + pull + epi, turnCap) }
        // A swing that is still being played out (a trunk it slid round) has first call on the turning budget; the steering gets what is left (at least a quarter).
        val budget = max(0.25 * turnCap, turnCap - abs(s.foSnapV))
        // Soft mode (an escape): its sideways acceleration is limited by its pace, not only its turning rate: it turns off the straight early and gently, it
        // does not dodge a trunk at the last moment at the full rate; with room to turn a little more; only cornered (or out of his sight) the full rate.
        val calm = if (s.foSoftK > 0.5) when {
            regaining -> budget
            s.foFree > 20.0 -> min(min(budget, FOLLOW_OPEN_TURN), FOLLOW_LAT_ACC / max(s.fov, 6.0))
            s.foFree > max(FOLLOW_CORNER_FREE, 0.5 * s.fov) -> min(budget, FOLLOW_LAT_ACC_ROOM / max(s.fov, 6.0))
            else -> budget
        } else if (s.foFree > 20.0 && !regaining) min(budget, FOLLOW_OPEN_TURN) else budget   // (out of his sight it turns back in front of him with its full rate)   // in the open it never turns sharper than he does at his liveliest
        // Just after the intro rush it settles: for ~3 s it turns gently (trunks are rounded slowly and in good time), and the full turning rate comes back as a ramp
        // (the run log: the orb was still busy right after the rush). A flee gets the full rate at once.
        // (the gentle start is only for the open: with a trunk close ahead it has its full rate at once, or it runs up to the trunk and stops there, the run log of 17:45)
        val settle = if (s.foBeh == FOLLOW_FLEE || s.foFree < FOLLOW_BAY_FREE) 1.0 else 0.55 + 0.45 * smooth01((s.foAge - FOLLOW_INTRO_AGE - 0.5) / 2.5)
        // A light weave on the open stretches between the turn episodes and in an episode's hold on its new heading (a sway of ~±6 deg, ~0.7 m sideways, period FOLLOW_WEAVE_PERIOD): the lookahead
        // plans constant arcs, so in the open it held a dead straight line for 4-12 s between swings (3.0.0: straight 38 % of the time on Easy). Never in a
        // flee, an escape, the run-off after a catch, out of his sight or near a trunk (free < 20 m): there the plan alone steers.
        val weave = if (s.foFree > 24.0 && gap > 11.0 && !regaining && runOff <= 0.5 && s.foBeh != FOLLOW_FLEE && s.foEscapeT <= 0.0 && (s.foEpi == 0 || (s.foEpi == 2 && s.foEpiT < s.foEpiHold)) && !s.foIntro)
            FOLLOW_WEAVE * smooth01((s.foFree - 24.0) / 6.0) * smooth01(gap - 11.0) * sin(2.0 * PI * s.foAge / FOLLOW_WEAVE_PERIOD) else 0.0
        // A turn episode is flown, not only wished: its (low-passed) turning rate goes straight into the goal in the open (fading out from 20 to 14 m
        // of free way, from 28 to 22 m). Through the look-ahead alone it was mostly lost: the steadiness and gentleness costs kept the arc straight, and
        // the orb flew a dead straight line through 12 % of an Easy run while it was "turning off" (3.0.0). Turning the same way (or the plan straight)
        // the larger of the two wins; against the plan (a trunk to round) the plan alone steers (added, it was led into the wood on Hard).
        val epiK = if (s.foEpi != 0 && !regaining && runOff <= 0.5 && s.foEscapeT <= 0.0 && !s.foIntro) smooth01((s.foFree - 22.0) / 6.0) else 0.0
        val ew = s.foEpiW * epiK
        val planned = if (ew != 0.0 && s.foGoal * ew >= 0.0) sign(ew) * max(abs(s.foGoal), abs(ew)) else s.foGoal
        val goal = (planned + weave).coerceIn(-calm * settle, calm * settle)
        val maxStep = FOLLOW_TURN_ACCEL * dt
        s.foOmega += ((goal - s.foOmega) * min(1.0, dt / FOLLOW_OMEGA_TAU)).coerceIn(-maxStep, maxStep)
        s.foOmega = s.foOmega.coerceIn(-turnCap, turnCap)
        s.foh += s.foOmega * dt
    }

    // Through the wood only while it is in the bark: out of it for FOLLOW_GHOST_OUT s, the dash slips between the trunks again.
    if (s.foGhostThrough) {
        s.foGhostOutT = if (orbInBark(s)) 0.0 else s.foGhostOutT + dt
        if (s.foGhostOutT > FOLLOW_GHOST_OUT) { s.foGhostThrough = false; s.foGhostPinN = 0; s.foGhostOutT = 0.0 }
    }
    // After an escape its berth grows back to the usual one (eased: no shove off the bark).
    if (s.foPathN == 0) {
        val cm = orbClearMax(s)
        if (s.foClear < cm) s.foClear = min(cm, s.foClear + FOLLOW_CLEAR_RETURN * dt) else if (s.foClear > cm) s.foClear = cm   // (the soft mode's berth is the smaller one)
    }
    // Move in small steps and never let it into a trunk: should it touch one, it slides round it (it cannot pass through one).
    val steps = ceil(dt / 0.016).toInt().coerceAtLeast(1)
    val h = dt / steps
    for (i in 0 until steps) {
        val ox = s.fox; val oz = s.foz
        s.fox += -sin(s.foh) * s.fov * h
        s.foz += -cos(s.foh) * s.fov * h
        keepOrbOutOfTrunks(s)
        s.foLoopPath += hypot(s.fox - ox, s.foz - oz)
    }

    // The first thing it tries when it is wedged, in a bay, crawling or going round in circles: the soft mode (the core of a trunk is its only wall, the
    // berth smaller), and a look at once. Where that finds a way ahead, nothing else is needed: a gap between two close trunks is a way through, no planned
    // way out, no dash. It is tried once; with the soft mode already on (a catch, a way out under way) the rest follows as in v7: a planned way, then the dash.
    fun softFirst(): Boolean {
        if (s.foSoftT > 0.0 || s.foPathN > 0 || s.foGhost > 0.0 || s.foIntro) return false
        s.foSoftT = FOLLOW_SOFT_TIME; s.foSoftK = 1.0; s.foClear = min(s.foClear, FOLLOW_SOFT_CLEAR)
        orbLookAhead(s, awayH, 0.25 * plan + pull, turnCap)
        s.foPlanT = FOLLOW_REPLAN
        return s.foFree >= max(FOLLOW_SOFT_FREE, 0.75 * s.fov)
    }
    // Cornered with him about to reach it (4.0.0, the run log "beragadt", Hard at 17.5 m/s): the way ahead blocked (free 0 m), the orb hardly getting
    // on (a planned way had just led it into a pocket between two trunks that touch), and he 11 m back. The wedge check below needs a full window and
    // then tries a planned way first: it went on 0.5 s, he closed to 2 m, ran into the trunk and the run ended. Now, in that state, the dash comes at once.
    // (getting on means away from him: in the pocket it slid along the bark at ~10 m/s, sideways and back, which a plain distance counts as going)
    // (and on a planned way out that does not get it on: the sweep of 4.0.1 had it crawl along a 27-point way while he came from 10 m to 3.6 m)
    if (s.foGhost <= 0.0 && s.foCaughtT < 0.0 && !s.foIntro && (s.foFree < FOLLOW_BLOCKED || s.foPathN > 0) && s.foStuckT > 0.1 && gap > 1e-6 &&
        ((s.fox - s.foPx) * (s.fox - s.x) + (s.foz - s.foPz) * (s.foz - s.z)) / gap < FOLLOW_CRAWL_RATIO * runner * s.foStuckT &&
        runnerTooNear(s, runner, FOLLOW_CORNER_TTC)) {
        startGhostEscape(s, force = true)
        // It turns to the dash's line on the spot (in the dash's glow): flying round to it at its turning rate it went on along the bark and was pinned
        // by the next trunk (the replay of the log: a free line 25 deg off, and it stuck 1.4 m on).
        s.foh = s.foGhostH; s.foOmega = 0.0; s.foSnap = 0.0; s.foSnapV = 0.0
        // (with him this near there is no window to wait for: the replay of the log had the dash pinned at the very spot for another 0.3 s. When even
        // the dash's best line runs into bark within FOLLOW_CORNER_LINE m, it goes through the wood at once; only until it is out of that bark, as any through-mode)
        if (!s.foGhostThrough && runnerTooNear(s, runner, FOLLOW_GHOST_REAIM_TTC) && ghostLineBlocked(s, s.foGhostH)) { s.foGhostThrough = true; s.foGhostPinN = 2 }
    }
    // Wedged between trunks: it has hardly moved although it is going at speed. It swings off the freest way (a wide choice, even back).
    s.foStuckT += dt
    if (s.foStuckT >= FOLLOW_STUCK_CHECK * (1.0 - 0.3 * fast)) {
        val moved = hypot(s.fox - s.foPx, s.foz - s.foPz)
        val expected = s.fov * s.foStuckT
        // How fast it really gets on (a trunk it is pressed against holds it back whatever its pace says): slower than half his pace, window after
        // window, outside a catch and not on a planned way or a dash, it is crawling, even in the quiet time after an escape (the tests: pressed against
        // a trunk at "17.8 m/s" it hardly moved for 2 s, as the quiet time after a way out muted the wedge check, and he ran away from it).
        val realSlow = moved < FOLLOW_CRAWL_RATIO * runner * s.foStuckT && s.foCaughtT < 0.0 && s.foPathN == 0 && s.foGhost <= 0.0
        s.foSlowWin = if (realSlow) s.foSlowWin + s.foStuckT else 0.0
        // Pinned outright (it has not got anywhere, FOLLOW_PIN_WINDOWS windows in a row, whatever it is doing: the tests had it held fast against a trunk for 3 s while
        // one planned way after the other was given up at once and the dash never came): the dash, now.
        s.foPinN = if (moved < FOLLOW_PINNED * expected && s.foGhost <= 0.0 && s.foCaughtT < 0.0) s.foPinN + 1 else if (s.foPathN > 0 && s.foPathT < 1.0) s.foPinN else 0   // (a way out just planned may first turn on the spot: it gets its second)
        if (s.foPinN >= FOLLOW_PIN_WINDOWS && (s.foPathN == 0 || s.foPathT > 1.0)) { s.foPinN = 0; if (!softFirst()) startGhostEscape(s, force = true); s.foSlowWin = 0.0 }
        s.foPx = s.fox; s.foPz = s.foz; s.foStuckT = 0.0
        // Wedged, or only just not: it hardly moves although it is going at speed (sooner, if the runner is near; he must not catch it in a pocket).
        val need = if (gap < catchD * 1.5) 0.6 else 0.32
        if (s.foGhost > 0.0) {
            // Pinned in the dash: first it aims again from where it is (another gap), and only pinned once more (the trunks really touch, there is no gap)
            // does it go through the wood; and only until it is out of that bark again (see stepFollowOrb), not for the rest of the dash.
            if (moved < FOLLOW_GHOST_PINNED * expected) {
                s.foGhostPinN++
                // (with him about to reach it there is no time to aim again: a second pinned window at his top pace (17.5 m/s on Hard) let him run
                // through it and past it in the tests; then it goes through the wood at once)
                if (s.foGhostPinN == 1 && !runnerTooNear(s, runner, FOLLOW_GHOST_REAIM_TTC)) {
                    val h = ghostHeading(s, s.foh, s.foGhostH)
                    s.foGhostH = h; s.foPathX[0] = s.fox; s.foPathZ[0] = s.foz
                    s.foPathX[1] = s.fox - sin(h) * 14.0; s.foPathZ[1] = s.foz - cos(h) * 14.0
                } else s.foGhostThrough = true
            } else if (!s.foGhostThrough) s.foGhostPinN = 0
        } else if (s.foPathN > 0) {
            if (moved < 0.3 * expected && s.foPathT > 0.5) {          // the way it planned is blocked after all: a roomier plan, or the last resort
                s.foPathTry = min(3, s.foPathTry + 1)
                if (s.foPathTry >= 3 || runnerTooNear(s, runner, FOLLOW_GHOST_TTC) || !orbPlanEscape(s)) startGhostEscape(s)   // (the roomiest way blocked as well: it does not circle in the pocket, it slips out; the ghost is the last resort of three)
            }
        } else if (moved < need * expected && (s.foEscapeT <= 0.0 || moved < FOLLOW_PINNED * expected)) {   // (pinned: the muted time must not keep it wedged)
            s.foPathTry = 0
            if (runnerTooNear(s, runner, FOLLOW_GHOST_TTC)) startGhostEscape(s) else if (!softFirst() && !orbPlanEscape(s)) startGhostEscape(s)
            restartLoopWindow(s)
        }
    }
    // A bay: every way ahead ends within a few metres although it is going at speed (the log: the free way 15 -> 0 m with hardly any turn, and the planned way
    // only started once it was pinned: gap 8 m, then the ghost). It plans its way out of the bay while there is still room to turn, not after the wedge.
    // (going at speed: its own pace or, once it has braked for a trunk, his; the run log of 18:40 had it braked to 1.5 m/s, and then it was never a bay)
    s.foBayT = if (s.foFree < max(FOLLOW_BAY_FREE, 0.75 * s.fov) && max(s.fov, runner) > 6.0 && s.foPathN == 0 && !s.foIntro) s.foBayT + dt else 0.0
    // (blocked outright, the quiet time after an escape and the first seconds do not hold it back: the run log had it sliding along a trunk with the way ahead at 0 m for up to 3 s)
    val blocked = s.foFree < FOLLOW_BLOCKED
    if (s.foBayT > FOLLOW_BAY_TIME && (s.foEscapeT <= 0.0 || blocked) && s.foPathN == 0 && (s.foAge > 6.0 || (blocked && s.foAge > FOLLOW_INTRO_AGE)) && t - s.foBayLast > (if (blocked) 1.0 else 2.0)) {
        s.foBayLast = t; s.foBayT = 0.0; s.foPathTry = 0
        if (softFirst()) { /* a way through the gap between the trunks, with the soft walls: nothing more to do */ }
        else if (pocketAgain(s, t)) startGhostEscape(s)   // (the third pocket in a few seconds: it does not go round the same trunks again, it slips through)
        else orbPlanEscape(s)   // (no way found: nothing yet, the wedge check below is still the last resort)
    }
    // Crawling: whatever the reason, it must not dawdle in front of a trunk at a fraction of his pace (the run log of 18:40: 1.5-4 m/s for 4 s, none of
    // the checks above saw it, as it was moving at the pace it meant to). Past FOLLOW_CRAWL_TIME it plans a way out, or dashes when he is about to reach it.
    val crawling = s.foPathN == 0 && s.foCaughtT < 0.0 && s.fov < FOLLOW_CRAWL_RATIO * runner
    s.foCrawlT = if (crawling) s.foCrawlT + dt else 0.0
    if (s.foCrawlT > FOLLOW_CRAWL_TIME || s.foSlowWin > FOLLOW_CRAWL_TIME) {
        s.foCrawlT = 0.0; s.foSlowWin = 0.0; s.foPathTry = 0; s.foWallT = FOLLOW_WALL_TIME
        if (runnerTooNear(s, runner, FOLLOW_GHOST_TTC)) startGhostEscape(s) else if (!softFirst() && !orbPlanEscape(s)) startGhostEscape(s)
    }
    // Going round in circles: lots of path, hardly any progress over a longer window (the wedge check above cannot see that, the orb keeps moving).
    s.foLoopT += dt
    if (s.foLoopT >= FOLLOW_LOOP_CHECK) {
        val net = hypot(s.fox - s.foLoopX, s.foz - s.foLoopZ)
        val looping = s.foLoopPath > 0.5 * s.fov * s.foLoopT && net < FOLLOW_LOOP_RATIO * s.foLoopPath
        restartLoopWindow(s)
        if (looping && s.foEscapeT <= 0.0 && s.foPathN == 0) {
            s.foPathTry = 0
            if (!softFirst() && (pocketAgain(s, t) || !orbPlanEscape(s))) startGhostEscape(s)
        }
    }

    // Nearly caught: a lens kick (the push of speed is in the pace above); it does not swerve: it steers away as it always does.
    if (s.foCool <= 0.0 && gap < catchD && s.foPathN == 0) {
        s.foKick = 0.0
        s.foCool = FOLLOW_CATCH_COOLDOWN
    }
    if (s.foSnap != 0.0 || s.foSnapV != 0.0) {
        // The swing is eased in as well as out: its rate follows the wish through a low-pass, so a dart starts and ends as a curve, not a kink.
        val snapRate = orbMix(s, FOLLOW_SNAP_RATE, FOLLOW_SOFT_SNAP_RATE)
        val want = (s.foSnap * FOLLOW_SWING).coerceIn(-snapRate, snapRate)
        s.foSnapV += (want - s.foSnapV) * min(1.0, dt * 8.0)
        var d = s.foSnapV * dt
        if (s.foPathN == 0 && s.foGhost <= 0.0) {
            // The swing shares the step's turning budget with the ordinary steering: together they never turn it sharper than the runner could.
            val room = max(0.0, (turnCap - abs(s.foOmega)) * dt)
            d = d.coerceIn(-room, room)
            s.foSnapV = d / dt
        }
        s.foh += d; s.foSnap -= d
        if (abs(s.foSnap) < 1e-3 && abs(s.foSnapV) < 1e-2) { s.foSnap = 0.0; s.foSnapV = 0.0 }
    }
    // How long it has been going (nearly) straight: the count restarts whenever its heading leaves FOLLOW_STRAIGHT_BAND round where the count started, and
    // in an escape, a dash or the intro. A long enough straight makes a big swing due (see followTurnWish).
    if (s.foPathN > 0 || s.foGhost > 0.0 || s.foIntro || abs(wrapPi(s.foh - s.foStrH)) > FOLLOW_STRAIGHT_BAND) { s.foStrH = s.foh; s.foStraightT = 0.0 } else s.foStraightT += dt
    keepOrbOutOfTrunks(s)   // whatever happened above, it leaves this step outside every trunk
}

// ---- Follow orb: turn episodes and big swings ----------------------------------------------
/**
 * The turn episode's wish (rad/s, added to the steering wish): phase 1 turns off the heading it had by a set amount, phase 2 turns back to exactly that
 * heading (never further, never to a "middle"), within [FOLLOW_EPI_BACK_MAX] s. It starts only in the open, never in a flee, an escape or soon after
 * one, and only to the side that does not face the runner; a trunk in the way ends it (the look-ahead steers round it as always, and the way back
 * then simply starts from there). Called once per look-ahead step, [step] seconds.
 */
private fun followTurnEpisode(s: Simulation, t: Double, step: Double, awayH: Double, gap: Double): Double {
    // The wish is low-passed (about 1.2 s), so the way off and the way back join in a curve: never a switch from one turn to the other (an S).
    val k = min(1.0, step * 2.2)
    val w = followTurnWish(s, t, step, awayH, gap)
    s.foEpiW += (w - s.foEpiW) * k
    return s.foEpiW
}

private fun followTurnWish(s: Simulation, t: Double, step: Double, awayH: Double, gap: Double): Double {
    if (s.foEpi == 0) {
        val leading = s.foLeadDir != 0.0 && t - s.foLeadT < 3.0
        // The big swing is due after a longer straight (and not before its own pause): it ignores the ordinary pause, not any of the safety checks below.
        val bigOk = s.foStraightT >= FOLLOW_BIG_AFTER && t >= s.foBigNext && s.foFree >= FOLLOW_BIG_FREE && gap >= FOLLOW_BIG_GAP_MIN &&
            s.foBeh != FOLLOW_FLEE && !orbCatchable(s) && s.foCaughtT < 0.0 && s.foRunT <= 0.0
        if ((t < s.foEpiNext - (if (leading) 2.0 else 0.0) && !bigOk) || (s.foBeh == FOLLOW_FLEE && gap < 13.0) || s.foEscapeT > 0.0 || s.foFree < FOLLOW_EPI_FREE || s.foAge < (if (bigOk) FOLLOW_BIG_AGE else 12.0) || gap > FOLLOW_EPI_GAP) return 0.0
        // Near the runner the turn is small, far from him it may be bigger.
        val far = smooth01((gap - 10.0) / 12.0)
        val amt = if (bigOk) (FOLLOW_BIG_MIN + FOLLOW_BIG_SPAN * hash(s.foEpiN, (s.foPhase * 1000.0).toInt(), 5503)) * (0.85 + 0.3 * min(1.0, s.foEnergy)) * (0.85 + 0.15 * far)
            else (FOLLOW_EPI_MIN + FOLLOW_EPI_SPAN * hash(s.foEpiN, (s.foPhase * 1000.0).toInt(), 5501)) * (0.7 + 0.9 * far) * (0.85 + 0.3 * min(1.0, s.foEnergy))   // (and a little bigger when he is lively)
        // far from him it holds the new heading for long (a long straight way), near him only briefly; a big swing is only touched on and comes back
        s.foEpiHold = if (bigOk) FOLLOW_BIG_HOLD_MIN + FOLLOW_BIG_HOLD_SPAN * far else 0.6 + 2.6 * far
        // After a turn he has stuck to (0.6 s+), the next episode starts the same way: it looks as if it leads him and he follows (he cannot steer it: it
        // only chooses the side, only when an episode is due, and the checks below still keep it from turning at him).
        var dir = if (leading) s.foLeadDir else if (hash(s.foEpiN, (s.foPhase * 1000.0).toInt(), 7717) < 0.5) -1.0 else 1.0
        s.foLeadDir = 0.0
        // never to the side that turns it towards the runner: it must stay within ~50 deg of the way straight away from him
        if (abs(wrapPi(s.foh + dir * amt - awayH)) > 0.9) dir = -dir
        if (abs(wrapPi(s.foh + dir * amt - awayH)) > 0.9) { s.foEpiNext = t + 2.0; return 0.0 }
        s.foEpi = 1; s.foEpiT = 0.0; s.foEpiH0 = s.foh; s.foEpiDir = dir; s.foEpiAmt = amt; s.foEpiN++
        s.foEpiBig = bigOk
        if (bigOk) s.foBigNext = t + FOLLOW_BIG_PAUSE + FOLLOW_BIG_PAUSE_SPAN * hash(s.foEpiN, 77, 4409)
    }
    s.foEpiT += step
    // A bay or a close runner ends the episode on the spot (the log: the way back to the old heading led it straight into a dead end, free 19 -> 1 m): it just steers.
    if (s.foFree < 10.0 || gap > FOLLOW_EPI_GAP + 3.0 || (s.foBeh == FOLLOW_FLEE && gap < 12.0) || s.foEscapeT > 0.0 || s.foPathN > 0) {
        s.foEpi = 0; s.foEpiNext = t + 1.5
        return 0.0
    }
    val off = wrapPi(s.foh - s.foEpiH0)          // how far it has turned off (signed)
    if (s.foEpi == 1) {
        // aborted by an escape, a flee or a short way: go straight to the way back
        if (abs(off) >= s.foEpiAmt || s.foEpiT > 4.0) { s.foEpi = 2; s.foEpiT = 0.0 }
        else return s.foEpiDir * (if (s.foEpiBig) FOLLOW_BIG_RATE else FOLLOW_EPI_RATE)
    }
    // phase 2: a short pause on the new heading, then back to the heading it had (at most as far as it turned), then it is over
    if (abs(off) < 0.12 || s.foEpiT > FOLLOW_EPI_BACK_MAX) {
        s.foEpi = 0; s.foEpiNext = t + (FOLLOW_EPI_PAUSE + FOLLOW_EPI_PAUSE_SPAN * hash(s.foEpiN, 91, 3187)) * (1.3 - 0.5 * min(1.0, s.foEnergy)) * (if (s.foEpiBig) 0.6 else 1.0)   // (a lively runner: shorter pauses; after a big swing the next small one comes sooner)
        return 0.0
    }
    if (s.foEpiT < s.foEpiHold) return 0.0
    return -sign(off) * (if (s.foEpiBig) FOLLOW_BIG_RATE else FOLLOW_EPI_RATE) * min(1.0, 0.25 + abs(off) / 0.3)   // eases off as it nears the old heading
}

// ---- Follow orb: small helpers (easing curves, standing trunks) ----------------------------
private fun restartLoopWindow(s: Simulation) { s.foLoopT = 0.0; s.foLoopX = s.fox; s.foLoopZ = s.foz; s.foLoopPath = 0.0 }

/**
 * Whether a trunk is still there for the Follow orb. A tree the shockwave has committed to (s.cleared) is only really gone when its removal
 * time (s.clearedAt) has come: until then it is drawn, so the orb must not fly through it.
 */
private fun trunkStands(s: Simulation, tree: Tree): Boolean {
    if (!s.cleared.contains(tree.id)) return true
    val at = s.clearedAt[tree.id] ?: return false
    return s.elapsed < at
}

// One continuous overtaking arc: starts behind, sweeps past on a curved lane, then settles ahead.
private fun smooth01(u: Double): Double { val c = u.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }
/** The quintic smootherstep: no speed and no acceleration at either end. */
private fun smoother01(u: Double): Double { val c = u.coerceIn(0.0, 1.0); return c * c * c * (c * (c * 6 - 15) + 10) }

// ---- Follow orb: the intro (behind him, past him, ahead) -----------------------------------
/**
 * How far ahead of the runner the orb is, over the intro (u = 0..1 of FOLLOW_INTRO_TIME). The timeline is pinned by the constants:
 * FOLLOW_BEHIND behind at the start, 2 m behind at FOLLOW_BESIDE_FROM, 2 m ahead at FOLLOW_BESIDE_TO (a slow, steady pass: the visible part),
 * FOLLOW_START ahead at the end. Smooth (C1) through the knots, so the speed never jumps.
 */
private fun introAhead(u: Double): Double {
    val t = u.coerceIn(0.0, 1.0) * FOLLOW_INTRO_TIME
    val slow = 4.0 / (FOLLOW_BESIDE_TO - FOLLOW_BESIDE_FROM)
    return when {
        t <= FOLLOW_BESIDE_FROM -> hermite5(t / FOLLOW_BESIDE_FROM, -FOLLOW_BEHIND, -2.0, FOLLOW_BESIDE_FROM, 0.0, slow)
        t <= FOLLOW_BESIDE_TO -> -2.0 + slow * (t - FOLLOW_BESIDE_FROM)
        else -> {
            val h = FOLLOW_INTRO_TIME - FOLLOW_BESIDE_TO
            hermite5((t - FOLLOW_BESIDE_TO) / h, 2.0, FOLLOW_INTRO_END, h, slow, 0.0)
        }
    }
}

/** A quintic Hermite segment with the given ends and end slopes and no acceleration at either end: the pace changes smoothly through the knots too. */
private fun hermite5(s: Double, y0: Double, y1: Double, h: Double, m0: Double, m1: Double): Double {
    val s3 = s * s * s; val s4 = s3 * s; val s5 = s4 * s
    return (1 - 10 * s3 + 15 * s4 - 6 * s5) * y0 + (s - 6 * s3 + 8 * s4 - 3 * s5) * h * m0 +
        (10 * s3 - 15 * s4 + 6 * s5) * y1 + (-4 * s3 + 7 * s4 - 3 * s5) * h * m1
}

private fun introPassOffset(u: Double, side: Double, startLateral: Double, endLateral: Double): Pair<Double, Double> {
    val t = u.coerceIn(0.0, 1.0)
    val bell = sin(PI * t).let { it * it }   // (zero slope at both ends: the orb joins the runner's pace sideways as it does forwards, no kink at the hand-over)
    val ahead = introAhead(t)
    val baseLateral = startLateral + (endLateral - startLateral) * smoother01(t)
    val lateral = baseLateral + side * FOLLOW_PASS * bell
    return ahead to lateral
}

/**
 * Places the intro orb in the runner's current frame. Tree-avoidance displacement is retained
 * as a smoothed offset, rather than being discarded and recomputed as a fresh lateral jump.
 */
fun placeIntroOrb(s: Simulation, dt: Double = 1.0 / 60.0) {
    val u = (s.foIntroT / FOLLOW_INTRO_TIME).coerceIn(0.0, 1.0)
    val side = if (s.foLat0 >= 0.0) 1.0 else -1.0
    val (ahead, lat) = introPassOffset(u, side, s.foLat0, s.foLane)
    val h = s.heading
    val fwdX = -sin(h); val fwdZ = -cos(h)
    val rightX = cos(h); val rightZ = -sin(h)
    val baseX = s.x + fwdX * ahead + rightX * lat
    val baseZ = s.z + fwdZ * ahead + rightZ * lat

    s.fox = baseX
    s.foz = baseZ
    nudgeIntroOrb(s)
    val targetNudgeX = s.fox - baseX
    val targetNudgeZ = s.foz - baseZ
    // The sideways give follows its target as a critically damped spring with a cap on its speed and on its acceleration: it eases into a dodge and out of it
    // (the speed is continuous: no kink where a rate limit used to bite, which read as a quick, robotic sidestep), and never overshoots.
    introNudgeSpring(s, targetNudgeX, targetNudgeZ, dt, INTRO_NUDGE_W, INTRO_NUDGE_V, INTRO_NUDGE_A)
    s.fox = baseX + s.foIntroNudgeX
    s.foz = baseZ + s.foIntroNudgeZ
    keepOrbOutOfTrunks(s)
    // The run log of 13:26-13:45: the orb twitched sideways by 0.5-1.7 m within a tenth of a second among the trunks (its side speed jumped between +10 and -17 m/s).
    // The spring above is smooth, but the push out of a trunk's berth, which comes after it, is a hard projection, and where two berths meet it jumps from one side
    // to the other. So what is off the nominal pass (the spring's give and that push together) goes through one more critically damped glide, and the orb is drawn
    // there: the pass itself (the timeline) is untouched, in the open there is nothing to glide, and a jump of the push becomes a short, round move.
    glideIntroOrb(s, s.fox - baseX, s.foz - baseZ, dt)
    s.fox = baseX + s.foIntroGX
    s.foz = baseZ + s.foIntroGZ
    keepOrbOutOfTrunks(s)   // (a safety only: the glide lags the push, it never leads the orb into a trunk, so this finds next to nothing)
    // The runner's turning rate this step (his heading was copied to foh at the start of the step), low-passed: it is what the orb takes over
    // as foOmega when the intro ends, so the hand-over continues the curve he is on instead of starting from a straight line.
    if (dt > 1e-6) {
        val runnerRate = (wrapPi(h - s.foh) / dt).coerceIn(-FOLLOW_TURN_RATE, FOLLOW_TURN_RATE)
        s.foOmega += (runnerRate - s.foOmega) * (1.0 - exp(-6.0 * dt))
    }
    s.foh = h
}

// ---- The drawn orb: smoothing, kept out of the trunks --------------------------------------
private const val ORB_DRAW_W = 16.0    // the drawn orb's natural frequency (rad/s): a push of 1 m is covered in ~0.15 s, critically damped (no overshoot, no jump in speed)
private const val ORB_DRAW_SNAP = 3.5  // a jump of more than this (m: a teleport, a dash through the wood, a new run) is not smoothed

/**
 * The orb is DRAWN at its offset from the runner ([Simulation.foDrawRX]/[Simulation.foDrawRZ]) run through a critically damped spring, not at its true place.
 * The orb itself is steered smoothly, but where it is pushed out of a trunk's berth, or where a dodge around two trunks changes side, its true place jumps
 * (the run log of 17:34-17:36: 0.5-1.7 m within a tenth of a second, three times plainly ugly). The offset from the runner is used because it changes slowly
 * (the orb keeps his pace), so the spring adds a lag of only ~0.1 s x the speed it gains on him, a few decimetres, where one in the world frame would lag by metres.
 * Only the picture: the simulation, the catch, the sound and the hint arrow use the true place. Works for the Survive orb too (the same fox/foz).
 */
fun updateOrbDraw(s: Simulation, dt: Double) {
    val rx = s.fox - s.x; val rz = s.foz - s.z
    if (!s.foDrawOn || hypot(rx - s.foDrawRX, rz - s.foDrawRZ) > ORB_DRAW_SNAP) {
        s.foDrawOn = true; s.foDrawRX = rx; s.foDrawRZ = rz; s.foDrawVX = 0.0; s.foDrawVZ = 0.0
        return
    }
    var left = dt.coerceIn(0.0, 0.1)
    val w = ORB_DRAW_W
    while (left > 1e-9) {
        val h = min(left, 1.0 / 120.0)
        left -= h
        val ax = w * w * (rx - s.foDrawRX) - 2.0 * w * s.foDrawVX
        val az = w * w * (rz - s.foDrawRZ) - 2.0 * w * s.foDrawVZ
        s.foDrawVX += ax * h; s.foDrawVZ += az * h
        s.foDrawRX += s.foDrawVX * h; s.foDrawRZ += s.foDrawVZ * h
    }
    keepDrawnOrbOutOfTrunks(s)
}

/**
 * The spring above lags by ~2/[ORB_DRAW_W] s x the orb's speed RELATIVE to the runner. That is a few decimetres while both run straight, but when he turns
 * harder than the orb (or the orb turns away from his line) the relative speed is several m/s and the picture trails the true place by up to a metre,
 * sideways: the true orb keeps 0.86 m from the axis of a thin trunk (the run log "it still goes through": a thin tree, plain WIND, no escape), the drawn one
 * is then seen going through it. So the drawn place is kept out of every standing trunk as well, by the orb's own radius: it slides round the bark
 * (a continuous move, the push is along the surface) and never through it. Not in the through mode (the true orb is in the wood there, by design).
 */
private fun keepDrawnOrbOutOfTrunks(s: Simulation) {
    if (s.foGhost > 0.0 && s.foGhostThrough) return
    var px = s.x + s.foDrawRX; var pz = s.z + s.foDrawRZ
    val trees = orbTrees(s, 6.0)
    if (trees.isEmpty()) return
    var moved = false
    for (pass in 0 until 4) {
        var pushed = false
        for (tree in trees) {
            val dx0 = px - tree.x; val dz0 = pz - tree.z
            if (dx0 * dx0 + dz0 * dz0 > 16.0) continue
            if (!trunkStands(s, tree)) continue
            val (cx, cz) = tree.collisionRadii
            val ax = cx - PLAYER_COLLISION_RADIUS + ORB_BODY_RADIUS; val az = cz - PLAYER_COLLISION_RADIUS + ORB_BODY_RADIUS   // (the same wall as orbWall's floor)
            var dx = dx0; var dz = dz0
            if (dx == 0.0 && dz == 0.0) { dx = 0.01 * cos(s.foh); dz = -0.01 * sin(s.foh) }
            val e = sqrt((dx / ax) * (dx / ax) + (dz / az) * (dz / az))
            if (e >= 1.0) continue
            px = tree.x + dx / e; pz = tree.z + dz / e
            pushed = true; moved = true
        }
        if (!pushed) break
    }
    if (moved) { s.foDrawRX = px - s.x; s.foDrawRZ = pz - s.z }
}

// ---- Follow orb: the intro's glide and nudge spring ----------------------------------------
private const val INTRO_GLIDE_W = 9.0     // the glide's natural frequency (rad/s): a jump of the target is covered in ~0.4 s, with no jump in speed and no overshoot (2 / 9 = 0.22 s of lag)

/** Moves the intro orb's give off its nominal pass ([foIntroGX]/[foIntroGZ], world axes) towards [tx]/[tz] as a critically damped spring. The first call starts it on the target. */
private fun glideIntroOrb(s: Simulation, tx: Double, tz: Double, dt: Double) {
    if (!s.foIntroGlide) {
        s.foIntroGlide = true; s.foIntroGX = tx; s.foIntroGZ = tz; s.foIntroGVX = 0.0; s.foIntroGVZ = 0.0
        return
    }
    var left = dt.coerceIn(0.0, 0.1)
    val w = INTRO_GLIDE_W
    while (left > 1e-9) {
        val h = min(left, 1.0 / 120.0)
        left -= h
        val ax = w * w * (tx - s.foIntroGX) - 2.0 * w * s.foIntroGVX
        val az = w * w * (tz - s.foIntroGZ) - 2.0 * w * s.foIntroGVZ
        s.foIntroGVX += ax * h; s.foIntroGVZ += az * h
        s.foIntroGX += s.foIntroGVX * h; s.foIntroGZ += s.foIntroGVZ * h
    }
}

private const val INTRO_LEAD_FWD_MIN = -3.0   // the pass may end this much shorter (m), so at least 7 m ahead of him (FOLLOW_INTRO_END 10): -6 was set when the pass ended 14 m out, and with the end at 10 m it handed over at 4-5 m
private const val INTRO_LEAD_FWD_MAX = 3.0
private const val INTRO_LEAD_MAX = 4.5      // the most the intro orb's path is shifted sideways for the trunks ahead (m)
private const val INTRO_NUDGE_W = 3.0      // the Follow intro's dodge spring: natural frequency (rad/s, settles in ~1.5 s), top speed (m/s), top acceleration (m/s^2)
private const val INTRO_NUDGE_V = 2.4
private const val INTRO_NUDGE_A = 7.0
private const val SURVIVE_NUDGE_W = 3.6
private const val SURVIVE_NUDGE_V = 2.4
private const val SURVIVE_NUDGE_A = 8.0

/**
 * Moves the intro orb's sideways give (foIntroNudgeX/Z) towards [targetX]/[targetZ] as a critically damped spring (natural frequency [w], so no overshoot),
 * its speed capped at [vMax] and its acceleration at [aMax]: the give starts and stops smoothly however suddenly a trunk comes into range.
 */
fun introNudgeSpring(s: Simulation, targetX: Double, targetZ: Double, dt: Double, w: Double, vMax: Double, aMax: Double) {
    val h = dt.coerceIn(0.0, 0.1)
    if (h <= 0.0) return
    var ax = w * w * (targetX - s.foIntroNudgeX) - 2.0 * w * s.foIntroVX
    var az = w * w * (targetZ - s.foIntroNudgeZ) - 2.0 * w * s.foIntroVZ
    val al = hypot(ax, az)
    if (al > aMax) { ax *= aMax / al; az *= aMax / al }
    s.foIntroVX += ax * h; s.foIntroVZ += az * h
    val vl = hypot(s.foIntroVX, s.foIntroVZ)
    if (vl > vMax) { s.foIntroVX *= vMax / vl; s.foIntroVZ *= vMax / vl }
    s.foIntroNudgeX += s.foIntroVX * h; s.foIntroNudgeZ += s.foIntroVZ * h
}

// ---- Survive orb: the rush past him --------------------------------------------------------
private var surviveSideFlip = 1.0

/** The side the Survive intro orb passes on: it alternates, right then left then right, from one run to the next (for as long as the app lives). */
fun nextSurviveSide(): Double { surviveSideFlip = -surviveSideFlip; return surviveSideFlip }

/**
 * The Survive intro orb, in the runner's frame like the Follow intro's: from [SURVIVE_ORB_FAR] ahead (in the fog and the dying light) it weaves
 * from side to side between the trunks (the weave dies down as it nears), passes [SURVIVE_ORB_BEAM] abeam on side [Simulation.soSide] and swings
 * away behind him, gone when the dark pause is over. His heading is free, so everything is relative to it; the trunks bend its way as for
 * the Follow intro's orb (nudgeIntroOrb, looking along its way towards him) and it never goes through one.
 */
fun placeSurviveOrb(s: Simulation, dt: Double) {
    val u = ((s.surviveTime - SURVIVE_ORB_START) / SURVIVE_ORB_TIME)
    val on = s.surviveTime >= 0 && u >= 0.0 && u <= 1.0 && s.phase == Phase.RUNNING
    if (!on) { s.soOn = false; return }
    if (!s.soOn) { s.soOn = true; s.foIntroNudgeX = 0.0; s.foIntroNudgeZ = 0.0; s.foIntroVX = 0.0; s.foIntroVZ = 0.0 }
    val ahead = SURVIVE_ORB_FAR * (1.0 - 2.0 * u)   // m ahead of him: linear, from +FAR to -FAR (it is the passing that is fast: about 22 m/s against him)
    val far = smooth01(ahead / 22.0)          // 1 while it is far, 0 when it is near or past
    val gone = smooth01(-ahead / 16.0)        // 0 until it has passed, then 1: it swings away
    val weave = far * 3.2 * sin(2.0 * PI * 1.7 * u + 0.6)
    val lat = s.soSide * (SURVIVE_ORB_BEAM + 4.0 * far + 3.5 * gone) + weave
    val h = s.heading
    val baseX = s.x - sin(h) * ahead + cos(h) * lat
    val baseZ = s.z - cos(h) * ahead - sin(h) * lat
    s.fox = baseX; s.foz = baseZ
    nudgeIntroOrb(s, -1.0)
    introNudgeSpring(s, s.fox - baseX, s.foz - baseZ, dt, SURVIVE_NUDGE_W, SURVIVE_NUDGE_V, SURVIVE_NUDGE_A)   // (it passes fast, so its dodges are a little quicker than the Follow intro's)
    s.fox = baseX + s.foIntroNudgeX; s.foz = baseZ + s.foIntroNudgeZ
    keepOrbOutOfTrunks(s)
    s.foh = h
    if (!s.soKicked && ahead <= SURVIVE_ORB_SHOW) { s.soKicked = true; s.foKick = 0.0 }   // the lens kick and its sound (the engine plays them off foKick) as it comes into view
}

// ---- Orb visuals read by the renderer (catch glitch, ghost alpha) --------------------------
/** 0..1 through a catch (the orb slid apart in glitch, see [FOLLOW_CATCH_FX]), or -1 when it has not just been caught. */
fun orbCatchK(s: Simulation): Double = if (s.foCaughtT < 0.0) -1.0 else (s.foCaughtT / FOLLOW_CATCH_FX).coerceIn(0.0, 1.0)

/** 0..1..0 through a catch: how far the orb is slid apart (it slides apart once and back together over [FOLLOW_CATCH_FX]); 0 when not just caught. */
fun orbCatchSpread(s: Simulation): Double { val k = orbCatchK(s); return if (k < 0.0) 0.0 else sin(PI * k).let { it * it } }

/** 0..1: how far the orb is in its last-resort escape through the trunks ([foGhost]), faded in and out; the renderer may glow the orb with it. */
fun orbGhostAlpha(s: Simulation): Double =
    if (s.foGhost <= 0.0) 0.0
    else min(smooth01((FOLLOW_GHOST_TIME - s.foGhost) / 0.25), smooth01(s.foGhost / 0.35))

// ---- Follow orb: the intro's forecast and dodge --------------------------------------------
/**
 * The sideways shift (m, along the runner's right) the Follow intro orb's whole coming path should get, so that it clears the trunks ahead. It is a
 * FORECAST, not a look at where the orb is: the orb's path over the next seconds is known (the pass in the runner's frame plus the runner's own pace),
 * so each trunk is checked at the moment the orb will pass it, at the sideways place it will then be (the run log: it dodged trunks it would never
 * have touched, because it judged them from where it was, far out on the pass). Candidate shifts are scored over ALL the trunks together (one choice for
 * the lot, not a push per trunk: two trunks on one side no longer pulled it across to the other one and in front of him), a shift must be one the
 * dodge spring can really reach in time (the intro has to end ahead of him: a fast sidestep it cannot make is not counted as a way out), and a small shift
 * and the one it already has are preferred, so with nothing in the way it stays on its pass.
 */
private fun introForecastLead(s: Simulation): Double {
    val u0 = (s.foIntroT / FOLLOW_INTRO_TIME).coerceIn(0.0, 1.0)
    val side = if (s.foLat0 >= 0.0) 1.0 else -1.0
    val v = runnerPace(s)
    val k = INTRO_FC_STEPS
    val af = DoubleArray(k + 1); val lf = DoubleArray(k + 1)
    val rpx = DoubleArray(k + 1); val rpz = DoubleArray(k + 1)           // where the runner will be
    val fxs = DoubleArray(k + 1); val fzs = DoubleArray(k + 1)           // his forward and right axes then
    // He is not running straight (the run log: 40 deg of turning during the intro, the orb sat in his frame and swept through trunks the straight forecast
    // had cleared): his turn goes on for about a second (his low-passed rate, foOmega), and the forecast follows it.
    val om = s.foOmega.coerceIn(-1.2, 1.2)
    var px = s.x; var pz = s.z
    for (i in 0..k) {
        val tau = i * INTRO_FC_DT
        val (a, l) = introPassOffset(u0 + tau / FOLLOW_INTRO_TIME, side, s.foLat0, s.foLane)
        af[i] = a; lf[i] = l
        val hh = s.heading + om * (1.0 - exp(-tau / 1.0))
        fxs[i] = -sin(hh); fzs[i] = -cos(hh)
        rpx[i] = px; rpz[i] = pz
        px += fxs[i] * v * INTRO_FC_DT; pz += fzs[i] * v * INTRO_FC_DT
    }
    val rx0 = cos(s.heading); val rz0 = -sin(s.heading); val fx0 = -sin(s.heading); val fz0 = -cos(s.heading)
    val nl = s.foIntroNudgeX * rx0 + s.foIntroNudgeZ * rz0
    val nf = s.foIntroNudgeX * fx0 + s.foIntroNudgeZ * fz0
    // trunks that the orb could come near over the forecast
    val trx = ArrayList<DoubleArray>()
    for (tree in orbTrees(s, 44.0)) {
        if (!trunkStands(s, tree)) continue
        val (cx, cz) = tree.collisionRadii
        val r = max(cx, cz) + FOLLOW_CLEAR + 1.0
        // Only trunks the orb can reach: every candidate offset is within INTRO_LEAD_MAX / INTRO_LEAD_FWD_* (+ the nudge) of the runner's own path.
        var near = false
        var i = 0
        while (i <= k && !near) {
            if (hypot(rpx[i] - tree.x, rpz[i] - tree.z) < INTRO_FC_REACH + r) near = true
            i += 4
        }
        if (near) trx += doubleArrayOf(tree.x, tree.z, r)
    }
    if (trx.isEmpty()) { s.foIntroDelta = 0.0; s.foIntroDeltaF = 0.0; return 0.0 }
    val maxPen = DoubleArray(trx.size)
    var best = 0.0; var bestF = 0.0; var bestCost = Double.MAX_VALUE
    var df = INTRO_LEAD_FWD_MIN
    while (df <= INTRO_LEAD_FWD_MAX + 1e-9) {
        var d = -INTRO_LEAD_MAX
        while (d <= INTRO_LEAD_MAX + 1e-9) {
            var cost = 0.05 * d * d + 0.3 * abs(d - s.foIntroDelta) + 0.12 * abs(df) + 0.2 * abs(df - s.foIntroDeltaF)
            java.util.Arrays.fill(maxPen, 0.0)
            var i = 0
            while (i <= k) {
                val tau = i * INTRO_FC_DT
                val reach = INTRO_NUDGE_V * max(0.0, tau - 0.3) * 0.75     // what the spring can have moved by then (a side step needs no more than ~3/4 of its top speed)
                val offL = nl + (d - nl).coerceIn(-reach, reach)
                val offF = nf + (df - nf).coerceIn(-reach, reach)
                val a = af[i] + offF; val l = lf[i] + offL
                val ox = rpx[i] + fxs[i] * a - fzs[i] * l              // (his right axis is (-fz, fx) of his forward axis (fx, fz))
                val oz = rpz[i] + fzs[i] * a + fxs[i] * l
                val wgt = 1.0 - 0.5 * smooth01((tau - 2.0) / 2.0)       // the far ones count less: the hand-over steering looks again
                for (j in trx.indices) {
                    val t = trx[j]
                    val pen = max(0.0, t[2] - hypot(ox - t[0], oz - t[1])) * wgt
                    if (pen > maxPen[j]) maxPen[j] = pen
                }
                // never through the runner: while it is level with him (within 2.5 m along) it keeps 1.5 m away sideways
                if (abs(a) < 2.5 && i % 2 == 0) { val pr = max(0.0, 1.5 - abs(l)); cost += 12.0 * pr * pr }
                i += 2   // every other forecast step: the orb moves well under a trunk's width between two of them
            }
            for (pj in maxPen) cost += 12.0 * pj * pj
            if (cost < bestCost - 1e-9) { bestCost = cost; best = d; bestF = df }
            d += 0.5
        }
        df += 3.0
    }
    s.foIntroDelta = best; s.foIntroDeltaF = bestF
    return best
}
private const val INTRO_FC_DT = 0.1
private const val INTRO_FC_STEPS = 40
private const val INTRO_FC_REACH = 16.0   // trunks farther than this from the runner's forecast path cannot touch any candidate pass (m)

/**
 * Gives the trunks a wide berth to the intro orb, smoothly: inside a ring round each trunk it is pushed out the more the nearer it is, so that
 * its path bends round the trunk (it never jumps), and the hard rule of [keepOrbOutOfTrunks] has next to nothing left to do.
 */
private fun nudgeIntroOrb(s: Simulation, dir: Double = 1.0) {
    // Evaluate every nearby trunk from the same uncorrected position, then combine the pushes.
    // Sequentially moving away from each tree made adjacent trunks alternate the correction
    // direction, which looked like the intro orb was zig-zagging off the bark.
    val baseX = s.fox; val baseZ = s.foz
    var pushX = 0.0; var pushZ = 0.0
    for (tree in orbTrees(s, 8.0)) {   // 6 m is as far as a trunk pushes
        if (!trunkStands(s, tree)) continue
        var dx = baseX - tree.x; var dz = baseZ - tree.z
        if (dx * dx + dz * dz > 36.0) continue
        val (cx, cz) = tree.collisionRadii
        val edge = max(cx, cz) + FOLLOW_CLEAR
        val ring = edge + 1.5
        val d = hypot(dx, dz)
        if (d >= ring) continue
        if (d < 1e-6) {
            dx = cos(s.heading); dz = -sin(s.heading)
        } else {
            dx /= d; dz /= d
        }
        val strength = (ring - d) * smooth01((ring - d) / (ring - edge))
        pushX += dx * strength
        pushZ += dz * strength
    }
    // Keep a useful berth without allowing a cluster of overlapping avoidance fields to
    // generate a large sideways impulse. The retained temporal smoothing happens in placeIntroOrb.
    // It looks ahead as well: a trunk in its way within ~12 m bends its path to the side from afar (the more gently the farther it is), so the pass
    // is a long, even arc and not a late dodge (the run log: a sudden turn at the hand-over, where the way ahead had not been looked at).
    val fx = -sin(s.heading) * dir; val fz = -cos(s.heading) * dir; val rx = cos(s.heading); val rz = -sin(s.heading)   // (dir -1: the orb comes towards the runner, so "ahead of it" is behind him)
    var lead = 0.0
    if (dir > 0.0) lead = introForecastLead(s)
    else for (tree in orbTrees(s, 26.0)) {
        if (!trunkStands(s, tree)) continue
        val dx = tree.x - baseX; val dz = tree.z - baseZ
        val ahead = dx * fx + dz * fz
        if (ahead < 1.0 || ahead > 22.0) continue
        val lat = dx * rx + dz * rz
        val (cx, cz) = tree.collisionRadii
        val need = max(cx, cz) + FOLLOW_CLEAR + 1.3
        if (abs(lat) >= need) continue
        // The side it goes round a trunk is chosen once, when the trunk first comes in sight, and kept (the pass moves the base sideways, so the
        // sign of lat would flip when a trunk is near the line: the orb zig-zagged round it). On the line itself it goes the way it already leans.
        val sd = s.foIntroSides.getOrPut(tree.id) {
            if (abs(lat) > 0.5) (if (lat >= 0.0) -1.0 else 1.0)
            else { val lean = s.foIntroNudgeX * rx + s.foIntroNudgeZ * rz; if (abs(lean) > 0.05) Math.signum(lean) else if (hash(tree.x.toInt(), tree.z.toInt(), 4421) < 0.5) -1.0 else 1.0 }
        }
        lead += sd * (need + sd * lat).coerceIn(0.0, 2.0 * need) * smooth01((22.0 - ahead) / 16.0)   // (how far it must go that way for the trunk to be need m off)
    }
    val leadCap = if (dir > 0.0) INTRO_LEAD_MAX else 2.2   // (the Survive intro keeps its old reach)
    lead = lead.coerceIn(-leadCap, leadCap)
    pushX += rx * lead; pushZ += rz * lead
    if (dir > 0.0) { pushX += fx * s.foIntroDeltaF; pushZ += fz * s.foIntroDeltaF }   // (the pass may also end shorter or longer: see introForecastLead)
    val push = hypot(pushX, pushZ)
    val pushCap = if (dir > 0.0) 7.0 else 2.6
    if (push > pushCap) { pushX *= pushCap / push; pushZ *= pushCap / push }
    s.fox = baseX + pushX
    s.foz = baseZ + pushZ
}

// ---- Follow orb: queries (catchable, regaining, away) and the trunk walls ------------------
/**
 * Whether the Follow orb (its sphere, halo and light) is drawn: not in the menu, and not before it has rushed into view during the intro. It is also
 * the orb of the Survive intro, while it passes.
 */
fun followOrbShown(s: Simulation): Boolean =
    (s.mode == GameMode.FOLLOW && (s.phase == Phase.RUNNING || s.phase == Phase.FALLING) && (!s.foIntro || s.foKicked)) || (s.soOn && s.phase == Phase.RUNNING)

private fun wrapPi(a: Double): Double {
    var d = a
    while (d > PI) d -= 2 * PI
    while (d < -PI) d += 2 * PI
    return d
}

/**
 * The trees the Follow orb's own loops may need: every tree within [need] m of where the orb is now, in the order of the forest (the loops keep
 * their own distance tests, so they see what they always saw). The shortest list that covers [need]; the whole forest only for a reach no list does.
 */
private fun orbTrees(s: Simulation, need: Double): List<Tree> = when {
    need <= s.nearOrb.need -> s.nearOrb.get(s, s.fox, s.foz)
    need <= s.wideOrb.need -> s.wideOrb.get(s, s.fox, s.foz)
    else -> s.trees
}

/** 0 while the runner is [FOLLOW_SAFE_GAP] (15 m) or more away, 1 at 10 m or less: how much the orb must hurry and stop braking. */
/** True while the runner has the Boost orb and the orb is not running for its life after a catch: then he is faster than it is and may catch it. */
private fun orbCatchable(s: Simulation) = s.powerUp == PowerUpType.BOOST && s.foRunT <= 0.0

/**
 * Beside or behind him: it is less than [FOLLOW_REGAIN_AHEAD] m ahead of him along his heading, or more than [FOLLOW_REGAIN_BRG] off it. He ran past it
 * (after a catch), or it ended up abeam: out of his sight, it must come back in front of him, not run off.
 */
fun orbRegaining(s: Simulation): Boolean {
    val dx = s.fox - s.x; val dz = s.foz - s.z
    val gap = hypot(dx, dz)
    if (gap < 0.5) return false
    val ahead = dx * -sin(s.heading) + dz * -cos(s.heading)
    return ahead < FOLLOW_REGAIN_AHEAD || abs(wrapPi(atan2(-dx, -dz) - s.heading)) > FOLLOW_REGAIN_BRG
}

/**
 * The orb's "away" heading. In front of him: straight away along the line from him. Beside or behind him ([orbRegaining]): towards a point ahead of him on
 * his way, on the side it is on ([FOLLOW_REGAIN_SIDE] off his line, [FOLLOW_REGAIN_LEAD] m + the gap ahead): it overtakes him on its side and gets in
 * front of him again, it never turns off or back (the run log of 20:04: caught, run past, then two planned ways "away from him" sent it off to his side,
 * 30 m out of sight, and it was lost).
 */
fun orbAwayHeading(s: Simulation): Double {
    val dx = s.fox - s.x; val dz = s.foz - s.z
    // (never more than FOLLOW_AWAY_MAX_OFF off his heading: a planned way out "straight away along the line" from beside him went off sideways, 60-75 deg
    // off his way, right after a catch in the tests, and he lost sight of it)
    if (!orbRegaining(s)) return s.heading + wrapPi(atan2(-dx, -dz) - s.heading).coerceIn(-FOLLOW_AWAY_MAX_OFF, FOLLOW_AWAY_MAX_OFF)
    val fx = -sin(s.heading); val fz = -cos(s.heading); val rx = cos(s.heading); val rz = -sin(s.heading)
    val side = dx * rx + dz * rz
    val sideSign = if (side >= 0.0) 1.0 else -1.0
    val d = (hypot(dx, dz) + FOLLOW_REGAIN_LEAD).coerceIn(14.0, 30.0)
    val px = s.x + fx * d + rx * sideSign * FOLLOW_REGAIN_SIDE; val pz = s.z + fz * d + rz * sideSign * FOLLOW_REGAIN_SIDE
    return atan2(-(px - s.fox), -(pz - s.foz))
}

private fun orbCloseness(gap: Double): Double = smooth01((FOLLOW_SAFE_GAP - gap) / 5.0)

/** [a] in the ordinary run (v7), [b] in the soft (escape) mode, in between while the mode fades in or out. */
fun orbMix(s: Simulation, a: Double, b: Double): Double = a + (b - a) * s.foSoftK

/** The hard berth the orb's [Simulation.foClear] may grow to: v7's FOLLOW_CLEAR, the smaller FOLLOW_SOFT_CLEAR in the soft mode. */
fun orbClearMax(s: Simulation): Double = orbMix(s, FOLLOW_CLEAR, FOLLOW_SOFT_CLEAR)

/** How near to him (m) it cannot be run past: FOLLOW_GUARD_GAP (v7), more in the soft mode. */
private fun orbGuardGap(s: Simulation): Double = orbMix(s, FOLLOW_GUARD_GAP, FOLLOW_SOFT_GUARD_GAP)

/** The dash's berth: FOLLOW_GHOST_CLEAR (v7: outside the bark), in the soft mode [FOLLOW_SOFT_GHOST_CLEAR] outside the core. */
fun orbGhostClear(s: Simulation): Double = orbMix(s, FOLLOW_GHOST_CLEAR, FOLLOW_SOFT_GHOST_CLEAR)

/**
 * The orb's own wall round a trunk, [air] metres outside it. Ordinary run (foSoftK = 0): v7's, the trunk's collision edge (bark + the runner's 0.16 m)
 * plus [air]. Soft mode (foSoftK = 1): the CORE of the bark ([FOLLOW_CORE] of its radius, no runner's margin) plus [air]: the bark is no wall for the orb,
 * between two close trunks it goes through unless it would have to cross the middle of one. In between the two, while the mode fades.
 */
fun orbWall(s: Simulation, tree: Tree, air: Double): Pair<Double, Double> {
    val (cx, cz) = tree.collisionRadii
    val k = s.foSoftK
    // The orb's centre never goes closer to the bark than the orb's own radius: its sphere would be seen sunk into the trunk (the playtest: it went
    // through the trunks where it could have gone round them in an arc). Only the through mode (orbThroughWall: a dash pinned twice between trunks
    // that really touch) may break this rule, as the very last resort.
    val floorX = cx - PLAYER_COLLISION_RADIUS + ORB_BODY_RADIUS
    val floorZ = cz - PLAYER_COLLISION_RADIUS + ORB_BODY_RADIUS
    if (k <= 0.0) return max(cx + air, floorX) to max(cz + air, floorZ)
    val f = 1.0 - k * (1.0 - FOLLOW_CORE)
    val m = PLAYER_COLLISION_RADIUS * (1.0 - k)
    return max((cx - PLAYER_COLLISION_RADIUS) * f + m + air, floorX) to max((cz - PLAYER_COLLISION_RADIUS) * f + m + air, floorZ)
}

/** The wall of the through mode (a dash pinned twice between touching trunks): only the small core of the bark, [FOLLOW_GHOST_CORE] of its radius. */
fun orbThroughWall(tree: Tree): Pair<Double, Double> {
    val (cx, cz) = tree.collisionRadii
    return (FOLLOW_GHOST_CORE * (cx - PLAYER_COLLISION_RADIUS)) to (FOLLOW_GHOST_CORE * (cz - PLAYER_COLLISION_RADIUS))
}

private val LOOK_ARCS = doubleArrayOf(-1.0, -0.7, -0.45, -0.25, -0.1, 0.0, 0.1, 0.25, 0.45, 0.7, 1.0)
// (soft mode: two more gentle arcs, so that the gentlest way round a far trunk is really gentle: 0.04 x the turning rate is a bend of ~6 deg in 2 s)
private val LOOK_ARCS_SOFT = doubleArrayOf(-1.0, -0.7, -0.45, -0.25, -0.12, -0.04, 0.0, 0.04, 0.12, 0.25, 0.45, 0.7, 1.0)

// ---- Follow orb: the look-ahead (the arcs it may fly, scored) ------------------------------
/**
 * The look-ahead: plays 11 arcs (turning rates from full left to full right, each reached with a lag) ahead of the orb, a few seconds long, and
 * picks the one that is free the longest of trunks, leads least back towards the runner ([awayH] is straight away from him), fits the route's
 * wish and changes its present turn least. The result is the turning rate it will aim for ([Simulation.foGoal]); how far that way is free
 * is left in [Simulation.foFree]. A trunk whose berth it is already inside only counts when the arc goes deeper into it.
 */
private fun orbLookAhead(s: Simulation, awayH: Double, wish: Double, cap: Double) {
    val v = max(s.fov, 4.0)
    val len = min(FOLLOW_LOOK0 + FOLLOW_LOOK1 * v, FOLLOW_LOOK_MAX)
    val q = s.foRoll
    val soft = s.foSoftK > 0.0
    val arcs = if (s.foSoftK > 0.5) LOOK_ARCS_SOFT else LOOK_ARCS
    var n = 0
    val reach2 = (len + 6.0) * (len + 6.0)
    for (tree in orbTrees(s, len + 6.0)) {
        if (n >= FOLLOW_ROLL_MAX) break
        if (!trunkStands(s, tree)) continue
        val rdx = tree.x - s.fox; val rdz = tree.z - s.foz
        if (rdx * rdx + rdz * rdz > reach2) continue
        // (the way is free where the wall plus the margin allows it: v7's collision edge + 0.80 m, in the soft mode the core + 0.50 m)
        val (ax, az) = orbWall(s, tree, orbMix(s, FOLLOW_MARGIN, FOLLOW_SOFT_MARGIN))
        val ex = -rdx / ax; val ez = -rdz / az
        val e2 = ex * ex + ez * ez
        q[8 * n] = tree.x; q[8 * n + 1] = tree.z; q[8 * n + 2] = ax; q[8 * n + 3] = az
        q[8 * n + 4] = if (e2 >= 1.0) 1.0 else e2 * 0.81
        if (soft) {   // (the wider comfort berth: only a cost, see below)
            val (bx, bz) = orbWall(s, tree, FOLLOW_COMFORT)
            val gx0 = -rdx / bx; val gz0 = -rdz / bz
            val c2 = gx0 * gx0 + gz0 * gz0
            q[8 * n + 5] = bx; q[8 * n + 6] = bz; q[8 * n + 7] = if (c2 >= 1.0) 1.0 else c2 * 0.81
        }
        n++
    }
    var bestJ = -1e18; var bestOm = 0.0; var bestFree = len
    // the open taste: off in a flee, an escape (soft mode) and the intro; the berth is the margin wall widened by FOLLOW_OPEN_BERTH
    // (4.0.4: and near a catch - in a flee too - it likes the open in full: threading between the trunks with him close behind it made him swerve into
    // the trees, and the orb itself was pocketed, dashed and bounced off the bark; with the Boost on, all the more: it is there to be caught)
    val gapNow = hypot(s.fox - s.x, s.foz - s.z)
    val nearK = if (orbCatchable(s) && s.foCatchArm) 1.0 else 1.0 - smooth01((gapNow - FOLLOW_CATCH) / 6.0)
    val openW = if (soft || s.foIntro) 0.0 else FOLLOW_W_OPEN * max(if (s.foBeh == FOLLOW_FLEE) 0.0 else s.foOpenK, nearK)
    val ob2 = FOLLOW_OPEN_BERTH * FOLLOW_OPEN_BERTH
    // A turn episode is a deliberate swing off and back: the arcs are played on with a constant turn for the whole look (up to 34 m, 2-3 s), so every
    // turning arc ended far off "away" and that cost made the straight arc win: an episode of 0.4-0.6 rad/s was never flown (straights of 10-13 s).
    // While one is on, the "away" cost is cut (the pull back and the other checks still hold it; a flee keeps it in full).
    // (only while it is well in front of him: when he has turned off, its way back into his view counts in full, the test "turns away and back")
    val inView = abs(wrapPi(atan2(-(s.fox - s.x), -(s.foz - s.z)) - s.heading)) < 0.6
    val awayCut = if (s.foEpi == 0 || s.foBeh == FOLLOW_FLEE || !inView) 1.0 else if (s.foEpiBig) 1.0 - FOLLOW_BIG_PULL_CUT else 0.5
    var hardJ = -1e18; var hardOm = 0.0; var hardFree = 0.0   // the best of the sharp arcs, by how far it gets and how little it goes into the bark
    for (ci in arcs.indices) {
        val omc = arcs[ci] * cap
        var x = s.fox; var z = s.foz; var h = s.foh
        var free = len
        var minC = 1.0        // (soft mode) how deep into the comfort berth the arc goes (1 = not at all): a wide pass is liked, but never at the price of a way
        var minO = 1.0        // (open spell) how deep into the open berth it goes, up to where it is stopped
        var minE = 1.0        // how deep into a berth the arc goes (1 = it only grazes): of arcs that all end at a trunk, the one that only grazes it wins
        var stopAt = len      // (the arc is played on a few metres past its hit, to see how deep it goes)
        var k = 0
        while (k < stopAt) {
            k++
            val om = s.foOmega + (omc - s.foOmega) * min(1.0, (k / v) / FOLLOW_LAG)
            val hm = h + om / v * 0.5
            x += -sin(hm); z += -cos(hm); h += om / v
            var hit = false
            for (i in 0 until n) {
                val ddx = x - q[8 * i]
                if (ddx > 5.0 || ddx < -5.0) continue
                val ddz = z - q[8 * i + 1]
                if (ddz > 5.0 || ddz < -5.0) continue
                val fx = ddx / q[8 * i + 2]; val fz = ddz / q[8 * i + 3]
                val e = fx * fx + fz * fz
                if (e < q[8 * i + 4]) { hit = true; minE = min(minE, e / q[8 * i + 4]) }
                if (openW > 0.0 && free >= len && e < ob2) minO = min(minO, e / ob2)
                if (soft) {
                    val gx = ddx / q[8 * i + 5]; val gz = ddz / q[8 * i + 6]
                    val c = gx * gx + gz * gz
                    if (c < q[8 * i + 7]) minC = min(minC, c / q[8 * i + 7])
                }
            }
            if (hit && free >= len) { free = (k - 1).toDouble(); stopAt = min(len, k + 4.0) }
        }
        val dev = abs(wrapPi(h - awayH))
        val j = FOLLOW_W_FREE * min(1.0, free / len) - (FOLLOW_W_AWAY + (if (s.foBeh == FOLLOW_FLEE) FOLLOW_FLEE_AWAY else 0.0)) * awayCut * max(0.0, dev - 0.35) -
            FOLLOW_W_PLAN * abs(omc - wish) / cap - FOLLOW_W_STEADY * abs(omc - s.foGoal) / cap - (if (omc * s.foGoal < 0.0) FOLLOW_W_REVERSE * min(1.0, 2.0 * abs(s.foGoal) / cap) * min(1.0, 2.0 * abs(omc) / cap) else 0.0) - orbMix(s, FOLLOW_W_GENTLE, FOLLOW_SOFT_W_GENTLE) * (abs(omc) / cap) * (abs(omc) / cap) -
            FOLLOW_W_COMFORT * s.foSoftK * (1.0 - minC) -   // (soft mode: a wide pass is liked, a narrow one is allowed)
            openW * (1.0 - minO) -   // (open spell: away from the trunks is liked; never more than a way is worth)
            FOLLOW_W_DEEP * (1.0 - minE)   // (the run log of 17:45: with a trunk dead ahead every arc ended at about the same metre, and the straight one won)
        if (j > bestJ) { bestJ = j; bestOm = omc; bestFree = free }
        if (abs(arcs[ci]) >= 0.7) {
            val jh = free + 6.0 * minE + 0.3 * (if (omc * s.foBias > 0.0) 1.0 else 0.0) - 6.0 * max(0.0, dev - 0.6)   // (never one that swings it off his way: its "away" is near his heading)
            if (jh > hardJ) { hardJ = jh; hardOm = omc; hardFree = free }
        }
    }
    // Cornered (the run log of 17:45, right after the intro): every arc ends at a trunk within a few metres, and the gentle ones won the sum above,
    // straight into the bark. Then it takes the sharp arc that gets farthest and only grazes (it brakes for it as well, see the pace).
    if (bestFree < max(FOLLOW_CORNER_FREE, 0.5 * v) && hardFree >= bestFree) { bestOm = hardOm; bestFree = hardFree }
    s.foGoal = bestOm; s.foFree = bestFree
    s.foBias = if (bestOm >= 0.0) 1.0 else -1.0   // (which way it was going round, for the slide round a trunk that is dead ahead)
}

// ---- Follow orb: escapes (planned way out, ghost dash) -------------------------------------
/**
 * Plans a way out of a pocket of trunks, and sets it up to be followed ([followEscapePath]). The surroundings are put on a grid (every trunk's
 * clearance ellipse is a wall), and Dijkstra finds the cheapest way to every free cell; the way out is the cell on the rim of the window
 * (13 m or more away) that costs least, with a preference for the side that leads away from the runner. Because it is a real search, it
 * finds the gap if there is one, however winding. The rule is that the orb always gets out: if no way is found with the usual berth round the
 * trunks, one with a smaller berth is tried (0.48, then 0.30 m: the orb is only .46 wide), and if even that fails, [startGhostEscape].
 * The way is never allowed to go past the runner: a pocket usually opens towards him (that is where the orb came in from), and the cheapest way out
 * was back out of it, round him and on, i.e. the orb turned round and came at him; now the cells close to him and the ones behind his line are
 * walls, and every step towards him costs more, so the way leads on, and when there is none the ghost takes it straight away.
 * Returns false when no way was found.
 */
private fun orbPlanEscape(s: Simulation): Boolean {
    s.foSoftT = max(s.foSoftT, FOLLOW_SOFT_TIME); s.foSoftK = 1.0   // (a planned way out is an escape: the soft walls, see orbWall)
    val n = FOLLOW_GRID_N; val cell = FOLLOW_GRID_CELL; val half = n * cell / 2.0
    val ox = s.fox - half; val oz = s.foz - half
    val away = orbAwayHeading(s)   // (beside or behind him: towards a point ahead of him on his way, not off along the line from him)
    val regain = orbRegaining(s)
    val backLimit = if (hypot(s.fox - s.x, s.foz - s.z) < FOLLOW_NO_BACK_RANGE) FOLLOW_NO_BACK else 4.0   // 4.0 > pi: no limit
    val gap0 = hypot(s.fox - s.x, s.foz - s.z)
    // unit vector from the runner to the orb; beside or behind him, the way he is heading (it passes him on its side, it does not go back past him)
    val awx = if (regain) -sin(s.heading) else if (gap0 > 1e-6) (s.fox - s.x) / gap0 else 0.0
    val awz = if (regain) -cos(s.heading) else if (gap0 > 1e-6) (s.foz - s.z) / gap0 else 0.0
    val minAhead = min(4.0, 0.5 * gap0)                        // cells must be at least this far ahead of the runner along that vector
    val hfx = -sin(s.heading); val hfz = -cos(s.heading)       // his way
    val along0 = (s.fox - s.x) * hfx + (s.foz - s.z) * hfz     // how far ahead of him along his way it is now
    val runnerClear = min(FOLLOW_ESCAPE_RUNNER_CLEAR, 0.6 * gap0)
    val reach = half + 4.0
    val near = orbTrees(s, reach * 1.4143).filter { trunkStands(s, it) && abs(it.x - s.fox) < reach && abs(it.z - s.foz) < reach }
    val clears = doubleArrayOf(0.60, FOLLOW_SOFT_CLEAR, 0.30)   // (soft walls: a roomy berth outside the core, the hard one, a tight one; v7: 0.70 / 0.48 / 0.30 outside the edge)
    val blocked = BooleanArray(n * n)
    val dist = DoubleArray(n * n)
    val prev = IntArray(n * n)
    val si = ((s.fox - ox) / cell).toInt().coerceIn(0, n - 1); val sj = ((s.foz - oz) / cell).toInt().coerceIn(0, n - 1)
    val dxs = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1); val dzs = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    for (attempt in s.foPathTry.coerceIn(0, 2)..2) {
        val clear = clears[attempt]
        java.util.Arrays.fill(blocked, false)
        for (tree in near) {
            val (ax, az) = orbWall(s, tree, clear)
            val i0 = max(0, floor((tree.x - ax - ox) / cell).toInt()); val i1 = min(n - 1, floor((tree.x + ax - ox) / cell).toInt())
            val j0 = max(0, floor((tree.z - az - oz) / cell).toInt()); val j1 = min(n - 1, floor((tree.z + az - oz) / cell).toInt())
            for (j in j0..j1) for (i in i0..i1) {
                val ex = (ox + (i + 0.5) * cell - tree.x) / ax; val ez = (oz + (j + 0.5) * cell - tree.z) / az
                if (ex * ex + ez * ez < 0.92) blocked[j * n + i] = true
            }
        }
        // The orb itself stands on the edge of the walls, so the cells right round it are free.
        for (j in max(0, sj - 1)..min(n - 1, sj + 1)) for (i in max(0, si - 1)..min(n - 1, si + 1)) {
            if (hypot(ox + (i + 0.5) * cell - s.fox, oz + (j + 0.5) * cell - s.foz) < 0.55) blocked[j * n + i] = false
        }
        blocked[sj * n + si] = false
        java.util.Arrays.fill(dist, 1e18); java.util.Arrays.fill(prev, -1)
        val pq = java.util.PriorityQueue<Long>()
        dist[sj * n + si] = 0.0; pq.add((0L shl 14) or (sj * n + si).toLong())
        while (pq.isNotEmpty()) {
            val top = pq.poll() ?: break; val idx = (top and 0x3FFFL).toInt(); val dc = (top shr 14) / 100.0
            if (dc > dist[idx] + 1e-6) continue
            val ci = idx % n; val cj = idx / n
            for (k in 0 until 8) {
                val ni = ci + dxs[k]; val nj = cj + dzs[k]
                if (ni < 0 || nj < 0 || ni >= n || nj >= n || blocked[nj * n + ni]) continue
                if (k >= 4 && (blocked[cj * n + ni] || blocked[nj * n + ci])) continue      // no cutting a corner of a wall
                val nx = ox + (ni + 0.5) * cell; val nz = oz + (nj + 0.5) * cell
                if (gap0 > 1.0 && ((!regain && (nx - s.x) * awx + (nz - s.z) * awz < minAhead) || hypot(nx - s.x, nz - s.z) < runnerClear)) continue   // not past the runner
                // never farther back along his way than it is now (more than FOLLOW_PATH_BACK m): a way out goes round a trunk sideways or forwards, never
                // back towards him (the tests: a way round a trunk turned it through 170 deg, from 14 m in front of him to behind him)
                if ((nx - s.x) * hfx + (nz - s.z) * hfz < along0 - FOLLOW_PATH_BACK) continue
                val stepLen = if (k >= 4) 1.4142 else 1.0
                val toward = -(dxs[k] * awx + dzs[k] * awz) / stepLen                       // 1 = straight at the runner, -1 = straight away
                val nd = dc + stepLen * cell * (1.0 + FOLLOW_ESCAPE_BACK_COST * max(0.0, toward))
                if (nd < dist[nj * n + ni]) { dist[nj * n + ni] = nd; prev[nj * n + ni] = idx; pq.add(((nd * 100).toLong() shl 14) or (nj * n + ni).toLong()) }
            }
        }
        var best = -1; var bestScore = 1e18
        // First a way out within the tight cone straight away from the runner; only when there is none, the wider one.
        val cones = if (backLimit < 4.0) doubleArrayOf(FOLLOW_NO_BACK_TIGHT, backLimit) else doubleArrayOf(backLimit)
        for (cone in cones) {
            for (idx in 0 until n * n) {
                if (dist[idx] >= 1e17) continue
                val px = ox + (idx % n + 0.5) * cell; val pz = oz + (idx / n + 0.5) * cell
                if (hypot(px - s.fox, pz - s.foz) < 13.0) continue
                val off = abs(wrapPi(atan2(-(px - s.fox), -(pz - s.foz)) - away))
                if (off > cone) continue                           // never a way that leads back past the runner
                val sc = dist[idx] + 12.0 * off
                if (sc < bestScore) { bestScore = sc; best = idx }
            }
            if (best >= 0) break
        }
        if (best < 0) {                                       // no way to the rim: at least the farthest place it can reach (if that is far enough to be a way out)
            var far = 0.0
            for (idx in 0 until n * n) {
                if (dist[idx] >= 1e17) continue
                val qx = ox + (idx % n + 0.5) * cell; val qz = oz + (idx / n + 0.5) * cell
                val dd = hypot(qx - s.fox, qz - s.foz)
                if (dd > far && dd > 1e-6 && abs(wrapPi(atan2(-(qx - s.fox), -(qz - s.foz)) - away)) <= backLimit) { far = dd; best = idx }
            }
            if (far < 5.0) best = -1
        }
        if (best < 0) continue
        var len = 0; var c = best
        while (c >= 0) { len++; c = prev[c] }
        val stride = max(1, (len + FOLLOW_PATH_MAX - 1) / FOLLOW_PATH_MAX)
        var w = len; c = best; var count = 0
        val tmpX = DoubleArray(len); val tmpZ = DoubleArray(len)
        while (c >= 0) { w--; tmpX[w] = ox + (c % n + 0.5) * cell; tmpZ[w] = oz + (c / n + 0.5) * cell; c = prev[c] }
        var k = 0
        while (k < len && count < FOLLOW_PATH_MAX) { s.foPathX[count] = tmpX[k]; s.foPathZ[count] = tmpZ[k]; count++; k += stride }
        if (k - stride < len - 1 && count < FOLLOW_PATH_MAX) { s.foPathX[count] = tmpX[len - 1]; s.foPathZ[count] = tmpZ[len - 1]; count++ }
        s.foPathN = count; s.foPathI = 0; s.foPathT = 0.0; s.foPathErrT = 0.0; s.foPathTry = attempt; s.foClear = min(FOLLOW_SOFT_CLEAR, clear); s.foPathOff0 = abs(wrapPi(s.foh - s.heading))
        return true
    }
    return false
}

/**
 * True when the runner is so near that no way out of a pocket could be flown before he is there: he needs less than [seconds] to cover the gap (less
 * the 3 m at which he has caught it). Only while the orb is ahead of him; behind him the dash away from him would only lead it further back.
 */
private fun runnerTooNear(s: Simulation, runner: Double, seconds: Double): Boolean {
    val dx = s.fox - s.x; val dz = s.foz - s.z
    val ahead = dx * (-sin(s.heading)) + dz * (-cos(s.heading))
    return ahead > 1.0 && hypot(dx, dz) - FOLLOW_CATCH_REACH < seconds * runner
}

/**
 * Another pocket: true on the [FOLLOW_POCKET_N]th plan out of a pocket within [FOLLOW_POCKET_WINDOW] seconds of the one before (the run log: four planned
 * ways in 8 s round the same cluster, each one reset the count of tries, and only then the dash). Each plan restarts the window; a true answer starts afresh.
 */
private fun pocketAgain(s: Simulation, t: Double): Boolean {
    s.foPocketN = if (t - s.foPocketLast > FOLLOW_POCKET_WINDOW) 1 else s.foPocketN + 1
    s.foPocketLast = t
    if (s.foPocketN < FOLLOW_POCKET_N) return false
    s.foPocketN = 0
    return true
}

/** The last resort, which the rules ask for ("it always gets out"): for a moment the orb slips through trunks, straight away from the runner. */
private fun startGhostEscape(s: Simulation, force: Boolean = false) {
    // With the Boost orb in his hands and him a moment away it does not slip off through the wood: it lets itself be caught (4.0.4, the playtest: near
    // a catch it dashed and bounced off the bark again and again, and the catches came only with a crash). It goes on its way meanwhile.
    if (orbCatchable(s) && s.foCatchArm && s.foCaughtT < 0.0 && runnerTooNear(s, runnerPace(s) * BOOST_FAST, FOLLOW_CATCH_LET)) return
    // Just after a dash, another one is the last thing to try: a planned way out first (the run log: two dashes in a row, 7 s and ~100 m through the trees).
    // Not when he is about to reach it, though: then a planned way is what let him run into it (the test log: the rest replanned the way three
    // times in 0.5 s while he closed from 10 m to 0.4 m, it went past him and was lost behind him).
    if (!force && s.elapsed - s.foGhostEnd < FOLLOW_GHOST_REST && s.foGhost <= 0.0 && !runnerTooNear(s, runnerPace(s), FOLLOW_GHOST_SWITCH) && orbPlanEscape(s)) return
    val lineAway = orbAwayHeading(s)   // (beside or behind him: a point ahead of him on his way, see there)
    // Pinned (held fast in the bark, its heading thrown about by the trunk it is pressed against): it turns to its way on the spot, in the dash's glow,
    // instead of dashing off the way the trunk left it facing (in the tests 120 deg off his heading: it went off backwards and was lost).
    if (force && abs(wrapPi(s.foh - lineAway)) > FOLLOW_GHOST_SWING) { s.foh = lineAway; s.foOmega = 0.0; s.foSnap = 0.0; s.foSnapV = 0.0 }
    // Straight away from the runner, but never a U-turn: when the orb faces the runner (a bay that opens towards him) a turn of more than ~70 deg
    // at its turning rate swings it out wide and it ends up beside and behind him (the run log: 32 m to the side). It dashes on at most 70 deg off
    // the way it is facing, towards the away side.
    val lead = s.foh + 0.4 * s.foOmega   // where it will be heading in a moment: a dash that starts against the turn it is on makes an S
    val awayBase = lead + wrapPi(lineAway - lead).coerceIn(-FOLLOW_GHOST_SWING, FOLLOW_GHOST_SWING)
    val away = ghostHeading(s, lead, awayBase)
    s.foPathX[0] = s.fox; s.foPathZ[0] = s.foz
    s.foPathX[1] = s.fox - sin(away) * 14.0; s.foPathZ[1] = s.foz - cos(away) * 14.0
    s.foGhostH = away     // the dash keeps this heading: steering for a fixed point 14 m off made it circle that point at full turn (the run log)
    s.foPathN = 2; s.foPathI = 1; s.foPathT = 0.0; s.foPathErrT = 0.0; s.foGhost = FOLLOW_GHOST_TIME
    s.foSoftT = max(s.foSoftT, FOLLOW_SOFT_TIME); s.foSoftK = 1.0   // (the dash is an escape: the soft walls)
    s.foClear = orbGhostClear(s); s.foGhostThrough = false   // it keeps clear of the bark (see keepOrbOutOfTrunks): a slip between trunks, not through one
    // (the wedge check starts afresh with the dash: before, its first window still held the slow going before the dash, it counted as pinned at once and
    // went through the wood for the whole dash; the run log of 07:49, at 980 m, through a trunk where it could have slipped between two)
    s.foGhostPinN = 0; s.foGhostOutT = 0.0; s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz
    // Any dash (not only a cornered one) with him a moment away: it turns to its line on the spot and, its line into bark right in front, goes through
    // the wood at once (4.0.2: a dash from an escape way, 3 m ahead of him with the Boost, stood at the trunk for 0.3 s and he went past it)
    // (and it turns to the dash's line on the spot: turning round to it at its rate it stood at the trunk it was facing)
    if (runnerTooNear(s, runnerPace(s) * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0), FOLLOW_GHOST_REAIM_TTC)) {
        s.foh = away; s.foOmega = 0.0; s.foSnap = 0.0; s.foSnapV = 0.0
        if (ghostLineBlocked(s, away)) { s.foGhostThrough = true; s.foGhostPinN = 2 }
    }
}

/** True when the line of a dash on [h] runs into the bark (the dash's own wall) within [FOLLOW_CORNER_LINE] m of the orb: it cannot slip out between the trunks. */
private fun ghostLineBlocked(s: Simulation, h: Double): Boolean {
    var d = 0.3
    while (d <= FOLLOW_CORNER_LINE) {
        val px = s.fox - sin(h) * d; val pz = s.foz - cos(h) * d
        for (tree in orbTrees(s, 6.0)) {
            val dx = px - tree.x; val dz = pz - tree.z
            if (dx * dx + dz * dz > 9.0 || !trunkStands(s, tree)) continue
            val (ex, ez) = orbWall(s, tree, orbGhostClear(s))
            if ((dx / ex) * (dx / ex) + (dz / ez) * (dz / ez) < 1.0) return true
        }
        d += 0.3
    }
    return false
}

/** The heading of a dash from where the orb is now: of those near [awayBase] (never wider than FOLLOW_GHOST_SWING off [lead]), the one that goes into the least bark. */
private fun ghostHeading(s: Simulation, lead: Double, awayBase: Double): Double {
    // It slips BETWEEN trunks, not through one: of the headings within ~50 deg of that one, the one whose line (16 m) goes deepest into no bark wins.
    // Going into the bark (past FOLLOW_GHOST_SKIN) costs a lot per metre of depth, a narrow gap (inside the usual berth but clear of the bark) only a
    // little, and every bit it turns off the way away from the runner a little more, so that it does not turn without need. The line is sampled every
    // 0.4 m, finer than the thinnest trunk, and from the orb's own place on, so a trunk right in front of it is seen.
    var away = awayBase; var bestCost = 1e9
    val trees = orbTrees(s, 20.0).filter { trunkStands(s, it) }
    // With him right behind it, a dash off to the side lets him run past it (4.0.2, the run-past test with the Boost at +30 %: it dashed off 60 deg
    // to his way, gaining 13 m/s on his way while he did 22.75, and he went by): a heading that does not keep it ahead of him along his way costs
    // by how much it falls short, the more the nearer he is (gone from 10 m ahead on).
    val rTrue = runnerPace(s) * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0)
    val ahead0 = (s.fox - s.x) * -sin(s.heading) + (s.foz - s.z) * -cos(s.heading)
    val pastK = if (s.foCaughtT >= 0.0 || ahead0 < 0.0) 0.0 else 1.0 - smooth01((ahead0 - 2.0) / 8.0)
    val vDash = max(s.fov, rTrue)
    var k = -12
    while (k <= 12) {
        val h = awayBase + 0.075 * k
        if (abs(wrapPi(h - lead)) > FOLLOW_GHOST_SWING + 0.15) { k++; continue }   // never wider than the swing allows (the run log of 17:45: 70 deg off, 10 m to his side)
        var cost = 0.25 * abs(0.075 * k) / 0.15
        if (pastK > 0.0) cost += FOLLOW_GHOST_PAST_W * pastK * max(0.0, 1.05 * rTrue - vDash * cos(wrapPi(h - s.heading))) / rTrue
        var d = 0.4
        while (d <= 16.0) {
            val px = s.fox - sin(h) * d; val pz = s.foz - cos(h) * d
            for (tree in trees) {
                val dx = px - tree.x; val dz = pz - tree.z
                if (dx * dx + dz * dz > 9.0) continue
                val (ex, ez) = orbWall(s, tree, orbGhostClear(s))   // the bark plus the skin (soft walls: the core plus the skin)
                val (bx, bz) = orbWall(s, tree, orbClearMax(s))
                val e = sqrt((dx / ex) * (dx / ex) + (dz / ez) * (dz / ez))
                if (e < 1.0) cost += 6.0 * (1.0 - e) * 0.4 + 0.8                         // into the wood: by how deep
                else if (e < min(bx, bz) / min(ex, ez)) cost += 0.05   // a squeeze past the bark: hardly anything
            }
            d += 0.4
        }
        if (cost < bestCost) { bestCost = cost; away = h }
        k++
    }
    return away
}

/**
 * Follows the planned escape path as a curve: it heads for a point about 2.2 m along the path (pure pursuit), its turning rate follows the wish
 * through a limit on its change, and its speed drops only as far as the turn is sharp. The turn is a bit quicker than the usual steering (a
 * pocket must be left before the runner is there), more so in a fast game, but never a snap.
 */
private fun followEscapePath(s: Simulation, dt: Double, runner: Double, fast: Double) {
    s.foPathT += dt
    // He is nearly on it while it still flies the planned way round: a straight dash on, through the trunks, is all that is left (see runnerTooNear).
    if (s.foGhost <= 0.0 && s.foPathT > 0.2 && runnerTooNear(s, runner, FOLLOW_GHOST_SWITCH)) startGhostEscape(s)
    val last = s.foPathN - 1
    val rate = FOLLOW_TURN_RATE + FOLLOW_ESCAPE_TURN + 0.4 * fast
    // The smallest circle it can fly is v / rate (6 m at 15 m/s). A point nearer than that, to the side, can never be reached: it would fly round it
    // (the run log showed an escape of 10 s going round and round the runner). So it aims at least 1.4 turning radii ahead, and a waypoint counts as
    // passed once it is nearer than half of that.
    val lookD = max(2.2 + 0.1 * s.fov, 1.4 * s.fov / rate)
    while (s.foPathI < last && hypot(s.foPathX[s.foPathI] - s.fox, s.foPathZ[s.foPathI] - s.foz) < max(0.9, 0.5 * lookD)) s.foPathI++
    var j = s.foPathI
    while (j < last && hypot(s.foPathX[j] - s.fox, s.foPathZ[j] - s.foz) < lookD) j++
    val tx = s.foPathX[j]; val tz = s.foPathZ[j]
    val err = if (s.foGhost > 0.0) wrapPi(s.foGhostH - s.foh) else wrapPi(atan2(-(tx - s.fox), -(tz - s.foz)) - s.foh)
    val goal = (err * FOLLOW_ESCAPE_GAIN).coerceIn(-rate, rate) * (if (s.foGhost > 0.0) 0.7 else 1.0)
    // A way it cannot turn into (the target stays far off its heading: it would only circle at full turn, as the run log showed for 3 s) is given up.
    s.foPathErrT = if (s.foGhost <= 0.0 && s.foPathN > 2 && abs(err) > 1.0) s.foPathErrT + dt else 0.0
    s.foOmega += (goal - s.foOmega).coerceIn(-FOLLOW_ESCAPE_ACCEL * dt, FOLLOW_ESCAPE_ACCEL * dt)
    s.foh += s.foOmega * dt
    // Slower in a sharp turn, but only a little: it is the runner who must not catch up with it (the log: at 0.6 x his pace he ran past it and it ended behind him).
    // (and when he is near it does not slow in the turn at all, it hurries: the log, a way out followed at 0.93 x his pace with him 7 m behind)
    val close = if (orbCatchable(s)) 0.0 else orbCloseness(hypot(s.fox - s.x, s.foz - s.z))
    val vt0 = runner * ((0.92 + 0.08 * max(0.0, cos(err))) * (1.0 - close) + (1.0 + FOLLOW_CLOSE_PUSH) * close)
    // (and it cannot be run past on its way either: see the guard in stepFollowOrb)
    val gapNow = hypot(s.fox - s.x, s.foz - s.z)
    val guard = !orbCatchable(s) && gapNow < orbGuardGap(s)
    val vt = if (guard) max(vt0, runner * (if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0) * FOLLOW_GUARD_RATIO) else vt0
    s.fov += ((vt - s.fov) * min(1.0, dt / (if (guard) 0.12 else 0.4))).coerceIn(-FOLLOW_DEC * dt, (if (guard) FOLLOW_GUARD_ACC else FOLLOW_ACC) * dt)
    val reached = if (s.foPathN > 2) max(1.5, 0.6 * lookD) else 1.5      // (how near the last waypoint counts as there; the ghost's straight line keeps the exact 1.5 m)
    val toLast = hypot(s.foPathX[last] - s.fox, s.foPathZ[last] - s.foz)
    // The ghost's dash is not over while the orb is still inside a trunk's berth (it would stop in the middle of the trees, in plain sight, and start
    // another one): it goes on until it is out, 4 s at most.
    if (s.foPathN == 2 && s.foGhost <= 0.0 && s.foPathT < FOLLOW_GHOST_MAX && orbInsideTrunk(s)) s.foGhost = 0.1
    // A planned way that has turned it round, back against his way (more than FOLLOW_PATH_MAX_OFF off his heading), is given up at once: in the tests a
    // way round a trunk took it through 170 deg in 0.6 s, from 14 m in front of him to behind him, and it was lost. It never turns back on him.
    // (only when the way itself turned it: a way planned while it already faced aside, pressed against a trunk, must be let to bring it back)
    val offNow = abs(wrapPi(s.foh - s.heading))
    val turnedBack = s.foPathN > 2 && offNow > FOLLOW_PATH_MAX_OFF && offNow > s.foPathOff0 + 0.2
    val done = (s.foPathN > 2 && ((s.foPathI >= last && toLast < reached) || s.foPathT > 3.5 || s.foPathErrT > (if (s.foPinN > 0) 1.0 else FOLLOW_PATH_GIVE_UP) || turnedBack)) ||   // (pinned when it was planned, it first turns round on the spot: a second for that)
        (s.foPathN == 2 && ((s.foPathI >= last && toLast < reached && !orbInsideTrunk(s)) || (s.foPathT > FOLLOW_GHOST_TIME && s.foGhost <= 0.0) || s.foPathT >= FOLLOW_GHOST_MAX))   // (two points: the ghost's straight line: over when it has gone its 14 m and is out of the trunks, or when its time is, 4 s at most)
    if (done) {
        if (s.foPathN == 2) s.foGhostEnd = s.elapsed
        // (its berth is not set back to FOLLOW_CLEAR at once, which shoved it up to 0.8 m off the bark in one step: it grows back, see stepFollowOrb)
        s.foPathN = 0; s.foPathErrT = 0.0; s.foClear = s.foClear.coerceIn(0.02, orbClearMax(s)); s.foSoftT = max(s.foSoftT, FOLLOW_SOFT_HOLD); s.foGhost = 0.0; s.foGhostThrough = false; s.foEscapeT = FOLLOW_ESCAPE_TIME
        s.foPlanT = 0.0; s.foGoal = s.foOmega        // it chooses its way again at once, starting from the turn it is on
        s.foPlanF *= FOLLOW_ESCAPE_PLAN_KEEP   // the turning wish that piled up while it was in the pocket is damped, so it does not swing back into it
        s.foStuckT = 0.0; s.foPx = s.fox; s.foPz = s.foz; restartLoopWindow(s)
    }
}

// ---- Follow orb: in the bark / pushed out of the trunks ------------------------------------
/** Whether the orb's centre is in the bark (plus [FOLLOW_GHOST_SKIN]) of a standing trunk. */
private fun orbInBark(s: Simulation): Boolean {
    for (tree in orbTrees(s, 3.0)) {
        if (!trunkStands(s, tree)) continue
        val (rx, rz) = orbWall(s, tree, orbGhostClear(s))
        val ex = (s.fox - tree.x) / rx; val ez = (s.foz - tree.z) / rz
        if (ex * ex + ez * ez < 1.0) return true
    }
    return false
}

/** Whether the orb is inside the berth of a standing trunk (a little looser than the push of [keepOrbOutOfTrunks]). */
private fun orbInsideTrunk(s: Simulation): Boolean {
    for (tree in orbTrees(s, 12.0)) {
        val dx = s.fox - tree.x; val dz = s.foz - tree.z
        if (dx * dx + dz * dz > 25.0) continue
        val (rx, rz) = orbWall(s, tree, 0.25)
        val r = max(rx, rz)
        if (dx * dx + dz * dz < r * r && trunkStands(s, tree)) return true
    }
    return false
}

/** Pushes the orb out of every trunk it is in; a few passes, so that being pushed out of one into the next is settled too. */
private fun keepOrbOutOfTrunks(s: Simulation) {
    // Where two clearance ellipses meet (a cusp), the pushes out of one and out of the other converge slowly when the wedge between them is
    // narrow (measured: 3 passes leave the orb inside one of them in about 1 case in 9, 12 passes in 1 in 100, 40 in none). So it goes on, pass
    // by pass, until a pass has nothing left to push (48 at most). In the open the first pass finds nothing and it stops there.
    // The standing trunks near the orb are picked out once (8 m is far more than a push along a chain of trunks can reach); the passes then only
    // walk this short list instead of the whole neighbourhood every time. After 16 passes a pass that moves the orb by next to nothing (< 0.1 mm)
    // is the slow tail of a narrow cusp: it is as good as settled, and the 48 are kept for a cusp that is really still converging.
    val near = s.foNear
    near.clear()
    val x0 = s.fox; val z0 = s.foz
    for (tree in orbTrees(s, 12.0)) {
        val ddx = tree.x - x0; val ddz = tree.z - z0
        if (ddx * ddx + ddz * ddz > 64.0) continue
        if (!trunkStands(s, tree)) continue
        near.add(tree)
    }
    if (near.isEmpty()) return
    var pass = 0
    while (pass < 48) {
        pass++
        val px = s.fox; val pz = s.foz
        if (!keepOrbOutOfTrunksOnce(s, near)) break
        if (pass >= 16 && abs(s.fox - px) + abs(s.foz - pz) < 1e-4) break
    }
}

private fun keepOrbOutOfTrunksOnce(s: Simulation, near: List<Tree>): Boolean {
    var pushed = false
    // [near] is already the standing trunks within 8 m (see keepOrbOutOfTrunks); only those within 5 m are looked at here.
    for (k in near.indices) {
        val tree = near[k]
        var ddx = s.fox - tree.x; var ddz = s.foz - tree.z
        if (ddx * ddx + ddz * ddz > 25.0) continue                   // no trunk reaches farther than 2.7 m with the clearance
        // The orb's own size and a little air on top of the trunk's (soft mode: the core of the trunk and the air, see orbWall). In the through mode (pinned
        // between touching trunks) only the small core of the trunk keeps it out: it sinks into the bark of the pair to squeeze through the pinch, never into
        // the middle of a trunk.
        val through = s.foGhost > 0.0 && s.foGhostThrough
        val (ax, az) = if (through) orbThroughWall(tree) else orbWall(s, tree, s.foClear)
        if (ddx == 0.0 && ddz == 0.0) { ddx = 0.01 * cos(s.foh); ddz = -0.01 * sin(s.foh) }
        val e = sqrt((ddx / ax) * (ddx / ax) + (ddz / az) * (ddz / az))
        if (e >= 1.0) continue
        pushed = true
        s.fox = tree.x + ddx / e; s.foz = tree.z + ddz / e         // back out to the edge
        val dl = hypot(ddx, ddz)
        val ux = ddx / dl; val uz = ddz / dl
        var vx = -sin(s.foh) * s.fov; var vz = -cos(s.foh) * s.fov
        val vn = vx * ux + vz * uz
        if (vn < 0) {                                              // moving into the trunk: keep only the part along it
            vx -= vn * ux; vz -= vn * uz
            // Head-on at a core in the through mode: what is left along it is nothing, so the dash would stand on the core. Its heading is turned
            // (at most FOLLOW_GHOST_ROUND off the way it flies) to the tangent on the side it already leans to: it runs round the core.
            if (through && hypot(vx, vz) < 0.2 * s.fov) {
                val tx = -uz; val tz = ux
                val h1 = atan2(-tx, -tz); val h2 = atan2(tx, tz)
                val target = if (abs(wrapPi(h1 - s.foh)) <= abs(wrapPi(h2 - s.foh))) h1 else h2
                s.foGhostH = s.foh + wrapPi(target - s.foh).coerceIn(-FOLLOW_GHOST_ROUND, FOLLOW_GHOST_ROUND)
            }
            // The heading follows the first contact of a step only (a cusp of several trunks used to add a swing per trunk and per pass, up to a
            // quarter turn at once), and not at all during the intro, which sets its heading itself (a swing stored then was played out after it).
            // (the dash keeps its heading: it slides along the bark through the gap, it does not swing; nor does a planned way out, which has its own
            // way round: a swing to the other side of the trunk sent it round the trunk to reach the far side of it, the run log of 17:45)
            val headOn = hypot(vx, vz) < 0.2 * s.fov
            if (!s.foSlid && !s.foIntro && s.foGhost <= 0.0 && (s.foPathN == 0 || headOn)) {
                s.foSlid = true
                val target = if (headOn && s.foPathN > 0) {
                    // Head-on while on a planned way: round the trunk on the side the way goes (its next waypoints), never the other one.
                    val tx = -uz; val tz = ux
                    val j = min(s.foPathI + 3, s.foPathN - 1)
                    val sign = if (tx * (s.foPathX[j] - s.fox) + tz * (s.foPathZ[j] - s.foz) >= 0.0) 1.0 else -1.0
                    atan2(-(tx * sign), -(tz * sign))
                } else if (headOn) {
                    // Head-on: what is left along the trunk is next to nothing, and the direction of such a remainder is noise (it can point
                    // back, or flip from frame to frame and pin the orb to the bark). Take the tangent that leads away from the runner (it never
                    // slides round the trunk back towards him); if both do about equally, the side it is already going round.
                    val tx = -uz; val tz = ux
                    val awx = s.fox - s.x; val awz = s.foz - s.z
                    val toward = tx * awx + tz * awz
                    val sign = if (abs(toward) > 0.15 * hypot(awx, awz)) { if (toward >= 0.0) 1.0 else -1.0 }
                    else if ((-tx * cos(s.foh) + tz * sin(s.foh)) * s.foBias >= 0.0) 1.0 else -1.0   // its left is (-cos h, sin h); foBias + = left
                    atan2(-(tx * sign), -(tz * sign))
                } else atan2(-vx, -vz)
                val delta = wrapPi(target - s.foh)
                val snapMax = orbMix(s, FOLLOW_SNAP_MAX, FOLLOW_SOFT_SNAP_MAX)
                s.foSnap = (s.foSnap + delta * 0.35).coerceIn(-snapMax, snapMax)
                s.foOmega *= 0.75
            }
        }
    }
    return pushed
}

// ---- input helpers ----------------------------------------------------------------------------

fun getSteering(touchMode: Boolean, touch: Double, tilt: Double): Double {
    val input = if (touchMode) touch else tilt
    return if (abs(input) < 0.06) 0.0 else max(-1.0, min(1.0, input))
}

const val TILT_SETTLE_MS = 500.0
const val TILT_SAMPLES = 6
const val TILT_STEADY = 0.08
const val TILT_FORCE_MS = 1500.0
const val TILT_PEG = 1.2
const val TILT_PEG_MS = 1200.0

class TiltCal {
    var neutral: Double? = null; var angle: Int? = null; var settleUntil = 0.0
    var sum = 0.0; var count = 0; var min = 0.0; var max = 0.0; var since = 0.0; var pegSince = 0.0
}

fun resetTilt(c: TiltCal, now: Double, settleMs: Double = TILT_SETTLE_MS) {
    c.neutral = null; c.settleUntil = now + settleMs
    c.sum = 0.0; c.count = 0; c.since = now + settleMs; c.pegSince = 0.0
}

/** Feeds one tilt sample (-1..1, see [tiltFromGravity]); returns steering tilt -1..1. */
fun updateTilt(c: TiltCal, raw: Double, angle: Int, now: Double): Double {
    if (c.angle != angle) { c.angle = angle; resetTilt(c, now) }
    if (now < c.settleUntil) return 0.0
    val neutral = c.neutral
    if (neutral == null) {
        if (c.count > 0 && max(c.max, raw) - min(c.min, raw) > TILT_STEADY && now - c.since < TILT_FORCE_MS) {
            c.sum = 0.0; c.count = 0
        }
        if (c.count == 0) { c.min = raw; c.max = raw } else { c.min = min(c.min, raw); c.max = max(c.max, raw) }
        c.sum += raw; c.count++
        if (c.count >= TILT_SAMPLES) { c.neutral = c.sum / c.count; c.pegSince = 0.0 }
        return 0.0
    }
    val off = raw - neutral
    if (abs(off) > TILT_PEG) {
        if (c.pegSince == 0.0) c.pegSince = now
        else if (now - c.pegSince > TILT_PEG_MS) { resetTilt(c, now, 250.0); return 0.0 }
    } else c.pegSince = 0.0
    return max(-1.0, min(1.0, off))
}

/** Gravity component along the screen's horizontal axis (m/s², right edge down positive) → -1..1. */
fun tiltFromGravity(screenRight: Double): Double {
    val sx = max(-1.0, min(1.0, screenRight / 9.80665))
    val deg = asin(sx) * 180 / PI
    return max(-1.0, min(1.0, deg / 25))
}

/**
 * Position in the four-phase day cycle: 0 = night, .25 = dawn, .5 = day, .75 = dusk, 1 = night again.
 * The real clock is mapped onto it piecewise: night at 0:00, dawn at 6:30, day at 12:30, dusk at 18:30.
 */
fun cyclePos(hours: Double): Double {
    val h = ((hours % 24) + 24) % 24
    val hs = doubleArrayOf(0.0, 6.5, 12.5, 18.5, 24.0)
    val ps = doubleArrayOf(0.0, .25, .5, .75, 1.0)
    for (i in 0 until 4) if (h <= hs[i + 1]) return ps[i] + (h - hs[i]) / (hs[i + 1] - hs[i]) * (ps[i + 1] - ps[i])
    return 0.0
}

/**
 * The time of day a day gate leads to from [c] (0 night, .25 dawn, .5 day, .75 dusk), always a strong contrast: from dark to bright and back.
 * When [c] is clearly dark or bright it is exactly the opposite hour (Auto: 12 hours on); at dawn or dusk, where the opposite hour would be
 * just as dim, it goes to full day from the dawn side and to full night from the dusk side.
 */
fun contrastingDay(c: Double): Double {
    val p = ((c % 1.0) + 1.0) % 1.0
    val k = 0.5 - 0.5 * cos(2 * PI * p)
    return when {
        abs(k - 0.5) > 0.3 -> (p + 0.5) % 1.0
        p < 0.5 -> 0.5
        else -> 0.0
    }
}

/** Auto follows the clock; otherwise the slider's position (0..1) is the time of day. */
fun timeOfDayFor(mood: ForestMood, manual: Double, hours: Double): Double =
    if (mood == ForestMood.AUTO) cyclePos(hours) else manual.coerceIn(0.0, 1.0)
