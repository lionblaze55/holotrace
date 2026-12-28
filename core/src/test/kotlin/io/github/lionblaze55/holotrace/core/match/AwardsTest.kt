package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AwardsTest {
    private fun shatter(id: String, by: String?) = GameEvent.Shatter(id, by, null, 0.0, 0.0, 0.0, 0.0, 0.0)
    private fun respawn(id: String) = GameEvent.Respawn(id, 0.0, 0.0)

    /** The awards after "go" and then [e], one a second. */
    private fun after(vararg e: GameEvent): Map<String, String> {
        val a = Awards(listOf("a", "b", "c"))
        (listOf(GameEvent.Go) + e + GameEvent.MatchEnd(emptyList())).forEachIndexed { i, x -> a.on(x, i.toDouble()) }
        return a.winners()
    }

    @Test fun aStreakEndsWhenYouShatter() {
        val two = arrayOf(shatter("b", "a"), shatter("c", "a"))
        assertEquals("Longest streak · 4", after(*two, *two)["a"])
        assertEquals("Longest streak · 2", after(*two, shatter("a", "wall"), respawn("a"), *two)["a"])
    }

    @Test fun theFirstOfAStatBeatsTheSecond() {
        val jumps = List(5) { GameEvent.Jump("a") } + List(9) { GameEvent.Launch("b") } + List(3) { GameEvent.Snap("a") }
        val won = after(shatter("a", "wall"), shatter("b", "wall"), *jumps.toTypedArray())
        assertEquals("Most snap turns · 3", won["a"]); assertEquals("Most jumps · 9", won["b"])
        assertEquals("Never shattered · 20s", won["c"])
    }

    @Test fun everyoneGetsOneEvenIfNobodyDidAnything() {
        assertEquals(setOf("a", "b", "c"), after().keys)
    }

    /** In real matches everyone gets a short one, and it reaches riders in the room. Prints them, to judge the mix. */
    @Test fun everyoneInARealMatchGetsAShortOne() {
        val kinds = HashMap<String, Int>()
        val matches = Arenas.ALL.take(8).map { MatchConfig(Mode.ARENA, it.id, bots(), seed = 11, dm = true, introSeconds = 0.0) } +
            Arenas.ALL.take(4).map { MatchConfig(Mode.ARENA, it.id, bots(), seed = 12, target = 3, introSeconds = 0.0) } +
            Tracks.ALL.take(4).map { MatchConfig(Mode.RACE, it.id, bots(), seed = 13, laps = 3, introSeconds = 0.0) }
        for (cfg in matches) {
            val g = Game(cfg); val awards = Awards(g.cycles.map { it.id })
            var i = 0
            while (g.phase != Phase.MATCH_END && i++ < 900 * 60) { g.step(); for (e in g.drainEvents()) awards.on(e, g.t) }
            val r = Results.of(g, null, awards)
            assertEquals(r.rows, Results.fromJson(r.toJson()).rows)
            val won = r.rows.mapNotNull { it.award }
            assertEquals("${cfg.map}: everyone", r.rows.size, won.size)
            for (x in won) { assertTrue(x, x.length <= 28); kinds.merge(x.substringBefore(" ·"), 1, Int::plus) }
            println("${cfg.mode} ${cfg.map} dm ${cfg.dm}: " + won.joinToString(" | "))
        }
        println("$kinds")
    }

    private fun bots() = List(8) { i ->
        PlayerSlot("b$i", "Bot$i", Design.DEFAULT.with("chassis", listOf("dart", "skiff", "trike", "glaive")[i % 4]), isBot = true, skill = 0.6, aggr = 0.8)
    }
}
