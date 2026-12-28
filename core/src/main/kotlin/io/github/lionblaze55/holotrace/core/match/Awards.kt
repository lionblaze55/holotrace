/*
 * The award beside each rider's name on the results screen: the thing they stood out for, as a plain
 * stat and its number ("Most jumps · 18", "2nd longest life · 48s").
 *
 * The phone running the match passes every event to [Awards.on] and asks for the [Awards.winners] at
 * the end. It only listens: nothing here can change a match. To add an award, add a line to [STATS],
 * and something to count to [Tally] if it needs it. Keep names to two or three words.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.SOLID

/** What one rider did in a match. */
private class Tally {
    var kills = 0; var deaths = 0
    /** Shatters since they last shattered or a round began, and the most they've had. */
    var streak = 0; var bestStreak = 0
    /** When they last came to life (null while shattered), and their longest life in seconds. */
    var bornAt: Double? = null; var longestLife = 0
    var ownWake = 0; var crashes = 0; var rams = 0; var glances = 0; var jumps = 0; var pickups = 0; var snaps = 0; var boosts = 0

    fun lifeEnds(t: Double) { bornAt?.let { longestLife = maxOf(longestLife, (t - it).toInt()) }; bornAt = null; streak = 0 }
}

/** Something riders are ranked by: "[best] [what]" for the first, like "Most jumps". [seconds] is true if it's a time. */
private class Stat(val best: String, val what: String, val seconds: Boolean = false, val of: (Tally) -> Int)

/** In order: when a rider is as good at two, they get the earlier one. What the table shows anyway comes late. */
private val STATS = listOf(
    Stat("Longest", "streak") { if (it.bestStreak > 1) it.bestStreak else 0 },
    Stat("Longest", "life", seconds = true) { it.longestLife },
    Stat("Most", "wakes grazed") { it.glances },
    Stat("Most", "jumps") { it.jumps },
    Stat("Most", "rams") { it.rams },
    Stat("Most", "shatters") { it.kills },
    Stat("Most", "pickups") { it.pickups },
    Stat("Most", "snap turns") { it.snaps },
    Stat("Most", "boost strips") { it.boosts },
    Stat("Most", "self-shatters") { it.ownWake },
    Stat("Most", "wall crashes") { it.crashes },
)

/** Counts for the riders in [ids]. */
class Awards(ids: List<String>) {
    private val tallies = ids.associateWith { Tally() }.toMutableMap()
    private fun of(id: String) = tallies.getOrPut(id) { Tally() }

    /** Counts [e], which happened [t] seconds into the match. */
    fun on(e: GameEvent, t: Double) {
        when (e) {
            GameEvent.Go -> for (r in tallies.values) r.bornAt = t
            is GameEvent.RoundEnd, is GameEvent.MatchEnd -> for (r in tallies.values) r.lifeEnds(t)
            is GameEvent.Respawn -> of(e.id).bornAt = t
            is GameEvent.Shatter -> {
                of(e.id).let { it.deaths++; it.lifeEnds(t) }
                val killer = e.killer
                when {
                    killer != null -> of(killer).let {
                        it.kills++
                        // a wake can shatter someone after its rider has shattered; that isn't part of a streak
                        if (it.bornAt != null) { it.streak++; it.bestStreak = maxOf(it.bestStreak, it.streak) }
                    }
                    e.by == e.id -> of(e.id).ownWake++
                    else -> of(e.id).crashes++
                }
            }
            is GameEvent.Ram -> { of(e.a).rams++; of(e.b).rams++ }
            is GameEvent.Glance -> if (e.by !in SOLID) of(e.id).glances++
            is GameEvent.Jump -> of(e.id).jumps++
            is GameEvent.Launch -> of(e.id).jumps++
            is GameEvent.Snap -> of(e.id).snaps++
            is GameEvent.BoostPad -> of(e.id).boosts++
            is GameEvent.PickupTaken -> of(e.by).pickups++
            else -> {}
        }
    }

    /**
     * Each rider's award, by id: the stat they ranked highest in. The firsts are given out first, then
     * the seconds, and so on. A rank that's shared, or that took only one of something, counts as three
     * places lower, and so does fourth or worse, so they're only used when there's nothing better.
     */
    fun winners(): Map<String, String> {
        class Place(val id: String, val stat: Stat, val n: Int, val rank: Int, val worth: Int)
        val places = STATS.flatMap { s ->
            val counts = tallies.mapValues { s.of(it.value) }.filterValues { it > 0 }
            counts.map { (id, n) ->
                val rank = 1 + counts.values.count { it > n }
                val shared = counts.values.count { it == n } > 1
                Place(id, s, n, rank, rank + (if (shared || n == 1) 3 else 0) + (if (rank > 3) 3 else 0))
            }.filter { it.rank <= 3 || s.best != "Longest" }   // "6th longest life" is no award
        }
        val won = HashMap<String, String>()
        for (p in places.sortedWith(compareBy({ it.worth }, { STATS.indexOf(it.stat) }, { it.id }))) {
            won.getOrPut(p.id) {
                val unbeaten = p.stat.seconds && of(p.id).deaths == 0
                "${if (unbeaten) "Never shattered" else ranked(p.stat, p.rank)} · ${if (p.stat.seconds) time(p.n) else p.n}"
            }
        }
        return won
    }

    /** "Most jumps" for the first, "2nd most jumps" and "3rd most jumps", and plain "Jumps" after that. */
    private fun ranked(s: Stat, rank: Int): String = when (rank) {
        1 -> "${s.best} ${s.what}"
        2 -> "2nd ${s.best.lowercase()} ${s.what}"
        3 -> "3rd ${s.best.lowercase()} ${s.what}"
        else -> s.what.replaceFirstChar(Char::uppercase)
    }

    private fun time(s: Int) = if (s < 60) "${s}s" else "%d:%02d".format(s / 60, s % 60)
}
