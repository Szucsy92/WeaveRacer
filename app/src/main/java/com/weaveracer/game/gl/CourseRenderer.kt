/*
 * Weave Racer - gl/CourseRenderer.kt
 * Draws a course's world (package world) as it is: the baked ground in chunks of four levels of detail, the solids, the sky, the water and the falls, the glass, the
 * marks, the crystals, the far trees. What it holds is static: uploaded once when the course changes, then only culled and drawn, a few dozen draw calls a frame.
 */
package com.weaveracer.game.gl

import android.content.Context
import android.opengl.GLES30 as GL
import com.weaveracer.game.world.CourseWorld
import com.weaveracer.game.world.Fall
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
    private class Grove(val x0: Float, val y0: Float, val z0: Float, val x1: Float, val y1: Float, val z1: Float, val first: Int, val count: Int)

    private companion object {
        const val MAX_CHUNKS = 700
        /** From these distances on (m) a chunk is drawn with every 2nd, 4th, 8th node. */
        val DETAIL = floatArrayOf(150f, 320f, 640f)
        const val GROVE = 64.0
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
    private var parts: List<Part> = emptyList(); private var marks: Part? = null; private var crystals: Part? = null; private var falls: List<Part> = emptyList(); private var water: Part? = null
    private var groves: List<Grove> = emptyList(); private var treeVao = 0; private val treeBuf = IntArray(3); private var treeIdx = 0
    private var cSoil = FloatArray(3); private var cGrow = FloatArray(3); private var cPath = FloatArray(3); private var cRock = FloatArray(3); private var cDark = FloatArray(3)
    var crystal = FloatArray(3); private set
    /** The crowns of this course: their own colour, and what the light finds in the leaves. */
    var crown = Palette.crown; private set
    var leaf = floatArrayOf(.14f, .308f, .098f); private set

    /** A new GL context: everything of the old one is gone. */
    fun create() {
        ground = null; solid = null; viewer = null; soils.clear(); rockTex = 0; shown = null; heightTex = 0; lookTex = 0; world = null
        parts = emptyList(); marks = null; crystals = null; falls = emptyList(); water = null; groves = emptyList(); treeVao = 0
        skyP = Prog(GlUtil.program(CourseShaders.SKY_VS, CourseShaders.SKY_FS))
        waterP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.WATER_FS)); fallP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.FALL_FS))
        glassP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.GLASS_FS)); markP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.MARK_FS))
        crystalP = Prog(GlUtil.program(CourseShaders.SHEET_VS, CourseShaders.CRYSTAL_FS)); treeP = Prog(GlUtil.program(CourseShaders.FAR_TREE_VS, CourseShaders.FAR_TREE_FS))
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
        parts.forEach { it.release() }; marks?.release(); crystals?.release(); falls.forEach { it.release() }; water?.release()
        parts = w.solids.map { Part(it.stuff, it) }
        marks = Part(Stuff.RIBBON, w.placed.marks); crystals = w.placed.crystals?.let { Part(Stuff.ROCK, it) }
        falls = w.placed.falls.map { Part(Stuff.GLASS, sheet(it)) }; water = w.lake?.let { Part(Stuff.GLASS, disk(it)) }
        val k = w.spec.look
        cSoil = hex(k.ground); cGrow = hex(k.growth); cPath = hex(k.path); cRock = hex(k.rock); cDark = hex(k.rockDark); crystal = hex(k.crystal)
        val lf = hex(k.leaf); leaf = FloatArray(3) { lf[it] * .20f + .62f * (lf[it] * .72f + .28f * (lf[0] * .21f + lf[1] * .72f + lf[2] * .07f)) }; crown = FloatArray(3) { Palette.crown[it] * .5f + lf[it] * .10f }
        soils.getOrPut(k.soil) { GlUtil.assetTexture(context, k.soil + ".jpg") }
        plant(w)
    }
    /** A fall: a sheet, a little bowed, spreading as it comes down. */
    private fun sheet(f: Fall): Solid {
        val m = MeshMaker(Stuff.GLASS); val rows = 14; val cols = 12
        for (r in 0 until rows) for (c in 0 until cols) {
            val u = -1.0 + 2.0 * c / (cols - 1); val t = r / (rows - 1.0); val out = 1.6 * sqrt(t) * (1 - 0.4 * u * u) + 0.5 * Noise.value(u * 3, t * 2, 5)
            m.v(f.x - f.dz * u * f.half - f.dx * out, f.y - t * f.drop, f.z + f.dx * u * f.half - f.dz * out, u, t * f.drop, 0.0)
        }
        m.sheet(0, rows, cols, false); return m.done(false)
    }
    private fun disk(l: LakeSpec): Solid {
        val m = MeshMaker(Stuff.GLASS); val r = l.radius + 26.0; val rings = 10; val cols = 48
        for (i in 0..rings) for (c in 0..cols) { val a = 2 * PI * c / cols; val q = r * i / rings; m.v(l.x + cos(a) * q, l.level, l.z + sin(a) * q, 0.0, 0.0, 0.0) }
        m.sheet(0, rings + 1, cols + 1, true); return m.done(false)
    }
    /** All the trees of the course as far trees, sorted into groves that are culled as one. */
    private fun plant(w: CourseWorld) {
        if (treeVao != 0) { GL.glDeleteVertexArrays(1, intArrayOf(treeVao), 0); GL.glDeleteBuffers(3, treeBuf, 0); treeVao = 0 }
        val cells = HashMap<Long, ArrayList<Int>>(); val ps = w.placed.plants
        for ((i, p) in ps.withIndex()) cells.getOrPut((Math.floor(p.x / GROVE).toLong() shl 32) xor (Math.floor(p.z / GROVE).toLong() and 0xffffffffL)) { ArrayList() }.add(i)
        groves = emptyList(); if (ps.isEmpty()) return
        val out = ArrayList<Grove>(); val fb = GlUtil.floatBuffer(ps.size * 6); var at = 0
        for (c in cells.values) {
            var x0 = 1e9; var x1 = -1e9; var y0 = 1e9; var y1 = -1e9; var z0 = 1e9; var z1 = -1e9
            for (i in c) {
                val p = ps[i]; x0 = min(x0, p.x); x1 = max(x1, p.x); y0 = min(y0, p.y); y1 = max(y1, p.y); z0 = min(z0, p.z); z1 = max(z1, p.z)
                val kind = min(2, (com.weaveracer.game.sim.hash(Math.floor(p.x).toInt(), Math.floor(p.z).toInt(), 200) * 3).toInt())   // (the near tree's own species)
                fb.put(p.x.toFloat()).put(p.y.toFloat()).put(p.z.toFloat()).put(p.scale.toFloat()).put(if (kind == 1) 0.62f else if (kind == 2) 1.12f else 0.95f).put(Noise.dice(i, 3, 9).toFloat())
            }
            out += Grove(x0.toFloat() - 7, y0.toFloat() - 1, z0.toFloat() - 7, x1.toFloat() + 7, y1.toFloat() + 24, z1.toFloat() + 7, at, c.size); at += c.size
        }
        fb.position(0); groves = out
        // the shape: a stem and a lumpy crown of two rings
        val v = ArrayList<Float>(); val ix = ArrayList<Int>()
        fun p(x: Double, y: Double, z: Double, crown: Float, nx: Double, ny: Double, nz: Double) { v += x.toFloat(); v += y.toFloat(); v += z.toFloat(); v += crown; val l = sqrt(nx * nx + ny * ny + nz * nz); v += (nx / l).toFloat(); v += (ny / l).toFloat(); v += (nz / l).toFloat() }
        for (k in 0 until 4) { val a = PI * k / 2; p(.42 * cos(a), -1.0, .42 * sin(a), 0f, cos(a), 0.0, sin(a)); p(.24 * cos(a), 11.0, .24 * sin(a), 0f, cos(a), 0.0, sin(a)) }
        for (k in 0 until 4) { val a = k * 2; val b = (k + 1) % 4 * 2; ix += a; ix += a + 1; ix += b; ix += b; ix += a + 1; ix += b + 1 }
        val f = v.size / 7; val rings = arrayOf(8.2 to 1.2, 9.6 to 3.9, 13.4 to 4.5, 16.8 to 2.7)
        for ((h, r) in rings) for (k in 0 until 6) { val a = PI * k / 3 + h; val q = r * (1 + .16 * sin(k * 2.4 + h)); p(q * cos(a), h, q * sin(a), 1f, cos(a), (h - 12.0) / 5.0, sin(a)) }
        p(0.0, 19.0, 0.0, 1f, 0.0, 1.0, 0.0); val top = v.size / 7 - 1
        for (r in 0..2) for (k in 0 until 6) { val a = f + r * 6 + k; val b = f + r * 6 + (k + 1) % 6; ix += a; ix += a + 6; ix += b; ix += b; ix += a + 6; ix += b + 6 }
        for (k in 0 until 6) { ix += f + 18 + k; ix += top; ix += f + 18 + (k + 1) % 6 }
        treeIdx = ix.size
        val vb = GlUtil.floatBuffer(v.size); for (q in v) vb.put(q); vb.position(0)
        val ib = ByteBuffer.allocateDirect(ix.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer(); for (q in ix) ib.put(q.toShort()); ib.position(0)
        val va = IntArray(1); GL.glGenVertexArrays(1, va, 0); treeVao = va[0]; GL.glGenBuffers(3, treeBuf, 0); GL.glBindVertexArray(treeVao)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, v.size * 4, vb, GL.GL_STATIC_DRAW)
        GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 4, GL.GL_FLOAT, false, 28, 0); GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, 28, 16)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[1]); GL.glBufferData(GL.GL_ARRAY_BUFFER, ps.size * 24, fb, GL.GL_STATIC_DRAW)
        GL.glEnableVertexAttribArray(2); GL.glVertexAttribDivisor(2, 1); GL.glEnableVertexAttribArray(3); GL.glVertexAttribDivisor(3, 1)
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, treeBuf[2]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, ix.size * 2, ib, GL.GL_STATIC_DRAW)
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
        farTrees(f, w)
        // the sky, where nothing stands
        use(skyP, f, w); skyP.m("uInvVp", f.invVp); skyP.v3("uZenith", f.zenith); skyP.f("uNight", f.night); skyP.f("uCloud", f.cloud); skyP.i("uRock", 1)
        GL.glDepthFunc(GL.GL_LEQUAL); GL.glDepthMask(false); GL.glBindVertexArray(emptyVao); GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3); GL.glDepthMask(true); GL.glDepthFunc(GL.GL_LESS)
        GL.glBindVertexArray(0); GL.glActiveTexture(GL.GL_TEXTURE0)
    }

    private fun farTrees(f: CourseFrame, w: CourseWorld) {
        if (treeVao == 0) return
        use(treeP, f, w); treeP.v2("uNearFar", f.treeNear, f.treeFar); treeP.v3("uCrown", FloatArray(3) { leaf[it] * .62f }); treeP.v3("uTrunk", FloatArray(3) { Palette.trunk[it] * .16f }); treeP.f("uSnowLine", w.spec.look.snow.toFloat())
        GL.glBindVertexArray(treeVao); GL.glBindBuffer(GL.GL_ARRAY_BUFFER, treeBuf[1])
        for (g in groves) {
            val dx = max(max(g.x0 - f.camX, f.camX - g.x1), 0f); val dz = max(max(g.z0 - f.camZ, f.camZ - g.z1), 0f); val d2 = dx * dx + dz * dz
            if (d2 > f.treeFar * f.treeFar || !seen(f, g.x0, g.y0, g.z0, g.x1, g.y1, g.z1)) continue
            val ex = max(kotlin.math.abs(g.x0 - f.camX), kotlin.math.abs(g.x1 - f.camX)); val ez = max(kotlin.math.abs(g.z0 - f.camZ), kotlin.math.abs(g.z1 - f.camZ))
            if (ex * ex + ez * ez < f.treeNear * f.treeNear) continue   // (all of it is near enough to be drawn whole)
            GL.glVertexAttribPointer(2, 4, GL.GL_FLOAT, false, 24, g.first * 24); GL.glVertexAttribPointer(3, 2, GL.GL_FLOAT, false, 24, g.first * 24 + 16)
            GL.glDrawElementsInstanced(GL.GL_TRIANGLES, treeIdx, GL.GL_UNSIGNED_SHORT, 0, g.count)
        }
    }

    /** What is seen through: the marks, the water, the glass, the falls (after everything solid, before the glows). */
    fun drawClear(f: CourseFrame, w: CourseWorld) {
        GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE)
        marks?.let { m -> use(markP, f, w); markP.v3("uEdge", Palette.raceEdge); markP.v3("uHigh", Palette.forkHigh); markP.v3("uLow", Palette.forkLow); markP.v3("uCover", Palette.forkCover); markP.v3("uPad", Palette.racePad)
            GL.glEnable(GL.GL_POLYGON_OFFSET_FILL); GL.glPolygonOffset(-2f, -4f); m.draw(); GL.glDisable(GL.GL_POLYGON_OFFSET_FILL) }
        fun glass() { var on = false; for (q in parts) if (q.stuff == Stuff.GLASS && near(f, q)) { if (!on) { use(glassP, f, w); glassP.v3("uEdge", Palette.raceEdge); on = true }; q.draw() } }
        fun lake() { water?.let { if (near(f, it)) { use(waterP, f, w); waterP.i("uSoil", 0); tex(0, rockTex); grid(waterP, w.terrain); it.draw() } } }
        val l = w.lake
        if (l != null && f.camY < l.level) { lake(); glass() } else { glass(); lake() }   // (the farther first)
        if (falls.isNotEmpty()) { use(fallP, f, w); fallP.i("uRock", 1); tex(1, rockTex); for (q in falls) if (near(f, q)) q.draw() }
        GL.glBindVertexArray(0); GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
    }

    /** The solids near the orb into the shadow map (their vertices are in the world: the instance matrix is the identity). */
    fun castShadows(x: Double, z: Double, reach: Float) {
        for (a in 0..3) GL.glVertexAttrib4fv(3 + a, UNIT[a], 0)
        for (q in parts) if (q.stuff != Stuff.GLASS && q.box[0] < x + reach && q.box[3] > x - reach && q.box[2] < z + reach && q.box[5] > z - reach) q.draw()
        GL.glBindVertexArray(0)
    }
    private val UNIT = Array(4) { r -> FloatArray(4) { if (it == r) 1f else 0f } }
}
