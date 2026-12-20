/*
 * A rider's view of a match hosted on someone else's phone. The host runs the real match and
 * sends snapshots about 20 times a second; this mirror applies them and fills the gaps:
 *
 *  - Other riders are drawn a little in the past (110 ms), smoothly between the snapshots either
 *    side, so they never stutter.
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
import io.github.lionblaze55.holotrace.core.sim.Pickup
import io.github.lionblaze55.holotrace.core.sim.SceneState
import io.github.lionblaze55.holotrace.core.sim.Seg
import io.github.lionblaze55.holotrace.core.sim.Track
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
    override val cycles: List<Cycle> = cfg.players.mapIndexed { i, p -> Cycle(p, i, Rules.computeStats(p.design.chassis, p.tune, cfg.stock, cfg.speedMul)) }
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
    /** How far into the next prediction tick the clock is (0..1), for smooth drawing. */
    var alpha = 1.0
    private val interpDelay = 0.11

    fun get(id: String): Cycle? = byId[id]

    /**
     * Applies a snapshot received at [now] seconds. Returns the events it carried, for sounds and
     * effects; segment removals from them are already applied.
     */
    fun applySnapshot(o: JsonObject, now: Double): List<GameEvent> {
        phase = Phase.entries.firstOrNull { it.name == o.s("ph") } ?: phase
        phaseT = o.d("pt"); shrink = o.d("sh", 1.0); round = o.i("rd", 1); roundT = o.d("rt")
        val events = (o["e"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let { e -> Events.decode(e) } } ?: emptyList()
        // a new round clears everyone's wakes; a collapse removes some segments
        for (e in events) when (e) {
            is GameEvent.Round -> { for (c in cycles) { c.segs.clear(); history[c.id]?.clear() }; pred = null }
            is GameEvent.Collapse -> { val rm = e.removed.toSet(); for (c in cycles) c.segs.removeAll { (c.id to it.n) in rm } }
            // the host bounced you off a wall: take its heading straight away (see correct())
            is GameEvent.Glance -> if (e.id == localId) hostGlanced = true
            else -> {}
        }
        (o["c"] as? JsonArray)?.forEach { el ->
            val a = el as? JsonArray ?: return@forEach
            val c = byId[a.s(0)] ?: return@forEach
            with(J) {
                val fl = a.i(6)
                hostPos[c.id] = doubleArrayOf(a.d(1), a.d(2), a.d(3), a.d(4))
                c.v = a.d(5); c.alive = fl and 1 != 0; c.emitting = fl and 2 != 0; c.boosting = fl and 4 != 0; c.shield = fl and 8 != 0
                c.finished = fl and 16 != 0; c.dissolve = fl and 32 != 0; c.air = fl and 64 != 0
                c.boost = a.d(7); c.steer = a.d(8); c.lpx = a.d(9); c.lpz = a.d(10); c.lpy = a.d(11); c.segN = a.i(12); c.lap = a.i(13); c.dist = a.d(14)
                c.jumpT = a.d(15); c.phaseT = a.d(16); c.invulnT = a.d(17); c.surgeT = a.d(18); c.item = Snapshots.item(a.i(19)); c.roundWins = a.i(20); c.kills = a.i(21)
                c.longT = a.d(22); c.place = a.i(23); c.kx = a.d(24); c.kz = a.d(25); c.armor = a.i(26); c.vy = a.d(27); c.deaths = a.i(28); c.finishT = a.d(29)
                val hst = history.getValue(c.id)
                hst.addLast(Sample(now, a.d(1), a.d(2), a.d(3), a.d(4))); while (hst.size > 30) hst.removeFirst()
            }
        }
        (o["g"] as? JsonObject)?.forEach { (id, el) ->
            val c = byId[id] ?: return@forEach
            val a = el as? JsonArray ?: return@forEach
            val first = with(J) { a.i(0) }
            (a.getOrNull(1) as? JsonArray)?.forEach { se ->
                val q = se as? JsonArray ?: return@forEach
                with(J) {
                    val n = q.i(0)
                    if (c.segs.isEmpty() || n > c.segs.last().n) c.segs.addLast(Seg(q.d(1), q.d(2), q.d(3), q.d(4), q.d(5), q.d(6), c.id, n, 1.6))
                }
            }
            while (c.segs.isNotEmpty() && c.segs.first().n < first) c.segs.removeFirst()
        }
        (o["p"] as? JsonArray)?.let { ps ->
            pickups.clear()
            for (el in ps) { val a = el as? JsonArray ?: continue; with(J) { pickups += Pickup(a.i(0), a.s(1) ?: "surge", a.d(2), a.d(3), a.d(4)).also { it.gone = if (a.i(5) != 0) 1.0 else 0.0 } } }
        }
        correct()
        return events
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
                q.si = track?.nearest(q.x, q.z) ?: 0; q.air = c.air; q.vy = c.vy
            }
            fresh = true; ppx = Double.NaN
            return
        }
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

    /** Moves your predicted cycle on by [dt] with controls [inp]. */
    fun predict(dt: Double, inp: Input) {
        val p = pred ?: return
        if (phase != Phase.PLAY) return
        if (fresh) { fresh = false; p.lastJump = inp.jump; p.lastSnapL = inp.snapL; p.lastSnapR = inp.snapR; p.lastItem = inp.item }
        ppx = p.x; ppz = p.z; ppy = p.y; pph = p.h
        p.input.set(inp); p.input.item = p.lastItem    // items are the host's business
        val a = arena; val tr = track
        stepMotion(p, dt, race, null) { q -> if (a != null) a.groundAt(q.x, q.z) else if (q.groundY.isNaN()) q.y else q.groundY }
        p.ledge = false
        if (tr != null) keepOnRoad(p, tr)
        stopAtWakes(p)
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
                if (c === me && g.n >= c.segN - 3) continue                       // right behind you
                if (max(g.ax, g.bx) < minx || min(g.ax, g.bx) > maxx || max(g.az, g.bz) < minz || min(g.az, g.bz) > maxz) continue
                if (abs(p.y - (g.ay + g.by) / 2) > 1.4) continue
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
            if (k > 1) {
                // past the newest snapshot: carry on along the heading for a moment
                val ex = min(0.15, t - B.t)
                c.rx = B.x + cos(B.h) * c.v * ex; c.rz = B.z + sin(B.h) * c.v * ex; c.ry = B.y; c.rh = B.h
            } else {
                k = max(0.0, k)
                c.rx = A.x + (B.x - A.x) * k; c.rz = A.z + (B.z - A.z) * k; c.ry = A.y + (B.y - A.y) * k; c.rh = A.h + wrapAng(B.h - A.h) * k
            }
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
