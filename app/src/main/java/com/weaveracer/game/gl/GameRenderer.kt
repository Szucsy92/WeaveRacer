/*
 * Weave Racer - gl/GameRenderer.kt
 * The OpenGL ES 3.0 renderer: terrain, the instanced forest with crown LOD and ghost trunks, the orbs (glass spheres,
 * halos, the Ghost x-ray), gates, black holes, relics, sprites and the day gate's other world; hands the frame to PostFx;
 * the dynamic resolution scaler.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.gallery.Gallery
import android.content.Context
import android.os.Build
import android.opengl.GLES30 as GL
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.weaveracer.game.CameraPose
import com.weaveracer.game.GameEngine
import com.weaveracer.game.Orb
import com.weaveracer.game.sim.*
import java.nio.FloatBuffer
import java.util.Calendar
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** The pod modes' fog is pushed out by the chase camera's distance plus this (m): where it starts, and where it is full (1.6.0, see GameRenderer.racePush). */
private const val FOG_PUSH_NEAR = 16f   // (2.7.0: it was 6 and 10: the course ahead shows much further; tune with the frame rate in mind, the trees thin out at the same distance)
private const val FOG_PUSH_FAR = 48f

/**
 * Pure OpenGL ES 3.0 renderer. Everything the web build did with three.js and its post-processing
 * composer is drawn here: displaced ground, instanced forest with wet normal-mapped bark, fog,
 * headlamp, glow sprites, black holes and the full-screen effect pass.
 */
class GameRenderer(private val context: Context, private val engine: GameEngine) : GLSurfaceView.Renderer {
    private companion object {
        const val XRAY_ALPHA = 0.85f   // the alpha of the see-through copy of an orb during the Ghost (its strength: ghostXray)
        const val RIVAL_ORB_SIZE = .85     // a rival orb's radius (m): the Follow orb's sphere (.462) was made for a runner; at race speed a rival has to read from afar
        const val RIVAL_ORB_LIFT = 1.4     // its centre over the surface (m): high enough that the lowest point of the bob still clears the ground (LIFT - BOB - radius > 0)
        const val RIVAL_ORB_BOB = .36      // how far it rises and sinks (m): the Follow orb's own bob (Visuals.OrbSphere.FOLLOW_BOB .38), so it reads at race speed too
        const val RIVAL_SEE = 150.0        // beyond this the rival is not drawn (m)
        const val ORB_SLICES = 2      // a caught Follow orb slides apart into two: a green one to the left and a purple one to the right
        const val CROWN_NEAR_SUBDIVISIONS = 2     // same canopy detail as the web build, close to the runner
        const val CROWN_FAR_SUBDIVISIONS = 2      // same detail at every distance: avoids a visible LOD silhouette seam
        // The shadow casters come from a wider lattice than the playable forest (see rebuildProps), so the light on the
        // ground depends on the real forest and not on the part of it that happens to be loaded around the runner.
        const val SHADOW_RADIUS = 22
        // A still menu or pause screen is drawn at 30 fps (see onDrawFrame): "still" = the glass panels have not moved for this long (s).
        const val IDLE_AFTER_S = 0.35
        const val IDLE_FRAME_NS = 33_333_333L
        const val FRAME_NS = 16_666_667L
        private const val HOLE_N = 32   // the points round the day gate's hole (holeBox)
        const val MAX_PROPS = (SHADOW_RADIUS * 2 + 1) * (SHADOW_RADIUS * 2 + 1)
        const val GROUND_STEP = 200f / 112f
        const val K_TRUNK = 0; const val K_SHADOW = 1; const val K_ROOT = 2; const val K_BRANCH = 3
        const val K_CROWN = 4; const val K_CROWN_FAR = 7   // slots 5 and 6 are unused
        const val K_TRUNK_1 = 8; const val K_TRUNK_2 = 9   // (10, 13 and 16 are left free: the third body of each kind)
        const val K_CROWN_1 = 11; const val K_CROWN_2 = 12
        const val K_CROWN_FAR_1 = 14; const val K_CROWN_FAR_2 = 15
        // Every species has SHAPES different tree bodies (sway, roots, limbs); shape 0 is the original batch of the species,
        // the others have their own batches after the base kinds. A tree picks its shape from its position.
        const val SHAPES = 4
        const val KINDS = 17 + 3 * (SHAPES - 1)
        val TRUNK_KINDS = intArrayOf(K_TRUNK, K_TRUNK_1, K_TRUNK_2)
        /** Batch of body shape [shape] of species [species]. */
        fun bodyKind(species: Int, shape: Int) = if (shape == 0) TRUNK_KINDS[species] else 17 + species * (SHAPES - 1) + shape - 1
        val BODY_KINDS = IntArray(3 * SHAPES) { bodyKind(it / SHAPES, it % SHAPES) }
        val CROWN_KINDS = intArrayOf(K_CROWN, K_CROWN_1, K_CROWN_2)
        val CROWN_FAR_KINDS = intArrayOf(K_CROWN_FAR, K_CROWN_FAR_1, K_CROWN_FAR_2)
        const val TREE_PARTS = 3
        const val XMAS_FLAKES = 240
        const val XMAS_BULBS_PER_TREE = 16    // the spiral up the crown
        const val XMAS_RING_BULBS = 10        // the low string hanging under the crown, all the way round
        const val XMAS_BULBS_MAX = 780        // 30 trees x (16 + 10)
        const val XMAS_SPOTS_MAX = 450        // coloured light patches on the snow: 10 under the ring + 4 from the spiral, 30 trees
        const val WINDOW = 100.0
        const val SHEET_N = 11
        const val RING_N = 56
        val WORM_COUNTS = intArrayOf(260, 3, 5)
        const val FOV = 72f
        // Dynamic resolution: start close to the device's own pixel density and only give ground when 60 fps is lost.
        const val MIN_DENSITY = 0.8f
        const val START_DENSITY = 1.5f
        const val TREE_SWAY = .15f
        private const val CULL_MARGIN = 1f       // m around a tree's box: the wind moves it
        /**
         * The shadow map is redrawn every N frames (1 = every frame). 2 halves the shadow pass (the map is world-fixed and stays consistent
         * with its own matrix between redraws) but makes the frame time alternate between a heavy and a light frame, which can read as
         * judder on a slow device. A trial: if it does not look right, set it back to 1.
         */
        const val SHADOW_EVERY = 2
        private val TREE_GIRTH_R = doubleArrayOf(.8, .9, 1.15)
    }

    // ---- GL objects ----
    private var litProg = 0; private var groundProg = 0; private var spriteProg = 0
    private var orbProg = 0   // the power-up spheres with the rippling veils inside; 0 = shader failed, the plain glass is drawn
    private val locs = android.util.SparseArray<HashMap<String, Int>>()
    private lateinit var meshes: Array<Mesh>
    private lateinit var box: Mesh; private lateinit var orb: Mesh; private lateinit var holeBody: Mesh
    // Coarser spheres for far away: the power-up orbs (80 / 320 / 1280 triangles) and the black hole body (320 / 1280).
    private lateinit var orbMid: Mesh; private lateinit var orbLo: Mesh; private lateinit var holeMid: Mesh
    private lateinit var cyl: Mesh; private lateinit var cone: Mesh; private lateinit var ico0: Mesh
    private lateinit var quad: Mesh
    private lateinit var torusA: Mesh; private lateinit var torusB: Mesh; private lateinit var torusC: Mesh
    private var groundVao = 0; private var groundIndexCount = 0
    private var barkTex = 0; private var barkN = 0; private var barkR = 0
    private var floorTex = 0; private var floorN = 0; private var floorR = 0
    private var glowLow = 0; private var glowSmooth = 0
    private var glowTex = 0   // only the contact-shadow decals use this one now
    private var holeGlowTex = 0; private var warpSporeTex = 0; private var ringTex = 0   // the black hole's own textures
    private var wormBase = FloatArray(0)
    // Every sprite element owns its texture (see Visuals): changing one never changes another.
    private var orbHaloTex = 0; private var forestLightTex = 0; private var pollenGlowTex = 0; private var pollenCoreTex = 0; private var mistTex = 0
    private var spriteVao = 0; private var spriteVbo = 0
    private val post = PostFx()
    private val surfaceDensity = minOf(context.resources.displayMetrics.density, GameView.MAX_DENSITY)
    private val scaler = Scaler()

    // ---- graphics tiers ----
    private var feat = Features(Quality.LOW)
    private var appliedQuality: Quality? = null
    private var qualityCap = Quality.HIGH
    private var shadowActive = false
    private var shadow: ShadowMap? = null
    private var shadowProg = 0
    private val pp = PostParams()
    private var animT = 0.0
    private var aspectRatio = 16f / 9f
    private var lastCamX = 0.0; private var lastCamZ = 0.0
    /** Unit vector towards the key light (the sun between sunrise and sunset, the moon otherwise). Updated every frame. */
    private val moonDirV = run { val ml = sqrt(24f * 24f + 20f * 20f); floatArrayOf(0f, 24f / ml, -20f / ml) }
    private val effects = EffectsModel()
    private val effectState = EffectState()
    // Reused upload buffers for four GLES 3.0 local-light slots.
    private val localLightPositions = FloatArray(16)
    private val localLightColors = FloatArray(16)
    // Trunks that can block a light (30 vec4: six per light, slots 0..3 pickups and 4 the lamp).
    private val occ = FloatArray(30 * 4)
    private var treeN = 0
    private var treeX = FloatArray(0); private var treeZ = FloatArray(0); private var treeR = FloatArray(0)
    // The same trees' ids and the time the shockwave takes each one away: a trunk that is gone no longer blocks the lamp and orb lights.
    private var treeIds: Array<String> = emptyArray(); private var treeGoneAt = DoubleArray(0)
    private var clearedSeen = -1
    // Scratch for the shockwave transform that moves a hit tree's bulbs and light patches (no allocation per frame).
    private val shockM = FloatArray(16); private val shockIn = FloatArray(4); private val shockOut = FloatArray(4)
    private val pickD = DoubleArray(6); private val pickI = IntArray(6)
    // Local-light selection scratch (top-K by distance, no per-frame allocation).
    private val litIdx = IntArray(4); private val litD2 = DoubleArray(4); private val litDist = DoubleArray(4)
    // Wall-clock hours, refreshed once a second (the value only has minute resolution anyway).
    private var clockStamp = 0L; private var clockValue = 0.0
    private var fogFar = FOG_END.toFloat()
    /**
     * The fog is measured from the camera, and the pod modes' chase camera is [GameEngine.cameraBack] behind the orb, so the way ahead of
     * the orb was that much shorter than on foot (1.6.0). The fog is pushed out by the camera's distance and a little more ([FOG_PUSH_NEAR] where it
     * starts, [FOG_PUSH_FAR] where it is full), so the course and the trunks ahead of the orb show as far as they did to the runner, and a bit further.
     */
    private fun forkColour(level: com.weaveracer.game.sim.RouteLevel): FloatArray = when (level) {
        com.weaveracer.game.sim.RouteLevel.HIGH -> Palette.forkHigh
        com.weaveracer.game.sim.RouteLevel.LOW -> Palette.forkLow
        com.weaveracer.game.sim.RouteLevel.COVERED -> Palette.forkCover
    }

    private fun racePush(near: Boolean): Float =
        if (!engine.sim.mode.pod) 0f else engine.cameraBack.toFloat() + (if (near) FOG_PUSH_NEAR else FOG_PUSH_FAR)

    private class Sprites(val capacity: Int, val texture: () -> Int, val additive: Boolean, val fog: Boolean, val flat: Boolean = false) {
        val data: FloatBuffer = GlUtil.floatBuffer(capacity * 10)
        var count = 0
        fun clear() { data.clear(); count = 0 }
        /** [ground] is how far the sprite's centre is above the ground; > 0 makes it fade out softly below ground level. */
        fun add(x: Double, y: Double, z: Double, sx: Double, sy: Double, c: FloatArray, a: Double, ground: Double = 0.0) {
            if (count >= capacity || a <= 0.002) return
            data.put(x.toFloat()).put(y.toFloat()).put(z.toFloat()).put(sx.toFloat()).put(sy.toFloat())
                .put(c[0]).put(c[1]).put(c[2]).put(a.toFloat().coerceIn(0f, 1f)).put(ground.toFloat())
            count++
        }
    }
    // One batch, one texture and one block of numbers (Visuals) per element. `fog` mirrors three.js's SpriteMaterial.fog of the web build.
    private val bForestLights = Sprites(200 + XMAS_BULBS_MAX, { forestLightTex }, true, false)
    // Same texture, additive, no fog: the pollen glow and the relic motes are ONE batch (one draw). Additive blending does not depend on
    // draw order, so the picture is the same; each element still fills it from its own block of numbers in Visuals.
    private val bPollenGlow = Sprites(32 + Visuals.Relic.MAX * (Visuals.Relic.CLUSTER_COUNT + Visuals.Relic.SWIRL_COUNT), { pollenGlowTex }, true, false)
    private val bRelicMotes = bPollenGlow
    private val bPollenCore = Sprites(XMAS_FLAKES + XMAS_BULBS_MAX, { pollenCoreTex }, false, true)
    private val bMist = Sprites(8, { mistTex }, false, true)
    private val bOrbHalo = Sprites(16, { orbHaloTex }, true, true)
    // Same texture, additive, no fog: a black hole's halo and sparks, the relics' glow and the gates' glow are ONE batch (one draw).
    private val bHoleGlow = Sprites(64 + Visuals.Relic.MAX * (1 + Visuals.Relic.FAIRY_COUNT) + Visuals.GateRing.GLOW_MAX * Visuals.GateRing.GLOW_COUNT + Visuals.DayGate.MAX * Visuals.DayGate.GLOW_COUNT, { holeGlowTex }, true, false)
    private val bRelicGlow = bHoleGlow
    private val bGateGlow = bHoleGlow
    private val bWarpSpores = Sprites(1600, { warpSporeTex }, true, false)     // the dots of the warp
    // Christmas: soft coloured patches lying flat on the snow under the bulbs. Alpha-blended (not additive), so the colour still
    // shows on bright snow, where added light would only wash out to white.
    private val bSnowGlow = Sprites(XMAS_SPOTS_MAX, { forestLightTex }, false, false, true)
    // One array for the whole run: the per-frame arrayOf() it replaces was a small allocation every frame.
    // The Race mode (0.1.0): the course's patches on the ground (start line, boost pads: alpha-blended, lying flat) and its lights and the
    // pod's engines (additive, fogged so the far edge lights sink into the mist).
    private val bRaceFlat = Sprites(160, { forestLightTex }, false, false, true)
    private val bRace = Sprites(2800, { forestLightTex }, true, true)
    private val spriteBatches = arrayOf(bSnowGlow, bRaceFlat, bMist, bPollenCore, bForestLights, bPollenGlow, bRace, bOrbHalo, bHoleGlow, bWarpSpores)
    // The key-light shadow map is re-rendered every SHADOW_EVERY-th frame (the light is fixed and the map snaps to whole texels, so a
    // one-frame-old map is still exactly consistent with itself); the first frame after it (re)appears is always rendered.
    private var shadowTick = 0
    private var shadowValid = false

    private val bufs = Array(KINDS) {
        GlUtil.floatBuffer(MAX_PROPS * 2 * 16)
    }
    private val counts = IntArray(KINDS)
    private val visCounts = IntArray(KINDS)
    // Instances drawn into the shadow map: the visible ones plus trees beyond the view whose long shadows reach into it.
    private val shadowCounts = IntArray(KINDS)
    // Shadow casters shrink to nothing between these distances from the runner, only at the very rim of the shadow lattice
    // (SHADOW_RADIUS * CELL = 132 m, about 120 m is inside it in every direction): thinning trees at the rim, not popping trees.
    // Beyond SHADOW_FADE_END they are not drawn into the shadow map at all. The rim must lie beyond what the runner can see
    // (fog, about 45 m) PLUS the longest shadow (a crown 22 m up at 23 degrees throws it about 50 m), so that every visible
    // patch of ground has all the trees that can shade it. Then a pool of light is a fact of the forest, not of the loaded part.
    private val SHADOW_FADE_START = 100f
    private var shadowTreeBodies: Array<Mesh?> = arrayOfNulls(3 * SHAPES)
    private val SHADOW_FADE_END = 118f
    private val BLACK = floatArrayOf(0f, 0f, 0f)
    /** The gate lattice holds at most 8 gates around the runner (3x3 cells, the origin cell is empty): all rings go out in one instanced draw. */
    private val GATE_MAX = 8
    private val gateBuf: FloatBuffer = GlUtil.floatBuffer(GATE_MAX * 16)
    private val dayGateBuf: FloatBuffer = GlUtil.floatBuffer(GATE_MAX * 16)   // the flat rings (same torus mesh, at most Visuals.DayGate.MAX of them)
    private var dayMix = 0.0     // 0 = the time of day as set, 1 = the contrasting one the day gates lead to
    private var lastDaySide = 0  // the day side of the last frame: a change snaps the time of day over at once
    private var dayDelta = 0.0   // from the set time of day to the contrasting one, the short way round the cycle
    private val forestLightColors = arrayOf(Palette.green, Palette.purple, Palette.lavender, Palette.purple, Palette.lavender)
    private val holeRingColors = arrayOf(Palette.lavender, Palette.purple, Palette.secret)

    // ---- matrices ----
    private val proj = FloatArray(16); private val view = FloatArray(16); private val vp = FloatArray(16)
    private val tmp = FloatArray(16); private val tmp2 = FloatArray(16); private val tg = FloatArray(16)
    private val tmpL = FloatArray(16); private val tmpM = FloatArray(16); private val parent = FloatArray(16)
    // The open world (0.3.0): the meshes of the ridges, canyons and tubes near the player (built once each, freed far away), the water's
    // disk, the tube's ring, the ramps and lakes handed to the ground shader (gathered again when the player has moved 20 m).
    private val worldMeshes = HashMap<Any, Mesh>()
    private var diskMesh: Mesh? = null
    private var ringMesh: Mesh? = null
    private var mouthRing: Mesh? = null
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val rampU = FloatArray(64); private val lakeU = FloatArray(16); private val tubeU = FloatArray(16); private val chA = FloatArray(12); private val chB = FloatArray(12)
    private val relA = FloatArray(ReliefPiece.MAX * 4); private val relB = FloatArray(ReliefPiece.MAX * 4); private var relEpoch = -1
    private val crAmp = FloatArray(4); private val crK = FloatArray(4); private val crPh = FloatArray(4); private var crR0 = 0f
    private val crF = FloatArray(PolarGround.MAX_FEATURES * 4); private var polarOn = 0f; private var crBank = 0f
    private var featX = 1e9; private var featZ = 1e9
    private var lastNs = 0L
    /** True while the menu / pause screen is still and drawn at 30 fps. */
    private var idleCap = false
    private var frameCap30 = false   // the frames are held at 30 fps now (an idle menu, or a run on a device that cannot keep 60)
    private var glassStill = 0.0
    private val glassSig = FloatArray(GlassState.SLOTS * 5)
    /** Told (on the GL thread) when the 30 fps hold starts or ends, so the view can ask the display for the same rate. */
    @Volatile var onIdleChanged: ((Boolean) -> Unit)? = null

    // ---- per-frame scene parameters ----
    private var fog = Palette.fog; private var sky = Palette.moon; private var groundC = Palette.fog
    private var moonCol = Palette.moon; private var hemi = .85f; private var fogNear = 7f; private var moonI = 1f
    private val portal = PortalTarget()      // the other world, seen through a day gate's hole
    private val vp2 = FloatArray(16); private var eyeY = 0f   // eyeY: the camera height the other world is drawn from (mirrored)
    private var skyProg = -1; private var emptyVao = 0; private val invVp = FloatArray(16)
    private var meshEpoch = 0                // bumped when the tree meshes are swapped (their bounds change)
    private val viewPlanes = FloatArray(20); private val mirrorPlanes = FloatArray(20)
    private val cullM = FloatArray(16); private val cullRefl = FloatArray(16)
    private var mirrorInView = false         // the day gate's mirror world is drawn this frame: its trees must stay too
    private val depthBuckets = Array(24) { ArrayList<Prop>(32) }
    private var cullBehind = true            // trees more than 12 m behind the camera are not drawn (not while the portal looks that way)
    private var lights = 1f; private var red = 0f
    private var encode = 1f
    private var camFwdX = 0f; private var camFwdY = 0f; private var camFwdZ = -1f
    private var dayLevel = -1.0
    private var dayCyc = -1.0   // eased time of day, without Survive's own
    private var nightK = 0.0    // 0..1: how far the sun / moon have moved to Survive's time
    private var cyc = -1.0   // eased position in the day cycle (0 night, .25 dawn, .5 day, .75 dusk)
    private var lampDay = 1f

    // ---- props (trees) ----
    private class Prop(val id: String, val x: Double, val z: Double, val kinds: IntArray, val m: FloatArray) {
        /** When the shockwave starts to take this tree away (sim time); +infinity = never hit. Mirrored from Simulation.clearedAt by syncCleared(). */
        var clearedAt = Double.POSITIVE_INFINITY
        val box = FloatArray(6)      // world bounds of the whole tree; valid while [boxEpoch] is the current mesh set
        var boxEpoch = -1
        var offScreen = false        // this frame: left out of the view only because it is outside it (it still casts its shadow)
    }
    private val cache = HashMap<String, Prop>()
    private var props: List<Prop> = emptyList()
    /** Trees outside the playable window: they exist only to cast shadows (the same trees the forest has there). */
    private var shadowRing: List<Prop> = emptyList()
    private var builtVersion = -1

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        portal.release(); skyProg = -1; emptyVao = 0
        worldMeshes.clear(); diskMesh = null; ringMesh = null; mouthRing = null; featX = 1e9   // (a new GL context: the old buffers are gone with the old one)
        GlUtil.binaryDir = java.io.File(context.cacheDir, "programs")   // linked programs kept: no shader-compile hitch from the second start on (4.0.9)
        // (sources change with every update, so old programs pile up: past 300 files the folder is emptied and refilled)
        GlUtil.binaryDir?.listFiles()?.let { if (it.size > 300) it.forEach { f -> f.delete() } }
        startHint()
        // The lit shader needs the tier defines (LOCAL_LIGHT_COUNT, Q_ENV, Q_SHADOW); start on the LOW tier.
        feat = Features(Quality.LOW); appliedQuality = null
        val startDefs = feat.litDefines()
        litProg = GlUtil.program(Shaders.LIT_VS, Shaders.litFs(startDefs))
        groundProg = GlUtil.program(Shaders.GROUND_VS, Shaders.litFs(startDefs))
        shadow = null; shadowProg = 0
        spriteProg = GlUtil.program(Shaders.SPRITE_VS, Shaders.SPRITE_FS)
        orbProg = GlUtil.programOrNull(Shaders.ORB_VS, Shaders.ORB_FS)
        locs.clear()
        meshes = arrayOf(
            Mesh(Geo.treeBody(false, variant = 0), MAX_PROPS), Mesh(Geo.flatQuad(), MAX_PROPS * 2),
            Mesh(Geo.flatQuad(), 1), Mesh(Geo.flatQuad(), 1),
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, variant = 0), MAX_PROPS),
            Mesh(Geo.flatQuad(), 1), Mesh(Geo.flatQuad(), 1), // unused slots
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, CROWN_FAR_SUBDIVISIONS, 0), MAX_PROPS),
            Mesh(Geo.treeBody(false, variant = 1), MAX_PROPS), Mesh(Geo.treeBody(false, variant = 2), MAX_PROPS),
            Mesh(Geo.flatQuad(), 1), // reserved mesh slot
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, variant = 1), MAX_PROPS),
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, variant = 2), MAX_PROPS),
            Mesh(Geo.flatQuad(), 1), // reserved mesh slot
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, CROWN_FAR_SUBDIVISIONS, 1), MAX_PROPS),
            Mesh(Geo.treeCanopy(CROWN_NEAR_SUBDIVISIONS, CROWN_FAR_SUBDIVISIONS, 2), MAX_PROPS),
            Mesh(Geo.flatQuad(), 1), // reserved mesh slot
        ) + Array(3 * (SHAPES - 1)) { Mesh(Geo.treeBody(false, variant = it / (SHAPES - 1), shape = it % (SHAPES - 1) + 1), MAX_PROPS) }
        box = Mesh(Geo.box(1f, 1f, 1f), 4); orb = Mesh(Geo.icosphere(3), 4); holeBody = Mesh(Geo.icosphere(3), 4)
        orbMid = Mesh(Geo.icosphere(2), 4); orbLo = Mesh(Geo.icosphere(1), 4); holeMid = Mesh(Geo.icosphere(2), 4)
        cyl = Mesh(Geo.cylinder(.5f, .5f, 1f, 8, 1), 4); cone = Mesh(Geo.cylinder(0f, .5f, 1f, 5, 1), 4)
        ico0 = Mesh(Geo.icosphere(0), 4); quad = Mesh(Geo.quadXY(), 4)
        torusA = Mesh(Geo.torus(2.4f, Visuals.GateRing.TORUS_TUBE.toFloat(), 8, 40), GATE_MAX); torusB = Mesh(Geo.torus(1.5f, .08f, 6, 28), 4); torusC = Mesh(Geo.torus(.8f, .1f, 6, 24), 4)

        val (gp, gi) = Geo.groundGrid()
        val vao = IntArray(1); val vb = IntArray(2)
        GL.glGenVertexArrays(1, vao, 0); GL.glGenBuffers(2, vb, 0)
        GL.glBindVertexArray(vao[0]); groundVao = vao[0]
        val fb = GlUtil.floatBuffer(gp.size); fb.put(gp).position(0)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, vb[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, gp.size * 4, fb, GL.GL_STATIC_DRAW)
        GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 2, GL.GL_FLOAT, false, 8, 0)
        val ib = java.nio.ByteBuffer.allocateDirect(gi.size * 2).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
        ib.put(gi).position(0); groundIndexCount = gi.size
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, vb[1]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, gi.size * 2, ib, GL.GL_STATIC_DRAW)
        GL.glBindVertexArray(0)

        // One compact three-species atlas: the same three texture units and one material batch as before.
        // Each species occupies a padded 256x512 tile; no per-tree texture binds or extra draw calls.
        barkTex = GlUtil.assetTexture(context, "tree-bark-atlas.jpg", srgb = true)
        barkN = GlUtil.assetTexture(context, "tree-bark-normal-atlas.jpg")
        barkR = GlUtil.assetTexture(context, "tree-bark-rough-atlas.jpg", gray = true)
        floorTex = GlUtil.assetTexture(context, "wet-ground.jpg", srgb = true); floorN = GlUtil.assetTexture(context, "ground-normal.jpg"); floorR = GlUtil.assetTexture(context, "ground-rough.jpg", gray = true)
        glowLow = GlUtil.glowTexture(floatArrayOf(0f, .2f, 1f), intArrayOf(255, 153, 0))
        // Medium and High: the same glows with smooth profiles (no visible kink where the gradient changes slope).
        glowSmooth = GlUtil.smoothGlowTexture { r ->
            val s = r * r * (3f - 2f * r)
            .62f * (1f - s).toDouble().pow(.9).toFloat() + .38f * kotlin.math.exp(-(r / .12f) * (r / .12f))
        }
        glowTex = glowLow
        orbHaloTex = 0; forestLightTex = 0; pollenGlowTex = 0; pollenCoreTex = 0; mistTex = 0   // the old context's ids are gone
        rebuildSpriteTextures(false)
        holeGlowTex = GlUtil.glowTexture(floatArrayOf(0f, .35f, 1f), intArrayOf(255, 89, 0))
        warpSporeTex = GlUtil.glowTexture(floatArrayOf(0f, .35f, 1f), intArrayOf(255, 89, 0))
        ringTex = GlUtil.ringTexture()

        val sv = IntArray(1); val sb = IntArray(1)
        GL.glGenVertexArrays(1, sv, 0); GL.glGenBuffers(1, sb, 0)
        spriteVao = sv[0]; spriteVbo = sb[0]
        GL.glBindVertexArray(spriteVao); GL.glBindBuffer(GL.GL_ARRAY_BUFFER, spriteVbo)
        GL.glBufferData(GL.GL_ARRAY_BUFFER, 1600 * 40, null, GL.GL_STREAM_DRAW)
        GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, 40, 0); GL.glVertexAttribDivisor(0, 1)
        GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 2, GL.GL_FLOAT, false, 40, 12); GL.glVertexAttribDivisor(1, 1)
        GL.glEnableVertexAttribArray(2); GL.glVertexAttribPointer(2, 4, GL.GL_FLOAT, false, 40, 20); GL.glVertexAttribDivisor(2, 1)
        GL.glEnableVertexAttribArray(3); GL.glVertexAttribPointer(3, 1, GL.GL_FLOAT, false, 40, 36); GL.glVertexAttribDivisor(3, 1)
        GL.glBindVertexArray(0)

        post.create()
        GL.glEnable(GL.GL_DEPTH_TEST)
        builtVersion = -1; cache.clear(); lastNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GL.glViewport(0, 0, w, h)
        aspectRatio = w.toFloat() / max(1, h)
        Matrix.perspectiveM(proj, 0, FOV, w.toFloat() / max(1, h), 0.1f, 220f)
        post.resize(w, h, scaler.density / surfaceDensity)
    }

    override fun onDrawFrame(gl: GL10?) {
        // A menu or pause screen that is not being touched changes slowly: 60 fps there is heat and battery for nothing. After the glass panels have
        // stood still for a moment, the frames are paced to 30 fps (the render thread waits out the rest of the interval); the moment anything
        // moves (a panel animates, the run starts) the full rate is back. A run is never held back.
        val idle = engine.idleScreen && glassStill >= IDLE_AFTER_S
        com.weaveracer.game.diag.FrameStats.frame(!idle, engine.runLog)
        if (idle != idleCap) idleCap = idle
        // The same 30 fps pacing holds a run on a device that cannot keep 60 even at its lightest (see Scaler.steady30): an even 30
        // looks smoother than a frame rate jumping between 40 and 55 (4.0.9). The screen is asked for 30 Hz too (GameView).
        val at30 = idle || scaler.steady30
        if (at30 != frameCap30) { frameCap30 = at30; onIdleChanged?.invoke(at30) }
        if (at30 && lastNs != 0L) {
            val wait = lastNs + IDLE_FRAME_NS - System.nanoTime()
            if (wait > 2_000_000L) java.util.concurrent.locks.LockSupport.parkNanos(wait - 1_000_000L)
        }
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 1.0 / 60 else (now - lastNs) / 1e9
        lastNs = now
        engine.frame(dt)
        draw(dt)
        reportWork(System.nanoTime() - now, if (at30) IDLE_FRAME_NS else FRAME_NS)
    }

    // ---- the CPU hint (Android 12+: ADPF) -------------------------------------------------------
    // The system is told how long a frame may take and how long it took, so it raises the clocks before a frame is late
    // rather than after (fewer sudden slow frames, less heat from over-clocking). It changes nothing on screen (4.0.9).
    private var hint: Any? = null   // (PerformanceHintManager.Session, kept as Any: the class exists from Android 12 only)

    private fun startHint() {
        if (Build.VERSION.SDK_INT < 31) return
        try { HintApi31.close(hint) } catch (_: Throwable) { }
        hint = try { HintApi31.open(context, FRAME_NS) } catch (_: Throwable) { null }
    }

    private fun reportWork(ns: Long, target: Long) {
        val h = hint ?: return
        if (Build.VERSION.SDK_INT < 31) return
        try { HintApi31.report(h, ns.coerceAtLeast(1L), target) } catch (_: Throwable) { hint = null }
    }

    // ---- uniform helpers ----
    private fun loc(p: Int, name: String): Int {
        val m = locs.get(p) ?: HashMap<String, Int>().also { locs.put(p, it) }
        return m.getOrPut(name) { GL.glGetUniformLocation(p, name) }   // no per-call string building (it ran hundreds of times a frame)
    }
    private fun u3(p: Int, n: String, c: FloatArray) = GL.glUniform3f(loc(p, n), c[0], c[1], c[2])
    private fun u3(p: Int, n: String, x: Float, y: Float, z: Float) = GL.glUniform3f(loc(p, n), x, y, z)
    private fun u1(p: Int, n: String, v: Float) = GL.glUniform1f(loc(p, n), v)

    private fun bindMaps(color: Int, normal: Int, rough: Int) {
        GL.glActiveTexture(GL.GL_TEXTURE0); GL.glBindTexture(GL.GL_TEXTURE_2D, color)
        GL.glActiveTexture(GL.GL_TEXTURE1); GL.glBindTexture(GL.GL_TEXTURE_2D, normal)
        GL.glActiveTexture(GL.GL_TEXTURE2); GL.glBindTexture(GL.GL_TEXTURE_2D, rough)
        GL.glActiveTexture(GL.GL_TEXTURE0)
    }

    private fun material(
        p: Int, color: FloatArray, emissive: FloatArray? = null, ek: Float = 0f, alpha: Float = 1f, mode: Int = 0,
        rough: Float = .9f, maps: Boolean = false, ns: Float = 1f, uvx: Float = 1f, uvy: Float = 1f, fogOn: Float = 1f,
        metal: Float = 0f,
    ) {
        u3(p, "uColor", color)
        if (emissive != null) u3(p, "uEmissive", emissive[0] * ek, emissive[1] * ek, emissive[2] * ek) else u3(p, "uEmissive", 0f, 0f, 0f)
        u1(p, "uAlpha", alpha); u1(p, "uMaps", if (maps) 1f else 0f); u1(p, "uRough", rough); u1(p, "uNormalScale", ns)
        GL.glUniform2f(loc(p, "uUvScale"), uvx, uvy); GL.glUniform1i(loc(p, "uMode"), mode); u1(p, "uFogOn", fogOn); u1(p, "uMetal", metal)
    }

    // ---- building props from the engine's world ----
    private fun rebuildProps() {
        val s = engine.sim
        val next = ArrayList<Prop>(s.trees.size)
        val alive = HashSet<String>()
        for (t in s.trees) { next += cache.getOrPut(t.id) { treeProp(t) }; alive += t.id }
        // The shadow ring: the very same deterministic trees the forest has beyond the playable window, around the window's own
        // lattice centre. In Freeroam the engine clears trees around secrets, gates and black holes; the ring gets the same
        // clearing, so no shadow is cast by a tree that is not there.
        val ring = ArrayList<Prop>()
        val cx = engine.worldCx; val cz = engine.worldCz
        val free = s.mode == GameMode.FREEROAM
        val holes = if (free) holesAround(s.x, s.z) else emptyList()
        fun open(x: Double, z: Double) = !free ||
            (engine.secrets.all { hypot(x - it.x, z - it.z) > SECRET_CLEARING } &&
                engine.gates.all { hypot(x - it.x, z - it.z) > GATE_CLEARING } &&
                engine.dayGates.all { hypot(x - it.x, z - it.z) > DAYGATE_CLEARING } &&
                holes.all { hypot(x - it.x, z - it.z) > HOLE_CLEARING })
        for (t in treesAround(cx, cz, if (s.mode == GameMode.RIDE) RIDE_TREES else levelOf(s.difficulty).treeGap, SHADOW_RADIUS, skipInner = RADIUS)) {
            if (abs(floor(t.x / CELL).toInt() - cx) <= RADIUS && abs(floor(t.z / CELL).toInt() - cz) <= RADIUS) continue   // inside the window: already a real tree (or removed on purpose)
            if (!open(t.x, t.z)) continue
            if (s.mode == GameMode.RACE && !raceKeeps(t)) continue   // (the Race course's corridor: no shadow from a trunk that is not there)
            if (s.mode.pod && !World.keeps(t)) continue           // (nor from one the open world has cleared)
            ring += cache.getOrPut(t.id) { treeProp(t) }; alive += t.id
        }
        cache.keys.retainAll(alive)
        props = next
        shadowRing = ring
        treeN = s.trees.size
        if (treeX.size < treeN) {
            treeX = FloatArray(treeN + 64); treeZ = FloatArray(treeN + 64); treeR = FloatArray(treeN + 64)
            treeGoneAt = DoubleArray(treeN + 64) { Double.POSITIVE_INFINITY }; treeIds = Array(treeN + 64) { "" }
        }
        clearedSeen = -1   // new props and a new tree list: the cleared state is copied over again (syncCleared)
        for ((i, t) in s.trees.withIndex()) {
            treeIds[i] = t.id
            val species = min(2, floor(hash(floor(t.x).toInt(), floor(t.z).toInt(), 200) * 3).toInt())
            val girth = TREE_GIRTH_R[species] * t.scale
            treeX[i] = t.x.toFloat(); treeZ[i] = t.z.toFloat(); treeR[i] = (.42 * girth + .08).toFloat()
        }
    }

    private fun treeProp(tree: Tree): Prop {
        // One body instance (trunk + roots + branches), one canopy instance and one contact-shadow instance.
        // Three deterministic species batches share geometry; only these three transforms are streamed per tree.
        val m = FloatArray(TREE_PARTS * 16)
        val seedX = floor(tree.x).toInt(); val seedZ = floor(tree.z).toInt()
        fun h(salt: Int) = hash(seedX, seedZ, salt)
        // The unified body keeps the original -1.1 m trunk anchor and unscaled height;
        // its local root flare starts just above grade and sinks naturally into the soil.
        // Keep the original species-independent trunk height: tree.scale changes girth and crown size only.
        // The unified body's root flare starts at local Y~1.2, so the original -1.1 ground anchor keeps it seated.
        // The ground under the tree is sampled once (this used to be done twice). The slope there decides how far the whole
        // tree sinks: the root fins stay at one height while the soil falls away on the downhill side, so their tips used
        // to hang in the air as sharp spikes. Sinking by slope x root reach seats the downhill tips in the soil; the uphill
        // side just buries a little more of the flare. Two forward differences, once per tree (the props are cached).
        val gy = groundHeight(tree.x, tree.z)
        // the lowest ground under the roots' reach (four points round the trunk): the tree is seated there, whatever the slope
        val reach = 1.0 * tree.scale
        val low = minOf(groundHeight(tree.x + reach, tree.z), groundHeight(tree.x - reach, tree.z), groundHeight(tree.x, tree.z + reach), groundHeight(tree.x, tree.z - reach))
        val sink = (gy - low + .06).coerceIn(0.0, .9)
        val base = gy - 1.1 - sink
        val species = floor(h(200) * 3).toInt().coerceIn(0, 2)
        val shape = floor(h(300) * SHAPES).toInt().coerceIn(0, SHAPES - 1)
        val girth = TREE_GIRTH_R[species] * tree.scale
        val leanAmt = if (species == 2) .03 else .015
        val leanDir = h(201) * PI * 2
        val lx = cos(leanDir) * leanAmt
        val lz = sin(leanDir) * leanAmt
        val yaw = h(5) * 6
        // No two trees are scaled alike: the trunk and roots are oval (random width and depth, turned by the yaw), a little taller or shorter.
        Mat.compose(m, 0, tree.x, base, tree.z, lx, yaw, lz, Mat.XYZ,
            girth * (.86 + h(310) * .30), .94 + h(312) * .14, girth * (.86 + h(311) * .30))
        Mat.compose(m, 16, tree.x, gy + .05, tree.z,
            0.0, 0.0, 0.0, Mat.XYZ, 3.4 * tree.scale, 1.0, 3.4 * tree.scale)
        val bodyXZ = tree.scale * (.88 + h(313) * .26)
        Mat.compose(m, 32, tree.x, base, tree.z, lx, yaw, lz, Mat.XYZ,
            bodyXZ, tree.scale * (.86 + h(314) * .30), bodyXZ)
        return Prop(tree.id, tree.x, tree.z, intArrayOf(bodyKind(species, shape), K_SHADOW, CROWN_KINDS[species]), m)
    }

    // ---- the frame ----
    /**
     * The day cycle's look at position [c] (0 night, .25 dawn, .5 day, .75 dusk): dayLevel, fog, sky, ground colour, hemisphere light, fog
     * start and the key light. Called for the world the runner is in, and again for the other world the day gate's hole shows.
     */
    private fun wrapCycle(c: Double) = ((c % 1.0) + 1.0) % 1.0

    /**
     * [c] moved towards Survive's own time by [nightK]. Its night is midnight: from late morning on forwards (the sun sets in the west),
     * before that back the short way. Its [day] (after a day gate) is the set time when that is bright, otherwise noon.
     */
    private fun atSurviveTime(c: Double, base: Double, day: Boolean): Double {
        val k = nightK * nightK * (3.0 - 2.0 * nightK)
        val d = if (!day) (if (c >= .4) 1.0 - c else -c)
        else ((if (cos(2.0 * PI * base) < -.5) base else .5) - c).let { it - Math.rint(it) }
        return wrapCycle(c + d * k)
    }

    private fun computeSky(c: Double) {
        dayLevel = .5 - .5 * cos(2.0 * PI * c)   // 0 at night, .5 at dawn and dusk, 1 at day
        val k = dayLevel.toFloat()
        // Twilight weight: 0 at full night / full day, 1 half way (dawn or dusk).
        val dusk = (1f - kotlin.math.abs(2f * k - 1f)).coerceIn(0f, 1f)
        val tw = ((dusk - .2f) / .6f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val warmSky = floatArrayOf(1.00f, 0.17f, 0.34f)
        val warmFog = floatArrayOf(0.46f, 0.06f, 0.24f)

        // TWO lights, each with its own arc and its own on/off window (see SkyLight.kt):
        //  - the SUN shines from sunrise (cycle .25) to sunset (.75) and is OFF at night,
        //  - the MOON shines from moonrise (just before the sun has set) to moonset (just after the sun has risen) and is OFF by day.
        // Each one rises in the EAST (right), climbs to its own highest point straight ahead (NORTH) and sets in the WEST (left),
        // low -> high -> low, always in front of the runner. Nothing slides between the two: one switches off as the other switches on,
        // so no single light has to swing from one side to the other. Heights and intensities are set per light in SkyLights.
        // Only one directional light feeds the shadow map and the beams, the one that is stronger right now; the overlap is so short
        // and both are faded to almost nothing at the horizon, so the hand-over is not visible.
        // No sway, drift or pulsing: the angle depends on the time of day only (the Napszak slider / the clock), so while running
        // the beams and light pools stay exactly where they are (the canopy openings, SUN_GAP_FN, are fixed in the world).
        val sunTh = SkyLights.SUN.progress(c); val moonTh = SkyLights.MOON.progress(c)
        val sunE = if (sunTh >= 0) SkyLights.SUN.intensity(sunTh) * SkyLights.SUN.weight(sunTh) else 0f
        val moonE = if (moonTh >= 0) SkyLights.MOON.intensity(moonTh) * SkyLights.MOON.weight(moonTh) else 0f
        val sunKey = (sunTh >= 0 && sunE >= moonE) || moonTh < 0
        val keyTh = if (sunKey) sunTh else moonTh
        val keyLight = if (sunKey) SkyLights.SUN else SkyLights.MOON
        if (keyTh >= 0) keyLight.direction(keyTh, moonDirV)
        moonCol = if (sunKey) {
            // Warm gold / rose near the horizon, white-warm at the highest point.
            val horizon = 1.0 - sin(PI * keyTh)
            val warm = horizon.let { x -> val c = ((x - .5) / .5).coerceIn(0.0, 1.0); c * c * (3 - 2 * c) }.toFloat() * .85f
            Palette.mix(Palette.sunDay, if (keyTh < .5) Palette.sunDawn else Palette.sunDusk, warm)
        } else Palette.moon
        moonI = maxOf(sunE, moonE)   // 0 only if both lights are off (never happens: the windows overlap)

        // The day's base colours are dark and greyish: the sun itself does the lighting.
        // Past dawn the day brightens further (dl = 0 at dawn/dusk, so the twilight look is untouched).
        val dl0 = ((k - .5f) * 2f).coerceIn(0f, 1f)
        val dl = dl0 * dl0 * (3f - 2f * dl0)
        fog = Palette.mix(Palette.mix(Palette.mix(Palette.fog, Palette.dayFog, k), warmFog, tw * .22f), Palette.dayFogLight, dl)
        sky = Palette.mix(Palette.mix(Palette.mix(Palette.moon, Palette.daySky, k), warmSky, tw * .30f), Palette.daySkyLight, dl)
        // Richer atmospheric hues, while reducing the ambient veil that used to flatten contrast.
        fun saturate(c: FloatArray, amount: Float): FloatArray {
            val l = .2126f * c[0] + .7152f * c[1] + .0722f * c[2]
            return FloatArray(3) { l + (c[it] - l) * amount }
        }
        fog = saturate(fog, 1.38f)
        sky = saturate(sky, 1.42f)
        // Deepen the atmospheric veil: richer hues, lower luminance, less milky daylight.
        fog = floatArrayOf(fog[0] * .80f, fog[1] * .78f, fog[2] * .82f)
        sky = floatArrayOf(sky[0] * .88f, sky[1] * .86f, sky[2] * .92f)
        if (xmas) { fog = Palette.mix(fog, Palette.xmasFog, .32f); sky = Palette.mix(sky, Palette.xmasSky, .28f) }
        groundC = Palette.mix(fog, Palette.pursuer, red * .55f)
        // Ambient fill prevents crushed shadows without flattening the directional sunlight.
        hemi = .48f + k * .19f + tw * .045f + dl * .08f + red * 1.4f
        // Fog starts later by day, so the distant lights stay readable.
        fogNear = 8f + k * 3.5f + Gallery.fogPush + racePush(true)   // (the element viewer: the fog starts behind the element, see Gallery.fogPush)
    }

    /** How long the glass panels have been exactly where they are (they are the one thing the UI animates behind the 3D picture). */
    private fun trackGlass(dt: Double) {
        var same = true
        for (slot in 0 until GlassState.SLOTS) {
            val p = engine.glass.get(slot)
            val k = slot * 5
            val a = p?.left ?: -1f; val b = p?.top ?: -1f; val c = p?.right ?: -1f; val d = p?.bottom ?: -1f; val f = p?.alpha ?: -1f
            if (glassSig[k] != a || glassSig[k + 1] != b || glassSig[k + 2] != c || glassSig[k + 3] != d || glassSig[k + 4] != f) {
                same = false
                glassSig[k] = a; glassSig[k + 1] = b; glassSig[k + 2] = c; glassSig[k + 3] = d; glassSig[k + 4] = f
            }
        }
        glassStill = if (same) glassStill + dt else 0.0
    }

    private fun draw(dt: Double) {
        val e = engine; val s = e.sim; val cam = e.camera
        trackGlass(dt)
        pp.idle = idleCap
        if (builtVersion != e.worldVersion) { rebuildProps(); builtVersion = e.worldVersion }
        syncCleared(s)
        animT += dt
        xmas = christmasOn(e.settings.christmas)   // the element viewer too: the elements as they look in the game when it is on (set, or 24-31 December)
        val tune = e.settings.fx
        pp.tune = tune
        pp.sharpen = feat.sharpen * tune.sharp
        fogFar = (FOG_END * feat.fogFarScale).toFloat() + Gallery.fogPush + racePush(false)
        shadowActive = shadow != null && feat.shadows && tune.shadows > 0.01f
        if (post.depthFailed && qualityCap.ordinal > Quality.MEDIUM.ordinal) qualityCap = Quality.MEDIUM
        val wantQ = Quality.values()[minOf(e.settings.quality.ordinal, qualityCap.ordinal)]
        if (appliedQuality != wantQ) applyQuality(wantQ)

        // The day gate's sky program and second target are made here, once, before the first gate comes near: compiling and allocating them
        // in the middle of a run would be a hitch.
        if (Visuals.DayGate.ON && skyProg == -1) {
            skyProg = GlUtil.programOrNull(Shaders.PORTAL_SKY_VS, Shaders.PORTAL_SKY_FS)
            portal.resize((post.targetW * Visuals.DayGate.PORTAL_SCALE).toInt(), (post.targetH * Visuals.DayGate.PORTAL_SCALE).toInt(), post.linear)
        }

        // Day cycle: fog, moon light and hemisphere drift towards day colours, and towards blood near the pursuer.
        val hours = clockHours()
        // Each pass through a day gate swaps the time of day for a strongly contrasting one (dark <-> bright, in Auto the opposite hour), and the
        // next pass swaps it back; it glides over about a second.
        val baseCyc = timeOfDayFor(e.settings.mood, e.settings.timeOfDay.toDouble(), hours)
        var dd = (contrastingDay(baseCyc) - baseCyc) % 1.0
        if (dd > .5) dd -= 1.0 else if (dd <= -.5) dd += 1.0
        dayDelta = dd
        val mixGoal = if (s.daySide % 2 == 1) 1.0 else 0.0
        // The time of day switches over in one go, at the moment the world does (the middle of the fall, under the flash): the hole has shown
        // the other time of day all along, so the far side is already like that when it becomes this side. Nothing glides after the crossing.
        dayMix = mixGoal
        val sideChanged = s.daySide != lastDaySide
        lastDaySide = s.daySide
        val target = baseCyc + dayMix * dayDelta
        if (dayCyc < 0 || sideChanged) dayCyc = wrapCycle(target)
        else {
            // Ease towards the target the short way round the cycle: a slider drag or a mode switch glides, Auto just follows the clock.
            var d = target - dayCyc; d -= Math.rint(d)
            dayCyc = wrapCycle(dayCyc + d * min(1.0, dt * 14.0))
        }
        // Survive starts at night (a day gate there can bring the day): the sun sets and the moon takes its place while the intro runs
        // (and back again on the way out), no cut.
        val nightGoal = if (surviveOn(s) && s.surviveTime >= 0) 1.0 else 0.0
        if (s.pause == PauseState.NONE) {
            val step = dt / (LIGHTS_DIE + DARK_PAUSE)
            nightK = if (nightGoal > nightK) min(nightGoal, nightK + step) else max(nightGoal, nightK - step)
        }
        cyc = atSurviveTime(dayCyc, baseCyc, s.surviveDay)
        red = e.redMix.toFloat()
        computeSky(cyc)
        val k = dayLevel.toFloat()
        // Twilight weight: 0 at full night / full day, 1 half way (dawn or dusk).
        val dusk = (1f - kotlin.math.abs(2f * k - 1f)).coerceIn(0f, 1f)
        val tw = ((dusk - .2f) / .6f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        lampDay = if (feat.rank >= 1) 1f - .2f * k else 1f
        // Keep exposure nearly constant across the cycle: the eye should read the changing light, not an artificial brightness pump.
        pp.exposureScale = .96f + .035f * k + .012f * dusk
        // Bloom is reserved for genuinely bright sources; foliage and fog should retain texture.
        pp.bloomScale = .78f - .08f * k + .025f * dusk
        // Volumetric shafts remain visible, but never overpower the forest itself.
        pp.shaftScale = 1.22f - .18f * k + .16f * tw
        red = e.redMix.toFloat(); lights = 1f - e.dieRef.toFloat()
        // The open world (0.3.0): in a ridge's tunnel the sun and the sky do not reach in (only the lamp lights it); under a lake's
        // water, in its tube, the fog is the water's blue and close.
        val tk = e.tunnelK.toFloat()
        if (tk > .001f) { lights *= 1f - .85f * tk; hemi *= 1f - .6f * tk; pp.shaftScale *= 1f - tk }
        if (World.courseMode) {   // each course its own air: green wood, warm sand, cold slate, red dust
            val m = moods[RaceTrack.index.coerceIn(0, 3)]
            fog = FloatArray(3) { fog[it] * m[it] }; sky = FloatArray(3) { sky[it] * m[it] }
        }
        val wk = e.underwaterK.toFloat()
        if (wk > .001f) {
            fog = Palette.mix(fog, Palette.deep, wk); sky = Palette.mix(sky, Palette.deep, wk)
            fogNear += (1.5f - fogNear) * wk; fogFar += (26f - fogFar) * wk
        }

        // Camera: lookAt, then the same local pitch / yaw / roll nudges three.js applied.
        Matrix.setLookAtM(view, 0, cam.ex.toFloat(), cam.ey.toFloat(), cam.ez.toFloat(), cam.tx.toFloat(), cam.ty.toFloat(), cam.tz.toFloat(), cam.upX.toFloat(), cam.upY.toFloat(), cam.upZ.toFloat())
        Matrix.setIdentityM(tmp, 0)
        Matrix.rotateM(tmp, 0, Math.toDegrees(-cam.rotZ).toFloat(), 0f, 0f, 1f)
        Matrix.rotateM(tmp, 0, Math.toDegrees(-cam.rotY).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(tmp, 0, Math.toDegrees(-cam.rotX).toFloat(), 1f, 0f, 0f)
        Matrix.multiplyMM(tmp2, 0, tmp, 0, view, 0)
        System.arraycopy(tmp2, 0, view, 0, 16)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        effectState.aspect = aspectRatio.toDouble()
        effects.update(s, dt, effectState, { holeScreen(it, cam) }, { gateScreen(it, cam) })
        hueNow = effectState.hue   // (keepHue: the orbs are drawn with this taken out)

        // At the held 30 fps every frame looks "slow" to the scaler (it measures against 60): it must not take that for load and cut the resolution.
        if (!idleCap && scaler.tick(dt)) post.setScale(scaler.density / surfaceDensity)
        PerfStatus.eased = pp.lite > 0 || scaler.density < scaler.topDensity - 0.01f || scaler.steady30
        post.setMsaa(if (pp.lite >= 4) 1 else 2)   // (lite 4: the multisampled target goes too, the biggest single cost on a weak GPU)
        post.setPacked(pp.lite >= 2)   // (from lite 2, eased devices only: the scene in a 4-byte HDR format, half the memory traffic of RGBA16F)
        encode = if (post.linear) 0f else 1f
        camFwdX = -view[2]; camFwdY = -view[6]; camFwdZ = -view[10]
        System.arraycopy(vp, 0, pp.vp, 0, 16); System.arraycopy(proj, 0, pp.proj, 0, 16)
        Matrix.invertM(pp.invVp, 0, vp, 0)
        pp.camX = cam.ex.toFloat(); pp.camY = cam.ey.toFloat(); pp.camZ = cam.ez.toFloat()
        // Bloom picks up lights, not the day sky: the threshold rises with the brightness of the fog.
        pp.bloomThreshold = max(feat.bloomThreshold, (.2126f * fog[0] + .7152f * fog[1] + .0722f * fog[2]) * 1.45f + .18f)
        pp.near = .1f; pp.far = 220f; pp.aspect = aspectRatio
        pp.tanHalf = tan(Math.toRadians(FOV / 2.0)).toFloat()
        System.arraycopy(moonDirV, 0, pp.moonDir, 0, 3)
        val shaftK = .95f - .10f * k
        pp.moonCol[0] = moonCol[0] * moonI * shaftK; pp.moonCol[1] = moonCol[1] * moonI * shaftK; pp.moonCol[2] = moonCol[2] * moonI * shaftK
        val camSpeed = if (dt > 0) hypot(cam.ex - lastCamX, cam.ez - lastCamZ) / dt else 0.0
        lastCamX = cam.ex; lastCamZ = cam.ez
        // Motion blur grows smoothly with the runner's speed (nothing when walking, a light radial smear at a sprint).
        val sp01 = ((camSpeed - 3.0) / 15.0).coerceIn(0.0, 1.0)
        pp.motion = (sp01 * sp01 * feat.motionBlurMax * pp.tune.motion).toFloat()

        updateLocalLights(s, e, cam)

        // The day gate whose hole is on screen (if any): its other world is rendered below, so the trees behind the camera must stay too.
        val pgate = portalGateFor(s, cam)
        val holePx = pgate?.let { holeBox(it, groundHeight(it.x, it.z), (post.targetW * Visuals.DayGate.PORTAL_SCALE).toInt(), (post.targetH * Visuals.DayGate.PORTAL_SCALE).toInt()) }
        cullBehind = holePx == null
        mirrorInView = holePx != null
        if (holePx != null && pgate != null) {
            Matrix.setIdentityM(cullRefl, 0); cullRefl[5] = -1f; cullRefl[13] = (2 * groundHeight(pgate.x, pgate.z)).toFloat()
            Matrix.multiplyMM(cullM, 0, vp, 0, cullRefl, 0)
            frustumPlanes(cullM, mirrorPlanes)
        }
        // Forest.
        if (!shadowActive) shadowValid = false
        val shadowDue = shadowActive && (!shadowValid || (++shadowTick % (if (pp.lite >= 3) SHADOW_EVERY + 1 else SHADOW_EVERY)) == 0)
        fillInstances(s, cam, shadowDue)
        val smap = shadow
        if (smap != null && shadowActive) {
            if (shadowDue) {
                shadowPass(smap, cam)
                shadowValid = true
                post.bind()
                GL.glEnable(GL.GL_DEPTH_TEST)
            }
            System.arraycopy(smap.vp[0], 0, pp.lightVp0, 0, 16)
            pp.shadowTex0 = smap.tex[0]
        } else pp.shadowTex0 = 0

        val behindX = sin(s.heading); val behindZ = cos(s.heading)
        val gy = groundHeight(s.x, s.z)
        val lying = s.phase == Phase.FALLING || s.phase == Phase.FALLEN
        val redI = (e.redMix * (if (lying) 140.0 else 95 + s.threat * 90)).toFloat()
        val floodI = (e.redMix * (if (lying) 3.2 else 2.6 + s.threat * 2.2)).toFloat()
        var fdx = (behindX * 50).toFloat(); var fdy = 8f; var fdz = (behindZ * 50).toFloat()
        val fl = sqrt(fdx * fdx + fdy * fdy + fdz * fdz); fdx /= fl; fdy /= fl; fdz /= fl

        var clipOn = 0f; var clipY = 0f   // while the other world is drawn: its part that would come up above the plane is dropped
        var eyeX = cam.ex.toFloat(); eyeY = cam.ey.toFloat(); var eyeZ = cam.ez.toFloat()   // the camera the scene is drawn from (the portal pass changes it)
        fun scene(p: Int) {
            // The runner and opaque world meshes share this material/light uniform set:
            // local orb lights, sky/ground bounce, directional shadows and the day/night palette
            // therefore affect the character as well as nearby scenery.
            GL.glUseProgram(p)
            GL.glUniformMatrix4fv(loc(p, "uVP"), 1, false, vp, 0)
            u3(p, "uCam", eyeX, eyeY, eyeZ)
            u3(p, "uFwd", camFwdX, camFwdY, camFwdZ); u1(p, "uEncode", encode)
            u1(p, "uTime", animT.toFloat()); u1(p, "uSnow", if (xmas) 1f else 0f)
            val sm = shadow
            // A sampler2DShadow left on its default unit 0 shares it with the sampler2D uTex: GLES then raises
            // INVALID_OPERATION and drops every draw. Always point it at its own unit, shadows on or off.
            GL.glUniform1i(loc(p, "uShadow0"), 5)
            if (sm != null && shadowActive) {
                GL.glActiveTexture(GL.GL_TEXTURE5); GL.glBindTexture(GL.GL_TEXTURE_2D, sm.tex[0])
                GL.glActiveTexture(GL.GL_TEXTURE0)
                GL.glUniformMatrix4fv(loc(p, "uLightVP0"), 1, false, sm.vp[0], 0)
                GL.glUniform1f(loc(p, "uShadowTexel"), 1f / sm.res)
                u1(p, "uShadowOn", 1f); u1(p, "uShadowK", min(1f, pp.tune.shadows))
            } else {
                // A tier without a shadow map still gets the world-fixed canopy light (pools, dim under the foliage): the
                // shader's own gate is uShadowOn. High with its shadows slider at zero keeps everything off, as before.
                u1(p, "uShadowOn", if (feat.shadows) 0f else 1f); u1(p, "uShadowK", min(1f, pp.tune.shadows))
            }
            u3(p, "uFog", fog); u1(p, "uFogNear", fogNear); u1(p, "uFogFar", fogFar)
            // Trees are culled beyond FOG_END + 8. They thin out only inside the fully fogged band: from the distance where the fog is
            // full (the dissolve used to start at FOG_END - 6, where the fog is still partial, so its holes showed as dark dots), at
            // least over the last 3 m.
            val fadeEnd = (FOG_END + 8).toFloat() + Gallery.fogPush + racePush(false)
            GL.glUniform2f(loc(p, "uTreeFade"), min(fogFar, fadeEnd - 3f), fadeEnd)
            u3(p, "uSky", sky); u3(p, "uGroundC", groundC); u1(p, "uHemi", hemi)
            u3(p, "uMoonDir", moonDirV[0], moonDirV[1], moonDirV[2])
            CaveLight.update()
            GL.glUniform4fv(loc(p, "uCaveC"), 1, CaveLight.bound, 0)
            GL.glUniform1i(loc(p, "uCaveN"), CaveLight.count)
            GL.glUniform4fv(loc(p, "uWater[0]"), 4, lakeU, 0)
            GL.glUniform4fv(loc(p, "uWaterDir[0]"), 4, tubeU, 0)
            GL.glUniform2f(loc(p, "uLakeShape"), World.lakeDepth.toFloat(), World.tubeBendAmp.toFloat())
            GL.glUniform1f(loc(p, "uPipeCut"), 0f)
            GL.glUniform4fv(loc(p, "uCaveA[0]"), CaveLight.SEGS, CaveLight.a, 0)
            GL.glUniform4fv(loc(p, "uCaveB[0]"), CaveLight.SEGS, CaveLight.b, 0)
            GL.glUniform4fv(loc(p, "uHoleA[0]"), 3, CaveLight.holeA, 0)
            GL.glUniform4fv(loc(p, "uHoleB[0]"), 3, CaveLight.holeB, 0)
            u3(p, "uMoon", moonCol[0] * moonI, moonCol[1] * moonI, moonCol[2] * moonI)
            u3(p, "uLampPos", e.lampX.toFloat(), e.lampY.toFloat(), e.lampZ.toFloat()); u3(p, "uLampCol", Palette.lamp); u1(p, "uLampI", e.lampIntensity.toFloat() * lampDay); u1(p, "uLampSoft", feat.lampSoft)
            // Local lights (the nearest pickups) and the trunks that can block them were prepared once for this frame.
            GL.glUniform4fv(loc(p, "uLocalPos[0]"), 4, localLightPositions, 0)
            GL.glUniform4fv(loc(p, "uLocalColor[0]"), 4, localLightColors, 0)
            GL.glUniform4fv(loc(p, "uOcc[0]"), 30, occ, 0)
            u1(p, "uLodBias", feat.lodBias)
            u3(p, "uRedPos", (s.x + behindX * 5).toFloat(), (gy + 3.4).toFloat(), (s.z + behindZ * 5).toFloat())
            u3(p, "uRedCol", Palette.pursuer); u1(p, "uRedI", redI)
            u3(p, "uFloodDir", fdx, fdy, fdz)
            u3(p, "uFloodCol", Palette.pursuer[0] * floodI, Palette.pursuer[1] * floodI, Palette.pursuer[2] * floodI)
            u1(p, "uLights", lights); u1(p, "uRed", red); u3(p, "uRedRim", Palette.pursuerRim)
            GL.glUniform1i(loc(p, "uTex"), 0); GL.glUniform1i(loc(p, "uNorm"), 1); GL.glUniform1i(loc(p, "uRoughTex"), 2)
            GL.glUniform2f(loc(p, "uClip"), clipOn, clipY)
            GL.glUniform1i(loc(p, "uPortal"), 6)   // its own unit, like the shadow map: samplers must never share one
        }



        // The hole of the day gate (x, z, radius): a real round cut in the ground. holeMode 0 = no hole, 1 = the hole shows the other world, -1 = cut only.
        var holeX = 0f; var holeZ = 0f; var holeR = 0f; var holeMode = 0f
        var lensU = .5f; var lensV = .5f; var lensM = 0f
        fun ground() {
            // Ground: snapped to its own vertex lattice so the displaced terrain never shimmers.
            scene(groundProg)
            GL.glUniform4f(loc(groundProg, "uHole"), holeX, holeZ, holeR, holeMode)
            GL.glUniform3f(loc(groundProg, "uHoleLens"), lensU, lensV, lensM)
            GL.glUniform2f(loc(groundProg, "uScreen"), post.targetW.toFloat(), post.targetH.toFloat())
            val gx = Math.round(s.x / GROUND_STEP) * GROUND_STEP; val gz = Math.round(s.z / GROUND_STEP) * GROUND_STEP
            GL.glUniform2f(loc(groundProg, "uOff"), gx, gz)
            worldUniforms(s)
            GL.glUniform4fv(loc(groundProg, "uRamp[0]"), 16, rampU, 0)
            GL.glUniform4fv(loc(groundProg, "uLake[0]"), 4, lakeU, 0)
            GL.glUniform4fv(loc(groundProg, "uTube[0]"), 4, tubeU, 0)
            GL.glUniform2f(loc(groundProg, "uLakeShape"), World.lakeDepth.toFloat(), World.tubeBendAmp.toFloat())
            chA.fill(0f); chB.fill(0f)
            var ch = 0
            for (br in Bridges.all) if (!br.cross && ch < 3) {
                chA[ch * 4] = br.x.toFloat(); chA[ch * 4 + 1] = br.z.toFloat(); chA[ch * 4 + 2] = br.dx.toFloat(); chA[ch * 4 + 3] = br.dz.toFloat()
                chB[ch * 4] = br.len.toFloat(); chB[ch * 4 + 1] = br.bend.toFloat(); chB[ch * 4 + 2] = br.wave.toFloat(); chB[ch * 4 + 3] = br.depth.toFloat()
                ch++
            }
            GL.glUniform4fv(loc(groundProg, "uChA[0]"), 3, chA, 0)
            GL.glUniform4fv(loc(groundProg, "uChB[0]"), 3, chB, 0)
            GL.glUniform1f(loc(groundProg, "uCourseOn"), if (World.courseMode) 1f else 0f)   // the course's own hills and gorges (ReliefPiece)
            GL.glUniform4fv(loc(groundProg, "uRelA[0]"), ReliefPiece.MAX, relA, 0)
            GL.glUniform4fv(loc(groundProg, "uRelB[0]"), ReliefPiece.MAX, relB, 0)
            GL.glUniform1f(loc(groundProg, "uPolarOn"), polarOn)   // a curved course: its hills and gorges follow the curve (PolarGround)
            GL.glUniform4f(loc(groundProg, "uCrAmp"), crAmp[0], crAmp[1], crAmp[2], crAmp[3])
            GL.glUniform4f(loc(groundProg, "uCrK"), crK[0], crK[1], crK[2], crK[3])
            GL.glUniform4f(loc(groundProg, "uCrPh"), crPh[0], crPh[1], crPh[2], crPh[3])
            GL.glUniform1f(loc(groundProg, "uCrR0"), crR0); GL.glUniform1f(loc(groundProg, "uCrBank"), crBank)
            GL.glUniform4fv(loc(groundProg, "uCrF[0]"), PolarGround.MAX_FEATURES, crF, 0)
            material(groundProg, courseGround(), mode = 3, rough = .95f, maps = true, ns = .5f)
            bindMaps(floorTex, floorN, floorR)
            GL.glBindVertexArray(groundVao)
            GL.glDrawElements(GL.GL_TRIANGLES, groundIndexCount, GL.GL_UNSIGNED_SHORT, 0)   // the whole ground (chunk culling dropped: it let the gate rings show through)
            GL.glBindVertexArray(0)
        }
        fun forest() {
            if (!Gallery.shows("trees")) return   // (the element viewer: only the layers of the element on show)
            scene(litProg)
            val g = e.ghostK.toFloat()
            bindMaps(barkTex, barkN, barkR)
            // (the sway is also dropped by the first low-end level: it is not seen while running)
            val sway = feat.wind && e.settings.treeSway && pp.lite < 1
            if (sway) setSway(litProg, TREE_SWAY, 0f, 0f)
            // The merged trunk/roots/limbs are closed outward-facing tubes. Cull their back faces in
            // both normal and ghost rendering so translucent power-ups cannot reveal hidden limb backs.
            GL.glEnable(GL.GL_CULL_FACE)
            GL.glCullFace(GL.GL_BACK)
            if (g > 0f) {
                // Pass 1: establish the nearest merged tree-body surface before the ghost fade.
                GL.glColorMask(false, false, false, false)
                GL.glDepthMask(true)
                GL.glDisable(GL.GL_BLEND)
                material(litProg, Palette.trunk, mode = 4, rough = .8f, maps = true, ns = .75f, uvx = 1.5f, uvy = 7f)
                BODY_KINDS.forEach { kind -> meshes[kind].draw(bufs[kind], counts[kind]) }
                GL.glColorMask(true, true, true, true)

                // Pass 2: shade only the nearest surfaces. Keep depth testing enabled but
                // freeze the prepass depth so transparent batches cannot mask one another.
                GL.glEnable(GL.GL_BLEND)
                GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA)
                GL.glDepthFunc(GL.GL_LEQUAL)
                GL.glDepthMask(false)
                material(litProg, Palette.trunk, Palette.ghostGlow, g * .55f, 1f - g * .34f, mode = 4, rough = .8f, maps = true, ns = .75f, uvx = 1.5f, uvy = 7f)
                BODY_KINDS.forEach { kind -> meshes[kind].draw(bufs[kind], counts[kind]) }
                GL.glDepthMask(true)
                GL.glDepthFunc(GL.GL_LESS)
                GL.glDisable(GL.GL_BLEND)
            } else {
                material(litProg, Palette.trunk, mode = 4, rough = .8f, maps = true, ns = .75f, uvx = 1.5f, uvy = 7f)
                BODY_KINDS.forEach { kind -> meshes[kind].draw(bufs[kind], counts[kind]) }
            }
            // Joined canopy lobes are closed surfaces; back-face culling avoids drawing their hidden sides.
            GL.glEnable(GL.GL_CULL_FACE); GL.glCullFace(GL.GL_BACK)
            material(litProg, Palette.crown, mode = 5, rough = .9f)
            CROWN_KINDS.forEach { kind -> meshes[kind].draw(bufs[kind], counts[kind]) }
            CROWN_FAR_KINDS.forEach { kind -> meshes[kind].draw(bufs[kind], counts[kind]) }
            if (sway) setSway(litProg, 0f, 0f, 0f)    // everything drawn after the trees stays put
            GL.glDisable(GL.GL_CULL_FACE)
        }

        buildSprites(s, e)   // (before the portal pass: the other world shows the very same lights, snow and glows)

        // ---- The day gate: the other world is drawn into its own target, then seen through the hole in the ground ----
        var portalOn = false
        val pg = pgate
        if (pg != null) {
            portal.resize((post.targetW * Visuals.DayGate.PORTAL_SCALE).toInt(), (post.targetH * Visuals.DayGate.PORTAL_SCALE).toInt(), post.linear)
            val gyP = groundHeight(pg.x, pg.z)
            val box = if (portal.ok) holePx else null   // null: the hole is off screen, nothing to draw
            if (box != null) {
                holeX = pg.x.toFloat(); holeZ = pg.z.toFloat()
                holeR = (Visuals.GateRing.RADIUS - Visuals.GateRing.TORUS_TUBE * (Visuals.GateRing.RADIUS / Visuals.GateRing.TORUS_R) * Visuals.DayGate.HOLE_RIM).toFloat()
                // No lens on the membrane: the hole is a plain window onto the other world (lensM stays 0, so the shader's lensK is 1).
                // The lens kick of the crossing itself stays (Effects.gateLens, in the effect pass).
                // The other world is this world mirrored in the ground plane (x, y, z) -> (x, 2 gy - y, z), seen through the hole by the runner's own
                // camera: the very same trees at the very same places hang there upside down (the ones a shockwave took are gone there too, as it
                // is the same set of instances), under the sky of the other time of day. The mirror goes into the matrix, so nothing else changes.
                val refl = FloatArray(16); Matrix.setIdentityM(refl, 0); refl[5] = -1f; refl[13] = (2 * gyP).toFloat()
                Matrix.multiplyMM(vp2, 0, vp, 0, refl, 0)

                // Swap the camera and the palette for this pass, draw, and put everything back.
                val vpMain = vp.copyOf(); val fwdX = camFwdX; val fwdY = camFwdY; val fwdZ = camFwdZ
                System.arraycopy(vp2, 0, vp, 0, 16)
                camFwdY = -camFwdY                       // the camera as the mirrored world sees it: the same position and look, mirrored
                eyeY = (2 * gyP - cam.ey).toFloat()
                clipOn = 1f; clipY = gyP.toFloat()
                GL.glFrontFace(GL.GL_CW)                 // a mirror turns the triangles' winding over
                val wasShadow = shadowActive; shadowActive = false
                // The other time of day: where the day gate leads, or back where it came from (in Survive: its own day or night).
                val inSurvive = surviveOn(s) && s.surviveTime >= 0
                computeSky(if (inSurvive) atSurviveTime(dayCyc, baseCyc, !s.surviveDay)
                    else atSurviveTime(wrapCycle(baseCyc + (1.0 - dayMix) * dayDelta), baseCyc, s.surviveDay))
                GL.glActiveTexture(GL.GL_TEXTURE6); GL.glBindTexture(GL.GL_TEXTURE_2D, 0); GL.glActiveTexture(GL.GL_TEXTURE0)   // never sample what is drawn into
                GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, portal.fbo)
                GL.glViewport(0, 0, portal.w, portal.h)
                // Only the pixels of the hole are ever looked at, so only that box of the target is drawn (and cleared): the hole is full
                // sharpness and the pass costs what the hole covers on screen.
                GL.glEnable(GL.GL_SCISSOR_TEST); GL.glScissor(box[0], box[1], box[2] - box[0], box[3] - box[1])
                GL.glColorMask(true, true, true, true); GL.glDepthMask(true)
                GL.glEnable(GL.GL_DEPTH_TEST); GL.glDisable(GL.GL_BLEND)
                val pc = Palette.mix(fog, sky, .5f).let { if (post.linear) it else Palette.encodeSrgb(it) }
                GL.glClearColor(pc[0], pc[1], pc[2], 1f)
                GL.glClear(GL.GL_COLOR_BUFFER_BIT or GL.GL_DEPTH_BUFFER_BIT)
                drawPortalSky(cam.ex.toFloat(), cam.ey.toFloat(), cam.ez.toFloat(), vpMain)
                holeMode = -1f
                if (e.ghostK > 0) { ground(); forest() } else { forest(); ground(); GL.glUseProgram(litProg) }   // the code that follows (landmarks, black holes, spores) expects litProg bound, not the ground's
                // The rest of the world too, so the mirror is complete: the landmarks, the black holes and spores, the contact shadows and every
                // sprite batch (the lights strung on the trees, snow, pollen, glows, mist). The sprites were built once, for both views.
                mirrorPass = true
                drawLandmarks(s, e)
                mirrorPass = false
                drawBlackHoles(s)
                drawWarpSpores(s)
                if (!feat.shadows && Gallery.shows("shadows")) {
                    GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
                    bindMaps(glowTex, glowTex, glowTex)
                    material(litProg, BLACK, alpha = .6f, mode = 1)
                    meshes[K_SHADOW].draw(bufs[K_SHADOW], counts[K_SHADOW])
                    GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
                }
                beginSprites(mirror = true)
                for (b in spriteBatches) drawSprites(b)
                GL.glDisable(GL.GL_SCISSOR_TEST)
                GL.glFrontFace(GL.GL_CCW); clipOn = 0f
                shadowActive = wasShadow
                System.arraycopy(vpMain, 0, vp, 0, 16)
                camFwdX = fwdX; camFwdY = fwdY; camFwdZ = fwdZ
                eyeX = cam.ex.toFloat(); eyeY = cam.ey.toFloat(); eyeZ = cam.ez.toFloat()
                computeSky(cyc)
                holeMode = 1f
                portalOn = true
            }
        }
        if (!portalOn) holeMode = 0f

        post.bind()
        // Re-establish the full-frame state before clearing. Shadow/depth-only passes
        // and device/driver state carry-over must never leave a clipped or masked strip
        // at the top of the next frame.
        GL.glDisable(GL.GL_SCISSOR_TEST)
        GL.glColorMask(true, true, true, true)
        GL.glDepthMask(true)
        GL.glEnable(GL.GL_DEPTH_TEST)
        GL.glDisable(GL.GL_BLEND)
        val clear = if (post.linear) fog else Palette.encodeSrgb(fog)
        GL.glClearColor(clear[0], clear[1], clear[2], 1f)
        GL.glClear(GL.GL_COLOR_BUFFER_BIT or GL.GL_DEPTH_BUFFER_BIT)
        if (portalOn) { GL.glActiveTexture(GL.GL_TEXTURE6); GL.glBindTexture(GL.GL_TEXTURE_2D, portal.tex); GL.glActiveTexture(GL.GL_TEXTURE0) }
        // Trunks and crowns first, so the ground is shaded only where it shows (ghost trees are blended, they need the ground under them).
        if (e.ghostK > 0) { ground(); forest() } else { forest(); ground(); GL.glUseProgram(litProg) }   // the code that follows (landmarks, black holes, spores) expects litProg bound, not the ground's
        drawWorldRock(s)
        drawLandmarks(s, e)
        drawBlackHoles(s)
        drawWarpSpores(s)

        // Contact shadows: soft dark decals just above the ground (High has real shadows instead).
        if (!feat.shadows && Gallery.shows("shadows")) {
            GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
            bindMaps(glowTex, glowTex, glowTex)
            material(litProg, BLACK, alpha = .6f, mode = 1)
            meshes[K_SHADOW].draw(bufs[K_SHADOW], counts[K_SHADOW])
            GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        }

        drawWorldGlass(s)
        beginSprites()
        for (b in spriteBatches) drawSprites(b)
        orbHaloXray(e)

        post.present(effectState, e.glass, pp)
    }

    /**
     * The pixel box (x0, y0, x1, y1) of the target that the hole of [g] covers on the runner's screen, a few pixels wider; the whole target when
     * a point of the rim is behind the camera; null when the hole is not on screen at all. Uses the main camera's [vp].
     */

    // holeBox's scratch (4.0.9: it built ~80 small arrays and closures every frame a day gate was in view; now none)
    private val holePts = FloatArray(2 * HOLE_N * 3)
    private val holeAcc = FloatArray(4)    // x0, y0, x1, y1 in normalized device coordinates
    private val holeOut = IntArray(4)      // the result: valid until the next call (it is used within the frame only)

    private fun holeTake(x: Float, y: Float, cw: Float) {
        val nx = x / cw; val ny = y / cw
        if (nx < holeAcc[0]) holeAcc[0] = nx; if (nx > holeAcc[2]) holeAcc[2] = nx
        if (ny < holeAcc[1]) holeAcc[1] = ny; if (ny > holeAcc[3]) holeAcc[3] = ny
    }

    /** One edge of the prism (points [a] and [b] in [holePts]): its ends in front of the eye, and where it crosses the near plane. */
    private fun holeEdge(a: Int, b: Int) {
        val p = holePts; val near = .05f
        val aw = p[a * 3 + 2]; val bw = p[b * 3 + 2]
        if (aw >= near) holeTake(p[a * 3], p[a * 3 + 1], aw)
        if (bw >= near) holeTake(p[b * 3], p[b * 3 + 1], bw)
        if ((aw >= near) != (bw >= near)) {
            val t = (near - aw) / (bw - aw)
            holeTake(p[a * 3] + (p[b * 3] - p[a * 3]) * t, p[a * 3 + 1] + (p[b * 3 + 1] - p[a * 3 + 1]) * t, near)
        }
    }

    private fun holeBox(g: DayGate, gy: Double, w: Int, h: Int): IntArray? {
        val r = (Visuals.GateRing.RADIUS - Visuals.GateRing.TORUS_TUBE * (Visuals.GateRing.RADIUS / Visuals.GateRing.TORUS_R) * Visuals.DayGate.HOLE_RIM) * 1.02
        // The height range of the ground inside the ring: the hole lies on it.
        var lo = gy; var hi = gy
        for (i in 0 until 16) for (half in 0..1) {
            val f = if (half == 0) .5 else 1.0
            val y = groundHeight(g.x + cos(i * PI / 8) * r * f, g.z + sin(i * PI / 8) * r * f)
            lo = min(lo, y); hi = max(hi, y)
        }
        lo -= .15; hi += .15
        // The flat prism round the hole in clip space; the part in front of the eye gives the box.
        val n = HOLE_N
        for (i in 0 until 2 * n) {
            val a = (i % n) * 2 * PI / n
            val x = (g.x + cos(a) * r).toFloat(); val y = (if (i < n) lo else hi).toFloat(); val z = (g.z + sin(a) * r).toFloat()
            holePts[i * 3] = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
            holePts[i * 3 + 1] = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
            holePts[i * 3 + 2] = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        }
        holeAcc[0] = Float.MAX_VALUE; holeAcc[1] = Float.MAX_VALUE; holeAcc[2] = -Float.MAX_VALUE; holeAcc[3] = -Float.MAX_VALUE
        for (i in 0 until n) {
            val j = (i + 1) % n
            holeEdge(i, j); holeEdge(n + i, n + j); holeEdge(i, n + i)
        }
        val x0 = holeAcc[0]; val y0 = holeAcc[1]; val x1 = holeAcc[2]; val y1 = holeAcc[3]
        if (x1 < -1f || x0 > 1f || y1 < -1f || y0 > 1f) return null   // behind or beside the view: nothing to draw
        val pad = 8
        val left = (((max(x0, -1f) * .5f + .5f) * w).toInt() - pad).coerceAtLeast(0); val bottom = (((max(y0, -1f) * .5f + .5f) * h).toInt() - pad).coerceAtLeast(0)
        val right = (((min(x1, 1f) * .5f + .5f) * w).toInt() + pad).coerceAtMost(w); val top = (((min(y1, 1f) * .5f + .5f) * h).toInt() + pad).coerceAtMost(h)
        if (right <= left || top <= bottom) return null
        holeOut[0] = left; holeOut[1] = bottom; holeOut[2] = right; holeOut[3] = top
        return holeOut
    }

    /** The other world's sky into the portal target (current palette = the other world's), seen from the runner's camera at ([ex], [ey], [ez]) with [mainVp]. */
    private fun drawPortalSky(ex: Float, ey: Float, ez: Float, mainVp: FloatArray) {
        if (skyProg == -1) skyProg = GlUtil.programOrNull(Shaders.PORTAL_SKY_VS, Shaders.PORTAL_SKY_FS)
        if (skyProg <= 0) return   // the clear colour stays: a flat sky
        if (emptyVao == 0) { val v = IntArray(1); GL.glGenVertexArrays(1, v, 0); emptyVao = v[0] }
        Matrix.invertM(invVp, 0, mainVp, 0)   // the runner's own view: the sky is looked at through the hole, and mirrored in the shader
        GL.glDisable(GL.GL_CULL_FACE)
        fun enc(c: FloatArray) = if (post.linear) c else Palette.encodeSrgb(c)
        val hor = enc(fog); val zen = enc(sky)
        val lc = enc(FloatArray(3) { (moonCol[it] * moonI * .5f).coerceIn(0f, 1f) })
        GL.glUseProgram(skyProg)
        GL.glUniformMatrix4fv(loc(skyProg, "uInvVp"), 1, false, invVp, 0)
        GL.glUniform3f(loc(skyProg, "uEye"), ex, ey, ez)
        GL.glUniform3f(loc(skyProg, "uHorizon"), hor[0], hor[1], hor[2])
        GL.glUniform3f(loc(skyProg, "uZenith"), zen[0], zen[1], zen[2])
        GL.glUniform3f(loc(skyProg, "uLight"), moonDirV[0], moonDirV[1], moonDirV[2])
        GL.glUniform3f(loc(skyProg, "uLightCol"), lc[0], lc[1], lc[2])
        GL.glUniform1f(loc(skyProg, "uNight"), (1.0 - dayLevel).toFloat().coerceIn(0f, 1f))
        GL.glDisable(GL.GL_DEPTH_TEST); GL.glDepthMask(false)
        GL.glBindVertexArray(emptyVao)
        GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)
        GL.glBindVertexArray(0)
        GL.glEnable(GL.GL_DEPTH_TEST); GL.glDepthMask(true)
    }

    /** The day gate near and in front of the camera whose hole is drawn (the other world is rendered for it), or null. */
    private fun portalGateFor(s: Simulation, cam: CameraPose): DayGate? {
        if (!Visuals.DayGate.ON || s.mode != GameMode.FREEROAM || s.warp >= 0) return null
        val fx = cam.tx - cam.ex; val fz = cam.tz - cam.ez; val fl = hypot(fx, fz).coerceAtLeast(1e-6)
        var best: DayGate? = null; var bestD = Visuals.DayGate.PORTAL_SEE
        for (g in engine.dayGates) {
            val dx = g.x - cam.ex; val dz = g.z - cam.ez
            val d = hypot(dx, dz)
            // Looking down into the hole the gate is hardly "in front": keep it while the runner is near, otherwise it has to be ahead.
            if (d < bestD && (d < Visuals.GateRing.RADIUS * 3 || (dx * fx + dz * fz) / fl > -Visuals.GateRing.RADIUS)) { best = g; bestD = d }
        }
        return best
    }

    /** Where the nearest black hole sits on screen, for the lens effect. */
    private fun holeScreen(s: Simulation, cam: CameraPose): FloatArray? {
        if (s.mode != GameMode.FREEROAM || s.warp >= 0) return null
        var best: BlackHole? = null; var bestD = 90.0
        for (h in holesAround(s.x, s.z)) {   // (the lens pull only round an entry; an exit pulls nothing)
            val d = hypot(h.x - cam.ex, h.z - cam.ez)
            if (d < bestD) { best = h; bestD = d }
        }
        val h = best ?: return null
        val cy = groundHeight(h.x, h.z) + HOLE_HEIGHT
        val dist3 = max(.5, sqrt((h.x - cam.ex).pow(2) + (cy - cam.ey).pow(2) + (h.z - cam.ez).pow(2)))
        val px = vp[0] * h.x + vp[4] * cy + vp[8] * h.z + vp[12]
        val py = vp[1] * h.x + vp[5] * cy + vp[9] * h.z + vp[13]
        val pz = vp[2] * h.x + vp[6] * cy + vp[10] * h.z + vp[14]
        val pw = vp[3] * h.x + vp[7] * cy + vp[11] * h.z + vp[15]
        if (pw <= 0f || pz / pw >= 1f) return null
        val rs = .5 * HOLE_RADIUS / dist3 / tan(Math.toRadians(FOV / 2.0))
        val strength = ((85 - dist3) / 60).coerceIn(0.0, 1.0)
        return floatArrayOf(
            (px / pw * .5 + .5).toFloat(),
            (py / pw * .5 + .5).toFloat(),
            rs.toFloat(),
            strength.toFloat()
        )
    }


    // ---- local lights and the trunks that block them ----

    /**
     * Copies the shockwave's cleared trees (Simulation.clearedAt) into the props, the shadow ring and the occluder list. It runs only when
     * the number of cleared trees changes (a few times per run), so the per-frame loops read a plain field instead of hashing a string.
     */
    private fun syncCleared(s: Simulation) {
        val n = s.clearedAt.size
        if (n == clearedSeen) return
        clearedSeen = n
        for (p in cache.values) p.clearedAt = s.clearedAt[p.id] ?: Double.POSITIVE_INFINITY
        for (i in 0 until treeN) treeGoneAt[i] = s.clearedAt[treeIds[i]] ?: Double.POSITIVE_INFINITY
    }

    /**
     * How the shockwave shoves a hit tree away: into the depth, tipped over and torn out of the ground. [k] runs 0..1 through the dissolve and
     * ([bx], [by], [bz]) is the tree's foot. The tree meshes (fillInstances) and its bulbs and light patches (buildXmasLights) use this one
     * matrix, so they can never drift apart.
     */
    private fun shockMatrix(out: FloatArray, s: Simulation, id: String, bx: Double, by: Double, bz: Double, k: Double) {
        val seed = id.length * 31 + id.last().code
        val fx = -sin(s.heading); val fz = -cos(s.heading)
        val push = k.pow(1.4) * (34 + hash(seed, 7, 404) * 16)
        val lift = sin(min(1.0, k * 2.6) * PI * .5) * (1.6 + hash(seed, 8, 405) * 2.2) * min(1.0, k * 1.8)
        val tip = min(1.0, k * 1.8) * (.7 + hash(seed, 9, 406) * .7)
        val sk = 1 - smoothRange(k, .8, 1.0)
        val lat = (bx - s.x) * cos(s.heading) - (bz - s.z) * sin(s.heading)
        val side = max(-1.0, min(1.0, lat / 9)) * push * .3
        Matrix.setIdentityM(out, 0)
        Matrix.translateM(out, 0, (bx + fx * push + cos(s.heading) * side).toFloat(), (by + lift).toFloat(), (bz + fz * push - sin(s.heading) * side).toFloat())
        Matrix.rotateM(out, 0, Math.toDegrees(tip).toFloat(), fz.toFloat(), 0f, (-fx).toFloat())
        Matrix.scaleM(out, 0, sk.toFloat(), sk.toFloat(), sk.toFloat())
        Matrix.translateM(out, 0, (-bx).toFloat(), (-by).toFloat(), (-bz).toFloat())
    }

    /** Writes up to six trunks closest to the segment a-b (within 11 m) into occluder slot [slot]. Trunks the shockwave has taken away are skipped. */
    private fun pickOccluders(slot: Int, now: Double, ax: Double, az: Double, bx: Double, bz: Double) {
        java.util.Arrays.fill(pickD, 1e9); java.util.Arrays.fill(pickI, -1)
        val dx = bx - ax; val dz = bz - az
        val len2 = max(dx * dx + dz * dz, 1e-4)
        for (i in 0 until treeN) {
            val tx = treeX[i] - ax; val tz = treeZ[i] - az
            val h = ((tx * dx + tz * dz) / len2).coerceIn(0.0, 1.0)
            val ex = tx - dx * h; val ez = tz - dz * h
            val d = sqrt(ex * ex + ez * ez)
            if (d >= pickD[5] || d > 11.0 || now >= treeGoneAt[i]) continue
            var k = 5
            while (k > 0 && pickD[k - 1] > d) { pickD[k] = pickD[k - 1]; pickI[k] = pickI[k - 1]; k-- }
            pickD[k] = d; pickI[k] = i
        }
        val base = slot * 6 * 4
        for (j in 0 until 6) {
            val i = pickI[j]
            occ[base + j * 4] = if (i >= 0) treeX[i] else 0f
            occ[base + j * 4 + 1] = if (i >= 0) treeZ[i] else 0f
            occ[base + j * 4 + 2] = if (i >= 0) treeR[i] else 0f
            occ[base + j * 4 + 3] = 0f
        }
    }

    /**
     * The nearest pickups light their surroundings (a taken orb keeps its light while it flies in and fades), and the
     * lamp and each of those lights get the list of trunks that can block them.
     */
    private fun updateLocalLights(s: Simulation, e: GameEngine, cam: CameraPose) {
        java.util.Arrays.fill(localLightPositions, 0f)
        java.util.Arrays.fill(localLightColors, 0f)
        java.util.Arrays.fill(occ, 0f)
        // The orb of the Follow mode lights its surroundings (the ground and the trunks) just like a power-up does: it takes the first slot.
        val slot0 = if (followOrbShown(s)) 1 else 0
        val lightCount = (if (feat.rank >= 2) 4 else if (feat.rank >= 1) 2 else 1) - slot0
        val baseIntensity = if (feat.rank >= 2) 19f else if (feat.rank >= 1) 13f else 8f
        val lightRadius = if (feat.rank >= 2) 15.5f else if (feat.rank >= 1) 14f else 12.5f
        // Nearest `lightCount` orbs within 23 m, ascending by squared distance (ties keep list order, as the old stable sort did).
        var picked = 0
        val orbList = e.orbs
        if (slot0 == 1) {
            val fdist = hypot(s.foDrawX - cam.ex, s.foDrawZ - cam.ez)
            localLightPositions[0] = s.foDrawX.toFloat()
            localLightPositions[1] = (groundHeight(s.foDrawX, s.foDrawZ) + 1.15).toFloat()
            localLightPositions[2] = s.foDrawZ.toFloat()
            localLightPositions[3] = baseIntensity * (1.0 + 0.5 * orbGhostAlpha(s) + 1.2 * s.foAlert + 0.14 * s.foPulse).toFloat() * (1.0 - fdist / 48.0).coerceIn(0.0, 1.0).toFloat()   // it is always ahead, a good way off: a longer reach
            val ft = Palette.followOrb
            localLightColors[0] = ft[0]; localLightColors[1] = ft[1]; localLightColors[2] = ft[2]; localLightColors[3] = lightRadius * (1f + 0.35f * s.foAlert.toFloat())   // nearly caught: the light swells
            pickOccluders(0, s.elapsed, s.foDrawX, s.foDrawZ, cam.ex, cam.ez)
        }
        if (lightCount > 0) for (oi in 0 until orbList.size) {
            if (orbList[oi].taken != null) continue   // a picked-up power-up gives no light
            val op = orbList[oi].p
            val dx = op.x - cam.ex
            val dz = op.z - cam.ez
            val d2 = dx * dx + dz * dz
            val dist = sqrt(dx * dx + dz * dz)
            if (dist >= 23.0) continue
            if (picked == lightCount && d2 >= litD2[picked - 1]) continue
            var k = if (picked < lightCount) picked++ else picked - 1
            while (k > 0 && litD2[k - 1] > d2) { litD2[k] = litD2[k - 1]; litIdx[k] = litIdx[k - 1]; litDist[k] = litDist[k - 1]; k-- }
            litD2[k] = d2; litIdx[k] = oi; litDist[k] = dist
        }
        for (index in 0 until picked) {
            val orbState = orbList[litIdx[index]]
            val px = orbState.p.x
            val pz = orbState.p.z
            val py = groundHeight(px, pz) + 1.15
            val distanceFade = (1.0 - (litDist[index] / 23.0)).coerceIn(0.0, 1.0).toFloat()
            val offset = (index + slot0) * 4
            localLightPositions[offset] = px.toFloat()
            localLightPositions[offset + 1] = py.toFloat()
            localLightPositions[offset + 2] = pz.toFloat()
            localLightPositions[offset + 3] = baseIntensity * distanceFade   // steady: no pulse, no fade-in
            val tint = orbColor(orbState.p.type)
            localLightColors[offset] = tint[0]; localLightColors[offset + 1] = tint[1]; localLightColors[offset + 2] = tint[2]
            localLightColors[offset + 3] = lightRadius
            pickOccluders(index + slot0, s.elapsed, px, pz, cam.ex, cam.ez)
        }
        pickOccluders(4, s.elapsed, e.lampX, e.lampZ, cam.ex, cam.ez)
    }

    private fun clockHours(): Double {
        val now = System.currentTimeMillis()
        if (now - clockStamp >= 1000L || now < clockStamp) {
            clockStamp = now
            clockValue = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) + it.get(Calendar.MINUTE) / 60.0 }
        }
        return clockValue
    }

    private fun farFade(x: Double, z: Double, s: Simulation, a: Double, b: Double) = 1.0 - smoothRange(hypot(x - s.x, z - s.z), a, b)

    // ---- graphics tiers ----
    private fun setSway(p: Int, a: Float, b: Float, c: Float) = GL.glUniform3f(loc(p, "uSway"), a, b, c)

    /** Switches tier: effect chain, shaders, shadow map, round shapes. Anything that fails drops one tier instead of crashing. */
    /** A fresh glow texture of the tier's profile. Each sprite element gets its own copy so they can be changed independently. */
    private fun makeGlowTexture(smooth: Boolean): Int =
        if (smooth) GlUtil.smoothGlowTexture { r ->
            val s = r * r * (3f - 2f * r)
            .62f * (1f - s).toDouble().pow(.9).toFloat() + .38f * kotlin.math.exp(-(r / .12f) * (r / .12f))
        } else GlUtil.glowTexture(floatArrayOf(0f, .2f, 1f), intArrayOf(255, 153, 0))

    private fun rebuildSpriteTextures(smooth: Boolean) {
        val old = intArrayOf(orbHaloTex, forestLightTex, pollenGlowTex, pollenCoreTex, mistTex).filter { it != 0 }.toIntArray()
        if (old.isNotEmpty()) GL.glDeleteTextures(old.size, old, 0)
        orbHaloTex = makeGlowTexture(smooth); forestLightTex = makeGlowTexture(smooth)
        pollenGlowTex = makeGlowTexture(smooth); pollenCoreTex = makeGlowTexture(smooth); mistTex = makeGlowTexture(smooth)
    }

    private fun applyQuality(q: Quality) {
        var f = post.configure(Features(q))
        while (true) {
            val defs = f.litDefines()
            val lp = GlUtil.programOrNull(Shaders.LIT_VS, Shaders.litFs(defs))
            val gp = if (lp != 0) GlUtil.programOrNull(Shaders.GROUND_VS, Shaders.litFs(defs)) else 0
            var sm: ShadowMap? = null; var sp = 0
            var ok = lp != 0 && gp != 0
            if (ok && f.shadows) {
                sm = ShadowMap(f.shadowRes, 1).also { it.create() }
                sp = GlUtil.programOrNull(Shaders.SHADOW_VS, Shaders.SHADOW_FS)
                if (!sm.ok || sp == 0) { sm.release(); sm = null; if (sp != 0) GL.glDeleteProgram(sp); ok = false }
            }
            if (ok) {
                GL.glDeleteProgram(litProg); GL.glDeleteProgram(groundProg)
                if (shadowProg != 0) GL.glDeleteProgram(shadowProg)
                shadow?.release()
                litProg = lp; groundProg = gp; shadowProg = sp; shadow = sm; feat = f
                shadowValid = false   // a fresh (empty) shadow map must be drawn before it is used
                break
            }
            if (lp != 0) GL.glDeleteProgram(lp)
            if (gp != 0) GL.glDeleteProgram(gp)
            if (f.quality == Quality.LOW) { feat = f; break }
            f = post.configure(Features(Quality.values()[f.quality.ordinal - 1]))
        }
        locs.clear()
        rebuildTierMeshes(feat)
        glowTex = if (feat.smoothMeshes) glowSmooth else glowLow
        rebuildSpriteTextures(feat.smoothMeshes)
        appliedQuality = q
        // A tier the device could not reach must not be retried every frame.
        if (feat.quality.ordinal < q.ordinal) qualityCap = feat.quality
    }

    /** Low keeps the faceted web look; Medium and up get smooth, finely tessellated round shapes and shapely trees. */
    private fun rebuildTierMeshes(f: Features) {
        meshEpoch++
        val flat = !f.smoothMeshes
        val old = (BODY_KINDS + CROWN_KINDS + CROWN_FAR_KINDS + intArrayOf(K_ROOT, K_BRANCH)).distinct().map { meshes[it] }
        val nearDetail = if (flat) CROWN_NEAR_SUBDIVISIONS else f.crownNearDetail
        val farDetail = if (flat) CROWN_FAR_SUBDIVISIONS else f.crownFarDetail
        for (variant in 0..2) {
            for (shape in 0 until SHAPES) meshes[bodyKind(variant, shape)] = Mesh(Geo.treeBody(f.lifelikeTrees, variant = variant, shape = shape), MAX_PROPS)
            meshes[CROWN_KINDS[variant]] = Mesh(Geo.treeCanopy(nearDetail, variant = variant), MAX_PROPS)
            meshes[CROWN_FAR_KINDS[variant]] = Mesh(Geo.treeCanopy(nearDetail, farDetail, variant), MAX_PROPS)
        }
        meshes[K_ROOT] = Mesh(Geo.flatQuad(), 1)
        meshes[K_BRANCH] = Mesh(Geo.flatQuad(), 1)
        shadowTreeBodies.forEach { it?.release() }
        shadowTreeBodies = Array(3 * SHAPES) { i -> if (f.shadows) Mesh(Geo.treeBody(true, shadow = true, variant = i / SHAPES, shape = i % SHAPES), MAX_PROPS) else null }
        for (m in old) m.release()
        // Rings and posts: round on Medium and up.
        val oldRound = arrayListOf(cyl, torusA, torusB, torusC)
        if (f.smoothMeshes) {
            cyl = Mesh(Geo.cylinder(.5f, .5f, 1f, 20, 1), 4)
            torusA = Mesh(Geo.torus(2.4f, Visuals.GateRing.TORUS_TUBE.toFloat(), 16, 80), GATE_MAX); torusB = Mesh(Geo.torus(1.5f, .08f, 12, 64), 4); torusC = Mesh(Geo.torus(.8f, .1f, 12, 48), 4)
        } else {
            cyl = Mesh(Geo.cylinder(.5f, .5f, 1f, 8, 1), 4)
            torusA = Mesh(Geo.torus(2.4f, Visuals.GateRing.TORUS_TUBE.toFloat(), 8, 40), GATE_MAX); torusB = Mesh(Geo.torus(1.5f, .08f, 6, 28), 4); torusC = Mesh(Geo.torus(.8f, .1f, 6, 24), 4)
        }
        for (m in oldRound) m.release()
    }

    /** Key-light shadow (solid parts only) centred on the runner. */
    private fun shadowPass(sm: ShadowMap, cam: CameraPose) {
        GL.glUseProgram(shadowProg)
        GL.glUniform1f(loc(shadowProg, "uTime"), animT.toFloat())
        GL.glUniform2f(loc(shadowProg, "uCamXZ"), cam.ex.toFloat(), cam.ez.toFloat())
        GL.glUniform2f(loc(shadowProg, "uFade"), SHADOW_FADE_START, SHADOW_FADE_END)
        val ext = feat.shadowExtent
        // Centred on the runner, never ahead along the heading: the map's coverage does not change when he turns.
        sm.update(0, cam.ex.toFloat(), 1f, cam.ez.toFloat(), moonDirV, ext)
        sm.begin(0)
        GL.glUniformMatrix4fv(loc(shadowProg, "uLightVP"), 1, false, sm.vp[0], 0)
        // Crowns are NOT drawn into the shadow map: how much light the foliage lets through is the world-fixed sun-gap field
        // (SUN_GAP_FN in Shaders.kt), the same for ground, trunks and the beams. The map only holds the solid parts.
        // Shadows (and so the light beams) do not follow the wind: the light stays fixed.
        GL.glUniform3f(loc(shadowProg, "uSway"), 0f, 0f, 0f)
        // the cave's roof and the bridges cast real shadows (their vertices are in world space: no distance shrinking for them)
        GL.glUniform2f(loc(shadowProg, "uFade"), 1e8f, 2e8f)
        if (com.weaveracer.game.sim.Cave.active) worldMeshes[com.weaveracer.game.sim.Cave.hill]?.drawOne(identity)
        for (br in Bridges.all) worldMeshes[br]?.drawOne(identity)
        GL.glUniform2f(loc(shadowProg, "uFade"), SHADOW_FADE_START, SHADOW_FADE_END)
        for (i in BODY_KINDS.indices) {
            val kind = BODY_KINDS[i]
            shadowTreeBodies[i]?.draw(bufs[kind], shadowCounts[kind])
        }
        sm.end()
    }

    // ---- single primitives ----
    private fun distSq(x: Double, y: Double, z: Double): Double {
        val c = engine.camera
        val dx = x - c.ex; val dy = y - c.ey; val dz = z - c.ez
        return dx * dx + dy * dy + dz * dz
    }

    /** A power-up sphere is under 1 m across: beyond 20 m the 320-triangle sphere, beyond 55 m the 80-triangle one is indistinguishable. */
    private fun orbMesh(x: Double, y: Double, z: Double): Mesh {
        val d2 = distSq(x, y, z)
        return if (d2 < 20.0 * 20.0) orb else if (d2 < 55.0 * 55.0) orbMid else orbLo
    }

    /** Each course its own ground and rock: a tint over the palette's (Forest mossy, Wave sandy, Gorge slate, Canyon red). */
    private val tints = arrayOf(floatArrayOf(.90f, 1.08f, .88f), floatArrayOf(1.14f, 1.04f, .82f), floatArrayOf(.88f, .95f, 1.12f), floatArrayOf(1.22f, .90f, .74f))
    private val tinted = Palette.ground.copyOf()
    private fun courseGround(): FloatArray {
        if (!World.courseMode) return Palette.ground
        val t = tints[RaceTrack.index.coerceIn(0, 3)]
        for (i in tinted.indices) tinted[i] = Palette.ground[i] * (if (i < 3) t[i] else 1f)
        return tinted
    }

    private val moods = arrayOf(floatArrayOf(.85f, 1.12f, .92f), floatArrayOf(1.18f, 1.06f, .84f), floatArrayOf(.80f, .92f, 1.18f), floatArrayOf(1.30f, .94f, .76f))

    private data class FarBridge(val bridge: Bridge)

    private fun uploadOne(mesh: Mesh, m: FloatArray) {
        mesh.drawOne(m)
    }

    private fun prim(mesh: Mesh, par: FloatArray, lx: Double, ly: Double, lz: Double, rx: Double, ry: Double, rz: Double, sx: Double, sy: Double, sz: Double) {
        Mat.compose(tmpL, 0, lx, ly, lz, rx, ry, rz, Mat.XYZ, sx, sy, sz)
        Matrix.multiplyMM(tmpM, 0, par, 0, tmpL, 0)
        uploadOne(mesh, tmpM)
    }

    private fun place(out: FloatArray, x: Double, y: Double, z: Double, rx: Double = 0.0, ry: Double = 0.0, rz: Double = 0.0, s: Double = 1.0) =
        Mat.compose(out, 0, x, y, z, rx, ry, rz, Mat.XYZ, s, s, s)

    private fun additiveVeil(color: FloatArray, alpha: Float, tex: Int, par: FloatArray, sx: Double, sy: Double, lx: Double = 0.0, ly: Double = 0.0, lz: Double = 0.0, rz: Double = 0.0, fogOn: Float = 1f) {
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE); GL.glDepthMask(false)
        bindMaps(tex, tex, tex)
        material(litProg, color, alpha = alpha, mode = 1, fogOn = fogOn)
        prim(quad, par, lx, ly, lz, 0.0, 0.0, rz, sx, sy, 1.0)
        GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        bindMaps(barkTex, barkN, barkR)
    }

    // ---- the orbs keep their colours in another universe -------------------------------------
    // The universe's hue is a rotation of the whole picture in the effect pass (Shaders: hue). The orbs' colours are rotated the
    // other way before they are drawn, so they come out as they are: a power-up is known by its colour in every universe (4.1.0).
    private var hueNow = 0.0
    private val hueKept = java.util.IdentityHashMap<FloatArray, FloatArray>()

    /** [c] turned by minus the universe's hue (the same Rodrigues rotation about the grey axis as the shader's), or [c] itself at 0. */
    private fun keepHue(c: FloatArray): FloatArray {
        val h = hueNow
        if (abs(h) < 1e-4) return c
        val o = hueKept.getOrPut(c) { FloatArray(3) }
        val ch = cos(-h).toFloat(); val sh = sin(-h).toFloat(); val k = 0.57735026f
        val d = k * (c[0] + c[1] + c[2]) * (1f - ch)
        o[0] = c[0] * ch + k * (c[2] - c[1]) * sh + k * d   // cross(k, c) = k * (c.z - c.y, c.x - c.z, c.y - c.x)
        o[1] = c[1] * ch + k * (c[0] - c[2]) * sh + k * d
        o[2] = c[2] * ch + k * (c[1] - c[0]) * sh + k * d
        return o
    }

    private fun orbColor(t: PowerUpType) = when (t) { PowerUpType.FREEZER -> Palette.freezer; PowerUpType.GHOST -> Palette.ghost; PowerUpType.SHOCKWAVE -> Palette.shock; PowerUpType.BOOST -> Palette.boost }
    /**
     * Reads every orb colour once a frame, drawn or not. The colours are read live (GameStudio sees a number as live only if the game reads it every frame;
     * otherwise a change restarts the view): the ripple and Follow colours would be read only while that very orb is on screen, so a colour dragged in the
     * studio would restart the preview again and again.
     */
    private var orbColourSum = 0f
    private fun touchOrbColours() {
        orbColourSum = Palette.freezer[0] + Palette.ghost[0] + Palette.shock[0] + Palette.boost[0] + Palette.followOrb[0] +
            Palette.freezerVeil[0] + Palette.ghostVeil[0] + Palette.shockVeil[0] + Palette.boostVeil[0] + Palette.followVeil[0]
    }
    /** The colour of the ripples inside an orb's glass: one for each power-up (and Palette.followVeil for the Follow orb). */
    private fun orbVeil(t: PowerUpType) = when (t) { PowerUpType.FREEZER -> Palette.freezerVeil; PowerUpType.GHOST -> Palette.ghostVeil; PowerUpType.SHOCKWAVE -> Palette.shockVeil; PowerUpType.BOOST -> Palette.boostVeil }

    /**
     * The power-up glass spheres (still, translucent, nothing inside them) and the gate ring. Everything about them is in Visuals.
     * The relics (spore spiral, fairy ring) are drawn by drawRelics; the lantern and the gate frames are not drawn.
     */
    private fun drawLandmarks(s: Simulation, e: GameEngine) {
        touchOrbColours()
        val flow = Visuals.OrbSphere.ON && Visuals.OrbSphere.FLOW && orbProg != 0
        if (flow && Gallery.shows("orbs")) drawFlowOrbs(e)
        if (Visuals.OrbSphere.ON && !flow) for (o in e.orbs) {
            if (o.taken != null) continue
            val col = keepHue(orbColor(o.p.type))
            val py = groundHeight(o.p.x, o.p.z) + Visuals.OrbSphere.HEIGHT
            // A translucent glass-like sphere: alpha blending, no depth write, front faces only.
            GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
            GL.glEnable(GL.GL_CULL_FACE); GL.glCullFace(GL.GL_BACK)
            material(litProg, col, col, Visuals.OrbSphere.EMISSIVE, alpha = Visuals.OrbSphere.ALPHA, rough = Visuals.OrbSphere.ROUGH)
            place(parent, o.p.x, py, o.p.z, 0.0, 0.0, 0.0, Visuals.OrbSphere.SIZE)
            uploadOne(orbMesh(o.p.x, py, o.p.z), parent)
            GL.glDisable(GL.GL_CULL_FACE); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        }
        if (Gallery.shows("relics")) drawRelics(s, e)
        // The gates exist (and work) in Freeroam; each one is shown as a plain ring.
        if (!Visuals.GateRing.ON || s.mode != GameMode.FREEROAM) return
        material(litProg, Palette.ember, mode = 2, fogOn = 0f)   // no fog on the ring itself: it must stay visible in the mist
        val k = Visuals.GateRing.RADIUS / Visuals.GateRing.TORUS_R   // torusA is built with radius TORUS_R; scale it to the drawn ring
        var n = 0
        for (g in e.gates) {
            if (n >= GATE_MAX) break
            place(parent, g.x, groundHeight(g.x, g.z), g.z, 0.0, g.angle, 0.0)
            // The torus already lies in the local XY plane, so with no tilt it stands upright (the runner goes through it along the
            // gate's normal, as in passGate). Its lowest point (tube included) floats GateRing.GAP above the ground.
            Mat.compose(tmpL, 0, 0.0, Visuals.GateRing.RADIUS + Visuals.GateRing.TORUS_TUBE * k + Visuals.GateRing.GAP, 0.0, 0.0, 0.0, 0.0, Mat.XYZ, k, k, k)
            Matrix.multiplyMM(tmpM, 0, parent, 0, tmpL, 0)
            gateBuf.position(n * 16); gateBuf.put(tmpM, 0, 16)
            n++
        }
        gateBuf.position(0)
        if (Gallery.shows("gates")) torusA.draw(gateBuf, n)   // one draw for every gate (draw() ignores n == 0)
        if (Gallery.shows("daygates")) drawDayGates(e)
    }

    /** How far a picked-up power-up is into its fade-out: 0 while it is still there, 1 once it is gone (the engine keeps it .25 s). */
    private fun pickupK(s: Simulation, o: Orb): Double {
        val t = o.taken ?: return 0.0
        return ((s.elapsed - t) / .25).coerceIn(0.0, 1.0)
    }

    /** The height of the Follow orb's centre: it rises and sinks ([Visuals.OrbSphere.FOLLOW_BOB]; purely visual, the simulation has no height), and its halo follows the same bob. */
    private fun followOrbY(s: Simulation) = groundHeight(s.foDrawX, s.foDrawZ) + Visuals.OrbSphere.HEIGHT + sin(animT * Visuals.OrbSphere.FOLLOW_BOB_SPEED) * Visuals.OrbSphere.FOLLOW_BOB

    private var mirrorPass = false   // true while the day gate's mirrored world draws its landmarks: no x-ray there

    /**
     * The Ghost power-up's "x-ray": while it is on, the trees are see-through, so the power-up orbs and the Follow orb behind them are seen through the
     * wood too (they were hidden by the trunks' depth). Only then: 0 without the Ghost. It dims as the effect runs out (from 1 to GHOST_XRAY_END_DIM over
     * the effect) and fades away with the trees' own fade (ghostK, the last 1.6 s), so it never pops off.
     */
    private fun orbXray(e: GameEngine): Float = ghostXray(e.ghostK, e.sim.powerUp, e.sim.powerUpTime).toFloat()

    /** The orbs' halos behind the wood during the Ghost: the same sprites once more, only where something is in front of them, at the x-ray strength. */
    private fun orbHaloXray(e: GameEngine) {
        val k = orbXray(e)
        val b = bOrbHalo
        if (k <= 0f || b.count == 0) return
        for (i in 0 until b.count) b.data.put(i * 10 + 8, b.data.get(i * 10 + 8) * k * XRAY_ALPHA)
        GL.glDepthFunc(GL.GL_GREATER)          // only the parts hidden behind a trunk (the visible parts are already drawn)
        drawSprites(b)
        GL.glDepthFunc(GL.GL_LESS)
    }

    /** The power-up spheres: glass with slowly morphing, rippling veils inside (see Shaders.ORB_FS). */
    private fun drawFlowOrbs(e: GameEngine) {
        drawFlowOrbsPass(e, 1f)
        val k = if (!mirrorPass) orbXray(e) else 0f   // (not in the day gate's mirrored world)
        if (k > 0f) {
            // The Ghost's x-ray (orbXray): the spheres once more, only where the wood hides them, faded by the x-ray strength.
            GL.glDepthFunc(GL.GL_GREATER)
            drawFlowOrbsPass(e, k * XRAY_ALPHA)
            GL.glDepthFunc(GL.GL_LESS)
        }
    }

    private fun drawFlowOrbsPass(e: GameEngine, fadeMul: Float) {
        val sim = e.sim
        val follow = followOrbShown(sim)      // the red orb of the Follow mode: the same sphere, red
        val rivals = sim.mode.pod   // the pods (mine and the rivals') are orbs like the Follow orb (below)
        var any = follow || rivals
        for (o in e.orbs) if (o.taken == null || pickupK(sim, o) < 1.0) { any = true; break }
        if (!any) return
        val p = orbProg
        val cam = engine.camera
        GL.glUseProgram(p)
        GL.glUniformMatrix4fv(loc(p, "uVP"), 1, false, vp, 0)
        u3(p, "uCam", cam.ex.toFloat(), cam.ey.toFloat(), cam.ez.toFloat())
        u3(p, "uFog", fog); u1(p, "uFogNear", fogNear); u1(p, "uFogFar", fogFar); u1(p, "uEncode", encode)
        u1(p, "uT", animT.toFloat()); u1(p, "uSteps", (4 + min(feat.rank, 2)).toFloat())
        u1(p, "uGlow", Visuals.OrbSphere.EMISSIVE * .8f); u1(p, "uAlpha", Visuals.OrbSphere.ALPHA); u1(p, "uFade", fadeMul)
        u1(p, "uInk", 0f)   // the power-up orbs have no black ink; only the Follow orb does (below)
        // Premultiplied: the veils and rim add light, the glass body darkens a little. No depth write, front faces only.
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
        // A pod's orb: whole (the Follow orb's look in its colour: glass, lemon ripples, black ink), or, just hit by another pod, slid apart sideways into a
        // green and a purple half and back together, once: the caught Follow orb of Woodland Weave Run ([spread] 0 -> 1 -> 0).
        fun podOrb(x: Double, oy: Double, z: Double, heading: Double, size: Double, spread: Double, colour: FloatArray, dim: Float) {
            if (spread < .02) {
                u3(p, "uColor", keepHue(colour)); u3(p, "uVeil", keepHue(Palette.followVeil))
                u1(p, "uInk", 1f); u1(p, "uFade", dim * fadeMul)
                place(parent, x, oy, z, 0.0, 0.0, 0.0, size)
                uploadOne(orbMesh(x, oy, z), parent)
            } else {
                val rx = cos(heading); val rz = -sin(heading)
                for (i in 0 until ORB_SLICES) {
                    val off = (if (i == 0) -1.0 else 1.0) * size * spread
                    val ox = x + rx * off; val oz = z + rz * off
                    u3(p, "uColor", keepHue(if (i == 0) Palette.ghost else Palette.shock)); u3(p, "uVeil", keepHue(if (i == 0) Palette.ghostVeil else Palette.shockVeil))
                    u1(p, "uInk", 0f); u1(p, "uFade", (1.0 - .35 * spread).toFloat() * dim * fadeMul)
                    place(parent, ox, oy, oz, 0.0, 0.0, 0.0, size)
                    uploadOne(orbMesh(ox, oy, oz), parent)
                }
            }
            u1(p, "uInk", 1f); u1(p, "uFade", fadeMul)
        }
        GL.glEnable(GL.GL_CULL_FACE); GL.glCullFace(GL.GL_BACK)
        for (o in e.orbs) {
            val k = pickupK(sim, o)
            if (k >= 1.0) continue
            u3(p, "uColor", keepHue(orbColor(o.p.type))); u3(p, "uVeil", keepHue(orbVeil(o.p.type)))
            // Picked up: it swells and fades over the quarter second the engine keeps it (it used to vanish at once).
            u1(p, "uFade", (1.0 - k).let { it * it }.toFloat() * fadeMul)
            val py = groundHeight(o.p.x, o.p.z) + Visuals.OrbSphere.HEIGHT
            place(parent, o.p.x, py, o.p.z, 0.0, 0.0, 0.0, Visuals.OrbSphere.SIZE * (1.0 + .5 * k))
            uploadOne(orbMesh(o.p.x, py, o.p.z), parent)
        }
        u1(p, "uFade", fadeMul)
        if (follow) {
            val py = followOrbY(sim)
            val ck = orbCatchK(sim)
            if (ck < 0.0) {
                u3(p, "uColor", keepHue(Palette.followOrb)); u3(p, "uVeil", keepHue(Palette.followVeil))
                u1(p, "uInk", 1f)   // black ink flows in the red glass as well as the ripples
                place(parent, sim.foDrawX, py, sim.foDrawZ, 0.0, 0.0, 0.0, Visuals.OrbSphere.SIZE)
                uploadOne(orbMesh(sim.foDrawX, py, sim.foDrawZ), parent)
                u1(p, "uInk", 0f)
            } else {
                // Caught: the orb slides apart sideways into green and purple slices ONCE and back together (one smooth out-and-in, no jitter);
                // when it has formed again the lens kicks and it runs off (the simulation). Only the orb glitches.
                val rx = cos(sim.heading); val rz = -sin(sim.heading)
                val spread = orbCatchSpread(sim)                                                  // 0 -> 1 -> 0
                for (i in 0 until ORB_SLICES) {
                    val off = (if (i == 0) -1.0 else 1.0) * Visuals.OrbSphere.SIZE * spread   // one sphere-radius each way: half of each copy sticks out of the orb
                    val ox = sim.foDrawX + rx * off; val oz = sim.foDrawZ + rz * off
                    // (a caught orb slides apart into a ghost-coloured and a shock-coloured half, each with that orb's ripples)
                    val ripple = if (spread < .08) Palette.followVeil else if (i == 0) Palette.ghostVeil else Palette.shockVeil
                    u3(p, "uColor", keepHue(if (spread < .08) Palette.followOrb else if (i == 0) Palette.ghost else Palette.shock)); u3(p, "uVeil", keepHue(ripple))
                    u1(p, "uFade", (1.0 - .35 * spread).toFloat() * fadeMul)
                    u1(p, "uInk", if (spread < .08) 1f else 0f)   // (the red orb keeps its ink until it has slid apart into the green and purple halves)
                    place(parent, ox, py, oz, 0.0, 0.0, 0.0, Visuals.OrbSphere.SIZE)
                    uploadOne(orbMesh(ox, py, oz), parent)
                }
                u1(p, "uFade", fadeMul); u1(p, "uInk", 0f)
            }
        }
        if (rivals && !e.ownOrbHidden) {
            // my own orb: the camera is behind it (the same look, my colour from the settings, or from the start list in a race with friends)
            u3(p, "uColor", keepHue(Palette.orbChoices[e.myOrbColour.mod(Palette.orbChoices.size)])); u3(p, "uVeil", keepHue(Palette.followVeil))
            u1(p, "uInk", 1f); u1(p, "uFade", fadeMul)
            val oy = ownOrbY(e)
            podOrb(sim.x, oy, sim.z, sim.heading, RIVAL_ORB_SIZE * (if (sim.race.turbo > 0) 1.2 else 1.0), orbCatchSpread(sim),
                Palette.orbChoices[e.myOrbColour.mod(Palette.orbChoices.size)], 1f)
        }
        if (rivals) for (rv in sim.rivals) {
            if (hypot(rv.x - sim.x, rv.z - sim.z) > RIVAL_SEE) continue
            // the Follow orb's own look in the rival's colour: glass, lemon ripples, black ink; boosting it swells; one that is out is faint
            // (one that has just been hit slides apart like a caught Follow orb)
            val oy = rivalOrbY(rv)
            podOrb(rv.x, oy, rv.z, rv.heading, RIVAL_ORB_SIZE * (if (rv.race.turbo > 0) 1.2 else 1.0), podSlide(rv.caughtT), rivalColour(rv), if (rv.out) .3f else 1f)
        }
        u1(p, "uFade", fadeMul); u1(p, "uInk", 0f)
        GL.glDisable(GL.GL_CULL_FACE); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        GL.glUseProgram(litProg)   // the code that follows sets litProg's uniforms without binding it again
    }

    /** The black holes: a plain black body and a tilted accretion veil (three faint glows turning slowly), exactly as before. */
    private fun drawBlackHoles(s: Simulation) {
        if (s.mode != GameMode.FREEROAM || s.warp >= 0 || !Gallery.shows("holes")) return   // (in the hole: none drawn, as before 4.1.0)
        val t = s.elapsed
        var i = 0
        // entries and exits (4.1.0); the exit he has just come out of is left out until he is clear of it (he stands in its black body)
        for (h in holesAround(s.x, s.z)) {
            val d = hypot(h.x - s.x, h.z - s.z)
            if (d >= HOLE_SEE) continue
            if (i >= Visuals.BlackHole.MAX_VISIBLE) break
            val y = groundHeight(h.x, h.z) + HOLE_HEIGHT + sin(t * .6 + i) * Visuals.BlackHole.BOB
            if (Visuals.BlackHole.BODY) {
                // The body: pure black and untouched by fog, so it reads from far away.
                material(litProg, BLACK, mode = 2, fogOn = 0f)
                place(parent, h.x, y, h.z, 0.0, 0.0, 0.0, HOLE_RADIUS)
                uploadOne(if (distSq(h.x, y, h.z) < 50.0 * 50.0) holeBody else holeMid, parent)
            }
            if (Visuals.BlackHole.VEILS) {
                // A tilted accretion veil: three faint, soft glows turning slowly.
                Mat.compose(parent, 0, h.x, y, h.z, 1.2 + sin(t * .2 + i) * .12, 0.0, .35 + sin(t * .15 + i * 2) * .1, Mat.XYZ, 1.0, 1.0, 1.0)
                for (r in holeRingColors.indices) {
                    val spin = t * (.9 - r * .28) * (if (r % 2 == 1) -1 else 1)
                    additiveVeil(holeRingColors[r], Visuals.BlackHole.RING_ALPHA[r], ringTex, parent, Visuals.BlackHole.RING_SIZE[r], Visuals.BlackHole.RING_SIZE[r], rz = spin, fogOn = 0f)
                }
            }
            i++
        }
    }

    /** The warp's dots (the relics of the wormhole are gone; the dots stay, as before). */
    private fun drawWarpSpores(s: Simulation) {
        if (!Visuals.BlackHole.WARP_SPORES) return
        val w = warpEnvelope(s)
        if (w <= .002) return
        if (wormBase.isEmpty()) wormBase = paintSpores(WORM_COUNTS, 0)
        emitSpores(WORM_COUNTS, wormBase, s, s.elapsed, w, 0, .85) { _, _ -> 1.0 }
    }

    /** Euler rotation (z, then y, then x) with the sines and cosines supplied, so a whole sheet or ring computes them once. */
    private fun eulerApplyCs(v: DoubleArray, cx: Double, sx: Double, cy: Double, sy: Double, cz: Double, sz: Double) {
        var x = v[0]; var y = v[1]; var z = v[2]
        var nx = x * cz - y * sz; var ny = x * sz + y * cz; x = nx; y = ny
        nx = x * cy + z * sy; val nz = -x * sy + z * cy; x = nx; z = nz
        ny = y * cx - z * sx; val nz2 = y * sx + z * cx; y = ny; z = nz2
        v[0] = x; v[1] = y; v[2] = z
    }

    private fun wrap(anchor: Double, centre: Double) = centre + ((((anchor - centre) % WINDOW) + WINDOW * 1.5) % WINDOW) - WINDOW / 2
    private fun bounce(u: Double, h: Double): Double = when {
        u < .45 -> { val k = u / .45; h * (1 - k * k) }
        u < .75 -> { val k = (u - .45) / .3; h * .35 * 4 * k * (1 - k) }
        u < .92 -> { val k = (u - .75) / .17; h * .12 * 4 * k * (1 - k) }
        else -> { val k = (u - .92) / .08; h * .04 * 4 * k * (1 - k) }
    }

    private fun paintSpores(counts: IntArray, seed: Int): FloatArray {
        val total = counts[0] + counts[1] * SHEET_N * SHEET_N + counts[2] * RING_N
        val out = FloatArray(total * 3)
        for (i in 0 until total) {
            val group = i / 40
            val mono = rnd((group + seed * 17).toDouble(), 41.0) < .45
            val ci = floor(rnd(if (mono) (group + seed * 17).toDouble() else (i + seed * 1000).toDouble(), 42.0) * 8).toInt()
            val c = Palette.odd[min(7, ci)]
            out[i * 3] = c[0]; out[i * 3 + 1] = c[1]; out[i * 3 + 2] = c[2]
        }
        return out
    }

    private fun emitSpores(counts: IntArray, base: FloatArray, s: Simulation, t: Double, w: Double, seed: Int, size: Double, reveal: (Int, Int) -> Double) {
        var n = 0
        val sz = size * tan(Math.toRadians(FOV / 2.0))
        val col = FloatArray(3)
        fun put(x: Double, y: Double, z: Double, light: Double) {
            if (n * 3 + 2 >= base.size) return
            val f = (light * w).toFloat()
            col[0] = base[n * 3] * f; col[1] = base[n * 3 + 1] * f; col[2] = base[n * 3 + 2] * f
            bWarpSpores.add(x, y, z, sz, sz, col, 1.0)
            n++
        }
        val off = seed * 1000.0
        for (i in 0 until counts[0]) {
            val period = 3.4 + rnd(i + off, 21.0) * 2.6
            val tau = t / period + rnd(i + off, 22.0) * 10
            val cycle = floor(tau); val u = tau - cycle
            val key = i * 7 + cycle * 131 + off
            val x = wrap(rnd(key, 23.0) * 4000, s.x) + sin(t * 1.3 + i) * .4
            val z = wrap(rnd(key, 24.0) * 4000, s.z) + cos(t * 1.1 + i) * .4
            val height = 5 + rnd(key, 25.0) * 11
            put(x, groundHeight(x, z) + .15 + bounce(u, height), z, min(1.0, u * 10) * min(1.0, (1 - u) * 6) * reveal(0, i))
        }
        val v = DoubleArray(3)
        for (sh in 0 until counts[1]) {
            val ax = wrap(rnd(sh + off, 31.0) * 4000, s.x); val az = wrap(rnd(sh + off, 32.0) * 4000, s.z)
            val ay = groundHeight(ax, az) + 3 + rnd(sh + off, 33.0) * 8
            val ex = rnd(sh + off, 34.0) * 6.3 + t * .05; val ey = rnd(sh + off, 35.0) * 6.3; val ez = rnd(sh + off, 36.0) * 6.3 + t * .04
            val shown = reveal(1, sh)
            val cx = cos(ex); val sx = sin(ex); val cy = cos(ey); val sy = sin(ey); val cz = cos(ez); val sz = sin(ez)
            for (gx in 0 until SHEET_N) for (gz in 0 until SHEET_N) {
                val lx = (gx - (SHEET_N - 1) / 2.0) * 1.1; val lz = (gz - (SHEET_N - 1) / 2.0) * 1.1
                val ripple = sin(hypot(lx, lz) * .9 - t * 2.4 + sh) * .8 + sin(lx * .6 + t * 1.1) * .3
                v[0] = lx; v[1] = ripple; v[2] = lz; eulerApplyCs(v, cx, sx, cy, sy, cz, sz)
                put(ax + v[0], ay + v[1], az + v[2], (.75 + sin(t * 2 + gx * .7 + gz * .5) * .25) * shown)
            }
        }
        for (r in 0 until counts[2]) {
            val ax = wrap(rnd(r + off, 51.0) * 4000, s.x); val az = wrap(rnd(r + off, 52.0) * 4000, s.z)
            val ay = groundHeight(ax, az) + 2 + rnd(r + off, 53.0) * 10
            val ex = rnd(r + off, 54.0) * 6.3; val ey = rnd(r + off, 55.0) * 6.3 + t * .1; val ez = rnd(r + off, 56.0) * 6.3
            val rad = 2.4 + rnd(r + off, 57.0) * 2 + sin(t * .8 + r) * .9
            val shown = reveal(2, r)
            val cx = cos(ex); val sx = sin(ex); val cy = cos(ey); val sy = sin(ey); val cz = cos(ez); val sz = sin(ez)
            for (k in 0 until RING_N) {
                val a = (k.toDouble() / RING_N) * PI * 2 + t * (.6 + r * .15) * (if (r % 2 == 1) -1 else 1)
                val rise = if (r % 2 == 1) (k.toDouble() / RING_N - .5) * 5 else sin(k * .9 + t * 2) * .35
                v[0] = cos(a) * rad; v[1] = rise; v[2] = sin(a) * rad; eulerApplyCs(v, cx, sx, cy, sy, cz, sz)
                put(ax + v[0], ay + v[1], az + v[2], (.8 + sin(t * 3 + k) * .2) * shown)
            }
        }
    }

    // ---- per-frame instance assembly (culling, crown LOD, shockwave dissolve) ----
    private fun isCrownKind(kind: Int): Boolean = kind in CROWN_KINDS || kind in CROWN_FAR_KINDS
    private fun farCrownKind(kind: Int): Int {
        val variant = CROWN_KINDS.indexOf(kind)
        return if (variant >= 0) CROWN_FAR_KINDS[variant] else kind
    }

    private fun emit(kind: Int, src: FloatArray, off: Int) {
        val b = bufs[kind]
        b.position(counts[kind] * 16); b.put(src, off, 16); counts[kind]++
    }

    /** The left, right, bottom, top and near planes of the view [m] (column-major), pointing inwards. */
    private fun frustumPlanes(m: FloatArray, out: FloatArray) {
        for (p in 0 until 5) {
            val row = p / 2; val sign = if (p % 2 == 0) 1f else -1f
            for (c in 0..3) out[p * 4 + c] = m[c * 4 + 3] + sign * m[c * 4 + row]
        }
    }

    /** False only when the box lies wholly outside one of the planes. */
    private fun boxInView(pl: FloatArray, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float): Boolean {
        for (p in 0 until 5) {
            val a = pl[p * 4]; val b = pl[p * 4 + 1]; val c = pl[p * 4 + 2]
            if (a * (if (a >= 0) x1 else x0) + b * (if (b >= 0) y1 else y0) + c * (if (c >= 0) z1 else z0) + pl[p * 4 + 3] < 0f) return false
        }
        return true
    }

    private fun treeInView(p: Prop): Boolean {
        val box = p.box
        if (p.boxEpoch != meshEpoch) {
            box[0] = Float.MAX_VALUE; box[1] = Float.MAX_VALUE; box[2] = Float.MAX_VALUE
            box[3] = -Float.MAX_VALUE; box[4] = -Float.MAX_VALUE; box[5] = -Float.MAX_VALUE
            for (i in p.kinds.indices) {
                val local = meshes[farCrownKind(p.kinds[i])].bounds
                if (local[0] > local[3]) continue
                val o = i * 16
                for (corner in 0..7) {
                    val x = local[if (corner and 1 == 0) 0 else 3]; val y = local[if (corner and 2 == 0) 1 else 4]; val z = local[if (corner and 4 == 0) 2 else 5]
                    for (a in 0..2) {
                        val v = p.m[o + a] * x + p.m[o + 4 + a] * y + p.m[o + 8 + a] * z + p.m[o + 12 + a]
                        box[a] = min(box[a], v); box[a + 3] = max(box[a + 3], v)
                    }
                }
            }
            p.boxEpoch = meshEpoch
        }
        val r = CULL_MARGIN
        if (boxInView(viewPlanes, box[0] - r, box[1] - r, box[2] - r, box[3] + r, box[4] + r, box[5] + r)) return true
        return mirrorInView && boxInView(mirrorPlanes, box[0] - r, box[1] - r, box[2] - r, box[3] + r, box[4] + r, box[5] + r)
    }

    private fun fillInstances(s: Simulation, cam: CameraPose, shadowDue: Boolean) {
        counts.fill(0)
        val fwx = cam.tx - cam.ex; val fwz = cam.tz - cam.ez
        val fl = hypot(fwx, fwz).coerceAtLeast(1e-6)
        val reach = FOG_END + 8 + Gallery.fogPush + racePush(false)
        frustumPlanes(vp, viewPlanes)
        for (b in depthBuckets) b.clear()
        for (p in props) {
            p.offScreen = false
            val dx = p.x - cam.ex; val dz = p.z - cam.ez
            val dist = sqrt(dx * dx + dz * dz)
            if (dist > reach) continue
            if (cullBehind && (dx * fwx + dz * fwz) / fl < -12) continue
            if (thinnedFar(p, dist, reach)) continue   // (low-end level 3: every other tree out in the fog edge is not drawn, its shadow stays below)
            val age = s.elapsed - p.clearedAt   // -infinity for a tree the shockwave never touched
            if (age >= SHOCKWAVE_DISSOLVE) continue
            // A tree the wave is throwing about leaves its box, so it is always drawn.
            if (age < 0 && !treeInView(p)) { p.offScreen = true; continue }
            depthBuckets[(dist / reach * depthBuckets.size).toInt().coerceIn(0, depthBuckets.size - 1)].add(p)
        }
        // Near trees first: what they cover is rejected by the depth test before it is shaded.
        for (bucket in depthBuckets) for (p in bucket) {
            var dissolving = false; var k = 0.0
            val age = s.elapsed - p.clearedAt
            if (age >= 0) { dissolving = true; k = min(1.0, age / SHOCKWAVE_DISSOLVE) }
            if (!dissolving) {
                for (i in p.kinds.indices) {
                    val kind = p.kinds[i]
                    emit(farCrownKind(kind), p.m, i * 16)
                }
                continue
            }
            // The wave shoves it into the depth, tips it over and rips it out of the ground.
            shockMatrix(tg, s, p.id, p.m[12].toDouble(), p.m[13].toDouble(), p.m[14].toDouble(), k)
            for (i in p.kinds.indices) {
                val kd = p.kinds[i]
                if (kd == K_SHADOW) {
                    // The contact-shadow disc lies flat on the ground: tipped over with the tree it would stand up as a dark wall.
                    // It stays where it is and shrinks away at the start of the dissolve.
                    val f = (1 - smoothRange(k, 0.0, .5)).toFloat()
                    if (f <= 0f) continue
                    System.arraycopy(p.m, i * 16, tmp2, 0, 16)
                    for (j in 0..2) { tmp2[j] *= f; tmp2[8 + j] *= f }
                    emit(farCrownKind(kd), tmp2, 0)
                    continue
                }
                Matrix.multiplyMM(tmp2, 0, tg, 0, p.m, i * 16)
                emit(farCrownKind(kd), tmp2, 0)
            }
        }
        // Shadow casters beyond the view. The light shines from ahead, so a tree 60 m away still throws its shadow (and a
        // dark gap in the beams) over the ground near the runner. Culling such trees with the visible set made that shadow
        // pop into the beams the moment the tree came into view. They are added here for the shadow map only.
        System.arraycopy(counts, 0, visCounts, 0, KINDS)
        val vis = visCounts
        val lx = moonDirV[0].toDouble(); val lz = moonDirV[2].toDouble()
        val ll = hypot(lx, lz).coerceAtLeast(1e-6)
        val extraReach = SHADOW_FADE_END + 4.0   // beyond this the casters have faded away completely
        val sideMax = feat.shadowExtent + 8.0   // beyond this sideways (crown radius included) a tree cannot touch the shadow map
        if (!shadowDue) return   // the shadow map is not redrawn this frame: skip collecting its casters
        for (pass in 0..1) {
            // Pass 0: the playable window (minus what is already in the visible set). Pass 1: the shadow ring, never drawn otherwise.
            for (p in (if (pass == 0) props else shadowRing)) {
                val dx = p.x - cam.ex; val dz = p.z - cam.ez
                val dist = sqrt(dx * dx + dz * dz)
                if (pass == 1 && pp.lite >= 2 && thinBit(p) == 1) continue   // (low-end level 2: half the trees that only cast shadows from beyond the window; the same half every frame, so no shadow flickers)
                val offScreen = pass == 0 && p.offScreen   // would be in the view's set but for the view itself: casts exactly as if it were
                if (pass == 0 && !offScreen && dist <= reach && !thinnedFar(p, dist, reach) && (!cullBehind || (dx * fwx + dz * fwz) / fl >= -12)) continue   // already in the visible set
                // A tree the shockwave has taken away casts no shadow from the window or the shadow ring either (a visible dissolving
                // tree is in the visible set above, moved). One still standing, even if already marked for the wave, keeps its shadow.
                if (s.elapsed >= p.clearedAt) continue
                if (!offScreen) {
                    if (dist > extraReach) continue
                    if ((dx * lx + dz * lz) / (ll * dist.coerceAtLeast(1e-6)) < .2) continue   // only trees on the light's side matter
                    if (abs(-dx * lz + dz * lx) / ll > sideMax) continue
                }
                for (i in p.kinds.indices) {
                    val kd = p.kinds[i]
                    if (kd == K_SHADOW || isCrownKind(kd)) continue   // foliage: see the world-fixed sun-gap field
                    emit(kd, p.m, i * 16)
                }
            }
        }
        System.arraycopy(counts, 0, shadowCounts, 0, KINDS)
        System.arraycopy(vis, 0, counts, 0, KINDS)
    }

    /** A fixed half of the trees, picked by where they stand (not by their order, which changes as the window moves). */
    private fun thinBit(p: Prop): Int = (p.x * 7.31 + p.z * 13.17).toInt() and 1

    /** Low-end level 3: the far edge of the fog (beyond 85% of the reach) draws only half of its trees; they still cast their shadow. */
    private fun thinnedFar(p: Prop, dist: Double, reach: Double): Boolean = pp.lite >= 3 && dist > reach * 0.85 && thinBit(p) == 1

    private fun smoothRange(x: Double, a: Double, b: Double): Double {
        if (x <= a) return 0.0
        if (x >= b) return 1.0
        val t = (x - a) / (b - a)
        return t * t * (3 - 2 * t)
    }

    // ---- sprites ----
    private fun buildSprites(s: Simulation, e: GameEngine) {
        bForestLights.clear(); bPollenGlow.clear(); bPollenCore.clear(); bMist.clear(); bOrbHalo.clear(); bHoleGlow.clear(); bSnowGlow.clear()
        bRace.clear(); bRaceFlat.clear()
        val t = s.elapsed
        if (s.mode.pod && !Gallery.active) { buildRace(s, e, t); buildWorldSprites(s, t) }
        // (the element viewer builds only the sprites of the layers on show; outside it every layer is on)
        if (Visuals.ForestLights.ON && Gallery.shows("lights")) buildForestLights(s, e, t)
        // Christmas: the falling snow is part of the air, the bulbs belong to the pines (so a single pine in the element viewer has them too)
        if (Gallery.shows("atmos")) { if (xmas) buildSnow(s, t) else if (Visuals.Pollen.ON) buildPollen(s, e, t) }
        if (xmas && Gallery.shows("trees")) buildXmasLights(s, t)
        if (Visuals.OrbHalo.ON && Gallery.shows("orbs")) buildOrbHalos(e)
        if (Visuals.Mist.ON && Gallery.shows("atmos")) buildMist(s, t)
        if (Visuals.BlackHole.GLOW && Gallery.shows("holes")) buildBlackHoleGlow(s, t)
        if (Visuals.GateRing.ON && Visuals.GateRing.GLOW && Gallery.shows("gates")) buildGateGlow(s, e, t)
        if (Visuals.DayGate.ON && Gallery.shows("daygates")) buildDayGateGlow(s, e, t)
        if (Visuals.Relic.ON && Gallery.shows("relics")) buildRelicSprites(s, e, t)
    }

    // ---- the open world: the ground's features, the rock, the water, the tubes (0.3.0) ----
    /** The ramps and lakes near the player for the ground shader (the same as World's: the ground there has the same shape). */
    private fun worldUniforms(s: Simulation) {
        if (relEpoch != RaceTrack.epoch) {   // (a new course: its pieces of ground, and everything the near features were)
            relEpoch = RaceTrack.epoch; featX = 1e9
            relA.fill(0f); relB.fill(0f)
            for ((i, p) in RaceTrack.course.reliefs.withIndex()) {
                relA[i * 4] = p.x.toFloat(); relA[i * 4 + 1] = p.z.toFloat(); relA[i * 4 + 2] = p.dx.toFloat(); relA[i * 4 + 3] = p.dz.toFloat()
                relB[i * 4] = p.half.toFloat(); relB[i * 4 + 1] = p.height.toFloat(); relB[i * 4 + 2] = if (p.gorge) 1f else 0f
            }
            crAmp.fill(0f); crK.fill(0f); crPh.fill(0f); crF.fill(0f)
            for (i in 0 until PolarGround.MAX_FEATURES) crF[i * 4 + 3] = -1f
            val pol = RaceTrack.course.polar
            polarOn = if (pol != null) 1f else 0f; crBank = pol?.bank?.toFloat() ?: 0f
            if (pol != null) {
                for ((i, h) in pol.harm.withIndex()) { if (i >= 4) break; crAmp[i] = h.amp.toFloat(); crK[i] = h.k.toFloat(); crPh[i] = h.phase.toFloat() }
                crR0 = pol.r0.toFloat()
                for ((i, f) in RaceTrack.course.polarRelief.withIndex()) {
                    if (i >= PolarGround.MAX_FEATURES) break
                    crF[i * 4] = f.center.toFloat(); crF[i * 4 + 1] = f.half.toFloat(); crF[i * 4 + 2] = f.height.toFloat(); crF[i * 4 + 3] = if (f.joined) 2f else if (f.gorge) 1f else (f.off / 100.0).toFloat()
                }
            }
        }
        if (!s.mode.pod) { if (featX < 1e8) { rampU.fill(0f); lakeU.fill(0f); tubeU.fill(0f); featX = 1e9 }; return }
        if (hypot(s.x - featX, s.z - featZ) < 20.0) return
        featX = s.x; featZ = s.z
        rampU.fill(0f); lakeU.fill(0f); tubeU.fill(0f)
        for ((i, r) in World.rampsNear(s.x, s.z, 170.0, 16).withIndex()) {
            rampU[i * 4] = r.x.toFloat(); rampU[i * 4 + 1] = r.z.toFloat(); rampU[i * 4 + 2] = r.dx.toFloat(); rampU[i * 4 + 3] = r.dz.toFloat()
        }
        for ((i, k) in World.lakesNear(s.x, s.z, 150.0, 4).withIndex()) {
            lakeU[i * 4] = k.x.toFloat(); lakeU[i * 4 + 1] = k.z.toFloat(); lakeU[i * 4 + 2] = k.r.toFloat(); lakeU[i * 4 + 3] = k.level.toFloat()
            tubeU[i * 4] = k.dx.toFloat(); tubeU[i * 4 + 1] = k.dz.toFloat(); tubeU[i * 4 + 2] = if (k.tube) 1f else 0f; tubeU[i * 4 + 3] = (k.tubeLen / 2).toFloat()
        }
    }

    private data class TubeMouth(val k: com.weaveracer.game.sim.Lake, val end: Int)

    /** The ground-textured hills (the ridges', the lake tubes' ends) and canyon walls near the player (their meshes made the first time; those left far behind freed). */
    private fun drawWorldRock(s: Simulation) {
        if (!s.mode.pod || Gallery.active) return
        val near = ArrayList<Any>()
        for (rg in World.ridgesNear(s.x, s.z, 170.0)) near.add(rg.hill)
        near.addAll(World.canyonsNear(s.x, s.z, 170.0))
        for (k in World.lakesNear(s.x, s.z, 170.0, 4)) if (k.tube) { near.add(k); near.addAll(k.hills); near.add(TubeMouth(k, 0)); near.add(TubeMouth(k, 1)) }   // (the lake itself keeps its tube's glass mesh)
        for (a in com.weaveracer.game.sim.Arches.current) {
            val i = RaceTrack.indexAt(a.s)
            val d = kotlin.math.hypot(s.x - RaceTrack.xs[i], s.z - RaceTrack.zs[i])
            if (d < 160.0) near.add(a) else if (d < 340.0) near.add("far" to a)
        }
        if (com.weaveracer.game.sim.Cave.active) {   // two levels of detail, none far away
            val i = RaceTrack.indexAt(com.weaveracer.game.sim.Cave.S0 + com.weaveracer.game.sim.Cave.LEN / 2)
            val d = kotlin.math.hypot(s.x - RaceTrack.xs[i], s.z - RaceTrack.zs[i])
            val h = com.weaveracer.game.sim.Cave.hill   // (keyed by the hill: each course its own mesh)
            if (d < 150.0) near.add(h) else if (d < 320.0) near.add("far" to h)
        }
        for (br in Bridges.all) {
            val d = kotlin.math.hypot(s.x - br.x, s.z - br.z)
            if (d < 130.0) near.add(br) else if (d < 320.0) near.add(FarBridge(br))
        }
        val drop = worldMeshes.keys.filter { it !in near }
        for (k in drop) worldMeshes.remove(k)?.release()
        // 1.9.6: the hills and canyon walls are ground: the ground's own material and maps (their texture coordinates are the ground's, world x, z / 4.5)
        material(litProg, courseGround(), mode = 3, rough = .95f, maps = true, ns = .5f)
        bindMaps(floorTex, floorN, floorR)
        for (f in near) {
            if (f is Lake) continue
            val m = worldMeshes.getOrPut(f) { Mesh(if (f is TubeMouth) WorldGeo.tubeMouth(f.k, f.end) else if (f is com.weaveracer.game.sim.Arch) WorldGeo.arch(f, false) else if (f is Pair<*, *> && f.second is com.weaveracer.game.sim.Arch) WorldGeo.arch(f.second as com.weaveracer.game.sim.Arch, true) else if (f is com.weaveracer.game.sim.CaveHill) WorldGeo.cave() else if (f is Pair<*, *>) WorldGeo.cave(true) else if (f is Bridge) WorldGeo.bridge(f) else if (f is FarBridge) WorldGeo.bridge(f.bridge, true) else if (f is Hill) WorldGeo.hill(f) else WorldGeo.canyon(f as Canyon), 1) }
            uploadOne(m, identity)
        }
    }

    /** The water of the lakes, the tubes' glass and rings (blended: after everything solid). */
    private fun drawWorldGlass(s: Simulation) {
        if (!s.mode.pod || Gallery.active) return
        val lakes = World.lakesNear(s.x, s.z, 170.0, 4)
        if (lakes.isEmpty()) return
        val disk = diskMesh ?: Mesh(WorldGeo.disk(), 1).also { diskMesh = it }
        val ring = ringMesh ?: Mesh(Geo.torus(1f, .012f, 8, 72), 1).also { ringMesh = it }
        GL.glUseProgram(litProg)
        // the rings first (solid metal), then the glass and the water over them
        material(litProg, Palette.ringMetal, rough = .35f, metal = .7f)
        if (s.race.tubeOn) GL.glUniform4f(loc(litProg, "uOrbClear"), s.x.toFloat(), (s.race.y + com.weaveracer.game.sim.Tube.LIFT).toFloat(), s.z.toFloat(), 1f)
        for (k in lakes) if (k.tube) for (p in WorldGeo.tubeRings(k)) {
            val (c, way, rt, up) = World.tubeFrame(k, p[0]); val sc = TUBE_R + .05
            for (i in 0..2) { parent[i] = (rt[i] * sc).toFloat(); parent[4 + i] = (up[i] * sc).toFloat(); parent[8 + i] = way[i].toFloat(); parent[12 + i] = c[i].toFloat() }
            parent[3] = 0f; parent[7] = 0f; parent[11] = 0f; parent[15] = 1f
            uploadOne(ring, parent)
        }
        val blue = mouthRing ?: Mesh(Geo.torus(1f, .028f, 10, 96), 1).also { mouthRing = it }
        material(litProg, Palette.raceLeft, mode = 2)
        for (k in lakes) if (k.tube) for (u in doubleArrayOf(0.0, k.tubeLen)) {
            val (c, way, rt, up) = World.tubeFrame(k, u); val sc = TUBE_R + .25
            for (i in 0..2) { parent[i] = (rt[i] * sc).toFloat(); parent[4 + i] = (up[i] * sc).toFloat(); parent[8 + i] = (way[i] * sc * .5).toFloat(); parent[12 + i] = c[i].toFloat() }
            parent[3] = 0f; parent[7] = 0f; parent[11] = 0f; parent[15] = 1f
            uploadOne(blue, parent)
        }
        GL.glUniform4f(loc(litProg, "uOrbClear"), 0f, 0f, 0f, 0f)
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
        GL.glDisable(GL.GL_CULL_FACE)   // (2.2.0: the glass is seen from inside too)
        material(litProg, Palette.glass, alpha = .16f, rough = .05f)
        for (k in lakes) if (k.tube) worldMeshes[k]?.let { uploadOne(it, identity) } ?: uploadOne(Mesh(WorldGeo.tube(k), 1).also { worldMeshes[k] = it }, identity)
        material(litProg, Palette.water, alpha = .82f, rough = .08f)
        GL.glUniform1f(loc(litProg, "uPipeCut"), 1f)   // (the water is not drawn inside a tube)
        for (k in lakes) {
            Mat.compose(parent, 0, k.x, k.level, k.z, 0.0, 0.0, 0.0, Mat.XYZ, k.r, 1.0, k.r)
            uploadOne(disk, parent)
        }
        GL.glUniform1f(loc(litProg, "uPipeCut"), 0f)
        GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /**
     * The open world's sprites: the waterfalls (streaks falling down a curtain, spray at its foot) over the ridges' mouths and down the
     * canyons' walls, and a row of amber lights on each ramp's lip, so a ramp is seen in the mist before it is reached.
     */
    private fun buildWorldSprites(s: Simulation, t: Double) {
        for (rg in World.ridgesNear(s.x, s.z, 150.0)) if (rg.falls) slopeFall(s, t, rg)
        for (c in World.canyonsNear(s.x, s.z, 150.0)) for ((u, side) in c.falls) canyonFall(s, t, c, u, side)
        for (r in World.rampsNear(s.x, s.z, 120.0, 16)) {
            val lx = r.x + r.dx * RAMP_LEN; val lz = r.z + r.dz * RAMP_LEN
            for (k in -2..2) {   // (1.9.6: the row spans the wider ramp: 3.6 m apart)
                val px = lx + r.dz * k * (RAMP_HALF / 2.5) - r.dx * .3; val pz = lz - r.dx * k * (RAMP_HALF / 2.5) - r.dz * .3
                val g = groundHeight(px, pz) + .25
                bRace.add(px, g, pz, .9, .9, Palette.rampLight, .55 + .35 * sin(t * 6 + k), .25)
            }
        }
    }

    /**
     * A waterfall down a hill's flank (1.5.0; it was a curtain hung over the tunnel's mouth): streaks run down the slope from the crown's
     * shoulder to the foot, each column following the skin's own height, and the spray stands where the stream ends (the pod rides through it).
     */
    private fun slopeFall(s: Simulation, t: Double, rg: Ridge) {
        val hl = rg.hill
        val u0 = rg.fallU
        if (hypot(hl.x + hl.dx * u0 - s.x, hl.z + hl.dz * u0 - s.z) > 140) return
        val sd = rg.fallSide.toDouble()
        val rx = hl.dz * sd; val rz = -hl.dx * sd           // across, towards the fall's side
        val bTop = hl.flat + 1.0
        val bFoot = hl.widthAt(u0) - 3.0
        var col = 0
        var d = -2.1
        while (d <= 2.1) {
            val u = u0 + d
            for (k in 0 until 4) {
                val p = (t * 0.2 + hash(col, 5, 91) + k * 0.25) % 1.0
                val b = bTop + (bFoot - bTop) * p
                val px = hl.x + hl.dx * u + rx * b; val pz = hl.z + hl.dz * u + rz * b
                val y = WorldGeo.skinY(hl, u, b, px, pz) + 0.7
                bRace.add(px, y, pz, .5, 1.5, Palette.fall, .34, y - groundHeight(px, pz))
            }
            d += .7; col++
        }
        for (k in 0 until 5) {
            val u = u0 + (k - 2) * 1.2
            val px = hl.x + hl.dx * u + rx * bFoot; val pz = hl.z + hl.dz * u + rz * bFoot
            bRace.add(px, groundHeight(px, pz) + 1.0 + .4 * sin(t * 2 + k), pz, 4.5, 3.0, Palette.spray, .16)
        }
    }

    /**
     * A waterfall down a canyon wall's inner face (1.9.6: the wall is a bank now, a curtain hung straight down would float in front of it): streaks run down
     * the face from its top to the floor, each column following the wall's own height, and the spray stands at its foot (the pod rides through it).
     */
    private fun canyonFall(s: Simulation, t: Double, c: Canyon, u0: Double, side: Int) {
        val off0 = c.offset(u0)
        if (hypot(c.x + c.dx * u0 + c.dz * off0 - s.x, c.z + c.dz * u0 - c.dx * off0 - s.z) > 140) return
        val sd = side.toDouble()
        var col = 0
        var d = -2.1
        while (d <= 2.1) {
            val u = u0 + d
            val off = c.offset(u)
            for (k in 0 until 4) {
                val p = (t * 0.2 + hash(col, 7, 91) + k * 0.25) % 1.0
                val o = CANYON_FACE * (1.0 - p)                     // from the top of the face (p = 0) down to its foot
                val lat = off + sd * (CANYON_HALF + o)
                val px = c.x + c.dx * u + c.dz * lat; val pz = c.z + c.dz * u - c.dx * lat
                val y = groundHeight(px, pz) + World.skinOver(World.canyonWall(o) * World.canyonEnd(u)) + 0.5
                bRace.add(px - c.dz * sd * 0.3, y, pz + c.dx * sd * 0.3, .5, 1.5, Palette.fall, .34, y - groundHeight(px, pz))
            }
            d += .7; col++
        }
        for (k in 0 until 5) {
            val u = u0 + (k - 2) * 1.2
            val lat = c.offset(u) + sd * (CANYON_HALF + 0.6)
            val px = c.x + c.dx * u + c.dz * lat; val pz = c.z + c.dz * u - c.dx * lat
            bRace.add(px, groundHeight(px, pz) + 1.0 + .4 * sin(t * 2 + k), pz, 4.5, 3.0, Palette.spray, .16)
        }
    }

    /** One waterfall curtain: centred at (x, z) on the ground, spread [half] m along (ax, az), falling from [h] m. */
    private fun curtain(s: Simulation, t: Double, x: Double, z: Double, ax: Double, az: Double, half: Double, h: Double, seed: Int) {
        if (hypot(x - s.x, z - s.z) > 140) return
        val g = groundHeight(x, z)
        var l = -half
        var col = 0
        while (l <= half) {
            val px = x + ax * l; val pz = z + az * l
            val ph = hash(seed, col, 77) * h
            for (k in 0 until 4) {
                val y = g + h - ((t * 9.0 + ph + k * h / 4) % h)
                bRace.add(px, y, pz, .45, 1.9, Palette.fall, .32, y - g)
            }
            l += .7; col++
        }
        // the spray at its foot
        for (k in 0 until 5) {
            val px = x + ax * (k - 2) * half * .4; val pz = z + az * (k - 2) * half * .4
            bRace.add(px, g + 1.0 + .4 * sin(t * 2 + k), pz, 4.5, 3.0, Palette.spray, .16)
        }
    }

    // ---- the Race mode: the course and the pod (0.1.0) ----
    /**
     * The course as lights: a clear continuous edge glow on both sides (a running wave of brightness sweeps along it, ahead
     * of the pod, so the speed is felt), the start line and the boost pads as glowing patches on the ground, and the pod itself: its two
     * engines ahead (their exhaust glowing, orange and bigger while boosting), the crackling beam between them and the cables back to the cockpit.
     */
    private fun buildRace(s: Simulation, e: GameEngine, t: Double) {
        val tr = RaceTrack
        val r = s.race
        val here = tr.along[r.index]
        val course = s.mode == GameMode.RACE   // (the free ride has no course: no edge lights, start line or pads)
        // the course's edge: one faint, continuous glow along each side (soft sprites set so close that they run into a strip; a slow wave of brightness
        // sweeps along it ahead of the pod, so the speed is felt), not separate lights
        val k0 = floor((here - 30.0) / RACE_GLOW_GAP).toInt(); val k1 = floor((here + 200.0) / RACE_GLOW_GAP).toInt()
        if (course) for (k in k0..k1) {
            val arc = k * RACE_GLOW_GAP
            val i = tr.indexAt(arc)
            val rx = -tr.dzs[i]; val rz = tr.dxs[i]          // to the right of the way of travel
            val wave = .75 + .25 * smoothRange(sin(arc * .06 - t * 7.0), .2, 1.0)
            for (side in -1..1 step 2) {
                var px = tr.xs[i] + rx * side * tr.edge[i]; var pz = tr.zs[i] + rz * side * tr.edge[i]
                for (k in World.lakesNear(tr.xs[i], tr.zs[i], 120.0, 2)) if (k.tube) {
                    val (u, l) = World.tubeLocal(k, tr.xs[i], tr.zs[i])
                    if (u < -30.0 || u > k.tubeLen + 30.0 || kotlin.math.abs(l) > 10.0) continue
                    val along = if (tr.dxs[i] * k.dx + tr.dzs[i] * k.dz >= 0) 1.0 else -1.0
                    val off = side * along * -(com.weaveracer.game.sim.TUBE_R + 3.5) + World.tubeBend(k, u - k.tubeLen / 2)
                    px = k.ax + k.dx * u + k.dz * off; pz = k.az + k.dz * u - k.dx * off
                }
                val g = groundHeight(px, pz); val py = g + .45
                // (1.7.1: the strip was too faint at .16; a stronger, a little taller glow, plus a small bright core line along it)
                val c = if (side < 0) Palette.raceLeft else Palette.raceRight
                bRace.add(px, py, pz, 3.8, 3.0, c, RACE_GLOW_ALPHA * wave, py - g)
                bRace.add(px, py, pz, 1.6, 1.0, c, RACE_GLOW_ALPHA * .7 * wave, py - g)
            }
        }
        if (course) for (lake in World.lakesNear(s.x, s.z, 170.0, 2)) if (lake.tube) for (u in doubleArrayOf(0.0, lake.tubeLen)) {
            val (c, _, rt, up) = World.tubeFrame(lake, u)
            for (j in 0 until 64) {   // the blue ring's glow
                val a = j * PI / 32; val l = cos(a) * (com.weaveracer.game.sim.TUBE_R + .25); val h = sin(a) * (com.weaveracer.game.sim.TUBE_R + .25)
                val y = c[1] + up[1] * h
                val g = groundHeight(c[0] + rt[0] * l, c[2] + rt[2] * l)
                if (y > g) bRace.add(c[0] + rt[0] * l, y, c[2] + rt[2] * l, 2.2, 2.2, Palette.ringBlue, .5, y - g)
            }
        }
        // (2.7.1) a fork is a V: the markers leave the middle and go out to each way's own lane (two edges, so the way is as wide as the choice), then come back together
        fun vlane(br: com.weaveracer.game.sim.Branch, a: Double) = br.lane(a) * ReliefPiece.smooth(br.from, br.from + 45.0, a) * (1.0 - ReliefPiece.smooth(br.to - 45.0, br.to, a))
        if (course) for (br in com.weaveracer.game.sim.Routes.all) if (br.level != com.weaveracer.game.sim.RouteLevel.HIGH) {   // the ways to jump up to are not marked
            var a = br.from
            while (a <= br.to) {
                var d = a - here; if (d > tr.length / 2) d -= tr.length; if (d < -tr.length / 2) d += tr.length
                if (d > -20 && d < 320) {   // (2.7.0: seen from far ahead, so the choice can be made in good time)
                    val i = tr.indexAt(a); val c = vlane(br, a)
                    for (edge in -1..1 step 2) {
                        val l = c + edge * 4.0 * ReliefPiece.smooth(br.from, br.from + 45.0, a)
                        val px = tr.xs[i] - tr.dzs[i] * l; val pz = tr.zs[i] + tr.dxs[i] * l
                        val g = com.weaveracer.game.sim.World.surface(px, pz, false, groundHeight(px, pz))
                        bRace.add(px, g + .45, pz, 2.2, 1.5, forkColour(br.level), RACE_GLOW_ALPHA, .45)
                    }
                }
                a += 6.0
            }
            // a beacon, a column of light, where the way forks off and where it joins again: it shows over the trees from afar
            for (e in doubleArrayOf(br.from, br.to)) {
                var d = e - here; if (d > tr.length / 2) d -= tr.length; if (d < -tr.length / 2) d += tr.length
                if (d < -10 || d > 360) continue
                val i = tr.indexAt(e); val l = 0.0   // the beacon stands in the middle where the V opens and closes
                val px = tr.xs[i] - tr.dzs[i] * l; val pz = tr.zs[i] + tr.dxs[i] * l
                val g = com.weaveracer.game.sim.World.surface(px, pz, false, groundHeight(px, pz))
                val pulse = .75 + .25 * sin(t * 4.0 + e)
                for (h in 0 until 10) bRace.add(px, g + 1.2 + h * 1.9, pz, 2.4, 2.4, forkColour(br.level), RACE_GLOW_ALPHA * pulse * (1.0 - h * .06), 1.0)
            }
        }
        // the start line across the course (a row of white patches), if it is near
        fun near(arc: Double): Boolean { var d = arc - here; if (d > tr.length / 2) d -= tr.length; if (d < -tr.length / 2) d += tr.length; return d > -40 && d < 140 }
        if (course && near(0.0)) {
            val rx = -tr.dzs[0]; val rz = tr.dxs[0]
            var l = -RACE_HALF_WIDTH + 1.0
            var n = 0
            while (l <= RACE_HALF_WIDTH - 1.0) {
                val px = tr.xs[0] + rx * l; val pz = tr.zs[0] + rz * l
                bRaceFlat.add(px, groundHeight(px, pz) + .08, pz, 1.4, 1.4, Palette.raceLine, if (n % 2 == 0) .75 else .4)
                l += 1.3; n++
            }
        }
        // the boost pads: five rows of lemon patches, pulsing towards the way of travel
        if (course) for (p in tr.pads) {
            if (!near(p)) continue
            var a = -RACE_PAD_LEN / 2
            while (a <= RACE_PAD_LEN / 2) {
                val i = tr.indexAt(p + a)
                val rx = -tr.dzs[i]; val rz = tr.dxs[i]
                val pulse = .45 + .55 * smoothRange(sin(a * .9 - t * 10.0), -.2, 1.0)
                for (l in -2..2) {
                    val px = tr.xs[i] + rx * l * (RACE_PAD_HALF * .45); val pz = tr.zs[i] + rz * l * (RACE_PAD_HALF * .45)
                    bRaceFlat.add(px, groundHeight(px, pz) + .08, pz, 3.2, 3.2, Palette.racePad, .6 * pulse)
                }
                a += 2.4
            }
        }
        // the pods are orbs, like the Follow orb of Woodland Weave Run: the glass sphere is drawn by drawFlowOrbsPass, its halo by buildOrbHalos;
        // here only the comet tail of light each leaves behind (orange while boosting). My own orb first (the camera is behind it), then the rivals'.
        if (!e.ownOrbHidden) orbTail(s, s.x, s.z, s.heading, r, ownOrbY(e), Palette.orbChoices[e.myOrbColour.mod(Palette.orbChoices.size)], 1.0, 0, t)
        for (rv in s.rivals) {
            if (hypot(rv.x - s.x, rv.z - s.z) > RIVAL_SEE) continue
            orbTail(s, rv.x, rv.z, rv.heading, rv.race, rivalOrbY(rv), rivalColour(rv), if (rv.out) .3 else 1.0, rv.spec.slot, t)
        }
    }

    /** The comet tail of an orb at ([x], [z]), [y] high: dots along its way back (against its velocity, so a drift trails sideways), longer with the speed. */
    private fun orbTail(s: Simulation, x: Double, z: Double, heading: Double, rs: RaceState, y: Double, col: FloatArray, dim: Double, slot: Int, t: Double) {
        val k = (rs.speed / raceTop(s.difficulty)).coerceIn(0.0, 1.4)
        val turbo = rs.turbo > 0
        val sp = hypot(rs.vx, rs.vz)
        val bx = if (sp > 1.0) -rs.vx / sp else sin(heading)
        val bz = if (sp > 1.0) -rs.vz / sp else cos(heading)
        for (c in 1..6) {
            val f = c / 6.0
            val d = c * (.7 + 1.3 * k + (if (turbo) .8 else 0.0))
            val size = RIVAL_ORB_SIZE * (if (turbo) 1.5 else 1.15) * (1.0 - .65 * f)
            val flick = .85 + .15 * sin(t * 53 + c * 1.9 + slot)
            bRace.add(x + bx * d, y - .12 * f, z + bz * d, size, size, if (turbo) Palette.raceTurbo else col, (.55 * (1.0 - f) + .08) * flick * dim)
        }
    }

    // ---- the rivals as orbs (the Follow orb's look: glass, ripples, black ink, halo) ----
    /** The glass colour of a rival: its own colour from the palette, told apart by slot as the engines were. */
    private fun rivalColour(rv: Rival) = Palette.orbChoices[rv.spec.colour.mod(Palette.orbChoices.size)]
    /** The orb's centre above the ground: it rides the surface the pod rode, bobbing a little (each its own phase) like the Follow orb. */
    private fun ownOrbY(e: GameEngine) = e.podY + RIVAL_ORB_LIFT + orbBob(e.myOrbColour + 101)
    private fun rivalOrbY(rv: Rival) = rv.race.y + RIVAL_ORB_LIFT + orbBob(rv.spec.id.hashCode())
    /**
     * The Follow orb's rise and sink, for every orb of the race (mine, the computer's, the friends'): the same wave, but each orb on its own phase and a
     * slightly different pace (+-8 %), taken from its [key], so they never bob in step.
     */
    private fun orbBob(key: Int): Double {
        val k = key and 0xffff
        val ph = hash(k, 3, 901) * 2 * PI
        val sp = 1.0 + (hash(k, 4, 902) - 0.5) * 0.16
        return sin(animT * Visuals.OrbSphere.FOLLOW_BOB_SPEED * sp + ph) * RIVAL_ORB_BOB
    }

    // ---- relics (spore spiral, fairy ring) ----
    private val fp = DoubleArray(3)   // scratch: a fairy-ring sphere's position
    private val moteFairy = Array(Palette.fairy.size) { Palette.mix(Palette.pollenWarm, Palette.fairy[it], .5f) }

    private fun relicHash(sec: Secret, salt: Int) = hash(floor(sec.x * 10).toInt(), floor(sec.z * 10).toInt(), salt)
    /** Seconds since this relic was found in this run, or -1 while it is still to be found. */
    private fun relicAge(s: Simulation, sec: Secret): Double { val at = s.foundAt[sec.id] ?: return -1.0; return max(0.0, s.elapsed - at) }

    /** Is this relic drawn right now (near enough, and not yet dissolved)? Used by both the meshes and the sprites, so they agree. */
    private fun relicShown(s: Simulation, sec: Secret): Boolean {
        if (hypot(sec.x - s.x, sec.z - s.z) >= Visuals.Relic.SEE) return false
        return relicAge(s, sec).let { it < 0 || it < Visuals.Relic.VANISH_TIME }
    }

    /** Position of sphere [k] of a fairy ring; while it dissolves ([u] 0..1) the spheres spiral inwards and up (never above ~1.6 m). */
    private fun fairyPos(sec: Secret, k: Int, t: Double, gy: Double, u: Double) {
        val v = Visuals.Relic
        val ang = t * v.FAIRY_SPIN + k * 2 * PI / v.FAIRY_COUNT + u * 5.0
        val r = v.FAIRY_RADIUS * (1.0 - .75 * u * u)
        fp[0] = sec.x + cos(ang) * r
        fp[1] = gy + v.FAIRY_HEIGHT + sin(t * 1.1 + k * 1.3) * .12 + u * .45
        fp[2] = sec.z + sin(ang) * r
    }

    private fun drawRelics(s: Simulation, e: GameEngine) {
        val v = Visuals.Relic
        if (!v.ON || s.mode != GameMode.FREEROAM) return
        var n = 0
        for (sec in e.secrets) {
            if (n >= v.MAX) break
            if (!relicShown(s, sec)) continue
            n++
            val age = relicAge(s, sec)
            val u = if (age < 0) 0.0 else age / v.VANISH_TIME
            val gy = groundHeight(sec.x, sec.z)
            if (sec.type == SecretType.RING) drawFairyRing(sec, s.elapsed, gy, u)   // the spore spiral is sprites only
        }
    }

    /** Six glass spheres of six colours turning slowly around the centre. */
    private fun drawFairyRing(sec: Secret, t: Double, gy: Double, u: Double) {
        val v = Visuals.Relic
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
        GL.glEnable(GL.GL_CULL_FACE); GL.glCullFace(GL.GL_BACK)
        for (k in 0 until v.FAIRY_COUNT) {
            val col = Palette.fairy[k % Palette.fairy.size]
            fairyPos(sec, k, t, gy, u)
            material(litProg, col, col, Visuals.OrbSphere.EMISSIVE, alpha = (Visuals.OrbSphere.ALPHA * (1.0 - u)).toFloat(), rough = Visuals.OrbSphere.ROUGH)
            place(parent, fp[0], fp[1], fp[2], 0.0, 0.0, 0.0, v.FAIRY_SPHERE * (1.0 - .5 * u))
            uploadOne(orb, parent)
        }
        GL.glDisable(GL.GL_CULL_FACE); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /**
     * Relic sprites. Unfound: (fairy ring) soft glows, a spore spiral with three odd-coloured spores, and a wide cluster of spores drifting around it.
     * Found: the glow flares, and a swirl of spores spins up around the relic while it dissolves.
     */
    private fun buildRelicSprites(s: Simulation, e: GameEngine, t: Double) {
        val v = Visuals.Relic
        if (s.mode != GameMode.FREEROAM) return
        var n = 0
        for (sec in e.secrets) {
            if (n >= v.MAX) break
            if (!relicShown(s, sec)) continue
            n++
            val dist = hypot(sec.x - s.x, sec.z - s.z)
            val far = ((v.SEE - dist) / 35.0).coerceIn(0.0, 1.0)
            val age = relicAge(s, sec)
            val found = age >= 0
            val u = if (found) age / v.VANISH_TIME else 0.0
            val gy = groundHeight(sec.x, sec.z)
            val spiral = sec.type == SecretType.SPIRAL
            val seed = floor(sec.x * 10).toInt() * 31 + floor(sec.z * 10).toInt()
            val pulse = 1.0 + sin(t * 1.4 + relicHash(sec, 306) * 6.28) * v.GLOW_PULSE

            if (!spiral) {
                for (k in 0 until v.FAIRY_COUNT) {
                    fairyPos(sec, k, t, gy, u)
                    bRelicGlow.add(fp[0], fp[1], fp[2], v.FAIRY_GLOW_SIZE, v.FAIRY_GLOW_SIZE, Palette.fairy[k % Palette.fairy.size],
                        v.FAIRY_GLOW_ALPHA * pulse * far * (1.0 - u), fp[1] - gy)
                }
            }

            if (spiral) {
                // Two arms of spores turning slowly (a spiral that folds up into the swirl once found), and three odd-coloured spores among them.
                val sa = far * (1.0 - u)
                val half = v.SPIRAL_COUNT / 2
                for (i in 0 until v.SPIRAL_COUNT) {
                    val arm = i % 2; val f = (i / 2 + .5) / half
                    val ang = arm * PI + f * v.SPIRAL_TURNS * 2 * PI + t * v.SPIRAL_SPIN + u * 5.0
                    val r = (.3 + f * v.SPIRAL_RADIUS) * (1.0 - .7 * u * u)
                    val hh = .35 + f * .45 + sin(t * .9 + i * 1.7) * .08 + u * .5
                    val size = v.SPIRAL_SIZE * (.8 + .4 * hash(i, seed, 340))
                    bRelicMotes.add(sec.x + cos(ang) * r, gy + hh, sec.z + sin(ang) * r, size, size, Palette.pollenWarm, v.SPIRAL_ALPHA * sa, hh)
                }
                for (k in 0 until 3) {
                    val ang = t * .5 + k * 2 * PI / 3 + u * 5.0
                    val r = v.SPIRAL_RADIUS * (.35 + .25 * k / 2.0) * (1.0 - .7 * u * u)
                    val hh = 1.0 + sin(t * 1.1 + k * 2.1) * .2 + u * .5
                    bRelicMotes.add(sec.x + cos(ang) * r, gy + hh, sec.z + sin(ang) * r, v.TRIO_SIZE, v.TRIO_SIZE, Palette.spiralTrio[k], v.TRIO_ALPHA * sa, hh)
                }
            }

            if (!found) {
                // A big, loose cluster of spores around the relic (a disc of CLUSTER_RADIUS, thicker towards the middle).
                for (i in 0 until v.CLUSTER_COUNT) {
                    val h1 = hash(i, seed, 320); val h2 = hash(i, seed, 321); val h3 = hash(i, seed, 322); val h4 = hash(i, seed, 323)
                    val r = v.CLUSTER_RADIUS * h1.pow(.8)
                    val ang = h2 * 2 * PI + t * (.05 + h4 * .08) * (if (h3 > .5) 1.0 else -1.0)
                    val x = sec.x + cos(ang) * r + sin(t * .31 + h3 * 6) * .35
                    val z = sec.z + sin(ang) * r + cos(t * .27 + h4 * 6) * .35
                    val hh = .25 + h3 * v.CLUSTER_HEIGHT + sin(t * .6 + h2 * 6) * .15
                    val size = v.CLUSTER_SIZE * (.7 + h4 * .6)
                    val col = if (spiral) Palette.pollenWarm else moteFairy[i % moteFairy.size]
                    bRelicMotes.add(x, groundHeight(x, z) + hh, z, size, size, col, v.CLUSTER_ALPHA * far * (.75 + .25 * sin(t * 1.5 + h1 * 9)), hh)
                }
            } else {
                // The swirl: motes spin faster and faster, funnel inwards and upwards, and fade out as the relic goes.
                val fade = (1.0 - u).pow(.6) * min(1.0, age / .15)
                for (i in 0 until v.SWIRL_COUNT) {
                    val h1 = hash(i, seed, 330); val h2 = hash(i, seed, 331); val h3 = hash(i, seed, 332); val h4 = hash(i, seed, 333)
                    val ang = h2 * 2 * PI + age * (2.2 + h1 * 2.0) * (1.0 + 3.0 * u)
                    val r = (.5 + h3 * 1.8) * (1.0 - .7 * u * u) + .15
                    val hh = .1 + h4 * 1.1 + u * (.3 + h1 * .6)
                    val size = v.SWIRL_SIZE * (.8 + .5 * sin(age * 6 + h2 * 9)) * (1.0 - .4 * u)
                    val col = if (spiral) Palette.pollenWarm else moteFairy[i % moteFairy.size]
                    bRelicMotes.add(sec.x + cos(ang) * r, gy + hh, sec.z + sin(ang) * r, size, size, col, fade * far, hh)
                }
            }
        }
    }

    /** The day gates: the same torus as the survive gate, lying flat on the ground (turned a quarter turn about x), in its own colour. */
    private fun drawDayGates(e: GameEngine) {
        if (!Visuals.DayGate.ON) return
        material(litProg, Palette.portal, mode = 2, fogOn = 0f)
        val k = Visuals.GateRing.RADIUS / Visuals.GateRing.TORUS_R
        var n = 0
        for (g in e.dayGates) {
            if (n >= Visuals.DayGate.MAX) break
            place(parent, g.x, groundHeight(g.x, g.z), g.z)
            Mat.compose(tmpL, 0, 0.0, Visuals.GateRing.TORUS_TUBE * k + Visuals.GateRing.GAP, 0.0, PI / 2, 0.0, 0.0, Mat.XYZ, k, k, k)
            Matrix.multiplyMM(tmpM, 0, parent, 0, tmpL, 0)
            dayGateBuf.position(n * 16); dayGateBuf.put(tmpM, 0, 16)
            n++
        }
        dayGateBuf.position(0)
        torusA.draw(dayGateBuf, n)
    }

    /** A necklace of glow sprites around each flat ring, so it can be seen from far away in the mist. */
    private fun buildDayGateGlow(s: Simulation, e: GameEngine, t: Double) {
        if (s.mode != GameMode.FREEROAM || s.warp >= 0) return
        val v = Visuals.DayGate
        var n = 0
        for (g in e.dayGates) {
            if (n >= v.MAX) break
            val dist = hypot(g.x - s.x, g.z - s.z)
            if (dist >= v.SEE) continue
            val cy = groundHeight(g.x, g.z) + .2
            val a = v.GLOW_ALPHA * (1.0 + sin(t * 1.3 + n * 1.9) * v.GLOW_PULSE) * ((v.SEE - dist) / 40.0).coerceIn(0.0, 1.0)
            for (i in 0 until v.GLOW_COUNT) {
                val th = i * 2 * PI / v.GLOW_COUNT
                bGateGlow.add(g.x + cos(th) * Visuals.GateRing.RADIUS, cy, g.z + sin(th) * Visuals.GateRing.RADIUS, v.GLOW_SIZE, v.GLOW_SIZE, Palette.portal, a)
            }
            n++
        }
    }

    /** Where the centre of a gate's ring is: the ring's lowest point floats GAP above the ground. */
    private fun gateCentreY(g: Gate): Double {
        val k = Visuals.GateRing.RADIUS / Visuals.GateRing.TORUS_R
        return groundHeight(g.x, g.z) + Visuals.GateRing.RADIUS + Visuals.GateRing.TORUS_TUBE * k + Visuals.GateRing.GAP
    }

    /** A necklace of additive glow sprites around each ring (fog off), so a gate can be seen from far away in the mist. */
    private fun buildGateGlow(s: Simulation, e: GameEngine, t: Double) {
        if (s.mode != GameMode.FREEROAM || s.warp >= 0) return
        val v = Visuals.GateRing
        var n = 0
        for (g in e.gates) {
            if (n >= v.GLOW_MAX) break
            val dist = hypot(g.x - s.x, g.z - s.z)
            if (dist >= v.SEE) continue
            val cy = gateCentreY(g)
            val a = v.GLOW_ALPHA * (1.0 + sin(t * 1.3 + n * 1.9) * v.GLOW_PULSE) * ((v.SEE - dist) / 40.0).coerceIn(0.0, 1.0)
            val lx = cos(g.angle); val lz = -sin(g.angle)      // the ring's sideways axis (the same one passGate uses)
            for (i in 0 until v.GLOW_COUNT) {
                val th = i * 2 * PI / v.GLOW_COUNT
                val rx = cos(th) * v.RADIUS; val ry = sin(th) * v.RADIUS
                bGateGlow.add(g.x + lx * rx, cy + ry, g.z + lz * rx, v.GLOW_SIZE, v.GLOW_SIZE, Palette.ember, a)
            }
            n++
        }
    }

    /**
     * The nearest gate on screen, for the lens inside its ring: x, y, radius (in screen heights), strength, and the horizontal
     * squash (the upright ring is an ellipse when seen at an angle, and a line when seen edge-on).
     */
    private fun gateScreen(s: Simulation, cam: CameraPose): FloatArray? {
        val v = Visuals.GateRing
        if (!v.ON || !v.LENS || s.mode != GameMode.FREEROAM || s.warp >= 0) return null
        var best: Gate? = null; var bestD = v.SEE
        for (g in engine.gates) {
            val d = hypot(g.x - cam.ex, g.z - cam.ez)
            if (d < bestD) { best = g; bestD = d }
        }
        val g = best ?: return null
        val cy = gateCentreY(g)
        val dist3 = max(.5, sqrt((g.x - cam.ex).pow(2) + (cy - cam.ey).pow(2) + (g.z - cam.ez).pow(2)))
        val px = vp[0] * g.x + vp[4] * cy + vp[8] * g.z + vp[12]
        val py = vp[1] * g.x + vp[5] * cy + vp[9] * g.z + vp[13]
        val pz = vp[2] * g.x + vp[6] * cy + vp[10] * g.z + vp[14]
        val pw = vp[3] * g.x + vp[7] * cy + vp[11] * g.z + vp[15]
        if (pw <= 0f || pz / pw >= 1f) return null
        // The ring's normal is (sin a, cos a) in x/z; the view direction on the ground plane against it gives the squash.
        val vx = g.x - cam.ex; val vz = g.z - cam.ez
        val vl = max(.001, hypot(vx, vz))
        val sx = abs((vx * sin(g.angle) + vz * cos(g.angle)) / vl)
        val rs = .5 * Visuals.GateRing.RADIUS / dist3 / tan(Math.toRadians(FOV / 2.0))
        // Fades in with distance and out again in the last metres, and when the ring is nearly edge-on.
        val strength = (v.LENS_MAGNIFY * ((v.SEE - dist3) / 50.0).coerceIn(0.0, 1.0) * ((dist3 - 1.5) / v.LENS_FADE_NEAR).coerceIn(0.0, 1.0) * (sx / .25).coerceIn(0.0, 1.0))
        return floatArrayOf((px / pw * .5 + .5).toFloat(), (py / pw * .5 + .5).toFloat(), rs.toFloat(), strength.toFloat(), sx.toFloat().coerceAtLeast(.05f))
    }

    /** Distant forest lights: green, purple and lavender glows that stutter out one by one in survive mode. */
    private fun buildForestLights(s: Simulation, e: GameEngine, t: Double) {
        val v = Visuals.ForestLights
        val haloDay = 1.0 - dayLevel * v.DAY_DIM     // the lights' halos stay visible by day
        val cols = forestLightColors
        for (light in forestLightsFor(s.mode, s.x, s.z)) {
            val lx = light.x; val lz = light.z; val lg = groundHeight(lx, lz) + v.HEIGHT
            for (i in 0 until 5) {
                val own = min(1.0, max(0.0, e.dieRef * 1.6 - i * .15))
                // The stutter-out keeps its rhythm, but each beat eases on and off instead of cutting.
                val flick = if (own > 0 && own < 1) .1 + .9 * smoothRange(sin(s.elapsed * (26 + i * 7)), -.1, .45) else 1.0
                val high = i > 2
                val size = (if (high) v.SIZE_HIGH else if (i == 0) v.SIZE_FIRST else v.SIZE_SIDE) * (1 + sin(t * .4 + i) * .08)
                val px = if (high) lx + (if (i == 3) -3.5 else 3.5) + sin(t * .2 + i) * 2 else lx + (if (i == 0) -5.0 else if (i == 1) 5.0 else 0.0) + sin(t * .16 + i) * 1.5
                val py = if (high) lg + 13.5 + sin(t * .24 + i) * 1.4 else lg
                val far = if (s.mode == GameMode.FREEROAM) farFade(lx, lz, s, v.FAR_FADE_START, v.FAR_FADE_END) else 1.0
                bForestLights.add(px, py, lz, size, size, cols[i], (if (high) v.ALPHA_HIGH else v.ALPHA_LOW) * (1 - own) * flick * haloDay * far, py - groundHeight(px, lz))
            }
        }
    }

    // ---- Christmas: 24-31 December (or forced in the settings) ----
    private var xmas = false
    private var xmasAuto = false
    private var xmasCheckAt = 0L

    private fun christmasOn(mode: ChristmasMode): Boolean = when (mode) {
        ChristmasMode.ON -> true
        ChristmasMode.OFF -> false
        ChristmasMode.AUTO -> {
            val now = System.currentTimeMillis()
            if (now >= xmasCheckAt) {   // the date is looked at once a minute, not every frame
                val c = java.util.Calendar.getInstance()
                xmasAuto = c.get(java.util.Calendar.MONTH) == java.util.Calendar.DECEMBER && c.get(java.util.Calendar.DAY_OF_MONTH) >= 24
                xmasCheckAt = now + 60_000
            }
            xmasAuto
        }
    }

    /** Snow instead of pollen: flakes on a fixed lattice that wraps around the player; the position is a function of time (no state). */
    private fun buildSnow(s: Simulation, t: Double) {
        val box = 36.0; val tall = 15.0; val range = box * .5
        val gy = groundHeight(s.x, s.z)
        for (i in 0 until XMAS_FLAKES) {
            val hx = hash(i, 7, 901); val hz = hash(i, 7, 902); val hy = hash(i, 7, 903); val hs = hash(i, 7, 904)
            val x = s.x + (((hx * box - s.x) % box) + box) % box - range + sin(t * .7 + hy * 6.28) * .5
            val z = s.z + (((hz * box - s.z) % box) + box) % box - range + cos(t * .6 + hs * 6.28) * .5
            val y = gy + tall - ((t * (1.1 + hs * .9) + hy * tall) % tall)
            val dx = x - s.x; val dz = z - s.z
            val d2 = dx * dx + dz * dz
            val a = min(1.0, d2 / 4.0) * (1.0 - d2 / (range * range)).coerceIn(0.0, 1.0)
            val size = .09 + hs * .09
            if (!World.sheltered(x, y, z)) bPollenCore.add(x, y, z, size, size, Palette.snow, .9 * a, y - gy)
        }
    }

    /** ([x], [y], [z]) moved by the current hit tree's shockwave matrix ([active]), or unchanged. The result is a shared scratch array. */
    private fun followShock(active: Boolean, x: Double, y: Double, z: Double): FloatArray {
        if (!active) { shockOut[0] = x.toFloat(); shockOut[1] = y.toFloat(); shockOut[2] = z.toFloat(); return shockOut }
        shockIn[0] = x.toFloat(); shockIn[1] = y.toFloat(); shockIn[2] = z.toFloat(); shockIn[3] = 1f
        Matrix.multiplyMV(shockOut, 0, shockM, 0, shockIn, 0)
        return shockOut
    }

    /** A soft coloured patch of light on the snow at ([x], [z]): a flat sprite just above the ground. */
    private fun snowSpot(x: Double, z: Double, size: Double, a: Double, c: FloatArray) {
        bSnowGlow.add(x, groundHeight(x, z) + .1, z, size, size, c, a)
    }

    /**
     * Two strings of coloured bulbs on every pine (species 1), twinkling: one spiralling up the crown and one hanging in swags under it,
     * all the way round, so there are lights below the foliage too. Each bulb throws a coloured patch of light on the snow: the low
     * ring right under it, the spiral further out (its light falls past the edge of the crown).
     * Additive glows in the forest-lights batch, solid bulbs in the pollen-core batch, flat patches in the snow-glow batch.
     */
    private fun buildXmasLights(s: Simulation, t: Double) {
        var n = 0
        val haloDay = 1.0 - dayLevel * .35
        val spotDay = 1.0 - dayLevel * .2
        for (tree in s.trees) {
            if (n + XMAS_BULBS_PER_TREE + XMAS_RING_BULBS > XMAS_BULBS_MAX) break
            val dx = tree.x - s.x; val dz = tree.z - s.z
            val d = hypot(dx, dz)
            if (d > 38.0) continue
            val sx = floor(tree.x).toInt(); val sz = floor(tree.z).toInt()
            if (min(2, floor(hash(sx, sz, 200) * 3).toInt()) != 1) continue   // pines only
            val bodyXZ = tree.scale * (.88 + hash(sx, sz, 313) * .26)
            val bodyY = tree.scale * (.86 + hash(sx, sz, 314) * .30)
            val base = groundHeight(tree.x, tree.z) - 1.1
            val fade = 1.0 - smoothRange(d, 26.0, 38.0)
            val phase = hash(sx, sz, 905) * 6.28

            // A hit tree's bulbs and light patches follow it with the very matrix the tree mesh gets (shockMatrix), and the patches fade out.
            var shockActive = false
            var lightK = 1.0
            val prop = cache[tree.id]
            val age = s.elapsed - (prop?.clearedAt ?: Double.POSITIVE_INFINITY)
            if (age >= SHOCKWAVE_DISSOLVE) continue
            if (age >= 0.0) {
                val kk = age / SHOCKWAVE_DISSOLVE
                shockMatrix(shockM, s, tree.id, prop?.m?.get(12)?.toDouble() ?: tree.x, prop?.m?.get(13)?.toDouble() ?: base,
                    prop?.m?.get(14)?.toDouble() ?: tree.z, min(1.0, kk))
                shockActive = true
                lightK = 1.0 - min(1.0, kk * 2.5)
            }

            for (k in 0 until XMAS_BULBS_PER_TREE) {
                val f = k / (XMAS_BULBS_PER_TREE - 1.0)
                val ly = 6.9 + f * 12.2
                val r = max(.3, 4.2 - (ly - 7.8) * .2545) * .94 * bodyXZ
                val ang = k * 2.4 + phase
                val tw = .7 + .3 * sin(t * 2.3 + k * 1.7 + phase)
                val rawX = tree.x + cos(ang) * r; val rawY = base + ly * bodyY; val rawZ = tree.z + sin(ang) * r
                val pos = followShock(shockActive, rawX, rawY, rawZ)
                val bx = pos[0].toDouble(); val by = pos[1].toDouble(); val bz = pos[2].toDouble()
                // A small glow (the old big ones overlapped into one streak) plus a solid, alpha-blended bulb: additive light alone
                // washes out on the white snow, so only the red one was seen; the solid bulb keeps every colour visible.
                val glow = (.38 + d * .016) * (1.15 - f * .35)
                bForestLights.add(bx, by, bz, glow, glow, Palette.bulbs[k % 4], .85 * tw * haloDay * fade)
                val bulb = .2 + d * .01
                bPollenCore.add(bx, by, bz, bulb, bulb, Palette.bulbs[k % 4], (.75 + .25 * tw) * fade)
                n++
                // Every fourth bulb of the spiral (the higher ones) lights the snow beyond the crown: the higher, the further out.
                if (k % 4 == 2) {
                    val out = 1.0 + (ly - 6.9) * .13
                    val spot = followShock(shockActive, tree.x + cos(ang) * r * out, groundHeight(tree.x, tree.z) + .1, tree.z + sin(ang) * r * out)
                    snowSpot(spot[0].toDouble(), spot[2].toDouble(), 5.0, .14 * tw * fade * spotDay * lightK, Palette.bulbs[k % 4])
                }
            }
            // The low string: hangs in swags just under the lowest tier of the crown (its underside is at about 7.4), evenly round the tree.
            val ringR = 3.9 * bodyXZ
            for (k in 0 until XMAS_RING_BULBS) {
                val ang = k * (2 * PI / XMAS_RING_BULBS) + phase * .3
                val ly = 6.85 - .32 * (k % 2)                      // every other bulb hangs lower: a swag between the hooks
                val col = Palette.bulbs[(k + 1) % 4]
                val tw = .7 + .3 * sin(t * 2.0 + k * 2.1 + phase)
                val pos = followShock(shockActive, tree.x + cos(ang) * ringR, base + ly * bodyY, tree.z + sin(ang) * ringR)
                val bx = pos[0].toDouble(); val by = pos[1].toDouble(); val bz = pos[2].toDouble()
                val glow = .38 + d * .016
                bForestLights.add(bx, by, bz, glow, glow, col, .85 * tw * haloDay * fade)
                val bulb = .2 + d * .01
                bPollenCore.add(bx, by, bz, bulb, bulb, col, (.75 + .25 * tw) * fade)
                n++
                // The patch lies a little outside the ring: the crown above shades the middle, the light spills out from under its edge.
                val spot = followShock(shockActive, tree.x + cos(ang) * ringR * 1.2, groundHeight(tree.x, tree.z) + .1, tree.z + sin(ang) * ringR * 1.2)
                snowSpot(spot[0].toDouble(), spot[2].toDouble(), 3.8, .30 * tw * fade * spotDay * lightK, col)
            }
        }
    }

    /** Sparse forest pollen. Ground height is cached at spawn time. */
    private fun buildPollen(s: Simulation, e: GameEngine, t: Double) {
        val v = Visuals.Pollen
        val ember = surviveStage(s) == SurviveStage.RED
        val rangeSq = v.RANGE * v.RANGE
        for (si in 0 until e.spores.size) {
            val sp = e.spores[si]
            val dx = sp.x - s.x
            val dz = sp.z - s.z
            val distSq = dx * dx + dz * dz
            if (distSq > rangeSq) continue
            val nearFade = min(1.0, distSq / (v.NEAR_FADE_DIST * v.NEAR_FADE_DIST))
            val farFade = max(0.0, 1.0 - distSq / rangeSq)
            val flutter = sin(t * v.FLUTTER_SPEED + sp.phase)
            val bob = flutter * v.BOB
            val pulse = 1.0 - v.PULSE + v.PULSE * flutter
            val color = if (ember) Palette.pursuerMotes
                else if (sp.strength > v.WARM_STRENGTH) Palette.pollenWarm else Palette.pollen
            val fade = sp.strength * pulse * nearFade * farFade
            val py = sp.groundY + sp.h + bob
            // Night: a clearly glowing mote. The additive halo is large and bright, and it
            // only dims slightly by day because additive light washes out on a bright sky.
            val size = v.GLOW_SIZE_BASE + sp.strength * v.GLOW_SIZE_GAIN
            if (!World.sheltered(sp.x, py, sp.z)) bPollenGlow.add(sp.x, py, sp.z, size, size, color, v.GLOW_ALPHA * fade * (1.0 - dayLevel * v.GLOW_DAY_DIM), sp.h + bob)
            // Day: additive light barely shows on a bright background, so each mote also gets a
            // small alpha-blended amber core that is strongest by day and stays faintly lit at night.
            val coreSize = v.CORE_SIZE_BASE + sp.strength * v.CORE_SIZE_GAIN
            val coreColor = if (ember) Palette.pursuerMotes else Palette.pollenDay
            if (!World.sheltered(sp.x, py, sp.z)) bPollenCore.add(sp.x, py, sp.z, coreSize, coreSize, coreColor, fade * (v.CORE_ALPHA_NIGHT + v.CORE_ALPHA_DAY * dayLevel), sp.h + bob)
        }
    }

    /** Power-up halos: a steady soft glow around each sphere (picked-up ones are gone). */
    private fun buildOrbHalos(e: GameEngine) {
        val v = Visuals.OrbHalo
        // a hit pod's orb has slid apart: a green and a purple glow slide apart and back with it (as the caught Follow orb's do)
        fun slideGlow(x: Double, y: Double, z: Double, heading: Double, spread: Double, height: Double) {
            if (spread <= 0.0) return
            for (i in 0 until 2) {
                val off = (if (i == 0) -1.0 else 1.0) * RIVAL_ORB_SIZE * spread
                bOrbHalo.add(x + cos(heading) * off, y, z - sin(heading) * off, v.SIZE * .8, v.SIZE * .8, keepHue(if (i == 0) Palette.ghost else Palette.shock), v.ALPHA * spread * .8, height)
            }
        }
        for (o in e.orbs) {
            if (o.taken != null) continue
            val py = groundHeight(o.p.x, o.p.z) + v.HEIGHT
            bOrbHalo.add(o.p.x, py, o.p.z, v.SIZE, v.SIZE, keepHue(orbColor(o.p.type)), v.ALPHA * (1.0 - dayLevel * v.DAY_DIM), v.HEIGHT)
        }
        val fs = e.sim
        if (fs.mode.pod && !e.ownOrbHidden) {   // my own orb's halo: the same, a little stronger
            val oy = ownOrbY(e)
            val big = if (fs.race.turbo > 0) 1.35 else 1.0
            val sz = v.SIZE * (RIVAL_ORB_SIZE / Visuals.OrbSphere.SIZE) * .75 * big
            bOrbHalo.add(fs.x, oy, fs.z, sz, sz, keepHue(if (fs.race.turbo > 0) Palette.raceTurbo else Palette.orbChoices[e.myOrbColour.mod(Palette.orbChoices.size)]), v.ALPHA * (1.0 - dayLevel * v.DAY_DIM), (oy - groundHeight(fs.x, fs.z)))
            slideGlow(fs.x, oy, fs.z, fs.heading, orbCatchSpread(fs), oy - groundHeight(fs.x, fs.z))
        }
        if (fs.mode.pod) for (rv in fs.rivals) {   // the rivals' orbs glow like the Follow orb: a steady halo in their colour, swelling while boosting
            if (hypot(rv.x - fs.x, rv.z - fs.z) > RIVAL_SEE) continue
            val oy = rivalOrbY(rv)
            val big = if (rv.race.turbo > 0) 1.35 else 1.0
            val sz = v.SIZE * (RIVAL_ORB_SIZE / Visuals.OrbSphere.SIZE) * .75 * big
            bOrbHalo.add(rv.x, oy, rv.z, sz, sz, keepHue(if (rv.race.turbo > 0) Palette.raceTurbo else rivalColour(rv)), v.ALPHA * (1.0 - dayLevel * v.DAY_DIM) * (if (rv.out) .3 else 1.0), (oy - groundHeight(rv.x, rv.z)))
            slideGlow(rv.x, oy, rv.z, rv.heading, podSlide(rv.caughtT), oy - groundHeight(rv.x, rv.z))
        }
        if (followOrbShown(fs)) {
            val py = followOrbY(fs)
            val ck = orbCatchK(fs)
            val ga = orbGhostAlpha(fs)   // its last-resort slip through the trunks (see startGhostEscape): the halo swells and brightens, so it reads as an effect, not a glitch
            val spread = orbCatchSpread(fs)
            val hide = 1.0 - 0.85 * spread   // while it is slid apart its own halo is nearly out
            bOrbHalo.add(fs.foDrawX, py, fs.foDrawZ, v.SIZE * (1.0 + 0.6 * ga), v.SIZE * (1.0 + 0.6 * ga), keepHue(Palette.followOrb), v.ALPHA * (1.0 - dayLevel * v.DAY_DIM) * (1.0 + 0.5 * ga) * hide, v.HEIGHT)
            if (ck >= 0.0) for (i in 0 until 2) {   // and a green and a purple glow, sliding apart and back with it
                val off = (if (i == 0) -1.0 else 1.0) * Visuals.OrbSphere.SIZE * spread
                bOrbHalo.add(fs.foDrawX + cos(fs.heading) * off, py, fs.foDrawZ - sin(fs.heading) * off, v.SIZE * .8, v.SIZE * .8, keepHue(if (i == 0) Palette.ghost else Palette.shock), v.ALPHA * spread * .8, v.HEIGHT)
            }
        }
    }

    /** A dim violet halo around each black hole that carries through the fog, and a few orbiting sparks. */
    private fun buildBlackHoleGlow(s: Simulation, t: Double) {
        if (s.mode != GameMode.FREEROAM) return
        var hi = 0
        for (h in holesAround(s.x, s.z)) {
            val d = hypot(h.x - s.x, h.z - s.z)
            if (d >= HOLE_SEE) continue
            if (hi >= Visuals.BlackHole.MAX_VISIBLE || s.warp >= 0) break
            val hy = groundHeight(h.x, h.z) + HOLE_HEIGHT + sin(t * .6 + hi) * Visuals.BlackHole.BOB
            bHoleGlow.add(h.x, hy, h.z, 22.0, 22.0, Palette.purple, .3)
            for (k in 0 until 9) {
                val a = t * (1.4 - k * .13) + k * 1.7; val rad = 3.3 + (k % 4) * .7
                bHoleGlow.add(h.x + cos(a) * rad, hy + sin(a * .9 + k) * .5, h.z + sin(a) * rad, .55, .55, Palette.lavender, .8)
            }
            hi++
        }
    }

    /** Low drifting mist ahead (ordinary alpha blending, not additive). */
    private fun buildMist(s: Simulation, t: Double) {
        val v = Visuals.Mist
        for (i in 0 until v.COUNT) {
            val d = v.DISTANCE_FIRST + i * v.DISTANCE_STEP
            val a = s.heading + sin(t * .05 + i * 2.1) * .5 + (if (i % 2 == 1) .35 else -.35)
            val mx = s.x - sin(a) * d; val mz = s.z - cos(a) * d
            if (!World.sheltered(mx, groundHeight(mx, mz) + v.LIFT + i * v.LIFT_STEP, mz)) bMist.add(mx, groundHeight(mx, mz) + v.LIFT + i * v.LIFT_STEP, mz, v.WIDTH_BASE + i * v.WIDTH_STEP, v.HEIGHT, Palette.moon, v.ALPHA)
        }
    }

    /** The sprite program and everything that is the same for every batch this frame (camera, fog, encoding): set once, not per batch. */
    /** [mirror]: the sprites of the other world (the ground-plane mirror of this one): the camera's up/right and position are mirrored with it. */
    private fun beginSprites(mirror: Boolean = false) {
        val e = engine
        val m = if (mirror) -1f else 1f
        GL.glUseProgram(spriteProg)
        GL.glUniformMatrix4fv(loc(spriteProg, "uVP"), 1, false, vp, 0)
        // Camera right/up are the first two rows of the view rotation.
        GL.glUniform3f(loc(spriteProg, "uRight"), view[0], m * view[4], view[8])
        GL.glUniform3f(loc(spriteProg, "uUp"), view[1], m * view[5], view[9])
        GL.glUniform1i(loc(spriteProg, "uTex"), 0)
        GL.glUniform3f(loc(spriteProg, "uCam"), e.camera.ex.toFloat(), if (mirror) eyeY else e.camera.ey.toFloat(), e.camera.ez.toFloat())
        GL.glUniform3f(loc(spriteProg, "uFwd"), camFwdX, camFwdY, camFwdZ)
        GL.glUniform3f(loc(spriteProg, "uFog"), fog[0], fog[1], fog[2])
        GL.glUniform1f(loc(spriteProg, "uFogNear"), fogNear); GL.glUniform1f(loc(spriteProg, "uFogFar"), fogFar)
        GL.glUniform1f(loc(spriteProg, "uEncode"), encode)
    }

    private fun drawSprites(b: Sprites) {
        if (b.count > 0) {
            GL.glUniform1f(loc(spriteProg, "uFogOn"), if (b.fog) 1f else 0f)
            GL.glUniform1f(loc(spriteProg, "uFlat"), if (b.flat) 1f else 0f)
            // Flat patches lie a hand's breadth over the displaced ground: pulled slightly towards the camera so no hump cuts them.
            if (b.flat) { GL.glEnable(GL.GL_POLYGON_OFFSET_FILL); GL.glPolygonOffset(-2f, -4f) }
            GL.glEnable(GL.GL_BLEND)
            if (b.additive) GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE) else GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA)
            GL.glDepthMask(false)
            GL.glActiveTexture(GL.GL_TEXTURE0); GL.glBindTexture(GL.GL_TEXTURE_2D, b.texture())
            b.data.position(0).limit(b.count * 10)
            GL.glBindVertexArray(spriteVao); GL.glBindBuffer(GL.GL_ARRAY_BUFFER, spriteVbo)
            GL.glBufferSubData(GL.GL_ARRAY_BUFFER, 0, b.count * 40, b.data)
            GL.glDrawArraysInstanced(GL.GL_TRIANGLE_STRIP, 0, 4, b.count)
            GL.glBindVertexArray(0)
            b.data.limit(b.data.capacity())
            GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
            if (b.flat) GL.glDisable(GL.GL_POLYGON_OFFSET_FILL)
        }
        if (b === bWarpSpores) b.clear()   // filled while drawing the world, before the sprites
    }

    /**
     * Dynamic resolution: starts at [START_DENSITY] (capped at the device's density) and steps down towards [MIN_DENSITY]
     * on sustained frame-time pressure, then takes the mildest effects away. Only the effect target is resized.
     */
    private inner class Scaler {
        // A device that reports itself as low-memory or has few cores starts lower and with the mildest effects trimmed, so it does not
        // spend its first seconds (the visible stutter) finding that out.
        private val weak = (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.let {
            it.isLowRamDevice || (Runtime.getRuntime().availableProcessors() <= 4 && it.memoryClass <= 192)
        } ?: false
        // What this device settled at last time (the level it held without hitching for a while): the next start begins there, so it does not
        // re-learn it with a stutter every launch. It is only a start: the scaler keeps adapting, and probes upwards again after a couple of minutes.
        private val prefs = context.getSharedPreferences("perf", Context.MODE_PRIVATE)
        private val savedDensity = prefs.getFloat("density", 0f)
        private val savedLite = prefs.getInt("lite", -1)
        val topDensity = minOf(if (weak) 1.0f else START_DENSITY, surfaceDensity)
        var density = if (savedDensity > 0f) savedDensity.coerceIn(minOf(MIN_DENSITY, surfaceDensity), topDensity) else topDensity
        private var started = false   // (pp is built after the scaler: the first tick applies the start level)
        private var saveIn = -1.0
        private var settle = 2.5      // the first moments (the world being built, shaders warming up) are not held against the device
        private fun changed() { saveIn = 12.0 }   // written once the level has stood for 12 s
        private val minDensity = minOf(MIN_DENSITY, surfaceDensity)
        private var avg = 1.0 / 60
        private var slowFor = 0.0
        private var fastFor = 0.0
        private var cooldown = 3.0
        private val maxDensity = topDensity
        private var ceiling = density
        private var ceilingHold = if (density < topDensity) 120.0 else 0.0

        /**
         * At its lightest (lowest resolution, lite 4) and still too slow for 60: the run is held at an even 30 fps (4.0.9). Every
         * [probeEvery] s it tries 60 again; slow again within a few seconds, it goes back to 30 and waits twice as long (up to 8 min).
         */
        var steady30 = prefs.getBoolean("steady30", false); private set
        private var probeEvery = 120.0
        private var probeIn = if (steady30) 120.0 else 0.0
        private var probeWatch = 0.0   // after a probe: the seconds in which a slow-down counts as "the probe failed"

        /** @return true when [density] changed. */
        fun tick(dt: Double): Boolean {
            if (!started) { started = true; pp.lite = if (savedLite >= 0) savedLite.coerceIn(0, 4) else if (weak) 2 else 0 }
            val d = dt.coerceIn(0.002, 0.25)
            avg += (d - avg) * 0.1
            if (saveIn >= 0) { saveIn -= d; if (saveIn < 0) prefs.edit().putFloat("density", density).putInt("lite", pp.lite).putBoolean("steady30", steady30).apply() }
            if (settle > 0) { settle -= d; avg = if (steady30) 1.0 / 30 else 1.0 / 60; return false }
            if (steady30) {
                // Held at 30: nothing else changes (the resolution and the effects stay where they are) until the next try at 60.
                probeIn -= d
                if (probeIn <= 0) { steady30 = false; settle = 1.0; probeWatch = 5.0; slowFor = 0.0; fastFor = 0.0; changed() }
                return false
            }
            if (probeWatch > 0) probeWatch -= d
            cooldown = max(0.0, cooldown - d)
            if (ceilingHold > 0) { ceilingHold -= d; if (ceilingHold <= 0) ceiling = maxDensity }
            val budget = 1.0 / 60
            if (avg > budget * 1.38) { slowFor += d; fastFor = 0.0 }
            else if (avg < budget * 1.12) { fastFor += d; slowFor = 0.0 }
            else { slowFor = 0.0; fastFor = 0.0 }
            if (slowFor > 0.7 && density > minDensity + 0.01f) {
                ceiling = max(minDensity, density - 0.01f); ceilingHold = 90.0
                // Far from 60 fps: a bigger step, so fewer of the (hitching) render-target rebuilds are needed.
                density = max(minDensity, density - (if (avg > budget * 1.9) 0.25f else 0.125f))
                slowFor = 0.0; cooldown = 10.0; avg = budget; changed()
                return true
            }
            // Already at the lowest resolution and still too slow: take the mildest effects away, one level at a time
            // (shorter beam march, then no depth of field / motion blur). A device that holds 60 fps never gets here.
            if (slowFor > 1.5 && density <= minDensity + 0.01f && pp.lite < 4) {
                pp.lite++; changed()
                slowFor = 0.0; avg = budget
                return false
            }
            // Lightest of all and still slow: an even 30 fps (a failed try at 60 waits twice as long before the next one).
            if (slowFor > 2.0 && density <= minDensity + 0.01f && pp.lite >= 4) {
                probeEvery = if (probeWatch > 0) min(480.0, probeEvery * 2) else 120.0
                steady30 = true; probeIn = probeEvery; probeWatch = 0.0; settle = 1.0; slowFor = 0.0; changed()
                return false
            }
            val cap = minOf(maxDensity, ceiling)
            // A stretch of easy frames gives the trimmed effects back, one level at a time, once the resolution is back up too.
            if (fastFor > 8.0 && pp.lite > 0 && density >= minOf(maxDensity, ceiling) - 0.01f) { pp.lite--; changed(); fastFor = 0.0; return false }
            if (fastFor > 5.0 && cooldown <= 0.0 && density < cap - 0.01f) {
                density = minOf(cap, density + 0.125f); changed()
                fastFor = 0.0; cooldown = 3.0
                return true
            }
            return false
        }
    }
}
