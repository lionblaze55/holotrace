/*
 * Joining a room, with a real session on each side and a LAN connection between them.
 */
package io.github.lionblaze55.holotrace.pc

import androidx.compose.ui.text.font.FontFamily
import io.github.lionblaze55.holotrace.core.audio.Synth
import io.github.lionblaze55.holotrace.core.match.Lesson
import io.github.lionblaze55.holotrace.core.match.Results
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.net.Lan
import io.github.lionblaze55.holotrace.platform.Buzzer
import io.github.lionblaze55.holotrace.platform.Platform
import io.github.lionblaze55.holotrace.platform.PlayerControls
import io.github.lionblaze55.holotrace.platform.Sound
import io.github.lionblaze55.holotrace.session.Kind
import io.github.lionblaze55.holotrace.session.Session
import io.github.lionblaze55.holotrace.store.SaveStore
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomTest {
    private val tmp = createTempDirectory("holotrace-room").toFile()
    /** The UI thread, shared by both sides. */
    private val uiThread = Executors.newSingleThreadExecutor()
    private val sessions = ArrayList<Session>()
    @AfterTest fun tidy() { onUi { sessions.forEach { it.close() } }; uiThread.shutdown(); tmp.deleteRecursively() }

    private inner class Device(override val version: String) : Platform {
        override val ui = uiThread.asCoroutineDispatcher()
        override fun post(delayMs: Long, f: () -> Unit) { uiThread.execute(f) }
        override fun quit() {}
        override val touch = false
        override var clipboard: String? = null
        override val emblemFont = FontFamily.Default
        override val rtc get() = error("not on a LAN")
    }
    private object Quiet : Sound, Buzzer, PlayerControls {
        override val synth = Synth(48000)
        override var enabled = false
        override fun buzz(ms: Int, strength: Float) {}
        override var settings = Settings()
        override fun poll(dt: Double) = Input()
        override var active = false
        override fun reset() {}
        override fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?) {}
    }

    private fun <T> onUi(f: () -> T): T = uiThread.submit(Callable { f() }).get()
    private fun wait(what: String, ok: () -> Boolean) {
        repeat(250) { if (onUi(ok)) return; Thread.sleep(20) }
        error("timed out waiting for $what")
    }
    private val engines = HashMap<Kind, Engine>()
    private fun session(kind: Kind, d: Device): Session {
        val engine = Engine(d, Quiet, Quiet, Quiet).also { engines[kind] = it }
        return Session(kind, d, SaveStore(File(tmp, "$kind").apply { mkdirs() }), engine).also { sessions += it }
    }

    /** A room hosted on version [host], and what became of a rider on version [rider] who tried to join it. */
    private fun join(host: String, rider: String): Pair<Session, Session> {
        val hd = Device(host); val h = session(Kind.HOST, hd); lateinit var room: Lan.Host
        onUi { h.host { ev -> Lan.Host(hd, "Test room", ev).also { room = it } } }
        // a computer with no network says so here, but this connection never leaves the computer
        wait("the room to open") { h.connected || h.ended != null }
        val r = session(Kind.CLIENT, Device(rider))
        onUi { r.join("test") { ev -> Lan.Client("127.0.0.1:${room.port}", ev) } }
        wait("an answer") { r.ended != null || r.lobby.players.size == 2 }
        return h to r
    }

    @Test fun theSameVersionGetsIn() {
        val (h, r) = join("3.0.0", "3.0.0")
        assertNull(r.ended); assertEquals(2, h.lobby.players.size)
    }

    @Test fun aRematchTakesTheWholeRoomStraightIntoAnotherMatch() {
        val (h, r) = join("3.0.0", "3.0.0")
        fun matches(what: String, ok: () -> Boolean) = wait(what) { engines.values.forEach { it.frame() }; ok() }
        onUi { h.setLobby { it.copy(map = "hive", mapPool = "") }; h.startFromLobby() }
        matches("the first match") { r.playing }
        onUi { h.matchOver(Results(race = false, dm = true, rows = emptyList())) }
        matches("the results") { r.results != null }
        // even in a room that votes for maps, a rematch keeps the map it was on
        onUi { h.setLobby { it.copy(mapPool = "all") }; h.rematch(); assertNull(h.vote) }
        matches("the rematch") { r.playing && r.results == null }
        assertNull(h.results); assertTrue(h.playing); assertEquals("hive", h.lobby.map)
    }

    @Test fun trainingEndsWithItsLastLesson() {
        val s = session(Kind.OFFLINE, Device("3.0.0")); val engine = engines.getValue(Kind.OFFLINE)
        engine.onTrained = { s.trainingOver() }
        onUi { s.train(listOf(Lesson.STEER, Lesson.SLOW)) }
        engine.post { skipLesson() }
        engine.frame(); onUi { assertEquals(false, s.over, "one lesson to go") }
        engine.post { skipLesson() }
        engine.frame(); wait("the end") { s.trained }
        assertTrue(s.over); assertNull(s.results)
    }

    @Test fun anOlderRiderIsToldToUpdate() {
        val (h, r) = join("3.0.1", "3.0.0")
        assertEquals("The host has Holotrace 3.0.1. Update yours to play together.", r.ended)
        assertEquals(1, h.lobby.players.size)
        assertTrue("they have 3.0.0, you have 3.0.1" in h.news.single(), "the host sees why: ${h.news.toList()}")
    }

    @Test fun aNewerRiderIsToldTheHostMustUpdate() {
        val (h, r) = join("3.0.0", "3.0.1")
        assertEquals("The host has Holotrace 3.0.0 and you have 3.0.1. They need to update to play with you.", r.ended)
        assertEquals(1, h.lobby.players.size)
    }
}
