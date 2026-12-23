/*
 * A rider's view of a match hosted on someone else's phone. The host runs the real match and
 * sends snapshots about 20 times a second; this mirror applies them and fills the gaps:
 *
 *  - Other riders are drawn a little in the past, smoothly between the snapshots either side, so
 *    they never stutter. Snapshots are placed on the host's own clock (its tick count), not by
 *    when they happened to arrive, so network jitter doesn't shake them; the delay grows on a
 *    jittery connection; and after a stall they're carried on for a moment and eased back
 *    rather than jumping.
 *  - Your own cycle is predicted: it moves at once with your controls, using the same physics as
 *    the host, and is nudged toward where the host says it is. A big disagreement snaps it back.
 *
 * Only the host decides crashes, kills, pickups and laps; this side just shows them.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.net.J.d
import io.github.lionblaze55.holotrace.core.net.J.i
import io.github.lionblaze55.holotrace.core.net.J.s
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.Pickup
import io.github.lionblaze55.holotrace.core.sim.SceneState
import io.github.lionblaze55.holotrace.core.sim.Seg
import io.github.lionblaze55.holotrace.core.sim.Track
import io.github.lionblaze55.holotrace.core.sim.bankLaunch
import io.github.lionblaze55.holotrace.core.sim.segHit
import io.github.lionblaze55.holotrace.core.sim.stepMotion
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

class ClientWorld(val cfg: MatchConfig, val localId: String) : SceneState {
    override val race = cfg.mode == Mode.RACE
    override val introSeconds = cfg.introSeconds
    override val arena: Arena? = if (race) null else Arenas.byId(cfg.map)
    override val track: Track? = if (race) Track(Tracks.byId(cfg.map)) else null
    val dm = cfg.dm && !race
    val laps: Int = if (cfg.laps > 0) cfg.laps else track?.def?.laps ?: 3
    override var phase = Phase.INTRO; private set
    override var phaseT = cfg.introSeconds; private set
    override var shrink = 1.0; private set
    var round = 1; private set
    var roundT = 0.0; private set
    override val cycles: List<Cycle> = cfg.players.mapIndexed { i, p -> Cycle(p, i, Rules.computeStats(p.design.chassis, cfg.speedMul)) }
    override val pickups = ArrayList<Pickup>()
    private val byId = cycles.associateBy { it.id }

    /** Where each cycle was in recent snapshots: time, x, z, y, heading. */
    private class Sample(val t: Double, val x: Double, val z: Double, val y: Double, val h: Double)
    private val history = cycles.associate { it.id to ArrayDeque<Sample>() }
    /** The last position the host sent for each cycle. */
    private val hostPos = HashMap<String, DoubleArray>()

    /** Your predicted cycle, or null when not riding. */
    private var pred: Cycle? = null
    private var fresh = false
    private var ppx = Double.NaN; private var ppz = 0.0; private var ppy = 0.0; private var pph = 0.0
    /** Round-trip time to the host, seconds. */
    var rtt = 0.1
    /** This rider's own clock: seconds of prediction run so far. */
    var clock = 0.0; private set
    /** The [clock] time the current controls were first used; send it with them (Codec.input). */
    var inputT = 0.0; private set
    private var lastKey = ""
    /** Where the prediction had you, by [clock] time: time, x, z, heading, speed (the last two seconds). */
    private val predHist = ArrayDeque<DoubleArray>()
    /** From the latest snapshot: the clock time of the controls the host is applying, and for how long it has been. */
    private var ackSince = -1.0; private var ackFor = 0.0
    /** How far into the next prediction tick the clock is (0..1), for smooth drawing. */
    var alpha = 1.0
    /** How far in the past other riders are drawn: 110 ms, plus more on a jittery connection. */
    var interpDelay = 0.11
        private set
    /** Local time minus host time for the quickest snapshots seen (seconds), so host ticks can be placed on this clock. */
    private var clockOffset = Double.NaN
    /** How late snapshots typically arrive beyond the quickest, seconds (smoothed). */
    private var lateness = 0.0
    /** Where each other rider was last drawn (x, z, y, heading), and whether it was alive, for easing. */
    private val drawn = HashMap<String, DoubleArray>()
    private val drawnAlive = HashMap<String, Boolean>()

    fun get(id: String): Cycle? = byId[id]

    /** The host's clock time that other riders are drawn at, at local time [now] (for tests and debugging). */
    fun shownHostTime(now: Double): Double = now - interpDelay - (if (clockOffset.isNaN()) 0.0 else clockOffset)

    /**
     * Applies a snapshot received at [now] seconds. Returns the events it carried, for sounds and
     * effects; segment removals from them are already applied.
     */
    fun applySnapshot(o: JsonObject, now: Double): List<GameEvent> {
        val at = placeOnClock(o.i("tk") * Physics.TICK, now)
        phase = Phase.entries.firstOrNull { it.name == o.s("ph") } ?: phase
        phaseT = o.d("pt"); shrink = o.d("sh", 1.0); round = o.i("rd", 1); roundT = o.d("rt")
        val events = (o["e"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let { e -> Events.decode(e) } } ?: emptyList()
        for (e in events) before(e)
        ((o["a"] as? JsonObject)?.get(localId) as? JsonArray)?.let { a -> with(J) { ackSince = a.d(0); ackFor = a.d(1) } }
        (o["c"] as? JsonArray)?.forEach { readCycle(it as? JsonArray ?: return@forEach, at) }
        (o["g"] as? JsonObject)?.forEach { (id, w) -> readWake(byId[id] ?: return@forEach, w as? JsonArray ?: return@forEach) }
        (o["p"] as? JsonArray)?.let { readPickups(it) }
        correct()
        return events
    }

    /**
     * Places a snapshot of the host's time [hostT], received at [now], on our clock: by the host's tick,
     * not by when it arrived. Also works out how late snapshots tend to be, which sets [interpDelay].
     */
    private fun placeOnClock(hostT: Double, now: Double): Double {
        val off = now - hostT
        if (clockOffset.isNaN() || off < clockOffset) clockOffset = off
        else clockOffset += (off - clockOffset) * 0.002   // let it drift up if the connection slows for good
        val late = off - clockOffset
        // a single lag spike shouldn't hold everyone back for long: rise quickly, settle back within a second or two
        lateness += (minOf(late, 0.2) - lateness) * (if (late > lateness) 0.1 else 0.05)
        interpDelay = (0.1 + lateness * 1.5).coerceAtMost(0.3)
        return hostT + clockOffset
    }

    /** What event [e] changes here before the rest of its snapshot is read. */
    private fun before(e: GameEvent) {
        when (e) {
            // a new round clears everyone's wakes; a collapse removes some segments
            is GameEvent.Round -> { for (c in cycles) { c.segs.clear(); history[c.id]?.clear() }; pred = null }
            is GameEvent.Collapse -> { val rm = e.removed.toSet(); for (c in cycles) c.segs.removeAll { (c.id to it.n) in rm } }
            // back in at a spawn point: forget where they were before, so they appear there rather
            // than sweeping across from where they died
            is GameEvent.Respawn -> { history[e.id]?.clear(); drawnAlive[e.id] = false }
            // the host bounced you off a wall or another cycle: take its heading straight away (see correct())
            is GameEvent.Glance -> if (e.id == localId) hostGlanced = true
            is GameEvent.Ram -> if (e.a == localId || e.b == localId) hostGlanced = true
            else -> {}
        }
    }

    /** One cycle in a snapshot placed at [at] on our clock: [a] is the list [CycleField] describes. */
    private fun readCycle(a: JsonArray, at: Double): Unit = with(J) {
        val c = byId[a.s(CycleField.ID)] ?: return
        val x = a.d(CycleField.X); val z = a.d(CycleField.Z); val y = a.d(CycleField.Y); val h = a.d(CycleField.HEADING)
        hostPos[c.id] = doubleArrayOf(x, z, y, h)
        val past = history.getValue(c.id)
        past.addLast(Sample(at, x, z, y, h)); while (past.size > 30) past.removeFirst()

        val flags = a.i(CycleField.FLAGS)
        c.alive = CycleFlag.ALIVE.inside(flags); c.emitting = CycleFlag.EMITTING.inside(flags); c.boosting = CycleFlag.BOOSTING.inside(flags)
        c.shield = CycleFlag.SHIELD.inside(flags); c.finished = CycleFlag.FINISHED.inside(flags)
        c.dissolve = CycleFlag.DISSOLVING.inside(flags); c.air = CycleFlag.IN_AIR.inside(flags)

        c.v = a.d(CycleField.SPEED); c.vy = a.d(CycleField.RISE); c.kx = a.d(CycleField.KNOCK_X); c.kz = a.d(CycleField.KNOCK_Z)
        c.boost = a.d(CycleField.BOOST); c.steer = a.d(CycleField.STEER)
        c.lpx = a.d(CycleField.WAKE_X); c.lpz = a.d(CycleField.WAKE_Z); c.lpy = a.d(CycleField.WAKE_Y); c.segN = a.i(CycleField.WAKE_N)
        c.jumpT = a.d(CycleField.JUMP_T); c.phaseT = a.d(CycleField.PHASE_T); c.invulnT = a.d(CycleField.INVULN_T)
        c.surgeT = a.d(CycleField.SURGE_T); c.longT = a.d(CycleField.LONG_T); c.item = Snapshots.item(a.i(CycleField.ITEM))
        c.lap = a.i(CycleField.LAP); c.dist = a.d(CycleField.DISTANCE); c.place = a.i(CycleField.PLACE); c.finishT = a.d(CycleField.FINISH_T)
        c.roundWins = a.i(CycleField.ROUND_WINS); c.kills = a.i(CycleField.KILLS); c.deaths = a.i(CycleField.DEATHS)
    }

    /** Cycle [c]'s wake in a snapshot: [a] is its oldest segment's number, then the segments that are new. */
    private fun readWake(c: Cycle, a: JsonArray) = with(J) {
        val first = a.i(0)
        (a.getOrNull(1) as? JsonArray)?.forEach { new ->
            val q = new as? JsonArray ?: return@forEach
            val n = q.i(0)
            if (c.segs.isEmpty() || n > c.segs.last().n)
                c.segs.addLast(Seg(q.d(1), q.d(2), q.d(3), q.d(4), q.d(5), q.d(6), c.id, n, Physics.SEG_LEN))
        }
        while (c.segs.isNotEmpty() && c.segs.first().n < first) c.segs.removeFirst()
    }

    /** The pickups in a snapshot: number, type, x, z, y, and 1 if it's been taken. */
    private fun readPickups(all: JsonArray) = with(J) {
        pickups.clear()
        for (p in all) {
            val a = p as? JsonArray ?: continue
            pickups += Pickup(a.i(0), a.s(1) ?: "surge", a.d(2), a.d(3), a.d(4)).also { it.gone = if (a.i(5) != 0) 1.0 else 0.0 }
        }
    }

    /** Set when a snapshot says the host bounced your cycle off a wall; correct() then follows it at once. */
    private var hostGlanced = false

    /** Pulls the predicted cycle toward the host's view of it (see the file comment). */
    private fun correct() {
        val c = byId[localId] ?: return
        val hp = hostPos[localId] ?: return
        val p = pred
        if (!c.alive || phase != Phase.PLAY || p == null || !p.alive) {
            pred = Cycle(cfg.players[c.idx], c.idx, c.stats).also { q ->
                q.x = hp[0]; q.z = hp[1]; q.y = hp[2]; q.h = hp[3]; q.v = c.v; q.boost = c.boost; q.alive = c.alive; q.groundY = hp[2]
                q.si = track?.nearest(q.x, q.z, y = q.y) ?: 0; q.air = c.air; q.vy = c.vy
            }
            fresh = true; ppx = Double.NaN; predHist.clear(); fix.fill(0.0)
            return
        }
        // where the prediction had you at the moment this snapshot shows: the host has applied your
        // current controls for ackFor seconds, and you began them at ackSince on your own clock
        val rec = if (ackSince >= 0) recorded(ackSince + ackFor) else null
        if (rec != null) {
            val dx = hp[0] - rec[1]; val dz = hp[1] - rec[2]; val dh = wrapAng(hp[3] - rec[3])
            if (hypot(dx, dz) > 20) { shiftPrediction(p, dx, dz, dh, 0.0); fix[0] = 0.0; fix[1] = 0.0; fix[2] = 0.0; ppx = Double.NaN }
            else if (hostGlanced) { shiftPrediction(p, dx * 0.7, dz * 0.7, dh, 0.0); fix[0] = dx * 0.3; fix[1] = dz * 0.3; fix[2] = 0.0 }
            // the rest is eased in over the next few frames (see predict), so it never shows as a jump
            else { fix[0] = dx; fix[1] = dz; fix[2] = dh }
            shiftPrediction(p, 0.0, 0.0, 0.0, (c.v - rec[4]) * 0.3)
            p.boost += (c.boost - p.boost) * 0.3
            p.shield = c.shield; p.phaseT = c.phaseT; p.invulnT = c.invulnT; p.item = c.item; p.surgeT = c.surgeT
            if (!p.air && c.air) { p.air = true; p.vy = c.vy; p.y = hp[2] }
            p.kx = c.kx; p.kz = c.kz
            hostGlanced = false
            return
        }
        // no echo from the host (an older version): guess, carrying its position on by half the round trip
        val lat = min(0.4, rtt / 2)
        val ax = hp[0] + cos(hp[3]) * c.v * lat; val az = hp[1] + sin(hp[3]) * c.v * lat
        val err = hypot(ax - p.x, az - p.z)
        if (err > 9) { p.x = ax; p.z = az; p.h = hp[3]; ppx = Double.NaN }
        else if (hostGlanced) {
            // a bounce changes your line sharply: follow the host's heading now, and close most of the gap
            p.h = hp[3]; p.x += (ax - p.x) * 0.6; p.z += (az - p.z) * 0.6
        }
        else { p.x += (ax - p.x) * 0.12; p.z += (az - p.z) * 0.12; p.h += wrapAng(hp[3] + c.steer * c.stats.turn * lat - p.h) * 0.1 }
        p.v += (c.v - p.v) * 0.25; p.boost += (c.boost - p.boost) * 0.3
        p.shield = c.shield; p.phaseT = c.phaseT; p.invulnT = c.invulnT; p.item = c.item; p.surgeT = c.surgeT
        if (!p.air && c.air) { p.air = true; p.vy = c.vy; p.y = hp[2] }
        p.kx = c.kx; p.kz = c.kz
        hostGlanced = false
    }

    /** What's left of the latest correction (x, z, heading), eased in a little each tick. */
    private val fix = DoubleArray(3)

    /** Moves the prediction and its record together, so the next snapshot doesn't count a correction twice. */
    private fun shiftPrediction(p: Cycle, dx: Double, dz: Double, dh: Double, dv: Double) {
        p.x += dx; p.z += dz; p.h = wrapAng(p.h + dh); p.v += dv
        for (q in predHist) { q[1] += dx; q[2] += dz; q[3] = wrapAng(q[3] + dh); q[4] += dv }
    }

    /** The recorded prediction at clock time [t], or null if it's not in the record. */
    private fun recorded(t: Double): DoubleArray? {
        if (predHist.size < 2 || t < predHist.first()[0] || t > predHist.last()[0] + 0.02) return null
        var i = predHist.size - 1
        while (i > 0 && predHist[i - 1][0] > t) i--
        val b = predHist[i]; val a = predHist[maxOf(0, i - 1)]
        val f = if (b[0] > a[0]) ((t - a[0]) / (b[0] - a[0])).coerceIn(0.0, 1.0) else 1.0
        return doubleArrayOf(t, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f, a[3] + wrapAng(b[3] - a[3]) * f, a[4] + (b[4] - a[4]) * f)
    }

    /** Moves your predicted cycle on by [dt] with controls [inp]. */
    fun predict(dt: Double, inp: Input) {
        val key = "${inp.steer}|${inp.boost}|${inp.brake}|${inp.thr}|${inp.jump}|${inp.snapL}|${inp.snapR}|${inp.item}"
        if (key != lastKey) { lastKey = key; inputT = clock }
        clock += dt
        val p = pred ?: run { predHist.clear(); return }
        if (phase != Phase.PLAY) { predHist.clear(); return }
        if (fix[0] != 0.0 || fix[1] != 0.0 || fix[2] != 0.0) {
            val f = 0.15
            shiftPrediction(p, fix[0] * f, fix[1] * f, fix[2] * f, 0.0)
            for (i in 0..2) { fix[i] *= 1 - f; if (abs(fix[i]) < 1e-4) fix[i] = 0.0 }
        }
        if (fresh) { fresh = false; p.lastJump = inp.jump; p.lastSnapL = inp.snapL; p.lastSnapR = inp.snapR; p.lastItem = inp.item }
        ppx = p.x; ppz = p.z; ppy = p.y; pph = p.h
        p.input.set(inp); p.input.item = p.lastItem    // items are the host's business
        val a = arena; val tr = track
        val py = p.y
        stepMotion(p, dt, race, null, if (a != null) { q -> a.bankSlope(q.x, q.z, q.y, q.h) } else null) { q ->
            if (a != null) a.groundAt(q.x, q.z, q.y) else if (q.groundY.isNaN()) q.y else q.groundY
        }
        // under a bridge your head stops at its underside; up the side of the ramp onto it, the bank throws you
        // up as it does for the host (the host decides what else riding into a bridge's side does)
        if (a != null) a.slabAt(p.x, p.z, p.y)?.let { d ->
            if (d.covers(ppx, ppz)) {
                if (py < d.bottom) { p.y = d.bottom - io.github.lionblaze55.holotrace.core.data.Arena.CLEAR; if (p.vy > 0) p.vy = 0.0 }
            } else {
                val s = a.bankSlope(p.x, p.z, p.y, p.h)
                if (s > 0.3) bankLaunch(p, d.h, s, null)
            }
        }
        p.ledge = false
        if (tr != null) keepOnRoad(p, tr)
        stopAtWakes(p)
        predHist.addLast(doubleArrayOf(clock, p.x, p.z, p.h, p.v)); while (predHist.size > 150) predHist.removeFirst()
    }

    /**
     * Keeps your predicted cycle out of the walls of light. The host decides how you bounce (and
     * whether you shatter), but its answer takes a moment to arrive; until then, rather than
     * showing you riding through a wall, the prediction stops short of it and turns along it.
     */
    private fun stopAtWakes(p: Cycle) {
        if (ppx.isNaN() || p.phaseT > 0 || p.invulnT > 0) return
        val x0 = ppx; val z0 = ppz; val x1 = p.x; val z1 = p.z
        if (x0 == x1 && z0 == z1) return
        val minx = min(x0, x1) - 0.1; val maxx = max(x0, x1) + 0.1; val minz = min(z0, z1) - 0.1; val maxz = max(z0, z1) + 0.1
        var best = 2.0; var ax = 0.0; var az = 0.0; var bx = 0.0; var bz = 0.0
        val me = byId[localId]
        for (c in cycles) {
            val segs = c.segs
            for (i in segs.indices) {
                val g = segs[i]
                if (i == 0) continue                                               // the oldest piece is sizzling away
                if (c === me && g.n >= c.segN - Physics.OWN_WAKE_FREE) continue   // right behind you
                if (max(g.ax, g.bx) < minx || min(g.ax, g.bx) > maxx || max(g.az, g.bz) < minz || min(g.az, g.bz) > maxz) continue
                if (!Physics.wakeBlocks(p.y, (g.ay + g.by) / 2, p.air)) continue
                val t = segHit(x0, z0, x1, z1, g.ax, g.az, g.bx, g.bz)
                if (t >= 0 && t < best) { best = t; ax = g.ax; az = g.az; bx = g.bx; bz = g.bz }
            }
        }
        if (best > 1.0) return
        p.x = x0 + (x1 - x0) * best * 0.8; p.z = z0 + (z1 - z0) * best * 0.8
        // along the wall, the way it was going
        val l = hypot(bx - ax, bz - az); if (l < 1e-6) return
        var tx = (bx - ax) / l; var tz = (bz - az) / l
        if (tx * cos(p.h) + tz * sin(p.h) < 0) { tx = -tx; tz = -tz }
        p.h = kotlin.math.atan2(tz, tx)
    }

    /** A light version of the host's road rules for the prediction: follow the road's height and stay inside its edges. */
    private fun keepOnRoad(c: Cycle, tr: Track) {
        c.si = tr.nearest(c.x, c.z, c.si)
        val s = tr.s[c.si]
        val along = tr.along(c.x, c.z, c.si); val lat = tr.lat(c.x, c.z, c.si)
        val g = tr.groundAt(c.si, along, lat)
        c.groundY = if (s.gap) g - 80 else g
        val lim = s.hw - 1.1
        if (abs(lat) > lim) { val sg = sign(lat); val over = abs(lat) - lim; c.x -= s.nx * over * sg; c.z -= s.nz * over * sg }
    }

    /** Sets every cycle's drawn position for time [now] (seconds, same clock as [applySnapshot]). */
    fun prepareRender(now: Double) {
        val t = now - interpDelay
        for (c in cycles) {
            val p = pred
            if (c.id == localId && p != null && c.alive && phase == Phase.PLAY) {
                val al = if (ppx.isNaN()) 1.0 else alpha
                val bx = if (ppx.isNaN()) p.x else ppx; val bz = if (ppx.isNaN()) p.z else ppz; val by = if (ppx.isNaN()) p.y else ppy; val bh = if (ppx.isNaN()) p.h else pph
                c.rx = bx + (p.x - bx) * al; c.rz = bz + (p.z - bz) * al; c.ry = by + (p.y - by) * al; c.rh = bh + wrapAng(p.h - bh) * al
                c.steer = p.steer; c.v = p.v; c.vy = p.vy; c.jumpT = p.jumpT
                c.x = c.rx; c.z = c.rz; c.y = c.ry; c.h = c.rh
                continue
            }
            val b = history.getValue(c.id)
            val hp = hostPos[c.id]
            if (b.isEmpty()) { if (hp != null) { c.rx = hp[0]; c.rz = hp[1]; c.ry = hp[2]; c.rh = hp[3] }; c.x = c.rx; c.z = c.rz; c.y = c.ry; c.h = c.rh; continue }
            var i = b.size - 1
            while (i > 0 && b[i - 1].t > t) i--
            val B = b[i]; val A = b[max(0, i - 1)]
            var k = if (B.t == A.t) 1.0 else (t - A.t) / (B.t - A.t)
            var tx: Double; var tz: Double; var ty: Double; var th: Double
            if (k > 1) {
                // past the newest snapshot (a stall): carry on along the heading for a moment
                val ex = min(0.3, t - B.t)
                tx = B.x + cos(B.h) * c.v * ex; tz = B.z + sin(B.h) * c.v * ex; ty = B.y; th = B.h
            } else {
                k = max(0.0, k)
                tx = A.x + (B.x - A.x) * k; tz = A.z + (B.z - A.z) * k; ty = A.y + (B.y - A.y) * k; th = A.h + wrapAng(B.h - A.h) * k
            }
            // ease toward that, so a late snapshot doesn't make it jump; a respawn or a big gap cuts straight there
            val d = drawn[c.id]
            if (d != null && drawnAlive[c.id] == true && c.alive && hypot(tx - d[0], tz - d[1]) < 15) {
                val e = 0.4
                tx = d[0] + (tx - d[0]) * e; tz = d[1] + (tz - d[1]) * e; ty = d[2] + (ty - d[2]) * e; th = d[3] + wrapAng(th - d[3]) * e
            }
            drawn[c.id] = doubleArrayOf(tx, tz, ty, th); drawnAlive[c.id] = c.alive
            c.rx = tx; c.rz = tz; c.ry = ty; c.rh = th
            c.x = c.rx; c.z = c.rz; c.y = c.ry; c.h = c.rh
        }
    }

    /** Standings now, best first, for the HUD (the host sends the real results at the end). */
    fun standings(): List<Cycle> = when {
        dm -> cycles.sortedWith(compareByDescending<Cycle> { it.kills }.thenBy { it.deaths })
        !race -> cycles.sortedWith(compareByDescending<Cycle> { it.roundWins }.thenByDescending { it.kills })
        else -> cycles.sortedWith { a, b -> when {
            a.finished && b.finished -> a.place.compareTo(b.place); a.finished -> -1; b.finished -> 1
            else -> (b.lap * 100000 + b.dist).compareTo(a.lap * 100000 + a.dist)
        } }
    }
}
