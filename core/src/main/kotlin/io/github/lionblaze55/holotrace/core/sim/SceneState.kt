/*
 * What the renderer and the HUD need to know about a match, whichever side of it this device is on:
 * [Game] runs one here, and ClientWorld mirrors one that's running on the host. Anything that can be
 * worked out from the rest is worked out here, so both sides always agree.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena

interface SceneState {
    val cfg: MatchConfig
    /** The arena, in arena matches. */
    val arena: Arena?
    /** The track, in races. */
    val track: Track?
    val phase: Phase
    /** Seconds left in the current phase. */
    val phaseT: Double
    /** Round number, from 1. */
    val round: Int
    /** Seconds since the round's countdown ended. */
    val roundT: Double
    /** How far the arena has closed in (1 = full size). */
    val shrink: Double
    val cycles: List<Cycle>
    val pickups: List<Pickup>

    /** True for a race on a track, false for an arena match. */
    val race: Boolean get() = cfg.mode == Mode.RACE
    /** True for deathmatch. */
    val dm: Boolean get() = cfg.dm && !race
    /** Laps to win a race. */
    val laps: Int get() = if (cfg.laps > 0) cfg.laps else track?.def?.laps ?: 3

    /** How far [c] has ridden in a race, in metres. */
    fun progress(c: Cycle): Double = c.lap * track!!.len + c.dist

    /**
     * Cycles in order, best first. Deathmatch: most shatters, then fewest deaths. Arena: most
     * rounds, then shatters, then fewest deaths. Race: finishers by time, then by distance covered.
     */
    fun standings(): List<Cycle> = when {
        dm -> cycles.sortedWith(compareByDescending<Cycle> { it.kills }.thenBy { it.deaths })
        !race -> cycles.sortedWith(compareByDescending<Cycle> { it.roundWins }.thenByDescending { it.kills }.thenBy { it.deaths })
        else -> cycles.sortedWith { a, b ->
            when {
                a.finished && b.finished -> a.finishT.compareTo(b.finishT)
                a.finished -> -1
                b.finished -> 1
                else -> progress(b).compareTo(progress(a))
            }
        }
    }
}
