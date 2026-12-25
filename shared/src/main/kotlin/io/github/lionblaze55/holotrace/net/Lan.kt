/*
 * Playing on the same Wi-Fi without the internet. The host opens a TCP server; riders connect to
 * it and exchange one JSON message per line. Rooms are found with a UDP broadcast: a rider asks
 * "anyone hosting?" and each host on the network answers with its name, size and port.
 */
package io.github.lionblaze55.holotrace.net

import io.github.lionblaze55.holotrace.platform.Platform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

object Lan {
    /** The TCP port a host listens on (if it's free; otherwise any port, announced in discovery). */
    const val PORT = 47730
    /** The UDP port for finding rooms. */
    const val DISCOVERY_PORT = 47731
    private const val ASK = "HOLOTRACE?"
    private const val TAG = "HOLOTRACE|"

    /** This device's address on the local network, or null when not on a network. */
    fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /** The message on line [l], or null if it isn't one. */
    private fun parse(l: String) = runCatching { Json.parseToJsonElement(l) }.getOrNull() as? JsonObject

    /** A room found on the network. */
    data class Found(val name: String, val players: Int, val host: String, val port: Int)

    /**
     * One connection, reading and writing lines on threads of its own. Nothing is ever written on the
     * caller's thread: Android refuses network work on the UI thread, and a slow rider would hold up
     * the game thread.
     */
    private class Conn(private val socket: Socket, onLine: (String) -> Unit, private val onClose: () -> Unit) {
        private val closed = AtomicBoolean(false)
        /** Lines waiting to be sent. [END] closes the connection once everything before it has gone. */
        private val lines = LinkedBlockingQueue<String>(MAX_WAITING)
        init {
            socket.tcpNoDelay = true
            thread(name = "holotrace-lan-write", isDaemon = true) {
                try {
                    val out = socket.getOutputStream()
                    while (true) {
                        val l = lines.take()
                        if (l === END) break
                        out.write((l + "\n").toByteArray())
                        out.flush()
                    }
                } catch (e: IOException) {   // they've gone
                } catch (e: Exception) { e.printStackTrace()   // a bug: say so, rather than passing it off as them leaving
                } finally { close() }
            }
            thread(name = "holotrace-lan-read", isDaemon = true) {
                try {
                    val r = socket.getInputStream().bufferedReader()
                    while (true) { val l = r.readLine() ?: break; if (l.isNotBlank()) onLine(l) }
                } catch (e: IOException) {   // they've gone
                } catch (e: Exception) { e.printStackTrace()
                } finally { close() }
            }
        }
        /** Sends a line. A connection too slow to keep up is closed. */
        fun send(s: String) { if (!closed.get() && !lines.offer(s)) close() }
        /** Closes after everything sent so far has gone. */
        fun finish() { if (!lines.offer(END)) close() }
        /** Closes at once. */
        fun close() {
            if (closed.compareAndSet(false, true)) {
                lines.clear()
                lines.offer(END)
                runCatching { socket.close() }
                onClose()
            }
        }

        private companion object {
            val END = String(charArrayOf('x'))   // told apart from any real line by identity
            /** About ten seconds of a match. */
            const val MAX_WAITING = 256
        }
    }

    /** Hosting on the local network. */
    class Host(platform: Platform, private var name: String, private val ev: HostEvents) : HostTransport {
        override val kind = "lan"
        private val conns = ConcurrentHashMap<String, Conn>()
        private val next = AtomicInteger(1)
        private val server: ServerSocket = try { ServerSocket(PORT) } catch (e: Exception) { ServerSocket(0) }
        /** The port the room is on: [PORT], unless something else has it. */
        val port: Int get() = server.localPort
        private val udp: DatagramSocket? = runCatching { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(DISCOVERY_PORT)) } }.getOrNull()
        private val hearing = platform.hearBroadcasts()
        @Volatile private var players = 1
        @Volatile private var open = true

        init {
            Thread({
                while (open) {
                    val s = try { server.accept() } catch (e: Exception) { break }
                    val id = "l" + next.getAndIncrement()
                    conns[id] = Conn(s, { l -> parse(l)?.let { ev.onMessage(id, it) } }, { if (conns.remove(id) != null) ev.onLeave(id) })
                    ev.onJoin(id)
                }
            }, "holotrace-lan-accept").apply { isDaemon = true }.start()
            Thread({
                val buf = ByteArray(512)
                while (open && udp != null) {
                    try {
                        val p = DatagramPacket(buf, buf.size); udp.receive(p)
                        if (String(p.data, 0, p.length, Charsets.UTF_8) == ASK) {
                            val reply = "$TAG${name.replace('|', ' ')}|$players|$port".toByteArray(Charsets.UTF_8)
                            udp.send(DatagramPacket(reply, reply.size, p.address, p.port))
                        }
                    } catch (e: Exception) { if (!open) break }
                }
            }, "holotrace-lan-answer").apply { isDaemon = true }.start()
            val addr = localAddress()
            if (addr == null) ev.onError("Could not open a LAN room. Are you on Wi-Fi?") else ev.onReady("$addr:$port")
        }

        override fun send(id: String, o: JsonObject) { conns[id]?.send(o.toString()) }
        override fun broadcast(o: JsonObject) { val s = o.toString(); for (c in conns.values) c.send(s) }
        override fun kick(id: String) { conns.remove(id)?.finish() }
        override fun advertise(name: String, players: Int) { this.name = name; this.players = players }
        override fun close() {
            open = false
            for (c in conns.values) c.close()
            conns.clear()
            runCatching { server.close() }
            runCatching { udp?.close() }
            runCatching { hearing.close() }
        }
    }

    /** Joining a LAN room at [address] ("192.168.1.20:47730"). */
    class Client(address: String, private val ev: ClientEvents) : ClientTransport {
        @Volatile private var conn: Conn? = null
        @Volatile private var closedByUs = false
        init {
            Thread({
                try {
                    val (h, p) = address.substringBeforeLast(':', address) to (address.substringAfterLast(':', "").toIntOrNull() ?: PORT)
                    val s = Socket(); s.connect(InetSocketAddress(h, p), 5000)
                    conn = Conn(s, { l -> parse(l)?.let { ev.onMessage(it) } }, { if (!closedByUs) ev.onClose("Disconnected from the LAN room") })
                    ev.onOpen()
                } catch (e: Exception) { ev.onClose("Could not reach $address") }
            }, "holotrace-lan-connect").apply { isDaemon = true }.start()
        }
        override fun send(o: JsonObject) { conn?.send(o.toString()) }
        override fun close() { closedByUs = true; conn?.finish() }
    }

    /**
     * Looks for rooms on the network for [ms] milliseconds and reports each one found. Runs on its
     * own thread; returns a function that stops it early.
     */
    fun discover(platform: Platform, ms: Long, onFound: (Found) -> Unit): () -> Unit {
        val on = AtomicBoolean(true)
        val hearing = platform.hearBroadcasts()
        val pool = Executors.newSingleThreadExecutor()
        pool.execute {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true; s.soTimeout = 400
                    val ask = ASK.toByteArray()
                    val end = System.currentTimeMillis() + ms
                    var nextAsk = 0L
                    val buf = ByteArray(512)
                    while (on.get() && System.currentTimeMillis() < end) {
                        if (System.currentTimeMillis() >= nextAsk) {
                            runCatching { s.send(DatagramPacket(ask, ask.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)) }
                            nextAsk = System.currentTimeMillis() + 1000
                        }
                        try {
                            val p = DatagramPacket(buf, buf.size); s.receive(p)
                            val t = String(p.data, 0, p.length, Charsets.UTF_8)
                            if (t.startsWith(TAG)) {
                                val parts = t.removePrefix(TAG).split('|')
                                onFound(Found(
                                    parts.getOrElse(0) { "Room" }, parts.getOrNull(1)?.toIntOrNull() ?: 1, p.address.hostAddress ?: "",
                                    parts.getOrNull(2)?.toIntOrNull() ?: PORT,
                                ))
                            }
                        } catch (e: SocketTimeoutException) {}
                    }
                }
            } catch (e: Exception) {
            } finally { runCatching { hearing.close() } }
        }
        pool.shutdown()
        return { on.set(false) }
    }
}
