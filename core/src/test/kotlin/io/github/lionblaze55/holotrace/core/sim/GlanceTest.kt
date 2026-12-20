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
        r.h = a; r.armor = 0; r.shield = false; r.invulnT = 0.0; r.phaseT = 0.0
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
}
