/*
 * Things that happen in a match. The simulation queues them; the game loop drains them each tick
 * to play sounds, show messages and effects, and send them to riders who joined over the network.
 */
package io.github.lionblaze55.holotrace.core.sim

/** Something that happened. */
sealed interface GameEvent {
    /** The countdown shows [n] (3, 2, 1). */
    data class Countdown(val n: Int) : GameEvent
    /** The intro flyover has started. */
    data object Intro : GameEvent
    /** The round has started: go. */
    data object Go : GameEvent
    /** Round [r] is about to count down. */
    data class Round(val r: Int) : GameEvent
    /** An arena round is over; [winnerId] survived (null if nobody did). */
    data class RoundEnd(val winnerId: String?, val winnerName: String?) : GameEvent
    /** The match is over; [standings] are cycle ids, first place first. */
    data class MatchEnd(val standings: List<String>) : GameEvent
    /** Deathmatch: [secondsLeft] seconds to go (60, 30, 10). */
    data class TimeLeft(val secondsLeft: Int) : GameEvent
    /**
     * Cycle [id] shattered. [by] is the id of the rider whose wake or ram did it, "wall" for the
     * deck edge, an obstacle or a gap, "gate" for a wall or blockade across a race track, "rail" for
     * riding into a race track's edge too steeply, or its own id. [byName]
     * is that rider's name.
     */
    data class Shatter(val id: String, val by: String?, val byName: String?, val x: Double, val z: Double, val y: Double, val h: Double, val v: Double) : GameEvent {
        /** The rider who gets the credit, or null if there isn't one (a wall, the edge, or its own wake). */
        val killer: String? get() = by.takeIf { it != id && it !in SOLID }
    }
    /** Cycle [id] respawned at (x, z). */
    data class Respawn(val id: String, val x: Double, val z: Double) : GameEvent
    data class Jump(val id: String) : GameEvent
    data class Land(val id: String) : GameEvent
    /** Launched by a pad or ramp. */
    data class Launch(val id: String) : GameEvent
    /** Ran over a boost strip. */
    data class BoostPad(val id: String) : GameEvent
    /** Made a snap (instant quarter) turn. */
    data class Snap(val id: String) : GameEvent
    /** Two cycles collided; [power] is 0..1. */
    data class Ram(val a: String, val b: String, val x: Double, val z: Double, val power: Double) : GameEvent
    /** Scraping along the edge of the road on side [side] (+1 left, -1 right). */
    data class Scrape(val id: String, val x: Double, val z: Double, val y: Double, val side: Double) : GameEvent
    /**
     * Cycle [id] glanced off a wall or wake instead of shattering, at (x, y, z). (nx, nz) points
     * away from what it hit, (tx, tz) is the way it slid off, [power] is 0..1 for how hard it hit,
     * and [by] is "wall" or the id of the rider whose wake it was.
     */
    data class Glance(
        val id: String, val by: String, val x: Double, val z: Double, val y: Double, val nx: Double, val nz: Double, val tx: Double,
        val tz: Double, val power: Double,
    ) : GameEvent
    /** Completed lap [lap]. */
    data class Lap(val id: String, val lap: Int) : GameEvent
    /** Crossed the line in place [place]. */
    data class Finish(val id: String, val place: Int) : GameEvent
    /** An Aegis shield absorbed a hit. */
    data class ShieldHit(val id: String) : GameEvent
    /** A pickup appeared. */
    data class PickupSpawned(val id: Int, val type: String, val x: Double, val z: Double, val y: Double) : GameEvent
    /** Cycle [by] picked up pickup [id] of [type]. */
    data class PickupTaken(val id: Int, val by: String, val type: String) : GameEvent
    /** A race pickup came back. */
    data class PickupBack(val id: Int) : GameEvent
    /** [id] used Collapse at (x, z), shattering the listed wake segments (owner id, segment number) within [r] metres. */
    data class Collapse(val id: String, val x: Double, val z: Double, val r: Double, val removed: List<Pair<String, Int>>) : GameEvent
    /** [id] used an item of [type]. */
    data class UseItem(val id: String, val type: String) : GameEvent
}

/** The things a rider can hit that aren't another rider's wake or cycle: see [GameEvent.Shatter] and [GameEvent.Glance]. */
val SOLID = setOf("wall", "gate", "rail")
