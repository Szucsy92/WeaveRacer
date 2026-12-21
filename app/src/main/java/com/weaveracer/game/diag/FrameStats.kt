package com.weaveracer.game.diag

import com.weaveracer.game.sim.RaceTrack

/** Frame times of play, one line in the run log every [N] frames: the baseline to compare changes against. */
object FrameStats {
    private const val N = 300
    private val ms = FloatArray(N)
    private var n = 0
    private var last = 0L
    fun frame(running: Boolean, log: RunLog) {
        val now = System.nanoTime(); val d = (now - last) / 1e6f
        val ok = running && last != 0L && d < 500f
        last = if (running) now else 0L
        if (!ok) return
        ms[n++] = d
        if (n < N) return
        n = 0
        ms.sort()
        val used = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1048576 }
        log.line("frames course=${RaceTrack.index} avg=%.1fms p95=%.1fms heap=${used}MB".format(ms.average(), ms[N * 95 / 100]))
    }
}
