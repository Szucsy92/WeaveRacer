/*
 * Weave Racer - GameEngine.kt
 * The game's heart on the Android side: the frame loop that steps the simulation, power-ups and their effects, the
 * Survive sequence, the camera, the audio and haptic cues, the run log hooks and the UI state the Compose screens read.
 */
package com.weaveracer.game

import android.os.SystemClock
import com.weaveracer.game.audio.Cue
import com.weaveracer.game.audio.ForestAudio
import com.weaveracer.game.audio.Haptics
import com.weaveracer.game.audio.OrbDrone
import com.weaveracer.game.gallery.Gallery
import com.weaveracer.game.gallery.GalleryItem
import com.weaveracer.game.audio.Sting
import com.weaveracer.game.data.Settings
import com.weaveracer.game.data.SettingsRepo
import com.weaveracer.game.diag.RunLog
import com.weaveracer.game.diag.RunTrace
import com.weaveracer.game.gl.GlassState
import com.weaveracer.game.gl.Palette
import com.weaveracer.game.ui.OrbColour
import com.weaveracer.game.input.TouchHold
import com.weaveracer.game.input.TouchSteer
import com.weaveracer.game.input.touchTarget
import com.weaveracer.game.net.RaceNet
import com.weaveracer.game.net.Session
import com.weaveracer.game.data.DEFAULT_TREES
import com.weaveracer.game.sim.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class Orb(val p: PowerUp, var taken: Double? = null)

class CameraPose {
    var ex = 0.0; var ey = 1.6; var ez = 0.0
    var tx = 0.0; var ty = 1.6; var tz = -18.0
    var rotX = 0.0; var rotY = 0.0; var rotZ = 0.0
    /** (2.2.0) The eye's up: (0, 1, 0), but in a lake's glass tube, where the pod rolls round, towards the axis. */
    var upX = 0.0; var upY = 1.0; var upZ = 0.0
}

/** What Compose draws. Immutable, published a few times per second. */
data class UiState(
    val phase: Phase = Phase.MENU,
    val pause: PauseState = PauseState.NONE,
    /** Tree hits so far in this run (the pause button's outline shows them, see PauseButton). */
    val hits: Int = 0,
    val distance: Int = 0,
    val power: PowerUpType? = null,
    val leavingPower: PowerUpType? = null,
    val secretCount: Int? = null,
    val catchCount: Int? = null,      // Follow mode: how many times the orb has been caught with the Boost orb this run
    val totalCatches: Int = 0,        // Follow mode: all catches, over all runs
    val bestSecrets: Int = 0,
    val settings: Settings = Settings(),
    val warp: Float = 0f,
    val warpFlash: Float = 0f,
    val ready: Boolean = false,
    /** The id of the element on show in the element viewer (developer settings), null when it is closed. */
    val gallery: String? = null,
    /** The Race mode's numbers for the HUD and the result (null in the other modes). */
    val race: RaceHud? = null,
)

/** What the Race mode shows: the countdown, the clock, the laps, the speed, the boost, and the records (times in s, -1 = none). */
data class RaceHud(
    val countdown: Int = 0,           // 3, 2, 1 before the go, 0 after
    val time: Double = 0.0,
    val lap: Int = 1, val laps: Int = RACE_LAPS,
    val lastLap: Double = -1.0, val bestLap: Double = -1.0,
    val kmh: Int = 0,
    val turbo: Boolean = false,
    val finished: Boolean = false, val finishTime: Double = -1.0,
    val recordTime: Double = -1.0, val recordLap: Double = -1.0,
    val crashes: Int = 0,
    /** The standings (the leader first) and the player's place in them; [net] a race with friends (no pause). */
    val board: List<Standing> = emptyList(),
    val place: Int = 1,
    val net: Boolean = false,
    /** The free ride (no course: no laps, no places). */
    val ride: Boolean = false,
)

/**
 * Owns the simulation, the camera and the UI state. All mutation happens
 * on the GL thread inside [frame]; the UI talks to it through [post].
 */
class GameEngine(
    private val scope: CoroutineScope,
    private val repo: SettingsRepo,
    val audio: ForestAudio,
    private val haptics: Haptics,
    /** The diary of the runs (see RunTrace); the settings save it as a .txt. */
    val runLog: RunLog = RunLog(),
) {
    private val trace = RunTrace(runLog).also { it.enabled = false }   // off until the settings say otherwise
    val sim = Simulation()
    val camera = CameraPose()
    /** Where the UI's glass panels are, for the effect pass's backdrop blur. */
    val glass = GlassState()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()

    // Input (written by sensor / touch threads).
    @Volatile var touch = 0.0                 // the menu / pause look-around drag (-1..1)
    @Volatile var touchHold: TouchHold? = null   // the finger that steers while running (see TouchSteer)
    /** The pedals (Weave Racer): a finger on the right half of the screen holds the accelerator down, one on the left half the brake (see ForestUi). */
    @Volatile var throttle = false
    @Volatile var brake = false
    private val touchSteer = TouchSteer()
    @Volatile var tilt = 0.0
    @Volatile var touchMode = false
    val tiltCal = TiltCal()

    @Volatile var settings = Settings()
        private set

    /** Follow mode, for the edge glow: where the orb is relative to the view (rad, + = to the left, 0 = dead ahead), the gap (m), and whether it applies. */
    @Volatile var orbBearing = 0.0
    @Volatile var orbGap = 0.0
    @Volatile var orbHintOn = false

    // World bookkeeping read by the renderer.
    @Volatile var worldVersion = 0
    /** Lattice centre (cell indices) the current trees were generated around; written before worldVersion is bumped. */
    @Volatile var worldCx = 0; @Volatile var worldCz = 0
    var secrets: List<Secret> = emptyList(); private set
    var gates: List<Gate> = emptyList(); private set
    var dayGates: List<DayGate> = emptyList(); private set
    val orbs = ArrayList<Orb>()
    val spores = ArrayList<Spore>(FOREST_POLLEN_COUNT)
    var redMix = 0.0; private set
    var dieRef = 0.0; private set
    var ghostK = 0.0; private set
    private var holeK = 0.0   // 1 in a black hole and its exit flash: his eye goes through the trunks as he does (eased back after it)
    var lampX = 0.0; var lampY = 0.0; var lampZ = 0.0; var lampIntensity = 53.0; private set
    var lean = 0.0; private set
    var menuLook = 0.0; private set
    var steeringNow = 0.0; private set

    private var lampSway = 0.0
    private var lampK = 1.0   // the lamp's brightness factor as it is drawn: the target (flicker, waking) followed softly, so it never jumps
    private var previousPhase = Phase.MENU
    private var lastImpact = 0.0
    private var stage = SurviveStage.LIT
    private var lastOrbSpawn = 0.0
    private var pollenGeneration = 0
    private var lastRaceTrack = -1
    init { Tuning.trees = DEFAULT_TREES / 100.0 }   // (1.8.0: the forest is thinned to 21 % as it comes, the developer slider moves it 0..100)
    private var keyCx = Int.MIN_VALUE; private var keyCz = Int.MIN_VALUE; private var keyUniverse = Int.MIN_VALUE
    private var pollenUniverse = Int.MIN_VALUE
    private var lastPowerUp: PowerUpType? = null
    private var lastCatches = 0
    private var lastRing = -1
    private var lastWarp = -1.0
    private var lastDive = -1.0
    private var lastFoKick = -1.0
    private var lastWarpOut = -1.0
    private var activePower: PowerUpType? = null
    private var leavingPower: PowerUpType? = null
    private var leavingUntilNs = 0L
    private var lastPowerType: PowerUpType? = null
    private var secretCount = 0
    private var lastPublishNs = 0L
    private var published = UiState()
    private var uiBest = 0
    private var uiLast = 0
    private var uiBestSecrets = 0
    private var uiTotalCatches = 0
    // Race: the records (kept in the settings store), and what was already announced (the countdown's beeps, laps, the boost, the finish)
    private var raceRecordTime = -1.0; private var raceRecordLap = -1.0
    /** The multiplayer (set by the activity); [netRace] while a race with other players runs (or its result shows). */
    var net: RaceNet? = null
        set(v) { field = v; v?.myColour = settings.orbColour }
    /** The colour the race with friends gave my orb (the start list: the host keeps every colour apart); -1 outside one. */
    @Volatile private var netColour = -1
    /** The colour of my orb right now: from the start list in a race with friends, otherwise my setting (0 until 5, ui.OrbChoice). */
    val myOrbColour: Int get() = if (netRace && netColour >= 0) netColour else settings.orbColour
    @Volatile var netRace = false; private set
    private var lastSendMs = 0L
    private var myPlace = 1
    private var lastSplash = 0.0; private var lastLand = -99.0
    private var lastCount = -1; private var lastLapN = 0; private var lastTurbo = 0.0; private var raceDone = false
    /** The ground under the pod, smoothed: it hovers over the bumps instead of following each one (the renderer hangs the engines on it). */
    var podY = 0.0; private set
    private var podYSet = false
    private var lookPitch = 0.0
    private var tubeCamTh = 0.0   // (2.2.0) the angle round the glass tube the camera is at: it follows the pod's, smoothed
    /** 0..1: the camera in a ridge's tunnel (dark), under a lake's water in its tube (blue fog): the renderer reads these. */
    var tunnelK = 0.0; private set
    var underwaterK = 0.0; private set

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    fun post(block: () -> Unit) { commands.add(block) }

    // ---- commands from the UI -------------------------------------------------------------

    fun applySettings(next: Settings) = post {
        val prev = settings
        settings = next
        net?.myColour = next.orbColour
        touchMode = next.touch
        trace.enabled = next.runLog   // the diary is written only while it is switched on (developer settings)
        uiBest = next.best; uiLast = next.last
        if (next.raceBestMs > 0) raceRecordTime = if (raceRecordTime < 0) next.raceBestMs / 1000.0 else minOf(raceRecordTime, next.raceBestMs / 1000.0)
        if (next.raceBestLapMs > 0) raceRecordLap = if (raceRecordLap < 0) next.raceBestLapMs / 1000.0 else minOf(raceRecordLap, next.raceBestLapMs / 1000.0)
        uiBestSecrets = max(uiBestSecrets, next.bestSecrets)
        uiTotalCatches = max(uiTotalCatches, next.totalCatches)
        audio.setMode(next.sound, next.music, inRun())
        // Apply the seasonal soundtrack at the moment persisted settings arrive.
        // Do not rely on the simulation event loop to propagate a menu setting change.
        audio.setChristmas(next.christmas)
        // Developer rates: applied at once, and the gates / holes / relics around the runner are generated again with them.
        val d = next.dev
        // the Follow orb's colour (developer settings), and the Survive pursuer's light with it: from the next frame, nothing else is generated again
        Palette.setFollowOrb(OrbColour.rgb(d.followColour / 100f))
        Palette.setPursuer(if (d.followColour == OrbColour.DEFAULT) null else OrbColour.rgb(d.followColour / 100f))   // (Survive: its light from behind too, 4.2.1)
        if (d.copy(followColour = 0f) != prev.dev.copy(followColour = 0f)) {
            Tuning.freezer = d.freezer / 100.0; Tuning.ghost = d.ghost / 100.0; Tuning.shockwave = d.shockwave / 100.0; Tuning.boost = d.boost / 100.0
            Tuning.dayGates = d.dayGates / 100.0; Tuning.surviveGates = d.surviveGates / 100.0
            Tuning.blackHoles = d.blackHoles / 100.0; Tuning.secrets = d.secrets / 100.0
            Tuning.trees = d.trees / 100.0
            keyCx = Int.MIN_VALUE
        }
        if (sim.phase == Phase.MENU) applySelection()
        publish(force = true)
    }

    fun start() = post {
        val s = sim
        if (s.phase != Phase.MENU && s.phase != Phase.FALLEN) return@post
        if (net?.pendingStart != null || net?.session != null && !netRace) return@post   // (a race with friends is about to start)
        endNetRace()
        applySelection()
        // single player: three computer pods behind you
        s.raceField = if (s.mode == GameMode.RACE) aiField(AI_RIVALS, s.difficulty, settings.orbColour) else emptyList(); s.raceSlot = 0
        // a different course every game (1.8.0): one of the eight, at random, never the one just raced (beginRun puts the pod on its grid, and so selects it)
        if (s.mode == GameMode.RACE) { s.trackId = if (CoursePick.index in 0 until Courses.count) CoursePick.index else Courses.pickNext(lastRaceTrack); lastRaceTrack = s.trackId; s.cell = ""; keyCx = Int.MIN_VALUE }
        beginRun(s)
        touch = 0.0; touchHold = null; touchSteer.reset(); tilt = 0.0
        recenterTilt()
        // The relics come back every run (beginRun cleared them); only the best count is kept.
        secretCount = s.found.size
        audio.play(Sting.START)
        publish(force = true)
    }

    fun pause() = post {
        if (netRace) return@post   // (a race with friends cannot be paused: their clocks run on)
        if (requestPause(sim)) { touch = 0.0; touchHold = null; touchSteer.reset(); trace.flush(); publish(force = true) }
    }

    fun resume() = post {
        if (requestResume(sim)) { recenterTilt(); publish(force = true) }
    }

    fun exitToMenu() = post {
        if (netRace) { endNetRace(); sim.reset(sim.difficulty, sim.mode, Phase.MENU, sim.elapsed); publish(force = true); return@post }
        if (requestExit(sim)) publish(force = true)
    }

    // ---- the multiplayer race ---------------------------------------------------------------

    /** A start from the network: the race begins so that its go (after the 1.15 s wake-up and the countdown) falls on the agreed moment. */
    private fun netBeforeStep() {
        val n = net ?: return
        val ss = n.pendingStart ?: return
        val s = sim
        val now = System.currentTimeMillis()
        val lead = ((1.15 + RACE_COUNTDOWN) * 1000).toLong()
        if (now < ss.goAtLocalMs - lead) return
        beginNetRace(ss, now - (ss.goAtLocalMs - lead))
        n.startConsumed()
    }

    /** The grid from the start list (the other players as remote pods), the rules' difficulty; [lateMs] late, the wait is shortened by it. */
    private fun beginNetRace(ss: Session, lateMs: Long) {
        val s = sim
        val n = net ?: return
        val mine = ss.entries.firstOrNull { it.dev == n.me.dev } ?: return
        s.pause = PauseState.NONE
        s.mode = if (ss.rules.course == 1) GameMode.RACE else GameMode.RIDE   // (0: the free ride together, 1: the course race)
        s.trackId = Courses.norm(ss.rules.track)   // (the host's course: the same on every phone; an older phone sends none: the first)
        s.difficulty = Difficulty.values()[ss.rules.difficulty.coerceIn(0, 2)]
        s.raceField = ss.entries.filter { it.dev != mine.dev }.map { RivalSpec(it.dev, it.name, RivalKind.REMOTE, it.slot, colour = it.colour) }
        netColour = mine.colour
        s.raceSlot = mine.slot
        s.cell = ""; keyCx = Int.MIN_VALUE
        beginRun(s)
        val late = lateMs / 1000.0
        if (late > 1.15) { s.phase = Phase.RUNNING; s.phaseTime = 0.0; s.race.countdown = max(0.0, RACE_COUNTDOWN - (late - 1.15)) }
        else if (late > 0) s.phaseTime = late
        netRace = true
        touch = 0.0; touchHold = null; touchSteer.reset(); tilt = 0.0
        recenterTilt()
        audio.play(Sting.START)
        publish(force = true)
    }

    /** During a race with friends: our state out (30 a second; after our finish twice a second, so they get it), theirs in. */
    private fun netAfterStep() {
        if (!netRace) return
        val n = net
        val ss = n?.session
        val s = sim
        if (n == null || ss == null) { netRace = false; return }
        val now = System.currentTimeMillis()
        val every = if (s.phase == Phase.RUNNING && !s.race.finished) 33L else 500L
        if (now - lastSendMs >= every && (s.phase == Phase.RUNNING || s.phase == Phase.FALLEN)) { lastSendMs = now; n.sendState(sampleOf(s)) }
        val t = s.race.time + s.race.coast
        for (rv in s.rivals) {
            if (rv.spec.kind != RivalKind.REMOTE) continue
            val track = n.tracks[rv.id]
            if (track != null) synchronized(track) { applyRemote(rv, track, t) }
            // left the race, or not heard of for 15 s while we race: out
            if (!rv.race.finished && (rv.id in ss.gone || (s.phase == Phase.RUNNING && s.race.time > 15 && rv.heardAt < s.race.time - 15))) rv.out = true
        }
    }

    /** Out of the race with friends (left, or a new one starts): the others are told; the single player's field comes back. */
    private fun endNetRace() {
        if (!netRace && net?.session == null) return
        if (netRace) net?.leaveRace()
        netRace = false; netColour = -1
        val s = sim
        s.mode = settings.mode; s.difficulty = settings.difficulty
        s.raceField = if (s.mode == GameMode.RACE) aiField(AI_RIVALS, s.difficulty, settings.orbColour) else emptyList(); s.raceSlot = 0
        if (s.mode.pod) placeOnGrid(s)
        s.cell = ""
    }

    // The sensor callback (main thread) and the commands (GL thread) both touch the calibration.
    fun recenterTilt() { synchronized(tiltCal) { tilt = 0.0; resetTilt(tiltCal, nowMs()) } }

    fun onTiltSample(raw: Double, angle: Int, now: Double) {
        synchronized(tiltCal) { tilt = updateTilt(tiltCal, raw, angle, now) }
    }

    // ---- helpers --------------------------------------------------------------------------

    private fun nowMs() = SystemClock.uptimeMillis().toDouble()   // the same clock the tilt sensor stamps its samples with
    private fun inRun() = (sim.phase == Phase.AWAKENING || sim.phase == Phase.RUNNING) && sim.pause == PauseState.NONE

    /** The menu, or a fully paused run: nothing on screen moves fast, so the renderer may hold 30 fps (see GameRenderer.onDrawFrame). */
    val idleScreen: Boolean get() = (sim.phase == Phase.MENU && sim.pause == PauseState.NONE) || sim.pause == PauseState.PAUSED

    private fun applySelection() {
        val s = sim
        if (s.mode == settings.mode && s.difficulty == settings.difficulty) return
        val wasRace = s.mode.pod
        s.mode = settings.mode
        s.difficulty = settings.difficulty
        s.cell = ""
        // the Race mode starts (and its menu shows the pod) on the grid; the other modes from the forest's origin
        if (s.mode.pod) { if (!netRace) { s.raceField = if (s.mode == GameMode.RACE) aiField(AI_RIVALS, s.difficulty, settings.orbColour) else emptyList(); s.raceSlot = 0 }; placeOnGrid(s) }
        else if (wasRace) { s.x = 0.0; s.z = 0.0; s.heading = 0.0 }
    }

    private fun buzz(vararg p: Long) { if (settings.haptics) haptics.pulse(*p) }

    private fun smoothstep(x: Double, a: Double, b: Double): Double {
        if (x <= a) return 0.0
        if (x >= b) return 1.0
        val t = (x - a) / (b - a)
        return t * t * (3 - 2 * t)
    }

    private fun smootherstep(x: Double, a: Double, b: Double): Double {
        if (x <= a) return 0.0
        if (x >= b) return 1.0
        val t = (x - a) / (b - a)
        return t * t * t * (t * (t * 6 - 15) + 10)
    }

    // ---- the frame ------------------------------------------------------------------------

    fun frame(raw: Double) {
        var command = commands.poll()
        while (command != null) { command(); command = commands.poll() }
        if (Gallery.active) { galleryFrame(raw); return }
        val s = sim
        rebuildWorldIfNeeded()
        // In the menu and while paused a drag (or tilt) looks around; while running it steers.
        val lookMode = s.phase == Phase.MENU || s.phase == Phase.FALLEN || s.pause != PauseState.NONE
        steeringNow = when {
            lookMode && abs(touch) > 0.06 -> touch.coerceIn(-1.0, 1.0)
            // Touch steering is a spring after the finger's side and drag, not the finger itself (see TouchSteer): no jerk, no corner.
            touchMode -> if (lookMode) { touchSteer.reset(); 0.0 } else touchSteer.step(touchTarget(touchHold, nowMs().toLong()), raw, if (s.powerUp == PowerUpType.BOOST) BOOST_FAST else 1.0)
            else -> getSteering(false, touch, tilt)
        }
        s.throttle = throttle; s.brake = brake
        netBeforeStep()
        stepSimulation(s, steeringNow, raw)
        netAfterStep()
        trace.onStep(s, raw)
        handleEvents(raw)
        updateCamera(raw)
        publish(force = false)
    }

    private fun rebuildWorldIfNeeded() {
        val s = sim
        // The Race mode moves 3-4 times as fast: the window of trees (90 m round the centre cell, RACE_RADIUS; the fog is pushed out to
        // about 60 m from the chase camera, see GameRenderer.racePush) is made again only every third cell (18 m), so it is rebuilt about as
        // often per second as on foot.
        val race = s.mode.pod
        val step = if (race) 3 else 1
        val cx = floor(s.x / (CELL * step)).toInt() * step; val cz = floor(s.z / (CELL * step)).toInt() * step
        if (s.cell.isNotEmpty() && cx == keyCx && cz == keyCz && s.universe == keyUniverse) return
        keyCx = cx; keyCz = cz; keyUniverse = s.universe
        s.cell = "$cx,${cz}u${s.universe}"
        val level = levelOf(s.difficulty)
        // The forest layout is the same in every universe: nothing re-rolls (no trees popping up in front of the runner) when
        // a black hole is entered or left. Only the hue changes with the universe (4.1.0: the holes and their clearings stay too).
        var trees = treesAround(cx, cz, level.treeGap, if (race) RACE_RADIUS else RADIUS)
        if (s.mode == GameMode.FREEROAM) {
            secrets = secretsAround(s.x, s.z)
            gates = gatesAround(s.x, s.z)
            dayGates = dayGatesAround(s.x, s.z)
            val holes = holesAround(s.x, s.z)   // (the same in every universe: nothing pops up at a hole)
            fun open(x: Double, z: Double) =
                secrets.all { hypot(x - it.x, z - it.z) > SECRET_CLEARING } &&
                    gates.all { hypot(x - it.x, z - it.z) > GATE_CLEARING } &&
                    dayGates.all { hypot(x - it.x, z - it.z) > DAYGATE_CLEARING } &&
                    holes.all { hypot(x - it.x, z - it.z) > HOLE_CLEARING }
            trees = trees.filter { open(it.x, it.z) }
        } else { secrets = emptyList(); gates = emptyList(); dayGates = emptyList() }
        // the pods: the free ride's thinner forest (with its clearings: the water, the rock, the ramps), the course's corridor clear of trunks
        if (s.mode == GameMode.RIDE) trees = treesAround(cx, cz, RIDE_TREES, RACE_RADIUS)
        if (s.mode.pod) trees = trees.filter { World.keeps(it) && (s.mode != GameMode.RACE || raceKeeps(it)) }
        if (Gallery.active) trees = galleryScene(trees)
        s.trees = trees
        worldCx = cx; worldCz = cz
        refreshForestPollen(cx, cz, s.universe)
        worldVersion++
    }

    /** Sparse, deterministic forest pollen. Only recycled when it leaves the visible area. */
    private fun refreshForestPollen(cx: Int, cz: Int, universe: Int) {
        if (pollenUniverse != universe) {
            spores.clear()
            pollenUniverse = universe
        }
        val wx = cx * CELL
        val wz = cz * CELL
        for (i in 0 until FOREST_POLLEN_COUNT) {
            val old = spores.getOrNull(i)
            val dx = old?.x?.minus(wx) ?: Double.POSITIVE_INFINITY
            val dz = old?.z?.minus(wz) ?: Double.POSITIVE_INFINITY
            if (old == null || dx * dx + dz * dz > 46.0 * 46.0) {
                val generation = pollenGeneration++
                val sx = wx + (hash(cx + i * 17, cz - i * 11, 701 + generation * 31) - .5) * 64.0
                val sz = wz + (hash(cx - i * 13, cz + i * 19, 709 + generation * 31) - .22) * 68.0
                val h = 1.25 + hash(cx + i * 23, cz - i * 7, 719 + generation * 31) * 2.9
                val phase = hash(cx - i * 5, cz + i * 29, 727 + generation * 31) * (2.0 * PI)
                val strength = .48 + hash(cx + i * 31, cz + i * 3, 733 + generation * 31) * .52
                val spore = Spore(sx, sz, groundHeight(sx, sz), h, phase, strength)
                if (old == null) spores += spore else spores[i] = spore
            }
        }
    }

    private fun handleEvents(raw: Double) {
        val s = sim
        if (s.phase != previousPhase) {
            if (s.phase == Phase.AWAKENING || s.phase == Phase.MENU) {
                orbs.clear(); lastOrbSpawn = 0.0; lastRing = -1
            }
            if (s.phase == Phase.AWAKENING) { dieRef = 0.0; ghostK = 0.0; holeK = 0.0 }
            previousPhase = s.phase
            onPhase(s.phase, floor(s.distance).toInt())
        }
        audio.setMode(settings.sound, settings.music, inRun())
        if (s.impact > 0 && lastImpact <= 0) { buzz(65); audio.impactDip() }
        lastImpact = s.impact

        // Survive sequence: lights die, a dark moment, then the pursuer arrives.
        val st = surviveStage(s)
        if (st != stage) {
            if (st == SurviveStage.DYING) audio.setMuffled(true)
            if (st == SurviveStage.RED) { audio.play(Sting.THREAT); buzz(40, 40, 90) }
            if (st == SurviveStage.LIT) audio.setMuffled(false)
            stage = st
        }
        val lying = s.phase == Phase.FALLING || s.phase == Phase.FALLEN
        val redGoal = if (st == SurviveStage.RED) (if (lying) 1.0 else .8 + s.threat * .2) else 0.0
        redMix += (redGoal - redMix) * min(1.0, raw * (if (redGoal > redMix) 9.0 else 2.5))
        val dieTarget = if (s.surviveTime >= 0) min(1.0, s.surviveTime / LIGHTS_DIE) else 0.0
        dieRef = if (dieTarget >= dieRef) dieTarget else dieRef + (dieTarget - dieRef) * min(1.0, raw * 1.2)

        updateOrbs(raw)
        raceEvents()

        if (s.mode == GameMode.FREEROAM) {
            for (g in gates) if (passGate(s, g)) { buzz(30, 40, 30); audio.cue(if (s.surviveTime >= 0) Cue.GHOST else Cue.END) }   // in / out of Survive
            for (g in dayGates) if (enterDayGate(s, g)) break
            for (sec in secrets) if (discoverSecret(s, sec)) onSecret()
        }
        if (s.dive >= 0 && lastDive < 0) { buzz(40, 30, 60, 30, 80); audio.cue(Cue.GHOST) }   // into the day gate
        if (s.dive < 0 && lastDive >= 0) audio.cue(Cue.END)                                   // out of it
        lastDive = s.dive
        if (s.foKick >= 0 && lastFoKick < 0) { buzz(40, 30, 60); audio.cue(Cue.ORB) }   // Follow: the orb comes into view / was nearly caught: the lens kick, with the reverbed pickup sound
        lastFoKick = s.foKick
        if (s.catches > lastCatches) {   // caught it: counted for good at once
            buzz(50, 30, 70, 30, 90)
            val n = s.catches - lastCatches
            uiTotalCatches += n
            scope.launch { repo.addCatches(n) }
        }
        lastCatches = s.catches
        // The Follow orb's drone: louder the nearer it is, from the side it is on; silent when it is not on screen.
        // Follow, and the Survive intro (the red orb rushing past): by the gap and the side. Survive, once the red light is on: the orb is behind him, unseen,
        // so a quiet drone from the middle that swells with the light when he hits a tree (s.threat) and falls back as the light does.
        var orbLv = 0f; var orbPan = 0f
        if (followOrbShown(s)) {
            val dx = s.fox - s.x; val dz = s.foz - s.z; val g = hypot(dx, dz)
            // a catch and the run-off after it (6 s, easing out): louder and heard farther
            val fx = if (s.foCaughtT >= 0.0) 1.0 else (s.foRunT / FOLLOW_CATCH_RUN).coerceIn(0.0, 1.0)
            // and a short surge (0.3 s) at the catch itself and again as it sets off, when the lens kicks
            val burst = max(OrbDrone.burst(s.foCaughtT), if (s.foRunT > 0.0 && s.foCaughtT < 0.0) OrbDrone.burst(FOLLOW_CATCH_RUN - s.foRunT) else 0.0)
            orbLv = OrbDrone.level(g, fx, burst); orbPan = OrbDrone.pan(dx * cos(s.heading) - dz * sin(s.heading), g)
        }
        if (surviveOn(s)) orbLv = max(orbLv, OrbDrone.chaseLevel(redMix, s.threat))
        // The race: a hit from another pod is a catch (Race.kt): the orb's drone surges at the slide apart and again when the lens kicks, as in Woodland.
        if (s.mode.pod) {
            val burst = max(OrbDrone.burst(s.foCaughtT), if (s.foRunT > 0.0 && s.foCaughtT < 0.0) OrbDrone.burst(FOLLOW_CATCH_RUN - s.foRunT) else 0.0)
            if (burst > 0.0) orbLv = max(orbLv, OrbDrone.level(OrbDrone.NEAR_M, 1.0, burst))
        }
        audio.setOrb(orbLv, orbPan)
    }

    private fun updateOrbs(raw: Double) {
        val s = sim
        val live = orbs.any { it.taken == null }
        if (canSpawnPowerUp(s, lastOrbSpawn, live)) {
            val index = floor(s.distance / powerUpGap()).toInt()
            val p = placePowerUp(s.x, s.z, index, floor(s.distance).toInt(), s.heading)
            if (p != null) {
                // Never let a wisp hang inside a trunk: slide it to open ground beside the nearest tree.
                for (tree in s.trees) {
                    val clear = .45 * tree.scale + .22 + 1.3
                    val dx = p.x - tree.x; val dz = p.z - tree.z; val d = hypot(dx, dz)
                    if (d >= clear) continue
                    val nx = if (d > .001) dx / d else 1.0; val nz = if (d > .001) dz / d else 0.0
                    p.x = tree.x + nx * clear; p.z = tree.z + nz * clear
                }
                orbs += Orb(p); lastOrbSpawn = s.distance
            }
        }
        // In-place compaction: keeps the survivors in order without a temporary list and set every frame.
        var kept = 0
        for (r in 0 until orbs.size) {
            val orb = orbs[r]
            val taken = orb.taken
            if (taken != null) { if ((s.elapsed - taken) / .25 >= 1) continue; orbs[kept++] = orb; continue }
            if (hypot(orb.p.x - s.x, orb.p.z - s.z) > 70) continue
            if (collectPowerUp(s, orb.p)) { orb.taken = s.elapsed; onPowerUp(orb.p.type) }
            orbs[kept++] = orb
        }
        while (orbs.size > kept) orbs.removeAt(orbs.size - 1)

        if (lastPowerUp != null && s.powerUp == null) onPowerUpEnd()
        lastPowerUp = s.powerUp
        val ring = if (s.powerUp == PowerUpType.SHOCKWAVE) min(SHOCKWAVE_RINGS - 1, floor(s.powerUpTime / SHOCKWAVE_GAP).toInt()) else -1
        if (ring > lastRing && ring > 0) audio.cue(Cue.RING)
        lastRing = ring
        if (s.warp >= 0 && lastWarp < 0) { buzz(60, 40, 120, 40, 60); audio.cue(Cue.GHOST) }   // into the black hole
        if (s.warpOut >= 0 && lastWarpOut < 0) { buzz(120, 30, 40); audio.cue(Cue.END) }   // out of it
        lastWarp = s.warp; lastWarpOut = s.warpOut

        val ghostLeft = POWERUP_DURATION - s.powerUpTime
        val ghostTarget = if (s.powerUp == PowerUpType.GHOST) smootherstep(ghostLeft, 0.0, 1.6) else 0.0
        ghostK += (ghostTarget - ghostK) * min(1.0, raw * (if (ghostTarget > ghostK) 7.0 else 5.0))
        if (ghostK < .01) ghostK = 0.0
        val holeTarget = if (s.warp >= 0 || s.warpOut >= 0) 1.0 else 0.0
        holeK += (holeTarget - holeK) * min(1.0, raw * (if (holeTarget > holeK) 12.0 else 5.0))
        if (holeK < .01) holeK = 0.0
    }

    // ---- UI event hooks -------------------------------------------------------------------

    private fun onPhase(next: Phase, score: Int) {
        if (next == Phase.MENU) { applySelection(); audio.setMuffled(false) }
        if (next == Phase.FALLING) {
            audio.play(Sting.END)
            uiLast = score; uiBest = max(uiBest, score)
            buzz(70, 60, 110, 60, 150)
            scope.launch { repo.recordScore(score) }
        }
    }

    private fun onPowerUp(type: PowerUpType) {
        lastPowerType = type; activePower = type; leavingPower = null
        buzz(35, 30, 60)
        audio.cue(Cue.GHOST)   // the ghost orb's sound for every orb (and Cue.END, its fading, when it runs out)
    }

    private fun onPowerUpEnd() {
        activePower = null
        leavingPower = lastPowerType
        leavingUntilNs = System.nanoTime() + 1_100_000_000L
        buzz(25)
        audio.cue(Cue.END)
    }

    private fun onSecret() {
        secretCount = sim.found.size
        buzz(30, 50, 30, 50, 80)
        audio.cue(Cue.SECRET)
        if (secretCount > uiBestSecrets) {
            uiBestSecrets = secretCount
            val best = uiBestSecrets
            scope.launch { repo.setBestSecrets(best) }
        }
    }

    // ---- the element viewer (developer settings, bottom tab) ------------------------------------
    // The simulation stands still at the element (it is never stepped), the game's own renderer draws only the element's layers (see Gallery.shows), and the
    // camera turns round it. Touching it plays its sound; the Follow orb weaves through a grove, with its drone, and comes back.

    private var gYaw = 0.6; private var gPitch = 0.2; private var gDist = 10.0
    private var gFx = 0.0; private var gFz = 0.0
    private var gFollow = false; private var gFlee: Gallery.Flee? = null; private var gFleeT = 0.0; private var gFleeKicked = false
    private var gBurstT = -1.0
    private var gSingle: Tree? = null
    private val gTmp = DoubleArray(3)

    fun galleryOpen(id: String?) = post {
        val s = sim
        if (id == null) {
            Gallery.item = null; Gallery.fogPush = 0f
            orbs.clear(); gFollow = false; gFlee = null; gSingle = null; ghostK = 0.0; holeK = 0.0
            audio.setOrb(0f, 0f)
            activePower = null; leavingPower = null; lastRing = -1
            s.reset(s.difficulty, settings.mode, Phase.MENU)
            keyCx = Int.MIN_VALUE; previousPhase = Phase.MENU
            publish(force = true)
            return@post
        }
        val item = Gallery.byId(id) ?: return@post
        Gallery.item = item
        orbs.clear(); gFollow = false; gFlee = null; gSingle = null; gBurstT = -1.0; ghostK = 0.0; holeK = 0.0
        activePower = null; leavingPower = null; lastRing = -1   // a power-up tapped on the element before goes with it
        s.reset(s.difficulty, item.mode, Phase.RUNNING)
        previousPhase = Phase.RUNNING
        val spot = Gallery.locate(id) ?: Gallery.Spot(0.0, 0.0)
        gFx = spot.x; gFz = spot.z
        if (id == "oak" || id == "pine" || id == "ancient") gSingle = Tree(spot.x, spot.z, 1.0, "gallery-$id")
        s.x = gFx; s.z = gFz; s.cell = ""; keyCx = Int.MIN_VALUE
        rebuildWorldIfNeeded()
        if (id == "follow") {
            val c = Gallery.groveCentre(s.trees, gFx, gFz)
            gFx = c.first; gFz = c.second
            s.x = gFx; s.z = gFz; s.cell = ""; keyCx = Int.MIN_VALUE
            rebuildWorldIfNeeded()
            // it hovers in the open spot of the grove; a tap makes it run off round the trunks and come back (see galleryTap)
            gFollow = true
            s.fox = gFx; s.foz = gFz; s.foh = 0.0; s.fov = 0.0; s.foCaughtT = -1.0
        }
        item.power?.let { orbs += Orb(PowerUp(gFx, gFz, it, "gallery-orb")) }
        gYaw = 0.6; gPitch = item.pitch; gDist = item.dist
        publish(force = true)
    }

    /** One finger turns the camera round the element (pixels), two fingers zoom ([zoom] > 1 = closer). */
    fun galleryOrbit(dx: Float, dy: Float, zoom: Float) = post {
        val item = Gallery.item ?: return@post
        gYaw -= dx * 0.0085
        gPitch = (gPitch + dy * 0.006).coerceIn(0.03, 1.3)
        if (zoom > 0f && zoom != 1f) gDist = (gDist / zoom).coerceIn(item.dist * 0.45, item.dist * 1.8)
    }

    /** A tap on the element: what it does in the game (the orbs' pickup sound, the relics' chime), with a short buzz. */
    fun galleryTap() = post {
        val item = Gallery.item ?: return@post
        val s = sim
        when {
            item.power != null -> {
                // as on a pickup, but the orb stays where it hovers: its sound, its frame and its screen effects for the 5 s, then its fading (galleryFrame)
                val type = item.power
                s.powerUp = type; s.powerUpTime = 0.0
                onPowerUp(type)
            }
            item.id == "follow" -> if (gFlee == null) {
                // as on a catch: it slides apart and together, then the lens kicks and it scurries off away from the camera, round the trunks, and comes back
                val c = camera
                gFlee = Gallery.fleePath(sim.trees, gFx, gFz, gFx - c.ex, gFz - c.ez)
                gFleeT = 0.0; gFleeKicked = false
                s.foCaughtT = 0.0; gBurstT = 0.0
                buzz(40, 30, 60)
            }
            item.id.startsWith("relic") -> { audio.cue(Cue.SECRET); buzz(30, 50, 30) }
            item.id == "gate" -> { audio.cue(Cue.RING); buzz(30, 40, 30) }
            item.id == "daygate" || item.id == "hole" -> { audio.cue(Cue.GHOST); buzz(40, 30, 60) }
        }
    }

    /** What is in the world while the viewer shows one element: only that element and, round it, no trunk within [GALLERY_CLEAR] m (the camera turns there). */
    private fun galleryScene(trees: List<Tree>): List<Tree> {
        val item = Gallery.item ?: return trees
        if (item.id != "forest" && item.id != "follow") {
            secrets = secrets.filter { hypot(it.x - gFx, it.z - gFz) < 1.0 }
            gates = gates.filter { hypot(it.x - gFx, it.z - gFz) < 1.0 }
            dayGates = dayGates.filter { hypot(it.x - gFx, it.z - gFz) < 1.0 }
        }
        // the forest stays round every element; only a small clearing round it (see galleryClearing) and, as the camera turns, what would stand in
        // the picture (galleryView) are taken away, as the GameStudio game view does
        val r = galleryClearing(item)
        val kept = if (r > 0.0) trees.filter { hypot(it.x - gFx, it.z - gFz) > r } else trees
        val one = gSingle
        gBase = if (one != null) kept + one else kept
        gViewIds = null
        return gBase
    }

    /** The clearing round the element (m): the trees nearer stand in its way (as in the GameStudio game view: a small one round an orb). */
    private fun galleryClearing(item: GalleryItem): Double = when {
        item.id == "forest" -> 0.0
        item.id == "follow" -> GALLERY_FOLLOW_CLEAR
        item.power != null -> 4.0
        item.id == "oak" || item.id == "pine" || item.id == "ancient" -> GALLERY_CLEAR
        item.id == "hole" -> 12.0
        item.id == "gate" || item.id == "daygate" -> 8.0
        else -> 7.0   // the relics
    }

    private var gBase: List<Tree> = emptyList()
    private var gViewIds: Set<String>? = null
    private var gViewTick = 0

    /**
     * Nothing hangs into the picture: every few frames the trees whose trunk or crown would stand by the camera or between it and the element are
     * left out (the crown's real reach, by the species), the rest of the forest stays. The renderer picks the new list up by worldVersion.
     */
    private fun galleryView(item: GalleryItem) {
        if (++gViewTick % 6 != 0 && gViewIds != null) return
        val c = camera
        val vx = gFx - c.ex; val vz = gFz - c.ez; val len2 = vx * vx + vz * vz
        val highEye = c.ey - groundHeight(c.ex, c.ez) > 6.0
        val keep = ArrayList<Tree>(gBase.size)
        for (t in gBase) {
            if (t === gSingle || t === gFlee?.round) { keep += t; continue }   // (the trunk the Follow orb is running round stays on show)
            val species = min(2, floor(hash(floor(t.x).toInt(), floor(t.z).toInt(), 200) * 3).toInt())
            // what of it can be in the way: a camera down by the ground (an orb, a gate) sees under the broad crowns, so there it is the trunk (and a
            // pine's low branches); a camera up among the crowns (a whole tree, the forest from above) has every crown in its way
            val reach = if (highEye || species == 1) 1.0 + t.scale * when (species) { 1 -> 5.5; 2 -> 11.5; else -> 10.0 } else 1.2 + 0.45 * t.scale
            if (hypot(t.x - c.ex, t.z - c.ez) < reach + 2.0) continue                  // by the camera (a crown over it would hang into the picture)
            if (len2 > 1e-6) {
                val u = ((t.x - c.ex) * vx + (t.z - c.ez) * vz) / len2
                if (u in 0.0..1.15) {
                    val uc = min(u, 1.0)
                    val d = hypot(c.ex + vx * uc - t.x, c.ez + vz * uc - t.z)
                    if (d < reach + uc * sqrt(len2) * 0.38) continue                     // between the camera and the element, to the edges of the picture
                }
            }
            keep += t
        }
        val ids = keep.mapTo(HashSet()) { it.id }
        if (ids != gViewIds) { gViewIds = ids; sim.trees = keep; worldVersion++ }
    }

    private fun galleryFrame(raw: Double) {
        val s = sim
        val item = Gallery.item ?: return
        s.elapsed += raw; s.phaseTime += raw
        rebuildWorldIfNeeded()
        // the Follow orb: it hovers in place; after a tap the catch glitch, the lens kick, the run-off round the trunks and the way back
        val flee = gFlee
        if (flee != null) {
            gFleeT += raw
            if (s.foCaughtT >= 0.0) { s.foCaughtT += raw; if (s.foCaughtT >= FOLLOW_CATCH_FX) s.foCaughtT = -1.0 }
            if (!gFleeKicked && flee.kicked(gFleeT)) { gFleeKicked = true; s.foKick = 0.0; gBurstT = 0.0; audio.cue(Cue.ORB) }
            if (!flee.at(gFleeT, gTmp)) { gFlee = null; s.foCaughtT = -1.0 }
            s.fox = gTmp[0]; s.foz = gTmp[1]
        }
        if (s.foKick >= 0) { s.foKick += raw; if (s.foKick >= GATE_KICK_TIME) s.foKick = -1.0 }
        // a tapped power-up runs its time (its screen effects, the Shockwave's rings with their sound) and then fades, as in a run
        if (s.powerUp != null) {
            s.powerUpTime += raw
            val ring = if (s.powerUp == PowerUpType.SHOCKWAVE) min(SHOCKWAVE_RINGS - 1, floor(s.powerUpTime / SHOCKWAVE_GAP).toInt()) else -1
            if (ring > lastRing && ring > 0) audio.cue(Cue.RING)
            lastRing = ring
            if (s.powerUpTime >= POWERUP_DURATION) { s.powerUp = null; s.powerUpTime = 0.0; lastRing = -1; onPowerUpEnd() }
        }
        // ...and on the trees round it, as in a run: the Shockwave's rings shove the trunks ahead of it (away from the camera) into the depth, the Ghost
        // turns the forest see-through. The trees the wave took come back once it is over (a tap shows it again).
        if (s.powerUp == PowerUpType.SHOCKWAVE) sweepShockwave(s)
        else if (s.cleared.isNotEmpty() && s.clearedAt.values.all { s.elapsed - it > SHOCKWAVE_DISSOLVE }) { s.cleared.clear(); s.clearedAt.clear() }
        val ghostTarget = if (s.powerUp == PowerUpType.GHOST) smootherstep(POWERUP_DURATION - s.powerUpTime, 0.0, 1.6) else 0.0
        ghostK += (ghostTarget - ghostK) * min(1.0, raw * (if (ghostTarget > ghostK) 7.0 else 5.0))
        if (ghostK < .01) ghostK = 0.0
        // the camera: round the element, never under the ground; the lamp is the camera's own
        val c = camera
        val gy = groundHeight(gFx, gFz)
        val ty = gy + item.lookY
        val hd = gDist * cos(gPitch)
        c.tx = gFx; c.tz = gFz; c.ty = ty
        c.ex = gFx + sin(gYaw) * hd; c.ez = gFz + cos(gYaw) * hd
        c.ey = max(groundHeight(c.ex, c.ez) + 0.6, ty + gDist * sin(gPitch))
        c.rotX = 0.0; c.rotY = 0.0; c.rotZ = 0.0
        s.heading = atan2(-(c.tx - c.ex), -(c.tz - c.ez))
        galleryView(item)
        // the lamp where a runner would stand looking at it (6 m from the element, towards the camera, at head height), not on the camera: as the
        // GameStudio game view lights it (a lamp on the camera washed the ground in front of it out to white)
        val lx = c.ex - gFx; val lz = c.ez - gFz; val ll = hypot(lx, lz).takeIf { it > 1e-6 } ?: 1.0
        lampX = gFx + lx / ll * 6.0; lampZ = gFz + lz / ll * 6.0; lampY = groundHeight(lampX, lampZ) + 1.7; lampIntensity = 65.0
        Gallery.fogPush = max(0.0, gDist - 8.0).toFloat()
        lean = 0.0; menuLook = 0.0; redMix = 0.0; dieRef = 0.0
        audio.setMode(settings.sound, settings.music, true)
        // the Follow orb has its drone from the start (as in a run): by the distance and the side it is on, with the surge at a tap
        var lv = 0f; var pan = 0f
        if (gFollow) {
            val dx = s.fox - c.ex; val dz = s.foz - c.ez
            val g = hypot(dx, dz) * GALLERY_EAR   // the viewer's camera is farther than a runner is: the distance is scaled so the drone is clearly heard
            if (gBurstT >= 0) { gBurstT += raw; if (gBurstT > 0.4) gBurstT = -1.0 }
            val burst = if (gBurstT >= 0) OrbDrone.burst(gBurstT) else 0.0
            lv = OrbDrone.level(g, 0.0, burst)
            pan = OrbDrone.pan(dx * cos(s.heading) - dz * sin(s.heading), g)
        }
        audio.setOrb(lv, pan)
        publish(force = false)
    }

    // ---- camera and lamp -------------------------------------------------------------------

    private fun updateCamera(raw: Double) {
        val s = sim
        if (s.mode.pod) { raceCamera(raw); return }
        val t = s.elapsed
        val lying = s.phase == Phase.FALLING || s.phase == Phase.FALLEN
        val fall = if (lying) smoothstep(s.phaseTime, 0.0, 1.25) else 0.0
        val waking = if (s.phase == Phase.AWAKENING) 1 - smoothstep(s.phaseTime, 0.0, 1.15) else 0.0
        val bump = if (s.impact > 0) sin((1 - s.impact / IMPACT_DURATION) * PI) * s.impactSide else 0.0
        val leanAmount = lean
        val running = s.phase == Phase.RUNNING
        val steering = steeringNow
        val leanTarget = if (lying) sin(t * .13) * .035 else steering
        val bob = if (running) (sin(s.stride) * .5 + .5) * .03 else sin(t * .4) * .012
        val lateralStep = if (running) sin(s.stride * .5) * .09 else 0.0
        val stepX = cos(s.heading) * lateralStep
        val stepZ = -sin(s.heading) * lateralStep
        lean += (leanTarget - lean) * min(1.0, raw * (if (running) 15.0 else 2.0))
        val c = camera
        if (!lying) fallBackDone = false
        else if (!fallBackDone) { fallBack = fallBackDistance(s); fallBackDone = true }
        c.ex = s.x + fall * .45 + leanAmount * .3 + stepX + sin(s.heading) * fallBack * fall
        c.ey = groundHeight(s.x, s.z) + 1.6 - fall * 1.28 + bob
        c.ez = s.z + fall * .65 + stepZ + cos(s.heading) * fallBack * fall
        // With the Ghost orb he goes through the trunks, and so does his eye (the push out of the bark threw the view aside: "it bounces me off"); the push
        // comes back as the effect fades (ghostK), so there is no jump when it runs out. The same in a black hole and its exit flash (holeK, 4.1.8:
        // the push threw his view aside at every trunk he went through there, so it looked as if the trees bounced him off).
        val inHole = s.warp >= 0 || s.warpOut >= 0
        if (!lying && s.phase != Phase.MENU) keepEyeOutOfTrunks(c, s, if (s.powerUp == PowerUpType.GHOST || inHole) 0.0 else (1.0 - ghostK) * (1.0 - holeK))
        val canLook = s.phase == Phase.MENU || s.phase == Phase.FALLEN || s.pause != PauseState.NONE
        val lookTarget = if (canLook) steering * .5 else 0.0
        menuLook += (lookTarget - menuLook) * min(1.0, raw * (if (canLook) 1.4 else 6.0))
        // Day gate: the runner falls face first into the hole, the world switches at the middle, and he comes up out of the ground and stands.
        // The camera only pitches (down into the hole, then up at the new sky, then level): it never rolls and never swings round.
        val dive = if (s.dive >= 0) min(1.0, s.dive / DAYGATE_TIME) else -1.0
        val vh = s.heading + menuLook
        if (s.mode == GameMode.FOLLOW && running && !s.foIntro) {     // the glow only starts once the orb has rushed past
            var d = kotlin.math.atan2(-(s.fox - c.ex), -(s.foz - c.ez)) - vh
            while (d > PI) d -= 2 * PI
            while (d < -PI) d += 2 * PI
            orbBearing = d; orbGap = hypot(s.fox - s.x, s.foz - s.z); orbHintOn = true
        } else orbHintOn = false
        val tx = s.x - sin(vh) * 18 + stepX
        val tz = s.z - cos(vh) * 18 + stepZ
        c.tx = tx; c.tz = tz
        c.ty = groundHeight(s.x, s.z) * .6 + groundHeight(s.x - sin(vh) * 18, s.z - cos(vh) * 18) * .4 + 1.62 + fall * 3
        val warpW = warpEnvelope(s)
        if (dive >= 0) {
            val pitch = if (dive < .5) -1.3 * sin(PI / 2 * dive / .5)             // looking down into the hole
                        else 1.3 * (1 - smoothstep(dive, .5, 1.0))                   // the same view from the new world's side (pitch mirrored), then level
            c.ey -= 1.05 * sin(PI * dive)
            c.ty = c.ey + 18 * tan(pitch)
        }
        c.rotX = warpW * sin(t * 1.7) * .035 + bump * .085 + waking * sin(t * 5) * .045 + fall * .065 * sin(t * .32) +
            (if (running) sin(s.stride) * .006 else 0.0)
        c.rotY = -leanAmount * .06
        c.rotZ = warpW * (sin(t * 1.1) * .12 + sin(t * 2.7) * .04) - leanAmount * .065 + bump * .12 + fall * .72 +
            waking * sin(t * 4) * .03 + (if (running) sin(s.stride * .5) * .007 else sin(t * .4) * .008)

        val swayTarget = if (running) -steering * LAMP_SWAY else 0.0
        lampSway += (swayTarget - lampSway) * min(1.0, raw * 4)
        val stepSway = if (running) sin(s.stride) * LAMP_STEP_SWAY else 0.0
        val rx = cos(vh); val rz = -sin(vh)
        lampX = c.ex + rx * (lampSway + stepSway)
        lampY = c.ey + .35 + (if (running) (sin(s.stride) * .5 + .5) * .05 else 0.0)
        lampZ = c.ez + rz * (lampSway + stepSway)
        // Lying after a fall the lamp used to blink between 14 % and 3.5 % with no way between (two fast waves, a hard threshold). Now: the same range, slower waves
        // (3.4 and 7.1 rad/s instead of 5.7 and 13.2) through a smoothstep, then the factor itself is followed softly (~0.1 s), so waking up and the first light are soft too.
        val wave = .5 * (sin(t * 3.4) + sin(t * 7.1))
        val flicker = if (lying) .035 + .105 * smoothstep(wave, -.4, .7) else 1 - waking * .8
        lampK += (flicker - lampK) * min(1.0, raw * 10)
        lampIntensity = LAMP_INTENSITY * lampK
    }

    private var fallBack = 0.0; private var fallBackDone = false
    private var chaseY = 0.0; private var chaseSet = false   // the race camera's height (see raceCamera)
    private var caveDrop = 0.0
    private var chaseBoom = CameraView.CHASE.back; private var boomSet = false   // how far behind the orb the race camera is now (see chaseReach)
    /** How far behind the orb the race camera is now (m): the renderer pushes the fog out by it (GameRenderer.racePush). */
    val cameraBack: Double get() = chaseBoom
    /** The eye is in the orb (the Woodland view): my own orb and its halo are not drawn then. */
    val ownOrbHidden: Boolean get() = sim.mode.pod && chaseBoom < 1.2
    private val camTrees = ArrayList<Tree>(32)                        // the trunks near the boom, gathered once a frame

    /**
     * The chase camera's arm (1.3.1): how far behind the orb (m, at most CHASE_BACK) the eye may sit. A sweep from the orb back along the view:
     * the first place where a trunk (bark + CAM_CLEAR), the rock of a ridge or canyon wall, a tube's glass or the rising ground comes within
     * the camera's reach ends it, so the camera is never in or behind anything it could be stuck in. It comes in at once and goes out again
     * gently (see [raceCamera]). Never shorter than CHASE_MIN_BACK.
     */
    private fun chaseReach(s: Simulation, vh: Double, up: Double): Double {
        val r = s.race
        val bx = sin(vh); val bz = cos(vh)
        camTrees.clear()
        val back = settings.cameraView.back
        val gather = back + CAM_CLEAR + 5.0
        for (tree in s.trees) {
            if (s.cleared.contains(tree.id)) continue
            val dx = tree.x - s.x; val dz = tree.z - s.z
            if (dx * dx + dz * dz <= gather * gather) camTrees.add(tree)
        }
        var t = CHASE_STEP
        var free = back
        while (t <= back + 1e-6) {
            val px = s.x + bx * t; val pz = s.z + bz * t
            var blocked = false
            for (tree in camTrees) {
                val (ax, az) = tree.collisionRadii
                val need = (ax + az) * 0.5 - BODY_RADIUS + CAM_CLEAR
                val dx = px - tree.x; val dz = pz - tree.z
                if (dx * dx + dz * dz < need * need) { blocked = true; break }
            }
            if (!blocked && World.pushOut(px, pz, podY, CAM_CLEAR, r.inTube) != null) blocked = true   // (1.9.4: CAM_CLEAR, not +0.5: a pod hugging a wall is itself ~1 m from it, so every point of the arm used to count as blocked)
            if (!blocked) {
                // the line of the boom rises from the orb's eye height to the camera's: ground over it (a crest behind) ends it too
                val line = podY + 1.0 + (up - 1.0) * (t / back)
                if (World.surface(px, pz, r.inTube, podY) + CAM_GROUND > line) blocked = true
            }
            if (blocked) { free = t - CHASE_STEP; break }
            t += CHASE_STEP
        }
        return free.coerceAtLeast(0.0)   // (1.9.4: it may come all the way in, into the orb (not drawn then, see ownOrbHidden): an arm forced out to 1.8 m put the eye through a wall the pod was hugging)
    }

    /** The last resort when even the shortest arm ends in a trunk: the eye is pushed out of the bark's circle (plus CAM_CLEAR) of the trunks [camTrees] holds. */
    private fun eyeOutOfBoomTrees(c: CameraPose) {
        for (tree in camTrees) {
            val (ax, az) = tree.collisionRadii
            val need = (ax + az) * 0.5 - BODY_RADIUS + CAM_CLEAR
            val dx = c.ex - tree.x; val dz = c.ez - tree.z
            val d2 = dx * dx + dz * dz
            if (d2 >= need * need) continue
            val d = sqrt(d2)
            if (d < 1e-6) { c.ex += need; continue }
            c.ex = tree.x + dx / d * need; c.ez = tree.z + dz / d * need
        }
    }

    /**
     * The Race mode's eye: in the pod's cockpit, a metre over the smoothed ground, looking where the pod points (in a drift the world slides
     * sideways past). It banks with the steering, hums faster with the speed, kicks at a crash, and in the menu the drag looks round.
     */
    private fun raceCamera(raw: Double) {
        val s = sim; val r = s.race; val t = s.elapsed
        val c = camera
        // the pod's own height (over ramps, hills, water, in the air): on the ground a little smoothed (the small bumps), in the air as it flies
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val g = r.y
        if (!podYSet || r.air > 0) { podY = g; podYSet = true } else podY += (g - podY) * min(1.0, raw * 18.0)
        // a landing: the eye dips with it
        val sinceLand = t - r.landAt
        val land = if (sinceLand in 0.0..0.45) -sin(sinceLand / .45 * PI) * min(1.0, r.landV / 14.0) * .35 else 0.0
        // what the camera is in: a tunnel's dark, a tube under the water (the renderer darkens and tints by these)
        tunnelK += (max(World.inTunnel(s.x, s.z, r.y), max(com.weaveracer.game.sim.Cave.dark(s.x, s.z, r.y), com.weaveracer.game.sim.Arches.dark(s.x, s.z))) - tunnelK) * min(1.0, raw * 4.0)
        val wet = if (!r.inTube && World.underwater(s.x, podY + 1.05, s.z) != null) 1.0 else 0.0   // (2.2.0: the tube is dry inside)
        underwaterK += (wet - underwaterK) * min(1.0, raw * 6.0)
        val k = (r.speed / raceTop(s.difficulty)).coerceIn(0.0, 1.4)
        val hum = (sin(t * (19 + 14 * k)) * .006 + sin(t * (31 + 20 * k)) * .004) * (.3 + k) * 0.5
        val bump = if (s.impact > 0) sin((1 - s.impact / IMPACT_DURATION) * PI) * s.impactSide else 0.0
        val running = s.phase == Phase.RUNNING
        val steering = steeringNow
        lean += ((if (running) steering else 0.0) - lean) * min(1.0, raw * (if (running) 15.0 else 2.0))   // (1.6.0: as quick as the runner's, it was 5)
        val canLook = s.phase == Phase.MENU || s.phase == Phase.FALLEN || s.pause != PauseState.NONE
        menuLook += ((if (canLook) steering * .5 else 0.0) - menuLook) * min(1.0, raw * (if (canLook) 1.4 else 6.0))
        val vh = s.heading + menuLook
        // The chase camera (1.2.0): behind the pod and above it, so the player's own orb and the others are in view. It keeps out of the trunks
        // and under the crowns: the height is capped by the underside of every crown it is under (blended in over CROWN_FADE m, so nothing jumps;
        // coming down is at once, going up eases), and never below the ground.
        val view = settings.cameraView
        r.exitRoll *= kotlin.math.exp(-1.8 * raw)
        val side = -kotlin.math.sin(r.exitRoll)
        c.upX = kotlin.math.cos(s.heading) * side; c.upY = kotlin.math.cos(r.exitRoll); c.upZ = -kotlin.math.sin(s.heading) * side
        val held = r.tubeLake
        val pipe = if (r.tubeOn && held != null) held to r.tubeU else null
        if (pipe != null) { tubeCamera(c, s, r, pipe.first, r.tubeU, raw, hum, lean); return }
        val up = if (r.inTube) min(view.up, CHASE_UP_TUBE) else view.up
        val arm = chaseReach(s, vh, up)
        // the arm comes in at once (the eye is never in a trunk or rock) and goes out again over about half a second
        if (!boomSet || arm < chaseBoom) { chaseBoom = arm; boomSet = true } else chaseBoom += (arm - chaseBoom) * min(1.0, raw * 2.5)
        c.ex = s.x + sin(vh) * chaseBoom; c.ez = s.z + cos(vh) * chaseBoom
        // The eye is never in rock or beyond a wall (1.9.4): if the arm still ends inside one (the sweep looks at points every CHASE_STEP, the view may
        // swing as the pod slides along the wall), it is shortened until the eye is free. The pod itself is always at least its radius from a wall.
        var guard = 0
        while (chaseBoom > 0.0 && guard++ < 8 && World.pushOut(c.ex, c.ez, podY, CAM_CLEAR, r.inTube) != null) {
            chaseBoom = if (chaseBoom < 0.1) 0.0 else chaseBoom * 0.5
            c.ex = s.x + sin(vh) * chaseBoom; c.ez = s.z + cos(vh) * chaseBoom
        }
        if (chaseBoom <= CHASE_MIN_BACK + 1e-6) eyeOutOfBoomTrees(c)
        var cap = podY + up
        for (tree in s.trees) {
            val dx = c.ex - tree.x; val dz = c.ez - tree.z
            val reach = CROWN_REACH * tree.scale
            val d2 = dx * dx + dz * dz
            if (d2 > (reach + CROWN_FADE) * (reach + CROWN_FADE)) continue
            val under = groundHeight(tree.x, tree.z) + CROWN_UNDER * tree.scale - CROWN_MARGIN
            val w = ((reach + CROWN_FADE - sqrt(d2)) / CROWN_FADE).coerceIn(0.0, 1.0)
            val limit = cap + (under - cap) * w
            if (limit < cap) cap = limit
        }
        val floorY = World.surface(c.ex, c.ez, r.inTube, podY) + CHASE_GROUND
        val goal = max(cap, max(podY + CHASE_MIN_UP, floorY))
        if (!chaseSet || goal < chaseY) { chaseY = goal; chaseSet = true } else chaseY += (goal - chaseY) * min(1.0, raw * 3.0)
        c.ey = max(chaseY, floorY) + hum + land
        // never inside a cave's wall: the camera comes in towards the orb until it is free
        for (k in 0 until 8) {
            val (cs, cl) = com.weaveracer.game.sim.Cave.local(c.ex, c.ez) ?: break
            val g = com.weaveracer.game.sim.groundHeight(c.ex, c.ez)
            if (!com.weaveracer.game.sim.Cave.hill.blocked(cs, cl, podY - g, 0.5, 0.4)) break
            c.ex += (s.x - c.ex) * 0.3; c.ez += (s.z - c.ez) * 0.3
        }
        com.weaveracer.game.sim.Cave.local(c.ex, c.ez)?.let { (cs, cl) ->   // under the rock the camera stays below the roof
            val g = com.weaveracer.game.sim.groundHeight(c.ex, c.ez)
            c.ey = min(c.ey, g + com.weaveracer.game.sim.Cave.hill.headLimit(cs, cl, podY - g, 0.5))
        }
        // already low before the mouth (the roof halfway to the orb counts too), and it rises back gently
        var drop = 0.0
        com.weaveracer.game.sim.Cave.local((c.ex + s.x) / 2, (c.ez + s.z) / 2)?.let { (cs, cl) ->
            val g = com.weaveracer.game.sim.groundHeight((c.ex + s.x) / 2, (c.ez + s.z) / 2)
            drop = max(0.0, c.ey - (g + com.weaveracer.game.sim.Cave.hill.headLimit(cs, cl, podY - g, 0.5)))
        }
        caveDrop = max(drop, caveDrop * max(0.0, 1.0 - raw * 3.0))
        c.ey -= caveDrop
        c.ey = min(c.ey, com.weaveracer.game.sim.Bridges.ceiling(c.ex, c.ez, podY) + 0.7)   // under a bridge it stays below the arch
        World.tubeEye(s.x, s.z, r.inTube, c.ex, c.ey, c.ez).let { (x, y, z) -> c.ex = x; c.ey = y; c.ez = z }
        c.tx = s.x - sin(vh) * 18; c.tz = s.z - cos(vh) * 18
        // the view tilts with the ground ahead (up a hill, down into a dip) and with the flight (nose up off a ramp, down to the landing)
        val ahead = World.surface(c.tx, c.tz, r.inTube, podY) - World.surface(s.x, s.z, r.inTube, podY)
        val pitchGoal = if (r.air > 0) (r.vy / max(8.0, r.speed)) * 18 * .55 else ahead * .6
        lookPitch += (pitchGoal.coerceIn(-9.0, 9.0) - lookPitch) * min(1.0, raw * 4.0)
        c.ty = podY + view.look + lookPitch   // (it looks down a little: the orb is in the lower middle of the picture, the way ahead above it)
        c.rotX = bump * .09 + hum * 1.5
        c.rotY = -lean * .06
        c.rotZ = -lean * .065 + bump * .14   // (1.6.0: the runner's lean; it rolled twice as much in a drift)
        lampX = s.x + fx * .6; lampY = podY + 1.25; lampZ = s.z + fz * .6   // (the lamp stays with the orb, not with the camera behind it)
        lampK += (1.0 - lampK) * min(1.0, raw * 10)
        lampIntensity = LAMP_INTENSITY * lampK
    }

    /**
     * (2.2.0) The eye in a lake's glass tube, where the pod rolls round: behind the pod on the same circle, a little in from the glass, looking
     * along the pipe, with its up towards the axis, so the picture turns with the pod going up the wall and over the roof.
     */
    private fun tubeCamera(c: CameraPose, s: Simulation, r: RaceState, k: Lake, u: Double, raw: Double, hum: Double, lean: Double) {
        val dir = r.tubeDir
        tubeCamTh += Tube.wrap(r.tubeTh - tubeCamTh) * min(1.0, raw * 14.0)
        val th = tubeCamTh
        val back = TUBE_CAM_BACK; val inward = TUBE_CAM_IN
        // inward (towards the axis) at this angle: to the right of the way by -sin th (as the pilot's right is (-dz, dx) * dir), up by cos th
        val mid = World.tubeFrame(k, u)[0]; val at = Tube.centre(k, u, th, dir)
        val nxx = (mid[0] - at[0]) / TUBE_RIDE; val nzz = (mid[2] - at[1]) / TUBE_RIDE; val ny = (mid[1] - at[2]) / TUBE_RIDE
        val e = Tube.centre(k, u - dir * back, th, dir)
        c.ex = e[0] + nxx * inward; c.ez = e[1] + nzz * inward; c.ey = e[2] + ny * inward + hum
        val a = Tube.centre(k, u + dir * 16.0, th, dir)
        c.tx = a[0] + nxx * .8; c.tz = a[1] + nzz * .8; c.ty = a[2] + ny * .8
        c.upX = nxx; c.upY = ny; c.upZ = nzz
        c.rotX = hum * 1.5; c.rotY = -lean * .04; c.rotZ = -lean * .04
        podY = r.y; podYSet = true; chaseBoom = back; boomSet = true; chaseY = c.ey; chaseSet = true; lookPitch = 0.0
        lampX = s.x; lampY = r.y + Tube.LIFT; lampZ = s.z
        lampK += (1.0 - lampK) * min(1.0, raw * 10)
        lampIntensity = LAMP_INTENSITY * lampK
    }

    /** The Race mode's moments: the countdown's beeps, the go, a lap, a boost, the finish (and its record), the pod's sound. */
    private fun raceEvents() {
        val s = sim; val r = s.race
        if (!s.mode.pod) { audio.setPod(0.0, false); return }
        if (s.phase == Phase.AWAKENING || s.phase == Phase.MENU) { lastCount = -1; lastLapN = 0; lastTurbo = 0.0; raceDone = false }
        if (s.phase == Phase.RUNNING) {
            val count = if (r.countdown > 0) ceil(r.countdown).toInt() else 0
            if (count != lastCount) {
                if (count > 0) { audio.cue(Cue.RING); buzz(20) } else if (lastCount > 0) { audio.cue(Cue.GHOST); buzz(60) }
                lastCount = count
            }
            if (r.lap > lastLapN && !r.finished) { audio.cue(Cue.SECRET); buzz(30, 40, 30) }
            lastLapN = r.lap
            if (r.turbo > lastTurbo + .5) { audio.cue(Cue.ORB); buzz(35, 30, 60) }
            lastTurbo = r.turbo
            // the open world: through a waterfall (a splash), and a landing (the harder, the longer the buzz)
            if (r.splash > .85 && lastSplash <= 0.0) { audio.cue(Cue.GHOST); buzz(25, 20, 25) }
            lastSplash = r.splash
            if (r.landAt != lastLand) { lastLand = r.landAt; if (r.landV > 6) buzz((15 + r.landV * 3).toLong().coerceAtMost(90)) }
            if (r.finished && !raceDone) {
                raceDone = true
                audio.play(Sting.END); buzz(50, 40, 80, 40, 120)
                val total = r.finishTime; val lap = r.bestLap
                raceRecordTime = if (raceRecordTime < 0) total else minOf(raceRecordTime, total)
                if (lap > 0) raceRecordLap = if (raceRecordLap < 0) lap else minOf(raceRecordLap, lap)
                scope.launch { repo.recordRace((total * 1000).toInt(), (lap * 1000).toInt()) }
            }
        }
        val on = settings.sound && (s.phase == Phase.AWAKENING || s.phase == Phase.RUNNING) && s.pause == PauseState.NONE
        audio.setPod(r.speed / raceTop(s.difficulty), on)
    }

    /**
     * The runner may touch a trunk (his body is 0.16 m wide), but his eye sways 0.09 m with the stride and leans up to 0.3 m with the steering: beside
     * a trunk it ended up inside it, the near plane (0.1 m) cut it open and the view flickered. The eye is pushed out of the trunk's ellipse to
     * [EYE_TRUNK_CLEAR] from the bark, on the same ellipse the body uses (so it is a few centimetres at most and moves as smoothly as he does).
     */
    private fun keepEyeOutOfTrunks(c: CameraPose, s: Simulation, weight: Double = 1.0) {
        if (weight <= 0.0) return
        for (tree in s.trees) {
            val dx = c.ex - tree.x; val dz = c.ez - tree.z
            if (dx * dx + dz * dz > 16.0) continue
            if (s.cleared.contains(tree.id)) continue
            val (cx, cz) = tree.collisionRadii
            val rx = cx - BODY_RADIUS + EYE_TRUNK_CLEAR; val rz = cz - BODY_RADIUS + EYE_TRUNK_CLEAR
            val nx = dx / rx; val nz = dz / rz
            val len = hypot(nx, nz)
            if (len < 1.0 && len > 1e-6) { c.ex += (tree.x + dx / len - c.ex) * weight; c.ez += (tree.z + dz / len - c.ez) * weight }
        }
    }

    /**
     * The final hit: the fall is the original one, only shifted straight back (opposite to the heading), eased in together with it, so the eye
     * never gets into a trunk. The distance is worked out once when the fall starts (the runner stands still then), so nothing jumps about:
     * the least that keeps the whole path of the fall clear of every nearby trunk.
     */
    private fun fallBackDistance(s: Simulation): Double {
        val bx = sin(s.heading); val bz = cos(s.heading)
        var back = 0.0
        while (back < 2.5) {
            var clear = true
            loop@ for (tree in s.trees) {
                if (s.cleared.contains(tree.id)) continue
                if (hypot(tree.x - s.x, tree.z - s.z) > 5.0) continue
                val (cx, cz) = tree.collisionRadii
                val rx = cx + FALL_CLEAR; val rz = cz + FALL_CLEAR
                for (k in 0..10) {
                    val f = k / 10.0
                    val nx = (s.x + f * .45 + bx * back * f - tree.x) / rx
                    val nz = (s.z + f * .65 + bz * back * f - tree.z) / rz
                    if (nx * nx + nz * nz < 1.0) { clear = false; break@loop }
                }
            }
            if (clear) return back
            back += .05
        }
        return back
    }

    // ---- publishing to Compose --------------------------------------------------------------

    private fun publish(force: Boolean) {
        val now = System.nanoTime()
        if (!force && now - lastPublishNs < 90_000_000L) return
        lastPublishNs = now
        val s = sim
        if (leavingPower != null && now > leavingUntilNs) leavingPower = null
        val menuPhase = s.phase == Phase.MENU || s.phase == Phase.FALLEN
        val pauseUi = when (s.pause) {
            PauseState.NONE, PauseState.RESUMING -> PauseState.NONE
            PauseState.EXITING -> PauseState.EXITING
            else -> PauseState.PAUSED
        }
        val next = UiState(
            phase = s.phase,
            pause = pauseUi,
            hits = if (s.mode.pod) 0 else s.hits,   // (Race: a crash only costs speed, the pause button's outline stays clear)
            distance = floor(s.distance).toInt(),
            power = activePower,
            leavingPower = leavingPower,
            secretCount = if (s.mode == GameMode.FREEROAM) secretCount else null,
            catchCount = if (s.mode == GameMode.FOLLOW) s.catches else null,
            totalCatches = uiTotalCatches,
            bestSecrets = uiBestSecrets,
            settings = settings.copy(best = uiBest, last = uiLast),
            warp = warpEnvelope(s).toFloat(),
            warpFlash = if (s.warpOut >= 0) (1 - s.warpOut / WARP_EXIT_TIME).toFloat().coerceIn(0f, 1f) else 0f,
            ready = true,
            gallery = Gallery.item?.id,
            race = if (!s.mode.pod) null else s.race.let { r ->
                RaceHud(
                    countdown = if (r.countdown <= 0) 0 else if (s.phase == Phase.AWAKENING) RACE_COUNTDOWN.toInt() else ceil(r.countdown).toInt(),
                    time = if (r.finished) r.finishTime else r.time,
                    lap = min(RACE_LAPS, r.lap + 1), lastLap = r.lastLap, bestLap = r.bestLap,
                    kmh = (r.speed * 3.6).roundToInt(), turbo = r.turbo > 0,
                    finished = r.finished, finishTime = r.finishTime,
                    recordTime = raceRecordTime, recordLap = raceRecordLap, crashes = r.crashes,
                    board = standings(s, net?.me?.name?.let { "$it (you)" } ?: "You", myOrbColour).also { b -> myPlace = b.firstOrNull { it.me }?.place ?: 1 },
                    place = myPlace, net = netRace, ride = s.mode == GameMode.RIDE,
                )
            },
        )
        if (next != published || menuPhase) { published = next; _ui.value = next }
    }

    companion object {
        const val FOREST_POLLEN_COUNT = 24
        /** How far outside a trunk's collision footprint the eye stays during the fall after the final hit (m). */
        const val FALL_CLEAR = .45
        const val BODY_RADIUS = .16        // the runner's body radius used for trunk contact (see Simulation.kt)
        // (1.9.2: the camera's distance and height are the setting's CameraView: Woodland 0 / 1.6, close 2.6 / 2.1, far 6.5 / 3.3)
        const val CHASE_UP_TUBE = 3.2      // (lower in a glass tube under a lake; 2.1.0: the tube is twice as wide)
        const val TUBE_CAM_BACK = 8.0      // (2.2.0) behind the pod in the rolling tube (m)
        const val TUBE_CAM_IN = 2.6        // and this far in from its circle, towards the axis
        const val CHASE_MIN_UP = 1.5       // never lower than this over the orb's ground, so the orb stays in view
        const val CHASE_GROUND = 1.0       // nor lower than this over the ground under the camera itself
        const val CHASE_MIN_BACK = 1.8     // the arm is never shorter than this (m): the orb stays in view, the eye never in it
        const val CHASE_STEP = 0.4         // the arm's sweep looks every this many metres
        const val CAM_CLEAR = 0.6          // the camera keeps this far from the bark of a trunk (m), more than the near plane and the sway
        const val CAM_GROUND = 0.6         // and this far over the ground behind it
        const val CROWN_UNDER = 6.0        // the underside of a crown over its tree's ground, at scale 1 (the lowest is the pine's, about 7.4 x scale; the oak's is higher)
        const val CROWN_MARGIN = .6        // the camera stays this far under it (m)
        const val CROWN_REACH = 4.6        // how far from the trunk a crown reaches at scale 1 (m)
        const val CROWN_FADE = 3.0         // over this many metres the limit blends in
        const val EYE_TRUNK_CLEAR = .22    // the least distance of the eye from the bark: more than the near plane (0.1 m) and the stride's sway
    }
}

private const val GALLERY_FOLLOW_CLEAR = 6.5   // no trunk this near the hovering Follow orb (the camera turns round it at ~5 m)
private const val GALLERY_EAR = 0.6         // the viewer's camera is farther from the orb than a runner is: the drone hears it this much nearer
private const val GALLERY_CLEAR = 18.0      // no trunk this near the element on show (m)

/** Single player: this many computer pods race against you. */
private const val AI_RIVALS = 3
private const val LAMP_INTENSITY = 53.0   // the headlamp (was 65: about a fifth dimmer)
private const val LAMP_SWAY = .40          // how far it swings sideways with the steering (m; was .55)
private const val LAMP_STEP_SWAY = .06     // and with each stride (m; was .09)
