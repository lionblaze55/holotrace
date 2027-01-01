/*
 * Training: a ride on an open deck that teaches one move at a time. Each lesson puts what it needs
 * in front of the player (a wall to jump, a pickup, another rider) and is over when they've done the
 * move, so nothing is ever just read.
 *
 * This is the part that runs in the match. What the lessons say is in ui/TrainingViews.kt, as the
 * words depend on the controls.
 *
 * To add a lesson: add it to [Lesson], say what counts as doing it in [Training.watch] and write its
 * words in TrainingViews.kt.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.core.sim.pointInPoly
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** The lessons, in order. [act] is the control to point out on screen, if the lesson is about one. */
enum class Lesson(val act: Act?) {
    STEER(Act.LEFT), SLOW(Act.SLOW), SHARP(Act.SHARP_RIGHT), BOOST(Act.BOOST), JUMP(Act.JUMP), GLANCE(null), PICKUP(null), ITEM(Act.ITEM), RIVAL(null)
}

/** Runs [lessons] in [g], a match made with [config]. The game loop calls [tick] after each of its ticks. */
class Training(private val g: Game, private val lessons: List<Lesson> = Lesson.entries) {
    private val me = g.cycles[0]
    /** The other rider: its wake makes the walls to practise on, and it rides in the last lesson. */
    private val other = g.cycles[1]

    /** Which lesson is on, counting from 0. */
    var index = 0; private set
    val count get() = lessons.size
    /** The lesson that's on, or null when they're all done. */
    val lesson: Lesson? get() = lessons.getOrNull(index)
    /** How much of the lesson is done, 0 to 1. */
    var progress = 0.0; private set
    /** Now is the moment to do it. */
    var now = false; private set

    /** Seconds until the next lesson, once this one is done. */
    private var rest = 0.0
    private var left = 0.0
    private var right = 0.0
    private var wall: Wall? = null
    /** How far from the middle [guide] lets the player go. */
    private val safe = g.arena!!.radius * 0.7
    /** What the lesson needs doesn't fit on the deck ahead of the player. */
    private var noRoom = false

    init { g.trailLen = SHORT_WAKE; g.sendOut(other) }

    /** Moves the lesson on after a tick of [dt] seconds in which [events] happened. True if that finished it. */
    fun tick(events: List<GameEvent>, dt: Double): Boolean {
        val l = lesson ?: return false
        if (g.phase != Phase.PLAY) return false
        if (l != Lesson.RIVAL) guide(dt)
        if (rest > 0) { rest -= dt; if (rest <= 0) next(); return false }
        now = false; noRoom = false
        watch(l, events, dt)
        if (progress < 1 - 1e-6) return false
        finish()
        return true
    }

    /** Goes straight to the next lesson. */
    fun skip() { if (lesson != null) { finish(); next() } }

    private fun finish() {
        progress = 1.0; now = false; noRoom = false
        rest = REST
        wall = null
        g.pickups.clear(); g.sendOut(other)
    }

    private fun next() {
        index++
        progress = 0.0; rest = 0.0
        if (lesson == Lesson.RIVAL) { g.trailLen = FIGHT_WAKE; g.sendIn(other) }
    }

    /** What counts as doing lesson [l]. */
    private fun watch(l: Lesson, events: List<GameEvent>, dt: Double) {
        when (l) {
            // a quarter turn each way
            Lesson.STEER -> {
                val d = wrapAng(me.h - me.ph)
                if (me.alive && abs(d) < 0.2) { if (d < 0) left -= d else right += d }   // more than that is a sharp turn
                progress = (min(1.0, left / (PI / 2)) + min(1.0, right / (PI / 2))) / 2
            }
            Lesson.SLOW -> if (me.alive && (me.input.brake || me.input.thr < 0) && me.v < me.stats.vmax * 0.65) progress += dt / 0.8
            Lesson.SHARP -> progress += events.count { it is GameEvent.Snap && it.id == me.id } / 3.0
            Lesson.BOOST -> if (me.alive && me.boosting) progress += dt
            Lesson.JUMP -> {
                val w = standing { wallAhead(70.0, PI / 2, 22.0) } ?: return
                if (w.crossed()) { progress = 1.0; return }
                // the jump clears the wall if it starts between about 0.1 and 0.7 seconds before it
                now = me.alive && !me.air && w.secondsTo() in 0.1..0.6
            }
            Lesson.GLANCE -> {
                // riding straight on clips it at ten degrees, shallow enough for any cycle at any speed
                standing { wallAhead(110.0, GLANCE_ANGLE, 60.0) }
                if (events.any { it is GameEvent.Glance && it.id == me.id }) progress = 1.0
            }
            Lesson.PICKUP -> {
                if (events.any { it is GameEvent.PickupTaken && it.by == me.id }) progress = 1.0
                else if (me.alive && g.pickups.none { ahead(it.x, it.z) }) { g.pickups.clear(); placePickups() }
            }
            Lesson.ITEM -> {
                if (events.any { it is GameEvent.UseItem && it.id == me.id }) progress = 1.0
                else if (me.alive && me.item == null) me.item = ITEM   // lost by shattering
            }
            Lesson.RIVAL -> {
                if (events.any { it is GameEvent.Shatter && it.id == other.id && it.killer == me.id }) progress = 1.0
                other.v = min(other.v, other.stats.vmax * RIVAL_SPEED)   // slow enough to catch and cut off
            }
        }
    }

    /**
     * Turns the player back before the edge, so there's time to read and nobody falls off while they do,
     * and round to open deck when the lesson's wall or pickups don't fit ahead.
     */
    private fun guide(dt: Double) {
        if (!me.alive) return
        val inward = sign(wrapAng(atan2(-me.z, -me.x) - me.h))
        if (leaving()) me.h = wrapAng(me.h + inward * GUIDE_TURN * dt)
        else if (noRoom) me.h = wrapAng(me.h + GUIDE_TURN * dt)
    }

    /** True if the player is out near the edge and not yet heading well back in. */
    private fun leaving(): Boolean {
        val out = hypot(me.x, me.z)
        return out > safe && me.x * cos(me.h) + me.z * sin(me.h) > -0.5 * out
    }

    // ------------------------------------------------------------------ things on the deck

    /** A wall with its middle at ([x], [z]), running along direction ([dx], [dz]) for [half] metres each way. */
    private inner class Wall(val x: Double, val z: Double, val dx: Double, val dz: Double, val half: Double) {
        private fun along(px: Double, pz: Double) = (px - x) * dx + (pz - z) * dz
        private fun side(px: Double, pz: Double) = (px - x) * dz - (pz - z) * dx
        /** The player jumped over it in the last tick. */
        fun crossed() = me.alive && me.air && side(me.px, me.pz) * side(me.x, me.z) <= 0 && abs(along(me.x, me.z)) < half
        /** Seconds until the player reaches it going straight on, or a negative number if they won't. */
        fun secondsTo(): Double {
            val closing = -(cos(me.h) * dz - sin(me.h) * dx) * me.v
            val t = side(me.x, me.z) / closing
            return if (t > 0 && abs(along(me.x + cos(me.h) * me.v * t, me.z + sin(me.h) * me.v * t)) < half) t else -1.0
        }
    }

    /** The wall that's up, moved ahead of the player with [make] when they've gone past it or turned away. */
    private fun standing(make: () -> Wall?): Wall? {
        val up = wall?.takeIf { w -> !me.alive || ahead(w.x, w.z) || hypot(w.x - me.x, w.z - me.z) < w.half + 15 }
        // (just after a respawn nothing can hurt you, so a wall would teach the wrong thing)
        if (up == null && me.alive && me.invulnT <= 0) {
            wall = make()
            wall?.let { g.standWall(other, it.x - it.dx * it.half, it.z - it.dz * it.half, it.x + it.dx * it.half, it.z + it.dz * it.half) }
        } else wall = up
        return wall
    }

    /** A wall [far] metres in front of the player, at [angle] to the way they're going, if the deck is open there. */
    private fun wallAhead(far: Double, angle: Double, half: Double): Wall? {
        val x = me.x + cos(me.h) * far; val z = me.z + sin(me.h) * far
        val dx = cos(me.h + angle); val dz = sin(me.h + angle)
        val open = clearAhead(far) && onDeck(x + dx * half, z + dz * half) && onDeck(x - dx * half, z - dz * half)
        noRoom = !open
        return if (open) Wall(x, z, dx, dz, half) else null
    }

    /** A row of three across the player's way, so being a little off line still gets one. */
    private fun placePickups() {
        noRoom = !clearAhead(70.0)
        if (noRoom) return
        for (k in -1..1) g.placePickup(ITEM, me.x + cos(me.h) * 70 - sin(me.h) * 7 * k, me.z + sin(me.h) * 70 + cos(me.h) * 7 * k)
    }

    /** True if ([x], [z]) is still somewhere in front of the player and not far off. */
    private fun ahead(x: Double, z: Double): Boolean {
        val dx = x - me.x; val dz = z - me.z; val d = hypot(dx, dz)
        return d < 150 && dx * cos(me.h) + dz * sin(me.h) > d * 0.5
    }

    private fun onDeck(x: Double, z: Double) = pointInPoly(x, z, g.arena!!.boundary, 0.93)

    /** True if the player gets [far] metres on before [guide] turns them, with no launch pad in the way. */
    private fun clearAhead(far: Double): Boolean {
        fun x(d: Double) = me.x + cos(me.h) * d
        fun z(d: Double) = me.z + sin(me.h) * d
        return !leaving() && hypot(x(far), z(far)) < safe && (1..(far / 5).toInt()).all { i -> g.arena!!.pads.none { hypot(it.x - x(i * 5.0), it.z - z(i * 5.0)) < it.r + 4 } }
    }

    companion object {
        /** The pickup it teaches with. */
        private const val ITEM = "surge"
        /** How long "done" shows before the next lesson, in seconds. */
        private const val REST = 1.6
        private const val RIVAL_SPEED = 0.5
        /** How fast [guide] turns the player, in radians a second. */
        private const val GUIDE_TURN = 1.8
        private const val GLANCE_ANGLE = 10 * PI / 180
        /** Wakes are short while learning, so a full circle doesn't end in your own, and longer for the fight. */
        private const val SHORT_WAKE = 60.0
        private const val FIGHT_WAKE = 120.0

        /** The match training runs in: [player] and one slow rider on the widest, flattest deck, with no clock to beat. */
        fun config(player: PlayerSlot): MatchConfig {
            val colour = if (player.design.trail == "flare") "arc" else "flare"   // never the player's own
            val trainer = PlayerSlot("trainer", "Trainer", Design.DEFAULT.with("trail", colour), isBot = true, skill = 0.1, aggr = 0.2)
            return MatchConfig(
                Mode.ARENA, "basin", listOf(player, trainer),
                pickups = false, dm = true, timeLimit = 1e9, introSeconds = MatchConfig.REZ_SECONDS,
            )
        }
    }
}
