/*
 * Weave Racer - UpdaterTest.kt (unit test)
 * Tests: the updater's tag parsing, update choice, trusted-URL rule and the kept download.
 */
package com.weaveracer.game

import com.weaveracer.game.update.*
import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    private val apk = Asset("weave-racer-0.2.0-2026-11-10_2130.apk", "https://github.com/Szucsy92/weave-racer/releases/download/v2.0.0-x-build12/a.apk")

    @Test fun buildNumberComesFromTheTag() {
        assertEquals(12, buildFromTag("v2.0.0-2026-11-10_21-30-build12"))
        assertEquals(7, buildFromTag("v1.0.0-BUILD7"))
        assertNull(buildFromTag("v1.0.0"))
    }

    @Test fun onlyNewerBuildsWithAnApkOffer() {
        val r = Release("v2.0.0-x-build12", "Weave Racer", listOf(apk))
        assertNotNull(pickUpdate(r, 11))
        assertNull(pickUpdate(r, 12))
        assertNull(pickUpdate(r, 40))
        assertNull(pickUpdate(Release("v2.0.0-x-build12", null, emptyList()), 1))
        assertNull(pickUpdate(Release("nonsense", null, listOf(apk)), 1))
    }

    @Test fun onlyThisGamesReleaseAssetsAreTrusted() {
        assertTrue(isTrustedUpdateUrl(apk.url))
        assertFalse(isTrustedUpdateUrl("http://github.com/Szucsy92/weave-racer/releases/download/a.apk"))
        assertFalse(isTrustedUpdateUrl("https://evil.example/Szucsy92/weave-racer/releases/download/a.apk"))
        assertFalse(isTrustedUpdateUrl("https://github.com/someone/else/releases/download/a.apk"))
        assertFalse(isTrustedUpdateUrl(null))
    }

    @Test fun releaseJsonIsParsed() {
        val json = """{"tag_name":"v2.0.0-x-build9","name":"N","assets":[{"name":"a.txt","browser_download_url":"u1"},{"name":"b.apk","browser_download_url":"u2"}]}"""
        val r = parseRelease(json)
        assertEquals("v2.0.0-x-build9", r.tag)
        assertEquals("u2", pickUpdate(r, 1)?.apkUrl)
    }

    /** A downloaded update is kept until it is installed: its name carries the build, and the next start offers it again (4.0.7). */
    @Test fun aKeptDownloadIsOfferedAgainAndStaleOnesGo() {
        assertEquals("update-build12.apk", keptApkName(12))
        assertEquals(12, buildFromKeptName(keptApkName(12)))
        assertNull(buildFromKeptName("update-build12.apk.part"))
        assertNull(buildFromKeptName("update.apk"))
        // newer than the installed build: offered; the installed or older ones, a broken-off part and foreign files go
        val (best, stale) = pickKept(listOf("update-build11.apk", "update-build13.apk", "update-build12.apk", "update-build14.apk.part", "x.txt"), 12)
        assertEquals("update-build13.apk", best)
        assertEquals(setOf("update-build11.apk", "update-build12.apk", "update-build14.apk.part", "x.txt"), stale.toSet())
        // installed by now: nothing to offer, the file goes
        val (none, gone) = pickKept(listOf("update-build13.apk"), 13)
        assertNull(none); assertEquals(listOf("update-build13.apk"), gone)
        assertEquals(null to emptyList<String>(), pickKept(emptyList(), 5))
    }

    /** With a kept download only a newer release is downloaded; the same build is not fetched again. */
    @Test fun theSameBuildIsNotDownloadedTwice() {
        val r13 = UpdateInfo(13, "n", apk.url)
        assertFalse(needsDownload(r13, 13))
        assertFalse(needsDownload(UpdateInfo(12, "n", apk.url), 13))
        assertTrue(needsDownload(UpdateInfo(14, "n", apk.url), 13))
        assertTrue(needsDownload(r13, null))
        assertFalse(needsDownload(null, null))
    }
}
