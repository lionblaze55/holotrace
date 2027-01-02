/*
 * The multiplayer protocol: lobbies and matches survive the trip to JSON and back, and a rider
 * who joined sees the same match as the host.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.match.Lobby
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.match.Setup
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.Phase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** A host match sent through the protocol arrives intact on a rider's side. */
class ProtocolTest {
    private fun roundTrip(o: JsonObject): JsonObject = Json.parseToJsonElement(o.toString()) as JsonObject

    @Test fun lobbyRoundTripsExactly() {
        val l = Setup.withBots(Lobby(
            teams = true,
            players = listOf(
                LobbyPlayer("h", "Host", Design.DEFAULT.with("trail", "flare"), host = true, team = 1),
                LobbyPlayer("p1", "Guest", Design.DEFAULT, team = 2),
            ),
        ), 3, Random(1))
        val back = Codec.lobby(roundTrip(Codec.lobby(l)))
        assertEquals(l, back)
        // encoding the decoded lobby gives the same text: nothing for a rider to "correct" and send back
        assertEquals(Codec.lobby(l).toString(), Codec.lobby(back).toString())
    }

    @Test fun clientMirrorsHost() {
        val l0 = Lobby(players = listOf(LobbyPlayer("h", "Host", Design.DEFAULT, host = true), LobbyPlayer("p1", "Guest", Design.DEFAULT)))
        val l = Setup.withBots(l0, 2, Random(5))
        val cfg = Setup.fromLobby(l, null, online = true, avoidTrail = null, rnd = Random(3))
        val g = Game(cfg)
        val cw = ClientWorld(Codec.config(roundTrip(Codec.config(cfg))), "p1")
        val feed = SnapshotFeed(g)
        var t = 0.0
        val events = ArrayList<Any>()
        repeat(60 * 15) { k ->
            g.step()
            val ev = g.drainEvents()
            feed.add(ev)
            if (k % 3 == 0) { events.addAll(cw.applySnapshot(roundTrip(feed.next("p")), t)); feed.got("p", g.tick) }
            t += 1 / 60.0
        }
        assertEquals(g.phase, cw.phase)
        assertTrue(g.phase == Phase.PLAY || g.phase == Phase.ROUND_END || g.phase == Phase.MATCH_END)
        for (c in g.cycles) {
            val m = cw.get(c.id)!!
            assertEquals(c.alive, m.alive)
            assertEquals(c.kills, m.kills)
            // the mirror has every live segment the host has (give or take the last two ticks)
            if (c.segs.isNotEmpty()) assertTrue(m.segs.size >= c.segs.size - 2)
        }
        assertTrue("events arrive", events.isNotEmpty())
    }

    /** Half the snapshots get lost and some are overtaken, and the rider still ends up with everything, once. */
    @Test fun lostSnapshotsAreMadeUpFor() {
        val cfg = Setup.fromLobby(Setup.withBots(Lobby(players = listOf(LobbyPlayer("p1", "Guest", Design.DEFAULT))), 5, Random(2)), null, online = true, avoidTrail = null, rnd = Random(4))
        val g = Game(cfg); val w = ClientWorld(cfg, "p1"); val feed = SnapshotFeed(g); val rnd = Random(9)
        val sent = ArrayList<String>(); val got = ArrayList<String>(); var held: JsonObject? = null
        fun arrive(o: JsonObject) { w.applySnapshot(o, g.t).forEach { got += Events.encode(it).toString() }; feed.got("p1", w.tick) }
        repeat(60 * 40) {
            g.step(); g.drainEvents().let { all -> feed.add(all); all.mapTo(sent) { Events.encode(it).toString() } }
            if (g.tick % 3 == 0) {
                val o = roundTrip(feed.next("p1"))
                when (rnd.nextInt(6)) { 0, 1, 2 -> {}; 3 -> held = o; else -> { arrive(o); held?.let(::arrive); held = null } }
            }
        }
        arrive(roundTrip(feed.next("p1")))
        assertTrue("there was something to lose (${sent.size})", sent.size > 15)
        assertEquals(sent, got)
        for (c in g.cycles) assertEquals(c.segs.filter { !it.dead }.map { it.n }, w.get(c.id)!!.segs.map { it.n })
        // one from another match is ignored
        val before = w.tick
        w.applySnapshot(SnapshotFeed(Game(cfg.copy(seed = cfg.seed + 1)).also { o -> repeat(60 * 50) { o.step() } }).next("p1"), g.t)
        assertEquals(before, w.tick)
    }
}
