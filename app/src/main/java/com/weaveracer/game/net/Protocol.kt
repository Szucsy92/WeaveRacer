/*
 * Weave Racer - net/Protocol.kt
 * The multiplayer's own language, pure Kotlin (ProtocolTest): who you are (a device id, a name, a friend code), a friend's link and how to
 * read it back from whatever text it comes in, the rooms (your inbox, a pair of friends, a race), the messages (a friend request, an
 * invite, the answer, the start, the finish, a clock ping), a pod's state as 48 bytes, and the clock offset between two phones.
 *
 * Everything that comes from the network goes through the parse functions here before it reaches the game: anyone in a room may send
 * anything.
 */
package com.weaveracer.game.net

import com.weaveracer.game.sim.ORB_COLOURS
import com.weaveracer.game.sim.PodSample
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import kotlin.math.abs

// ───────── who you are, and friends ─────────

/** The letters of codes and ids: no 0/o, 1/l (read aloud or typed, they are not mixed up). */
private const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
private val rnd = SecureRandom()

/** A new random code of [n] letters: a friend code (20: about 100 bits, it is a secret), a device id (12), a race or invite id. */
fun newCode(n: Int = 20): String = String(CharArray(n) { ALPHABET[rnd.nextInt(ALPHABET.length)] })

fun validCode(c: String, n: Int = 20) = c.length == n && c.all { it in ALPHABET }

/** A name as shown: trimmed, no control characters, at most 20 characters; empty becomes "Racer". */
fun cleanName(n: String): String = n.filter { !it.isISOControl() }.trim().take(20).ifEmpty { "Racer" }

/** You: your device id (in rooms), your name and your friend code (the secret of your inbox: whoever has it can reach you). */
data class Profile(val dev: String, val name: String, val code: String)

/** A friend: their friend code (the secret of their inbox) and name. */
data class Friend(val code: String, val name: String)

/** Your link for a friend: weaveracer://friend#<code>~<name> (the part after # never reaches a server, even if it is opened in a browser). */
fun friendLink(p: Profile) = "weaveracer://friend#${p.code}~${URLEncoder.encode(p.name, "UTF-8")}"

/** The text the share sheet sends. */
fun shareText(p: Profile) = "Race me in Weave Racer! Add me: ${friendLink(p)}\n(Or paste this whole message in Multiplayer → Add friend.)"

/**
 * A friend from any text that holds a link (a pasted message, the link itself) or just a bare 20-letter code (then [fallbackName]).
 * Null when there is none.
 */
fun parseFriend(text: String, fallbackName: String = "Friend"): Friend? {
    val m = Regex("friend#([a-z2-9]{20})(?:~([^\\s]*))?").find(text)
    if (m != null) {
        val name = m.groupValues[2].let { raw -> runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }
        return Friend(m.groupValues[1], cleanName(name.ifEmpty { fallbackName }))
    }
    val bare = Regex("(?<![a-z2-9])([a-z2-9]{20})(?![a-z2-9])").find(text.trim().lowercase()) ?: return null
    return Friend(bare.groupValues[1], cleanName(fallbackName))
}

// ───────── rooms ─────────

/** Your inbox: friend requests come in here (whoever has your link can write to it). */
fun inboxToken(code: String) = "inbox:$code"
/** Two friends' own room: invites, and whether the other is online. The same on both phones (the codes in order). */
fun pairToken(a: String, b: String) = "pair:" + listOf(a, b).sorted().joinToString(":")
/** A race's room: its secret comes with the invite. */
fun raceToken(id: String) = "race:$id"

// ───────── messages ─────────

/** key=value;key=value with the values URL-encoded: the payload of every message (at most 2000 characters). */
fun encodeKv(m: Map<String, String>): String = m.entries.joinToString(";") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

/** The other way; null for anything malformed or too long. */
fun decodeKv(s: String): Map<String, String>? {
    if (s.length > 2000) return null
    if (s.isEmpty()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (part in s.split(';')) {
        val i = part.indexOf('='); if (i <= 0) return null
        val k = part.substring(0, i); if (!k.all { it.isLetterOrDigit() }) return null
        out[k] = runCatching { URLDecoder.decode(part.substring(i + 1), "UTF-8") }.getOrNull() ?: return null
    }
    return out
}

/** A friend request into someone's inbox: who I am (my code, so they can reach me back, and my name). */
fun friendRequest(p: Profile) = encodeKv(mapOf("code" to p.code, "name" to p.name))
fun parseFriendRequest(s: String): Friend? {
    val m = decodeKv(s) ?: return null
    val code = m["code"] ?: return null
    if (!validCode(code)) return null
    return Friend(code, cleanName(m["name"] ?: ""))
}

/** The laps, the difficulty (0..2) and the course of a race. */
data class RaceRules(val laps: Int, val difficulty: Int, val course: Int, val track: Int = 0)

/** An invite: its id (also the race room's secret), the rules, and who sends it (name, device). */
data class Invite(val id: String, val rules: RaceRules, val fromName: String, val fromDev: String, val fromColour: Int = 0)

/** An orb colour from the network: 0 until [ORB_COLOURS], anything else (or nothing: an older phone) is [fallback]. */
fun cleanColour(raw: String?, fallback: Int = 0): Int = raw?.toIntOrNull()?.takeIf { it in 0 until ORB_COLOURS } ?: fallback

fun encodeInvite(v: Invite) = encodeKv(mapOf("id" to v.id, "laps" to "${v.rules.laps}", "diff" to "${v.rules.difficulty}", "course" to "${v.rules.course}", "track" to "${v.rules.track}", "name" to v.fromName, "dev" to v.fromDev, "col" to "${v.fromColour}"))
fun parseInvite(s: String): Invite? {
    val m = decodeKv(s) ?: return null
    val id = m["id"]?.takeIf { validCode(it) } ?: return null
    val laps = m["laps"]?.toIntOrNull()?.takeIf { it in 1..9 } ?: return null
    val diff = m["diff"]?.toIntOrNull()?.takeIf { it in 0..2 } ?: return null
    val course = m["course"]?.toIntOrNull()?.takeIf { it in 0..99 } ?: return null
    val dev = m["dev"]?.takeIf { validCode(it, 12) } ?: return null
    val track = m["track"]?.toIntOrNull()?.takeIf { it in 0..99 } ?: 0   // (an older phone sends none: the first course)
    return Invite(id, RaceRules(laps, diff, course, track), cleanName(m["name"] ?: ""), dev, cleanColour(m["col"]))
}

/** An answer to an invite: its id, and yes or no (with the answerer's name and device). */
data class Answer(val id: String, val yes: Boolean, val name: String, val dev: String, val colour: Int = 0)
fun encodeAnswer(a: Answer) = encodeKv(mapOf("id" to a.id, "yes" to (if (a.yes) "1" else "0"), "name" to a.name, "dev" to a.dev, "col" to "${a.colour}"))
fun parseAnswer(s: String): Answer? {
    val m = decodeKv(s) ?: return null
    val id = m["id"]?.takeIf { validCode(it) } ?: return null
    val dev = m["dev"]?.takeIf { validCode(it, 12) } ?: return null
    return Answer(id, m["yes"] == "1", cleanName(m["name"] ?: ""), dev, cleanColour(m["col"]))
}

/** One racer on the start list: device, name, grid slot and the colour of the orb (0 until [ORB_COLOURS]). */
data class Entry(val dev: String, val name: String, val slot: Int, val colour: Int = 0)

/**
 * The start list with every orb in a colour of its own, as far as the colours go: in the order of the list (the host first) each racer keeps the
 * colour asked for if it is still free, otherwise it gets the first free one. With more racers than colours the rest keep what they asked for.
 */
fun uniqueColours(entries: List<Entry>): List<Entry> {
    val used = HashSet<Int>()
    return entries.map { e ->
        val want = e.colour.coerceIn(0, ORB_COLOURS - 1)
        val got = if (want !in used) want else (0 until ORB_COLOURS).firstOrNull { it !in used } ?: want
        used += got
        e.copy(colour = got)
    }
}

/**
 * The start, from the one who invited (the host): the race, the moment of the go in the host's clock (ms), and the grid. Every phone
 * turns the moment into its own clock with its measured offset to the host's.
 */
data class Start(val id: String, val goAtHostMs: Long, val entries: List<Entry>, val rules: RaceRules)
fun encodeStart(v: Start) = encodeKv(mapOf(
    "id" to v.id, "go" to "${v.goAtHostMs}", "laps" to "${v.rules.laps}", "diff" to "${v.rules.difficulty}", "course" to "${v.rules.course}", "track" to "${v.rules.track}",
    "grid" to v.entries.joinToString(",") { "${it.dev}:${it.slot}:${URLEncoder.encode(it.name, "UTF-8")}:${it.colour}" }))
fun parseStart(s: String): Start? {
    val m = decodeKv(s) ?: return null
    val id = m["id"]?.takeIf { validCode(it) } ?: return null
    val go = m["go"]?.toLongOrNull() ?: return null
    val laps = m["laps"]?.toIntOrNull()?.takeIf { it in 1..9 } ?: return null
    val diff = m["diff"]?.toIntOrNull()?.takeIf { it in 0..2 } ?: return null
    val course = m["course"]?.toIntOrNull()?.takeIf { it in 0..99 } ?: return null
    val entries = (m["grid"] ?: return null).split(',').map { e ->
        val p = e.split(':'); if (p.size != 3 && p.size != 4) return null   // (3: the list of a phone from before the orbs' colours)
        val dev = p[0].takeIf { validCode(it, 12) } ?: return null
        val slot = p[1].toIntOrNull()?.takeIf { it in 0..7 } ?: return null
        Entry(dev, cleanName(runCatching { URLDecoder.decode(p[2], "UTF-8") }.getOrDefault("")), slot, cleanColour(p.getOrNull(3), slot % ORB_COLOURS))
    }
    if (entries.isEmpty() || entries.size > 8 || entries.map { it.slot }.toSet().size != entries.size) return null
    val track = m["track"]?.toIntOrNull()?.takeIf { it in 0..99 } ?: 0
    return Start(id, go, entries, RaceRules(laps, diff, course, track))
}

// ───────── a pod's state: 48 bytes on the fast channel ─────────

private const val STATE_VERSION: Byte = 2
const val STATE_BYTES = 48

/**
 * version (1), flags (1: crossed, turbo, finished), lap (1), spare (1), race time ms (4), x, z, heading, vx, vz (float, 5 x 4),
 * course sample (2), spare (2), finish time ms (4, -1 racing), sequence (4), height (float, 4) - little endian.
 */
fun encodeState(p: PodSample, seq: Int): ByteArray {
    val b = ByteBuffer.allocate(STATE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    val flags = (if (p.crossed) 1 else 0) or (if (p.turbo) 2 else 0) or (if (p.finishTime >= 0) 4 else 0)
    b.put(STATE_VERSION).put(flags.toByte()).put(p.lap.coerceIn(0, 120).toByte()).put(0)
    b.putInt((p.t * 1000).toInt())
    b.putFloat(p.x.toFloat()).putFloat(p.z.toFloat()).putFloat(p.heading.toFloat()).putFloat(p.vx.toFloat()).putFloat(p.vz.toFloat())
    b.putShort(p.index.coerceIn(0, 32767).toShort()).putShort(0)
    b.putInt(if (p.finishTime >= 0) (p.finishTime * 1000).toInt() else -1)
    b.putInt(seq)
    b.putFloat(p.y.toFloat())
    return b.array()
}

/** A state from the wire, checked (size, version, finite and sane numbers); null for anything else. Second: its sequence number. */
fun decodeState(bytes: ByteArray): Pair<PodSample, Int>? {
    if (bytes.size != STATE_BYTES || bytes[0] != STATE_VERSION) return null
    val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val flags = b.get(1).toInt(); val lap = b.get(2).toInt()
    b.position(4)
    val t = b.int / 1000.0
    val x = b.float.toDouble(); val z = b.float.toDouble(); val h = b.float.toDouble(); val vx = b.float.toDouble(); val vz = b.float.toDouble()
    val index = b.short.toInt(); b.short
    val fin = b.int; val seq = b.int; val y = b.float.toDouble()
    val nums = doubleArrayOf(t, x, z, h, vx, vz, y)
    if (nums.any { !it.isFinite() } || abs(y) > 500 || abs(x) > 1e6 || abs(z) > 1e6 || abs(vx) > 200 || abs(vz) > 200 || t < -10 || t > 86400 || lap < 0 || index < 0) return null
    return PodSample(t, x, z, h, vx, vz, lap, index, flags and 1 != 0, flags and 2 != 0, if (flags and 4 != 0 && fin >= 0) fin / 1000.0 else -1.0, y) to seq
}

// ───────── the clock ─────────

/** A ping: our clock at sending. A pong: that, and the other's clock at answering. */
fun encodePing(t0: Long) = encodeKv(mapOf("t0" to "$t0"))
fun parsePing(s: String): Long? = decodeKv(s)?.get("t0")?.toLongOrNull()
fun encodePong(t0: Long, t1: Long) = encodeKv(mapOf("t0" to "$t0", "t1" to "$t1"))
fun parsePong(s: String): Pair<Long, Long>? { val m = decodeKv(s) ?: return null; return (m["t0"]?.toLongOrNull() ?: return null) to (m["t1"]?.toLongOrNull() ?: return null) }

/**
 * The other phone's clock against ours, from ping-pongs (NTP's way: its clock at answering minus the middle of our send and receive),
 * trusting the round trips that were quickest (the least delayed one way or the other).
 */
class ClockSync {
    private val samples = ArrayList<Pair<Long, Long>>()   // (offset, round trip)
    /** A pong back: sent at [t0] (ours), answered at [t1] (theirs), received at [t2] (ours). */
    fun add(t0: Long, t1: Long, t2: Long) {
        val rtt = t2 - t0
        if (rtt < 0 || rtt > 10_000) return
        samples += (t1 - (t0 + t2) / 2) to rtt
        if (samples.size > 16) samples.removeAt(0)
    }
    val count get() = samples.size
    /** Their clock minus ours (ms): the mean of the three quickest round trips; 0 with none. */
    val offset: Long get() = samples.sortedBy { it.second }.take(3).let { q -> if (q.isEmpty()) 0L else q.sumOf { it.first } / q.size }
    /** The quickest round trip (ms), -1 with none. */
    val rtt: Long get() = samples.minOfOrNull { it.second } ?: -1L
}
