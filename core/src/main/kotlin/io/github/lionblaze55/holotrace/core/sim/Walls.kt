/*
 * What cycles run into, and what happens when they do: the deck edge, raised decks, obstacles
 * and wakes (with glancing off them at a shallow enough angle), and cycles meeting each other
 * (shoves, and head-on rams). These are parts of the match (Game.kt), kept here so each file
 * stays about one thing; Game.moveAll calls them every tick.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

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
internal fun Game.lineHit(by: String, ax: Double, az: Double, bx: Double, bz: Double, sx: Double, sz: Double, mx: Double, mz: Double): Hit? {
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
internal fun Game.checkHit(c: Cycle): Hit? {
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
internal fun Game.fading(s: Seg): Boolean {
    val first = cycle(s.owner)?.segs?.firstOrNull()?.n ?: return false
    return s.n <= first
}

/** Hitting the deck edge: the nearest edge of the (possibly shrinking) boundary, or null if the cycle was already outside. */
internal fun Game.edgeHit(c: Cycle, a: Arena): Hit? {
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
internal fun Game.obstacleHit(c: Cycle, o: io.github.lionblaze55.holotrace.core.data.Obstacle): Hit {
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
internal fun Game.ledgeHit(c: Cycle): Hit? {
    val a = arena ?: return null
    for (d in a.decks) {
        if (!d.covers(c.x, c.z) || d.covers(c.px, c.pz)) continue
        // a bridge's side if you were level with its slab; otherwise any deck too tall to step up onto
        val into = if (d.slab > 0) c.py < d.h - Arena.REACH && c.py + Arena.CLEAR > d.bottom
        else (d.layer == 0.0 || c.py >= d.layer - Arena.REACH) && d.heightAt(c.x, c.z) - c.py > Physics.STEP_UP
        if (!into) continue
        if (d.kind == io.github.lionblaze55.holotrace.core.data.DeckKind.CIRCLE) {
            var nx = c.px - d.x; var nz = c.pz - d.z; val l = hypot(nx, nz).coerceAtLeast(1e-6); nx /= l; nz /= l
            // a ring's inner edge faces the middle
            if (d.rIn > 0 && l < d.rIn) return Hit("wall", -nx, -nz, d.x + nx * d.rIn, d.z + nz * d.rIn)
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
internal fun Game.glance(c: Cycle, hit: Hit): Boolean {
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
    if (!race && !c.air) { c.y = arena!!.groundAt(c.x, c.z, c.py); c.gy = c.y }
    bounce(c, hit.nx, hit.nz, hit.by, hit.px, hit.pz, sev, (c.v * 0.12).coerceIn(2.5, 8.0))
    return true
}

/**
 * The touch: cycle [c], now alongside the wall with normal (nx, nz), bounces off it. [into] is
 * how directly it hit (the sine of the angle it came in at). The speed into the wall comes back
 * out times [Physics.GLANCE_RESTITUTION], friction takes speed off along it, and the cycle then
 * curves out to the angle that leaves it, along an arc of radius [r].
 */
internal fun Game.bounce(c: Cycle, nx: Double, nz: Double, by: String, x: Double, z: Double, into: Double, r: Double) {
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
internal fun Game.seeWallComing(c: Cycle) {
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
internal fun Game.steerArc(c: Cycle, dt: Double) {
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
internal fun Game.rayHit(c: Cycle, ex: Double, ez: Double): Pair<Hit, Double>? {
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
internal fun Game.onHit(c: Cycle, by: String, ledge: Boolean, at: Hit? = null) {
    // races: heavy plating smashes through a rival's wake, at a cost
    if (race && at != null && by != "wall" && by != c.id && c.stats.armor >= Physics.BREAK_ARMOR) { breakThrough(c, at); return }
    if (c.shield) {
        c.shield = false; emit(GameEvent.ShieldHit(c.id))
        c.phaseT = 0.7
        if (ledge) { c.x = c.px; c.z = c.pz; c.h += PI; c.v *= 0.5 }
        else if (by == "wall" && !race) { c.h = atan2(-c.z, -c.x); c.x = c.px * 0.97; c.z = c.pz * 0.97 }
        return
    }
    shatter(c, by)
}

/**
 * Cycle [c] smashes through the wake it hit at [h]: the wake within a few metres shatters, [c]
 * loses some speed and can't be hit again for a moment.
 */
internal fun Game.breakThrough(c: Cycle, h: Hit) {
    val r = 4.0; val removed = ArrayList<Pair<String, Int>>()
    grid.query(h.px - r, h.pz - r, h.px + r, h.pz + r) { s ->
        if (s.owner != c.id) {
            val mx = (s.ax + s.bx) / 2; val mz = (s.az + s.bz) / 2
            if ((mx - h.px) * (mx - h.px) + (mz - h.pz) * (mz - h.pz) < r * r) { s.dead = true; removed += s.owner to s.n }
        }
        false
    }
    for (o in cycles) if (o.segs.any { s -> s.dead }) { o.segs.removeAll { s -> s.dead }; o.trailTotal = o.segs.sumOf { s -> s.len } }
    c.v *= 1 - Physics.BREAK_LOSS; c.invulnT = maxOf(c.invulnT, 0.3)
    emit(GameEvent.Collapse(c.id, h.px, h.pz, r, removed))
}

/**
 * Two cycles touching. A head-on ram at speed in an arena is settled by [headOn]; otherwise they push
 * apart by weight and get knocked sideways.
 */
internal fun Game.contact(a: Cycle, b: Cycle) {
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
internal fun Game.headOn(a: Cycle, b: Cycle) {
    val pa = a.stats.mass * (a.v + 8); val pb = b.stats.mass * (b.v + 8)
    when {
        pa > pb * Physics.RAM_EDGE -> { shatter(b, a.id); rammed(a, b, pb / pa) }
        pb > pa * Physics.RAM_EDGE -> { shatter(a, b.id); rammed(b, a, pa / pb) }
        else -> { shatter(a, b.id); shatter(b, a.id) }
    }
}

/** [winner] rode through a head-on ram with [other]; [share] 0..1 is how close it was. It loses speed and gets knocked back. */
internal fun Game.rammed(winner: Cycle, other: Cycle, share: Double) {
    winner.v *= (0.85 - share * 0.45).coerceIn(0.3, 0.8)
    val dx = winner.x - other.x; val dz = winner.z - other.z; val d = hypot(dx, dz).coerceAtLeast(1e-6)
    val kick = 6 + share * 14
    winner.pushX += dx / d * kick; winner.pushZ += dz / d * kick
    winner.phaseT = maxOf(winner.phaseT, 0.4)   // a moment to recover, so its wreck can't take it too
    emit(GameEvent.Ram(winner.id, other.id, (winner.x + other.x) / 2, (winner.z + other.z) / 2, 1.0))
}
