/*
 * The awards beside riders' names on the results screen ("Frequent flyer: 23 jumps, no air miles").
 * Everyone gets one, good or bad, and no two riders get the same.
 *
 * The phone running the match passes every event to [Awards.on] and asks for the [Awards.winners] at
 * the end. It only listens: nothing here can change a match. To add an award, add a line to [ALL], and
 * something to count to [Tally] if it needs it. Keep the jokes about the riding, and kind.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.sim.GameEvent

/** What one rider did in a match. */
private class Tally {
    var kills = 0; var deaths = 0
    /** Shatters since they last shattered or a round began, and the most they've had. */
    var streak = 0; var bestStreak = 0
    var ownWake = 0; var crashes = 0; var rams = 0; var glances = 0; var jumps = 0; var pickups = 0
    var snaps = 0; var boosts = 0
    /** How many times they've shattered each other rider, and been shattered by each, by id. */
    val shattered = HashMap<String, Int>(); val shatteredBy = HashMap<String, Int>()
}

/**
 * One award. A rider can have it if [count] is at least [least], and the further past it they are, the
 * more it suits them. [text] is the line itself, given that count and riders' names by id.
 */
private class Award(val least: Int, val count: (Tally) -> Int, val text: (t: Tally, n: Int, names: Map<String, String>) -> String)

/** An award for never having done something: [count] is 0. */
private fun never(count: (Tally) -> Int, text: String) = Award(1, { if (count(it) == 0) 1 else 0 }) { _, _, _ -> text }

private fun most(m: Map<String, Int>) = m.values.maxOrNull() ?: 0
/** The name of the rider with the most in [m]. */
private fun top(m: Map<String, Int>, names: Map<String, String>) = names[m.maxBy { it.value }.key] ?: "someone"

private val ALL = listOf(
    Award(3, { it.bestStreak }) { _, n, _ -> "Hot streak: $n shatters in one life" },
    Award(4, { it.kills }) { _, n, _ -> "Demolition crew: $n shatters" },
    Award(3, { most(it.shattered) }) { t, n, names -> "Grudge: got ${top(t.shattered, names)} $n times, nothing personal" },
    never({ it.deaths }, "Untouchable: never shattered"),
    Award(2, { it.ownWake }) { _, n, _ -> "Own worst enemy: lost to their own wake $n times" },
    Award(2, { it.crashes }) { _, n, _ -> "Wall inspector: tested $n, all solid" },
    Award(4, { it.deaths }) { _, n, _ -> "Fireworks show: went off $n times" },
    Award(3, { most(it.shatteredBy) }) { t, n, names -> "Biggest fan: met ${top(t.shatteredBy, names)} the hard way $n times" },
    Award(4, { it.rams }) { _, n, _ -> "Bumper car: $n collisions, no insurance" },
    Award(12, { it.glances }) { _, n, _ -> "Close shave: scraped past $n walls" },
    Award(10, { it.jumps }) { _, n, _ -> "Frequent flyer: $n jumps, no air miles" },
    Award(5, { it.pickups }) { _, n, _ -> "Magpie: grabbed $n shiny things" },
    Award(12, { it.snaps }) { _, n, _ -> "Square dancer: $n sharp turns" },
    Award(8, { it.boosts }) { _, n, _ -> "Lead foot: hit $n boost strips" },
    Award(2, { if (it.kills == it.deaths) it.kills else 0 }) { _, n, _ -> "Perfectly balanced: $n up, $n down" },
    Award(2, { if (it.kills in 2..3) it.kills else 0 }) { _, n, _ -> "Quietly effective: $n shatters, no fuss" },
    Award(1, { if (it.deaths == 1) 1 else 0 }) { _, _, _ -> "So close: shattered just the once" },
    Award(1, { if (it.jumps in 1..4) 1 else 0 }) { _, _, _ -> "Keeps it grounded: hardly ever jumped" },
    Award(1, { if (it.glances in 1..5) 1 else 0 }) { _, _, _ -> "Light touch: hardly brushed a wall" },
    Award(1, { if (it.kills == 1) 1 else 0 }) { _, _, _ -> "One-hit wonder: a single shatter, but a good one" },
    never({ it.kills }, "Pacifist: shattered nobody, very polite"),
    never({ it.jumps }, "Afraid of heights: didn't jump once"),
    never({ it.rams }, "Personal space: not one collision"),
    never({ it.pickups }, "Travels light: picked up nothing"),
)

/** For anyone none of [ALL] is left for. As many as riders in the biggest match, so they can't run out. */
private val LEFTOVERS = listOf(
    "Best supporting rider", "Here for the music", "Nice paint job", "Saving it for the rematch",
    "Blames the controller", "Just admiring the stadium", "Employee of the month", "Certified light source",
)

class Awards {
    private val tallies = HashMap<String, Tally>()
    private fun of(id: String) = tallies.getOrPut(id) { Tally() }

    /** Counts [e]. */
    fun on(e: GameEvent) {
        when (e) {
            is GameEvent.Round -> for (t in tallies.values) t.streak = 0
            is GameEvent.Shatter -> {
                val t = of(e.id)
                t.deaths++; t.streak = 0
                when (val by = e.by) {
                    e.id -> t.ownWake++
                    "wall", "gate", "rail", null -> t.crashes++
                    else -> {
                        val k = of(by)
                        k.kills++; k.streak++; k.bestStreak = maxOf(k.bestStreak, k.streak)
                        k.shattered.merge(e.id, 1, Int::plus); t.shatteredBy.merge(by, 1, Int::plus)
                    }
                }
            }
            is GameEvent.Ram -> { of(e.a).rams++; of(e.b).rams++ }
            is GameEvent.Glance -> of(e.id).glances++
            is GameEvent.Jump -> of(e.id).jumps++
            is GameEvent.Launch -> of(e.id).jumps++
            is GameEvent.Snap -> of(e.id).snaps++
            is GameEvent.BoostPad -> of(e.id).boosts++
            is GameEvent.PickupTaken -> of(e.by).pickups++
            else -> {}
        }
    }

    /** Each rider's award, by id. [names] are everyone in the match, by id. */
    fun winners(names: Map<String, String>): Map<String, String> {
        class Fit(val id: String, val award: Award, val n: Int) { val suits = n.toDouble() / award.least }
        val fits = names.keys.flatMap { id -> ALL.map { Fit(id, it, it.count(of(id))) } }.filter { it.suits >= 1 }
        // the best fits are given out first; when two suit equally, the earlier one in the list is
        val won = HashMap<String, String>(); val given = HashSet<Award>()
        for (f in fits.sortedWith(compareBy({ -it.suits }, { ALL.indexOf(it.award) }))) {
            if (f.id !in won && given.add(f.award)) won[f.id] = f.award.text(of(f.id), f.n, names)
        }
        val left = LEFTOVERS.shuffled().iterator()
        for (id in names.keys) if (id !in won) won[id] = left.next()
        return won
    }
}
