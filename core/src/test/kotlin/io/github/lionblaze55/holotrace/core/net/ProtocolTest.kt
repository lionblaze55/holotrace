/*
 * The multiplayer protocol: lobbies and matches survive the trip to JSON and back, and a rider
 * who joined sees the same match as the host.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tune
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
        val l = Setup.withBots(Lobby(teams = true, players = listOf(LobbyPlayer("h", "Host", Design.DEFAULT.with("trail", "flare"), Tune(top = 2, accel = -1, armor = -1), host = true, team = 1), LobbyPlayer("p1", "Guest", Design.DEFAULT, Tune(), team = 2))), 3, Random(1))
        val back = Codec.lobby(roundTrip(Codec.lobby(l)))
        assertEquals(l, back)
        // encoding the decoded lobby gives the same text: nothing for a rider to "correct" and send back
        assertEquals(Codec.lobby(l).toString(), Codec.lobby(back).toString())
    }

    @Test fun clientMirrorsHost() {
        val l0 = Lobby(players = listOf(LobbyPlayer("h", "Host", Design.DEFAULT, Tune(), host = true), LobbyPlayer("p1", "Guest", Design.DEFAULT, Tune())))
        val l = Setup.withBots(l0, 2, Random(5))
        val cfg = Setup.fromLobby(l, null, online = true, avoidTrail = null, rnd = Random(3))
        val g = Game(cfg)
        val cw = ClientWorld(Codec.config(roundTrip(Codec.config(cfg))), "p1")
        val sent = HashMap<String, Int>()
        var t = 0.0
        val events = ArrayList<Any>()
        repeat(60 * 15) { k ->
            g.step()
            val ev = g.drainEvents()
            if (k % 3 == 0) { events.addAll(cw.applySnapshot(roundTrip(Snapshots.encode(g, sent, ev)), t)) }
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
}
