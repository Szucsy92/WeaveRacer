/*
 * Weave Racer - world/CourseSpec.kt
 * What a course IS: plain data. A course is a list of knots (the line in space), the features laid along it, the shape of the country round it and
 * its look. Everything else (the ground, the caves, the bridges, the loops, the collision, the trees, the light) is made from this by the shared
 * systems of this package, the same way for every course. Positions of features are given in KNOT numbers (3.5 = half way from knot 3 to
 * knot 4), so a feature stays on its corner when a knot is moved.
 */
package com.weaveracer.game.world

/** What carries the orb on a stretch of the line. */
enum class Way {
    /** The ground itself: the terrain is brought to the line. */
    GROUND,
    /** A cave: the ground is dug down to the line, and a vault and the mountain go over it. */
    CAVE,
    /** A rock deck over a drop (a bridge, a ledge, the upper level). The ground under it is left alone. */
    DECK,
    /** Nothing: a jump. The ground under it is left alone. */
    AIR,
    /** A guided ribbon the orb holds on to whichever way is up (a loop, a corkscrew, a wall). */
    RIBBON,
    /** A glass pipe the orb may roll round in, all the way. */
    PIPE,
}

/** A point the line is drawn towards (a cubic B-spline: smooth in its direction and its curvature): x, z on the map, height, half width (0: the course's). */
class Knot(val x: Double, val z: Double, val y: Double, val half: Double = 0.0)

/** From knot [from] to knot [to] the way is [way]. */
class Stretch(val from: Double, val to: Double, val way: Way)

/** A cave: half width and height of its middle size (m); both breathe along it by [vary] (halls and narrows); openings in the roof at the knot numbers [holes]. */
class CaveSpec(val from: Double, val to: Double, val half: Double, val high: Double, val vary: Double = 0.30, val holes: List<Double> = emptyList(), val cover: Double = 14.0)

/** A jump's lip at [at]: the ground rises [rise] m over [run] m up to it. Across, it is centred [lane] m right of the line and [half] m wide each way (0: the full width). */
class KickSpec(val at: Double, val rise: Double, val run: Double, val lane: Double = 0.0, val half: Double = 0.0)

/**
 * A leap: at knot [at] the ground rises [rise] m over [run] m to a lip and is gone for [gap] m; beyond, the way goes on [drop] m lower than the line and comes back to it within a
 * couple of hundred metres. A ravine [depth] m deep, reaching [reach] m to each side, is cut under it (depth 0: none).
 */
class JumpSpec(val at: Double, val gap: Double, val rise: Double = 4.5, val run: Double = 28.0, val drop: Double = 5.0, val depth: Double = 50.0, val reach: Double = 120.0)

/** A ravine across the line from knot [from] to knot [to] (a bridge or a ribbon goes over it): [depth] m deep, reaching [reach] m to each side. */
class RavineSpec(val from: Double, val to: Double, val depth: Double, val reach: Double)

/** A full loop at [at] (the line should be straight and level there): its radius, and how far the way out lies beside the way in (m). */
class LoopSpec(val at: Double, val radius: Double, val shift: Double = 17.0, val half: Double = 7.0)

/** The ribbon turns [turns] whole times about its own line between the two knots. */
class RollSpec(val from: Double, val to: Double, val turns: Double = 1.0)

/** The walls stand close and steep from [from] to [to]: the banks rise to the country within [shoulder] m (a canyon), or slowly (a wide valley). */
class ShoulderSpec(val from: Double, val to: Double, val shoulder: Double)

/** A lake round (x, z): its radius, the height of its water and how deep it is. */
class LakeSpec(val x: Double, val z: Double, val radius: Double, val level: Double, val depth: Double)

/** Land added to (or taken from, height < 0) the country: a massif, a peak, a hollow. */
class LandSpec(val x: Double, val z: Double, val radius: Double, val height: Double, val sharp: Double = 1.0)

enum class Level { HIGH, LOW, COVERED }

/** A way that leaves the line at knot [from] and joins it again at knot [to]: its own knots, half width and stretches (its knots count from 0 = the first of [knots]). */
class BranchSpec(
    val name: String, val from: Double, val to: Double, val level: Level, val knots: List<Knot>, val half: Double,
    val stretches: List<Stretch> = emptyList(), val caves: List<CaveSpec> = emptyList(), val kicks: List<KickSpec> = emptyList(), val shoulders: List<ShoulderSpec> = emptyList(),
)

/** The country round the line: how much it rolls away from it (m) and how fine, how craggy (0 round hills, 1 ridges), how it climbs to the rim of the map. */
class CountrySpec(val relief: Double, val scale: Double, val crag: Double, val rim: Double, val shoulder: Double = 26.0, val seed: Int = 1)

/**
 * How a course looks. Colours are sRGB hex. [soil] is the texture of its ground; fog starts at [fogNear] m and is full at [fogFar] m (less in a cave); [trees] is
 * the share of the lattice with a tree beside the way and [treesOn] on it; snow lies above [snow] m.
 */
class LookSpec(
    val soil: String, val ground: Int, val growth: Int, val path: Int, val rock: Int, val rockDark: Int,
    val sky: Int, val horizon: Int, val fogNear: Double, val fogFar: Double, val sun: Int = 0xfff0d8, val crystal: Int = 0x8f5bff,
    /** What the light finds in the leaves of its trees. */
    val leaf: Int = 0x5f8a3a,
    val trees: Double = 0.2, val treesOn: Double = 0.0, val snow: Double = 1e9, val boulders: Double = 0.5, val soilScale: Double = 5.0,
)

class CourseSpec(
    val id: String, val name: String, val line: String,
    /** A ring raced in laps, or a run from a start to a finish. */
    val closed: Boolean, val laps: Int,
    val half: Double, val knots: List<Knot>,
    val country: CountrySpec, val look: LookSpec,
    val stretches: List<Stretch> = emptyList(), val caves: List<CaveSpec> = emptyList(), val kicks: List<KickSpec> = emptyList(),
    val jumps: List<JumpSpec> = emptyList(), val ravines: List<RavineSpec> = emptyList(), val loops: List<LoopSpec> = emptyList(), val rolls: List<RollSpec> = emptyList(),
    val shoulders: List<ShoulderSpec> = emptyList(), val lakes: List<LakeSpec> = emptyList(), val lands: List<LandSpec> = emptyList(),
    val branches: List<BranchSpec> = emptyList(),
    /** The boost pads: knot number and metres right of the line. */
    val pads: List<Pair<Double, Double>> = emptyList(),
    /** Waterfalls across the way (knot numbers): sheets of water the orb goes through. */
    val falls: List<Double> = emptyList(),
    /** How strongly the corners are banked (1 as the speed asks). */
    val bank: Double = 0.7,
    /** What the card says is on it. */
    val tags: List<String> = emptyList(),
)
