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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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
 * @property trailLen a custom arena wake length in metres; overrides [trail]. Races use a twentieth of it.
 * @property laps race laps; 0 uses the track's default.
 * @property stock ignore garage upgrades, so everyone rides equal cycles.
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
    val stock: Boolean = false,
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
class Game(val cfg: MatchConfig) : MotionHost, SceneState {
    val mode = cfg.mode
    override val race = mode == Mode.RACE
    override val introSeconds = cfg.introSeconds
    /** The arena, in arena matches. */
    override val arena: Arena? = if (race) null else Arenas.byId(cfg.map)
    /** The track, in races. */
    override val track: Track? = if (race) Track(Tracks.byId(cfg.map)) else null
    /** Laps to win a race. */
    val laps: Int = if (cfg.laps > 0) cfg.laps else track?.def?.laps ?: 3
    /** True for deathmatch. */
    val dm = cfg.dm && !race
    val timeLimit = cfg.timeLimit

    /**
     * Wake length in metres. In a race the wake is a short tail: enough to block the rider right
     * behind, gone before the pack comes round again.
     */
    val trailLen: Double = run {
        val tl = Rules.TRAIL_LENGTHS.firstOrNull { it.id == cfg.trail } ?: Rules.TRAIL_LENGTHS[1]
        val custom = cfg.trailLen
        when {
            !race && custom != null -> custom
            !race -> tl.len
            custom != null -> clamp(custom * 0.05, 8.0, 70.0)
            else -> when (tl.id) { "short" -> 10.0; "long" -> 32.0; "endless" -> 70.0; else -> 18.0 }
        }
    }

    val grid = SegGrid(10.0)
    override val cycles: List<Cycle>
    override val pickups = ArrayList<Pickup>()
    private var pickupId = 1
    private var pickupT = 3.0
    private val rng = Rng(cfg.seed)
    /** Randomness for bot decisions; it doesn't need to match anywhere else. */
    private val botRng = Random(cfg.seed + 7)
    private val events = ArrayList<GameEvent>()

    /** Seconds since the match began. */
    var t = 0.0; private set
    /** Ticks since the match began. */
    var tick = 0; private set
    /** Round number, from 1. */
    var round = 0; private set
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
            Cycle(p, i, Rules.computeStats(p.design.chassis, p.tune, cfg.stock, cfg.speedMul)).also { it.ai.lane = (botRng.nextDouble() - 0.5) * 0.5 }
        }
        startRound()
        if (cfg.introSeconds > 0) { phase = Phase.INTRO; phaseT = cfg.introSeconds; emit(GameEvent.Intro) }
        else emit(GameEvent.Countdown(3))
    }

    /** The cycle with [id]. */
    fun cycle(id: String?): Cycle? = cycles.firstOrNull { it.id == id }

    override fun emit(e: GameEvent) { events += e }

    /** Everything that happened since the last call. */
    fun drainEvents(): List<GameEvent> { if (events.isEmpty()) return emptyList(); val e = ArrayList(events); events.clear(); return e }

    /** Ends the intro flyover now (single player, when the player taps). */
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

    fun skipIntro() { if (phase == Phase.INTRO) phaseT = minOf(phaseT, MatchConfig.REZ_SECONDS) }

    /** The floor height under a cycle. */
    private val ground: (Cycle) -> Double = if (race) { c -> if (c.groundY.isNaN()) c.y else c.groundY } else { c -> arena!!.groundAt(c.x, c.z) }

    // ------------------------------------------------------------------ rounds

    /** Resets every cycle to its start position for a new round (or the start of a race). */
    private fun startRound() {
        round++; phase = Phase.COUNTDOWN; phaseT = 3.0; roundT = 0.0; shrink = 1.0
        grid.clear(); pickups.clear(); pickupT = 4.0
        val n = cycles.size
        cycles.forEachIndexed { i, c ->
            c.segs.clear(); c.trailTotal = 0.0; c.dissolve = false; c.alive = true; c.emitting = true
            c.v = 0.0; c.kx = 0.0; c.kz = 0.0; c.steer = 0.0; c.boost = c.stats.boostCap * 0.6; c.jumpT = 0.0; c.y = 0.0; c.air = false; c.vy = 0.0
            c.shield = false; c.phaseT = 0.0; c.surgeT = 0.0; c.longT = 0.0; c.invulnT = 0.0; c.item = null; c.respawnT = 0.0; c.armor = c.stats.plates
            c.lastJump = c.input.jump; c.lastItem = c.input.item; c.lastSnapL = c.input.snapL; c.lastSnapR = c.input.snapR
            if (!race) {
                // spread round a circle facing along it, pulled in if that lands outside the deck or on an obstacle
                val a = arena!!
                val ang = i.toDouble() / n * TAU + 0.3; val r = a.radius * 0.5
                var x = cos(ang) * r; var z = sin(ang) * r
                var k = 0
                while (k < 20 && (!pointInPoly(x, z, a.boundary, 0.9) || a.obstacles.any { it.contains(x, z, 6.0) })) { x *= 0.9; z *= 0.9; if (k > 8) x += 8; k++ }
                c.x = x; c.z = z; c.h = ang + PI / 2; c.y = a.groundAt(x, z); c.gy = c.y
            } else {
                // a two-wide grid behind the start line
                val tr = track!!; val row = i / 2; val col = i % 2
                val si = (tr.n - 4 - row * 5) % tr.n; val s = tr.s[si]
                val lat = (if (col == 1) -1 else 1) * s.hw * 0.4 + (if (row % 2 == 1) 1.5 else -1.5)
                c.x = s.x + s.nx * lat; c.z = s.z + s.nz * lat; c.h = s.h; c.si = si; c.y = tr.groundAt(si, 0.0, lat); c.groundY = c.y
                c.lap = -1; c.dist = s.d; c.half = true; c.finished = false; c.place = 0
            }
            c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; c.px = c.x; c.pz = c.z; c.py = c.y; c.ph = c.h
            c.rx = c.x; c.ry = c.y; c.rz = c.z; c.rh = c.h
        }
        finishOrder.clear(); firstFinishT = 0.0
        if (race && cfg.pickups) spawnRacePickups()
        emit(GameEvent.Round(round))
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
                val left = timeLimit - roundT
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
            c.lastJump = c.input.jump; c.lastItem = c.input.item; c.lastSnapL = c.input.snapL; c.lastSnapR = c.input.snapR
            if (c.isBot) { c.input.steer = 0.0; c.input.boost = false; c.input.brake = false }
        }
    }

    private fun endMatch() {
        phase = Phase.MATCH_END; phaseT = 0.0
        val st = standings()
        st.forEachIndexed { i, c -> c.place = i + 1 }
        emit(GameEvent.MatchEnd(st.map { it.id }))
    }

    /**
     * Cycles in finishing order. Deathmatch: most shatters, then fewest deaths. Arena: most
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

    /** Distance covered in a race, counting laps. */
    fun progress(c: Cycle): Double = c.lap * track!!.len + c.dist

    // ------------------------------------------------------------------ movement and collisions

    private fun moveAll(dt: Double, coast: Boolean) {
        for (c in cycles) {
            if (!c.alive) {
                if (c.dissolve) dissolveStep(c, dt)
                if ((race || dm) && c.respawnT > 0) { c.respawnT -= dt; if (c.respawnT <= 0) { if (dm) respawnArena(c) else respawn(c) } }
                continue
            }
            c.px = c.x; c.pz = c.z; c.py = c.y; c.ph = c.h
            if (coast) { c.input.steer *= 0.3; c.input.boost = false; c.input.brake = false }
            stepMotion(c, dt, race, this, ground)
            if (c.ledge) {
                c.ledge = false
                if (c.invulnT <= 0) { onHit(c, "wall", ledge = true); if (!c.alive) continue }
                else { c.x = c.px; c.z = c.pz; c.h += PI }
            }
            if (race) trackConstrain(c)
            else if (!c.air && c.v > 15) for (p in arena!!.pads) {
                if ((c.x - p.x) * (c.x - p.x) + (c.z - p.z) * (c.z - p.z) < p.r * p.r && abs(c.y - p.y) < 1) {
                    c.vy = Physics.PAD_V; c.air = true; c.jumpT = 1.0; emit(GameEvent.Launch(c.id)); break
                }
            }
            emitTrail(c)
        }
        if (coast) return
        for (i in cycles.indices) for (j in i + 1 until cycles.size) contact(cycles[i], cycles[j])
        for (c in cycles) {
            if (!c.alive) continue
            val hit = checkHit(c)
            if (hit != null) onHit(c, hit, ledge = false)
        }
    }

    /** Lays a new wake segment whenever the cycle has moved [Physics.SEG_LEN] since the last one. */
    private fun emitTrail(c: Cycle) {
        // no wakes for the first 4 s of a race, while the grid is bunched up
        if (race && roundT < 4) { c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; return }
        val dx = c.x - c.lpx; val dz = c.z - c.lpz
        if (dx * dx + dz * dz >= Physics.SEG_LEN * Physics.SEG_LEN) pushSeg(c, c.x, c.z, c.y)
    }

    override fun pushSeg(c: Cycle, x: Double, z: Double, y: Double) {
        val len = hypot(x - c.lpx, z - c.lpz)
        val s = Seg(c.lpx, c.lpz, c.lpy, x, z, y, c.id, c.segN++, len)
        if (len > 0.01) { c.segs.addLast(s); grid.add(s); c.trailTotal += len }
        c.lpx = x; c.lpz = z; c.lpy = y
        // the renderer keeps 1024 segments per wake, so no wake is longer than 1500 m
        val max = min(1500.0, trailLen * (if (c.longT > 0) 2 else 1))
        while (c.trailTotal > max && c.segs.isNotEmpty()) { val o = c.segs.removeFirst(); o.dead = true; c.trailTotal -= o.len }
    }

    /** A shattered rider's wake fades from its oldest end at 260 m a second. */
    private fun dissolveStep(c: Cycle, dt: Double) {
        var rem = 260 * dt
        while (rem > 0 && c.segs.isNotEmpty()) { val o = c.segs.removeFirst(); o.dead = true; c.trailTotal -= o.len; rem -= o.len }
        if (c.segs.isEmpty()) c.dissolve = false
    }

    /**
     * What, if anything, cycle [c] hit this tick: "wall" for the deck edge or an obstacle, or the
     * id of the rider whose wake it crossed. Its path this tick is checked against every wake
     * segment nearby and the live wake piece behind every other cycle.
     */
    private fun checkHit(c: Cycle): String? {
        val a = arena
        if (a != null) {
            if (!pointInPoly(c.x, c.z, a.boundary, shrink)) return "wall"
            for (o in a.obstacles) if (o.contains(c.x, c.z, 0.6)) return "wall"
        }
        if (c.phaseT > 0 || c.invulnT > 0) return null
        val px = c.px; val pz = c.pz; val x = c.x; val z = c.z
        if (px == x && pz == z) return null
        // walls are 1.6 m tall; airborne riders only need to lift their wheels over
        val top = if (c.air) 0.9 else 1.4
        fun inHeight(sy: Double): Boolean { val d = c.y - sy; return d > -1.4 && d < top }
        var res: String? = null
        grid.query(min(px, x) - 0.1, min(pz, z) - 0.1, max(px, x) + 0.1, max(pz, z) + 0.1) { s ->
            if (s.owner == c.id && s.n >= c.segN - 3) false            // the newest bit of your own wake is right behind you
            else if (!inHeight((s.ay + s.by) / 2)) false
            else if (segHit(px, pz, x, z, s.ax, s.az, s.bx, s.bz) >= 0) { res = s.owner; true }
            else false
        }
        if (res != null) return res
        for (o in cycles) {
            if (o === c || !o.alive || !o.emitting || !inHeight((o.lpy + o.y) / 2)) continue
            if (segHit(px, pz, x, z, o.lpx, o.lpz, o.px, o.pz) >= 0) return o.id
        }
        return null
    }

    /** A hit: a shield or armor plate absorbs it (and bounces you back), otherwise you shatter. */
    private fun onHit(c: Cycle, by: String, ledge: Boolean) {
        if (c.shield || c.armor > 0) {
            if (c.shield) { c.shield = false; emit(GameEvent.ShieldHit(c.id)) }
            else { c.armor--; c.v *= 0.6; emit(GameEvent.ArmorHit(c.id, c.armor)) }
            c.phaseT = 0.7
            if (ledge) { c.x = c.px; c.z = c.pz; c.h += PI; c.v *= 0.5 }
            else if (by == "wall" && !race) { c.h = atan2(-c.z, -c.x); c.x = c.px * 0.97; c.z = c.pz * 0.97 }
            return
        }
        shatter(c, by)
    }

    /** Cycle [c] derezzes. The rider whose wake or ram did it ([by]) scores a shatter. */
    fun shatter(c: Cycle, by: String?) {
        c.alive = false; c.dissolve = true; c.deaths++; c.emitting = false
        var byName: String? = null
        if (by != null && by != "wall" && by != c.id) cycle(by)?.let { it.kills++; byName = it.name }
        emit(GameEvent.Shatter(c.id, by, byName, c.x, c.z, c.y, c.h, c.v))
        if (race) c.respawnT = 1.6
        if (dm) c.respawnT = 2.4
    }

    /** Deathmatch respawn: the open spot farthest from every other rider, facing the middle. */
    private fun respawnArena(c: Cycle) {
        val a = arena!!; var bx = 0.0; var bz = 0.0; var best = -1.0
        for (k in 0 until 40) {
            val ang = rng.next() * TAU; val r = sqrt(rng.next()) * a.radius * 0.8; val x = cos(ang) * r; val z = sin(ang) * r
            if (!pointInPoly(x, z, a.boundary, 0.85) || a.obstacles.any { it.contains(x, z, 7.0) }) continue
            if (grid.query(x - 9, z - 9, x + 9, z + 9) { true }) continue
            var d = 1e9
            for (o in cycles) if (o !== c && o.alive) d = min(d, (o.x - x) * (o.x - x) + (o.z - z) * (o.z - z))
            if (d > best) { best = d; bx = x; bz = z }
            if (d > 45 * 45) break
        }
        c.alive = true; c.x = bx; c.z = bz; c.h = atan2(-bz, -bx) + (rng.next() - 0.5) * 0.8; c.v = c.stats.vmax * 0.5; c.kx = 0.0; c.kz = 0.0; c.steer = 0.0
        c.y = a.groundAt(bx, bz); c.gy = c.y; c.air = false; c.vy = 0.0
        c.jumpT = 0.0; c.emitting = true; c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; c.invulnT = 2.0
        c.px = c.x; c.pz = c.z; c.py = c.y; c.ph = c.h; c.armor = c.stats.plates; c.boost = c.stats.boostCap * 0.6; c.item = null; c.shield = false
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    /** Race respawn: back on the road a little behind where you fell, never on a gap or its ramp. */
    private fun respawn(c: Cycle) {
        val tr = track!!
        var si = (c.si - 6 + tr.n) % tr.n
        while (tr.s[si].gap || tr.s[si].noSpawn) si = (si - 1 + tr.n) % tr.n
        val s = tr.s[si]
        c.alive = true; c.x = s.x; c.z = s.z; c.y = s.y; c.h = s.h; c.si = si; c.v = c.stats.vmax * 0.55; c.kx = 0.0; c.kz = 0.0
        c.jumpT = 0.0; c.air = false; c.vy = 0.0; c.groundY = c.y; c.emitting = true; c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; c.invulnT = 2.2; c.armor = c.stats.plates
        c.py = c.y; c.ph = c.h; c.px = c.x; c.pz = c.z
        c.dist = s.d
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    /**
     * Two cycles touching. A head-on ram at speed in an arena shatters both; otherwise they push
     * apart by weight and get knocked sideways.
     */
    private fun contact(a: Cycle, b: Cycle) {
        if (!a.alive || !b.alive) return
        if (abs(a.y - b.y) > 1.3) return
        val dx = b.x - a.x; val dz = b.z - a.z; val d2 = dx * dx + dz * dz; val radius = 2.0
        if (d2 > radius * radius || d2 < 1e-6) return
        val d = sqrt(d2); val nx = dx / d; val nz = dz / d
        val avx = cos(a.h) * a.v + a.kx; val avz = sin(a.h) * a.v + a.kz
        val bvx = cos(b.h) * b.v + b.kx; val bvz = sin(b.h) * b.v + b.kz
        val rel = (avx - bvx) * nx + (avz - bvz) * nz          // closing speed
        val head = cos(a.h) * cos(b.h) + sin(a.h) * sin(b.h)
        if (head < -0.75 && rel > 30 && !race && a.invulnT <= 0 && b.invulnT <= 0) { shatter(a, b.id); shatter(b, a.id); return }
        val pen = radius - d; val ma = a.stats.mass; val mb = b.stats.mass; val tot = ma + mb
        a.x -= nx * pen * mb / tot; a.z -= nz * pen * mb / tot; b.x += nx * pen * ma / tot; b.z += nz * pen * ma / tot
        if (rel > 0) {
            val imp = rel * 1.25 + 6
            a.kx -= nx * imp * mb / tot; a.kz -= nz * imp * mb / tot; b.kx += nx * imp * ma / tot; b.kz += nz * imp * ma / tot
            a.v *= 1 - 0.18 * mb / tot; b.v *= 1 - 0.18 * ma / tot
            if (rel > 6) emit(GameEvent.Ram(a.id, b.id, (a.x + b.x) / 2, (a.z + b.z) / 2, min(1.0, rel / 30)))
        }
    }

    /**
     * Keeps a racing cycle on the road: finds its station, sets the road height under it (nothing
     * over a gap), scrapes it along the edges, counts laps and fires boost strips and ramps.
     */
    fun trackConstrain(c: Cycle) {
        val tr = track!!
        c.si = tr.nearest(c.x, c.z, c.si)
        val s = tr.s[c.si]
        val along = tr.along(c.x, c.z, c.si); val lat = tr.lat(c.x, c.z, c.si)
        val g = tr.groundAt(c.si, along, lat)
        c.groundY = if (s.gap) g - 80 else g
        if (s.gap && c.y < g - 10 && c.alive) { shatter(c, "wall"); return }
        val lim = s.hw - 1.1
        if (abs(lat) > lim) {
            val sg = sign(lat); val over = abs(lat) - lim
            c.x -= s.nx * over * sg; c.z -= s.nz * over * sg
            // steer back along the road and lose a little speed
            val vn = cos(c.h) * s.nx + sin(c.h) * s.nz
            if (vn * sg > 0) { c.h = s.h + wrapAng(c.h - s.h) * 0.35; c.v *= 0.94 }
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
                } else if (c.v > 18) { c.vy = Physics.RAMP_V; c.air = true; c.jumpT = 1.0; emit(GameEvent.Launch(c.id)) }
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
        if (!cfg.pickups) return
        if (!race) {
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
                    val type = Pickups.ARENA[(rng.next() * Pickups.ARENA.size).toInt()]
                    val p = Pickup(pickupId++, type, x, z, a.groundAt(x, z))
                    pickups += p; emit(GameEvent.PickupSpawned(p.id, p.type, p.x, p.z, p.y)); break
                }
            }
        } else {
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

    /** Two rows of three pickups across the road. */
    private fun spawnRacePickups() {
        val tr = track!!
        for (row in tr.pickupRows) for (k in -1..1) {
            val s = tr.s[row]; val lat = k * s.hw * 0.5
            pickups += Pickup(pickupId++, Pickups.RACE[(row + k + 4) % Pickups.RACE.size], s.x + s.nx * lat, s.z + s.nz * lat, s.y)
        }
    }

    override fun useItem(c: Cycle) {
        val it = c.item ?: return
        if (!c.alive) return
        c.item = null
        when (it) {
            "surge" -> { c.boost = c.stats.boostCap; c.surgeT = 2.6 }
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

    // ------------------------------------------------------------------ bots

    /** Result of a probe: how long the path stayed clear ([t]), where it ended and how much it ran along the road edge ([pen]). */
    private class Probe(val t: Double, val h: Double, val x: Double, val z: Double, val pen: Double)

    /**
     * Imagines driving [c] with a fixed [steer] for [horizon] seconds (then straight on for [ext]
     * more) and reports how long until it would hit something.
     */
    private fun probe(c: Cycle, steer: Double, horizon: Double, dtStep: Double, brake: Boolean, ext: Double): Probe {
        var x = c.x; var z = c.z; var h = c.h
        val v = max(c.v * (if (brake) 0.7 else 1.0), c.stats.vmax * 0.42)
        val tr = c.stats.turn * (1.15 - 0.35 * min(1.0, v / c.stats.vmax)) * (if (brake) 1.35 else 1.0)
        val total = horizon + ext
        var si = c.si; var penalty = 0.0; var yy = c.y
        var t = dtStep
        while (t <= total + 1e-6) {
            if (t <= horizon) h += steer * tr * dtStep
            val nx = x + cos(h) * v * dtStep; val nz = z + sin(h) * v * dtStep
            val a = arena
            if (a != null) {
                if (!pointInPoly(nx, nz, a.boundary, shrink * 0.985)) return Probe(t - dtStep, h, x, z, penalty)
                for (o in a.obstacles) if (o.contains(nx, nz, 2.5)) return Probe(t - dtStep, h, x, z, penalty)
                if (a.decks.isNotEmpty()) {
                    val g = a.groundAt(nx, nz)
                    if (g - yy > Physics.STEP_UP && !c.air) return Probe(t - dtStep, h, x, z, penalty)
                    if (!c.air) yy = g
                }
            } else {
                val trk = track!!
                si = trk.nearest(nx, nz, si)
                if (abs(trk.lat(nx, nz, si)) > trk.s[si].hw - 2.2) penalty += dtStep * 1.5
            }
            if (c.phaseT <= dtStep * 2) {
                val x0 = x; val z0 = z
                var hit = grid.query(min(x0, nx) - 1, min(z0, nz) - 1, max(x0, nx) + 1, max(z0, nz) + 1) { s ->
                    !(s.owner == c.id && s.n >= c.segN - 4) && abs(yy - (s.ay + s.by) / 2) < 1.4 && segHit(x0, z0, nx, nz, s.ax, s.az, s.bx, s.bz) >= 0
                }
                if (!hit) for (o in cycles) {
                    if (o === c || !o.alive || !o.emitting || abs(yy - o.y) > 1.4) continue
                    if (segHit(x0, z0, nx, nz, o.lpx, o.lpz, o.x, o.z) >= 0) { hit = true; break }
                }
                if (hit) return Probe(t - dtStep, h, x, z, penalty)
            }
            x = nx; z = nz
            t += dtStep
        }
        return Probe(total, h, x, z, penalty)
    }

    /**
     * A bot's decisions. A few times a second (more often the more skilled it is) it tries seven
     * steering arcs, plus two hard braking turns in arenas, and scores each on how long it stays
     * clear of walls and how well it heads towards its goal: in a race, a racing line through
     * the corners ahead; in an arena, a point just ahead of the nearest opponent to cut them off,
     * or a nearby pickup. Then it decides whether to jump, boost, brake or use its item.
     */
    private fun botThink(c: Cycle, dt: Double) {
        val ai = c.ai; val sk = c.skill
        ai.t -= dt
        if (ai.t <= 0) {
            ai.t = 0.2 - 0.13 * sk + botRng.nextDouble() * 0.04
            val horizon = 0.55 + 0.85 * sk; val dtStep = 0.11
            var aimX = 0.0; var aimZ = 0.0; var aimW = 0.0; var hasAim = false
            if (race) {
                val tr = track!!
                val la = max(6, (c.v * (0.5 + 0.25 * sk) / tr.step).roundToInt())
                val s = tr.s[(c.si + la) % tr.n]; val curv = s.curv
                // keep to its lane, cutting towards the inside of the coming corner
                val off = clamp(ai.lane * s.hw - curv * 40 * sk * s.hw, -s.hw * 0.6, s.hw * 0.6)
                aimX = s.x + s.nx * off; aimZ = s.z + s.nz * off; aimW = 1.4; hasAim = true
                ai.curv = abs(curv)
            } else {
                // hunt: cut across the nearest opponent's path (with a slight preference for people over bots)
                var tgt: Cycle? = null; var td = 1e9
                for (o in cycles) {
                    if (o === c || !o.alive || (c.team != 0 && o.team == c.team)) continue
                    val d = (o.x - c.x) * (o.x - c.x) + (o.z - c.z) * (o.z - c.z); val w = if (o.isBot) 1.0 else 0.75
                    if (d * w < td) { td = d * w; tgt = o }
                }
                if (tgt != null && td < 80 * 80) {
                    val ox = cos(tgt.h); val oz = sin(tgt.h)
                    val ahead = (c.x - tgt.x) * ox + (c.z - tgt.z) * oz
                    val lead = clamp(14 + ahead * 0.6, 8.0, 30.0)
                    aimX = tgt.x + ox * lead + cos(c.h) * 2; aimZ = tgt.z + oz * lead + sin(c.h) * 2; hasAim = true
                    aimW = c.aggr * (if (ahead > -15) 1.0 else 0.45)
                    ai.hunting = ahead > -6 && sqrt(td) < 40
                } else ai.hunting = false
                if (c.item == null) {
                    var pd = 1e9; var pk: Pickup? = null
                    for (p in pickups) { val d = (p.x - c.x) * (p.x - c.x) + (p.z - c.z) * (p.z - c.z); if (d < pd) { pd = d; pk = p } }
                    if (pk != null && pd < 50 * 50 && (!hasAim || pd < 25 * 25)) { aimX = pk.x; aimZ = pk.z; aimW = 0.9; hasAim = true }
                }
                if (!hasAim) { aimX = -c.x * 0.3; aimZ = -c.z * 0.3; aimW = 0.25; hasAim = true }
            }
            val ext = if (race) 0.0 else 0.5 + 0.6 * sk
            val options = ArrayList<Pair<Double, Boolean>>()
            for (s in doubleArrayOf(-1.0, -0.6, -0.28, 0.0, 0.28, 0.6, 1.0)) options += s to false
            if (!race) { options += -1.0 to true; options += 1.0 to true }
            var best = 0.0; var bestScore = -1e9; var bestFree = 0.0; var bestBrake = false
            for ((s, brk) in options) {
                val r = probe(c, s, horizon, dtStep, brk, ext)
                val free = min(1.0, r.t / horizon)
                val room = if (ext > 0) max(0.0, (r.t - horizon) / ext) else 1.0
                var score = free * 4 + room * 1.2 - r.pen * 2 - (if (brk) 0.6 else 0.0)
                if (free > 0.97) score += 0.6                         // fully safe arcs
                if (hasAim) score -= abs(wrapAng(atan2(aimZ - r.z, aimX - r.x) - r.h)) / PI * aimW * 1.6
                score -= abs(s - ai.steer) * 0.12 + abs(s) * 0.03       // smooth, calm steering
                if (score > bestScore) { bestScore = score; best = s; bestFree = free; bestBrake = brk }
            }
            ai.steer = clamp(best + (botRng.nextDouble() - 0.5) * (1 - sk) * 0.5, -1.0, 1.0)
            ai.free = bestFree
            // jump when cornered
            ai.jumpWant = bestFree < 0.32 && !c.air && botRng.nextDouble() < 0.3 + 0.5 * sk
            if (race) {
                ai.boost = bestFree > 0.7 && ai.curv < 0.028 + 0.012 * sk && botRng.nextDouble() < 0.6 + 0.4 * sk
                ai.brake = ai.curv > 0.05 - 0.01 * sk && c.v > c.stats.vmax * 0.78 && botRng.nextDouble() < 0.4 + 0.5 * sk
            } else {
                ai.boost = bestFree > 0.8 && (ai.hunting || botRng.nextDouble() < 0.3 + 0.4 * sk)
                ai.brake = bestBrake || (bestFree < 0.4 && botRng.nextDouble() < sk)
            }
            ai.itemWant = when (c.item) {
                "aegis", "longwake" -> true
                "surge" -> bestFree > 0.9 && (if (race) ai.curv < 0.025 else ai.hunting)
                "phase" -> bestFree < 0.45
                "collapse" -> bestFree < 0.5 || botRng.nextDouble() < 0.05
                else -> false
            }
        }
        c.input.steer = ai.steer; c.input.boost = ai.boost; c.input.brake = ai.brake
        if (ai.jumpWant) { c.input.jump++; ai.jumpWant = false }
        if (ai.itemWant) { c.input.item++; ai.itemWant = false }
    }
}
