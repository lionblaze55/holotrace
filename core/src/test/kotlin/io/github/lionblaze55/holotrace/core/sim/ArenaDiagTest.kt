/*
 * How each cycle does in the arena, for tuning what makes them different. Only runs when asked:
 *   ./gradlew :core:test --tests '*ArenaDiagTest*' -Pholotrace.arenadiag=6
 * Two equally good bots on each cycle play that many deathmatches and arena matches on every deck.
 * For each cycle it prints its share of the wins (25% is even), shatters made and suffered, and
 * what it did to get there: how fast it rode, how often it glanced off a wall and got away
 * with it, and how often it bumped into another cycle.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import org.junit.Test

class ArenaDiagTest {
    private class Tally {
        var wins = 0.0
        var kills = 0
        var deaths = 0
        var glances = 0
        var snaps = 0
        var rams = 0
        var v = 0.0
        var ticks = 0
        val best = HashMap<String, Double>()
    }

    @Test fun diag() {
        val n = System.getProperty("holotrace.arenadiag")?.toIntOrNull() ?: return
        val ids = Cycles.ALL.flatMap { listOf(it.id, it.id) }
        for (dm in listOf(true, false)) {
            val tally = Cycles.ALL.associate { it.id to Tally() }; var decided = 0
            for (a in Arenas.ALL) for (m in 0 until n) {
                val slots = ids.indices.map { k ->
                    val id = ids[(k + m) % ids.size]
                    PlayerSlot("b$k", id, Design.DEFAULT.with("chassis", id), isBot = true, skill = 0.8, aggr = 0.8)
                }
                val g = Game(MatchConfig(Mode.ARENA, a.id, slots, seed = 900L + m, dm = dm, timeLimit = 120.0, target = 2, introSeconds = 0.0))
                var i = 0
                while (g.phase != Phase.MATCH_END && i++ < 600 * 60) {
                    g.step()
                    for (e in g.drainEvents()) when (e) {
                        is GameEvent.Glance -> tally.getValue(g.cycle(e.id)!!.design.chassis).glances++
                        is GameEvent.Ram -> for (id in listOf(e.a, e.b)) tally.getValue(g.cycle(id)!!.design.chassis).rams++
                        is GameEvent.Snap -> tally.getValue(g.cycle(e.id)!!.design.chassis).snaps++
                        is GameEvent.Shatter -> tally.getValue(g.cycle(e.id)!!.design.chassis).deaths++
                        else -> {}
                    }
                    if (g.phase == Phase.PLAY) for (c in g.cycles) if (c.alive) tally.getValue(c.design.chassis).let { it.v += c.v; it.ticks++ }
                }
                for (c in g.cycles) tally.getValue(c.design.chassis).kills += c.kills
                fun score(c: Cycle) = if (dm) c.kills else c.roundWins
                val top = g.cycles.maxOf { score(it) }; if (top == 0) continue
                val won = g.cycles.filter { score(it) == top }; decided++
                for (c in won) tally.getValue(c.design.chassis).let { it.wins += 1.0 / won.size; it.best.merge(a.id, 1.0 / won.size, Double::plus) }
            }
            println("== ${if (dm) "deathmatch" else "arena rounds"}: $decided matches")
            for ((id, t) in tally) println("%-8s wins %4.1f%%  shatters made %4d  suffered %4d  (%.2f)  average speed %.1f  glances/min %.1f  rams/min %.2f  best decks %s".format(
                Cycles.byId(id).name, 100 * t.wins / decided, t.kills, t.deaths, t.kills.toDouble() / maxOf(1, t.deaths), t.v / t.ticks,
                t.glances / (t.ticks / 3600.0), t.rams / (t.ticks / 3600.0),
                t.best.entries.sortedByDescending { it.value }.take(3).joinToString { it.key }))
        }
    }
}
