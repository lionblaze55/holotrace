/*
 * Team matches: Red against Blue. Riders keep their own cycles, but every wake takes a shade of
 * its team's colour so you can tell friend from foe at a glance. Scores are added up per team.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot

object Teams {
    /** Team names, by number (1 and 2). */
    fun name(t: Int) = when (t) { 1 -> "Red"; 2 -> "Blue"; else -> "" }
    /** Team colours as 0xRRGGBB. */
    fun rgb(t: Int) = when (t) { 1 -> 0xff4d63; 2 -> 0x31d8ff; else -> 0xeef6ff }
    /** Wake colours for each team: shades of red and of blue, so teammates still look different. */
    private val SHADES = mapOf(1 to listOf("crimson", "coral", "rose", "tangerine"), 2 to listOf("arc", "azure", "cobalt", "ice"))

    /**
     * Bots (team 0) go to the smaller side until the sides are even, and every rider's wake turns
     * a shade of their team's colour.
     */
    fun assign(slots: List<PlayerSlot>): List<PlayerSlot> {
        val count = intArrayOf(0, 0, 0)
        for (s in slots) if (s.team in 1..2) count[s.team]++
        val placed = slots.map { s -> if (s.team in 1..2) s else { val t = if (count[1] <= count[2]) 1 else 2; count[t]++; s.copy(team = t) } }
        val used = intArrayOf(0, 0, 0)
        return placed.map { s -> val shades = SHADES.getValue(s.team); s.copy(design = s.design.with("trail", shades[used[s.team]++ % shades.size])) }
    }

    /** Points for 1st..8th in a team race. */
    val RACE_POINTS = intArrayOf(10, 8, 6, 5, 4, 3, 2, 1)

    /**
     * Each team's score now, best first: shatters in deathmatch, round wins in arena rounds (the
     * team's riders share them), place points in a race. [order] is the standings, best first.
     */
    fun scores(order: List<Cycle>, dm: Boolean, race: Boolean): List<Pair<Int, Int>> {
        val s = IntArray(3)
        order.forEachIndexed { i, c ->
            if (c.team !in 1..2) return@forEachIndexed
            when {
                dm -> s[c.team] += c.kills
                race -> s[c.team] += RACE_POINTS.getOrElse(i) { 0 }
                else -> s[c.team] = maxOf(s[c.team], c.roundWins)
            }
        }
        return listOf(1 to s[1], 2 to s[2]).sortedByDescending { it.second }
    }
}
