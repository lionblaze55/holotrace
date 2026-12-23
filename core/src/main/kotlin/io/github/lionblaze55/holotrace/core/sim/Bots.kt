/*
 * The bots: how a computer rider decides where to steer. Each tick a bot imagines a handful of
 * steering choices a little way ahead (probe) and picks the one that stays clear longest, with
 * nudges towards rivals, pickups and the racing line. A part of the match (Game.kt).
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.util.clamp
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Result of a probe: how long the path stayed clear ([t]), where it ended and how much it ran along the road edge ([pen]). */
internal class Probe(val t: Double, val h: Double, val x: Double, val z: Double, val pen: Double)

/**
 * Imagines driving [c] with a fixed [steer] for [horizon] seconds (then straight on for [ext]
 * more) and reports how long until it would hit something.
 */
internal fun Game.probe(c: Cycle, steer: Double, horizon: Double, dtStep: Double, brake: Boolean, ext: Double): Probe {
    var x = c.x; var z = c.z; var h = c.h
    val v = max(c.v * (if (brake) 0.7 else 1.0), c.stats.vmax * 0.42)
    val tr = Physics.turnRate(c.stats, v) * (if (brake) 1.35 else 1.0)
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
                val g = a.groundAt(nx, nz, yy)
                if (g - yy > Physics.STEP_UP && !c.air) return Probe(t - dtStep, h, x, z, penalty)
                if (!c.air) yy = g
            }
        } else {
            val trk = track!!
            si = trk.nearest(nx, nz, si)
            // the rails crash you like a wall if you hit them too steeply: riding into one ends the path,
            // and running close along it counts against it
            val lat = abs(trk.lat(nx, nz, si))
            if (lat > trk.s[si].hw - 1.1) return Probe(t - dtStep, h, x, z, penalty)
            if (lat > trk.s[si].hw - 2.2) penalty += dtStep * 1.5
            // blockades count as walls, unless we're already in the air over a low one
            for (b in trk.blockNear[si]) if ((!c.air || b.tall) && abs(trk.lat(nx, nz, b.i) - b.lat) < b.w / 2 + 2.2) return Probe(t - dtStep, h, x, z, penalty)
        }
        // wakes count as if riding even in the air: a bot that plans on landing first leaves itself room
        if (c.phaseT <= dtStep * 2) {
            val x0 = x; val z0 = z
            var hit = grid.query(min(x0, nx) - 1, min(z0, nz) - 1, max(x0, nx) + 1, max(z0, nz) + 1) { s ->
                !(s.owner == c.id && s.n >= c.segN - 4) && Physics.wakeBlocks(yy, (s.ay + s.by) / 2, false) && segHit(x0, z0, nx, nz, s.ax, s.az, s.bx, s.bz) >= 0
            }
            if (!hit) for (o in cycles) {
                if (o === c || !o.alive || !o.emitting || !Physics.wakeBlocks(yy, o.y, false)) continue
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
internal fun Game.botThink(c: Cycle, dt: Double) {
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
            // a blockade coming up: head for the middle of the open lane beside it instead
            val near = (c.v * 1.4 + 10) / tr.step
            var nb: BlockAt? = null; var nd = 1e9
            for (b in tr.blocks) { val d = ((b.i - c.si + tr.n) % tr.n).toDouble(); if (d in 1.0..near && d < nd) { nd = d; nb = b } }
            if (nb != null) {
                val q = tr.s[nb.i]; val side = if (nb.lat >= 0) 1.0 else -1.0
                val lane = (-side * q.hw + (nb.lat - side * nb.w / 2)) / 2
                aimX = q.x + q.nx * lane; aimZ = q.z + q.nz * lane; aimW = 2.2
            }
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
            // brake for the tightest corner in the next second or so if we're over its speed
            run {
                val tr = track!!
                val reach = ((c.v * (0.6 + 0.5 * sk) + 25) / tr.step).toInt()
                var tight = 0.0
                for (k in 2..reach) tight = max(tight, abs(tr.s[(c.si + k) % tr.n].curv))
                ai.brake = c.v > Physics.cornerSpeed(c.stats, tight) * (1.08 - 0.08 * sk) && botRng.nextDouble() < 0.5 + 0.5 * sk
            }
            // no clear way through what's ahead (a chicane, say): slow down to make the turns
            if (bestFree < 0.75 && botRng.nextDouble() < 0.5 + 0.5 * sk) { ai.brake = true; ai.boost = false }
            // never lift for a gap's ramp: too slow and the ramp won't launch you
            val trk = track!!
            if ((0 until 35).any { trk.s[(c.si + it) % trk.n].gap }) { ai.brake = false; if (c.v < c.stats.vmax * 0.8) ai.boost = true }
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
    if (race && !c.air) gateJump(c)
    c.input.steer = ai.steer; c.input.boost = ai.boost; c.input.brake = ai.brake
    if (ai.jumpWant) { c.input.jump++; ai.jumpWant = false }
    if (ai.itemWant) { c.input.item++; ai.itemWant = false }
}

/**
 * Races: jumps a low blockade it's about to hit and can't steer round, checked every
 * tick so the take-off is on time.
 * Each one is decided once; weaker bots sometimes miss the moment.
 */
internal fun Game.gateJump(c: Cycle) {
    val tr = track!!; val ai = c.ai
    fun ahead(i: Int) = ((i - c.si + tr.n) % tr.n) * tr.step
    var gate = -1
    // a block dead ahead that steering won't get round in time: jump it
    // (only at the last moment: a jump lasts about 40 m, so jumping early in a chicane lands on the next block)
    // (a tall one can't be jumped: steering round it is the only way)
    for (b in tr.blocks) if (!b.tall && ahead(b.i) in 5.0..8.0 && abs(tr.lat(c.x, c.z, b.i) - b.lat) < b.w / 2 + 0.8) gate = b.i
    // forget the last one once it's behind, so the same blockade gets jumped again next lap
    if (gate < 0) { ai.gate = -1; return }
    if (gate == ai.gate) return
    ai.gate = gate
    if (botRng.nextDouble() > (1 - c.skill) * 0.25) ai.jumpWant = true
    if (ai.jumpWant) { c.input.jump++; ai.jumpWant = false }
}
