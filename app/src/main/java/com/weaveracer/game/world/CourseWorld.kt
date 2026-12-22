/*
 * Weave Racer - world/CourseWorld.kt
 * A course built and ready to ride: its lines, its ground, its solids, what stands on it, and the collision over all of it. [CourseWorlds] keeps the built ones
 * (the one in play and the one before), and builds the next off the game's thread.
 */
package com.weaveracer.game.world

class CourseWorld(val index: Int, val spec: CourseSpec) {
    val route: Route = LineBuilder.route(spec)
    val ground: Ground = TerrainBuilder.build(spec, route)
    val terrain: Terrain get() = ground.terrain
    val placed: Placement
    /** Everything that is drawn as rock, land, ribbon or glass. */
    val solids: List<Solid>
    val collision: Collision
    init {
        val built = SolidBuilder.build(spec, route, ground)
        placed = Placer.place(spec, route, ground, Collision(ground.terrain, built), built)
        solids = built + placed.solids
        collision = Collision(ground.terrain, solids)
    }
    val main: Line get() = route.main
    /** Where the race ends along the main line: the line itself for laps, the finish for a run. */
    val goal: Double get() = if (spec.closed) main.length else main.length - Placer.FINISH_RUN
    val lake: LakeSpec? get() = spec.lakes.firstOrNull()
    /** Where the lake's surface is open (not inside a pipe through it). */
    val lakeMask: LakeMask? = lake?.let { LakeMask.bake(route, it) }

    /** The lake whose water stands over (x, z), or null. */
    fun waterAt(x: Double, z: Double): LakeSpec? {
        for (l in spec.lakes) { val dx = x - l.x; val dz = z - l.z; val r = l.radius + 26; if (dx * dx + dz * dz < r * r && terrain.height(x, z) < l.level) return l }
        return null
    }
    /** How dark it is at a place: under the rock, away from its openings. */
    fun darkAt(p: Spot): Double { val l = route.lines[p.line]; return if (p.over < l.roof[p.i] + 2) l.dark[p.i] else 0.0 }
}

object CourseWorlds {
    private val kept = LinkedHashMap<Int, CourseWorld>()
    /** The world of course [i], built the first time (a second or so on a phone); the last two are kept. */
    @Synchronized fun get(i: Int): CourseWorld {
        val k = CourseCatalog.norm(i)
        val w = kept.remove(k) ?: CourseWorld(k, CourseCatalog.specs[k])
        kept[k] = w
        while (kept.size > 2) kept.remove(kept.keys.first())
        return w
    }
    @Synchronized fun ready(i: Int) = kept.containsKey(CourseCatalog.norm(i))
}
