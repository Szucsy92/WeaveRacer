/*
 * Weave Racer - RunLogTest.kt (unit test)
 * Tests: the run diary and what is traced into it (lines, events, cap, build and date-time on every run).
 */
package com.weaveracer.game

import com.weaveracer.game.diag.RunLog
import com.weaveracer.game.diag.RunTrace
import com.weaveracer.game.sim.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The diary of the runs (RunLog) and what is written into it (RunTrace). */
class RunLogTest {
    private val dt = 1.0 / 60

    private fun followRun(log: RunLog, seconds: Double, endIt: Boolean, enabled: Boolean = true) {
        val trace = RunTrace(log).also { it.enabled = enabled }
        val s = Simulation()
        s.reset(Difficulty.NORMAL, GameMode.FOLLOW, Phase.MENU)
        beginRun(s)
        var t = 0.0
        while (t < seconds) {
            s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0
            stepSimulation(s, 0.0, dt)
            trace.onStep(s, dt)
            t += dt
        }
        if (endIt) { s.phase = Phase.FALLING; s.phaseTime = 0.0; stepSimulation(s, 0.0, dt); trace.onStep(s, dt) }
    }

    @Test fun everyRunStartsABlockWithItsSamplesAndItsEnd() {
        val log = RunLog()
        followRun(log, 12.0, endIt = true)
        val text = log.text()
        assertEquals(1, log.runs())
        assertTrue(text.startsWith("=== RUN "))
        assertTrue("mode=FOLLOW in the header", text.lines().first().contains("mode=FOLLOW"))
        val samples = text.lines().count { it.startsWith("t=") }
        assertTrue("about 4 samples a second in Follow mode, got $samples", samples in 40..130)
        assertTrue("the Follow samples tell the orb's place and behaviour", text.contains("gap=") && text.contains("brg=") && text.contains("beh="))
        assertTrue("the end of the run is written", text.contains("  END t="))
        assertTrue("the intro's end is an event", text.contains("INTRO over"))
    }

    @Test fun aSwitchedOffLogRecordsNothing() {
        val log = RunLog()
        followRun(log, 6.0, endIt = true, enabled = false)
        assertEquals("nothing is written while the run log is off", "", log.text())
        assertEquals(0, log.runs())
    }

    @Test fun twoRunsMakeTwoBlocksAndTheOldestGoFirstWhenTheLogIsFull() {
        val log = RunLog(maxChars = 6_000)
        repeat(6) { followRun(log, 10.0, endIt = true) }
        assertTrue("the log is kept near its limit: ${log.text().length}", log.text().length <= 6_000 + 4_000)
        assertTrue("it still begins with a whole run", log.text().startsWith("=== RUN "))
        assertTrue("and holds the latest one", log.runs() in 1..5)
    }

    @Test fun theLogSurvivesInItsFileAndCanBeCleared() {
        val file = File.createTempFile("runlog", ".txt")
        try {
            val log = RunLog(file)
            followRun(log, 3.0, endIt = true)
            val again = RunLog(file)
            assertEquals(log.text(), again.text())
            again.clear()
            assertEquals("", again.text())
            assertEquals("0 runs, 0 KB", again.summary())
            assertFalse(file.readText().contains("=== RUN"))
        } finally { file.delete() }
    }

    @Test fun otherModesWriteAPlainLineASecond() {
        val log = RunLog()
        val trace = RunTrace(log)
        val s = Simulation()
        s.reset(Difficulty.EASY, GameMode.FREEROAM, Phase.MENU)
        beginRun(s)
        var t = 0.0
        while (t < 5.0) { s.powerUp = PowerUpType.GHOST; s.powerUpTime = 0.0; stepSimulation(s, 0.0, dt); trace.onStep(s, dt); t += dt }
        val samples = log.text().lines().filter { it.startsWith("t=") }
        assertTrue("about one a second: ${samples.size}", samples.size in 4..6)
        assertFalse("no orb columns outside Follow mode", log.text().contains("beh="))
    }

    /** Every run says which build ran it and when: the header and the END line carry the build and the date-time, each event line the time of day, the saved file both. */
    @Test fun buildAndDateTimeAreAlwaysRecorded() {
        val log = RunLog().also { it.appInfo = "v4.0.0(935)" }
        followRun(log, 8.0, endIt = true)
        val lines = log.text().lines()
        val dateTime = Regex("""\d{4}-\d\d-\d\d \d\d:\d\d:\d\d""")
        assertTrue(lines.first(), lines.first().startsWith("=== RUN ") && dateTime.containsMatchIn(lines.first()) && lines.first().contains("v4.0.0(935)"))
        val end = lines.first { it.startsWith("  END ") }
        assertTrue(end, dateTime.containsMatchIn(end) && end.contains("v4.0.0(935)"))
        val events = lines.filter { it.startsWith("  t=") }
        assertTrue("there are events", events.isNotEmpty())
        for (e in events) assertTrue(e, Regex("""^  t=\S+ \[\d\d:\d\d:\d\d\] """).containsMatchIn(e))
        assertTrue("the orb's own place is on the Follow lines", lines.any { it.startsWith("t=") && it.contains(" o=(") && it.contains(" oh=") })
        val saved = log.exportText()
        assertTrue(saved.lines().first(), saved.startsWith("# ") && dateTime.containsMatchIn(saved.lines().first()) && saved.lines().first().contains("v4.0.0(935)"))
        assertTrue(log.exportName(), Regex("""^weave-racer-log_v4\.0\.0-935_\d{4}-\d\d-\d\d_\d\d-\d\d\.txt$""").matches(log.exportName()))
        assertEquals("build?", RunLog().build())
        // (4.0.5: the intro's lens kick as it passes him is named as such, not as a near catch)
        assertTrue(log.text(), events.none { it.contains("NEARLY CAUGHT") && Regex("""^  t=[0-3],""").containsMatchIn(it) })
    }
}
