/*
 * Room codes over the internet. Players find each other through PeerJS's free public server
 * (0.peerjs.com), which only passes along the WebRTC connection offer and answer; after that they
 * talk directly over WebRTC data channels. When a direct connection isn't possible (some mobile
 * networks), the TURN relays below carry the traffic.
 *
 * The host registers as "holotrace-v1-<CODE>"; a rider registers under a random id and sends an
 * offer to that name. If nobody has that name, the server answers EXPIRE and the rider is told
 * the room wasn't found.
 */
package io.github.lionblaze55.holotrace.net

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
import java.io.ByteArrayOutputStream
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.concurrent.schedule

/** Room codes over the internet: [Host] opens a room, [Client] joins one. See the file comment. */
object Online {
    /** Put in front of every PeerJS id so Holotrace rooms never clash with other PeerJS apps. Bump the version if the protocol changes incompatibly. */
    private const val PREFIX = "holotrace-v1-"
    /** PeerJS's free public signalling server. Tests point this at one of their own. */
    internal var server = "wss://0.peerjs.com/peerjs?key=peerjs"

    private val http by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build() }

    /** STUN servers to find each player's public address, and TURN relays for networks that block direct connections. */
    private val ice = listOf(
        IceServer(listOf("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302", "stun:stun.cloudflare.com:3478")),
        IceServer(listOf("turn:eu-0.turn.peerjs.com:3478", "turn:us-0.turn.peerjs.com:3478"), "peerjs", "peerjsp"),
    )

    private fun random(n: Int) = (1..n).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")

    /** The signalling connection to the PeerJS server under [id]. Coming back for the same id takes the same [token]. */
    private class Signal(val id: String, token: String, val onOpen: () -> Unit, val onMsg: (JsonObject) -> Unit, val onFail: (String) -> Unit) {
        private val ws: WebSocket
        private val beat = Timer(true)
        @Volatile var closed = false
        init {
            // PeerJS drops the id without a heartbeat every few seconds
            ws = http.newWebSocket(Request.Builder().url("$server&id=$id&token=$token&version=1.5.4").build(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                    when ((o["type"] as? JsonPrimitive)?.content) {
                        "OPEN" -> onOpen()
                        "ID-TAKEN" -> onFail("That room code is taken. Try again.")
                        "ERROR" -> onFail("The room server said: " + ((o["payload"] as? JsonObject)?.get("msg") as? JsonPrimitive)?.content)
                        else -> onMsg(o)
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closed) onFail("Can't reach the room server. Check your internet connection.")
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (!closed) onFail("Lost the room server.") }
            })
            beat.schedule(5000, 5000) { ws.send("""{"type":"HEARTBEAT"}""") }
        }
        /** Passes a signalling message ([type] OFFER, ANSWER or CANDIDATE) to whoever is registered as [dst]. */
        fun send(type: String, dst: String, payload: JsonObject) { ws.send(buildJsonObject { put("type", type); put("dst", dst); put("payload", payload) }.toString()) }
        fun close() { closed = true; beat.cancel(); ws.close(1000, null) }
    }

    // Offers, answers and ways to connect, in the JSON that PeerJS passes along. "sdp", "type" and
    // "connectionId" are PeerJS's own fields, so a PeerJS app at the other end would understand them too.
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun sdpJson(type: String, sdp: String, cid: String) = buildJsonObject {
        put("sdp", buildJsonObject { put("type", type); put("sdp", sdp) })
        put("type", "data"); put("connectionId", cid)
        if (type == "offer") { put("label", cid); put("reliable", true); put("serialization", "raw") }
    }
    private fun candidateJson(c: Candidate, cid: String) = buildJsonObject {
        put("candidate", buildJsonObject { put("candidate", c.sdp); put("sdpMid", c.mid); put("sdpMLineIndex", c.line) })
        put("type", "data"); put("connectionId", cid)
    }
    private fun candidate(o: JsonObject) = Candidate(o.str("candidate") ?: "", o.str("sdpMid") ?: "0", o.str("sdpMLineIndex")?.toIntOrNull() ?: 0)
    /** A message squeezed to about half its size, so a snapshot fits in one packet. */
    private fun pack(text: String): ByteArray = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out, Deflater(Deflater.BEST_SPEED)).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun unpack(data: ByteArray): JsonObject? = runCatching { InflaterInputStream(data.inputStream()).use { String(it.readBytes()) } }.getOrNull()?.let(::parse)
    /** Sends [o] on the fast channel, or the other one if the other side hasn't got a fast one. */
    private fun RtcPeer.fast(o: JsonObject) { val text = o.toString(); if (!sendFast(pack(text))) send(text) }

    private fun parse(text: String) = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject

    /** Hosting a room with code [code]. */
    class Host(private val rtc: Rtc, private val code: String, private val ev: HostEvents) : HostTransport {
        override val kind = "online"
        private val riders = ConcurrentHashMap<String, Rider>()    // by their signalling id
        private val byId = ConcurrentHashMap<String, Rider>()      // by room id ("p1", "p2", ...), once connected
        private val next = AtomicInteger(1)
        private val token = random(10)
        private val later = Timer(true)
        @Volatile private var ready = false
        @Volatile private var over = false
        @Volatile private var signal = register()

        private fun register(): Signal = Signal(PREFIX + code, token, { if (!ready) { ready = true; ev.onReady(code) } }, ::onSignal, ::lostServer)

        /**
         * The signalling server only helps people join, so once the room is open, losing it changes nothing for
         * the riders already in. Comes back to it in a few seconds so that more can.
         */
        private fun lostServer(why: String) {
            if (!ready) return ev.onError(why)
            signal.close()
            if (!over) later.schedule(3000) { if (!over) signal = register() }
        }

        /** One rider's connection. [src] is their signalling id, [cid] what they call the connection. */
        private inner class Rider(private val src: String, private val cid: String) : RtcEvents {
            val peer = rtc.connect(ice, this)
            /** Their room id, once the connection opens. */
            @Volatile var id: String? = null
            override fun onCandidate(c: Candidate) = signal.send("CANDIDATE", src, candidateJson(c, cid))
            @Synchronized override fun onOpen() {
                if (id == null) {
                    val i = "p" + next.getAndIncrement()
                    id = i
                    byId[i] = this
                    ev.onJoin(i)
                }
            }
            override fun onText(text: String) { val i = id ?: return; parse(text)?.let { ev.onMessage(i, it) } }
            override fun onData(data: ByteArray) { val i = id ?: return; unpack(data)?.let { ev.onMessage(i, it) } }
            override fun onClosed() = drop(src)
        }

        /**
         * Handles the signalling server's messages for the host. A rider who wants to join sends an
         * OFFER: the host makes a connection for them, answers, and the two trade ways to reach
         * each other until one works.
         */
        private fun onSignal(o: JsonObject) {
            val src = o.str("src") ?: return
            val payload = o.obj("payload")
            when (o.str("type")) {
                "OFFER" -> {
                    val offer = payload?.obj("sdp")?.str("sdp") ?: return
                    val cid = payload.str("connectionId") ?: "dc"
                    val r = try { Rider(src, cid) } catch (e: Throwable) { e.printStackTrace(); return ev.onError(NO_RTC) }
                    riders[src] = r
                    r.peer.answer(offer) { signal.send("ANSWER", src, sdpJson("answer", it, cid)) }
                }
                "CANDIDATE" -> payload?.obj("candidate")?.let { riders[src]?.peer?.add(candidate(it)) }
                "LEAVE" -> drop(src)
            }
        }

        /** Forgets the rider with signalling id [src] and closes their connection. */
        private fun drop(src: String) { val r = riders.remove(src) ?: return; r.id?.let { if (byId.remove(it) != null) ev.onLeave(it) }; r.peer.close() }

        override fun send(id: String, o: JsonObject) { byId[id]?.peer?.send(o.toString()) }
        override fun sendFast(id: String, o: JsonObject) { byId[id]?.peer?.fast(o) }
        override fun broadcast(o: JsonObject) { val s = o.toString(); for (r in byId.values) r.peer.send(s) }
        override fun kick(id: String) { val r = byId.remove(id) ?: return; riders.values.remove(r); r.peer.close() }
        override fun close() {
            over = true
            later.cancel()
            signal.close()
            val all = riders.values.toList()
            riders.clear()
            byId.clear()
            for (r in all) r.peer.close()
        }
    }

    /** Joining the room with code [code]. */
    class Client(private val rtc: Rtc, code: String, private val ev: ClientEvents) : ClientTransport, RtcEvents {
        private val hostId = PREFIX + code
        private val cid = "dc_" + random(10)
        @Volatile private var peer: RtcPeer? = null
        @Volatile private var opened = false
        @Volatile private var ended = false
        private val timeout = Timer(true)
        private val signal: Signal

        init {
            signal = Signal(PREFIX + "c-" + random(8), random(10), ::connect, ::onSignal) { fail(it) }
            timeout.schedule(15000) { if (!opened) fail("Couldn't connect to the room. Check the code, or try LAN.") }
        }

        /** Ends the attempt (or the connection) once, telling the session why. */
        private fun fail(reason: String) { if (ended) return; close(); ev.onClose(reason) }

        /** Runs once this rider is registered with the signalling server: sends the host an offer. */
        private fun connect() {
            val p = try { rtc.connect(ice, this) } catch (e: Throwable) { e.printStackTrace(); return fail(NO_RTC) }
            peer = p
            p.offer(cid) { signal.send("OFFER", hostId, sdpJson("offer", it, cid)) }
        }

        /** The host's answer and candidates; EXPIRE means no host has this code. */
        private fun onSignal(o: JsonObject) {
            val payload = o.obj("payload")
            when (o.str("type")) {
                "ANSWER" -> payload?.obj("sdp")?.str("sdp")?.let { peer?.accept(it) }
                "CANDIDATE" -> payload?.obj("candidate")?.let { peer?.add(candidate(it)) }
                "EXPIRE" -> fail("Room not found. Check the code.")
            }
        }

        override fun onCandidate(c: Candidate) = signal.send("CANDIDATE", hostId, candidateJson(c, cid))
        override fun onOpen() {
            if (!opened) {
                opened = true
                timeout.cancel()
                signal.close()
                ev.onOpen()
            }
        }
        override fun onText(text: String) { parse(text)?.let { ev.onMessage(it) } }
        override fun onData(data: ByteArray) { unpack(data)?.let { ev.onMessage(it) } }
        override fun onClosed() = fail(if (opened) "The host closed the room" else "Connection to the host failed")

        override fun send(o: JsonObject) { peer?.send(o.toString()) }
        override fun sendFast(o: JsonObject) { peer?.fast(o) }
        override fun close() {
            ended = true
            timeout.cancel()
            signal.close()
            peer?.close()
        }
    }

    private const val NO_RTC = "Online rooms don't work on this device. LAN rooms still do."
}
