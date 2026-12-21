/*
 * A balance check for tuning presets: bots on the same chassis and skill, each on a different
 * preset, play many races and arena matches, and the results per preset are printed. It only runs
 * when asked for, because it takes a while:
 *   ./gradlew :core:test --tests '*BalanceTest*' -Pholotrace.balance=40
 * A fair set of presets wins about equally; one far ahead of the rest needs toning down.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.data.Tune
import org.junit.Test

class BalanceTest {
    private val matches = System.getProperty("holotrace.balance")?.toIntOrNull()

    /** One bot per preset, all on [chassis] at the same skill. */
    private fun field(chassis: String) = Tune.PRESETS.mapIndexed { i, p ->
        PlayerSlot("b$i", p.name, Design.DEFAULT.with("chassis", chassis), Tune(p.id), isBot = true, skill = 0.8, aggr = 0.8)
    }

    private fun play(g: Game, maxSeconds: Double) { var i = 0; while (g.phase != Phase.MATCH_END && i < maxSeconds * 60) { g.step(); g.drainEvents(); i++ } }

    @Test fun presetsWinAboutEqually() {
        val n = matches ?: return
        for (chassis in Cycles.ALL.map { it.id }.filter { System.getProperty("holotrace.balance.only") == null || it == System.getProperty("holotrace.balance.only") }) {
            val race = IntArray(Tune.PRESETS.size); val place = DoubleArray(Tune.PRESETS.size); val arena = IntArray(Tune.PRESETS.size)
            for (m in 0 until n) {
                val t = Tracks.ALL[m % Tracks.ALL.size]
                val g = Game(MatchConfig(Mode.RACE, t.id, field(chassis), seed = 100L + m, laps = 2, introSeconds = 0.0))
                play(g, 420.0)
                for ((i, c) in g.cycles.withIndex()) { if (c.place == 1) race[i]++; place[i] += if (c.place > 0) c.place.toDouble() else Tune.PRESETS.size.toDouble() }
                val a = Arenas.ALL[m % Arenas.ALL.size]
                val ga = Game(MatchConfig(Mode.ARENA, a.id, field(chassis), seed = 200L + m, target = 1, introSeconds = 0.0))
                play(ga, 600.0)
                val w = ga.cycles.maxBy { it.roundWins }; if (w.roundWins > 0) arena[ga.cycles.indexOf(w)]++
            }
            println("== $chassis, $n races and $n arena matches")
            for ((i, p) in Tune.PRESETS.withIndex()) println("%-12s race wins %3d  avg place %.2f   arena wins %3d".format(p.name, race[i], place[i] / n, arena[i]))
        }
    }
}
