/*
 * LAN rooms over real sockets on this computer.
 */
package io.github.lionblaze55.holotrace.pc

import androidx.compose.ui.text.font.FontFamily
import io.github.lionblaze55.holotrace.net.ClientEvents
import io.github.lionblaze55.holotrace.net.HostEvents
import io.github.lionblaze55.holotrace.net.Lan
import io.github.lionblaze55.holotrace.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LanTest {
    private object Nothing : Platform {
        override val ui = Dispatchers.Default
        override fun post(delayMs: Long, f: () -> Unit) = f()
        override fun quit() {}
        override val touch = false
        override var clipboard: String? = null
        override val emblemFont = FontFamily.Default
        override val rtc get() = error("not on a LAN")
        override val version = "test"
    }
    /** Everything that happened, in order, as text. */
    private val log = LinkedBlockingQueue<String>()
    private fun next() = log.poll(5, SECONDS)
    private fun msg(t: String) = JsonObject(mapOf("t" to JsonPrimitive(t)))
    private val host = Lan.Host(Nothing, "Test room", object : HostEvents {
        override fun onReady(address: String) {}
        override fun onError(message: String) {}
        override fun onJoin(id: String) { log += "join" }
        override fun onLeave(id: String) { log += "leave" }
        override fun onMessage(id: String, o: JsonObject) { log += "host got $o" }
    })
    private fun client() = Lan.Client("127.0.0.1:${host.port}", object : ClientEvents {
        override fun onOpen() { log += "open" }
        override fun onMessage(o: JsonObject) { log += "client got $o" }
        override fun onClose(reason: String) { log += reason }
    })
    @AfterTest fun close() = host.close()

    /**
     * Sending never waits for the network, which means it isn't done on the caller's thread. Android
     * throws if it is, and that used to end every LAN room a phone was in as soon as it opened.
     */
    @Test fun sendingNeverWaits() {
        Socket("127.0.0.1", host.port).use {   // a rider who never reads anything
            assertEquals("join", next())
            val big = JsonObject(mapOf("t" to JsonPrimitive("x".repeat(100_000))))
            val t = thread(isDaemon = true) { repeat(1000) { host.broadcast(big) } }
            t.join(3000); assertFalse(t.isAlive, "sending got stuck")
            assertEquals("leave", next(), "someone that far behind is let go")
        }
    }

    @Test fun messagesGoBothWaysAndAKickSaysWhy() {
        val c = client()
        assertEquals(setOf("join", "open"), setOf(next(), next()))
        c.send(msg("hello")); assertEquals("""host got {"t":"hello"}""", next())
        host.send("l1", msg("why")); host.kick("l1")
        assertEquals("""client got {"t":"why"}""", next())
        assertEquals("Disconnected from the LAN room", next())
    }

    @Test fun nonsenseIsIgnored() {
        Socket("127.0.0.1", host.port).use {
            assertEquals("join", next())
            it.getOutputStream().write("not json\n{\"t\":\"ok\"}\n".toByteArray())
            assertEquals("""host got {"t":"ok"}""", next())
        }
    }
}
