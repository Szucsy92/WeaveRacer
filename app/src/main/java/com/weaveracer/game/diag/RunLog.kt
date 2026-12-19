/*
 * Weave Racer - diag/RunLog.kt
 * The run diary (developer settings): a capped text log of the runs, the build and the date-time on every run header,
 * END line and saved file, and the suggested file name. Pure Kotlin (RunLogTest).
 */
package com.weaveracer.game.diag

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The diary of the runs: every start of a game opens a "=== RUN" block and the engine writes into it (see [RunTrace]) until the run is over.
 * It is kept in memory and in a file of the app (it survives the app being closed), the oldest runs are dropped when it passes [maxChars],
 * and the settings can save all of it as a .txt (Run log, Save). Nothing leaves the phone by itself.
 */
class RunLog(private val file: File? = null, private val maxChars: Int = 400_000) {
    private val sb = StringBuilder()

    /** What the header of every run says about the app (set by the activity: version and build). */
    @Volatile var appInfo: String = ""

    init {
        try { if (file != null && file.exists()) sb.append(file.readText()) } catch (_: Exception) { /* a broken file starts a new diary */ }
    }

    /** The wall-clock date and time, "2026-12-08 22:08:31": every run's header and END line carry it with the build, so a log tells which build did what when. */
    fun stamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    /** The wall-clock time of day, "22:08:31": on every event line. */
    fun clock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    /** The build as the header shows it ("v4.0.0(935)"), or "build?" when the activity could not read it (the tests). */
    fun build(): String = appInfo.ifBlank { "build?" }

    @Synchronized fun beginRun(header: String) {
        sb.append("=== RUN ").append(stamp()).append(' ').append(build()).append(' ').append(header).append('\n')
        trim()
    }

    @Synchronized fun line(text: String) { sb.append(text).append('\n') }

    /** Writes the diary to its file (at the end of a run, and when the game is paused). */
    @Synchronized fun flush() {
        if (file == null) return
        try { file.writeText(sb.toString()) } catch (_: Exception) { /* the diary is best effort */ }
    }

    @Synchronized fun text(): String = sb.toString()

    /** What "Save .txt" writes: a first line with when it was saved and by which build, then every run. */
    @Synchronized fun exportText(): String = "# Weave Racer - run log, saved ${stamp()} ${build()}, ${summary()}\n" + sb.toString()

    /** The suggested name of the saved file: the build and the date-time in it ("weave-racer-log_v4.0.0-935_2026-12-08_22-10.txt"). */
    fun exportName(): String {
        val b = build().replace('(', '-').replace(")", "").replace(Regex("[^A-Za-z0-9._-]"), "")
        return "weave-racer-log_${b}_${SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())}.txt"
    }

    @Synchronized fun runs(): Int = RUN_MARK.let { m -> var n = 0; var i = sb.indexOf(m); while (i >= 0) { n++; i = sb.indexOf(m, i + m.length) }; n }

    /** "3 runs, 41 KB", for the settings. */
    @Synchronized fun summary(): String = "${runs()} runs, ${(sb.length + 512) / 1024} KB"

    @Synchronized fun clear() { sb.setLength(0); flush() }

    private fun trim() {
        if (sb.length <= maxChars) return
        // Drop whole runs from the oldest; never the one just begun.
        val last = sb.lastIndexOf(RUN_MARK)
        var cut = sb.indexOf(RUN_MARK, sb.length - maxChars * 3 / 4)
        if (cut < 0 || cut > last) cut = last
        if (cut > 0) sb.delete(0, cut)
    }

    private companion object { const val RUN_MARK = "=== RUN " }
}
