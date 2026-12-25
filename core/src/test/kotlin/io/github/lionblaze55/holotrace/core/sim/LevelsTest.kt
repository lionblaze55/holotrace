/*
 * Getting around multi-level decks: every ramp can be ridden up onto its deck, every diamond
 * throws you from all four sides, every bridge can be ridden under and its jumps don't reach its
 * underside, launch pads throw you high enough to reach the tallest decks, and every raised deck
 * can be reached.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.data.Deck
import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.DeckKind
import io.github.lionblaze55.holotrace.core.data.Design
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class LevelsTest {
    /** A game on [map] with one rider and two parked out of the way, in play. */
    private fun game(map: String): Pair<Game, Cycle> {
        val g = Game(MatchConfig(
            Mode.ARENA, map,
            listOf(PlayerSlot("r", "Rider", Design.DEFAULT), PlayerSlot("a", "A", Design.DEFAULT), PlayerSlot("b", "B", Design.DEFAULT)),
            seed = 1, target = 3, introSeconds = 0.0,
        ))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        val far = g.arena!!.radius * 0.6
        g.cycle("a")!!.let {
            it.x = -far; it.z = far * 0.9; it.h = 0.0
            it.lpx = it.x; it.lpz = it.z
        }
        g.cycle("b")!!.let {
            it.x = far; it.z = far * 0.9; it.h = Math.PI
            it.lpx = it.x; it.lpz = it.z
        }
        val r = g.cycle("r")!!
        r.invulnT = 0.0
        return g to r
    }

    private fun place(r: Cycle, x: Double, z: Double, h: Double, y: Double) {
        r.x = x; r.z = z; r.h = h; r.y = y
        r.px = x; r.pz = z; r.py = y
        r.lpx = x; r.lpz = z; r.lpy = y
        r.air = false
        r.vy = 0.0
        r.gvy = 0.0
    }

    @Test fun theOvalsDiamondIsAJump() {
        val (g, r) = game("oval")
        val d = g.arena!!.decks.first { it.kind == DeckKind.DIAMOND }
        place(r, d.x, d.z - d.hz - 25, Math.PI / 2, 0.0)       // heading +z, straight over its narrow way
        var maxY = 0.0; var airborne = 0
        repeat(150) {
            r.v = r.stats.vmax
            g.step()
            if (r.air) airborne++
            if (r.y > maxY) maxY = r.y
        }
        println("over the diamond: top ${"%.2f".format(maxY)} m, ${airborne} ticks in the air; alive ${r.alive}")
        assertTrue(r.alive)
        assertTrue("it should throw you into the air", airborne > 10 && maxY > d.h + 0.3)
    }

    /** Rides [r] straight on at [frac] of top speed for [ticks], with nothing else steering it. */
    private fun ride(g: Game, r: Cycle, frac: Double, ticks: Int, each: () -> Unit = {}) {
        repeat(ticks) {
            r.v = r.stats.vmax * frac
            r.input.steer = 0.0
            r.input.boost = false
            r.input.brake = false
            g.step()
            g.drainEvents()
            if (!r.alive) return
            each()
        }
    }

    @Test fun everyRampTakesYouUp() {
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.kind != DeckKind.RAMP || d.kick) continue
            for (frac in doubleArrayOf(0.6, 1.0)) {
                val (g, r) = game(a.id)
                // start up to 25 m short of its foot (on the level it starts from), heading up it along its middle
                val h = if (d.alongX) (if (d.dir > 0) 0.0 else Math.PI) else (if (d.dir > 0) Math.PI / 2 else -Math.PI / 2)
                val len = if (d.alongX) d.hx else d.hz
                var run = 25.0
                fun sx() = if (d.alongX) d.x - d.dir * (len + run) else d.x
                fun sz() = if (d.alongX) d.z else d.z - d.dir * (len + run)
                while (run > 3 && Math.abs(a.groundAt(sx(), sz(), d.base + 0.1) - d.base) > 0.05) run -= 1
                val fx = sx(); val fz = sz()
                place(r, fx, fz, h, a.groundAt(fx, fz, d.base + 0.1))
                // until it's well past the top
                val ticks = ((len * 2 + 40) / (r.stats.vmax * frac) * 60).toInt()
                var top = 0.0
                ride(g, r, frac, ticks) { if (!r.air) top = maxOf(top, r.y) }
                assertTrue("${a.id} ramp $n at ${(frac * 100).toInt()}%: crashed riding up it", r.alive)
                assertTrue("${a.id} ramp $n at ${(frac * 100).toInt()}%: never got up to ${d.h} m (best ${"%.1f".format(top)})", top > d.h - 0.3)
            }
        }
    }

    @Test fun rampSidesThrowYouUp() {
        val bad = ArrayList<String>()
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.kind != DeckKind.RAMP || d.lift > 0) continue
            for (side in intArrayOf(-1, 1)) {
                val (g, r) = game(a.id)
                // two thirds of the way up, ride square into its side, flat out
                val len = if (d.alongX) d.hx else d.hz; val half = if (d.alongX) d.hz else d.hx
                val along = (2 * 0.66 - 1) * len * d.dir
                val hereH = d.heightAt(if (d.alongX) d.x + along else d.x, if (d.alongX) d.z else d.z + along)
                // a low side (under 2.5 m) you just ride up and over
                if (hereH - d.base < 2.5) continue
                val ang = if (d.alongX) (if (side > 0) -Math.PI / 2 else Math.PI / 2) else (if (side > 0) Math.PI else 0.0)
                var run = 20.0
                fun sp(q: Double) = if (d.alongX) (d.x + along) to (d.z + side * (half + q)) else (d.x + side * (half + q)) to (d.z + along)
                fun clear(rr: Double) = (0..rr.toInt()).all { k ->
                    val (x, z) = sp(rr - k); pointInPoly(x, z, a.boundary, 0.97) && Math.abs(a.groundAt(x, z, d.base + 0.1) - d.base) < 0.05
                }
                while (run > 6 && !clear(run)) run -= 1
                if (!clear(run)) continue
                val (sx, sz) = sp(run)
                place(r, sx, sz, ang, d.base)
                var maxY = 0.0; var launched = false; var vAfter = 99.0
                // flat out until it leaves the ground, then let it fly and come down on its own
                for (k in 0 until 200) {
                    if (!launched) r.v = r.stats.vmax
                    r.input.steer = 0.0; r.input.boost = false; r.input.brake = false
                    g.step(); g.drainEvents(); if (!r.alive) break
                    maxY = maxOf(maxY, r.y)
                    if (r.air && !launched) { launched = true; vAfter = r.v }
                    if (launched && !r.air) break
                }
                val what = "${a.id} ramp $n side $side (${"%.1f".format(hereH)} m up there)"
                if (!r.alive) bad += "$what: crashed"
                else if (!launched || maxY < hereH + 1.5) bad += "$what: wasn't thrown up (top ${"%.1f".format(maxY)})"
                // the steeper the bank, the less forward speed you keep
                else if (vAfter > r.stats.vmax * 1.02 * Math.cos(Math.atan((hereH - d.base) / Deck.FLARE)) + 1) bad += "$what: kept too much forward speed (${"%.0f".format(vAfter)})"
            }
        }
        bad.forEach(::println)
        assertTrue("${bad.size} ramp sides went wrong", bad.isEmpty())
    }

    @Test fun diamondsThrowYouFromEverySide() {
        val bad = ArrayList<String>()
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.kind != DeckKind.DIAMOND) continue
            for (side in 0 until 4) {
                val (g, r) = game(a.id)
                val ang = side * Math.PI / 2
                // up to 22 m of run-up on the level it sits on
                var reach = (if (side % 2 == 0) d.hx else d.hz) + 22
                val foot = if (side % 2 == 0) d.hx else d.hz
                fun clear(rr: Double) = (0..(rr - foot).toInt()).all { k -> val q = rr - k; val x = d.x - cos(ang) * q; val z = d.z - sin(ang) * q
                    pointInPoly(x, z, a.boundary, 0.97) && Math.abs(a.groundAt(x, z, d.base + 0.1) - d.base) < 0.05 }
                while (reach > foot + 6 && !clear(reach)) reach -= 1
                val sx = d.x - cos(ang) * reach; val sz = d.z - sin(ang) * reach
                place(r, sx, sz, ang, a.groundAt(sx, sz, d.base + 0.1))
                var air = 0; var maxY = 0.0
                ride(g, r, 1.0, ((reach * 2) / r.stats.vmax * 60).toInt()) { if (r.air) air++; maxY = maxOf(maxY, r.y) }
                if (!r.alive) bad += "${a.id} diamond $n (${"%.0f".format(d.x)}, ${"%.0f".format(d.z)}) from side $side: crashed at (${"%.0f".format(r.x)}, ${"%.0f".format(r.z)}) ${"%.1f".format(r.y)} m up" +
                    (if (!pointInPoly(r.x, r.z, a.boundary)) ", off the edge" else "")
                else if (air <= 15 || maxY <= d.h + 1) bad += "${a.id} diamond $n side $side: no air (${air} ticks, top ${"%.1f".format(maxY)})"
            }
        }
        bad.forEach(::println)
        assertTrue("${bad.size} diamond runs went wrong", bad.isEmpty())
    }

    @Test fun bridgesCanBeRiddenUnderAndJumpsBelowClearThem() {
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.slab <= 0) continue
            // straight across beneath it the short way, through its middle, flat out
            val (g, r) = game(a.id)
            val across = d.hx > d.hz
            val reach = (if (across) d.hz else d.hx) + 20
            val sx = if (across) d.x else d.x - reach; val sz = if (across) d.z - reach else d.z
            // pick a line clear of the jumps under it
            var off = 0.0
            while (a.decks.any { it.kind == DeckKind.DIAMOND && it.covers(if (across) sx + off else sx, if (across) d.z else d.z + off) } && off < 200) off += 7
            place(r, if (across) sx + off else sx, if (across) sz else sz + off, if (across) Math.PI / 2 else 0.0, 0.0)
            var maxY = 0.0
            ride(g, r, 1.0, ((reach * 2) / r.stats.vmax * 60).toInt()) { maxY = maxOf(maxY, r.y) }
            assertTrue("${a.id} bridge $n: crashed riding under it", r.alive)
            assertTrue("${a.id} bridge $n: got lifted onto it", maxY < 1)
            // the highest anyone can be thrown off a jump under it stays clear of its underside
            for (j in a.decks) if (j.kind == DeckKind.DIAMOND && j.layer == 0.0 && d.covers(j.x, j.z)) {
                val apex = j.h + 20.0 * 20.0 / (2 * Physics.GRAV)
                assertTrue("${a.id}: a jump under bridge $n throws you into it (${"%.1f".format(apex)} m against ${d.bottom})", apex + Arena.CLEAR < d.bottom)
            }
        }
    }

    @Test fun padsReachTheSpireTop() {
        val (g, r) = game("spire")
        val a = g.arena!!
        val top = a.decks.maxByOrNull { it.h }!!
        val p = a.pads.first { it.y > 0 }
        place(r, p.x - cos(atan2(-p.z, -p.x)) * 12, p.z - sin(atan2(-p.z, -p.x)) * 12, atan2(-p.z, -p.x), p.y)
        var landedOnTop = false
        repeat(300) {
            r.v = r.stats.vmax * 0.6
            r.input.steer = 0.0
            g.step()
            if (!r.air && r.alive && r.y > top.h - 0.1) landedOnTop = true
        }
        assertTrue("a pad on the mid tier should throw you up onto the spire top", landedOnTop)
    }

    @Test fun padsAreHigh() {
        val apex = Physics.PAD_V * Physics.PAD_V / (2 * Physics.GRAV)
        assertTrue(apex > 10)
        // every deck is either low enough to jump onto, has a ramp up to it, or a pad that clears it
        for (a in Arenas.ALL) for (d in a.decks) {
            if (d.kind == DeckKind.RAMP || d.kind == DeckKind.DIAMOND || d.h <= Physics.JUMP_V * Physics.JUMP_V / (2 * Physics.GRAV)) continue
            val ramp = a.decks.any { it.kind == DeckKind.RAMP && Math.abs(it.h - d.h) < 0.01 }
            val pad = a.pads.any { it.y + apex > d.h + 1 }
            assertTrue("${a.id}: a ${d.h} m deck with no way up", ramp || pad)
        }
        // and nothing on any deck is a wall you can't get over
        for (a in Arenas.ALL) assertTrue("${a.id} has a solid obstacle", a.obstacles.isEmpty())
    }

    /**
     * Every jump can be taken from any direction at any speed a cycle reaches: the fastest chassis, boosting
     * with a surge, across the steepest line up its face. (A fast cycle used to be taken for hitting a ledge.)
     */
    @Test fun jumpsHoldAtAnySpeed() {
        val bad = ArrayList<String>()
        val fastest = Cycles.ALL.maxOf { Rules.computeStats(it.id).vmax } * 1.12 * 1.18
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.kind != DeckKind.DIAMOND) continue
            for (step in 0 until 24) for (v in doubleArrayOf(18.0, 30.0, 46.0, fastest)) {
                val (g, r) = game(a.id)
                val ang = step * Math.PI / 12; val reach = maxOf(d.hx, d.hz) + 6
                val sx = d.x - cos(ang) * reach; val sz = d.z - sin(ang) * reach
                if (!pointInPoly(sx, sz, a.boundary, 0.97) || Math.abs(g.arena!!.groundAt(sx, sz, d.base + 0.1) - d.base) > 0.05) continue
                place(r, sx, sz, ang, d.base)
                // the two other riders are kept on the far side of the deck, so nothing is in the way
                val away = if (Math.hypot(d.x, d.z) > 1) atan2(-d.z, -d.x) else ang + Math.PI / 2
                val rad = a.radius * 0.5
                // until it leaves the ground, or is past the middle
                for (k in 0 until 240) {
                    for ((i, id) in listOf("a", "b").withIndex()) g.cycle(id)!!.let {
                        place(it, cos(away + i * 0.3) * rad, sin(away + i * 0.3) * rad, away, g.arena!!.groundAt(cos(away + i * 0.3) * rad, sin(away + i * 0.3) * rad, 99.0))
                    }
                    r.v = v
                    r.input.steer = 0.0
                    r.input.boost = false
                    r.input.brake = false
                    val x0 = r.x; val z0 = r.z; val y0 = r.y
                    g.step(); g.drainEvents()
                    if (!r.alive) {
                        bad += "${a.id} jump $n from ${step * 15}° at ${v.toInt()} m/s: crashed ${"%.1f".format(y0 - d.base)} m up it, " +
                            "${"%.1f".format(Math.hypot(x0 - d.x, z0 - d.z))} m from its middle"
                        break
                    }
                    if (r.air || Math.hypot(r.x - sx, r.z - sz) > reach) break
                }
            }
        }
        bad.take(20).forEach(::println)
        assertTrue("${bad.size} runs up a jump crashed", bad.isEmpty())
    }

    /** A deck's side is still a wall however fast you hit it: nobody rides up onto Ziggurat's tier except by a ramp. */
    @Test fun aDeckSideIsStillAWall() {
        val fastest = Cycles.ALL.maxOf { Rules.computeStats(it.id).vmax } * 1.12 * 1.18
        for (v in doubleArrayOf(20.0, 46.0, fastest)) for (deg in intArrayOf(45, 30, 60)) {
            val (g, r) = game("ziggurat")
            val tier = g.arena!!.decks.first { it.kind == DeckKind.CIRCLE }
            // straight at the tier between two ramps, and at a slant
            val ang = Math.toRadians(45.0 + 180); val from = tier.r + 12
            place(r, tier.x - cos(ang) * from, tier.z - sin(ang) * from, ang + Math.toRadians(deg - 45.0), 0.0)
            var top = 0.0
            for (k in 0 until 90) {
                r.v = v
                r.input.steer = 0.0
                r.input.boost = false
                r.input.brake = false
                g.step(); g.drainEvents(); if (!r.alive) break
                if (!r.air) top = maxOf(top, r.y)
            }
            assertTrue("at ${v.toInt()} m/s and $deg°: rode up the side of the tier (${"%.1f".format(top)} m)", top < 1.0)
        }
    }

    /**
     * A ramp takes you up wherever you ride onto it across its width, the sloping sides included, at any
     * speed. (Riding up a side used to end in the edge of the deck at the top.) Up to a bridge it only has
     * to be safe.
     */
    @Test fun rampsTakeYouUpRightAcross() {
        val bad = ArrayList<String>()
        val fastest = Cycles.ALL.maxOf { Rules.computeStats(it.id).vmax } * 1.12 * 1.18
        for (a in Arenas.ALL) for ((n, d) in a.decks.withIndex()) {
            if (d.kind != DeckKind.RAMP || d.kick) continue
            val h = if (d.alongX) (if (d.dir > 0) 0.0 else Math.PI) else (if (d.dir > 0) Math.PI / 2 else -Math.PI / 2)
            val len = if (d.alongX) d.hx else d.hz; val half = if (d.alongX) d.hz else d.hx
            // a ramp up to a bridge: from low on its side you go under the bridge, which is fine
            val tx = if (d.alongX) d.x + d.dir * (len + 2) else d.x; val tz = if (d.alongX) d.z else d.z + d.dir * (len + 2)
            val toABridge = a.decks.any { it.slab > 0 && it.covers(tx, tz) }
            var off = -half + 0.25
            while (off < half) {
                for (v in doubleArrayOf(17.0, 30.0, 46.0, fastest)) {
                    val (g, r) = game(a.id)
                    var run = 12.0
                    fun sx() = if (d.alongX) d.x - d.dir * (len + run) else d.x + off
                    fun sz() = if (d.alongX) d.z + off else d.z - d.dir * (len + run)
                    while (run > 2 && Math.abs(g.arena!!.groundAt(sx(), sz(), d.base + 0.1) - d.base) > 0.05) run -= 1
                    if (Math.abs(g.arena!!.groundAt(sx(), sz(), d.base + 0.1) - d.base) > 0.05 || !pointInPoly(sx(), sz(), a.boundary, 0.97)) continue
                    place(r, sx(), sz(), h, d.base)
                    val away = atan2(-d.z, -d.x); val rad = a.radius * 0.5
                    var top = 0.0; var past = 0.0
                    // until it's 5 m past the top of the ramp
                    for (k in 0 until 300) {
                        for ((i, id) in listOf("a", "b").withIndex()) g.cycle(id)!!.let {
                            place(it, cos(away + i * 0.3) * rad, sin(away + i * 0.3) * rad, away, g.arena!!.groundAt(cos(away + i * 0.3) * rad, sin(away + i * 0.3) * rad, 99.0))
                        }
                        r.v = v
                        r.input.steer = 0.0
                        r.input.boost = false
                        r.input.brake = false
                        g.step(); g.drainEvents(); if (!r.alive) break
                        top = maxOf(top, r.y)
                        past = ((if (d.alongX) r.x - d.x else r.z - d.z) * d.dir) - len
                        if (past > 5) break
                    }
                    val what = "${a.id} ramp $n, ${"%.2f".format(half - Math.abs(off))} m in from its side, at ${v.toInt()} m/s"
                    if (!r.alive) bad += "$what: crashed ${"%.1f".format(past)} m past its top"
                    else if (!toABridge && top < d.h - 0.3) bad += "$what: never got up to ${d.h} m (best ${"%.1f".format(top)})"
                }
                off += 0.5
            }
        }
        bad.groupBy { it.substringBefore(",") }.forEach { (k, v) -> println("$k: ${v.size}, e.g. ${v.first().substringAfter(", ")}") }
        assertTrue("${bad.size} runs up a ramp went wrong", bad.isEmpty())
    }
}
