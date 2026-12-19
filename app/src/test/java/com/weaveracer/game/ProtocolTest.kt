/*
 * Weave Racer - ProtocolTest.kt
 * The multiplayer's language (net/Protocol.kt): links read back from any text, the rooms the same on both phones, every message there
 * and back, nothing malformed let through, a pod state in 48 bytes, and the clock offset from ping-pongs.
 */
package com.weaveracer.game

import com.weaveracer.game.net.*
import com.weaveracer.game.sim.PodSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private val me = Profile(newCode(12), "Anna Ü", newCode())

    @Test fun aFriendsLinkComesBackFromAnyText() {
        val f = parseFriend(shareText(me))!!
        assertEquals(me.code, f.code); assertEquals("Anna Ü", f.name)
        assertEquals(me.code, parseFriend(friendLink(me))!!.code)
        assertEquals(me.code, parseFriend("  ${me.code.uppercase()} ", "Bob")!!.code)
        assertEquals("Bob", parseFriend(me.code, "Bob")!!.name)
        assertNull(parseFriend("hello there"))
        assertNull(parseFriend("abc"))
        assertTrue(validCode(newCode()) && validCode(newCode(12), 12))
        assertEquals("Racer", cleanName("  \u0007 "))
        assertEquals(20, cleanName("x".repeat(50)).length)
    }

    @Test fun theRoomsAreTheSameOnBothPhones() {
        val a = newCode(); val b = newCode()
        assertEquals(pairToken(a, b), pairToken(b, a))
        assertTrue(inboxToken(a) != pairToken(a, b))
    }

    @Test fun everyMessageThereAndBack() {
        assertEquals(Friend(me.code, me.name), parseFriendRequest(friendRequest(me)))
        val inv = Invite(newCode(), RaceRules(3, 1, 0), "Anna; =x", me.dev)
        assertEquals(inv, parseInvite(encodeInvite(inv)))
        val ans = Answer(inv.id, true, "Bob", newCode(12))
        assertEquals(ans, parseAnswer(encodeAnswer(ans)))
        val st = Start(inv.id, 1_766_000_000_000L, listOf(Entry(me.dev, "Anna, the: fast", 0), Entry(ans.dev, "Bob", 1)), inv.rules)
        assertEquals(st, parseStart(encodeStart(st)))
        assertEquals(123L, parsePing(encodePing(123)))
        assertEquals(1L to 2L, parsePong(encodePong(1, 2)))
    }

    @Test fun nothingMalformedGetsThrough() {
        assertNull(parseInvite("id=x;laps=3"))
        assertNull(parseInvite(encodeKv(mapOf("id" to newCode(), "laps" to "99", "diff" to "1", "course" to "0", "name" to "a", "dev" to newCode(12)))))
        assertNull(parseFriendRequest("code=short;name=x"))
        assertNull(decodeKv("no-equals"))
        assertNull(decodeKv("a=b;" + "x".repeat(3000)))
        // a start with two pods on one slot, or none at all
        assertNull(parseStart(encodeStart(Start(newCode(), 1, listOf(Entry(newCode(12), "a", 0), Entry(newCode(12), "b", 0)), RaceRules(3, 1, 0)))))
        assertNull(parseStart(encodeKv(mapOf("id" to newCode(), "go" to "1", "laps" to "3", "diff" to "1", "course" to "0", "grid" to "bad"))))
    }

    @Test fun aPodStateIn48Bytes() {
        val p = PodSample(61.234, -120.5, 88.25, 2.5, 33.0, -4.5, 2, 1234, true, true, 61.2, 7.25)
        val b = encodeState(p, 77)
        assertEquals(STATE_BYTES, b.size)
        val (q, seq) = decodeState(b)!!
        assertEquals(77, seq)
        assertEquals(p.t, q.t, 0.001); assertEquals(p.x, q.x, 0.001); assertEquals(p.z, q.z, 0.001); assertEquals(p.heading, q.heading, 1e-6)
        assertEquals(p.vx, q.vx, 1e-5); assertEquals(p.lap, q.lap); assertEquals(p.index, q.index); assertTrue(q.crossed && q.turbo)
        assertEquals(61.2, q.finishTime, 0.001); assertEquals(7.25, q.y, 1e-6)
        // racing: no finish time
        assertEquals(-1.0, decodeState(encodeState(p.copy(finishTime = -1.0), 1))!!.first.finishTime, 0.0)
        // junk
        assertNull(decodeState(ByteArray(10)))
        val bad = b.copyOf(); bad[0] = 9; assertNull(decodeState(bad))
        val nan = encodeState(p.copy(x = Double.NaN), 1); assertNull(decodeState(nan))
        val far = encodeState(p.copy(x = 1e7), 1); assertNull(decodeState(far))
    }

    @Test fun theClockOffsetFromPingPongs() {
        val c = ClockSync()
        // their clock is 5000 ms ahead; the one-way trips vary, the quickest round trips are the truest
        val trips = listOf(40L to 40L, 200L to 30L, 35L to 35L, 30L to 300L, 50L to 50L)
        var t = 1000L
        for ((out, back) in trips) { c.add(t, t + out + 5000, t + out + back); t += 500 }
        assertTrue("offset ${c.offset}", kotlin.math.abs(c.offset - 5000) <= 10)
        assertEquals(70L, c.rtt)
        c.add(10, 5, 5)   // a negative round trip: ignored
        assertEquals(5, c.count)
    }
}
