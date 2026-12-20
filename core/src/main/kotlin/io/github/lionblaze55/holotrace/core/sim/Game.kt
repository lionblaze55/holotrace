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
                var ang = i.toDouble() / n * TAU + 0.3; val r = a.radius * 0.5
                var x = cos(ang) * r; var z = sin(ang) * r
                // not on or right beside a raised deck (you'd ride straight into its side), not in a pad
                fun clear(x: Double, z: Double) = (-1..1).all { u -> (-1..1).all { w -> a.groundAt(x + u * 8.0, z + w * 8.0) == 0.0 } } &&
                    a.pads.none { (it.x - x) * (it.x - x) + (it.z - z) * (it.z - z) < (it.r + 4) * (it.r + 4) }
                var k = 0
                while (k < 40 && (!pointInPoly(x, z, a.boundary, 0.9) || a.obstacles.any { it.contains(x, z, 6.0) } || !clear(x, z))) {
                    // try a little further round the circle, then further in or out
                    ang += 0.07; val rr = r * (if (k < 20) 1.0 else 1.0 + (k - 20) * 0.03)
                    x = cos(ang) * rr; z = sin(ang) * rr; k++
                }
                c.x = x; c.z = z; c.h = ang + PI / 2; c.y = a.groundAt(x, z); c.gy = c.y; c.gvy = 0.0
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
            if (c.glanceT > 0) c.glanceT -= dt
            if (c.pushX != 0.0 || c.pushZ != 0.0) {
                val f = 1 - exp(-dt / 0.1)
                c.kx += c.pushX * f; c.kz += c.pushZ * f; c.pushX *= 1 - f; c.pushZ *= 1 - f
                if (abs(c.pushX) + abs(c.pushZ) < 0.05) { c.pushX = 0.0; c.pushZ = 0.0 }
            }
            if (c.arc == 0) seeWallComing(c) else steerArc(c, dt)
            if (c.ledge) {
                c.ledge = false
                val hit = ledgeHit(c)
                if (hit != null && glance(c, hit)) { /* bounced off the side of a raised deck */ }
                else if (c.invulnT <= 0) { onHit(c, "wall", ledge = true); if (!c.alive) continue }
                else { c.x = c.px; c.z = c.pz; c.h += PI }
            }
            if (race) trackConstrain(c)
            else if (!c.air && c.v > 15) for (p in arena!!.pads) {
                if ((c.x - p.x) * (c.x - p.x) + (c.z - p.z) * (c.z - p.z) < p.r * p.r && abs(c.y - p.y) < 1) {
                    c.vy = Physics.PAD_V; c.air = true; c.airT = 0.0; c.jumpT = 1.0; emit(GameEvent.Launch(c.id)); break
                }
            }
        }
        if (!coast) {
            for (i in cycles.indices) for (j in i + 1 until cycles.size) contact(cycles[i], cycles[j])
            for (c in cycles) {
                if (!c.alive) continue
                val hit = checkHit(c) ?: continue
                if (!glance(c, hit)) onHit(c, hit.by, ledge = false)
            }
        }
        // wakes are laid last, once every hit is settled: a cycle that glanced has been put back on
        // its own side, and its wake must follow it there rather than poke through the wall it hit
        for (c in cycles) if (c.alive) emitTrail(c)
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
     * Something a cycle ran into this tick.
     * @property by "wall" for the deck edge, an obstacle or the side of a raised deck, or the id of
     *   the rider whose wake it was.
     * @property nx, nz the surface's normal, pointing back to the side the cycle came from.
     * @property px, pz where the cycle met the surface (or the nearest point on it).
     */
    class Hit(val by: String, val nx: Double, val nz: Double, val px: Double, val pz: Double) {
        /**
         * For a hit along the cycle's path this tick: a point on that path short of the wall,
         * which nothing blocks (the hit was the first thing on the path). A glancing cycle goes
         * back there, so it can never be put across some other wall nearby.
         */
        var safeX = Double.NaN; var safeZ = Double.NaN
    }

    /** A hit on the line from (ax, az) to (bx, bz), facing the side (sx, sz) is on, met at ([mx], [mz]). */
    private fun lineHit(by: String, ax: Double, az: Double, bx: Double, bz: Double, sx: Double, sz: Double, mx: Double, mz: Double): Hit? {
        val l = hypot(bx - ax, bz - az); if (l < 1e-6) return null
        var nx = -(bz - az) / l; var nz = (bx - ax) / l
        if ((sx - ax) * nx + (sz - az) * nz < 0) { nx = -nx; nz = -nz }
        return Hit(by, nx, nz, mx, mz)
    }

    /**
     * What, if anything, cycle [c] hit this tick: the deck edge, an obstacle, or a wake. Its path
     * this tick is checked against every wake segment nearby and the live wake piece behind every
     * other cycle; the first thing along the path counts.
     */
    private fun checkHit(c: Cycle): Hit? {
        val a = arena
        if (a != null) {
            if (!pointInPoly(c.x, c.z, a.boundary, shrink)) return edgeHit(c, a)
            for (o in a.obstacles) if (o.contains(c.x, c.z, 0.6)) return obstacleHit(c, o)
        }
        if (c.phaseT > 0 || c.invulnT > 0) return null
        val px = c.px; val pz = c.pz; val x = c.x; val z = c.z
        if (px == x && pz == z) return null
        // walls are 1.6 m tall; airborne riders only need to lift their wheels over
        val top = if (c.air) 0.9 else 1.4
        fun inHeight(sy: Double): Boolean { val d = c.y - sy; return d > -1.4 && d < top }
        var best = 2.0; var hit: Hit? = null
        fun consider(by: String, ax: Double, az: Double, bx: Double, bz: Double) {
            val t = segHit(px, pz, x, z, ax, az, bx, bz)
            if (t < 0 || t >= best) return
            val h = lineHit(by, ax, az, bx, bz, px, pz, px + (x - px) * t, pz + (z - pz) * t) ?: return
            h.safeX = px + (x - px) * t * 0.8; h.safeZ = pz + (z - pz) * t * 0.8
            best = t; hit = h
        }
        grid.query(min(px, x) - 0.1, min(pz, z) - 0.1, max(px, x) + 0.1, max(pz, z) + 0.1) { s ->
            // the newest bit of your own wake is right behind you; the oldest bit of any wake is sizzling away
            if (!(s.owner == c.id && s.n >= c.segN - 3) && !fading(s) && inHeight((s.ay + s.by) / 2)) consider(s.owner, s.ax, s.az, s.bx, s.bz)
            false
        }
        for (o in cycles) {
            if (o === c || !o.alive || !o.emitting || !inHeight((o.lpy + o.y) / 2)) continue
            consider(o.id, o.lpx, o.lpz, o.px, o.pz)
        }
        return hit
    }

    /**
     * True for the oldest piece of a wake, which is already sizzling away on screen (the tail
     * effect in Trails.kt shows little of it), so it no longer counts as solid. Without this,
     * the end of a wall would be a short invisible stub.
     */
    private fun fading(s: Seg): Boolean {
        val first = cycle(s.owner)?.segs?.firstOrNull()?.n ?: return false
        return s.n <= first
    }

    /** Hitting the deck edge: the nearest edge of the (possibly shrinking) boundary, or null if the cycle was already outside. */
    private fun edgeHit(c: Cycle, a: Arena): Hit? {
        // once the deck is closing in, its edge is deadly: it's what ends a round. (Also, the edge
        // closing over a cycle leaves no way to glance.)
        if (shrink < 1.0 || !pointInPoly(c.px, c.pz, a.boundary, shrink)) return Hit("wall", 0.0, 0.0, c.x, c.z)
        val b = a.boundary; var bd = 1e18; var hit: Hit? = null
        for (i in b.indices) {
            val p = b[i]; val q = b[(i + 1) % b.size]
            val ax = p.x * shrink; val az = p.z * shrink; val bx = q.x * shrink; val bz = q.z * shrink
            val ex = bx - ax; val ez = bz - az; val l2 = ex * ex + ez * ez; if (l2 < 1e-9) continue
            val t = (((c.x - ax) * ex + (c.z - az) * ez) / l2).coerceIn(0.0, 1.0)
            val mx = ax + ex * t; val mz = az + ez * t; val d = (c.x - mx) * (c.x - mx) + (c.z - mz) * (c.z - mz)
            if (d < bd) { bd = d; hit = lineHit("wall", ax, az, bx, bz, c.px, c.pz, mx, mz) }
        }
        return hit
    }

    /** Hitting a pillar (pushed out along the radius) or a wall block (out of the face it came through). */
    private fun obstacleHit(c: Cycle, o: io.github.lionblaze55.holotrace.core.data.Obstacle): Hit {
        val m = 0.6
        if (o.circle) {
            var nx = c.px - o.x; var nz = c.pz - o.z; val l = hypot(nx, nz).coerceAtLeast(1e-6); nx /= l; nz /= l
            return Hit("wall", nx, nz, o.x + nx * (o.r + m), o.z + nz * (o.r + m))
        }
        val dx = c.px - o.x; val dz = c.pz - o.z
        return if (abs(dx) - (o.hx + m) > abs(dz) - (o.hz + m)) Hit("wall", sign(dx), 0.0, o.x + sign(dx) * (o.hx + m), c.z)
        else Hit("wall", 0.0, sign(dz), c.x, o.z + sign(dz) * (o.hz + m))
    }

    /**
     * Riding into the side of a raised deck: the deck the cycle ran into and the face it hit, or
     * null if it isn't clear which (then it's a crash, as before).
     */
    private fun ledgeHit(c: Cycle): Hit? {
        val a = arena ?: return null
        for (d in a.decks) {
            val h = d.heightAt(c.x, c.z)
            if (h < 0 || h - c.py <= Physics.STEP_UP || d.heightAt(c.px, c.pz) >= 0) continue
            if (d.kind == io.github.lionblaze55.holotrace.core.data.DeckKind.CIRCLE) {
                var nx = c.px - d.x; var nz = c.pz - d.z; val l = hypot(nx, nz).coerceAtLeast(1e-6); nx /= l; nz /= l
                return Hit("wall", nx, nz, d.x + nx * d.r, d.z + nz * d.r)
            }
            val dx = c.px - d.x; val dz = c.pz - d.z
            return if (abs(dx) - d.hx > abs(dz) - d.hz) Hit("wall", sign(dx), 0.0, d.x + sign(dx) * d.hx, c.z)
            else Hit("wall", 0.0, sign(dz), c.x, d.z + sign(dz) * d.hz)
        }
        return null
    }

    // ------------------------------------------------------------------ glancing
    //
    // Clipping a wall or a wake at a shallow enough angle (Physics.glanceLimit) bounces you off
    // it instead of shattering you, the way a real bike glances off a barrier:
    //
    //  - The bike's body touches before its centre gets there, so from the moment it's within
    //    Physics.GLANCE_SKIN of the wall it curves in, along an arc that brings it alongside just
    //    as it meets the wall (seeWallComing, steerArc). The path rounds off instead of kinking.
    //  - At the touch it bounces (bounce): the speed into the wall comes back out reduced by the
    //    restitution, and friction scrubs speed along it, harder for a steeper hit. So the angle it
    //    leaves at follows from the angle it came in at: a steep hit kicks it well away and slows
    //    it a lot, a skim barely changes anything.
    //  - It then curves out to that leaving angle along an arc the same size, and gets a small
    //    push away from the wall, fed in over a few ticks.
    //
    // If the bike crosses the line anyway (it turned into the wall too late to see it coming),
    // glance() puts it back alongside and bounces it the same way.

    /**
     * Tries to glance cycle [c] off [hit] after it crossed it. Returns false if the hit was too
     * steep for its speed, and it should crash.
     */
    private fun glance(c: Cycle, hit: Hit): Boolean {
        if (hit.nx == 0.0 && hit.nz == 0.0) return false
        val hx = cos(c.h); val hz = sin(c.h)
        // how directly into the surface the cycle was heading: 0 alongside, 1 head-on
        val into = -(hx * hit.nx + hz * hit.nz)
        // if it was already arcing in to this, the hit is as hard as the angle the arc began at
        val sev = if (c.arc == 1) max(into, c.arcInto) else into
        if (Math.asin(into.coerceIn(0.0, 1.0)) > Physics.glanceLimit(c.v / c.stats.vmax, c.stats.armor)) return false
        // alongside the surface, the way it was going, back on its own side
        var tx = -hit.nz; var tz = hit.nx
        if (tx * hx + tz * hz < 0) { tx = -tx; tz = -tz }
        c.h = atan2(tz, tx)
        if (!hit.safeX.isNaN()) { c.x = hit.safeX; c.z = hit.safeZ }
        else { c.x = hit.px + hit.nx * 0.45; c.z = hit.pz + hit.nz * 0.45 }
        if (c.x.isNaN() || c.z.isNaN()) { c.x = c.px; c.z = c.pz }
        // on its old level again (riding into a raised deck had lifted it onto it)
        if (!race && !c.air) { c.y = arena!!.groundAt(c.x, c.z); c.gy = c.y }
        bounce(c, hit.nx, hit.nz, hit.by, hit.px, hit.pz, sev, (c.v * 0.12).coerceIn(2.5, 8.0))
        return true
    }

    /**
     * The touch: cycle [c], now alongside the wall with normal (nx, nz), bounces off it. [into] is
     * how directly it hit (the sine of the angle it came in at). The speed into the wall comes back
     * out times [Physics.GLANCE_RESTITUTION], friction takes speed off along it, and the cycle then
     * curves out to the angle that leaves it, along an arc of radius [r].
     */
    private fun bounce(c: Cycle, nx: Double, nz: Double, by: String, x: Double, z: Double, into: Double, r: Double) {
        val sinIn = into.coerceIn(0.0, 1.0); val cosIn = sqrt(1 - sinIn * sinIn)
        val vn = c.v * sinIn; val vt = c.v * cosIn
        val vnOut = vn * Physics.GLANCE_RESTITUTION
        val vtOut = max(vt - Physics.GLANCE_FRICTION * (vn + vnOut), vt * 0.3)
        c.v = hypot(vtOut, vnOut)
        val out = atan2(vnOut, vtOut)
        // a little push away as well, fed in over the next few ticks (see Cycle.pushX)
        val kn = c.kx * nx + c.kz * nz
        if (kn < 0) { c.kx -= nx * kn; c.kz -= nz * kn }   // no knock carrying it back in
        val push = 1.0 + vnOut * 0.35
        c.pushX += nx * push; c.pushZ += nz * push
        // curve out to the leaving angle: turning the heading towards the wall's normal
        val side = if (cos(c.h) * nz - sin(c.h) * nx > 0) 1.0 else -1.0
        c.arc = 2; c.arcTo = c.h + side * out; c.arcNx = nx; c.arcNz = nz; c.arcBy = by; c.arcInto = into; c.arcT = 0.0; c.arcR = r
        // the effect, scaled by how hard it hit
        val power = (0.15 + sinIn * 1.6 + c.v / c.stats.vmax * 0.2).coerceAtMost(1.0)
        // (a feather-light touch right after another one isn't worth another burst)
        if (c.glanceT <= 0 || sinIn > 0.1) { emit(GameEvent.Glance(c.id, by, x, z, c.y, nx, nz, cos(c.arcTo), sin(c.arcTo), power)); c.glanceT = 0.15 }
    }

    /**
     * Looks ahead of cycle [c] for a wall it's about to glance off. Once its body would touch
     * (the centre within [Physics.GLANCE_SKIN] of the wall), it starts curving in along the arc
     * that brings it alongside right at the wall.
     */
    private fun seeWallComing(c: Cycle) {
        if (c.phaseT > 0 || c.invulnT > 0 || c.v < 4) return
        val hx = cos(c.h); val hz = sin(c.h)
        // far enough to see the skin at the shallowest angle anyone glances at
        val look = Physics.GLANCE_SKIN / sin(Math.toRadians(2.5)) + c.v * Physics.TICK * 2
        val (hit, dist) = rayHit(c, c.x + hx * look, c.z + hz * look) ?: return
        val into = -(hx * hit.nx + hz * hit.nz)
        if (into <= 0.005) return
        val angle = Math.asin(into.coerceIn(0.0, 1.0))
        if (angle > Physics.glanceLimit(c.v / c.stats.vmax, c.stats.armor)) return     // too steep: it'll crash
        val gap = dist * into                                             // distance to the wall along its normal
        if (gap > Physics.GLANCE_SKIN + c.v * Physics.TICK * into) return
        // the arc that turns the heading alongside over exactly that distance
        val r = max(2.0, (gap - 0.15) / (1 - cos(angle)).coerceAtLeast(1e-6))
        var tx = -hit.nz; var tz = hit.nx
        if (tx * hx + tz * hz < 0) { tx = -tx; tz = -tz }
        c.arc = 1; c.arcTo = atan2(tz, tx); c.arcNx = hit.nx; c.arcNz = hit.nz; c.arcBy = hit.by; c.arcInto = into; c.arcT = 0.0; c.arcR = r
    }

    /** Turns cycle [c] along its arc; at the end of the curve in, the bounce, and at the end of the curve out, done. */
    private fun steerArc(c: Cycle, dt: Double) {
        c.arcT += dt
        if (!c.alive || c.arcT > 1.5) { c.arc = 0; return }
        val rate = c.v / c.arcR * dt
        // steering further away from the wall than the arc wants is fine; it's done then
        val tox = cos(c.arcTo); val toz = sin(c.arcTo)
        val done = cos(c.h) * c.arcNx + sin(c.h) * c.arcNz >= tox * c.arcNx + toz * c.arcNz - 1e-4
        if (!done) {
            val d = wrapAng(c.arcTo - c.h)
            if (abs(d) > rate) { c.h += sign(d) * rate; return }
            c.h = c.arcTo
        }
        if (c.arc == 1) bounce(c, c.arcNx, c.arcNz, c.arcBy, c.x - c.arcNx * 0.5, c.z - c.arcNz * 0.5, c.arcInto, c.arcR)
        else c.arc = 0
    }

    /**
     * The nearest wall on the line from cycle [c] to (ex, ez): a wake, the deck edge or an
     * obstacle, with the distance to it. Wakes at a height the cycle would clear are skipped.
     */
    private fun rayHit(c: Cycle, ex: Double, ez: Double): Pair<Hit, Double>? {
        val x0 = c.x; val z0 = c.z; val len = hypot(ex - x0, ez - z0)
        var best = 2.0; var hit: Hit? = null
        fun consider(by: String, ax: Double, az: Double, bx: Double, bz: Double) {
            val t = segHit(x0, z0, ex, ez, ax, az, bx, bz)
            if (t < 0 || t >= best) return
            val h = lineHit(by, ax, az, bx, bz, x0, z0, x0 + (ex - x0) * t, z0 + (ez - z0) * t) ?: return
            best = t; hit = h
        }
        val top = if (c.air) 0.9 else 1.4
        fun inHeight(sy: Double): Boolean { val d = c.y - sy; return d > -1.4 && d < top }
        grid.query(min(x0, ex) - 0.1, min(z0, ez) - 0.1, max(x0, ex) + 0.1, max(z0, ez) + 0.1) { s ->
            if (!(s.owner == c.id && s.n >= c.segN - 3) && !fading(s) && inHeight((s.ay + s.by) / 2)) consider(s.owner, s.ax, s.az, s.bx, s.bz)
            false
        }
        for (o in cycles) if (o !== c && o.alive && o.emitting && inHeight((o.lpy + o.y) / 2)) consider(o.id, o.lpx, o.lpz, o.x, o.z)
        val a = arena
        if (a != null) {
            val b = a.boundary
            if (shrink >= 1.0) for (i in b.indices) { val p = b[i]; val q = b[(i + 1) % b.size]; consider("wall", p.x, p.z, q.x, q.z) }
            for (o in a.obstacles) {
                val m = 0.6
                if (o.circle) {
                    // a pillar: where the line first meets its circle (grown by the bike's half width)
                    val r = o.r + m; val dx = ex - x0; val dz = ez - z0
                    val fx = x0 - o.x; val fz = z0 - o.z
                    val qa = dx * dx + dz * dz; val qb = 2 * (fx * dx + fz * dz); val qc = fx * fx + fz * fz - r * r
                    val disc = qb * qb - 4 * qa * qc
                    if (qa > 1e-9 && disc >= 0 && qc > 0) {
                        val t = (-qb - sqrt(disc)) / (2 * qa)
                        if (t in 0.0..1.0 && t < best) {
                            val mx = x0 + dx * t; val mz = z0 + dz * t
                            best = t; hit = Hit("wall", (mx - o.x) / r, (mz - o.z) / r, mx, mz)
                        }
                    }
                } else {
                    val hx = o.hx + m; val hz = o.hz + m
                    consider("wall", o.x - hx, o.z - hz, o.x + hx, o.z - hz); consider("wall", o.x + hx, o.z - hz, o.x + hx, o.z + hz)
                    consider("wall", o.x + hx, o.z + hz, o.x - hx, o.z + hz); consider("wall", o.x - hx, o.z + hz, o.x - hx, o.z - hz)
                }
            }
        }
        val h = hit ?: return null
        return h to best * len
    }

    /**
     * A hit too steep to glance off: an Aegis shield absorbs it (and bounces you back), otherwise
     * you shatter. Armor never absorbs a hit; it makes glancing more forgiving instead.
     */
    private fun onHit(c: Cycle, by: String, ledge: Boolean) {
        if (c.shield) {
            c.shield = false; emit(GameEvent.ShieldHit(c.id))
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
        c.y = a.groundAt(bx, bz); c.gy = c.y; c.air = false; c.vy = 0.0; c.gvy = 0.0
        c.jumpT = 0.0; c.emitting = true; c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; c.invulnT = 2.0
        c.px = c.x; c.pz = c.z; c.py = c.y; c.ph = c.h; c.armor = c.stats.plates; c.boost = c.stats.boostCap * 0.6; c.item = null; c.shield = false; c.arc = 0; c.pushX = 0.0; c.pushZ = 0.0
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    /** Race respawn: back on the road a little behind where you fell, never on a gap or its ramp. */
    private fun respawn(c: Cycle) {
        val tr = track!!
        var si = (c.si - 6 + tr.n) % tr.n
        while (tr.s[si].gap || tr.s[si].noSpawn) si = (si - 1 + tr.n) % tr.n
        val s = tr.s[si]
        c.alive = true; c.x = s.x; c.z = s.z; c.y = s.y; c.h = s.h; c.si = si; c.v = c.stats.vmax * 0.55; c.kx = 0.0; c.kz = 0.0
        c.jumpT = 0.0; c.air = false; c.vy = 0.0; c.groundY = c.y; c.emitting = true; c.lpx = c.x; c.lpz = c.z; c.lpy = c.y; c.invulnT = 2.2; c.armor = c.stats.plates; c.arc = 0; c.pushX = 0.0; c.pushZ = 0.0
        c.py = c.y; c.ph = c.h; c.px = c.x; c.pz = c.z
        c.dist = s.d
        emit(GameEvent.Respawn(c.id, c.x, c.z))
    }

    /**
     * Two cycles touching. A head-on ram at speed in an arena is settled by [headOn]; otherwise they push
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
        if (head < -0.75 && rel > 30 && !race && a.invulnT <= 0 && b.invulnT <= 0) { headOn(a, b); return }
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
     * A head-on ram at speed. Each side hits with its weight (armor) times its speed; a clearly
     * harder hitter (by [Physics.RAM_EDGE]) shatters the other and rides on, battered and slowed,
     * and gets the shatter. Two even hits shatter both. So a heavy cycle wins at the same speed,
     * but a light one coming in much faster can still beat it.
     */
    private fun headOn(a: Cycle, b: Cycle) {
        val pa = a.stats.mass * (a.v + 8); val pb = b.stats.mass * (b.v + 8)
        when {
            pa > pb * Physics.RAM_EDGE -> { shatter(b, a.id); rammed(a, b, pb / pa) }
            pb > pa * Physics.RAM_EDGE -> { shatter(a, b.id); rammed(b, a, pa / pb) }
            else -> { shatter(a, b.id); shatter(b, a.id) }
        }
    }

    /** [winner] rode through a head-on ram with [other]; [share] 0..1 is how close it was. It loses speed and gets knocked back. */
    private fun rammed(winner: Cycle, other: Cycle, share: Double) {
        winner.v *= (0.85 - share * 0.45).coerceIn(0.3, 0.8)
        val dx = winner.x - other.x; val dz = winner.z - other.z; val d = hypot(dx, dz).coerceAtLeast(1e-6)
        val kick = 6 + share * 14
        winner.pushX += dx / d * kick; winner.pushZ += dz / d * kick
        winner.phaseT = maxOf(winner.phaseT, 0.4)   // a moment to recover, so its wreck can't take it too
        emit(GameEvent.Ram(winner.id, other.id, (winner.x + other.x) / 2, (winner.z + other.z) / 2, 1.0))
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
                } else if (c.v > 18) { c.vy = Physics.RAMP_V; c.air = true; c.airT = 0.0; c.jumpT = 1.0; emit(GameEvent.Launch(c.id)) }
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
