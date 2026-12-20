/*
 * Room codes over the internet. Phones find each other through PeerJS's free public server
 * (0.peerjs.com), which only passes along the WebRTC connection offer and answer; after that the
 * phones talk directly over a WebRTC data channel. When a direct connection isn't possible
 * (some mobile networks), the TURN relays below carry the traffic.
 *
 * The host registers as "holotrace-v1-<CODE>"; a rider registers under a random id and sends an
 * offer to that name. If nobody has that name, the server answers EXPIRE and the rider is told
 * the room wasn't found.
 */
package io.github.lionblaze55.holotrace.net

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.schedule

/** Room codes over the internet: [Host] opens a room, [Client] joins one. See the file comment. */
object Online {
    /** Put in front of every PeerJS id so Holotrace rooms never clash with other PeerJS apps. Bump the version if the protocol changes incompatibly. */
    private const val PREFIX = "holotrace-v1-"
    /** PeerJS's free public signalling server. */
    private const val SERVER = "wss://0.peerjs.com/peerjs?key=peerjs"

    private var factory: PeerConnectionFactory? = null
    private val http by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build() }

    /** WebRTC's factory, made once. */
    private fun factory(ctx: Context): PeerConnectionFactory = factory ?: synchronized(this) {
        factory ?: run {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions())
            PeerConnectionFactory.builder().createPeerConnectionFactory().also { factory = it }
        }
    }

    /** STUN servers to find each phone's public address, and TURN relays for networks that block direct connections. */
    private fun iceServers(turnUrl: String, turnUser: String, turnPass: String): List<PeerConnection.IceServer> {
        val l = mutableListOf(
            PeerConnection.IceServer.builder(listOf("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302", "stun:stun.cloudflare.com:3478")).createIceServer(),
            PeerConnection.IceServer.builder(listOf("turn:eu-0.turn.peerjs.com:3478", "turn:us-0.turn.peerjs.com:3478")).setUsername("peerjs").setPassword("peerjsp").createIceServer(),
        )
        if (turnUrl.isNotBlank()) l += PeerConnection.IceServer.builder(turnUrl).setUsername(turnUser).setPassword(turnPass).createIceServer()
        return l
    }

    /** TURN settings from the player's settings (an optional extra relay). */
    data class Turn(val url: String = "", val user: String = "", val pass: String = "")

    /** The signalling connection to the PeerJS server under [id]. */
    private class Signal(val id: String, val onOpen: () -> Unit, val onMsg: (JsonObject) -> Unit, val onFail: (String) -> Unit) {
        private val ws: WebSocket
        private val beat = Timer(true)
        @Volatile var closed = false
        init {
            // PeerJS wants a random token with each connection, and a heartbeat every few seconds
            // or it drops the id.
            val token = (1..10).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
            ws = http.newWebSocket(Request.Builder().url("$SERVER&id=$id&token=$token&version=1.5.4").build(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                    when ((o["type"] as? JsonPrimitive)?.content) {
                        "OPEN" -> onOpen()
                        "ID-TAKEN" -> onFail("That room code is taken. Try again.")
                        "ERROR" -> onFail("The room server said: " + ((o["payload"] as? JsonObject)?.get("msg") as? JsonPrimitive)?.content)
                        else -> onMsg(o)
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (!closed) onFail("Can't reach the room server. Check your internet connection.") }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (!closed) onFail("Lost the room server.") }
            })
            beat.schedule(5000, 5000) { ws.send("""{"type":"HEARTBEAT"}""") }
        }
        /** Passes a signalling message ([type] OFFER, ANSWER or CANDIDATE) to the phone registered as [dst]. */
        fun send(type: String, dst: String, payload: JsonObject) { ws.send(buildJsonObject { put("type", type); put("dst", dst); put("payload", payload) }.toString()) }
        fun close() { closed = true; beat.cancel(); ws.close(1000, null) }
    }

    /** Callbacks that do nothing, to fill in WebRTC's observer interfaces. */
    private open class PcObserver : PeerConnection.Observer {
        override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(c: IceCandidate?) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
        override fun onAddStream(s: MediaStream?) {}
        override fun onRemoveStream(s: MediaStream?) {}
        override fun onDataChannel(d: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {}
    }
    /** An SdpObserver that calls [ok] with a created offer or answer and ignores everything else. */
    private open class Sdp(val ok: (SessionDescription?) -> Unit = {}) : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription?) = ok(d)
        override fun onSetSuccess() {}
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }

    // Converting offers, answers and ICE candidates to and from the JSON PeerJS passes along.
    private fun sdpJson(d: SessionDescription) = buildJsonObject { put("type", d.type.canonicalForm()); put("sdp", d.description) }
    // ICE candidates and fields in the JSON PeerJS passes along.
    private fun candJson(c: IceCandidate) = buildJsonObject { put("candidate", c.sdp); put("sdpMid", c.sdpMid); put("sdpMLineIndex", c.sdpMLineIndex) }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content
    private fun candFrom(o: JsonObject) = IceCandidate(o.str("sdpMid") ?: "0", o.str("sdpMLineIndex")?.toIntOrNull() ?: 0, o.str("candidate") ?: "")

    /** Sends text on a data channel. */
    private fun DataChannel.sendText(s: String) { if (state() == DataChannel.State.OPEN) send(DataChannel.Buffer(ByteBuffer.wrap(s.toByteArray(Charsets.UTF_8)), false)) }
    /** Reads text from a data channel message. */
    private fun DataChannel.Buffer.text(): String { val b = ByteArray(data.remaining()); data.get(b); return String(b, Charsets.UTF_8) }

    /** Hosting a room with code [code]. */
    class Host(ctx: Context, private val code: String, turn: Turn, private val ev: HostEvents) : HostTransport {
        override val kind = "online"
        private val f = factory(ctx)
        private val ice = iceServers(turn.url, turn.user, turn.pass)
        /** One rider's connection to this host: the peer connection, its data channel and their room id once it opens. */
        private class Peer(val pc: PeerConnection) { var dc: DataChannel? = null; var id: String? = null }
        private val peers = ConcurrentHashMap<String, Peer>()      // by the rider's signalling id
        private val byId = ConcurrentHashMap<String, Peer>()       // by room id ("p1", "p2", ...)
        private val next = AtomicInteger(1)
        private val signal: Signal = Signal(PREFIX + code, { ev.onReady(code) }, ::onSignal, { ev.onError(it) })

        /**
         * Handles the signalling server's messages for the host. A rider who wants to join sends an
         * OFFER: the host makes a connection for them, answers, and trades ICE candidates until
         * the two phones find a route. The rider opens the data channel; [attach] picks it up.
         */
        private fun onSignal(o: JsonObject) {
            val src = o.str("src") ?: return
            val payload = o["payload"] as? JsonObject
            when (o.str("type")) {
                "OFFER" -> {
                    val sdp = payload?.get("sdp") as? JsonObject ?: return
                    val cid = payload.str("connectionId") ?: "dc"
                    lateinit var peer: Peer
                    val pc = f.createPeerConnection(PeerConnection.RTCConfiguration(ice), object : PcObserver() {
                        override fun onIceCandidate(c: IceCandidate?) { if (c != null) signal.send("CANDIDATE", src, buildJsonObject { put("candidate", candJson(c)); put("type", "data"); put("connectionId", cid) }) }
                        override fun onDataChannel(d: DataChannel?) { if (d != null) attach(peer, d) }
                        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) { if (s == PeerConnection.IceConnectionState.FAILED || s == PeerConnection.IceConnectionState.CLOSED) drop(src) }
                    }) ?: return
                    peer = Peer(pc); peers[src] = peer
                    pc.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.OFFER, sdp.str("sdp")))
                    pc.createAnswer(object : Sdp({ d -> if (d != null) { pc.setLocalDescription(Sdp(), d); signal.send("ANSWER", src, buildJsonObject { put("sdp", sdpJson(d)); put("type", "data"); put("connectionId", cid) }) } }) {}, MediaConstraints())
                }
                "CANDIDATE" -> (payload?.get("candidate") as? JsonObject)?.let { peers[src]?.pc?.addIceCandidate(candFrom(it)) }
                "LEAVE" -> drop(src)
            }
        }

        /** Watches a rider's data channel: gives them a room id once it opens, and reports messages and leaving. */
        private fun attach(peer: Peer, d: DataChannel) {
            peer.dc = d
            d.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(p: Long) {}
                override fun onStateChange() {
                    when (d.state()) {
                        DataChannel.State.OPEN -> if (peer.id == null) { val id = "p" + next.getAndIncrement(); peer.id = id; byId[id] = peer; ev.onJoin(id) }
                        DataChannel.State.CLOSED -> peer.id?.let { if (byId.remove(it) != null) ev.onLeave(it) }
                        else -> {}
                    }
                }
                override fun onMessage(b: DataChannel.Buffer) { val id = peer.id ?: return; (runCatching { Json.parseToJsonElement(b.text()) }.getOrNull() as? JsonObject)?.let { ev.onMessage(id, it) } }
            })
            if (d.state() == DataChannel.State.OPEN && peer.id == null) { val id = "p" + next.getAndIncrement(); peer.id = id; byId[id] = peer; ev.onJoin(id) }
        }

        /** Forgets the rider with signalling id [src] and closes their connection. */
        private fun drop(src: String) { val p = peers.remove(src) ?: return; p.id?.let { if (byId.remove(it) != null) ev.onLeave(it) }; runCatching { p.dc?.close(); p.pc.close() } }

        override fun send(id: String, o: JsonObject) { byId[id]?.dc?.sendText(o.toString()) }
        override fun broadcast(o: JsonObject) { val s = o.toString(); for (p in byId.values) p.dc?.sendText(s) }
        override fun kick(id: String) { val p = byId.remove(id) ?: return; runCatching { p.dc?.close(); p.pc.close() }; peers.values.removeAll { it === p } }
        override fun close() { signal.close(); for (p in peers.values) runCatching { p.dc?.close(); p.pc.close() }; peers.clear(); byId.clear() }
    }

    /** Joining the room with code [code]. */
    class Client(ctx: Context, code: String, turn: Turn, private val ev: ClientEvents) : ClientTransport {
        private val f = factory(ctx)
        private val ice = iceServers(turn.url, turn.user, turn.pass)
        private val hostId = PREFIX + code
        private val cid = "dc_" + (1..10).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
        private var pc: PeerConnection? = null
        private var dc: DataChannel? = null
        @Volatile private var opened = false
        @Volatile private var ended = false
        private val timeout = Timer(true)
        private val signal: Signal

        init {
            val myId = PREFIX + "c-" + (1..8).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
            signal = Signal(myId, ::connect, ::onSignal) { fail(it) }
            timeout.schedule(15000) { if (!opened) fail("Couldn't connect to the room. Check the code, or try LAN.") }
        }

        /** Ends the attempt (or the connection) once, telling the session why. */
        private fun fail(reason: String) { if (ended) return; close(); ev.onClose(reason) }

        /**
         * Runs once this rider is registered with the signalling server: makes the connection and
         * data channel, then sends the host an offer. PeerJS's own fields (label, reliable,
         * serialization) are included so a PeerJS host would accept it too.
         */
        private fun connect() {
            val p = f.createPeerConnection(PeerConnection.RTCConfiguration(ice), object : PcObserver() {
                override fun onIceCandidate(c: IceCandidate?) { if (c != null) signal.send("CANDIDATE", hostId, buildJsonObject { put("candidate", candJson(c)); put("type", "data"); put("connectionId", cid) }) }
                override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) { if (s == PeerConnection.IceConnectionState.FAILED) fail("Connection to the host failed") }
            }) ?: return fail("Couldn't start a connection")
            pc = p
            val d = p.createDataChannel(cid, DataChannel.Init().apply { ordered = true })
            dc = d
            d.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(a: Long) {}
                override fun onStateChange() {
                    when (d.state()) {
                        DataChannel.State.OPEN -> if (!opened) { opened = true; timeout.cancel(); signal.close(); ev.onOpen() }
                        DataChannel.State.CLOSED -> if (opened) fail("The host closed the room")
                        else -> {}
                    }
                }
                override fun onMessage(b: DataChannel.Buffer) { (runCatching { Json.parseToJsonElement(b.text()) }.getOrNull() as? JsonObject)?.let { ev.onMessage(it) } }
            })
            p.createOffer(object : Sdp({ desc -> if (desc != null) { p.setLocalDescription(Sdp(), desc); signal.send("OFFER", hostId, buildJsonObject { put("sdp", sdpJson(desc)); put("type", "data"); put("connectionId", cid); put("label", cid); put("reliable", true); put("serialization", "raw") }) } }) {}, MediaConstraints())
        }

        /** The host's answer and candidates; EXPIRE means no host has this code. */
        private fun onSignal(o: JsonObject) {
            val payload = o["payload"] as? JsonObject
            when (o.str("type")) {
                "ANSWER" -> (payload?.get("sdp") as? JsonObject)?.let { pc?.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.ANSWER, it.str("sdp"))) }
                "CANDIDATE" -> (payload?.get("candidate") as? JsonObject)?.let { pc?.addIceCandidate(candFrom(it)) }
                "EXPIRE" -> fail("Room not found. Check the code.")
            }
        }

        override fun send(o: JsonObject) { dc?.sendText(o.toString()) }
        override fun close() { ended = true; timeout.cancel(); signal.close(); runCatching { dc?.close(); pc?.close() } }
    }
}
