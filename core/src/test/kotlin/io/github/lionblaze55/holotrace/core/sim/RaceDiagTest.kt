/*
 * How races on each track play out, for tuning layouts. Only runs when asked:
 *   ./gradlew :core:test --tests '*RaceDiagTest*' -Pholotrace.racediag=all   (or =glasswater,serpent)
 * Two bots on each cycle, several races per track. For each track it prints wins and average place
 * per chassis, how often the lead changed hands, how far back fourth place finished, crashes per
 * rider per lap, how much of the race riders spent in a slipstream, and the commonest crashes as
 * cause@distance/chassis.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import org.junit.Test

class RaceDiagTest {
    @Test fun diag() {
        val which = System.getProperty("holotrace.racediag") ?: return
        val races = System.getProperty("holotrace.racediag.n")?.toIntOrNull() ?: 8
        val ids = Cycles.ALL.flatMap { listOf(it.id, it.id) }
        val total = HashMap<String, Int>()
        for (t in Tracks.ALL.filter { which == "all" || it.id in which.split(",") }) {
            val hits = HashMap<String, Int>(); val wins = HashMap<String, Int>(); val place = HashMap<String, Double>()
            var time = 0.0
            var leadChanges = 0
            var gap4 = 0.0
            var crashes = 0
            var drafting = 0.0
            var samples = 0
            for (m in 0 until races) {
                val slots = ids.indices.map { k ->
                    val id = ids[(k + m) % ids.size]
                    PlayerSlot("b$k", id, Design.DEFAULT.with("chassis", id), isBot = true, skill = 0.8, aggr = 0.5)
                }
                val g = Game(MatchConfig(Mode.RACE, t.id, slots, seed = 50L + m, laps = 2, introSeconds = 0.0))
                var k = 0; var leader: String? = null
                while (g.phase != Phase.MATCH_END && k < 420 * 60) {
                    g.step()
                    for (e in g.drainEvents()) if (e is GameEvent.Shatter) {
                        crashes++
                        val c = g.cycle(e.id)!!
                        val key = "${e.by?.let { if (it.startsWith("b")) "wake" else it }}@${(c.si * 2 / 20) * 20}m/${c.design.chassis}"
                        hits.merge(key, 1, Int::plus)
                    }
                    if (k % 30 == 0 && g.phase == Phase.PLAY && g.t > 8) {
                        val lead = g.cycles.maxBy { g.progress(it) }.id
                        if (leader != null && lead != leader) leadChanges++
                        leader = lead
                        for (c in g.cycles) if (c.alive) { samples++; if (c.draft > 0.2) drafting++ }
                    }
                    k++
                }
                time += g.t
                val fin = g.cycles.filter { it.finished }.sortedBy { it.finishT }
                if (fin.size >= 4) gap4 += fin[3].finishT - fin[0].finishT
                fin.firstOrNull()?.let { wins.merge(it.design.chassis, 1, Int::plus); total.merge(it.design.chassis, 1, Int::plus) }
                for (c in g.cycles) place.merge(c.design.chassis, (if (c.place > 0) c.place else 8).toDouble() / 2, Double::plus)
            }
            val laps = races * 16.0
            println("== ${t.id}: ${"%.0f".format(time / races)} s  wins $wins  avg place ${place.mapValues { "%.1f".format(it.value / races) }}")
            println("   lead changes/race ${"%.1f".format(leadChanges.toDouble() / races)}  4th finishes ${"%.1f".format(gap4 / races)} s back  crashes/rider/lap ${"%.2f".format(crashes / laps)}  in a slipstream ${"%.0f".format(100 * drafting / maxOf(1, samples))}%")
            println("   " + hits.entries.sortedByDescending { it.value }.take(8).joinToString("  ") { "${it.key} x${it.value}" })
        }
        println("== total wins $total")
    }

    /** Each cycle alone on each track, a good bot riding three laps: pure pace, without traffic. */
    @Test fun soloPace() {
        val which = System.getProperty("holotrace.racediag") ?: return
        for (t in Tracks.ALL.filter { which == "all" || it.id in which.split(",") }) {
            val res = Cycles.ALL.associate { ch ->
                var best = 1e9; var crashes = 0
                for (seed in 0 until 3) {
                    val g = Game(MatchConfig(
                        Mode.RACE, t.id,
                        listOf(PlayerSlot("b0", ch.id, Design.DEFAULT.with("chassis", ch.id), isBot = true, skill = 0.9, aggr = 0.5)),
                        seed = 7L + seed, laps = 3, introSeconds = 0.0,
                    ))
                    var k = 0; var lapStart = 0.0; var lap = 0
                    while (g.phase != Phase.MATCH_END && k < 400 * 60) {
                        g.step()
                        for (e in g.drainEvents()) {
                            if (e is GameEvent.Shatter) crashes++
                            if (e is GameEvent.Lap) { if (e.lap >= 2) best = minOf(best, g.t - lapStart); lapStart = g.t }
                        }
                        k++
                    }
                }
                ch.id to "%.1f s (%d crashes)".format(best, crashes)
            }
            println("solo ${t.id}: $res")
        }
    }
}
