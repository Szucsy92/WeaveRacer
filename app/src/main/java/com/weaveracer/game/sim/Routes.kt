package com.weaveracer.game.sim

/**
 * The route graph: every way that forks off the main line and joins it again, as (arc along the course, offset to the right of it).
 * Derived from the bridges and the cave, so it cannot drift from the geometry. The main line alone counts the laps.
 */
enum class RouteLevel { HIGH, LOW, COVERED }

class Branch(val name: String, val level: RouteLevel, val from: Double, val to: Double, val lane: (Double) -> Double) {
    fun covers(s: Double) = s in from..to
}

object Routes {
    val all: List<Branch> get() {
        val out = ArrayList<Branch>()
        for ((n, b) in Bridges.all.filter { !it.cross }.withIndex()) {
            val side = if (b.off < 0) -1.0 else 1.0
            val from = b.s - b.len / 2; val to = b.s + b.len / 2
            out.add(Branch("deck $n", RouteLevel.HIGH, from, to) { s -> b.off + b.bow(s - b.s) })
            // the floor of the ravine beside and below the deck, entered and left from the side
            out.add(Branch("ravine $n", RouteLevel.LOW, from, to) { s -> b.off - side * 8.0 * (1 - ReliefPiece.smooth(0.3, 0.5, kotlin.math.abs(s - b.s) / b.len)) })
        }
        if (Cave.active && RaceTrack.index == 3) {
            val s0 = Cave.S0; val s1 = s0 + Cave.LEN
            out.add(Branch("over the rock", RouteLevel.HIGH, s0 - Cave.APRON, s1) { s -> 18.0 - 12.0 * ReliefPiece.smooth(s0, s0 + 20.0, s) })
            out.add(Branch("through the rock", RouteLevel.COVERED, s0, s1) { s -> Cave.hill.centre(s - s0) })
        }
        return out
    }
}
