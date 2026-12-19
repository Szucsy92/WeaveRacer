/*
 * Weave Racer - net/RaceNet.kt
 * The multiplayer: you and your friends, invites, and a race with them over the phone-to-phone link (Transport.kt).
 *
 *  - You have a device id, a name and a friend code (NetStore); your link carries the code. Whoever opens it (or pastes it) adds you and
 *    sends a friend request into your inbox room (inbox:<your code>): you add them back. While the game is open you are in your inbox
 *    and in one room with each friend (pair:<both codes>): that room shows whether the friend is online and carries the invites.
 *  - An invite (the host's): a race id (the race room's secret), the rules. Each friend answers yes or no. All in the race room
 *    (race:<id>); the others measure their clock against the host's there (ping / pong). The host starts it: the moment of the go in
 *    its clock and the grid; every phone turns that into its own clock and the countdown ends on all of them together.
 *  - In the race each phone sends its pod's state 30 times a second (44 bytes, the unreliable channel); the others' states come into a
 *    RemoteTrack each, which the game reads every frame. The finish and a leave go reliably.
 *
 * Everything here runs on the main thread (the transport's callbacks, the UI); the game's thread only calls [sendState], reads [tracks],
 * [session] and [pendingStart], and calls [startConsumed] / [leaveRace] (posted).
 */
package com.weaveracer.game.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.weaveracer.game.sim.PodSample
import com.weaveracer.game.sim.RemoteTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

/** The game's own small store for the multiplayer: who you are and your friends (SharedPreferences). */
class NetStore(context: Context) {
    private val p = context.getSharedPreferences("net", Context.MODE_PRIVATE)
    /** You (made on first use: a device id, the name "Racer", a new friend code). */
    fun profile(): Profile {
        val dev = p.getString("dev", null)?.takeIf { validCode(it, 12) } ?: newCode(12).also { p.edit().putString("dev", it).apply() }
        val code = p.getString("code", null)?.takeIf { validCode(it) } ?: newCode().also { p.edit().putString("code", it).apply() }
        return Profile(dev, cleanName(p.getString("name", "") ?: ""), code)
    }
    fun setName(n: String) = p.edit().putString("name", cleanName(n)).apply()
    /** Friends, one per line: code TAB name. */
    fun friends(): List<Friend> = (p.getString("friends", "") ?: "").lines().mapNotNull { l ->
        val t = l.split('\t'); if (t.size != 2 || !validCode(t[0])) null else Friend(t[0], cleanName(t[1]))
    }
    fun saveFriends(list: List<Friend>) = p.edit().putString("friends", list.joinToString("\n") { "${it.code}\t${it.name}" }).apply()
}

/** A friend as the UI shows them. */
data class FriendUi(val code: String, val name: String, val online: Boolean)

/** The host's lobby: whom it invited, who said yes / no; it can start once anyone said yes. */
data class HostUi(val invited: List<String>, val accepted: List<String>, val declined: List<String>, val canStart: Boolean)

/** What the multiplayer screen shows. */
data class NetUi(
    val name: String = "",
    val friends: List<FriendUi> = emptyList(),
    /** An invite for you: who, the rules. */
    val incoming: Invite? = null,
    val hosting: HostUi? = null,
    /** You said yes: waiting for the host's start (or the start is set: [startsInMs]). */
    val waiting: String? = null,
    val startsInMs: Long? = null,
    val message: String? = null,
    val inRace: Boolean = false,
)

/** A race being set up or run: its id and room, the rules, the grid (once started), the host's device, and the clock against the host's. */
class Session(val id: String, val room: PeerRoom, val rules: RaceRules, val hostDev: String, val isHost: Boolean) {
    var entries: List<Entry> = emptyList()
    val clock = ClockSync()
    var goAtLocalMs = 0L
    var started = false
    /** Who left (by device): shown as out. */
    val gone = ConcurrentHashMap.newKeySet<String>()
}

class RaceNet(context: Context, private val relays: List<String>, private val turn: TurnConfig?) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val store = NetStore(app)
    var me: Profile = store.profile(); private set
    /** The colour of my orb (0 until ORB_COLOURS, the setting): it goes out in my invite, in my answer and, if I host, in the start list. */
    @Volatile var myColour = 0
    private var friends: MutableList<Friend> = store.friends().toMutableList()
    private var transport: WebRtcTransport? = null
    private var inbox: PeerRoom? = null
    private val pairs = HashMap<String, PeerRoom>()
    private val online = HashMap<String, Boolean>()
    private var started = false

    private val _ui = MutableStateFlow(NetUi(name = me.name))
    val ui: StateFlow<NetUi> = _ui

    // the race, as the game thread sees it
    @Volatile var session: Session? = null; private set
    /** The other pods' states, by device (the game reads them every frame). */
    val tracks = ConcurrentHashMap<String, RemoteTrack>()
    /** A start for the game to carry out: the session; it calls [startConsumed] once it has begun the race. */
    @Volatile var pendingStart: Session? = null; private set
    private var seq = 0

    // the host's lobby
    private var hostInvited = LinkedHashMap<String, String>()   // friend code -> name
    private val hostAccepted = LinkedHashMap<String, Answer>()   // device -> answer
    private val hostDeclined = LinkedHashSet<String>()
    private var incomingFrom: String? = null                      // the friend code the invite came from
    private var incoming: Invite? = null

    // ───────── on / off ─────────
    /** The game is open: into the inbox and the friends' rooms (the transport is made the first time). */
    fun start() {
        if (started) return
        started = true
        val t = transport ?: runCatching { WebRtcTransport(app, relays, turn) }.getOrNull()?.also { transport = it }
        if (t == null) { note("Multiplayer is not available on this phone"); return }
        inbox = t.join(inboxToken(me.code), me.dev, object : RoomListener {
            override fun onPeerJoin(peerId: String) {}
            override fun onPeerLeave(peerId: String) {}
            override fun onMessage(action: String, data: String, peerId: String) { if (action == "friend") parseFriendRequest(data)?.let { gotFriend(it) } }
        })
        for (f in friends) joinPair(f)
        // remind each friend of us (they may not have us yet: a request can be missed while their game is closed)
        for (f in friends) knock(f)
        publish()
    }

    /** The game goes to the background (not in a race): out of every room. */
    fun stop() {
        if (!started || session != null) return
        doStop()
    }

    private fun doStop() {
        started = false
        inbox?.leave(); inbox = null
        for (r in pairs.values) r.leave()
        pairs.clear(); online.clear()
        publish()
    }

    /** The activity is gone: out of every room, the race too. */
    fun shutdown() {
        session?.let { it.room.send("bye", ""); it.room.leave() }
        session = null; pendingStart = null
        started = true; doStop()
    }

    fun setName(n: String) {
        store.setName(n); me = store.profile(); publish()
    }

    // ───────── friends ─────────
    /** Adds the friend in [text] (a link, a message with it, a bare code); false when there is none in it. */
    fun addFriend(text: String): Boolean {
        val f = parseFriend(text) ?: return false
        if (f.code == me.code) { note("That is your own link"); return true }
        val known = friends.indexOfFirst { it.code == f.code }
        if (known >= 0) friends[known] = f else friends += f
        store.saveFriends(friends)
        if (started) { joinPair(f); knock(f) }
        note("${f.name} added"); publish()
        return true
    }

    fun removeFriend(code: String) {
        friends.removeAll { it.code == code }; store.saveFriends(friends)
        pairs.remove(code)?.leave(); online.remove(code); publish()
    }

    /** A friend request came into our inbox: they have our link; we add them back. */
    private fun gotFriend(f: Friend) {
        if (f.code == me.code) return
        val known = friends.indexOfFirst { it.code == f.code }
        if (known >= 0) { if (friends[known].name == f.name) return; friends[known] = f } else { friends += f; note("${f.name} added you") }
        store.saveFriends(friends)
        joinPair(f); publish()
    }

    /** A friend request into [f]'s inbox, a few times over 20 s (the events are not kept: one of them must arrive while their game is open). */
    private fun knock(f: Friend) {
        val t = transport ?: return
        val room = t.join(inboxToken(f.code), me.dev, quiet)
        for (at in longArrayOf(800, 3_000, 8_000, 15_000)) main.postDelayed({ room.broadcastEvent("friend", friendRequest(me)) }, at)
        main.postDelayed({ room.leave() }, 20_000)
    }
    private val quiet = object : RoomListener {
        override fun onPeerJoin(peerId: String) {}
        override fun onPeerLeave(peerId: String) {}
        override fun onMessage(action: String, data: String, peerId: String) {}
    }

    /** The room with friend [f]: online when the other is in it; invites and answers come here. */
    private fun joinPair(f: Friend) {
        if (pairs.containsKey(f.code)) return
        val t = transport ?: return
        pairs[f.code] = t.join(pairToken(me.code, f.code), me.dev, object : RoomListener {
            override fun onPeerJoin(peerId: String) { online[f.code] = true; publish() }
            override fun onPeerLeave(peerId: String) { online[f.code] = (pairs[f.code]?.peers?.isNotEmpty() == true); publish() }
            override fun onMessage(action: String, data: String, peerId: String) {
                when (action) {
                    "inv" -> parseInvite(data)?.let { gotInvite(it, f) }
                    "ans" -> parseAnswer(data)?.let { gotAnswer(it, f) }
                    "uninv" -> if (incoming?.id == data) { incoming = null; incomingFrom = null; publish() }
                }
            }
        })
    }

    // ───────── invites ─────────
    /** Invites the friends [codes] to a race with [rules]: we host it. */
    fun challenge(codes: List<String>, rules: RaceRules) {
        val t = transport ?: return
        if (session != null || codes.isEmpty()) return
        val id = newCode()
        hostInvited = LinkedHashMap(codes.mapNotNull { c -> friends.firstOrNull { it.code == c }?.let { c to it.name } }.toMap())
        hostAccepted.clear(); hostDeclined.clear()
        val s = Session(id, t.join(raceToken(id), me.dev, raceListener()), rules, me.dev, true)
        session = s
        val inv = encodeInvite(Invite(id, rules, me.name, me.dev, myColour))
        // the invite: on the link if there is one, and over the relays (it reaches a friend with no link yet) - a few times
        for (at in longArrayOf(0, 2_500, 6_000, 12_000, 20_000)) main.postDelayed({
            if (session !== s || s.started) return@postDelayed
            for (c in hostInvited.keys) if (c !in answeredCodes) pairs[c]?.let { it.send("inv", inv); it.broadcastEvent("inv", inv) }
        }, at)
        publish()
    }
    private val answeredCodes = HashSet<String>()

    private fun gotInvite(v: Invite, from: Friend) {
        if (session != null) return   // racing or hosting: no
        if (incoming?.id == v.id) return
        incoming = v; incomingFrom = from.code
        publish()
    }

    /** Our answer to the invite on show. */
    fun answer(yes: Boolean) {
        val v = incoming ?: return
        val code = incomingFrom ?: return
        val t = transport ?: return
        incoming = null; incomingFrom = null
        val a = encodeAnswer(Answer(v.id, yes, me.name, me.dev, myColour))
        pairs[code]?.let { it.send("ans", a); it.broadcastEvent("ans", a) }
        if (yes) {
            val s = Session(v.id, t.join(raceToken(v.id), me.dev, raceListener()), v.rules, v.fromDev, false)
            session = s
            pingHost(s)
        }
        publish()
    }

    private fun gotAnswer(a: Answer, from: Friend) {
        val s = session ?: return
        if (!s.isHost || s.started || a.id != s.id) return
        answeredCodes += from.code
        if (a.yes) hostAccepted[a.dev] = a.copy(name = from.name) else hostDeclined += from.code
        publish()
        // everyone answered and someone is coming: go
        if (hostInvited.keys.all { it in answeredCodes } && hostAccepted.isNotEmpty()) startRace()
        if (hostInvited.keys.all { it in answeredCodes } && hostAccepted.isEmpty()) { note("Nobody can race now"); cancel() }
    }

    /** The host's start: the grid in the order of the answers (the host in front), the go START_LEAD_MS from now. */
    fun startRace() {
        val s = session ?: return
        if (!s.isHost || s.started || hostAccepted.isEmpty()) return
        // (every orb its own colour as far as they go: the host's choice first, then the answers in order; the list goes to everyone, so all phones agree)
        val entries = uniqueColours(listOf(Entry(me.dev, me.name, 0, myColour)) + hostAccepted.values.mapIndexed { k, a -> Entry(a.dev, a.name, k + 1, a.colour) }.take(7))
        val go = System.currentTimeMillis() + START_LEAD_MS
        val start = Start(s.id, go, entries, s.rules)
        val msg = encodeStart(start)
        // to every invited friend (on the link and over the relays), and in the race room; again a moment later
        for (at in longArrayOf(0, 700, 1_800)) main.postDelayed({
            s.room.send("start", msg); s.room.broadcastEvent("start", msg)
        }, at)
        begin(s, start, go)
    }

    /** Called off: the host takes back its invites; whoever waits is told. */
    fun cancel() {
        val s = session ?: return
        if (s.started) return
        if (s.isHost) for (c in hostInvited.keys) pairs[c]?.let { it.send("uninv", s.id); it.broadcastEvent("uninv", s.id) }
        else s.room.send("bye", "")
        s.room.leave(); session = null; tracks.clear()
        hostInvited.clear(); hostAccepted.clear(); hostDeclined.clear(); answeredCodes.clear()
        publish()
    }

    // ───────── the race room ─────────
    private fun raceListener() = object : RoomListener {
        override fun onPeerJoin(peerId: String) { publish() }
        override fun onPeerLeave(peerId: String) { publish() }
        override fun onMessage(action: String, data: String, peerId: String) {
            val s = session ?: return
            when (action) {
                "ping" -> if (s.isHost) parsePing(data)?.let { t0 -> s.room.send("pong", encodePong(t0, System.currentTimeMillis()), listOf(peerId)) }
                "pong" -> if (peerId == s.hostDev) parsePong(data)?.let { (t0, t1) -> s.clock.add(t0, t1, System.currentTimeMillis()) }
                "start" -> if (!s.isHost && !s.started && peerId == s.hostDev) parseStart(data)?.takeIf { it.id == s.id }?.let { st ->
                    begin(s, st, st.goAtHostMs - s.clock.offset)
                }
                "bye" -> { s.gone += peerId; publish() }
            }
        }
        override fun onFast(bytes: ByteArray, peerId: String) {
            val s = session ?: return
            if (!s.started || s.entries.none { it.dev == peerId } || peerId == me.dev) return
            val (p, _) = decodeState(bytes) ?: return
            val track = tracks.getOrPut(peerId) { RemoteTrack() }
            synchronized(track) { track.push(p) }
        }
    }

    /** A joiner measures its clock against the host's: a ping every 400 ms until the start (and a few after, for the record). */
    private fun pingHost(s: Session) {
        val r = object : Runnable {
            override fun run() {
                if (session !== s || s.isHost) return
                s.room.send("ping", encodePing(System.currentTimeMillis()), listOf(s.hostDev))
                if (!s.started || s.clock.count < 8) main.postDelayed(this, 400)
            }
        }
        main.postDelayed(r, 200)
    }

    /** The start is set: the game begins the race so that its go falls on [goAtLocalMs]. */
    private fun begin(s: Session, st: Start, goAtLocalMs: Long) {
        s.entries = st.entries; s.goAtLocalMs = goAtLocalMs; s.started = true
        tracks.clear()
        pendingStart = s
        publish()
    }

    /** The game has begun the race. */
    fun startConsumed() { pendingStart = null; main.post { publish() } }

    /** Our pod's state (the game's thread, 30 times a second). */
    fun sendState(p: PodSample) {
        val s = session ?: return
        if (!s.started) return
        s.room.sendFast(encodeState(p, ++seq))
    }

    /** Out of the race (it ended, or we left it): the others are told. */
    fun leaveRace() {
        main.post {
            val s = session ?: return@post
            s.room.send("bye", "")
            main.postDelayed({ s.room.leave() }, 1_000)
            session = null; pendingStart = null
            hostInvited.clear(); hostAccepted.clear(); hostDeclined.clear(); answeredCodes.clear()
            publish()
        }
    }

    // ───────── the UI ─────────
    private fun note(m: String) { lastNote = m; publish(); main.postDelayed({ if (lastNote == m) { lastNote = null; publish() } }, 4_000) }
    private var lastNote: String? = null

    private fun publish() {
        val s = session
        _ui.value = NetUi(
            name = me.name,
            friends = friends.map { FriendUi(it.code, it.name, online[it.code] == true) },
            incoming = incoming,
            hosting = if (s != null && s.isHost && !s.started) HostUi(hostInvited.values.toList(), hostAccepted.values.map { it.name },
                hostDeclined.mapNotNull { hostInvited[it] }, hostAccepted.isNotEmpty()) else null,
            waiting = if (s != null && !s.isHost && !s.started) "Waiting for the start…" else null,
            startsInMs = if (s != null && s.started && pendingStart != null) s.goAtLocalMs else null,
            message = lastNote,
            inRace = s?.started == true,
        )
    }

    /** Your link to share. */
    fun shareMessage() = shareText(me)

    companion object {
        /** The go is this long after the host's start (the start message has to reach everyone first, even over the relays). */
        const val START_LEAD_MS = 7_000L
    }
}
