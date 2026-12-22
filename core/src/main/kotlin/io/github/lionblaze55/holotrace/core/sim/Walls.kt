/*
 * What cycles run into, and what happens when they do: the deck edge, raised decks, obstacles
 * and wakes (with glancing off them at a shallow enough angle), and cycles meeting each other
 * (bouncing off and shoving, and head-on rams). These are parts of the match (Game.kt), kept here so each file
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
    // how far up a wall counts, whatever height it's drawn; airborne riders only need to lift their wheels over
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
        if (!(s.owner == c.id && s.n >= c.segN - 3) && inHeight((s.ay + s.by) / 2)) {
            val f = solid(s); if (f > 0) consider(s.owner, s.ax, s.az, s.ax + (s.bx - s.ax) * f, s.az + (s.bz - s.az) * f)
        }
        false
    }
    for (o in cycles) {
        if (o === c || !o.alive || !o.emitting || !inHeight((o.lpy + o.y) / 2)) continue
        val f = o.wakeStart - o.segN; if (f > 0) consider(o.id, o.lpx, o.lpz, o.lpx + (o.px - o.lpx) * f, o.lpz + (o.pz - o.lpz) * f)
    }
    return hit
}

/**
 * A wall that cycle [c]'s front wheel has reached too steeply to glance off, or null. It shatters there
 * and then rather than riding halfway through first. Shallower hits are left to [seeWallComing], which turns
 * the front wheel away in time.
 */
internal fun Game.noseHit(c: Cycle): Hit? {
    if (c.phaseT > 0 || c.invulnT > 0) return null
    val hx = cos(c.h); val hz = sin(c.h)
    val hit = rayHit(c, c.x + hx * c.stats.half, c.z + hz * c.stats.half)?.first ?: return null
    if (c.arc != 0 && hit.by == c.arcBy) return null   // already bouncing off this one
    val into = -(hx * hit.nx + hz * hit.nz)
    return if (Math.asin(into.coerceIn(0.0, 1.0)) > Physics.glanceLimit(c.v / c.stats.vmax, c.stats.armor)) hit else null
}

/**
 * How much of wake segment [s] is solid, from its older end: 1 for all of it, 0 for none.
 *
 * The oldest piece of a wake is already sizzling away on screen (the tail effect in Trails.kt shows
 * little of it), so it no longer counts; otherwise the end of a wall would be a short invisible stub.
 * The newest metre or two is still under the cycle that's laying it, up to its back tyre: running
 * into that is running into the cycle (see [contact]).
 */
internal fun Game.solid(s: Seg): Double {
    val o = cycle(s.owner) ?: return 1.0
    val first = o.segs.firstOrNull()?.n ?: return 1.0
    if (s.n <= first) return 0.0
    return if (o.alive) (o.wakeStart - s.n).coerceIn(0.0, 1.0) else 1.0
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
    // It ends up alongside with its side touching. The tightest arc that keeps a wheel [half] metres ahead
    // of (or behind) the middle from swinging through the wall is [tight]; a steep hit starts early enough for it.
    val side = Physics.BODY_HALF_WIDTH; val half = c.stats.half; val turn = (1 - cos(angle)).coerceAtLeast(1e-6)
    val tight = (half * half - side * side) / (2 * side)
    if (gap > max(Physics.GLANCE_SKIN, side + tight * turn) + c.v * Physics.TICK * into) return
    // the arc that turns the heading alongside over exactly that distance
    val r = max(2.0, (gap - side) / turn)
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
        if (!(s.owner == c.id && s.n >= c.segN - 3) && inHeight((s.ay + s.by) / 2)) {
            val f = solid(s); if (f > 0) consider(s.owner, s.ax, s.az, s.ax + (s.bx - s.ax) * f, s.az + (s.bz - s.az) * f)
        }
        false
    }
    for (o in cycles) if (o !== c && o.alive && o.emitting && inHeight((o.lpy + o.y) / 2)) {
        val f = o.wakeStart - o.segN; if (f > 0) consider(o.id, o.lpx, o.lpz, o.lpx + (o.x - o.lpx) * f, o.lpz + (o.z - o.lpz) * f)
    }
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
 * Two cycles touching, anywhere from nose to back tyre. In an arena, meeting head-on at speed is settled
 * by [headOn], and a nose driven hard into another's side shatters it (see [sideRam]). Otherwise they bounce off each other the way a cycle bounces off a wall: pushed apart,
 * knocked away and turned onto the line that leaves them on, the lighter one more than the heavier.
 */
internal fun Game.contact(a: Cycle, b: Cycle) {
    if (!a.alive || !b.alive) return
    if (abs(a.y - b.y) > 1.3) return
    val far = a.stats.half + b.stats.half
    if (abs(b.x - a.x) > far || abs(b.z - a.z) > far) return
    val ax = cos(a.h); val az = sin(a.h); val bx = cos(b.h); val bz = sin(b.h)
    // each body is a line down its middle with half a cycle's width round it: find where the lines come closest
    val w = Physics.BODY_HALF_WIDTH; val la = a.stats.half - w; val lb = b.stats.half - w
    val (s, t) = closest(a.x, a.z, ax, az, la, b.x, b.z, bx, bz, lb)
    val pax = a.x + ax * s; val paz = a.z + az * s; val pbx = b.x + bx * t; val pbz = b.z + bz * t
    var nx = pbx - pax; var nz = pbz - paz; var d = hypot(nx, nz)
    if (d > w * 2) return
    val avx = ax * a.v + a.kx; val avz = az * a.v + a.kz
    val bvx = bx * b.v + b.kx; val bvz = bz * b.v + b.kz
    val side = abs((b.x - a.x) * az - (b.z - a.z) * ax)
    if (ax * bx + az * bz < -0.75 && side < w * 2 && hypot(avx - bvx, avz - bvz) > 30 && !race && a.invulnT <= 0 && b.invulnT <= 0) { headOn(a, b); return }
    if (d < 1e-3) {   // right on top of each other: part along the line between their middles
        nx = b.x - a.x; nz = b.z - a.z; d = hypot(nx, nz)
        if (d < 1e-3) { nx = -az; nz = ax; d = 1.0 }
        nx /= d; nz /= d; d = 0.0
    } else { nx /= d; nz /= d }
    if (!race && a.invulnT <= 0 && b.invulnT <= 0 && a.phaseT <= 0 && b.phaseT <= 0) {
        val byA = sideRam(a, b, nx, nz, s); val byB = sideRam(b, a, -nx, -nz, t)
        if (byA >= 1 && byB >= 1) { headOn(a, b); return }   // two noses meeting at a corner
        if (byA >= 1) { rammed(a, b, 1 / byA); onHit(b, a.id, ledge = false); return }
        if (byB >= 1) { rammed(b, a, 1 / byB); onHit(a, b.id, ledge = false); return }
    }
    val ma = a.stats.mass; val mb = b.stats.mass; val shareA = mb / (ma + mb); val shareB = ma / (ma + mb)
    val pen = w * 2 - d
    a.x -= nx * pen * shareA; a.z -= nz * pen * shareA; b.x += nx * pen * shareB; b.z += nz * pen * shareB
    val rel = (avx - bvx) * nx + (avz - bvz) * nz          // closing speed
    if (rel <= 0) return
    val imp = rel * 1.25 + 6
    a.kx -= nx * imp * shareA; a.kz -= nz * imp * shareA; b.kx += nx * imp * shareB; b.kz += nz * imp * shareB
    // they also drag each other along, which carries a cycle that hit square on clear of the wake behind the other
    val drag = ((bvx - avx) * -nz + (bvz - avz) * nx) * Physics.BUMP_DRAG
    a.kx += -nz * drag * shareA; a.kz += nx * drag * shareA; b.kx -= -nz * drag * shareB; b.kz -= nx * drag * shareB
    a.v *= 1 - 0.18 * shareA; b.v *= 1 - 0.18 * shareB
    if (rel > 6) {
        redirect(a, -nx, -nz, b.id); redirect(b, nx, nz, a.id)
        emit(GameEvent.Ram(a.id, b.id, (pax + pbx) / 2, (paz + pbz) / 2, min(1.0, rel / 30)))
    }
}

/**
 * How hard [c] is driving its nose into [other]'s side: 1 or more shatters it, less is a shove. It counts
 * the speed straight into the side, so a steeper angle hits harder, times how much heavier [c] is. The
 * two touch [at] metres ahead of [c]'s middle, with [other] in the direction (nx, nz). It's 0 when it isn't
 * the nose that hits, or when it hits the other's nose or tail.
 */
private fun sideRam(c: Cycle, other: Cycle, nx: Double, nz: Double, at: Double): Double {
    if (at < c.stats.half * 0.4 || abs(nx * cos(other.h) + nz * sin(other.h)) > 0.75) return 0.0
    val into = c.v * (cos(c.h) * nx + sin(c.h) * nz)
    return into * c.stats.mass / other.stats.mass / (Physics.SIDE_RAM * c.stats.ref)
}

/**
 * Turns cycle [c], just knocked by [by] towards (nx, nz), onto the line it's now travelling: the same
 * curve out as after a bounce off a wall (see [steerArc]). Never more than [Physics.BUMP_TURN], and a
 * cycle stopped dead or knocked backwards keeps its heading.
 */
private fun redirect(c: Cycle, nx: Double, nz: Double, by: String) {
    val vx = cos(c.h) * c.v + c.kx; val vz = sin(c.h) * c.v + c.kz
    val turn = wrapAng(atan2(vz, vx) - c.h)
    if (abs(turn) > PI / 2 || hypot(vx, vz) < 4) return
    c.arc = 2; c.arcTo = c.h + turn.coerceIn(-Physics.BUMP_TURN, Physics.BUMP_TURN)
    c.arcNx = nx; c.arcNz = nz; c.arcBy = by; c.arcInto = 0.0; c.arcT = 0.0; c.arcR = (c.v * 0.12).coerceIn(2.5, 8.0)
}

/**
 * How far along two lines their closest points are, in metres from the middle of each. A line is a middle
 * (x, z), a direction (dx, dz) of length 1 and half a length.
 */
private fun closest(ax: Double, az: Double, adx: Double, adz: Double, la: Double, bx: Double, bz: Double, bdx: Double, bdz: Double, lb: Double): Pair<Double, Double> {
    val rx = ax - bx; val rz = az - bz
    val dot = adx * bdx + adz * bdz; val ra = adx * rx + adz * rz; val rb = bdx * rx + bdz * rz
    val den = 1 - dot * dot
    var s = if (den > 1e-6) ((dot * rb - ra) / den).coerceIn(-la, la) else (-ra).coerceIn(-la, la)
    val t = (dot * s + rb).coerceIn(-lb, lb)
    s = (dot * t - ra).coerceIn(-la, la)
    return s to t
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

/** [winner] rode through a ram with [other]; [share] 0..1 is how close it was. It loses speed and gets knocked back. */
internal fun Game.rammed(winner: Cycle, other: Cycle, share: Double) {
    winner.v *= (0.85 - share * 0.45).coerceIn(0.3, 0.8)
    val dx = winner.x - other.x; val dz = winner.z - other.z; val d = hypot(dx, dz).coerceAtLeast(1e-6)
    val kick = 6 + share * 14
    winner.pushX += dx / d * kick; winner.pushZ += dz / d * kick
    winner.phaseT = maxOf(winner.phaseT, 0.4)   // a moment to recover, so its wreck can't take it too
    emit(GameEvent.Ram(winner.id, other.id, (winner.x + other.x) / 2, (winner.z + other.z) / 2, 1.0))
}
