/*
 * The state of one cycle and its rider during a match, and what controls it.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Stats
import kotlin.math.abs
import kotlin.math.hypot

/**
 * What a rider is asking the cycle to do this tick. The same structure comes from touch
 * controls, a gamepad, the network or a bot.
 *
 * Jump, item and the two snap turns are counters, not buttons: each press adds one. The cycle acts
 * when a counter goes up, so a press is never lost or repeated, even over the network.
 * @property steer -1 (full left) to 1 (full right).
 * @property boost the accelerate/boost button is held.
 * @property brake the brake is held.
 * @property thr analog throttle, -1 (slowest) to 1 (top speed); 0 holds cruising speed.
 */
class Input {
    var steer = 0.0
    var boost = false
    var brake = false
    var thr = 0.0
    var jump = 0
    var item = 0
    var snapL = 0
    var snapR = 0

    /** Copies every field from [o]. */
    fun set(o: Input) {
        steer = o.steer; thr = o.thr
        boost = o.boost; brake = o.brake
        jump = o.jump; item = o.item
        snapL = o.snapL; snapR = o.snapR
    }
}

/**
 * Who rides in a match: a player or a bot.
 * @property owner for a bot standing in for a player who left, that player's id.
 * @property team riders on the same non-zero team don't hunt each other (the twins).
 * @property skill bot skill 0..1. @property aggr bot aggression 0..1.
 * @property rival the rival id, for rival riders in the campaign.
 */
data class PlayerSlot(
    val id: String, val name: String, val design: Design,
    val isBot: Boolean = false, val team: Int = 0, val skill: Double = 0.5, val aggr: Double = 0.7, val rival: String? = null,
)

/** What a bot is thinking: it plans a few times a second and holds its decision in between. */
class BotState(var lane: Double) {
    /** Races: the last wall station this bot made up its mind about. */
    var gate = -1
    /** Seconds until the next plan. */
    var t = 0.0
    var steer = 0.0
    var boost = false
    var brake = false
    var jumpWant = false
    var itemWant = false
    /** True while closing in on an opponent to cut them off. */
    var hunting = false
    /** How much of the planned path was free of walls, 0..1. */
    var free = 1.0
    /** How sharp the road ahead is (races). */
    var curv = 0.0
}

/** A pickup on the deck or track. On tracks a taken pickup comes back after [gone] seconds. */
class Pickup(val id: Int, val type: String, val x: Double, val z: Double, val y: Double) {
    var gone = 0.0
}

/**
 * One cycle in a match. The simulation owns these on the host; riders who join over the network
 * keep a mirror of them (see net/ClientWorld.kt).
 *
 * Positions are metres, headings radians, speeds m/s, times seconds.
 */
class Cycle(slot: PlayerSlot, val idx: Int, var stats: Stats) {
    val id = slot.id
    var name = slot.name
    var isBot = slot.isBot
    /** For a rider on another phone: their clock time when they began their current controls (-1 for none), and the match time those arrived here. */
    var inSince = -1.0; var inAt = 0.0
    val design = slot.design
    val team = slot.team
    val rival = slot.rival
    var skill = slot.skill
    val aggr = slot.aggr

    // ---- where it is and how it moves
    var x = 0.0; var z = 0.0; var y = 0.0
    /** Heading in radians. */
    var h = 0.0
    /** Forward speed. */
    var v = 0.0
    /** Knock-back velocity from rams, which fades away. */
    var kx = 0.0; var kz = 0.0
    /** Smoothed steering actually applied, -1..1. */
    var steer = 0.0
    /** Boost charge, 0..stats.boostCap. */
    var boost = 0.0
    /** True while boosting past top speed. */
    var boosting = false
    var air = false
    /** Vertical speed while airborne. */
    var vy = 0.0
    /** 1 while airborne, 0 on the ground (for the renderer). */
    var jumpT = 0.0
    /** How fast the ground under the cycle is rising (m/s) as it rides; carried into the air off a crest. */
    var gvy = 0.0
    /** Seconds in the air this time; tiny hops off bumps don't count as a landing. */
    var airT = 0.0
    /** Ground height under the cycle. */
    var gy = 0.0
    /** Races: the road height (NaN until known). */
    var groundY = Double.NaN
    /** Set by the motion step when the cycle ran into a step too tall to climb or fell too far. */
    var ledge = false
    /** Position at the start of this tick (collision checks sweep from here). */
    var px = 0.0; var pz = 0.0
    var py = 0.0; var ph = 0.0

    // ---- position for drawing, blended between ticks (filled in by the game loop)
    var rx = 0.0; var rz = 0.0
    var ry = 0.0; var rh = 0.0

    // ---- life and wake
    var alive = true
    /** True while leaving a wake. */
    var emitting = true
    /** Where the wake's newest segment ends (the live piece runs from here to the cycle). */
    var lpx = 0.0; var lpz = 0.0; var lpy = 0.0
    /** The wake, oldest first. */
    val segs = ArrayDeque<Seg>()
    /** Number for the next wake segment. */
    var segN = 0
    /** Where the solid part of the wake starts, as [wakeAt] gives it. Kept up to date on the host. */
    var wakeStart = 0.0

    /**
     * The place on the wake [back] metres behind ([x], [z]), the cycle's middle, going back along the
     * path it rode: a segment's number plus how far along that segment it is (0 to 1). The piece still
     * being laid counts as segment [segN].
     *
     * Wakes are laid from the middle of the cycle, so its path stays exact through sharp turns, but they
     * only show and count from the back tyre. What's in between is the cycle itself.
     */
    fun wakeAt(back: Double, x: Double, z: Double): Double {
        if (!emitting) return segN.toDouble()
        var left = back
        val live = hypot(x - lpx, z - lpz)
        if (stillOnNewest(x, z)) left += live
        else {
            if (left < live) return segN + 1 - left / live
            left -= live
        }
        var n = segN; var ex = lpx; var ez = lpz
        for (i in segs.indices.reversed()) {
            val s = segs[i]
            if (hypot(s.bx - ex, s.bz - ez) > 0.5) break   // an older wake, from before a respawn
            val len = hypot(s.bx - s.ax, s.bz - s.az)
            if (left < len) return s.n + 1 - left / len
            left -= len; n = s.n
            ex = s.ax; ez = s.az
        }
        return n.toDouble()
    }

    /**
     * True if ([x], [z]) hasn't reached the end of the newest wake segment. Segments are laid at the end of a tick, but
     * the cycle is drawn between ticks, so for a frame or two it's drawn a little way back along the one just laid.
     */
    private fun stillOnNewest(x: Double, z: Double): Boolean {
        val s = segs.lastOrNull() ?: return false
        val dx = s.bx - s.ax; val dz = s.bz - s.az
        val rx = x - lpx; val rz = z - lpz
        val along = rx * dx + rz * dz
        return along < 0 && abs(rx * dz - rz * dx) < -along * 0.3
    }

    /** How high the wake's foot is at [place], as [wakeAt] gives it. */
    fun wakeY(place: Double): Double {
        val n = place.toInt(); val f = place - n
        val s = if (n < segN) segs.getOrNull(n - (segs.firstOrNull()?.n ?: 0)) else null
        return if (s != null) s.ay + (s.by - s.ay) * f else if (n == segN) lpy + (ry - lpy) * f else ry
    }
    /** Total wake length in metres. */
    var trailTotal = 0.0
    /** True while a shattered rider's wake is fading away. */
    var dissolve = false

    // ---- power-ups and protection
    var shield = false
    /** Seconds left passing through walls (Phase, or the moment after a plate breaks). */
    var phaseT = 0.0
    /** Counts down after glancing off something, so sliding along a wall doesn't flood the effects. */
    var glanceT = 0.0
    /**
     * The glancing arc in progress: 0 none, 1 curving in to meet a wall alongside (its body is
     * touching it), 2 curving out after bouncing off. See the glancing notes in Game.kt.
     */
    var arc = 0
    /** The heading the arc is turning towards, in radians. */
    var arcTo = 0.0
    /** The wall being glanced: its normal (pointing back at the cycle) and who it belongs to. */
    var arcNx = 0.0; var arcNz = 0.0; var arcBy = "wall"
    /** How hard the glance is, 0..1 (how directly the cycle was heading into the wall when the arc began). */
    var arcInto = 0.0
    /** Seconds the arc has run; it gives up after a second and a half, whatever happens. */
    var arcT = 0.0
    /** The radius of the arc, in metres. */
    var arcR = 5.0
    /**
     * Knockback still to come (m/s): a glance's knock is fed into [kx]/[kz] over about a tenth of
     * a second rather than all at once, so the cycle curves away instead of jinking.
     */
    var pushX = 0.0; var pushZ = 0.0
    /** Seconds left of a Surge burst or a boost pad. */
    var surgeT = 0.0
    /** Races: how deep in another rider's slipstream this cycle is, 0 (none) to 1 (right in it). */
    var draft = 0.0
    /** Seconds left of Long Wake. */
    var longT = 0.0
    /** Seconds of protection after respawning. */
    var invulnT = 0.0
    /** The held pickup, if any. */
    var item: String? = null

    // ---- score
    var roundWins = 0
    var kills = 0
    var survived = 0
    var deaths = 0

    // ---- race progress
    /** The nearest track station. */
    var si = 0
    var lap = 0
    /** Distance round the current lap. */
    var dist = 0.0
    /** True once past half way round, so crossing the line counts as a lap. */
    var half = false
    var finished = false
    var finishT = 0.0
    var place = 0
    /** Seconds until respawning (races and deathmatch). */
    var respawnT = 0.0

    // ---- controls
    val input = Input()
    /** Counter values already acted on (see [Input]). */
    var lastJump = 0; var lastItem = 0
    var lastSnapL = 0; var lastSnapR = 0
    val ai = BotState(0.0)

    // ------------------------------------------------------------------ small moves the rules are made of

    /** Notes where the cycle is as a tick begins, before it moves. */
    fun startTick() {
        px = x; pz = z; py = y; ph = h
    }

    /** Puts the cycle back where it was when the tick began (its height is left to the caller). */
    fun undoMove() { x = px; z = pz }

    /** Starts its wake afresh from here, so none stretches back to where it last was. */
    fun startWakeHere() { lpx = x; lpz = z; lpy = y }

    /** Sets where it's drawn. */
    fun drawAt(x: Double, z: Double, y: Double, h: Double) {
        rx = x; rz = z; ry = y; rh = h
    }

    /** On the ground at [speed], with nothing left of any jump or knock. */
    fun settle(speed: Double) {
        v = speed
        kx = 0.0; kz = 0.0
        air = false; vy = 0.0; jumpT = 0.0
    }

    /** Leaves the ground, going up at [up] m/s. */
    fun takeOff(up: Double) { vy = up; air = true; airT = 0.0 }

    /**
     * Starts turning to heading [to] along an arc of radius [r], off a wall with normal ([nx], [nz])
     * belonging to [by]. [kind] and [into] are as for [arc] and [arcInto].
     */
    fun startArc(kind: Int, to: Double, nx: Double, nz: Double, by: String, into: Double, r: Double) {
        arc = kind; arcTo = to; arcR = r
        arcNx = nx; arcNz = nz; arcBy = by
        arcInto = into; arcT = 0.0
    }

    /** Forgets any glance or knock in progress. */
    fun stopArc() { arc = 0; pushX = 0.0; pushZ = 0.0 }

    /** Counts every press so far as dealt with, so a button pressed before now does nothing. */
    fun ignorePresses() {
        lastJump = input.jump; lastItem = input.item
        lastSnapL = input.snapL; lastSnapR = input.snapR
    }

    /** Takes the oldest segment off its wake, and returns its length. */
    fun dropOldest(): Double {
        val s = segs.removeFirst()
        s.dead = true
        trailTotal -= s.len
        return s.len
    }
}
