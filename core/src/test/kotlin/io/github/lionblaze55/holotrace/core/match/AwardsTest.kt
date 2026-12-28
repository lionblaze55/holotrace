package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Rules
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
    private val names = mapOf("a" to "Ada", "b" to "Bo", "c" to "Cy")
    private fun shatter(id: String, by: String?) = GameEvent.Shatter(id, by, null, 0.0, 0.0, 0.0, 0.0, 0.0)
    private fun after(vararg e: GameEvent) = Awards().also { a -> e.forEach(a::on) }.winners(names)

    @Test fun aStreakEndsWhenYouShatterOrTheRoundDoes() {
        // four in one life suits a streak better than it suits the count of shatters
        val four = List(2) { listOf(shatter("b", "a"), shatter("c", "a")) }.flatten().toTypedArray()
        assertEquals("Hot streak: 4 shatters in one life", after(*four)["a"])
        for (end in listOf(shatter("a", "wall"), GameEvent.Round(2))) {
            assertEquals("Demolition crew: 4 shatters", after(shatter("b", "a"), shatter("c", "a"), end, shatter("b", "a"), shatter("c", "a"))["a"])
        }
    }

    @Test fun theBestFitGetsIt() {
        val jumps = List(12) { GameEvent.Jump("a") } + List(30) { GameEvent.Launch("b") }
        assertEquals("Frequent flyer: 30 jumps, no air miles", after(*jumps.toTypedArray())["b"])
    }

    @Test fun aGrudgeNamesTheOtherRider() {
        val e = List(3) { listOf(shatter("b", "a"), shatter("a", "wall")) }.flatten() + shatter("c", "a")
        val won = after(*e.toTypedArray()).values
        assertTrue("$won", "Grudge: got Bo 3 times, nothing personal" in won || "Biggest fan: met Ada the hard way 3 times" in won)
    }

    @Test fun everyoneGetsOneEvenIfNobodyDidAnything() {
        val full = (1..Rules.MAX_PLAYERS).associate { "r$it" to "Rider$it" }
        val won = Awards().winners(full)
        assertEquals(full.keys, won.keys); assertEquals("all different", full.size, won.values.toSet().size)
    }

    /** In real matches everyone gets a different award, and it reaches riders in the room. Prints them, to judge how much each one should take. */
    @Test fun everyoneInARealMatchGetsADifferentOne() {
        val kinds = HashMap<String, Int>()
        val matches = Arenas.ALL.take(8).map { MatchConfig(Mode.ARENA, it.id, bots(), seed = 11, dm = true, introSeconds = 0.0) } +
            Arenas.ALL.take(4).map { MatchConfig(Mode.ARENA, it.id, bots(), seed = 12, target = 3, introSeconds = 0.0) } +
            Tracks.ALL.take(4).map { MatchConfig(Mode.RACE, it.id, bots(), seed = 13, laps = 3, introSeconds = 0.0) }
        for (cfg in matches) {
            val g = Game(cfg); val awards = Awards()
            var i = 0
            while (g.phase != Phase.MATCH_END && i++ < 900 * 60) { g.step(); for (e in g.drainEvents()) awards.on(e) }
            val r = Results.of(g, null, awards)
            assertEquals(r.rows, Results.fromJson(r.toJson()).rows)
            val won = r.rows.mapNotNull { it.award }
            assertEquals("${cfg.map}: everyone, all different", r.rows.size, won.toSet().size)
            for (x in won) kinds.merge(x.substringBefore(':'), 1, Int::plus)
            println("${cfg.mode} ${cfg.map} dm ${cfg.dm}: " + won.joinToString(" | "))
        }
        println("$kinds")
    }

    private fun bots() = List(8) { i ->
        PlayerSlot("b$i", "Bot$i", Design.DEFAULT.with("chassis", listOf("dart", "skiff", "trike", "glaive")[i % 4]), isBot = true, skill = 0.6, aggr = 0.8)
    }
}
