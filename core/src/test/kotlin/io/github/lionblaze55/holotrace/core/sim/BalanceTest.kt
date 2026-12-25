/*
 * A balance check for the cycles: bots of the same skill, two on each chassis, play many races and
 * arena matches, and the results per chassis are printed. It only runs when asked for, because it
 * takes a while:
 *   ./gradlew :core:test --tests '*BalanceTest*' -Pholotrace.balance=40
 * Fair cycles win about equally; one far ahead of the rest needs toning down.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import org.junit.Test

class BalanceTest {
    private val matches = System.getProperty("holotrace.balance")?.toIntOrNull()

    /** Two bots per chassis, all at the same skill; starting spots rotate with [m]. */
    private fun field(m: Int): List<PlayerSlot> {
        val ids = Cycles.ALL.flatMap { listOf(it.id, it.id) }
        return ids.indices.map { k -> val id = ids[(k + m) % ids.size]; PlayerSlot("b$k", id, Design.DEFAULT.with("chassis", id), isBot = true, skill = 0.8, aggr = 0.8) }
    }

    private fun play(g: Game, maxSeconds: Double) {
        var i = 0
        while (g.phase != Phase.MATCH_END && i < maxSeconds * 60) { g.step(); g.drainEvents(); i++ }
    }

    @Test fun cyclesWinAboutEqually() {
        val n = matches ?: return
        val ids = Cycles.ALL.map { it.id }
        val race = ids.associateWith { 0 }.toMutableMap(); val place = ids.associateWith { 0.0 }.toMutableMap(); val arena = ids.associateWith { 0 }.toMutableMap()
        // race crashes per cycle, by what they hit: a wake, a wall or blockade ("gate"), the rail ("rail"), or a gap ("wall")
        val crash = ids.associateWith { HashMap<String, Int>() }
        for (m in 0 until n) {
            val g = Game(MatchConfig(Mode.RACE, Tracks.ALL[m % Tracks.ALL.size].id, field(m), seed = 100L + m, laps = 2, introSeconds = 0.0))
            run {
                var k = 0
                while (g.phase != Phase.MATCH_END && k < 420 * 60) {
                    g.step()
                    for (e in g.drainEvents()) if (e is GameEvent.Shatter) {
                        val ch = g.cycle(e.id)!!.design.chassis
                        val by = if (e.by == "wall" || e.by == "gate" || e.by == "rail") e.by!! else "wake"
                        crash.getValue(ch).merge(by, 1, Int::plus)
                    }
                    k++
                }
            }
            for (c in g.cycles) {
                val id = c.design.chassis
                if (c.place == 1) race[id] = race[id]!! + 1
                place[id] = place[id]!! + (if (c.place > 0) c.place else g.cycles.size) / 2.0
            }
            if (System.getProperty("holotrace.balance.races") != null) continue
            val ga = Game(MatchConfig(Mode.ARENA, Arenas.ALL[m % Arenas.ALL.size].id, field(m), seed = 200L + m, target = 1, introSeconds = 0.0))
            play(ga, 600.0)
            val w = ga.cycles.maxBy { it.roundWins }; if (w.roundWins > 0) arena[w.design.chassis] = arena[w.design.chassis]!! + 1
        }
        println("== $n races and $n arena matches, two bots per cycle")
        for (id in ids) println("%-8s race wins %3d  avg place %.2f   arena wins %3d   race crashes %s".format(
            Cycles.byId(id).name, race[id], place[id]!! / n, arena[id], crash[id],
        ))
    }
}
