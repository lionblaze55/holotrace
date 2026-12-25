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
import io.github.lionblaze55.holotrace.core.sim.bridgeHit
import io.github.lionblaze55.holotrace.core.sim.segHit
import io.github.lionblaze55.holotrace.core.sim.headingAlong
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

    /** A cycle's position and heading. */
    private class Spot(val x: Double, val z: Double, val y: Double, val h: Double) {
        /** The spot [k] of the way from here to [o] (0 to 1), turning the short way round. */
        fun towards(o: Spot, k: Double) = Spot(x + (o.x - x) * k, z + (o.z - z) * k, y + (o.y - y) * k, h + wrapAng(o.h - h) * k)
    }

    /** Where each cycle was at time [t], in recent snapshots. */
    private class Sample(val t: Double, val at: Spot)
    private val history = cycles.associate { it.id to ArrayDeque<Sample>() }
    /** The last position the host sent for each cycle. */
    private val hostPos = HashMap<String, Spot>()

    /** Your predicted cycle, or null when not riding. */
    private var pred: Cycle? = null
    private var fresh = false
    /** Where the prediction was a tick ago, or null just after it's been moved somewhere else. */
    private var prev: Spot? = null
    /** Round-trip time to the host, seconds. */
    var rtt = 0.1
    /** This rider's own clock: seconds of prediction run so far. */
    var clock = 0.0; private set
    /** The [clock] time the current controls were first used; send it with them (Codec.input). */
    var inputT = 0.0; private set
    private var lastKey = ""
    /** Where the prediction had you at [clock] time [t], and how fast. */
    private class Past(val t: Double, var x: Double, var z: Double, var h: Double, var v: Double)
    /** The last two seconds of the prediction, oldest first. */
    private val predHist = ArrayDeque<Past>()
    /** From the latest snapshot: the clock time of the controls the host is applying, and for how long it has been. */
    private var ackSince = -1.0
    private var ackFor = 0.0
    /** How far into the next prediction tick the clock is (0..1), for smooth drawing. */
    var alpha = 1.0
    /** How far in the past other riders are drawn: 110 ms, plus more on a jittery connection. */
    var interpDelay = 0.11
        private set
    /** Local time minus host time for the quickest snapshots seen (seconds), so host ticks can be placed on this clock. */
    private var clockOffset = Double.NaN
    /** How late snapshots typically arrive beyond the quickest, seconds (smoothed). */
    private var lateness = 0.0
    /** Where each other rider was last drawn, and whether it was alive, for easing. */
    private val drawn = HashMap<String, Spot>()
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
        phaseT = o.d("pt")
        round = o.i("rd", 1); roundT = o.d("rt")
        shrink = o.d("sh", 1.0)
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
            is GameEvent.Round -> {
                for (c in cycles) { c.segs.clear(); history[c.id]?.clear() }
                pred = null
            }
            is GameEvent.Collapse -> {
                val gone = e.removed.toSet()
                for (c in cycles) c.segs.removeAll { (c.id to it.n) in gone }
            }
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
        val spot = Spot(a.d(CycleField.X), a.d(CycleField.Z), a.d(CycleField.Y), a.d(CycleField.HEADING))
        hostPos[c.id] = spot
        val past = history.getValue(c.id)
        past.addLast(Sample(at, spot))
        while (past.size > 30) past.removeFirst()

        val flags = a.i(CycleField.FLAGS)
        c.alive = CycleFlag.ALIVE.inside(flags)
        c.emitting = CycleFlag.EMITTING.inside(flags)
        c.dissolve = CycleFlag.DISSOLVING.inside(flags)
        c.boosting = CycleFlag.BOOSTING.inside(flags)
        c.shield = CycleFlag.SHIELD.inside(flags)
        c.air = CycleFlag.IN_AIR.inside(flags)
        c.finished = CycleFlag.FINISHED.inside(flags)

        // how it's moving
        c.v = a.d(CycleField.SPEED); c.vy = a.d(CycleField.RISE)
        c.kx = a.d(CycleField.KNOCK_X); c.kz = a.d(CycleField.KNOCK_Z)
        c.steer = a.d(CycleField.STEER)
        c.boost = a.d(CycleField.BOOST)
        // where its wake ends
        c.lpx = a.d(CycleField.WAKE_X); c.lpz = a.d(CycleField.WAKE_Z); c.lpy = a.d(CycleField.WAKE_Y)
        c.segN = a.i(CycleField.WAKE_N)
        // pickups and protection
        c.item = Snapshots.item(a.i(CycleField.ITEM))
        c.surgeT = a.d(CycleField.SURGE_T); c.longT = a.d(CycleField.LONG_T)
        c.phaseT = a.d(CycleField.PHASE_T); c.invulnT = a.d(CycleField.INVULN_T)
        c.jumpT = a.d(CycleField.JUMP_T)
        // score
        c.lap = a.i(CycleField.LAP); c.dist = a.d(CycleField.DISTANCE)
        c.place = a.i(CycleField.PLACE); c.finishT = a.d(CycleField.FINISH_T)
        c.roundWins = a.i(CycleField.ROUND_WINS)
        c.kills = a.i(CycleField.KILLS); c.deaths = a.i(CycleField.DEATHS)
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
        val host = hostPos[localId] ?: return
        val p = pred
        if (!c.alive || phase != Phase.PLAY || p == null || !p.alive) {
            startPredicting(c, host)
            return
        }
        // where the prediction had you at the moment this snapshot shows: the host has applied your
        // current controls for ackFor seconds, and you began them at ackSince on your own clock
        val then = if (ackSince >= 0) recorded(ackSince + ackFor) else null
        if (then != null) correctFrom(p, then, host, c.v) else follow(p, c, host)
        p.boost += (c.boost - p.boost) * 0.3
        p.item = c.item; p.shield = c.shield
        p.surgeT = c.surgeT; p.phaseT = c.phaseT; p.invulnT = c.invulnT
        if (!p.air && c.air) { p.air = true; p.vy = c.vy; p.y = host.y }
        p.kx = c.kx; p.kz = c.kz
        hostGlanced = false
    }

    /** Begins predicting afresh from where the host has you ([host]). */
    private fun startPredicting(c: Cycle, host: Spot) {
        pred = Cycle(cfg.players[c.idx], c.idx, c.stats).also { q ->
            q.x = host.x; q.z = host.z; q.h = host.h
            q.y = host.y; q.groundY = host.y
            q.v = c.v; q.vy = c.vy
            q.boost = c.boost
            q.alive = c.alive; q.air = c.air
            q.si = track?.nearest(q.x, q.z, y = q.y) ?: 0
        }
        fresh = true
        prev = null
        predHist.clear()
        setFix(0.0, 0.0, 0.0)
    }

    /** Corrects the prediction by how far out it was: it had you at [then] when the host had you at [host], going at [speed]. */
    private fun correctFrom(p: Cycle, then: Past, host: Spot, speed: Double) {
        val dx = host.x - then.x; val dz = host.z - then.z
        val dh = wrapAng(host.h - then.h)
        if (hypot(dx, dz) > 20) {
            shiftPrediction(p, dx, dz, dh, 0.0)
            setFix(0.0, 0.0, 0.0)
            prev = null
        } else if (hostGlanced) {
            shiftPrediction(p, dx * 0.7, dz * 0.7, dh, 0.0)
            setFix(dx * 0.3, dz * 0.3, 0.0)
        } else {
            // eased in over the next few frames (see predict), so it never shows as a jump
            setFix(dx, dz, dh)
        }
        shiftPrediction(p, 0.0, 0.0, 0.0, (speed - then.v) * 0.3)
    }

    /**
     * With nothing to compare against yet (the first moments, or after a long stall), follows the
     * host's position, carried on by half the round trip.
     */
    private fun follow(p: Cycle, c: Cycle, host: Spot) {
        val lat = min(0.4, rtt / 2)
        val ax = host.x + cos(host.h) * c.v * lat; val az = host.z + sin(host.h) * c.v * lat
        if (hostGlanced || hypot(ax - p.x, az - p.z) > 9) {
            p.x = ax; p.z = az; p.h = host.h
            prev = null
        } else {
            p.x += (ax - p.x) * 0.12; p.z += (az - p.z) * 0.12
            p.h += wrapAng(host.h + c.steer * c.stats.turn * lat - p.h) * 0.1
        }
        p.v += (c.v - p.v) * 0.25
    }

    /** What's left of the latest correction, eased in a little each tick. */
    private var fixX = 0.0
    private var fixZ = 0.0
    private var fixH = 0.0

    private fun setFix(x: Double, z: Double, h: Double) { fixX = x; fixZ = z; fixH = h }

    /** Eases in a little of the latest correction. */
    private fun easeFix(p: Cycle) {
        if (fixX == 0.0 && fixZ == 0.0 && fixH == 0.0) return
        val f = 0.15
        shiftPrediction(p, fixX * f, fixZ * f, fixH * f, 0.0)
        fun rest(v: Double) = (v * (1 - f)).let { if (abs(it) < 1e-4) 0.0 else it }
        setFix(rest(fixX), rest(fixZ), rest(fixH))
    }

    /** Moves the prediction and its record together, so the next snapshot doesn't count a correction twice. */
    private fun shiftPrediction(p: Cycle, dx: Double, dz: Double, dh: Double, dv: Double) {
        p.x += dx; p.z += dz
        p.h = wrapAng(p.h + dh)
        p.v += dv
        for (q in predHist) {
            q.x += dx; q.z += dz
            q.h = wrapAng(q.h + dh)
            q.v += dv
        }
    }

    /** The recorded prediction at clock time [t], or null if it's not in the record. */
    private fun recorded(t: Double): Past? {
        if (predHist.size < 2 || t < predHist.first().t || t > predHist.last().t + 0.02) return null
        var i = predHist.size - 1
        while (i > 0 && predHist[i - 1].t > t) i--
        val b = predHist[i]; val a = predHist[maxOf(0, i - 1)]
        val f = if (b.t > a.t) ((t - a.t) / (b.t - a.t)).coerceIn(0.0, 1.0) else 1.0
        return Past(t, a.x + (b.x - a.x) * f, a.z + (b.z - a.z) * f, a.h + wrapAng(b.h - a.h) * f, a.v + (b.v - a.v) * f)
    }

    /** Moves your predicted cycle on by [dt] with controls [inp]. */
    fun predict(dt: Double, inp: Input) {
        val key = "${inp.steer}|${inp.boost}|${inp.brake}|${inp.thr}|${inp.jump}|${inp.snapL}|${inp.snapR}|${inp.item}"
        if (key != lastKey) { lastKey = key; inputT = clock }
        clock += dt
        val p = pred ?: run { predHist.clear(); return }
        if (phase != Phase.PLAY) { predHist.clear(); return }
        easeFix(p)
        p.input.set(inp)
        if (fresh) { fresh = false; p.ignorePresses() }
        p.input.item = p.lastItem    // items are the host's business
        val from = Spot(p.x, p.z, p.y, p.h)
        prev = from
        val a = arena; val tr = track
        stepMotion(p, dt, race, null, if (a != null) { q -> a.bankSlope(q.x, q.z, q.y, q.h) } else null) { q ->
            if (a != null) a.groundAt(q.x, q.z, q.y) else if (q.groundY.isNaN()) q.y else q.groundY
        }
        // bridges work as they do for the host, except that the host decides what riding into one's side does
        if (a != null) bridgeHit(p, a, from.x, from.z, from.y, null)
        p.ledge = false
        if (tr != null) keepOnRoad(p, tr)
        stopAtWakes(p, from)
        predHist.addLast(Past(clock, p.x, p.z, p.h, p.v))
        while (predHist.size > 150) predHist.removeFirst()
    }

    /**
     * Keeps your predicted cycle out of the walls of light. The host decides how you bounce (and
     * whether you shatter), but its answer takes a moment to arrive; until then, rather than
     * showing you riding through a wall, the prediction stops short of it and turns along it.
     */
    private fun stopAtWakes(p: Cycle, from: Spot) {
        if (p.phaseT > 0 || p.invulnT > 0) return
        val x0 = from.x; val z0 = from.z
        val x1 = p.x; val z1 = p.z
        if (x0 == x1 && z0 == z1) return
        val minx = min(x0, x1) - 0.1; val maxx = max(x0, x1) + 0.1
        val minz = min(z0, z1) - 0.1; val maxz = max(z0, z1) + 0.1
        var first = 2.0
        var wall: Seg? = null
        val me = byId[localId]
        for (c in cycles) for (i in c.segs.indices) {
            val g = c.segs[i]
            if (i == 0) continue                                               // the oldest piece is sizzling away
            if (c === me && g.n >= c.segN - Physics.OWN_WAKE_FREE) continue   // right behind you
            if (max(g.ax, g.bx) < minx || min(g.ax, g.bx) > maxx || max(g.az, g.bz) < minz || min(g.az, g.bz) > maxz) continue
            if (!Physics.wakeBlocks(p.y, (g.ay + g.by) / 2, p.air)) continue
            val t = segHit(x0, z0, x1, z1, g.ax, g.az, g.bx, g.bz)
            if (t >= 0 && t < first) { first = t; wall = g }
        }
        val w = wall ?: return
        p.x = x0 + (x1 - x0) * first * 0.8; p.z = z0 + (z1 - z0) * first * 0.8
        if (hypot(w.bx - w.ax, w.bz - w.az) > 1e-6) p.h = headingAlong(w.bx - w.ax, w.bz - w.az, p.h)
    }

    /** A light version of the host's road rules for the prediction: follow the road's height and stay inside its edges. */
    private fun keepOnRoad(c: Cycle, tr: Track) {
        c.si = tr.nearest(c.x, c.z, c.si)
        val s = tr.s[c.si]
        val along = tr.along(c.x, c.z, c.si); val lat = tr.lat(c.x, c.z, c.si)
        val g = tr.groundAt(c.si, along, lat)
        c.groundY = if (s.gap) g - 80 else g
        val lim = s.hw - 1.1
        if (abs(lat) > lim) {
            val over = (abs(lat) - lim) * sign(lat)
            c.x -= s.nx * over; c.z -= s.nz * over
        }
    }

    /** Sets every cycle's drawn position for time [now] (seconds, same clock as [applySnapshot]). */
    fun prepareRender(now: Double) {
        val p = pred
        for (c in cycles) {
            if (c.id == localId && p != null && c.alive && phase == Phase.PLAY) {
                val here = Spot(p.x, p.z, p.y, p.h)
                c.steer = p.steer
                c.v = p.v; c.vy = p.vy; c.jumpT = p.jumpT
                show(c, prev?.towards(here, alpha) ?: here)
            } else shownAt(c, now - interpDelay)?.let { show(c, it) }
        }
    }

    private fun show(c: Cycle, at: Spot) {
        c.drawAt(at.x, at.z, at.y, at.h)
        c.x = at.x; c.z = at.z; c.y = at.y; c.h = at.h
    }

    /** Where to draw another rider's cycle at time [t], between the snapshots either side of it. */
    private fun shownAt(c: Cycle, t: Double): Spot? {
        val past = history.getValue(c.id)
        if (past.isEmpty()) return hostPos[c.id]
        var i = past.size - 1
        while (i > 0 && past[i - 1].t > t) i--
        val after = past[i]; val before = past[max(0, i - 1)]
        val k = if (after.t == before.t) 1.0 else (t - before.t) / (after.t - before.t)
        val spot = if (k > 1) {
            // past the newest snapshot (a stall): carry on along the heading for a moment
            val far = c.v * min(0.3, t - after.t)
            val a = after.at
            Spot(a.x + cos(a.h) * far, a.z + sin(a.h) * far, a.y, a.h)
        } else before.at.towards(after.at, max(0.0, k))
        // ease toward that, so a late snapshot doesn't make it jump; a respawn or a big gap cuts straight there
        val last = drawn[c.id]
        val ease = last != null && drawnAlive[c.id] == true && c.alive && hypot(spot.x - last.x, spot.z - last.z) < 15
        val eased = if (ease) last!!.towards(spot, 0.4) else spot
        drawn[c.id] = eased
        drawnAlive[c.id] = c.alive
        return eased
    }

    /** Standings now, best first, for the HUD (the host sends the real results at the end). */
    fun standings(): List<Cycle> = when {
        dm -> cycles.sortedWith(compareByDescending<Cycle> { it.kills }.thenBy { it.deaths })
        !race -> cycles.sortedWith(compareByDescending<Cycle> { it.roundWins }.thenByDescending { it.kills })
        else -> cycles.sortedWith { a, b -> when {
            a.finished && b.finished -> a.place.compareTo(b.place)
            a.finished -> -1
            b.finished -> 1
            else -> (b.lap * 100000 + b.dist).compareTo(a.lap * 100000 + a.dist)
        } }
    }
}
