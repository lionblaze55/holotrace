/*
 * The match: the authoritative simulation of an arena round, a deathmatch or a race.
 *
 * In a single-player game it runs on the phone. In multiplayer it runs on the host's phone only;
 * everyone else receives snapshots of it (see net/). It steps at a fixed 60 ticks a second and
 * queues events (sim/Events.kt) for the game loop to drain.
 *
 * A match goes through these phases:
 *   INTRO      slow aerial shots of the map, then the camera settles behind your cycle
 *              (first round only; skippable in single player).
 *   COUNTDOWN  3, 2, 1. Cycles wait on their marks.
 *   PLAY       racing. Arena rounds end when one rider (or team) is left; deathmatch when the
 *              time runs out; races when everyone has finished, or 30 s after the winner.
 *   ROUND_END  arena only: a few seconds to show who won the round, then the next countdown.
 *   MATCH_END  results. Cycles coast to a stop.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.util.Rng
import io.github.lionblaze55.holotrace.core.util.TAU
import io.github.lionblaze55.holotrace.core.util.clamp
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Arena (rounds and deathmatch) or race. */
enum class Mode { ARENA, RACE }

/** Where a match is up to (see the file comment). */
enum class Phase { INTRO, COUNTDOWN, PLAY, ROUND_END, MATCH_END }

/**
 * How a match is set up.
 * @property map an arena id for [Mode.ARENA], a track id for [Mode.RACE].
 * @property seed for the random numbers that place pickups and respawns.
 * @property trail a preset wake length id (data/Cycles.kt TRAIL_LENGTHS).
 * @property trailLen a custom arena wake length in metres; overrides [trail]. Races use a fiftieth of it, 4 to 16 m.
 * @property laps race laps; 0 uses the track's default.
 * @property speedMul the speed class multiplier.
 * @property target arena: rounds needed to win the match.
 * @property teams a team match: riders' [PlayerSlot.team] is 1 (Red) or 2 (Blue) and scores are added up per team.
 * @property dm deathmatch: respawns, and the most shatters when [timeLimit] seconds are up wins.
 * @property introSeconds how long the opening flyover lasts; 0 skips it.
 * @property rivalName shown when a campaign rival wins a round.
 */
data class MatchConfig(
    val mode: Mode,
    val map: String,
    val players: List<PlayerSlot>,
    val seed: Long = 1234,
    val trail: String = "medium",
    val trailLen: Double? = null,
    val laps: Int = 0,
    val pickups: Boolean = true,
    val speedMul: Double = 1.0,
    val target: Int = 3,
    val dm: Boolean = false,
    val teams: Boolean = false,
    val timeLimit: Double = 180.0,
    val maxRounds: Int = 99,
    val introSeconds: Double = INTRO_SECONDS,
    val rivalName: String? = null,
) {
    companion object {
        /**
         * Length of the opening: three aerial shots, the camera swoops down to your spawn point, then
         * the cycles materialise (the last [REZ_SECONDS]). The countdown only starts after that.
         */
        const val INTRO_SECONDS = 10.0
        /** The end of the intro, when every cycle builds itself out of voxels in place. */
        const val REZ_SECONDS = 1.8
    }
}

/** A match in progress. See the file comment. */
class Game(override val cfg: MatchConfig) : MotionHost, SceneState {
    /** The arena, in arena matches. */
    override val arena: Arena? = if (race) null else Arenas.byId(cfg.map)
    /** The track, in races. */
    override val track: Track? = if (race) Track(Tracks.byId(cfg.map)) else null

    /**
     * Wake length in metres. In a race the wake is a short tail, 6 m unless set otherwise: enough
     * to catch a rider who cuts in too close, short enough that the one behind can sit in your
     * slipstream just past its end (Physics.SLIP_NEAR). Training changes it as it goes.
     */
    var trailLen: Double = run {
        val tl = Rules.TRAIL_LENGTHS.firstOrNull { it.id == cfg.trail } ?: Rules.TRAIL_LENGTHS[1]
        val custom = cfg.trailLen
        when {
            !race && custom != null -> custom
            !race -> tl.len
            custom != null -> clamp(custom * 0.02, 4.0, 16.0)
            else -> when (tl.id) { "short" -> 4.0; "long" -> 10.0; "endless" -> 16.0; else -> 6.0 }
        }
    }

    val grid = SegGrid(10.0)
    override val cycles: List<Cycle>
    override val pickups = ArrayList<Pickup>()
    private var pickupId = 1
    private var pickupT = 3.0
    private val rng = Rng(cfg.seed)
    /** Randomness for bot decisions; it doesn't need to match anywhere else. */
    internal val botRng = Random(cfg.seed + 7)
    private val events = ArrayList<GameEvent>()

    /** Seconds since the match began. */
    var t = 0.0; private set
    /** Ticks since the match began. */
    var tick = 0; private set
    override var round = 0; private set
    override var phase = Phase.COUNTDOWN; private set
    /** Seconds left in the current phase (intro, countdown, round end). */
    override var phaseT = 3.0; private set
    override var roundT = 0.0; private set
    /** Arena rounds: the deck edge closes in after 70 s, down to 42% of its size. */
    override var shrink = 1.0; private set
    private val finishOrder = ArrayList<String>()
    private var firstFinishT = 0.0

    init {
        cycles = cfg.players.mapIndexed { i, p ->
            Cycle(p, i, Rules.computeStats(p.design.chassis, cfg.speedMul)).also { it.ai.lane = (botRng.nextDouble() - 0.5) * 0.5 }
        }
        startRound()
        if (cfg.introSeconds > 0) { phase = Phase.INTRO; phaseT = cfg.introSeconds; emit(GameEvent.Intro) }
        else emit(GameEvent.Countdown(3))
    }

    /** The cycle with [id]. */
    fun cycle(id: String?): Cycle? = cycles.firstOrNull { it.id == id }

    override fun emit(e: GameEvent) { events += e }

    /** Everything that happened since the last call. */
    fun drainEvents(): List<GameEvent> {
        if (events.isEmpty()) return emptyList()
        return ArrayList(events).also { events.clear() }
    }

    /**
     * Sets every cycle's drawn position between its last two ticks. [alpha] is how far the clock is
     * into the next tick (0..1); the sim runs at a fixed rate while frames come whenever they can.
     */
    fun interpolate(alpha: Double) {
        val a = clamp(alpha, 0.0, 1.0)
        for (c in cycles) {
            c.rx = c.px + (c.x - c.px) * a; c.ry = c.py + (c.y - c.py) * a; c.rz = c.pz + (c.z - c.pz) * a
            c.rh = c.ph + wrapAng(c.h - c.ph) * a
        }
    }

    /** Ends the intro flyover now (single player, when the player taps). */
    fun skipIntro() { if (phase == Phase.INTRO) phaseT = minOf(phaseT, MatchConfig.REZ_SECONDS) }

    /** The floor height under a cycle. */
    private val ground: (Cycle) -> Double = if (race) { c -> if (c.groundY.isNaN()) c.y else c.groundY } else { c -> arena!!.groundAt(c.x, c.z, c.y) }
    /** In arenas, how steep a ramp's banked side is under a cycle the way it's heading (see stepMotion). */
    private val bank: ((Cycle) -> Double)? = if (race) null else { c -> arena!!.bankSlope(c.x, c.z, c.y, c.h) }

    // ------------------------------------------------------------------ rounds

    /** Resets every cycle to its start position for a new round (or the start of a race). */
    private fun startRound() {
        round++
        phase = Phase.COUNTDOWN; phaseT = 3.0
        roundT = 0.0; shrink = 1.0
        grid.clear()
        pickups.clear(); pickupT = 4.0
        cycles.forEachIndexed { i, c ->
            resetForRound(c)
            if (race) lineUp(c, i) else spreadOut(c, i)
            c.startWakeHere()
            c.startTick()
            c.drawAt(c.x, c.z, c.y, c.h)
        }
        finishOrder.clear(); firstFinishT = 0.0
        if (race && cfg.pickups) spawnRacePickups()
        emit(GameEvent.Round(round))
    }

    private fun resetForRound(c: Cycle) {
        c.alive = true; c.emitting = true
        c.segs.clear(); c.trailTotal = 0.0; c.dissolve = false
        c.settle(0.0)
        c.steer = 0.0; c.y = 0.0
        c.boost = c.stats.boostCap * 0.6
        c.item = null; c.shield = false
        c.phaseT = 0.0; c.surgeT = 0.0; c.longT = 0.0
        c.invulnT = 0.0; c.respawnT = 0.0
        c.ignorePresses()
    }

    /** Arenas: puts cycle number [i] on a circle round the middle, facing along it, clear of the edge, decks and pads. */
    private fun spreadOut(c: Cycle, i: Int) {
        val a = arena!!
        val r = if (a.spawnR > 0) a.spawnR else a.radius * 0.5
        var ang = i.toDouble() / cycles.size * TAU + 0.3
        var x = cos(ang) * r; var z = sin(ang) * r
        // not on or right beside a raised deck (you'd ride straight into its side), not in a pad
        fun clear(x: Double, z: Double) = (-1..1).all { u -> (-1..1).all { w -> a.groundAt(x + u * 8.0, z + w * 8.0) == 0.0 } } &&
            a.pads.none { (it.x - x) * (it.x - x) + (it.z - z) * (it.z - z) < (it.r + 4) * (it.r + 4) }
        var tries = 0
        while (tries < 40 && (!pointInPoly(x, z, a.boundary, 0.9) || a.obstacles.any { it.contains(x, z, 6.0) } || !clear(x, z))) {
            // try a little further round the circle, then further out as well
            ang += 0.07
            val further = r * (if (tries < 20) 1.0 else 1.0 + (tries - 20) * 0.03)
            x = cos(ang) * further; z = sin(ang) * further
            tries++
        }
        c.x = x; c.z = z; c.h = ang + PI / 2
        c.y = a.groundAt(x, z); c.gy = c.y; c.gvy = 0.0
    }

    /** Races: puts cycle number [i] on a two-wide grid behind the start line. */
    private fun lineUp(c: Cycle, i: Int) {
        val tr = track!!
        val row = i / 2; val col = i % 2
        val si = (tr.n - 4 - row * 5) % tr.n
        val s = tr.s[si]
        val lat = (if (col == 1) -1 else 1) * s.hw * 0.4 + (if (row % 2 == 1) 1.5 else -1.5)
        c.x = s.x + s.nx * lat; c.z = s.z + s.nz * lat; c.h = s.h
        c.y = tr.groundAt(si, 0.0, lat); c.groundY = c.y
        c.si = si; c.dist = s.d
        c.lap = -1; c.half = true
        c.finished = false; c.place = 0
    }

    // ------------------------------------------------------------------ the tick

    /** Advances the match by one tick of [dt] seconds (normally [Physics.TICK]). */
    fun step(dt: Double = Physics.TICK) {
        t += dt; tick++
        when (phase) {
            Phase.INTRO -> {
                phaseT -= dt
                holdInputs(dt)
                if (phaseT <= 0) { phase = Phase.COUNTDOWN; phaseT = 3.0; emit(GameEvent.Countdown(3)) }
                return
            }
            Phase.COUNTDOWN -> {
                val before = ceil(phaseT).toInt(); phaseT -= dt; val after = ceil(phaseT).toInt()
                if (after != before && after > 0) emit(GameEvent.Countdown(after))
                holdInputs(dt)
                if (phaseT <= 0) { phase = Phase.PLAY; emit(GameEvent.Go); for (c in cycles) c.v = c.stats.vmax * 0.35 }
                return
            }
            Phase.ROUND_END -> {
                phaseT -= dt; moveAll(dt, coast = true)
                if (phaseT <= 0) {
                    if (cycles.any { it.roundWins >= cfg.target } || round >= cfg.maxRounds) endMatch() else { startRound(); emit(GameEvent.Countdown(3)) }
                }
                return
            }
            Phase.MATCH_END -> { moveAll(dt, coast = true); return }
            Phase.PLAY -> Unit
        }
        roundT += dt
        if (!race && !dm && roundT > 70) shrink = max(0.42, 1 - (roundT - 70) / 60 * 0.58)
        for (c in cycles) if (c.isBot && c.alive) botThink(c, dt)
        moveAll(dt, coast = false)
        updatePickups(dt)
        if (tick % 60 == 0) grid.clean()
        when {
            dm -> {
                val left = cfg.timeLimit - roundT
                for (m in intArrayOf(60, 30, 10)) if (left <= m && left + dt > m) emit(GameEvent.TimeLeft(m))
                if (left <= 0) endMatch()
            }
            !race -> {
                val alive = cycles.filter { it.alive }
                val teams = alive.map { if (it.team != 0) "t${it.team}" else "s${it.id}" }.toSet()
                if (alive.isEmpty() || (teams.size <= 1 && cycles.size > 1)) {
                    var winner: Cycle? = null
                    if (alive.isNotEmpty()) { winner = alive[0]; for (c in alive) { c.roundWins++; c.survived++ } }
                    phase = Phase.ROUND_END; phaseT = 3.2
                    val name = winner?.let { if (alive.size > 1 && it.rival != null && cfg.rivalName != null) cfg.rivalName else it.name }
                    emit(GameEvent.RoundEnd(winner?.id, name))
                }
            }
            else -> {
                val humans = cycles.filter { !it.isBot }
                val allDone = cycles.all { it.finished } || (humans.isNotEmpty() && humans.all { it.finished })
                if (allDone || (firstFinishT > 0 && t - firstFinishT > 30) || roundT > 600) endMatch()
            }
        }
    }

    /** During the intro and countdown, inputs are noted but not acted on, and bots sit still. */
    private fun holdInputs(dt: Double) {
        for (c in cycles) {
            c.ignorePresses()
            if (c.isBot) { c.input.steer = 0.0; c.input.boost = false; c.input.brake = false }
        }
    }

    private fun endMatch() {
        phase = Phase.MATCH_END; phaseT = 0.0
        val st = standings()
        st.forEachIndexed { i, c -> c.place = i + 1 }
        emit(GameEvent.MatchEnd(st.map { it.id }))
    }

    /** Races: [c] moved from station [from] this tick; did it ride into a blockade? */
    private fun crossGates(c: Cycle, from: Int) {
        val tr = track!!; val to = c.si
        val fwd = (to - from + tr.n) % tr.n
        if (fwd == 0 || fwd > tr.n / 2) return
        fun passed(i: Int) = (i - from + tr.n) % tr.n in 1..fwd
        for (b in tr.blocks) if (passed(b.i) && abs(tr.lat(c.x, c.z, b.i) - b.lat) < b.w / 2 + 0.6) gateHit(c, b.i, b.tall)
    }

    /**
     * [c] reached a blockade ([tall] for one too high to jump) at station [i]. Over it if
     * high enough; an Aegis or Phase gets you through; otherwise you shatter, whatever you ride.
     */
    private fun gateHit(c: Cycle, i: Int, tall: Boolean = false) {
        if (!c.alive || c.phaseT > 0 || c.invulnT > 0) return
        val tr = track!!
        val clear = if (tall) Physics.TALL_CLEAR else Physics.LOW_CLEAR
        if (c.y - tr.groundAt(i, 0.0, tr.lat(c.x, c.z, i)) > clear) return
        onHit(c, "gate", ledge = false)
    }

    /**
     * Races: works out each cycle's slipstream from the rider ahead of it. Riding close behind
     * someone pulls you along faster, so a leader can't simply ride away from the pack.
     */
    private fun slipstreams() { for (c in cycles) c.draft = Physics.slipDepth(c, cycles) }


    // ------------------------------------------------------------------ movement and collisions

    /** How quickly cycles roll to a stop between rounds and after the match, m/s per second. */
    private val COAST_DECEL = 14.0

    /**
     * Moves everyone on by [dt], settles every hit, then lays the wakes. With [coast] (between rounds and
     * after the match) cycles roll to a stop and nothing shatters.
     */
    private fun moveAll(dt: Double, coast: Boolean) {
        if (race) slipstreams()
        for (c in cycles) if (c.alive) move(c, dt, coast) else waitToRespawn(c, dt)
        if (coast) haltAtWalls() else settleHits()
        // wakes are laid last, once every hit is settled: a cycle that glanced has been put back on
        // its own side, and its wake must follow it there rather than poke through the wall it hit
        for (c in cycles) if (c.alive) {
            emitTrail(c)
            c.wakeStart = c.wakeAt(c.stats.half, c.x, c.z)
        }
    }

    private fun waitToRespawn(c: Cycle, dt: Double) {
        if (c.dissolve) dissolveStep(c, dt)
        if ((!race && !dm) || c.respawnT <= 0) return
        c.respawnT -= dt
        if (c.respawnT <= 0) { if (dm) respawnArena(c) else respawn(c) }
    }

    /** Moves [c] on by [dt] and deals with the ground under it: raised decks, the road's edges and launch pads. */
    private fun move(c: Cycle, dt: Double, coast: Boolean) {
        c.startTick()
        if (coast) { c.input.steer *= 0.3; c.input.boost = false; c.input.brake = false }
        val v0 = c.v
        stepMotion(c, dt, race, this, bank, ground)
        // between rounds and after the match, everyone rolls to a stop rather than riding on at cruising speed
        if (coast) c.v = min(c.v, max(0.0, v0 - COAST_DECEL * dt))
        if (!race && bridgeHit(c, arena!!, c.px, c.pz, c.py, this)) c.ledge = true
        if (c.glanceT > 0) c.glanceT -= dt
        feedKnock(c, dt)
        if (c.arc == 0) seeWallComing(c) else steerArc(c, dt)
        if (c.ledge) {
            c.ledge = false
            hitDeckSide(c)
            if (!c.alive) return
        }
        if (race) trackConstrain(c) else launchFromPads(c)
    }

    /** Feeds a glance's knock in over about a tenth of a second (see [Cycle.pushX]). */
    private fun feedKnock(c: Cycle, dt: Double) {
        if (c.pushX == 0.0 && c.pushZ == 0.0) return
        val f = 1 - exp(-dt / 0.1)
        c.kx += c.pushX * f; c.kz += c.pushZ * f
        c.pushX *= 1 - f; c.pushZ *= 1 - f
        if (abs(c.pushX) + abs(c.pushZ) < 0.05) { c.pushX = 0.0; c.pushZ = 0.0 }
    }

    /** [c] rode into the side of a raised deck: it bounces off, shatters, or turns back if it's protected. */
    private fun hitDeckSide(c: Cycle) {
        val hit = ledgeHit(c)
        if (hit != null && glance(c, hit)) return
        if (c.invulnT <= 0) onHit(c, "wall", ledge = true)
        else { c.undoMove(); c.h += PI }
    }

    private fun launchFromPads(c: Cycle) {
        if (c.air || c.v <= 15) return
        val on = arena!!.pads.any { p -> (c.x - p.x) * (c.x - p.x) + (c.z - p.z) * (c.z - p.z) < p.r * p.r && abs(c.y - p.y) < 1 }
        if (on) launch(c, Physics.PAD_V)
    }

    /** Throws [c] off a launch pad or a ramp on the road, up at [up] m/s. */
    private fun launch(c: Cycle, up: Double) {
        c.takeOff(up)
        c.jumpT = 1.0
        emit(GameEvent.Launch(c.id))
    }

    /**
     * Nothing shatters while coasting, but walls and wakes still stop you: a cycle that reaches one
     * halts against it instead of rolling through the edge into the void.
     */
    private fun haltAtWalls() {
        if (race) return
        for (c in cycles) if (c.alive && checkHit(c) != null) { c.undoMove(); c.y = c.py; c.v = 0.0 }
    }

    /** Settles every touch between two cycles, then every wall and wake anyone reached. */
    private fun settleHits() {
        for (i in cycles.indices) for (j in i + 1 until cycles.size) contact(cycles[i], cycles[j])
        for (c in cycles) {
            if (!c.alive) continue
            val hit = checkHit(c) ?: continue
            if (!glance(c, hit)) onHit(c, hit.by, ledge = false, at = hit)
        }
    }

    /** Lays a new wake segment whenever the cycle has moved [Physics.SEG_LEN] since the last one. */
    private fun emitTrail(c: Cycle) {
        // no wakes for the first 4 s of a race, while the grid is bunched up
        if (race && roundT < 4) { c.startWakeHere(); return }
        val dx = c.x - c.lpx; val dz = c.z - c.lpz
        if (dx * dx + dz * dz >= Physics.SEG_LEN * Physics.SEG_LEN) pushSeg(c, c.x, c.z, c.y)
    }

    override fun pushSeg(c: Cycle, x: Double, z: Double, y: Double) {
        layPiece(c, x, z, y)
        // the renderer keeps 1024 segments per wake, so no wake is longer than 1500 m
        val max = min(1500.0, trailLen * (if (c.longT > 0) 2 else 1))
        while (c.trailTotal > max && c.segs.isNotEmpty()) c.dropOldest()
    }

    /** Adds a segment to [c]'s wake, from where the last one ended to ([x], [z]) at height [y]. */
    private fun layPiece(c: Cycle, x: Double, z: Double, y: Double) {
        val len = hypot(x - c.lpx, z - c.lpz)
        val s = Seg(c.lpx, c.lpz, c.lpy, x, z, y, c.id, c.segN++, len)
        if (len > 0.01) { c.segs.addLast(s); grid.add(s); c.trailTotal += len }
        c.lpx = x; c.lpz = z; c.lpy = y
    }

    /** A shattered rider's wake fades from its oldest end at 260 m a second. */
    private fun dissolveStep(c: Cycle, dt: Double) {
        var rem = 260 * dt
        while (rem > 0 && c.segs.isNotEmpty()) rem -= c.dropOldest()
        if (c.segs.isEmpty()) c.dissolve = false
    }

    /** Cycle [c] derezzes. The rider whose wake or ram did it ([by]) scores a shatter. */
    fun shatter(c: Cycle, by: String?) {
        c.alive = false; c.emitting = false
        c.dissolve = true
        c.deaths++
        val killer = by?.takeIf { it != c.id }?.let { cycle(it) }   // null for a wall too: it's no cycle's id
        killer?.let { it.kills++ }
        emit(GameEvent.Shatter(c.id, by, killer?.name, c.x, c.z, c.y, c.h, c.v))
        if (race) c.respawnT = 1.6
        if (dm) c.respawnT = 2.4
    }

    /** Deathmatch respawn: the open spot farthest from every other rider, facing the middle. */
    private fun respawnArena(c: Cycle) {
        val a = arena!!
        var bx = 0.0; var bz = 0.0
        var best = -1.0
        for (k in 0 until 40) {
            val ang = rng.next() * TAU
            val r = sqrt(rng.next()) * a.radius * 0.8
            val x = cos(ang) * r; val z = sin(ang) * r
            if (!pointInPoly(x, z, a.boundary, 0.85) || a.obstacles.any { it.contains(x, z, 7.0) } || a.onSlope(x, z)) continue
            if (grid.query(x - 9, z - 9, x + 9, z + 9) { true }) continue
            var d = 1e9
            for (o in cycles) if (o !== c && o.alive) d = min(d, (o.x - x) * (o.x - x) + (o.z - z) * (o.z - z))
            if (d > best) { best = d; bx = x; bz = z }
            if (d > 45 * 45) break
        }
        c.x = bx; c.z = bz; c.h = atan2(-bz, -bx) + (rng.next() - 0.5) * 0.8
        c.y = a.groundAt(bx, bz); c.gy = c.y; c.gvy = 0.0
        c.steer = 0.0
        c.boost = c.stats.boostCap * 0.6
        c.item = null; c.shield = false
        rideOn(c, c.stats.vmax * 0.5, safeFor = 2.0)
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    // ------------------------------------------------------------------ props for training (match/Training.kt)

    /** Takes [c] out of the match, fading any wake it has left, until [sendIn]. */
    fun sendOut(c: Cycle) { c.alive = false; c.emitting = false; c.dissolve = c.segs.isNotEmpty(); c.respawnT = 0.0 }

    /** Brings [c] in on an open spot, like a deathmatch respawn. */
    fun sendIn(c: Cycle) { c.dissolve = false; respawnArena(c) }

    /** Stands a straight piece of [owner]'s wake on the deck from ([ax], [az]) to ([bx], [bz]), in place of any it had. */
    fun standWall(owner: Cycle, ax: Double, az: Double, bx: Double, bz: Double) {
        while (owner.segs.isNotEmpty()) owner.dropOldest()
        owner.dissolve = false
        owner.lpx = ax; owner.lpz = az; owner.lpy = 0.0
        val n = ceil(hypot(bx - ax, bz - az) / Physics.SEG_LEN).toInt()
        for (i in 1..n) layPiece(owner, ax + (bx - ax) * i / n, az + (bz - az) * i / n, 0.0)
    }

    /** Puts a pickup of [type] on the deck. */
    fun placePickup(type: String, x: Double, z: Double) {
        val p = Pickup(pickupId++, type, x, z, arena!!.groundAt(x, z))
        pickups += p; emit(GameEvent.PickupSpawned(p.id, p.type, p.x, p.z, p.y))
    }

    /** Brings [c] back to life where it's just been put, at [speed] and unhurt by anything for [safeFor] seconds. */
    private fun rideOn(c: Cycle, speed: Double, safeFor: Double) {
        c.alive = true; c.emitting = true
        c.settle(speed)
        c.stopArc()
        c.startWakeHere()
        c.startTick()
        c.invulnT = safeFor
    }

    /** Race respawn: back on the road a little behind where you fell, never on a gap or its ramp. */
    private fun respawn(c: Cycle) {
        val tr = track!!
        var si = (c.si - 6 + tr.n) % tr.n
        while (tr.s[si].gap || tr.s[si].noSpawn) si = (si - 1 + tr.n) % tr.n
        val s = tr.s[si]
        c.x = s.x; c.z = s.z; c.h = s.h
        c.y = s.y; c.groundY = c.y
        c.si = si; c.dist = s.d
        rideOn(c, c.stats.vmax * 0.55, safeFor = 2.2)
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    /**
     * Keeps a racing cycle on the road: finds its station, sets the road height under it (nothing
     * over a gap), scrapes it along the edges, counts laps and fires boost strips and ramps.
     */
    fun trackConstrain(c: Cycle) {
        val tr = track!!
        val from = c.si
        c.si = tr.nearest(c.x, c.z, c.si)
        if (from >= 0) { crossGates(c, from); if (!c.alive) return }
        val s = tr.s[c.si]
        val along = tr.along(c.x, c.z, c.si); val lat = tr.lat(c.x, c.z, c.si)
        val g = tr.groundAt(c.si, along, lat)
        c.groundY = if (s.gap) g - 80 else g
        if (s.gap && c.y < g - 10 && c.alive) { shatter(c, "wall"); return }
        val lim = s.hw - 1.1
        if (abs(lat) > lim) {
            val sg = sign(lat); val over = abs(lat) - lim
            c.x -= s.nx * over * sg; c.z -= s.nz * over * sg
            // the rails work like an arena's walls: ride into one too steeply for your speed and
            // you shatter (armor lets you take it more directly); shallower, you scrape along it,
            // steered back along the road and a little slower
            val vn = cos(c.h) * s.nx + sin(c.h) * s.nz
            if (vn * sg > 0 && !c.air && c.phaseT <= 0 && c.invulnT <= 0 &&
                Math.asin((vn * sg).coerceIn(0.0, 1.0)) > Physics.glanceLimit(c.v / c.stats.vmax, c.stats.armor)) {
                onHit(c, "rail", ledge = false); if (!c.alive) return
            }
            if (vn * sg > 0) { c.h = s.h + wrapAng(c.h - s.h) * 0.35; c.v *= 1 - c.stats.scrapeLoss }
            val kn = c.kx * s.nx + c.kz * s.nz
            if (kn * sg > 0) { c.kx -= s.nx * kn * 1.5; c.kz -= s.nz * kn * 1.5 }
            if (tick % 6 == 0) emit(GameEvent.Scrape(c.id, c.x, c.z, c.y, sg))
        }
        // progress and laps: a lap counts when you cross the line having been past half way
        val len = tr.len
        var d = s.d + along; d = ((d % len) + len) % len
        val prev = c.dist
        if (prev > len * 0.75 && d < len * 0.25) { if (c.half) { c.lap++; c.half = false; onLap(c) } }
        else if (prev < len * 0.25 && d > len * 0.75) { if (!c.half) { c.lap--; c.half = true } }
        if (d > len * 0.4 && d < len * 0.6) c.half = true
        c.dist = d
        if (!c.air) for (p in tr.pads) {
            var di = c.si - p.i
            if (di > tr.n / 2) di -= tr.n
            if (di < -tr.n / 2) di += tr.n
            if (di in -1..2 && abs(lat - p.off) < (if (p.kind == "jump") s.hw else 4.5)) {
                if (p.kind == "boost") {
                    if (c.surgeT < 0.9) { c.surgeT = 1.3; c.boost = min(c.stats.boostCap, c.boost + 25); emit(GameEvent.BoostPad(c.id)) }
                } else if (c.v > 18) launch(c, Physics.RAMP_V)
            }
        }
    }

    private fun onLap(c: Cycle) {
        emit(GameEvent.Lap(c.id, c.lap))
        if (c.lap >= laps && !c.finished) {
            c.finished = true; c.finishT = t; finishOrder += c.id
            if (firstFinishT == 0.0) firstFinishT = t
            emit(GameEvent.Finish(c.id, finishOrder.size))
        }
    }

    // ------------------------------------------------------------------ pickups

    private fun updatePickups(dt: Double) {
        if (!race && cfg.pickups) {
            // arenas: a new pickup every 4-7 s somewhere open, up to a limit
            pickupT -= dt
            val max = 3 + ceil(cycles.size / 2.0).toInt()
            if (pickupT <= 0 && pickups.size < max) {
                pickupT = 4 + rng.next() * 3
                val a = arena!!
                for (k in 0 until 30) {
                    val ang = rng.next() * TAU; val r = sqrt(rng.next()) * a.radius * shrink * 0.8
                    val x = cos(ang) * r; val z = sin(ang) * r
                    if (!pointInPoly(x, z, a.boundary, shrink * 0.9)) continue
                    if (a.obstacles.any { it.contains(x, z, 4.0) }) continue
                    if (cycles.any { it.alive && (it.x - x) * (it.x - x) + (it.z - z) * (it.z - z) < 144 }) continue
                    if (grid.query(x - 3, z - 3, x + 3, z + 3) { true }) continue
                    placePickup(Pickups.ARENA[(rng.next() * Pickups.ARENA.size).toInt()], x, z)
                    break
                }
            }
        } else if (race) {
            // tracks: taken pickups come back after 7 s
            for (p in pickups) if (p.gone > 0) { p.gone -= dt; if (p.gone <= 0) { p.gone = 0.0; emit(GameEvent.PickupBack(p.id)) } }
        }
        for (c in cycles) {
            if (!c.alive || c.item != null) continue
            for (p in pickups) {
                if (p.gone > 0) continue
                if ((c.x - p.x) * (c.x - p.x) + (c.z - p.z) * (c.z - p.z) < 3.2 * 3.2 && abs(c.y - p.y) < 2.4) {
                    c.item = p.type; emit(GameEvent.PickupTaken(p.id, c.id, p.type))
                    if (!race) pickups.remove(p) else p.gone = 7.0
                    break
                }
            }
        }
    }

    /** Rows of three pickups across the road (see Track.pickupRows). */
    private fun spawnRacePickups() {
        val tr = track!!
        for (row in tr.pickupRows) for (k in -1..1) {
            val s = tr.s[row]; val lat = k * s.hw * 0.5
            pickups += Pickup(pickupId++, Pickups.RACE[(row + k + 4) % Pickups.RACE.size], s.x + s.nx * lat, s.z + s.nz * lat, s.y)
        }
    }

    /** How long a race surge lasts for [c]: 2 s for the leader, up to 4.5 s for last place. */
    private fun surgeFor(c: Cycle): Double {
        val order = standings(); val n = order.size
        val r = order.indexOf(c)
        return if (n < 2) 2.6 else 2.0 + 2.5 * r / (n - 1)
    }

    override fun useItem(c: Cycle) {
        val it = c.item ?: return
        if (!c.alive) return
        c.item = null
        when (it) {
            // in a race, a surge lasts longer the further back you are
            "surge" -> { c.boost = c.stats.boostCap; c.surgeT = if (race) surgeFor(c) else 2.6 }
            "phase" -> c.phaseT = 3.0
            "aegis" -> c.shield = true
            "longwake" -> c.longT = 10.0
            "collapse" -> {
                // shatter every other rider's wake within 24 m
                val r = 24.0; val removed = ArrayList<Pair<String, Int>>()
                grid.query(c.x - r, c.z - r, c.x + r, c.z + r) { s ->
                    if (s.owner != c.id) {
                        val mx = (s.ax + s.bx) / 2; val mz = (s.az + s.bz) / 2
                        if ((mx - c.x) * (mx - c.x) + (mz - c.z) * (mz - c.z) < r * r) { s.dead = true; removed += s.owner to s.n }
                    }
                    false
                }
                for (o in cycles) if (o.segs.any { s -> s.dead }) { o.segs.removeAll { s -> s.dead }; o.trailTotal = o.segs.sumOf { s -> s.len } }
                emit(GameEvent.Collapse(c.id, c.x, c.z, r, removed))
            }
        }
        emit(GameEvent.UseItem(c.id, it))
    }
}
