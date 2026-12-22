/*
 * Weave Racer - gl/CourseRenderer.kt
 * Draws a course's world (package world) as it is: the baked ground in chunks of four levels of detail, the solids, the sky, the water and the falls, the glass, the
 * marks, the crystals, the far trees. What it holds is static: uploaded once when the course changes, then only culled and drawn, a few dozen draw calls a frame.
 */
package com.weaveracer.game.gl

import android.content.Context
import android.opengl.GLES30 as GL
import com.weaveracer.game.world.CourseWorld
import com.weaveracer.game.world.LakeSpec
import com.weaveracer.game.world.MeshMaker
import com.weaveracer.game.world.Noise
import com.weaveracer.game.world.Solid
import com.weaveracer.game.world.Stuff
import com.weaveracer.game.world.Terrain
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What a frame looks like to every course shader: filled by GameRenderer once a frame. */
class CourseFrame {
    val vp = FloatArray(16); val invVp = FloatArray(16); val planes = FloatArray(20)
    var camX = 0f; var camY = 0f; var camZ = 0f; var time = 0f; var encode = 0f
    var fog = FloatArray(3); var sky = FloatArray(3); var zenith = FloatArray(3); var bounce = FloatArray(3); var sunGlow = FloatArray(3); var sun = FloatArray(3); val sunDir = FloatArray(3)
    var fogNear = 100f; var fogFar = 600f; var hemi = 1f; var night = 0f; var cloud = 1f; var snow = 0f; var pulse = 0f; var lights = 1f
    val lamp = FloatArray(3); var lampI = 0f; var lampSoft = 0f
    var localPos = FloatArray(16); var localColor = FloatArray(16)
    var shadowTex = 0; var shadowVp: FloatArray? = null; var shadowTexel = 0f; var shadowK = 0f
    /** Between these distances the far trees stand (the near ones thin out where they begin). */
    var treeNear = 78f; var treeFar = 420f
    /** How near the ground's coarser levels of detail begin (1: as designed; less on a device that is eased). */
    var detail = 1f
}

/** Numbers of one glow (CourseRenderer.drawGlows). */
const val GLOW = 12

class CourseRenderer(private val context: Context) {
    private class Prog(val id: Int) {
        private val at = HashMap<String, Int>()
        fun loc(n: String) = at.getOrPut(n) { GL.glGetUniformLocation(id, n) }
        fun f(n: String, v: Float) = GL.glUniform1f(loc(n), v)
        fun v3(n: String, c: FloatArray) = GL.glUniform3f(loc(n), c[0], c[1], c[2])
        fun v2(n: String, a: Float, b: Float) = GL.glUniform2f(loc(n), a, b)
        fun v4(n: String, a: Float, b: Float, c: Float, d: Float) = GL.glUniform4f(loc(n), a, b, c, d)
        fun i(n: String, v: Int) = GL.glUniform1i(loc(n), v)
        fun m(n: String, v: FloatArray) = GL.glUniformMatrix4fv(loc(n), 1, false, v, 0)
    }
    /** A mesh of world positions on the GPU: position, normal, data (9 floats a vertex). */
    private class Part(val stuff: Stuff, s: Solid) {
        val box = s.box.copyOf(); val count = s.idx.size; private val vao = IntArray(1); private val buf = IntArray(2)
        init {
            val n = s.count; val fb = GlUtil.floatBuffer(n * 9)
            for (i in 0 until n) { fb.put(s.pos, i * 3, 3).put(s.nor, i * 3, 3).put(s.data, i * 4, 3) }
            fb.position(0)
            val ib = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asIntBuffer(); ib.put(s.idx).position(0)
            GL.glGenVertexArrays(1, vao, 0); GL.glGenBuffers(2, buf, 0)
            GL.glBindVertexArray(vao[0])
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buf[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, n * 36, fb, GL.GL_STATIC_DRAW)
            for (a in 0..2) { GL.glEnableVertexAttribArray(a); GL.glVertexAttribPointer(a, 3, GL.GL_FLOAT, false, 36, a * 12) }
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, buf[1]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, count * 4, ib, GL.GL_STATIC_DRAW)
            GL.glBindVertexArray(0)
        }
        fun draw() { GL.glBindVertexArray(vao[0]); GL.glDrawElements(GL.GL_TRIANGLES, count, GL.GL_UNSIGNED_INT, 0) }
        fun release() { GL.glDeleteVertexArrays(1, vao, 0); GL.glDeleteBuffers(2, buf, 0) }
    }
    /** A chunk of the ground at one level of detail: every [step]th node, and a skirt. */
    private class Lattice(val step: Int) {
        val vao = IntArray(1); val buf = IntArray(3); val count: Int; val inst: FloatBuffer = GlUtil.floatBuffer(MAX_CHUNKS * 4); var n = 0
        init {
            val m = Terrain.CHUNK / step; val v = ArrayList<Float>(); val ix = ArrayList<Int>()
            for (j in 0..m) for (i in 0..m) { v += i.toFloat(); v += j.toFloat(); v += 0f }
            fun id(i: Int, j: Int) = j * (m + 1) + i
            // the diagonal runs from (1, 0) to (0, 1), as Terrain.height has it
            for (j in 0 until m) for (i in 0 until m) { ix += id(i, j); ix += id(i, j + 1); ix += id(i + 1, j); ix += id(i + 1, j); ix += id(i, j + 1); ix += id(i + 1, j + 1) }
            val edge = (0 until m).map { it to 0 } + (0 until m).map { m to it } + (0 until m).map { m - it to m } + (0 until m).map { 0 to m - it }
            val first = v.size / 3
            for ((i, j) in edge) { v += i.toFloat(); v += j.toFloat(); v += 1f }
            for (k in edge.indices) { val a = edge[k]; val b = edge[(k + 1) % edge.size]; val s = first + k; val t = first + (k + 1) % edge.size; ix += id(a.first, a.second); ix += id(b.first, b.second); ix += s; ix += id(b.first, b.second); ix += t; ix += s }
            count = ix.size
            val fb = GlUtil.floatBuffer(v.size); for (q in v) fb.put(q); fb.position(0)
            val ib = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder()).asShortBuffer(); for (q in ix) ib.put(q.toShort()); ib.position(0)
            GL.glGenVertexArrays(1, vao, 0); GL.glGenBuffers(3, buf, 0); GL.glBindVertexArray(vao[0])
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buf[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, v.size * 4, fb, GL.GL_STATIC_DRAW); GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, 12, 0)
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buf[1]); GL.glBufferData(GL.GL_ARRAY_BUFFER, MAX_CHUNKS * 16, null, GL.GL_STREAM_DRAW); GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 4, GL.GL_FLOAT, false, 16, 0); GL.glVertexAttribDivisor(1, 1)
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, buf[2]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, count * 2, ib, GL.GL_STATIC_DRAW)
            GL.glBindVertexArray(0)
        }
        fun draw() {
            if (n == 0) return
            inst.position(0)
            GL.glBindVertexArray(vao[0]); GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buf[1]); GL.glBufferSubData(GL.GL_ARRAY_BUFFER, 0, n * 16, inst)
            GL.glDrawElementsInstanced(GL.GL_TRIANGLES, count, GL.GL_UNSIGNED_SHORT, 0, n)
        }
    }
    private class Grove(val x0: Float, val y0: Float, val z0: Float, val x1: Float, val y1: Float, val z1: Float, val first: IntArray, val count: IntArray)

    private companion object {
        const val MAX_CHUNKS = 700
        /** From these distances on (m) a chunk is drawn with every 2nd, 4th, 8th node. */
        val DETAIL = floatArrayOf(150f, 320f, 640f)
        const val GROVE = 128.0
        const val TREE_FLOATS = 14
        /** This far (m) behind the last whole tree the far ones go over to their coarser shape. */
        const val TREE_LEVEL = 95f
        /** Units nothing else uses: a colour texture left on the unit of a shadow sampler (4, 5) makes GLES drop the draw that has it. */
        const val HEIGHT_UNIT = 10; const val LOOK_UNIT = 11
        fun hex(c: Int) = Palette.linear(c)
    }

    private var ground: Prog? = null; private var solid: Prog? = null; private var viewer: Prog? = null
    private lateinit var skyP: Prog; private lateinit var waterP: Prog; private lateinit var fallP: Prog; private lateinit var glassP: Prog; private lateinit var markP: Prog; private lateinit var crystalP: Prog; private lateinit var treeP: Prog
    private lateinit var lattices: List<Lattice>
    private var emptyVao = 0
    private val soils = HashMap<String, Int>(); private var rockTex = 0
    // the ground on the GPU
    private var shown: Terrain? = null; private var heightTex = 0; private var lookTex = 0
    private var chunkLow = FloatArray(0); private var chunkHigh = FloatArray(0)
    // the course on the GPU
    private var world: CourseWorld? = null
    private var parts: List<Part> = emptyList(); private var marks: Part? = null; private var crystals: Part? = null; private var posts: Part? = null; private val POST = FloatArray(3) { Palette.raceEdge[it] * 1.7f + .03f }; private var falls: List<Part> = emptyList(); private var water: Part? = null
    private var groves: List<Grove> = emptyList(); private val treeVao = IntArray(6); private val treeBuf = IntArray(13); private val treeIdx = IntArray(6)
    private var maskTex = 0; private val maskBox = FloatArray(3); private lateinit var glowP: Prog; private lateinit var rushP: Prog
    private var cSoil = FloatArray(3); private var cGrow = FloatArray(3); private var cPath = FloatArray(3); private var cRock = FloatArray(3); private var cDark = FloatArray(3)
    var crystal = FloatArray(3); private set
    /** The crowns of this course: their own colour, and what the light finds in the leaves. */
    var crown = Palette.crown; private set
    var leaf = floatArrayOf(.14f, .308f, .098f); private set

    /** A new GL context: everything of the old one is gone. */
    fun create() {
        ground = null; solid = null; viewer = null; soils.clear(); rockTex = 0; shown = null; heightTex = 0; lookTex = 0; world = null
        parts = emptyList(); marks = null; crystals = null; posts = null; falls = emptyList(); water = null; groves = emptyList(); treeVao.fill(0); maskTex = 0
        skyP = Prog(GlUtil.program(CourseShaders.SKY_VS, CourseShaders.SKY_FS))
        waterP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.WATER_FS)); fallP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.FALL_FS))
        glassP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.GLASS_FS)); markP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.MARK_FS))
        crystalP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.CRYSTAL_FS)); treeP = Prog(GlUtil.program(CourseShaders.FAR_TREE_VS, CourseShaders.FAR_TREE_FS))
        glowP = Prog(GlUtil.program(CourseShaders.GLOW_VS, CourseShaders.GLOW_FS)); rushP = Prog(GlUtil.program(CourseShaders.RUSH_VS, CourseShaders.RUSH_FS))
        lattices = listOf(1, 2, 4, 8).map { Lattice(it) }
        val v = IntArray(1); GL.glGenVertexArrays(1, v, 0); emptyVao = v[0]
        rockTex = GlUtil.assetTexture(context, "rock.jpg")
    }

    /** The ground's shaders for a graphics tier (its defines are the lit shader's). */
    fun tier(defines: String) {
        ground?.let { GL.glDeleteProgram(it.id) }; solid?.let { GL.glDeleteProgram(it.id) }; viewer?.let { GL.glDeleteProgram(it.id) }
        ground = Prog(GlUtil.program(CourseShaders.TERRAIN_VS, CourseShaders.groundFs(defines)))
        solid = Prog(GlUtil.program(CourseShaders.SOLID_VS, CourseShaders.groundFs(defines + "#define SOLID\n")))
        viewer = null
    }

    // ---- uploads ----

    /** Puts the ground [t] on the GPU (its heights, its look), when it is not there already. */
    fun show(t: Terrain) {
        if (shown === t) return
        shown = t
        if (heightTex != 0) GL.glDeleteTextures(2, intArrayOf(heightTex, lookTex), 0)
        val id = IntArray(2); GL.glGenTextures(2, id, 0); heightTex = id[0]; lookTex = id[1]
        val hb = GlUtil.floatBuffer(t.h.size); hb.put(t.h).position(0)
        val lb = ByteBuffer.allocateDirect(t.look.size).order(ByteOrder.nativeOrder()); lb.put(t.look).position(0)
        GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4)
        GL.glBindTexture(GL.GL_TEXTURE_2D, heightTex); GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_R32F, t.nx, t.nz, 0, GL.GL_RED, GL.GL_FLOAT, hb); nearest()
        GL.glBindTexture(GL.GL_TEXTURE_2D, lookTex); GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, t.nx, t.nz, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, lb); nearest()
        val cx = (t.nx - 1) / Terrain.CHUNK; val cz = (t.nz - 1) / Terrain.CHUNK
        chunkLow = FloatArray(cx * cz); chunkHigh = FloatArray(cx * cz)
        for (j in 0 until cz) for (i in 0 until cx) {
            var lo = 1e9f; var hi = -1e9f
            for (b in 0..Terrain.CHUNK) for (a in 0..Terrain.CHUNK) { val h = t.h[(j * Terrain.CHUNK + b) * t.nx + i * Terrain.CHUNK + a]; if (h < lo) lo = h; if (h > hi) hi = h }
            chunkLow[j * cx + i] = lo; chunkHigh[j * cx + i] = hi
        }
    }
    private fun nearest() {
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST); GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE); GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
    }

    /** Puts a whole course on the GPU, when it is not there already; the one before it goes. */
    fun show(w: CourseWorld) {
        show(w.terrain)
        if (world === w) return
        world = w
        parts.forEach { it.release() }; marks?.release(); crystals?.release(); posts?.release(); falls.forEach { it.release() }; water?.release()
        parts = w.solids.map { Part(it.stuff, it) }
        marks = Part(Stuff.RIBBON, w.placed.marks); crystals = w.placed.crystals?.let { Part(Stuff.ROCK, it) }; posts = w.placed.posts?.let { Part(Stuff.ROCK, it) }
        falls = w.placed.falls.map { Part(Stuff.GLASS, it.sheet) }; water = w.lake?.let { Part(Stuff.GLASS, disk(it)) }
        val k = w.spec.look
        cSoil = hex(k.ground); cGrow = hex(k.growth); cPath = hex(k.path); cRock = hex(k.rock); cDark = hex(k.rockDark); crystal = hex(k.crystal)
        val lf = hex(k.leaf); leaf = FloatArray(3) { lf[it] * .20f + .62f * (lf[it] * .72f + .28f * (lf[0] * .21f + lf[1] * .72f + lf[2] * .07f)) }; crown = FloatArray(3) { Palette.crown[it] * .5f + lf[it] * .10f }
        soils.getOrPut(k.soil) { GlUtil.assetTexture(context, k.soil + ".jpg") }
        plant(w)
        if (maskTex != 0) { GL.glDeleteTextures(1, intArrayOf(maskTex), 0); maskTex = 0 }
        w.lakeMask?.let { k ->
            val id = IntArray(1); GL.glGenTextures(1, id, 0); maskTex = id[0]; val b = ByteBuffer.allocateDirect(k.data.size).order(ByteOrder.nativeOrder()); b.put(k.data).position(0)
            GL.glBindTexture(GL.GL_TEXTURE_2D, maskTex); GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1)
            GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_R8, k.n, k.n, 0, GL.GL_RED, GL.GL_UNSIGNED_BYTE, b); GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4); nearest()
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR); GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
            maskBox[0] = (k.x0 - k.step / 2).toFloat(); maskBox[1] = (k.z0 - k.step / 2).toFloat(); maskBox[2] = (1.0 / (k.n * k.step)).toFloat()
        }
    }
    private fun disk(l: LakeSpec): Solid {
        val m = MeshMaker(Stuff.GLASS); val r = l.radius + 26.0; val rings = 10; val cols = 48
        for (i in 0..rings) for (c in 0..cols) { val a = 2 * PI * c / cols; val q = r * i / rings; m.v(l.x + cos(a) * q, l.level, l.z + sin(a) * q, 0.0, 0.0, 0.0) }
        m.sheet(0, rings + 1, cols + 1, true); return m.done(false)
    }
    /** All the trees of the course as far trees, sorted into groves that are culled as one, in each the three species one after the other. */
    private fun plant(w: CourseWorld) {
        if (treeVao[0] != 0) { GL.glDeleteVertexArrays(6, treeVao, 0); GL.glDeleteBuffers(13, treeBuf, 0); treeVao.fill(0) }
        val cells = HashMap<Long, ArrayList<Int>>(); val ps = w.placed.plants
        for ((i, p) in ps.withIndex()) cells.getOrPut((Math.floor(p.x / GROVE).toLong() shl 32) xor (Math.floor(p.z / GROVE).toLong() and 0xffffffffL)) { ArrayList() }.add(i)
        groves = emptyList(); if (ps.isEmpty()) return
        val out = ArrayList<Grove>(); val fb = GlUtil.floatBuffer(ps.size * TREE_FLOATS); var at = 0; val m = FloatArray(48); val ground = { x: Double, z: Double -> w.terrain.height(x, z) }
        for (c in cells.values) {
            var x0 = 1e9; var x1 = -1e9; var y0 = 1e9; var y1 = -1e9; var z0 = 1e9; var z1 = -1e9; val first = IntArray(3); val count = IntArray(3)
            for (sp in 0..2) {
                first[sp] = at
                for (i in c) {
                    val p = ps[i]; if (TreeStand.species(p.x, p.z) != sp) continue
                    x0 = min(x0, p.x); x1 = max(x1, p.x); y0 = min(y0, p.y); y1 = max(y1, p.y); z0 = min(z0, p.z); z1 = max(z1, p.z)
                    TreeStand.compose(m, 0, p.x, p.z, p.scale, ground)
                    for (r in 0..2) fb.put(m[32 + r]).put(m[36 + r]).put(m[40 + r]).put(m[44 + r])
                    val girth = sqrt((m[0] * m[0] + m[1] * m[1] + m[2] * m[2]) / (m[32] * m[32] + m[33] * m[33] + m[34] * m[34]))
                    fb.put(girth).put(Noise.dice(i, 3, 9).toFloat()); at++
                }
                count[sp] = at - first[sp]
            }
            out += Grove(x0.toFloat() - 9, y0.toFloat() - 3, z0.toFloat() - 9, x1.toFloat() + 9, y1.toFloat() + 28, z1.toFloat() + 9, first, count)
        }
        fb.position(0); groves = out
        GL.glGenVertexArrays(6, treeVao, 0); GL.glGenBuffers(13, treeBuf, 0)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[12]); GL.glBufferData(GL.GL_ARRAY_BUFFER, ps.size * TREE_FLOATS * 4, fb, GL.GL_STATIC_DRAW)
        for (k in 0 until 6) {   // three species, each at two levels
            val (v, ix) = Geo.farTree(k % 3, 1 + k / 3); treeIdx[k] = ix.size
            val vb = GlUtil.floatBuffer(v.size); vb.put(v).position(0)
            val ib = ByteBuffer.allocateDirect(ix.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer(); ib.put(ix).position(0)
            GL.glBindVertexArray(treeVao[k])
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[k * 2]); GL.glBufferData(GL.GL_ARRAY_BUFFER, v.size * 4, vb, GL.GL_STATIC_DRAW)
            GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 4, GL.GL_FLOAT, false, 28, 0); GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, 28, 16)
            for (a in 2..5) { GL.glEnableVertexAttribArray(a); GL.glVertexAttribDivisor(a, 1) }
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, treeBuf[k * 2 + 1]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, ix.size * 2, ib, GL.GL_STATIC_DRAW)
        }
        GL.glBindVertexArray(0)
    }

    // ---- drawing ----

    private fun use(p: Prog, f: CourseFrame, w: CourseWorld?) {
        GL.glUseProgram(p.id)
        p.m("uVP", f.vp); GL.glUniform3f(p.loc("uCam"), f.camX, f.camY, f.camZ)
        p.v3("uFog", f.fog); p.v3("uSky", f.sky); p.v3("uGroundC", f.bounce); p.v3("uMoonDir", f.sunDir); p.v3("uMoon", f.sun); p.v3("uSunGlow", f.sunGlow); p.v3("uSunCol", f.sun)
        p.v3("uLampPos", f.lamp); p.v3("uLampCol", Palette.lamp); p.f("uLampI", f.lampI); p.f("uLampSoft", f.lampSoft); p.f("uLights", f.lights)
        p.f("uFogNear", f.fogNear); p.f("uFogFar", f.fogFar); p.f("uHemi", f.hemi); p.f("uTime", f.time); p.f("uEncode", f.encode); p.f("uSnow", f.snow)
        val l = w?.lake; if (l != null) p.v4("uWater", l.x.toFloat(), l.z.toFloat(), (l.radius + 26).toFloat(), l.level.toFloat()) else p.v4("uWater", 0f, 0f, 0f, 0f)
    }
    private fun tex(unit: Int, id: Int) { GL.glActiveTexture(GL.GL_TEXTURE0 + unit); GL.glBindTexture(GL.GL_TEXTURE_2D, id) }
    private fun grid(p: Prog, t: Terrain) { p.i("uHeight", HEIGHT_UNIT); p.i("uLook", LOOK_UNIT); p.v4("uGrid", t.x0.toFloat(), t.z0.toFloat(), Terrain.STEP.toFloat(), 0f); p.v2("uNodes", t.nx.toFloat(), t.nz.toFloat()); tex(HEIGHT_UNIT, heightTex); tex(LOOK_UNIT, lookTex) }

    /** Which chunks are seen, and how finely, from the camera. */
    private fun choose(f: CourseFrame, t: Terrain) {
        for (l in lattices) { l.n = 0; l.inst.clear() }
        val cx = (t.nx - 1) / Terrain.CHUNK; val cz = (t.nz - 1) / Terrain.CHUNK; val size = (Terrain.CHUNK * Terrain.STEP).toFloat()
        // near ones first: what they hide is not shaded
        for (pass in 0 until 4) for (j in 0 until cz) for (i in 0 until cx) {
            val x = t.x0.toFloat() + i * size; val z = t.z0.toFloat() + j * size; val lo = chunkLow[j * cx + i]; val hi = chunkHigh[j * cx + i]
            val dx = max(max(x - f.camX, f.camX - x - size), 0f); val dz = max(max(z - f.camZ, f.camZ - z - size), 0f); val dy = max(max(lo - f.camY, f.camY - hi), 0f)
            val d = sqrt(dx * dx + dz * dz + dy * dy * 0.25f)
            val lod = if (d < DETAIL[0] * f.detail) 0 else if (d < DETAIL[1] * f.detail) 1 else if (d < DETAIL[2] * f.detail) 2 else 3
            if (lod != pass || d > f.fogFar + 60f || !seen(f, x, lo - 6f, z, x + size, hi + 1f, z + size)) continue
            val l = lattices[lod]; if (l.n >= MAX_CHUNKS) continue
            l.inst.put((i * Terrain.CHUNK).toFloat()).put((j * Terrain.CHUNK).toFloat()).put(l.step.toFloat()).put(0f); l.n++
        }
    }
    private fun seen(f: CourseFrame, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float): Boolean {
        val pl = f.planes
        for (p in 0 until 5) { val a = pl[p * 4]; val b = pl[p * 4 + 1]; val c = pl[p * 4 + 2]; if (a * (if (a >= 0) x1 else x0) + b * (if (b >= 0) y1 else y0) + c * (if (c >= 0) z1 else z0) + pl[p * 4 + 3] < 0f) return false }
        return true
    }
    private fun near(f: CourseFrame, p: Part): Boolean { val dx = max(max(p.box[0] - f.camX, f.camX - p.box[3]), 0f); val dz = max(max(p.box[2] - f.camZ, f.camZ - p.box[5]), 0f); return dx * dx + dz * dz < f.fogFar * f.fogFar && seen(f, p.box[0], p.box[1], p.box[2], p.box[3], p.box[4], p.box[5]) }

    /** The element viewer's ground: the lit shader's own material over the baked grid; [set] fills its uniforms. */
    fun drawViewerGround(f: CourseFrame, program: Int, t: Terrain) {
        show(t); choose(f, t)
        val p = viewer?.takeIf { it.id == program } ?: Prog(program).also { viewer = it }
        grid(p, t); GL.glActiveTexture(GL.GL_TEXTURE0)
        for (l in lattices) l.draw()
        GL.glBindVertexArray(0)
    }

    /** Everything solid: the ground, the rock, the ribbons, the crystals, the far trees, and the sky behind it all. */
    fun drawSolid(f: CourseFrame, w: CourseWorld) {
        val t = w.terrain; val k = w.spec.look
        choose(f, t)
        GL.glEnable(GL.GL_DEPTH_TEST); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND); GL.glDisable(GL.GL_CULL_FACE)
        tex(0, soils[k.soil] ?: 0); tex(1, rockTex)
        if (f.shadowTex != 0) tex(5, f.shadowTex)
        for (pass in 0..1) {
            val p = (if (pass == 0) solid else ground) ?: continue
            use(p, f, w)
            p.i("uSoil", 0); p.i("uRock", 1); p.i("uShadow0", 5)
            p.v3("uCSoil", cSoil); p.v3("uCGrow", cGrow); p.v3("uCPath", cPath); p.v3("uCRock", cRock); p.v3("uCDark", cDark); p.v3("uEdge", Palette.raceEdge)
            p.f("uPulse", f.pulse)
            p.v3("uVein", crystal); p.v3("uCaveGlow", FloatArray(3) { .15f + .17f * crystal[it] + .10f * cRock[it] })
            GL.glUniform4fv(p.loc("uLocalPos[0]"), 4, f.localPos, 0); GL.glUniform4fv(p.loc("uLocalColor[0]"), 4, f.localColor, 0)
            val sv = f.shadowVp
            if (sv != null) { p.m("uLightVP0", sv); p.f("uShadowTexel", f.shadowTexel); p.f("uShadowOn", 1f); p.f("uShadowK", f.shadowK) } else { p.f("uShadowOn", 0f); p.f("uShadowK", 0f) }
            fun kind(x: Float) = p.v4("uKind", x, (1.0 / k.soilScale).toFloat(), k.snow.toFloat(), 0.8f)
            if (pass == 0) {
                for (s in arrayOf(Stuff.ROCK, Stuff.LAND, Stuff.RIBBON)) { kind(if (s == Stuff.ROCK) 1f else if (s == Stuff.LAND) 0f else 2f); for (q in parts) if (q.stuff == s && near(f, q)) q.draw() }
            } else { kind(0f); grid(p, t); GL.glActiveTexture(GL.GL_TEXTURE0); for (l in lattices) l.draw() }
        }
        crystals?.let { if (near(f, it)) { use(crystalP, f, w); crystalP.v3("uCrystal", crystal); it.draw() } }
        posts?.let { use(crystalP, f, w); crystalP.v3("uCrystal", POST); it.draw() }
        farTrees(f, w)
        // the sky, where nothing stands
        use(skyP, f, w); skyP.m("uInvVp", f.invVp); skyP.v3("uZenith", f.zenith); skyP.f("uNight", f.night); skyP.f("uCloud", f.cloud); skyP.i("uRock", 1)
        GL.glDepthFunc(GL.GL_LEQUAL); GL.glDepthMask(false); GL.glBindVertexArray(emptyVao); GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3); GL.glDepthMask(true); GL.glDepthFunc(GL.GL_LESS)
        GL.glBindVertexArray(0); GL.glActiveTexture(GL.GL_TEXTURE0)
    }

    private fun farTrees(f: CourseFrame, w: CourseWorld) {
        if (treeVao[0] == 0) return
        use(treeP, f, w); treeP.v3("uCrown", crown); treeP.v3("uLeafCol", leaf); treeP.v3("uTrunk", FloatArray(3) { Palette.trunk[it] * .30f }); treeP.f("uSnowLine", w.spec.look.snow.toFloat())
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[12])
        val half = min(f.treeNear + 9f + TREE_LEVEL * f.detail, f.treeFar * .8f)
        for (level in 0..1) {
            val x = if (level == 0) f.treeNear else half; val y = if (level == 0) f.treeNear + 9f else half + 12f; val z = if (level == 0) half else f.treeFar * .84f; val q = if (level == 0) half + 12f else f.treeFar
            treeP.v4("uRange", x, y, z, q)
            for (sp in 0..2) {
                GL.glBindVertexArray(treeVao[level * 3 + sp])
                for (g in groves) {
                    if (g.count[sp] == 0) continue
                    val dx = max(max(g.x0 - f.camX, f.camX - g.x1), 0f); val dz = max(max(g.z0 - f.camZ, f.camZ - g.z1), 0f); if (dx * dx + dz * dz > q * q || !seen(f, g.x0, g.y0, g.z0, g.x1, g.y1, g.z1)) continue
                    val ex = max(kotlin.math.abs(g.x0 - f.camX), kotlin.math.abs(g.x1 - f.camX)); val ez = max(kotlin.math.abs(g.z0 - f.camZ), kotlin.math.abs(g.z1 - f.camZ)); val ey = max(kotlin.math.abs(g.y0 - f.camY), kotlin.math.abs(g.y1 - f.camY))
                    if (ex * ex + ez * ez + ey * ey < x * x) continue   // (all of it nearer than this level begins)
                    val o = g.first[sp] * TREE_FLOATS * 4
                    for (a in 0..2) GL.glVertexAttribPointer(2 + a, 4, GL.GL_FLOAT, false, TREE_FLOATS * 4, o + a * 16)
                    GL.glVertexAttribPointer(5, 2, GL.GL_FLOAT, false, TREE_FLOATS * 4, o + 48)
                    GL.glDrawElementsInstanced(GL.GL_TRIANGLES, treeIdx[level * 3 + sp], GL.GL_UNSIGNED_SHORT, 0, g.count[sp])
                }
            }
        }
        GL.glBindVertexArray(0)
    }

    /** What is seen through and stands behind the orbs: the marks, the water, the glass (after everything solid, before the orbs, so none of it ever covers them). */
    fun drawClear(f: CourseFrame, w: CourseWorld, inside: Boolean) {
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE)
        marks?.let { m -> use(markP, f, w); markP.v3("uEdge", Palette.raceEdge); markP.v3("uHigh", Palette.forkHigh); markP.v3("uLow", Palette.forkLow); markP.v3("uCover", Palette.forkCover); markP.v3("uPad", Palette.racePad)
            GL.glEnable(GL.GL_POLYGON_OFFSET_FILL); GL.glPolygonOffset(-2f, -4f); m.draw(); GL.glDisable(GL.GL_POLYGON_OFFSET_FILL) }
        fun glass() { var on = false; for (q in parts) if (q.stuff == Stuff.GLASS && near(f, q)) { if (!on) { use(glassP, f, w); glassP.v3("uEdge", Palette.raceEdge); glassP.f("uInside", if (inside) 1f else 0f); on = true }; q.draw() } }
        fun lake() { water?.let { if (near(f, it)) { use(waterP, f, w); waterP.i("uSoil", 0); tex(0, rockTex); waterP.i("uMask", 1); tex(1, maskTex); waterP.v3("uMaskBox", maskBox); grid(waterP, w.terrain); it.draw() } } }
        // from inside the pipe the water is beyond the glass; from outside the pipe is in the water
        if (inside) { lake(); glass() } else { glass(); lake() }
        GL.glBindVertexArray(0); GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /** The falls: over the orbs behind them, as falling water is. */
    fun drawFalls(f: CourseFrame, w: CourseWorld) {
        if (falls.isEmpty()) return
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE)
        use(fallP, f, w); fallP.i("uRock", 1); tex(1, rockTex); for (q in falls) if (near(f, q)) q.draw()
        GL.glBindVertexArray(0); GL.glActiveTexture(GL.GL_TEXTURE0); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /** The glows round the orbs: [n] of them in [d], [GLOW] numbers each: where (3), the ground's up (3), how high over it, the radius, the colour (3), the strength. */
    fun drawGlows(f: CourseFrame, d: FloatArray, n: Int, right: FloatArray, up: FloatArray) {
        if (n == 0) return
        GL.glUseProgram(glowP.id); glowP.m("uVP", f.vp); GL.glUniform3f(glowP.loc("uCam"), f.camX, f.camY, f.camZ); glowP.v3("uRight", right); glowP.v3("uUp", up); glowP.f("uEncode", f.encode)
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE); GL.glBindVertexArray(emptyVao)
        for (i in 0 until n) {
            val o = i * GLOW
            GL.glUniform3f(glowP.loc("uAt"), d[o], d[o + 1], d[o + 2]); GL.glUniform3f(glowP.loc("uGround"), d[o + 3], d[o + 4], d[o + 5]); glowP.f("uHigh", d[o + 6]); glowP.f("uSize", d[o + 7])
            GL.glUniform3f(glowP.loc("uCol"), d[o + 8], d[o + 9], d[o + 10]); glowP.f("uAlpha", d[o + 11]); GL.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, 4)
        }
        GL.glBindVertexArray(0); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /** The rush of the air: [k] 0..1 how much of it, going past with ([gx], [gy], [gz]) (the way of the eye, a unit), each mote [long] m long. */
    fun drawRush(f: CourseFrame, gx: Float, gy: Float, gz: Float, ahead: FloatArray, long: Float, k: Float, count: Int) {
        if (k <= 0.01f) return
        GL.glUseProgram(rushP.id); rushP.m("uVP", f.vp); GL.glUniform3f(rushP.loc("uCam"), f.camX, f.camY, f.camZ); GL.glUniform3f(rushP.loc("uGo"), gx, gy, gz); rushP.v3("uAhead", ahead); rushP.f("uLong", long); rushP.f("uK", k)
        rushP.v3("uCol", FloatArray(3) { .16f + .55f * f.sky[it] * f.hemi + .10f * f.fog[it] }); rushP.f("uEncode", f.encode)
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE); GL.glBindVertexArray(emptyVao)
        GL.glDrawArraysInstanced(GL.GL_TRIANGLE_STRIP, 0, 4, count)
        GL.glBindVertexArray(0); GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /** The solids near the orb into the shadow map (their vertices are in the world: the instance matrix is the identity). */
    fun castShadows(x: Double, z: Double, reach: Float) {
        for (a in 0..3) GL.glVertexAttrib4fv(3 + a, UNIT[a], 0)
        for (q in parts) if (q.stuff != Stuff.GLASS && q.box[0] < x + reach && q.box[3] > x - reach && q.box[2] < z + reach && q.box[5] > z - reach) q.draw()
        GL.glBindVertexArray(0)
    }
    private val UNIT = Array(4) { r -> FloatArray(4) { if (it == r) 1f else 0f } }
}
