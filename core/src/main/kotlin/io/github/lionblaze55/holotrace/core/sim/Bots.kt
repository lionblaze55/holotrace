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
    var si = c.si
    var penalty = 0.0
    var yy = c.y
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

// ------------------------------------------------------------------ deciding
//
// A few times a second (more often the more skilled it is) a bot picks a place to head for
// (raceAim, arenaAim), tries out steering arcs and keeps the best (pickArc), then decides on
// speed, jumping and its item. In between it holds those choices.

/** A place to head for, and how much heading there matters next to staying clear ([weight]). */
private class Aim(val x: Double, val z: Double, val weight: Double)

/** A way to steer: how far ([steer]), whether braking too, and how much of the time looked ahead it stays clear (0..1). */
private class Arc(val steer: Double, val brake: Boolean, val free: Double)

/** Decides what bot [c] does next, if it's time to, and works its controls. */
internal fun Game.botThink(c: Cycle, dt: Double) {
    val ai = c.ai
    ai.t -= dt
    if (ai.t <= 0) decide(c)
    if (race && !c.air) gateJump(c)
    c.input.steer = ai.steer; c.input.boost = ai.boost; c.input.brake = ai.brake
    if (ai.jumpWant) { c.input.jump++; ai.jumpWant = false }
    if (ai.itemWant) { c.input.item++; ai.itemWant = false }
}

private fun Game.decide(c: Cycle) {
    val ai = c.ai; val sk = c.skill
    ai.t = 0.2 - 0.13 * sk + botRng.nextDouble() * 0.04
    val arc = pickArc(c, if (race) raceAim(c) else arenaAim(c))
    ai.steer = clamp(arc.steer + (botRng.nextDouble() - 0.5) * (1 - sk) * 0.5, -1.0, 1.0)
    ai.free = arc.free
    // jump when cornered
    ai.jumpWant = arc.free < 0.32 && !c.air && botRng.nextDouble() < 0.3 + 0.5 * sk
    if (race) raceSpeed(c)
    else {
        ai.boost = arc.free > 0.8 && (ai.hunting || botRng.nextDouble() < 0.3 + 0.4 * sk)
        ai.brake = arc.brake || (arc.free < 0.4 && botRng.nextDouble() < sk)
    }
    ai.itemWant = when (c.item) {
        "aegis", "longwake" -> true
        "surge" -> arc.free > 0.9 && (if (race) ai.curv < 0.025 else ai.hunting)
        "phase" -> arc.free < 0.45
        "collapse" -> arc.free < 0.5 || botRng.nextDouble() < 0.05
        else -> false
    }
}

/** Races: a racing line through the corner ahead, or the open lane beside a blockade that's coming up. */
private fun Game.raceAim(c: Cycle): Aim {
    val tr = track!!; val ai = c.ai; val sk = c.skill
    val ahead = max(6, (c.v * (0.5 + 0.25 * sk) / tr.step).roundToInt())
    val s = tr.s[(c.si + ahead) % tr.n]
    ai.curv = abs(s.curv)

    val near = (c.v * 1.4 + 10) / tr.step
    fun stationsTo(b: BlockAt) = (b.i - c.si + tr.n) % tr.n
    val block = tr.blocks.filter { stationsTo(it).toDouble() in 1.0..near }.minByOrNull { stationsTo(it) }
    if (block != null) {
        val q = tr.s[block.i]
        val side = if (block.lat >= 0) 1.0 else -1.0
        val lane = (-side * q.hw + (block.lat - side * block.w / 2)) / 2
        return Aim(q.x + q.nx * lane, q.z + q.nz * lane, 2.2)
    }
    // keep to its lane, cutting towards the inside of the coming corner
    val off = clamp(ai.lane * s.hw - s.curv * 40 * sk * s.hw, -s.hw * 0.6, s.hw * 0.6)
    return Aim(s.x + s.nx * off, s.z + s.nz * off, 1.4)
}

/** Arenas: just ahead of the nearest opponent, to cut them off, or a pickup that's close by. */
private fun Game.arenaAim(c: Cycle): Aim {
    fun far(x: Double, z: Double) = (x - c.x) * (x - c.x) + (z - c.z) * (z - c.z)
    // with a slight preference for people over bots
    fun pull(o: Cycle) = far(o.x, o.z) * (if (o.isBot) 1.0 else 0.75)
    val prey = cycles.filter { it !== c && it.alive && (c.team == 0 || it.team != c.team) }.minByOrNull { pull(it) }?.takeIf { pull(it) < 80 * 80 }
    c.ai.hunting = false
    var aim: Aim? = null
    if (prey != null) {
        val ox = cos(prey.h); val oz = sin(prey.h)
        val ahead = (c.x - prey.x) * ox + (c.z - prey.z) * oz
        val lead = clamp(14 + ahead * 0.6, 8.0, 30.0)
        aim = Aim(prey.x + ox * lead + cos(c.h) * 2, prey.z + oz * lead + sin(c.h) * 2, c.aggr * (if (ahead > -15) 1.0 else 0.45))
        c.ai.hunting = ahead > -6 && sqrt(pull(prey)) < 40
    }
    if (c.item == null) {
        val reach = if (aim == null) 50.0 else 25.0
        val pickup = pickups.minByOrNull { far(it.x, it.z) }
        if (pickup != null && far(pickup.x, pickup.z) < reach * reach) aim = Aim(pickup.x, pickup.z, 0.9)
    }
    return aim ?: Aim(-c.x * 0.3, -c.z * 0.3, 0.25)
}

/**
 * Tries seven steering arcs, plus two hard braking turns in arenas, and returns the one that
 * scores best on how long it stays clear of walls and how well it heads for [aim].
 */
private fun Game.pickArc(c: Cycle, aim: Aim): Arc {
    val horizon = 0.55 + 0.85 * c.skill
    val ext = if (race) 0.0 else 0.5 + 0.6 * c.skill
    var best = Arc(0.0, false, 0.0)
    var bestScore = -1e9
    fun tryOut(steer: Double, brake: Boolean) {
        val r = probe(c, steer, horizon, 0.11, brake, ext)
        val free = min(1.0, r.t / horizon)
        val room = if (ext > 0) max(0.0, (r.t - horizon) / ext) else 1.0
        var score = free * 4 + room * 1.2 - r.pen * 2 - (if (brake) 0.6 else 0.0)
        if (free > 0.97) score += 0.6                                   // fully safe arcs
        score -= abs(wrapAng(atan2(aim.z - r.z, aim.x - r.x) - r.h)) / PI * aim.weight * 1.6
        score -= abs(steer - c.ai.steer) * 0.12 + abs(steer) * 0.03       // smooth, calm steering
        if (score > bestScore) { bestScore = score; best = Arc(steer, brake, free) }
    }
    for (steer in doubleArrayOf(-1.0, -0.6, -0.28, 0.0, 0.28, 0.6, 1.0)) tryOut(steer, brake = false)
    if (!race) { tryOut(-1.0, brake = true); tryOut(1.0, brake = true) }
    return best
}

/** Races: when to boost and when to brake. */
private fun Game.raceSpeed(c: Cycle) {
    val tr = track!!; val ai = c.ai; val sk = c.skill
    ai.boost = ai.free > 0.7 && ai.curv < 0.028 + 0.012 * sk && botRng.nextDouble() < 0.6 + 0.4 * sk
    // brake for the tightest corner in the next second or so if we're over its speed
    val reach = ((c.v * (0.6 + 0.5 * sk) + 25) / tr.step).toInt()
    val tightest = (2..reach).maxOfOrNull { abs(tr.s[(c.si + it) % tr.n].curv) } ?: 0.0
    ai.brake = c.v > Physics.cornerSpeed(c.stats, tightest) * (1.08 - 0.08 * sk) && botRng.nextDouble() < 0.5 + 0.5 * sk
    // no clear way through what's ahead (a chicane, say): slow down to make the turns
    if (ai.free < 0.75 && botRng.nextDouble() < 0.5 + 0.5 * sk) { ai.brake = true; ai.boost = false }
    // never lift for a gap's ramp: too slow and the ramp won't launch you
    if ((0 until 35).any { tr.s[(c.si + it) % tr.n].gap }) {
        ai.brake = false
        if (c.v < c.stats.vmax * 0.8) ai.boost = true
    }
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
