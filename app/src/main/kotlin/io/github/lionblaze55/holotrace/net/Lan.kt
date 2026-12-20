/*
 * Playing on the same Wi-Fi without the internet. The host opens a TCP server; riders connect to
 * it and exchange one JSON message per line. Rooms are found with a UDP broadcast: a rider asks
 * "anyone hosting?" and each host on the network answers with its name, size and port.
 */
package io.github.lionblaze55.holotrace.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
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
import java.util.concurrent.atomic.AtomicInteger

object Lan {
    /** The TCP port a host listens on (if it's free; otherwise any port, announced in discovery). */
    const val PORT = 47730
    /** The UDP port for finding rooms. */
    const val DISCOVERY_PORT = 47731
    private const val ASK = "HOLOTRACE?"
    private const val TAG = "HOLOTRACE|"

    /** This phone's Wi-Fi address, or null when not on a network. */
    fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /** A room found on the network. */
    data class Found(val name: String, val players: Int, val host: String, val port: Int)

    /** One connection: reads lines on its own thread, writes under a lock. */
    private class Conn(val socket: Socket, val onLine: (String) -> Unit, val onClose: () -> Unit) {
        private val out: OutputStream = socket.getOutputStream()
        private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        init {
            socket.tcpNoDelay = true
            Thread({
                try {
                    val r = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    while (true) { val l = r.readLine() ?: break; if (l.isNotBlank()) onLine(l) }
                } catch (e: Exception) {
                } finally { close() }
            }, "holotrace-lan-read").apply { isDaemon = true }.start()
        }
        fun send(s: String) { if (closed.get()) return; try { synchronized(out) { out.write((s + "\n").toByteArray(Charsets.UTF_8)); out.flush() } } catch (e: Exception) { close() } }
        fun close() { if (closed.compareAndSet(false, true)) { runCatching { socket.close() }; onClose() } }
    }

    /** Hosting on the local network. */
    class Host(ctx: Context, private var name: String, private val ev: HostEvents) : HostTransport {
        override val kind = "lan"
        private val conns = ConcurrentHashMap<String, Conn>()
        private val next = AtomicInteger(1)
        private val server: ServerSocket = try { ServerSocket(PORT) } catch (e: Exception) { ServerSocket(0) }
        private val udp: DatagramSocket? = runCatching { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(DISCOVERY_PORT)) } }.getOrNull()
        private val lock: WifiManager.MulticastLock? = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("holotrace")?.apply { setReferenceCounted(false); acquire() }
        @Volatile private var players = 1
        @Volatile private var open = true

        init {
            Thread({
                while (open) {
                    val s = try { server.accept() } catch (e: Exception) { break }
                    val id = "l" + next.getAndIncrement()
                    conns[id] = Conn(s, { l -> Json.parseToJsonElement(l).let { it as? JsonObject }?.let { ev.onMessage(id, it) } }, { if (conns.remove(id) != null) ev.onLeave(id) })
                    ev.onJoin(id)
                }
            }, "holotrace-lan-accept").apply { isDaemon = true }.start()
            Thread({
                val buf = ByteArray(512)
                while (open && udp != null) {
                    try {
                        val p = DatagramPacket(buf, buf.size); udp.receive(p)
                        if (String(p.data, 0, p.length, Charsets.UTF_8) == ASK) {
                            val reply = "$TAG${name.replace('|', ' ')}|$players|${server.localPort}".toByteArray(Charsets.UTF_8)
                            udp.send(DatagramPacket(reply, reply.size, p.address, p.port))
                        }
                    } catch (e: Exception) { if (!open) break }
                }
            }, "holotrace-lan-answer").apply { isDaemon = true }.start()
            val addr = localAddress()
            if (addr == null) ev.onError("Could not open a LAN room. Are you on Wi-Fi?") else ev.onReady("$addr:${server.localPort}")
        }

        override fun send(id: String, o: JsonObject) { conns[id]?.send(o.toString()) }
        override fun broadcast(o: JsonObject) { val s = o.toString(); for (c in conns.values) c.send(s) }
        override fun kick(id: String) { conns.remove(id)?.close() }
        override fun advertise(name: String, players: Int) { this.name = name; this.players = players }
        override fun close() { open = false; for (c in conns.values) c.close(); conns.clear(); runCatching { server.close() }; runCatching { udp?.close() }; runCatching { lock?.release() } }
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
                    conn = Conn(s, { l -> (runCatching { Json.parseToJsonElement(l) }.getOrNull() as? JsonObject)?.let { ev.onMessage(it) } }, { if (!closedByUs) ev.onClose("Disconnected from the LAN room") })
                    ev.onOpen()
                } catch (e: Exception) { ev.onClose("Could not reach $address") }
            }, "holotrace-lan-connect").apply { isDaemon = true }.start()
        }
        override fun send(o: JsonObject) { conn?.send(o.toString()) }
        override fun close() { closedByUs = true; conn?.close() }
    }

    /**
     * Looks for rooms on the network for [ms] milliseconds and reports each one found. Runs on its
     * own thread; returns a function that stops it early.
     */
    fun discover(ctx: Context, ms: Long, onFound: (Found) -> Unit): () -> Unit {
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val lock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("holotrace-find")?.apply { setReferenceCounted(false); acquire() }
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
                                onFound(Found(parts.getOrElse(0) { "Room" }, parts.getOrNull(1)?.toIntOrNull() ?: 1, p.address.hostAddress ?: "", parts.getOrNull(2)?.toIntOrNull() ?: PORT))
                            }
                        } catch (e: SocketTimeoutException) {}
                    }
                }
            } catch (e: Exception) {
            } finally { runCatching { lock?.release() } }
        }
        pool.shutdown()
        return { on.set(false) }
    }
}
