/*
 * Glancing off walls and wakes: shallow enough hits bounce you off, steeper ones shatter you, and
 * the faster you go the shallower "shallow enough" gets. Over 60° always shatters. The angle you
 * leave at follows from the angle you came in at.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Design
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class GlanceTest {
    /**
     * Rides a cycle at [frac] of its top speed at a straight wake lying along the x axis, at [deg]
     * degrees to it, starting [start] metres away from it, holding the speed until it touches.
     * Returns the cycle [after] ticks after it bounced (or after 3 s if it never did).
     */
    private fun ride(frac: Double, deg: Double, start: Double = 6.0, after: Int = 60): Cycle {
        val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("r", "Rider", Design.DEFAULT), PlayerSlot("w", "Wall", Design.DEFAULT), PlayerSlot("o", "Other", Design.DEFAULT)), seed = 1, target = 3, introSeconds = 0.0))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        // a third rider keeps the round going, parked out of the way
        g.cycle("o")!!.let { it.x = 0.0; it.z = 150.0; it.h = 0.0; it.lpx = it.x; it.lpz = it.z }
        // a wall of light along z = 0 from x = -90 to 90, owned by a rider who's out of the way
        val w = g.cycle("w")!!
        w.alive = false; w.emitting = false; w.dissolve = false
        w.lpx = -90.0; w.lpz = 0.0; w.lpy = 0.0
        var x = -90.0
        while (x < 90) { x += 1.6; g.pushSeg(w, x, 0.0, 0.0) }
        // the rider, heading +x and into it from the -z side
        val r = g.cycle("r")!!; val a = Math.toRadians(deg)
        r.h = a; r.shield = false; r.invulnT = 0.0; r.phaseT = 0.0
        r.z = -start; r.x = -60.0; r.px = r.x; r.pz = r.z; r.lpx = r.x; r.lpz = r.z
        r.emitting = false
        var bounced = -1
        for (k in 0 until 180) {
            if (bounced < 0) r.v = r.stats.vmax * frac
            g.step()
            if (bounced < 0 && g.drainEvents().any { it is GameEvent.Glance }) bounced = k
            if (bounced >= 0 && k >= bounced + after) break
            if (!r.alive) break
        }
        return r
    }

    /** The angle the cycle is moving away from the wall at, in degrees (heading plus knock). */
    private fun leaving(r: Cycle): Double = Math.toDegrees(atan2(-(sin(r.h) * r.v + r.kz), cos(r.h) * r.v + r.kx))

    @Test fun slowGlancesButNeverPast60() {
        val r = ride(0.3, 50.0)
        assertTrue("a slow 50° hit should glance", r.alive)
        assertTrue("it stays on its own side", r.z < 0)
        assertFalse("70° shatters, however slow", ride(0.3, 70.0).alive)
        assertTrue(Physics.glanceLimit(0.0) <= Math.toRadians(60.0) + 1e-9)
    }

    @Test fun topSpeedNeedsAShallowHit() {
        assertTrue("a 4° skim at top speed glances", ride(1.0, 4.0, start = 3.0).alive)
        assertTrue("a 15° hit at top speed glances", ride(1.0, 15.0).alive)
        assertFalse("a 30° hit at top speed shatters", ride(1.0, 30.0).alive)
    }

    @Test fun bounceFollowsTheHit() {
        // a steeper hit leaves at a steeper angle and loses more speed; both leave shallower than they came in
        val soft = ride(0.4, 15.0, after = 40); val hard = ride(0.4, 35.0, after = 40)
        assertTrue(soft.alive && hard.alive)
        val outSoft = leaving(soft); val outHard = leaving(hard)
        println("in 15° → out ${"%.1f".format(outSoft)}°, v ${"%.1f".format(soft.v)}; in 35° → out ${"%.1f".format(outHard)}°, v ${"%.1f".format(hard.v)}")
        assertTrue("leaves away from the wall", outSoft > 0 && outHard > 0)
        assertTrue("a harder hit kicks it out further", outHard > outSoft)
        assertTrue("it leaves shallower than it came in", outSoft < 15 && outHard < 35)
        assertTrue("a harder hit costs more speed", ride(0.4, 35.0, after = 1).v < ride(0.4, 15.0, after = 1).v)
    }

    @Test fun limitShrinksWithSpeed() {
        var last = Double.MAX_VALUE
        for (f in listOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0, 1.2, 1.5)) { val l = Physics.glanceLimit(f); assertTrue(l <= last); last = l }
        assertEquals(60.0, Math.toDegrees(Physics.glanceLimit(0.1)), 1e-9)
    }

    /**
     * Glancing must never carry a cycle (or its wake) through a wall, even into a corner where two
     * walls meet. Riders are thrown into the inside of an L-shaped wake from every angle and speed;
     * alive or not, they must stay inside it, and their own wake mustn't cross it.
     */
    @Test fun neverThroughAWallEvenInACorner() {
        val rnd = java.util.Random(7)
        var glances = 0
        repeat(150) { run ->
            // every chassis, light to heavy, since armor changes how steep a glance can be
            val chassis = listOf("skiff", "dart", "glaive", "trike")[run % 4]
            val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("r", "Rider", Design.DEFAULT.with("chassis", chassis)), PlayerSlot("w", "Wall", Design.DEFAULT), PlayerSlot("o", "Other", Design.DEFAULT)), seed = run.toLong(), target = 3, introSeconds = 0.0))
            var i = 0
            while (g.phase != Phase.PLAY && i++ < 600) g.step()
            g.cycle("o")!!.let { it.x = 0.0; it.z = -150.0; it.lpx = it.x; it.lpz = it.z }
            // the L: along z = 0 from x = -70 to 0, then along x = 0 from z = 0 to 70 (a snap-turn corner)
            val w = g.cycle("w")!!
            w.alive = false; w.emitting = false; w.dissolve = false
            w.lpx = -70.0; w.lpz = 0.0; w.lpy = 0.0
            var x = -70.0; while (x < 0) { x = minOf(0.0, x + 1.6); g.pushSeg(w, x, 0.0, 0.0) }
            var z = 0.0; while (z < 70) { z += 1.6; g.pushSeg(w, 0.0, z, 0.0) }
            val wall = w.segs.toList()
            // a rider inside the L, aimed somewhere near the corner
            val r = g.cycle("r")!!
            r.x = -5.0 - rnd.nextDouble() * 25; r.z = 5.0 + rnd.nextDouble() * 25
            val aim = Math.atan2(-r.z + (rnd.nextDouble() - 0.5) * 12, -r.x + (rnd.nextDouble() - 0.5) * 12)
            r.h = aim; r.px = r.x; r.pz = r.z; r.lpx = r.x; r.lpz = r.z
            r.shield = false; r.invulnT = 0.0; r.phaseT = 0.0
            val frac = 0.2 + rnd.nextDouble() * 1.0
            for (k in 0 until 150) {
                r.v = r.stats.vmax * frac
                r.input.steer = (rnd.nextDouble() - 0.5) * 2   // wobbling the bars, as a player might
                g.step()
                if (g.drainEvents().any { it is GameEvent.Glance && it.id == "r" }) glances++
                if (r.alive) assertTrue("run $run: rider got through the wall at (${r.x}, ${r.z})", r.x < 0.0 && r.z > 0.0)
                if (!r.alive || r.x < -60 || r.z > 60) break
            }
            for (a in r.segs) for (b in wall) assertTrue("run $run: the rider's wake crossed the wall", segHit(a.ax, a.az, a.bx, a.bz, b.ax, b.az, b.bx, b.bz) < 0 || abs(a.bx) < 1e-6 || abs(a.bz) < 1e-6)
        }
        println("corner runs: $glances glances")
        assertTrue("the test should actually glance", glances > 15)
    }

    /** Neither a glance nor a crash may show the front wheel on the far side of the wall. */
    @Test fun theFrontWheelNeverGoesThrough() {
        val bad = ArrayList<String>()
        for (chassis in listOf("skiff", "dart", "glaive", "trike")) for (frac in listOf(0.3, 0.6, 1.0, 1.12)) for (deg in 5..90 step 5) {
            val design = Design.DEFAULT.with("chassis", chassis)
            val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("r", "Rider", design), PlayerSlot("w", "Wall", Design.DEFAULT), PlayerSlot("o", "Other", Design.DEFAULT)), seed = 1, target = 3, introSeconds = 0.0))
            var i = 0
            while (g.phase != Phase.PLAY && i++ < 600) g.step()
            g.cycle("o")!!.let { it.x = 0.0; it.z = 150.0; it.lpx = it.x; it.lpz = it.z }
            val w = g.cycle("w")!!
            w.alive = false; w.emitting = false; w.dissolve = false; w.lpx = -90.0; w.lpz = 0.0; w.lpy = 0.0
            var x = -90.0; while (x < 90) { x += 1.6; g.pushSeg(w, x, 0.0, 0.0) }
            val r = g.cycle("r")!!
            r.h = Math.toRadians(deg.toDouble()); r.z = -8.0; r.x = -60.0; r.px = r.x; r.pz = r.z; r.lpx = r.x; r.lpz = r.z
            r.invulnT = 0.0; r.phaseT = 0.0; r.emitting = false
            var past = -9.0
            for (k in 0 until 150) { if (r.alive) r.v = r.stats.vmax * frac; g.step(); if (!r.alive) break; past = maxOf(past, r.z + sin(r.h) * r.stats.half) }
            if (past > 0.05) bad += "$chassis x$frac $deg°: %.2f m".format(past)
        }
        assertTrue("front wheel through the wall: $bad", bad.isEmpty())
    }
    @Test fun armorWidensGlancing() {
        // heavier cycles can take a wall at a steeper angle, and keep that to higher speeds
        for (f in listOf(0.3, 0.7, 1.0, 1.3)) {
            assertTrue(Physics.glanceLimit(f, 9) > Physics.glanceLimit(f, 5))
            assertTrue(Physics.glanceLimit(f, 5) > Physics.glanceLimit(f, 2))
        }
        assertTrue(Physics.glanceLimit(0.0, 10) <= Math.toRadians(Physics.GLANCE_MAX_DEG) + 1e-9)
    }

    /** Two cycles ([ca] at [va] m/s and [cb] at [vb]) meet head-on; returns who's left alive. */
    private fun ram(ca: String, va: Double, cb: String, vb: Double): Pair<Boolean, Boolean> {
        val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("a", "A", Design.DEFAULT.with("chassis", ca)), PlayerSlot("b", "B", Design.DEFAULT.with("chassis", cb)), PlayerSlot("o", "O", Design.DEFAULT)), seed = 2, target = 3, introSeconds = 0.0))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        g.cycle("o")!!.let { it.x = 0.0; it.z = -150.0; it.lpx = it.x; it.lpz = it.z }
        val a = g.cycle("a")!!; val b = g.cycle("b")!!
        for ((c, x, h) in listOf(Triple(a, -6.0, 0.0), Triple(b, 6.0, Math.PI))) { c.x = x; c.z = 0.0; c.h = h; c.px = x; c.pz = 0.0; c.lpx = x; c.lpz = 0.0; c.invulnT = 0.0; c.emitting = false }
        repeat(20) { a.v = if (a.alive) va else 0.0; b.v = if (b.alive) vb else 0.0; g.step() }
        return a.alive to b.alive
    }

    @Test fun headOnRamsFavourWeightAndSpeed() {
        assertEquals("heavy beats light at the same speed", true to false, ram("trike", 40.0, "skiff", 40.0))
        assertEquals("the same cycles at the same speed both go", false to false, ram("dart", 40.0, "dart", 40.0))
        assertEquals("a fast light cycle beats a slow heavy one", false to true, ram("trike", 12.0, "skiff", 46.0))
    }
}
