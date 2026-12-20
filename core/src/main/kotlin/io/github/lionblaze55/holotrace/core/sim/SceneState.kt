/*
 * What the renderer needs to know about a match. A local [Game] provides it directly; an online
 * client provides it from the host's snapshots.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena

interface SceneState {
    /** True for a race on a track, false for an arena match. */
    val race: Boolean
    /** The arena, in arena matches. */
    val arena: Arena?
    /** The track, in races. */
    val track: Track?
    val phase: Phase
    /** How long this match's opening intro lasts (0 for none). */
    val introSeconds: Double
    /** Seconds left in the current phase. */
    val phaseT: Double
    /** How far the arena has closed in (1 = full size). */
    val shrink: Double
    val cycles: List<Cycle>
    val pickups: List<Pickup>
}
