/*
 * Weave Racer - net/Transport.kt
 * The phone-to-phone link of the multiplayer, built on OurPlace's: a WebRTC data channel between the two phones, set up through
 * encrypted signalling on public Nostr relays (no server of our own). The phone with the smaller id makes the offer. If no direct link
 * comes up (e.g. both on mobile data behind carrier NAT), the messages go over the relays instead, encrypted with the same room key.
 *
 * Unlike OurPlace (positions every few seconds), a race needs the other pods' states many times a second, as fresh as can be: each link
 * has TWO channels: "pp" (ordered, reliable: invites, the start, the finish) and "st" (unordered, no retransmits: the pod states - a
 * late state is worthless, the next one is already on its way, so nothing waits for a lost one). Over the relays the states are thinned
 * to one every RELAY_STATE_MS (the newest always goes).
 *
 * Parts: RoomListener / PeerRoom (what the game sees), WebRtcTransport (ICE servers, rooms), Room (announce, links, relay fallback,
 * offer / answer, the two channels, send / sendFast / broadcast / leave), timings.
 */
package com.weaveracer.game.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** A room's events (all on the main thread). [data] of a message is the protocol's own string (see Protocol.kt). */
interface RoomListener {
    fun onPeerJoin(peerId: String)
    fun onPeerLeave(peerId: String)
    fun onMessage(action: String, data: String, peerId: String)
    /** A pod state (the fast channel, or thinned over the relays). */
    fun onFast(bytes: ByteArray, peerId: String) {}
}

/** One room (an inbox, a pair of friends, or a race). */
interface PeerRoom {
    /** Everyone reachable now: by a direct link or over the relays. */
    val peers: Set<String>
    /** Those with a direct link (the race is smooth only with these). */
    val direct: Set<String>
    /** A message to [targets] (null: everyone in the room), reliable. */
    fun send(action: String, data: String, targets: Collection<String>? = null)
    /** A pod state to everyone: the unreliable channel, or over the relays, thinned. */
    fun sendFast(bytes: ByteArray)
    /** An event over the relays to whoever is listening in the room, even with no link yet (an invite, a friend request). */
    fun broadcastEvent(action: String, data: String)
    fun leave()
}

/** Optional TURN server (for networks where no direct link comes up). */
data class TurnConfig(val urls: List<String>, val username: String?, val credential: String?)

/** The transport: WebRTC data channels, signalling on the Nostr relays [relays]. Every callback comes on the main thread. */
class WebRtcTransport(context: Context, relays: List<String>, private val turn: TurnConfig? = null) {
    private val main = Handler(Looper.getMainLooper())
    private val pool = RelayPool(relays, defaultHttp())
    private val factory: PeerConnectionFactory

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    /** STUN (and TURN if set) servers: the two phones find their public addresses through these. */
    private fun iceServers(): List<PeerConnection.IceServer> {
        val l = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.nextcloud.com:3478").createIceServer())
        if (turn != null && turn.urls.isNotEmpty()) l += PeerConnection.IceServer.builder(turn.urls)
            .setUsername(turn.username ?: "").setPassword(turn.credential ?: "").createIceServer()
        return l
    }

    /** Into the room of [token] (its secret: the topic and the key come from it), with [selfId] as our id in it. */
    fun join(token: String, selfId: String, listener: RoomListener): PeerRoom = Room(token, selfId, listener)

    /** One peer's link: the connection, its two channels, whether it is up, and when it last spoke. */
    private inner class Link(val peerId: String, val pc: PeerConnection, val startedAt: Long = System.currentTimeMillis()) {
        @Volatile var channel: DataChannel? = null
        @Volatile var fast: DataChannel? = null
        @Volatile var open = false
        @Volatile var openedAt = 0L
        @Volatile var rxAt = 0L
    }

    private inner class Room(token: String, private val selfId: String, val listener: RoomListener) : PeerRoom {
        private val crypto = RoomCrypto(token)
        private val links = ConcurrentHashMap<String, Link>()
        private val signaling = NostrSignaling(pool, crypto) { s -> main.post { onSignal(s) } }
        @Volatile private var left = false
        private var lastHiReply = 0L

        // ───────── announcing ourselves ─────────
        /** "hi" every 3 s while we have nobody, every 10 s with a link (the other side builds its link from it). */
        private val announce = object : Runnable {
            override fun run() {
                if (left) return
                signaling.publish(hi())
                reap(); updateRelay()
                main.postDelayed(this, if (links.values.any { it.open } || relayPeers.isNotEmpty()) 10_000 else 3_000)
            }
        }
        private fun hi() = JSONObject().put("t", "hi").put("from", selfId)

        override val peers: Set<String> get() = direct + relayPeers
        override val direct: Set<String> get() = links.values.filter { it.open }.map { it.peerId }.toSet()

        init { signaling.start(); main.postDelayed(announce, 300) }

        /** A link that has not opened in 20 s is given up (a new offer may follow). */
        private fun reap() {
            val now = System.currentTimeMillis()
            for (l in links.values) if (!l.open && now - l.startedAt > 20_000) drop(l.peerId, false)
        }

        // ───────── the relay fallback ─────────
        private val seenAt = HashMap<String, Long>()
        private val unlinkedSince = HashMap<String, Long>()
        private val relayPeers = LinkedHashSet<String>()
        private val lastOffer = HashMap<String, Long>()
        private fun linked(id: String) = links[id]?.open == true

        /** A peer seen on the relays but with no direct link for RELAY_AFTER_MS is reached over the relays meanwhile. */
        private fun updateRelay() {
            val now = System.currentTimeMillis()
            seenAt.entries.removeAll { (id, at) -> now - at > RELAY_TTL_MS && id !in relayPeers }
            for ((id, at) in seenAt.toList()) {
                if (linked(id)) { unlinkedSince.remove(id); relayPeers.remove(id); continue }
                val since = unlinkedSince.getOrPut(id) { now }
                val want = now - at < RELAY_TTL_MS && now - since >= RELAY_AFTER_MS
                if (want && relayPeers.add(id)) listener.onPeerJoin(id)
                else if (!want && relayPeers.remove(id)) { seenAt.remove(id); unlinkedSince.remove(id); listener.onPeerLeave(id) }
            }
        }

        // the pod states over the relays: the newest one every RELAY_STATE_MS
        private var pendingFast: ByteArray? = null
        private var lastFastRelay = 0L
        private val flushFast = Runnable { pendingFast?.let { b -> pendingFast = null; relayFastNow(b) } }
        private fun relayFast(bytes: ByteArray) {
            val now = System.currentTimeMillis()
            val since = now - lastFastRelay
            if (since < RELAY_STATE_MS) {
                val first = pendingFast == null
                pendingFast = bytes
                if (first) main.postDelayed(flushFast, RELAY_STATE_MS - since)
                return
            }
            relayFastNow(bytes)
        }
        private fun relayFastNow(bytes: ByteArray) {
            val live = relayPeers.filter { !linked(it) }
            if (left || live.isEmpty()) return
            lastFastRelay = System.currentTimeMillis(); main.removeCallbacks(flushFast)
            relayNow("~st", Base64.encodeToString(bytes, Base64.NO_WRAP), live)
        }
        private fun relayNow(action: String, data: String, targets: List<String>) {
            if (left || targets.isEmpty()) return
            signaling.publish(JSONObject().put("t", "msg").put("from", selfId).put("to", JSONArray(targets)).put("a", action).put("d", data))
        }

        // ───────── building a link ─────────
        private fun newLink(peerId: String, initiator: Boolean): Link {
            val cfg = PeerConnection.RTCConfiguration(iceServers()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
            lateinit var link: Link
            val gathered = java.util.concurrent.atomic.AtomicBoolean(false)
            val observer = object : PeerConnection.Observer {
                override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
                override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                    if (s == PeerConnection.IceConnectionState.FAILED || s == PeerConnection.IceConnectionState.CLOSED || s == PeerConnection.IceConnectionState.DISCONNECTED)
                        main.post { drop(peerId, true) }
                }
                override fun onIceConnectionReceivingChange(b: Boolean) {}
                override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {
                    if (s == PeerConnection.IceGatheringState.COMPLETE) main.post { sendLocalDescription(link, gathered) }
                }
                override fun onIceCandidate(c: IceCandidate?) {}
                override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
                override fun onAddStream(s: MediaStream?) {}
                override fun onRemoveStream(s: MediaStream?) {}
                override fun onDataChannel(dc: DataChannel) { if (!initiator) attach(link, dc) }
                override fun onRenegotiationNeeded() {}
            }
            val pc = factory.createPeerConnection(cfg, observer) ?: throw IllegalStateException("PeerConnection")
            link = Link(peerId, pc)
            links[peerId] = link
            // if the gathering of candidates never completes, the ones found so far go after 3 s
            main.postDelayed({ sendLocalDescription(link, gathered) }, 3_000)
            return link
        }

        private fun sendLocalDescription(link: Link, once: java.util.concurrent.atomic.AtomicBoolean) {
            if (left || links[link.peerId] !== link || !once.compareAndSet(false, true)) return
            val d = link.pc.localDescription ?: return
            signaling.publish(JSONObject().put("t", if (d.type == SessionDescription.Type.OFFER) "offer" else "answer")
                .put("from", selfId).put("to", link.peerId).put("sdp", d.description))
        }

        /** A channel of a link: "pp" (reliable) opens the link; "st" (fast) carries the pod states. */
        private fun attach(link: Link, dc: DataChannel) {
            val fastOne = dc.label() == "st"
            if (fastOne) link.fast = dc else link.channel = dc
            dc.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(p: Long) {}
                override fun onStateChange() {
                    if (fastOne) return
                    if (dc.state() == DataChannel.State.OPEN) main.post {
                        if (!link.open && links[link.peerId] === link) {
                            link.open = true; link.openedAt = System.currentTimeMillis(); link.rxAt = link.openedAt; unlinkedSince.remove(link.peerId)
                            if (!relayPeers.remove(link.peerId)) listener.onPeerJoin(link.peerId)
                        }
                    } else if (dc.state() == DataChannel.State.CLOSED) main.post { drop(link.peerId, true) }
                }
                override fun onMessage(b: DataChannel.Buffer) {
                    val bytes = ByteArray(b.data.remaining()).also { b.data.get(it) }
                    main.post {
                        if (left) return@post
                        link.rxAt = System.currentTimeMillis()
                        if (fastOne) listener.onFast(bytes, link.peerId)
                        else runCatching { val o = JSONObject(String(bytes, Charsets.UTF_8)); listener.onMessage(o.getString("a"), o.optString("d"), link.peerId) }
                    }
                }
            })
        }

        // ───────── the signals: hi / offer / answer / msg ─────────
        private fun onSignal(s: JSONObject) {
            if (left) return
            val from = s.optString("from"); if (from.isEmpty() || from == selfId) return
            val now = System.currentTimeMillis()
            seenAt[from] = now
            if (s.optString("t") == "msg") {
                // a broadcast (an invite, a friend request): delivered, no link built for it
                if (s.optBoolean("b")) { s.optString("a").takeIf { it.isNotEmpty() }?.let { listener.onMessage(it, s.optString("d"), from) }; return }
                val to = s.optJSONArray("to")
                if (to != null && (0 until to.length()).none { to.optString(it) == selfId }) return
                // the peer talks over the relays while our link to it has been silent long: it is dead on its side; we answer there too
                links[from]?.let { l -> if (l.open && now - l.openedAt > SILENT_LINK_MS && now - l.rxAt > SILENT_LINK_MS) drop(from, false) }
                if (!linked(from) && relayPeers.add(from)) { unlinkedSince[from] = now - RELAY_AFTER_MS; listener.onPeerJoin(from) }
                val a = s.optString("a"); if (a.isEmpty()) return
                if (a == "~st") runCatching { listener.onFast(Base64.decode(s.optString("d"), Base64.NO_WRAP), from) }
                else listener.onMessage(a, s.optString("d"), from)
                return
            }
            val to = s.optString("to", "")
            if (to.isNotEmpty() && to != selfId) return
            when (s.optString("t")) {
                "hi" -> if (!links.containsKey(from)) {
                    if (selfId < from) {
                        // with a relay peer the direct link is tried again only now and then (the relays carry it meanwhile)
                        val wait = if (from in relayPeers) RELAY_RETRY_P2P_MS else 0L
                        if (now - (lastOffer[from] ?: 0L) >= wait) { lastOffer[from] = now; startOffer(from) }
                    } else if (from !in relayPeers && now - lastHiReply > 2000) {
                        // we wait for its offer: say hi at once, so it does not wait for our next one
                        lastHiReply = now; signaling.publish(hi())
                    }
                }
                "offer" -> if (to == selfId) acceptOffer(from, s.optString("sdp"))
                "answer" -> if (to == selfId) links[from]?.pc?.setRemoteDescription(NoopSdp(), SessionDescription(SessionDescription.Type.ANSWER, s.optString("sdp")))
            }
            updateRelay()
        }

        private fun startOffer(peerId: String) {
            runCatching {
                val link = newLink(peerId, true)
                attach(link, link.pc.createDataChannel("pp", DataChannel.Init().apply { ordered = true })!!)
                attach(link, link.pc.createDataChannel("st", DataChannel.Init().apply { ordered = false; maxRetransmits = 0 })!!)
                link.pc.createOffer(object : NoopSdp() {
                    override fun onCreateSuccess(d: SessionDescription) { link.pc.setLocalDescription(NoopSdp(), d) }
                }, MediaConstraints())
            }
        }

        private fun acceptOffer(peerId: String, sdp: String) {
            links[peerId]?.let { if (it.open) return; drop(peerId, false) }
            runCatching {
                val link = newLink(peerId, false)
                link.pc.setRemoteDescription(object : NoopSdp() {
                    override fun onSetSuccess() {
                        link.pc.createAnswer(object : NoopSdp() {
                            override fun onCreateSuccess(d: SessionDescription) { link.pc.setLocalDescription(NoopSdp(), d) }
                        }, MediaConstraints())
                    }
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
        }

        // ───────── drop, send, leave ─────────
        private fun drop(peerId: String, notify: Boolean) {
            val l = links.remove(peerId) ?: return
            runCatching {
                l.channel?.let { it.unregisterObserver(); it.close() }; l.fast?.let { it.unregisterObserver(); it.close() }
                l.pc.close(); l.channel?.dispose(); l.fast?.dispose(); l.pc.dispose()
            }
            if (l.open) unlinkedSince[peerId] = System.currentTimeMillis()
            if (notify && l.open) listener.onPeerLeave(peerId)
        }

        override fun send(action: String, data: String, targets: Collection<String>?) {
            main.post {
                if (left) return@post
                val bytes = JSONObject().put("a", action).put("d", data).toString().toByteArray(Charsets.UTF_8)
                for (l in links.values) {
                    if (!l.open || (targets != null && l.peerId !in targets)) continue
                    runCatching { l.channel?.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false)) }
                }
                val viaRelay = relayPeers.filter { (targets == null || it in targets) && !linked(it) }
                relayNow(action, data, viaRelay)
            }
        }

        override fun sendFast(bytes: ByteArray) {
            main.post {
                if (left) return@post
                for (l in links.values) {
                    if (!l.open) continue
                    // (no fast channel open yet: the state is skipped rather than clogging the reliable one; the next one follows in 33 ms)
                    val ch = l.fast?.takeIf { it.state() == DataChannel.State.OPEN } ?: continue
                    runCatching { ch.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true)) }
                }
                if (relayPeers.any { !linked(it) }) relayFast(bytes)
            }
        }

        override fun broadcastEvent(action: String, data: String) {
            main.post { if (!left) signaling.publish(JSONObject().put("t", "msg").put("b", true).put("from", selfId).put("a", action).put("d", data)) }
        }

        override fun leave() {
            main.post {
                left = true; main.removeCallbacks(announce); main.removeCallbacks(flushFast)
                signaling.close()
                for (id in links.keys.toList()) drop(id, false)
            }
        }
    }
}

/** An SDP observer that does nothing (where the result is not needed). */
open class NoopSdp : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

// ───────── timings ─────────
/** How long we wait for a direct link before the relays carry the messages. */
const val RELAY_AFTER_MS = 8_000L
/** How long a relay peer lives after its last sign. */
const val RELAY_TTL_MS = 60_000L
/** Over the relays a pod state goes at most this often (the public relays would not take more). */
const val RELAY_STATE_MS = 400L
/** With a relay peer the direct link is tried again this often. */
const val RELAY_RETRY_P2P_MS = 45_000L
/** A direct link silent this long, while the peer talks over the relays, is taken for dead. */
const val SILENT_LINK_MS = 15_000L
