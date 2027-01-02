/*
 * Room codes, from code to connected, over real WebRTC on this computer. A small stand-in plays the
 * part of PeerJS's public server: it passes messages between the ids connected to it.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.net.ClientEvents
import io.github.lionblaze55.holotrace.net.HostEvents
import io.github.lionblaze55.holotrace.net.Online
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OnlineTest {
    private val ids = ConcurrentHashMap<String, WebSocket>()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                val id = request.requestUrl!!.queryParameter("id")!!
                override fun onOpen(webSocket: WebSocket, response: Response) { ids[id] = webSocket; webSocket.send("""{"type":"OPEN"}""") }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = Json.parseToJsonElement(text).jsonObject
                    val dst = o["dst"]?.jsonPrimitive?.content ?: return   // a heartbeat
                    ids[dst]?.send(JsonObject(o + ("src" to JsonPrimitive(id))).toString()) ?: webSocket.send("""{"type":"EXPIRE","src":"$dst"}""")
                }
            })
        }
    }
    private val real = Online.server
    @BeforeTest fun start() { server.start(); Online.server = server.url("/peerjs?key=peerjs").toString().replace("http", "ws") }
    @AfterTest fun stop() { Online.server = real; server.shutdown() }

    /** Everything one side saw, in order, as text. */
    private class Log { val seen = LinkedBlockingQueue<String>(); fun next(): String? = seen.poll(12, SECONDS) }
    private fun msg(t: String) = JsonObject(mapOf("t" to JsonPrimitive(t)))
    private fun host(log: Log) = Online.Host(PcRtc, "ABCDE", object : HostEvents {
        override fun onReady(address: String) { log.seen += "ready $address" }
        override fun onJoin(id: String) { log.seen += "$id joined" }
        override fun onMessage(id: String, o: JsonObject) { log.seen += "$id said $o" }
        override fun onLeave(id: String) { log.seen += "$id left" }
        override fun onError(message: String) { log.seen += message }
    })
    private fun client(code: String, log: Log) = Online.Client(PcRtc, code, object : ClientEvents {
        override fun onOpen() { log.seen += "open" }
        override fun onMessage(o: JsonObject) { log.seen += "$o" }
        override fun onClose(reason: String) { log.seen += reason }
    })

    @Test fun twoRidersJoinTalkAndLeave() {
        val h = Log(); val host = host(h); assertEquals("ready ABCDE", h.next())
        val a = Log()
        val first = client("ABCDE", a)
        assertEquals("open", a.next()); assertEquals("p1 joined", h.next())
        val b = Log()
        client("ABCDE", b)
        assertEquals("open", b.next()); assertEquals("p2 joined", h.next())

        first.send(msg("hello")); assertEquals("""p1 said {"t":"hello"}""", h.next())
        host.broadcast(msg("all")); assertEquals("""{"t":"all"}""", a.next()); assertEquals("""{"t":"all"}""", b.next())
        host.send("p2", msg("just you")); assertEquals("""{"t":"just you"}""", b.next())

        // the fast channel opens a moment after the first; until then these go the slow way, so they arrive either way
        first.sendFast(msg("quick")); assertEquals("""p1 said {"t":"quick"}""", h.next())
        Thread.sleep(500)
        first.sendFast(msg("quicker")); assertEquals("""p1 said {"t":"quicker"}""", h.next())
        host.sendFast("p2", msg("quicker still")); assertEquals("""{"t":"quicker still"}""", b.next())

        first.close(); assertEquals("p1 left", h.next())
        host.close(); assertEquals("The host closed the room", b.next())
    }

    @Test fun theRoomOutlivesTheRoomServer() {
        val h = Log(); val host = host(h); assertEquals("ready ABCDE", h.next())
        val a = Log(); val first = client("ABCDE", a)
        assertEquals("open", a.next()); assertEquals("p1 joined", h.next())
        ids.remove("holotrace-v1-ABCDE")!!.close(1001, null)
        Thread.sleep(300)
        first.send(msg("still here")); assertEquals("""p1 said {"t":"still here"}""", h.next())
        // a few seconds later the host is back on the server, and somebody else can join
        val end = System.currentTimeMillis() + 10000
        while (!ids.containsKey("holotrace-v1-ABCDE") && System.currentTimeMillis() < end) Thread.sleep(50)
        val b = Log(); client("ABCDE", b)
        assertEquals("open", b.next()); assertEquals("p2 joined", h.next())
        host.close()
    }

    @Test fun aKickSaysWhy() {
        val h = Log(); val host = host(h); assertEquals("ready ABCDE", h.next())
        val a = Log()
        client("ABCDE", a)
        assertEquals("open", a.next()); assertEquals("p1 joined", h.next())
        host.send("p1", msg("why")); host.kick("p1")
        assertEquals("""{"t":"why"}""", a.next())
    }

    @Test fun aWrongCodeSaysSo() {
        val c = Log(); client("WRONG", c)
        assertEquals("Room not found. Check the code.", c.next())
    }
}
