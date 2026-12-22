/*
 * Weave Racer - data/SettingsRepo.kt
 * Settings and records kept in the DataStore: options, developer tuning sliders, best scores, the total of catches.
 */
package com.weaveracer.game.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.weaveracer.game.sim.CameraView
import com.weaveracer.game.world.CourseCatalog
import com.weaveracer.game.sim.ChristmasMode
import com.weaveracer.game.sim.Difficulty
import com.weaveracer.game.gl.FX_MAX
import com.weaveracer.game.gl.FX_NEUTRAL
import com.weaveracer.game.gl.FxTuning
import com.weaveracer.game.gl.Quality
import com.weaveracer.game.sim.ForestMood
import com.weaveracer.game.sim.GameMode
import com.weaveracer.game.sim.pod
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.math.max
import kotlin.math.min

/** A stored fine-tune value: unset means Medium, and nothing (also an older, higher saved value) goes above High (1.5x). */
private fun fxIn(v: Float?): Float = min(v ?: FX_NEUTRAL, FX_MAX)

/** The built-in occurrence of the day gates, in percent (like every other rate: 100 = as designed). */
const val DEFAULT_DAY_GATES = 100f
/** The forest's density as it comes (1.8.0): 21 % of the forest as built; the developer slider goes from 0 to 100. */
const val DEFAULT_TREES = 21f

/**
 * Developer tab: how often each thing occurs, in percent of the built-in rate (100 = as designed, 0 = never), and the Follow orb's colour
 * ([followColour]: where it is on the colour scale, 0..100 %, see ui.OrbColour; 0 = its own red).
 */
data class DevTuning(
    val freezer: Float = 100f,
    val ghost: Float = 100f,
    val shockwave: Float = 100f,
    val boost: Float = 100f,
    val dayGates: Float = DEFAULT_DAY_GATES,
    val surviveGates: Float = 100f,
    val blackHoles: Float = 100f,
    val secrets: Float = 100f,
    /** Tree occurrence as a share of the forest as built (100 = as it is, 0 = no trees). */
    val trees: Float = DEFAULT_TREES,
    val followColour: Float = 0f,
)

data class Settings(
    /** The game's sound effects (stings, cues, the orb's drone). The key stays "sound": the one switch of before 4.0.8. */
    val sound: Boolean = true,
    /** The forest music (the loops); off, the sound effects go on (4.0.8). */
    val music: Boolean = true,
    val haptics: Boolean = true,
    /** The wind in the treetops (a vertex-shader sway). Off saves a little GPU time; hardly seen while running. */
    val treeSway: Boolean = true,
    /** The run log (a diary of every run, for tuning): off unless it is switched on in the developer settings. */
    val runLog: Boolean = false,
    val touch: Boolean = false,
    val anyOrientation: Boolean = false,
    val difficulty: Difficulty = Difficulty.EASY,
    val mode: GameMode = GameMode.RACE,
    val mood: ForestMood = ForestMood.MANUAL,
    val christmas: ChristmasMode = ChristmasMode.AUTO,
    /** Time of day for the manual mode: 0 night, .25 dawn, .5 day, .75 dusk, 1 night. */
    val timeOfDay: Float = .42f,   // (3.0.0: a bright morning; every course shows its own land and sky)
    /** Always the full effect set; the renderer steps down by itself on a device that cannot run it. */
    val quality: Quality = Quality.HIGH,
    val fx: FxTuning = FxTuning(),
    val dev: DevTuning = DevTuning(),
    val best: Int = 0,
    val last: Int = 0,
    /** The most relics found in a single run (the found relics themselves reset every run). */
    val bestSecrets: Int = 0,
    /** Follow mode: every catch of the orb (with the Boost orb), over all runs. */
    val totalCatches: Int = 0,
    /** Race: the fastest race and the fastest lap of every course (ms, by the course's id; none: not there), and the last race's time. */
    val raceBest: Map<String, Int> = emptyMap(),
    val raceBestLap: Map<String, Int> = emptyMap(),
    val raceLastMs: Int = 0,
    /** The colour of my orb: 0 until 5 (ui.OrbChoice; 0 = the Follow orb's red). Sent to the others in a race with friends. */
    val orbColour: Int = 0,
    /** The race camera: the wide one behind the orb (the default), the orb just ahead of the eye, or Woodland's own eye in the orb. */
    val cameraView: CameraView = CameraView.CHASE,
)

private val Context.store by preferencesDataStore("forest")

class SettingsRepo(private val context: Context) {
    private object K {
        val sound = booleanPreferencesKey("sound")
        val music = booleanPreferencesKey("music")
        val haptics = booleanPreferencesKey("haptics")
        val treeSway = booleanPreferencesKey("treeSway")
        val runLog = booleanPreferencesKey("run_log")
        val touch = booleanPreferencesKey("touch")
        val orient = booleanPreferencesKey("any_orientation")
        val difficulty = stringPreferencesKey("difficulty")
        val mode = stringPreferencesKey("mode")
        val mood = stringPreferencesKey("mood")
        val christmas = stringPreferencesKey("christmas")
        val tod = floatPreferencesKey("time_of_day")
        val best = intPreferencesKey("best")
        val last = intPreferencesKey("last")
        val bestSecrets = intPreferencesKey("best_secrets")
        val totalCatches = intPreferencesKey("total_catches")
        fun raceBest(course: String) = intPreferencesKey("race3_best_$course")   // (every course its own records; those from before 3.0 were of other courses)
        fun raceLap(course: String) = intPreferencesKey("race3_lap_$course")
        val raceLast = intPreferencesKey("race_last_ms")
        val orbColour = intPreferencesKey("orb_colour")
        val cameraView = stringPreferencesKey("camera_view")
    }

    private fun fxKey(name: String) = floatPreferencesKey("fx_$name")
    /** "dev2_": every rate stored before (under "dev_") is dropped, so each one starts again from its default (100 %). */
    private fun devKey(name: String) = floatPreferencesKey("dev2_$name")

    private inline fun <reified E : Enum<E>> Preferences.enumOf(
        key: Preferences.Key<String>, default: E,
    ): E = this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    val flow: Flow<Settings> = context.store.data.map { p ->
        Settings(
            sound = p[K.sound] ?: true,
            music = p[K.music] ?: true,
            haptics = p[K.haptics] ?: true,
            treeSway = p[K.treeSway] ?: true,
            runLog = p[K.runLog] ?: false,
            touch = p[K.touch] ?: false,
            anyOrientation = p[K.orient] ?: false,
            difficulty = p.enumOf(K.difficulty, Difficulty.EASY),
            mode = GameMode.RACE,   // (2.7.2: no free ride for now)
            // Older installs stored NIGHT / DAY / AUTO: NIGHT and DAY become a fixed time of day.
            mood = if (p[K.mood] == "AUTO") ForestMood.AUTO else ForestMood.MANUAL,
            christmas = p.enumOf(K.christmas, ChristmasMode.AUTO),
            timeOfDay = p[K.tod] ?: when (p[K.mood]) { "DAY" -> .5f; "NIGHT" -> 0f; else -> .42f },
            fx = FxTuning(
                bloom = fxIn(p[fxKey("bloom")]), tone = fxIn(p[fxKey("tone")]), shadows = fxIn(p[fxKey("shadows")]),
                ao = 0f, sharp = 0f, shafts = fxIn(p[fxKey("shafts")]), dof = fxIn(p[fxKey("dof")]), motion = fxIn(p[fxKey("motion")]),
            ),
            dev = DevTuning(
                freezer = p[devKey("freezer")] ?: 100f, ghost = p[devKey("ghost")] ?: 100f,
                shockwave = p[devKey("shockwave")] ?: 100f, boost = p[devKey("boost")] ?: 100f, dayGates = p[devKey("daygates")] ?: DEFAULT_DAY_GATES, surviveGates = p[devKey("survivegates")] ?: 100f,
                blackHoles = p[devKey("blackholes")] ?: 100f, secrets = p[devKey("secrets")] ?: 100f,
                trees = (p[devKey("trees")] ?: DEFAULT_TREES).coerceIn(0f, 100f),
                followColour = (p[devKey("followcolour")] ?: 0f).coerceIn(0f, 100f),
            ),
            best = p[K.best] ?: 0,
            last = p[K.last] ?: 0,
            bestSecrets = p[K.bestSecrets] ?: 0,
            totalCatches = p[K.totalCatches] ?: 0,
            raceBest = CourseCatalog.specs.mapNotNull { c -> p[K.raceBest(c.id)]?.let { c.id to it } }.toMap(), raceBestLap = CourseCatalog.specs.mapNotNull { c -> p[K.raceLap(c.id)]?.let { c.id to it } }.toMap(), raceLastMs = p[K.raceLast] ?: 0,
            orbColour = (p[K.orbColour] ?: 0).coerceIn(0, 4),
            cameraView = p.enumOf(K.cameraView, CameraView.CHASE),
        )
    }

    suspend fun setCameraView(v: CameraView) = context.store.edit { it[K.cameraView] = v.name }
    suspend fun setOrbColour(v: Int) = context.store.edit { it[K.orbColour] = v.coerceIn(0, 4) }
    suspend fun setSound(v: Boolean) = context.store.edit { it[K.sound] = v }
    suspend fun setMusic(v: Boolean) = context.store.edit { it[K.music] = v }
    suspend fun setHaptics(v: Boolean) = context.store.edit { it[K.haptics] = v }
    suspend fun setTreeSway(v: Boolean) = context.store.edit { it[K.treeSway] = v }
    suspend fun setRunLog(v: Boolean) = context.store.edit { it[K.runLog] = v }
    suspend fun setTouch(v: Boolean) = context.store.edit { it[K.touch] = v }
    suspend fun setAnyOrientation(v: Boolean) = context.store.edit { it[K.orient] = v }
    suspend fun setDifficulty(v: Difficulty) = context.store.edit { it[K.difficulty] = v.name }
    suspend fun setMode(v: GameMode) = context.store.edit { it[K.mode] = v.name }
    suspend fun setMood(v: ForestMood) = context.store.edit { it[K.mood] = v.name }
    suspend fun setChristmas(v: ChristmasMode) = context.store.edit { it[K.christmas] = v.name }
    /** Dragging the slider takes over from Auto. */
    suspend fun setTimeOfDay(v: Float) = context.store.edit { it[K.tod] = v.coerceIn(0f, 1f); it[K.mood] = ForestMood.MANUAL.name }
    suspend fun setFx(name: String, v: Float) = context.store.edit { it[fxKey(name)] = min(v, FX_MAX) }   // no fine-tune goes above High (150%)
    suspend fun setDev(name: String, v: Float) = context.store.edit { it[devKey(name)] = v.coerceIn(0f, 2000f) }
    suspend fun setBestSecrets(v: Int) = context.store.edit { it[K.bestSecrets] = max(it[K.bestSecrets] ?: 0, v) }
    suspend fun addCatches(n: Int) = context.store.edit { it[K.totalCatches] = (it[K.totalCatches] ?: 0) + n }
    suspend fun recordScore(score: Int) = context.store.edit {
        it[K.last] = score
        it[K.best] = max(it[K.best] ?: 0, score)
    }
    /** Race: a finished race on [course] ([ms]) and its fastest lap ([lapMs]); the records keep the lower times. */
    suspend fun recordRace(course: String, ms: Int, lapMs: Int) = context.store.edit {
        it[K.raceLast] = ms
        val b = it[K.raceBest(course)] ?: 0; if (b == 0 || ms < b) it[K.raceBest(course)] = ms
        val l = it[K.raceLap(course)] ?: 0; if (lapMs > 0 && (l == 0 || lapMs < l)) it[K.raceLap(course)] = lapMs
    }
}
