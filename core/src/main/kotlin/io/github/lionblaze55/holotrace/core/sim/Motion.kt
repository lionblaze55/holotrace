/*
 * How a cycle moves in one tick: steering, speed, snap turns, jumps and gravity.
 *
 * The host's simulation and a joined rider's prediction of their own cycle both use this, so
 * the cycle you steer on your phone behaves exactly like the one the host simulates.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.data.Stats

import io.github.lionblaze55.holotrace.core.util.clamp
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Physics constants, in metres and seconds. */
object Physics {
    /** The simulation runs at a fixed 60 ticks a second. */
    const val TICK = 1.0 / 60
    /** Gravity. */
    const val GRAV = 30.0
    /** Upward speed of a jump (about 2.6 m high). */
    const val JUMP_V = 12.5
    /** Upward speed from an arena launch pad: about 11 m up, high enough to reach the tallest decks. */
    const val PAD_V = 26.0
    /** Upward speed from a race ramp, enough to clear a gap at speed. */
    const val RAMP_V = 19.7
    /** The tallest step a cycle rides up without crashing (arena decks). */
    const val STEP_UP = 0.6
    /**
     * The steepest ground a cycle rides up, rise over run (45°). A rise only counts as a wall if it's taller
     * than [STEP_UP] and steeper than this too. Without it a fast cycle climbs more than [STEP_UP] in a single
     * tick on the steep face of a jump, and that was taken for hitting a ledge.
     */
    const val CLIMB = 1.0
    /** The most upward speed a ramp's banked side gives you, m/s: about 8 m up. */
    const val BANK_VY = 22.0
    /** The least forward speed you keep going up a banked side, m/s. */
    const val BANK_KEEP = 8.0
    /** A new wake segment is laid every this many metres. */
    const val SEG_LEN = 1.6
    /**
     * How high above a wake's foot your wheels must be to pass over it. In the air, only the wheels need
     * lifting over; riding, it's the wall itself. It doesn't depend on how tall the wake is drawn.
     */
    private const val WAKE_TOP = 1.4
    private const val WAKE_TOP_AIR = 0.9
    /** How many of its newest wake segments a cycle can't run into: they're right behind it. */
    const val OWN_WAKE_FREE = 3

    /** True if a wake whose foot is at height [wakeY] stops a cycle at height [y], in the [air] or not. The one rule for the host, riders who joined and bots. */
    fun wakeBlocks(y: Double, wakeY: Double, air: Boolean): Boolean {
        val d = y - wakeY
        return d > -WAKE_TOP && d < (if (air) WAKE_TOP_AIR else WAKE_TOP)
    }

    /**
     * The steepest angle (radians, 0 = riding alongside) at which a cycle glances off a wall or
     * wake instead of shattering, for speed [f] as a fraction of its top speed and its [armor]
     * (1 to 10, 5 is average). The faster you go the shallower it has to be, and boosting past top
     * speed leaves less room still. Armor scales it both ways: a heavy cycle can take a wall at a
     * more direct angle, and keeps that leniency to higher speeds; a light one has to be gentler.
     * Never more than [GLANCE_MAX_DEG]. Tune the feel with GLANCE_DEG and the armor numbers.
     */
    fun glanceLimit(f: Double, armor: Int = 5): Double {
        val a = (armor.coerceIn(0, 10) - 5).toDouble()
        // heavier: the speed counts for less, and the angle allowed is wider
        val fe = f * (1 - a * GLANCE_ARMOR_SPEED)
        val deg = curve(fe) * (1 + a * GLANCE_ARMOR_ANGLE)
        return Math.toRadians(deg.coerceAtMost(GLANCE_MAX_DEG))
    }

    /**
     * How fast a cycle with [st] turns at full lock at speed [v], in radians per second: quickest
     * at low speed, and measured against the middle top speed, so going faster than the field
     * means wider turns. The same in arenas and races.
     */
    fun turnRate(st: Stats, v: Double): Double = st.turn * (1.15 - 0.35 * min(1.3, v / st.ref))

    /**
     * The fastest a cycle with [st] can take a bend of curvature [curv] (radians per metre)
     * without a snap turn: where its turn rate divided by its speed just matches the bend.
     */
    fun cornerSpeed(st: Stats, curv: Double): Double = 1.15 * st.turn / (maxOf(abs(curv), 1e-4) + 0.35 * st.turn / st.ref)

    /** Races: how high your wheels must be over a low blockade to clear it. */
    const val LOW_CLEAR = 1.2

    /** Races: a tall blockade's height, above anything a jump or a ramp reaches. */
    const val TALL_CLEAR = 7.0

    /** How much faster a cycle right in another's slipstream goes. */
    const val SLIP = 0.12

    /** How far behind another rider a slipstream reaches, in metres. */
    const val SLIP_RANGE = 30.0

    /**
     * Where a slipstream is strongest, in metres behind the rider: just past the end of a race
     * wake at its usual length (6 m; see Game.trailLen), so you can sit right on someone's tail.
     */
    const val SLIP_NEAR = 8.0

    /**
     * How deep [c] is in the slipstream of any of [all]: 1 just behind another rider's wake, falling to 0
     * at [SLIP_RANGE] metres back or 4.5 metres to the side. Nothing in the air or across levels.
     * The simulation uses it for speed and the renderer for the slipstream bubble.
     */
    fun slipDepth(c: Cycle, all: List<Cycle>): Double {
        if (!c.alive || c.air) return 0.0
        val fx = kotlin.math.cos(c.h); val fz = kotlin.math.sin(c.h)
        var d = 0.0
        for (o in all) {
            if (o === c || !o.alive || abs(o.y - c.y) > 3) continue
            val dx = o.x - c.x; val dz = o.z - c.z
            val ahead = dx * fx + dz * fz; val side = abs(dx * fz - dz * fx)
            if (ahead < SLIP_NEAR || ahead > SLIP_RANGE || side > 4.5) continue
            d = maxOf(d, 1 - (ahead - SLIP_NEAR) / (SLIP_RANGE - SLIP_NEAR))
        }
        return d
    }


    /** The angle in degrees for speed [f] at average armor, read off GLANCE_DEG. */
    private fun curve(f: Double): Double {
        val k = GLANCE_DEG
        if (f <= k[0].first) return k[0].second
        for (i in 1 until k.size) if (f <= k[i].first) {
            val (f0, d0) = k[i - 1]; val (f1, d1) = k[i]
            return d0 + (d1 - d0) * (f - f0) / (f1 - f0)
        }
        return k.last().second
    }

    /** How much each point of armor above 5 discounts speed in [glanceLimit] (and below 5 adds to it). */
    private const val GLANCE_ARMOR_SPEED = 0.05
    /** How much each point of armor above 5 widens the angle in [glanceLimit] (and below 5 narrows it). */
    private const val GLANCE_ARMOR_ANGLE = 0.05
    /** In a head-on ram, how much harder (weight times speed) one side must hit to ride through it; closer than this and both shatter. */
    const val RAM_EDGE = 1.15
    /**
     * How hard a cycle must drive its nose into another's side to shatter it, as a share of the match's
     * middle top speed ([Stats.ref]) between two of the same weight. 0.7 is about 45 degrees flat out.
     */
    const val SIDE_RAM = 0.7
    /** Half a cycle's width in metres, for cycles touching each other. */
    const val BODY_HALF_WIDTH = 0.55
    /** How much of the difference in speed along each other's sides two cycles that bump share out. */
    const val BUMP_DRAG = 0.4
    /** The most a bump from another cycle turns you, in radians (40 degrees). */
    val BUMP_TURN = Math.toRadians(40.0)

    /** The widest glancing angle anything gets, in degrees. */
    const val GLANCE_MAX_DEG = 70.0

    /** (speed as a fraction of top speed, steepest glancing angle in degrees), slowest first. */
    private val GLANCE_DEG = listOf(0.3 to 60.0, 0.55 to 48.0, 0.8 to 33.0, 1.0 to 22.0, 1.35 to 12.0)

    /** How much of a glancing cycle's speed into a wall comes back out of it (0 none, 1 all). */
    const val GLANCE_RESTITUTION = 0.5
    /** Friction against the wall in a glance: speed lost along it per unit of speed into and out of it. */
    const val GLANCE_FRICTION = 0.25
    /** How far from a wall a cycle's centre is when its body first touches, in metres. */
    const val GLANCE_SKIN = 0.9
}

/** What [stepMotion] needs from the match it runs in (the host's [Game]); prediction passes null. */
interface MotionHost {
    /** Seconds since the round's countdown ended. */
    val roundT: Double
    /** Lays a wake segment from the cycle's last segment end to (x, z, y). */
    fun pushSeg(c: Cycle, x: Double, z: Double, y: Double)
    /** Queues an event. */
    fun emit(e: GameEvent)
    /** Uses the cycle's held pickup. */
    fun useItem(c: Cycle)
}

/**
 * Rode, or came down, into a ramp's steep sloping side, [slope] steep the way it's going: like a
 * quarter-pipe it throws the cycle up at that angle. The steeper the bank and the more square-on
 * the hit, the more of its speed goes upward and the less stays forward. [g] is the height it leaves
 * from: the ground there, or the deck at the top when it came up the side of a ramp (Arena.bankSlope).
 */
internal fun bankLaunch(c: Cycle, g: Double, slope: Double, host: MotionHost?, quiet: Boolean = false) {
    val th = atan(slope)
    c.y = g; c.gvy = 0.0
    c.takeOff(maxOf(c.vy, min(c.v * sin(th), Physics.BANK_VY)))
    c.v = maxOf(c.v * cos(th), Physics.BANK_KEEP)
    if (!quiet) host?.emit(GameEvent.Jump(c.id))
}

/**
 * Bridges, for a cycle that has just moved from ([fromX], [fromZ]) at height [fromY]. Jumping up into
 * one from underneath, your head meets it and you drop back. Coming up the sloping side of the ramp that
 * leads onto it, the bank throws you up onto the bridge. Anything else that puts a cycle inside a bridge
 * is riding or flying into its side, like any raised deck (see ledgeHit): that returns true.
 */
internal fun bridgeHit(c: Cycle, arena: Arena, fromX: Double, fromZ: Double, fromY: Double, host: MotionHost?): Boolean {
    val d = arena.slabAt(c.x, c.z, c.y) ?: return false
    if (d.covers(fromX, fromZ)) {
        if (fromY < d.bottom) { c.y = d.bottom - Arena.CLEAR; if (c.vy > 0) c.vy = 0.0 }
        return false
    }
    val s = arena.bankSlope(c.x, c.z, c.y, c.h)
    if (s > 0.3) { bankLaunch(c, d.h, s, host); return false }
    return true
}

/**
 * Moves [c] forward by [dt] seconds following its [Cycle.input].
 *
 * Speed works like the Battle Grids model the game is built around: a modest cruising speed, a
 * brake that drops it further, and an accelerate button that takes you to top speed. While the
 * capacitor has charge, accelerating also kicks you past top speed; it recharges whenever you are
 * off the button. The analog throttle covers the same range without the kick: 0 is cruising
 * speed, +1 top speed, -1 brake speed.
 *
 * @param race true on race tracks: the road carries you up and down its hills, and slipstreams
 *   pull. Speed, boost, acceleration and turning are exactly as in the arena.
 * @param host the match, for wake segments, events and items; null when predicting.
 * @param bank in arenas, how steep a ramp's side is under the cycle the way it's heading (NaN when
 *   it isn't on one).
 * @param ground the floor height under the cycle.
 */
fun stepMotion(c: Cycle, dt: Double, race: Boolean, host: MotionHost?, bank: ((Cycle) -> Double)? = null, ground: (Cycle) -> Double) {
    val inp = c.input
    val fromX = c.x; val fromZ = c.z
    c.steer += (clamp(inp.steer, -1.0, 1.0) - c.steer) * min(1.0, dt * 11)
    snapTurn(c, race, host)
    turn(c, dt)
    setSpeed(c, dt, race)
    // knocks fade away
    val left = exp(-4.5 * dt)
    c.kx *= left; c.kz *= left
    c.x += (cos(c.h) * c.v + c.kx) * dt
    c.z += (sin(c.h) * c.v + c.kz) * dt

    // no cooldown on jumps: you can go again as soon as the wheels touch down
    if (inp.jump > c.lastJump && !c.air) {
        c.takeOff(Physics.JUMP_V + maxOf(0.0, c.gvy))
        host?.emit(GameEvent.Jump(c.id))
    }
    c.lastJump = inp.jump
    if (inp.item > c.lastItem) host?.useItem(c)
    c.lastItem = inp.item

    val g = ground(c)
    c.gy = g
    if (c.air) fly(c, g, dt, race, host, bank) else rollOver(c, g, hypot(c.x - fromX, c.z - fromZ), dt, race, host, bank)

    c.jumpT = if (c.air) 1.0 else 0.0
    if (c.phaseT > 0) c.phaseT -= dt
    if (c.invulnT > 0) c.invulnT -= dt
    if (c.longT > 0) c.longT -= dt
}

/** Snap turn: an instant quarter turn that leaves a square corner in the wake. */
private fun snapTurn(c: Cycle, race: Boolean, host: MotionHost?) {
    val inp = c.input
    val quarters = (if (inp.snapR > c.lastSnapR) 1 else 0) - (if (inp.snapL > c.lastSnapL) 1 else 0)
    c.lastSnapL = inp.snapL; c.lastSnapR = inp.snapR
    if (quarters == 0) return
    if (host != null && c.emitting && !(race && host.roundT < 4)) host.pushSeg(c, c.x, c.z, c.y)
    c.h = wrapAng(c.h + quarters * PI / 2)
    c.steer = 0.0
    c.v *= 1 - c.stats.snapLoss
    host?.emit(GameEvent.Snap(c.id))
}

/** Turning is quickest at low speed. Braking tightens it, and in the air you barely turn. */
private fun turn(c: Cycle, dt: Double) {
    var rate = Physics.turnRate(c.stats, c.v)
    if (c.input.brake) rate *= 1.35
    c.h = wrapAng(c.h + c.steer * rate * (if (c.air) 0.35 else 1.0) * dt)
}

/** Brings the speed towards what the throttle, boost and brake ask for, and drains or refills the boost charge. */
private fun setSpeed(c: Cycle, dt: Double, race: Boolean) {
    val st = c.stats; val inp = c.input
    val cruise = 0.6
    val slow = 0.36
    val thr = clamp(inp.thr, -1.0, 1.0)
    var target = st.vmax * (if (thr >= 0) cruise + (1 - cruise) * thr else cruise + (cruise - slow) * thr)
    c.boosting = false
    if (inp.brake && !c.air) target = st.vmax * slow
    else if (inp.boost) {
        c.boosting = c.boost > 0
        target = if (c.boosting) st.vmax * 1.12 else st.vmax
        if (c.boosting) c.boost -= 34 * dt
    }
    if (!inp.boost || inp.brake) c.boost = min(st.boostCap, c.boost + 9 * st.boostRefill * dt)
    if (c.surgeT > 0) { target *= 1.18; c.surgeT -= dt }
    // a slipstream pulls you along (races only; see Game.slipstreams)
    if (race && c.draft > 0) target *= 1 + Physics.SLIP * c.draft
    target *= 1 - st.cornerLoss * abs(c.steer) * min(1.3, c.v / st.vmax)
    if (c.air) return
    val acc = if (target <= c.v) st.accel * 1.5 else st.accel
    c.v += clamp(target - c.v, -acc * dt, acc * dt)
}

/** In the air over ground at height [g]: falls, and lands or rides on up when it meets the ground. */
private fun fly(c: Cycle, g: Double, dt: Double, race: Boolean, host: MotionHost?, bank: ((Cycle) -> Double)?) {
    c.vy -= Physics.GRAV * dt
    c.y += c.vy * dt
    c.airT += dt
    if (c.y > g) return
    val slope = bank?.invoke(c) ?: Double.NaN
    when {
        // flying into a ramp's banked side, or still going up one, carries you on up it; coming
        // down onto one, you land on it
        slope > 0.3 && (c.vy > 0 || g - c.y > 0.95) -> bankLaunch(c, g, slope, host, quiet = c.airT < 0.3)
        // still going up (off the top of a bank, say): the ground lifts you and you fly on
        !race && c.vy > 0 && g - c.y < 0.95 -> c.y = g
        else -> {
            if (slope.isNaN() && g - c.y > (if (race) 2.2 else 0.95)) c.ledge = true
            c.y = g
            c.air = false; c.vy = 0.0; c.gvy = 0.0
            if (c.airT > 0.2) host?.emit(GameEvent.Land(c.id))
        }
    }
}

/**
 * On the ground, having come [moved] metres this tick to where it's [g] high: follows it, falls off
 * ledges, and crashes into anything too tall to climb.
 */
private fun rollOver(c: Cycle, g: Double, moved: Double, dt: Double, race: Boolean, host: MotionHost?, bank: ((Cycle) -> Double)?) {
    val up = g - c.y
    if (race) {
        if (up < -0.35) c.takeOff(0.0) else c.y = g
        return
    }
    if (up > Physics.STEP_UP) {
        val slope = bank?.invoke(c) ?: Double.NaN
        if (slope > 0.3) { bankLaunch(c, g, slope, host); return }
        // too tall to step up, and too steep to be a slope
        if (up > Physics.CLIMB * moved) { c.ledge = true; return }
    }
    // The bike keeps the upward speed the ground was giving it: if the ground falls away faster than
    // the bike would fall (over a crest, off the top of a ramp or the diamond's edge), it flies.
    // Otherwise it follows the ground.
    val falling = c.y + c.gvy * dt - 0.5 * Physics.GRAV * dt * dt
    if (up < -0.35 || g < falling - 0.02) {
        c.takeOff(maxOf(0.0, c.gvy))
        c.gvy = 0.0
    } else {
        c.gvy = (up / dt).coerceIn(-20.0, 20.0)
        c.y = g
    }
}
