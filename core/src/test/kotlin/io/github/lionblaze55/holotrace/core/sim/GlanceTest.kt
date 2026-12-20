/*
 * Glancing off walls and wakes: shallow enough hits bounce you along the surface, steeper ones
 * shatter you, and the faster you go the shallower "shallow enough" gets.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Design
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GlanceTest {
    /**
     * Rides a cycle at [frac] of its top speed into a straight wake lying along the x axis, at
     * [deg] degrees to it, and returns the game and the cycle a moment later.
     */
    private fun ride(frac: Double, deg: Double): Pair<Game, Cycle> {
        val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("r", "Rider", Design.DEFAULT), PlayerSlot("w", "Wall", Design.DEFAULT), PlayerSlot("o", "Other", Design.DEFAULT)), seed = 1, target = 3, introSeconds = 0.0))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        val w = g.cycle("w")!!; val r = g.cycle("r")!!
        // a third rider keeps the round going, parked out of the way
        g.cycle("o")!!.let { it.x = 0.0; it.z = 120.0; it.h = 0.0; it.lpx = it.x; it.lpz = it.z }
        // a wall of light along z = 0 from x = -60 to 60, owned by a rider who's out of the way
        w.alive = false; w.emitting = false; w.dissolve = false
        w.lpx = -60.0; w.lpz = 0.0; w.lpy = 0.0
        var x = -60.0
        while (x < 60) { x += 1.6; g.pushSeg(w, x, 0.0, 0.0) }
        // the rider, a couple of ticks from the wall, heading +x and into it
        val a = Math.toRadians(deg)
        r.v = r.stats.vmax * frac; r.h = a; r.kx = 0.0; r.kz = 0.0; r.armor = 0; r.shield = false; r.invulnT = 0.0; r.phaseT = 0.0
        r.input.thr = 0.0
        r.z = -sin(a) * r.v / 60 * 1.5; r.x = 0.0; r.px = r.x; r.pz = r.z; r.lpx = r.x - cos(a); r.lpz = r.z - sin(a)
        r.emitting = false
        repeat(12) { g.step() }
        return g to r
    }

    @Test fun slowGlancesOffSteepHits() {
        val (_, r) = ride(0.4, 40.0)
        assertTrue("a slow 40° hit should glance", r.alive)
        assertTrue("it stays on its own side", r.z < 0)
        assertTrue("it's knocked back from the wall", r.kz < 0)
        assertFalse("a slow head-on hit still shatters", ride(0.4, 70.0).second.alive)
    }

    @Test fun topSpeedNeedsASkim() {
        assertTrue("a 4° skim at top speed glances", ride(1.0, 4.0).second.alive)
        assertFalse("a 15° hit at top speed shatters", ride(1.0, 15.0).second.alive)
        assertFalse("40° at top speed shatters", ride(1.0, 40.0).second.alive)
    }

    @Test fun limitShrinksWithSpeed() {
        var last = Double.MAX_VALUE
        for (f in listOf(0.2, 0.4, 0.6, 0.8, 1.0, 1.2, 1.5)) { val l = Physics.glanceLimit(f); assertTrue(l <= last); last = l }
    }
}
