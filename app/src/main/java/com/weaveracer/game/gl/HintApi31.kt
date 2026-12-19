/*
 * Weave Racer - gl/HintApi31.kt
 * The CPU performance hint (ADPF, Android 12+): one session for the render thread, told the frame budget and each frame's
 * real work time, so the system sets the clocks in time. Kept apart so older Android never loads the class.
 */
package com.weaveracer.game.gl

import android.content.Context
import android.os.PerformanceHintManager
import androidx.annotation.RequiresApi

@RequiresApi(31)
internal object HintApi31 {
    private var target = 0L

    /** A session for the calling (render) thread, or null when the device offers none. */
    fun open(context: Context, targetNs: Long): Any? {
        val m = context.getSystemService(PerformanceHintManager::class.java) ?: return null
        target = targetNs
        return m.createHintSession(intArrayOf(android.os.Process.myTid()), targetNs)
    }

    fun report(session: Any, workNs: Long, targetNs: Long) {
        val s = session as PerformanceHintManager.Session
        if (targetNs != target) { s.updateTargetWorkDuration(targetNs); target = targetNs }
        s.reportActualWorkDuration(workNs)
    }

    fun close(session: Any?) { (session as? PerformanceHintManager.Session)?.close() }
}
