/*
 * Where a wake starts, and what happens when cycles touch: a wake begins at the back tyre, and
 * everything ahead of that is the cycle, which you bounce off, or shatter if you drive into its side
 * hard enough.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.gfx.model.MODEL_SCALE
import io.github.lionblaze55.holotrace.core.gfx.model.cycleModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class BumpTest {
    private fun of(chassis: String) = Design.DEFAULT.with("chassis", chassis)

    /** A match on the open Glass Basin with cycles [a] and [b], already under way, and a third parked far off. */
    private fun match(a: String, b: String): Game {
        val g = Game(MatchConfig(
            Mode.ARENA, "basin", listOf(PlayerSlot("a", "A", of(a)), PlayerSlot("b", "B", of(b)), PlayerSlot("o", "O", Design.DEFAULT)),
            seed = 2, target = 3, introSeconds = 0.0, pickups = false,
        ))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        put(g.cycle("o")!!, 0.0, -150.0, 0.0)
        return g
    }
    private fun put(c: Cycle, x: Double, z: Double, h: Double) {
        c.x = x; c.z = z; c.h = h
        c.px = x; c.pz = z
        c.lpx = x; c.lpz = z
        c.segs.clear()
        c.invulnT = 0.0
        c.wakeStart = c.segN.toDouble()
    }
    /** Runs [ticks] with both cycles at the given speeds. */
    private fun run(g: Game, ticks: Int, va: Double, vb: Double) = repeat(ticks) { g.cycle("a")!!.v = va; g.cycle("b")!!.v = vb; g.step() }

    @Test fun lengthsMatchTheModels() {
        for (c in Cycles.ALL) {
            val rear = cycleModel(of(c.id)).rear
            assertEquals("${c.name}'s half length", (rear[1] - rear[0]) * MODEL_SCALE, c.half.toFloat(), 0.03f)
        }
    }

    @Test fun theWakeStartsAtTheBackTyre() {
        for (id in Cycles.ALL.map { it.id }) {
            val g = match(id, "dart"); val a = g.cycle("a")!!
            put(a, -60.0, 0.0, 0.0); put(g.cycle("b")!!, 0.0, 120.0, 0.0)
            run(g, 40, 40.0, 0.0)
            // the point the wake starts at, from the segment it's on
            val n = a.wakeStart.toInt(); val f = a.wakeStart - n
            val s = a.segs.firstOrNull { it.n == n }
            val x = if (s != null) s.ax + (s.bx - s.ax) * f else a.lpx + (a.x - a.lpx) * f
            assertEquals("$id: metres from its middle to its wake", a.stats.half, a.x - x, 0.02)
        }
    }

    @Test fun theWakeFollowsAJump() {
        val g = match("dart", "dart"); val a = g.cycle("a")!!
        put(a, -60.0, 0.0, 0.0); put(g.cycle("b")!!, 0.0, 120.0, 0.0)
        a.input.jump++
        run(g, 40, 40.0, 0.0); g.interpolate(1.0)
        assertTrue("on the way down", a.air && a.vy < 0)
        assertEquals("at the middle of the cycle", a.y, a.wakeY(a.wakeAt(0.0, a.x, a.z)), 0.01)
        assertTrue("4 m back it's where the cycle was when it was there", a.wakeY(a.wakeAt(4.0, a.x, a.z)) > a.y + 0.2)
    }

    @Test fun theWakeIsDrawnFromTheBackTyreBetweenTicksToo() {
        val g = match("dart", "dart"); val a = g.cycle("a")!!
        put(a, -60.0, 0.0, 0.0); put(g.cycle("b")!!, 0.0, 120.0, 0.0)
        run(g, 20, 40.0, 0.0)
        repeat(12) {   // long enough to lay a few segments
            run(g, 1, 40.0, 0.0)
            for (between in listOf(0.0, 0.3, 0.7, 1.0)) {
                g.interpolate(between)
                val at = a.wakeAt(a.stats.half, a.rx, a.rz); val n = at.toInt(); val s = a.segs.firstOrNull { it.n == n }
                val x = if (s != null) s.ax + (s.bx - s.ax) * (at - n) else a.lpx + (a.rx - a.lpx) * (at - n)
                assertEquals("metres from its middle to its wake, $between of the way into a tick", a.stats.half, a.rx - x, 0.02)
            }
        }
    }

    /**
     * B rides straight across at 40 m/s; A comes in from the side at [angle] degrees and [v] m/s, so that
     * they meet [behind] metres behind B's middle. Stops a moment after they touch.
     */
    private fun side(a: String, b: String, angle: Double, v: Double, behind: Double = 0.0): Game {
        val g = match(a, b); val h = Math.toRadians(angle)
        val back = v + g.cycle("a")!!.stats.half   // a second's ride, stopping with its nose on B's line
        put(g.cycle("b")!!, -40.0 + behind, 0.0, 0.0); put(g.cycle("a")!!, -cos(h) * back, -sin(h) * back, h)
        run(g, 80, v, 40.0)
        return g
    }
    private fun Game.alive(id: String) = cycle(id)!!.alive

    /** Anywhere from its middle to its back tyre, which used to count as its wake. */
    @Test fun ridingIntoACycleBouncesOff() {
        for (behind in listOf(0.0, 1.0, 1.8)) {
            val g = side("dart", "dart", 90.0, 25.0, behind)
            assertTrue("both survive, hit $behind m behind the middle", g.alive("a") && g.alive("b"))
            assertTrue("the one that was hit is turned off its line", abs(g.cycle("b")!!.h) > 0.2)
        }
    }

    @Test fun aHardSideRamShatters() {
        for (angle in listOf(60.0, 90.0)) {
            val g = side("dart", "dart", angle, 46.0)
            assertTrue("at $angle degrees flat out", g.alive("a") && !g.alive("b"))
            assertEquals("the rammer gets the shatter", 1, g.cycle("a")!!.kills)
        }
        assertTrue("a shallow angle only shoves", side("dart", "dart", 25.0, 46.0).alive("b"))
        assertFalse("a Bastion breaks a Razor at an angle", side("trike", "skiff", 40.0, 46.0).alive("b"))
        assertTrue("a Razor can't break a Bastion without boost", side("skiff", "trike", 90.0, 44.0).alive("b"))
        assertFalse("... but it can with it", side("skiff", "trike", 90.0, 49.5).alive("b"))
    }

    @Test fun anAegisTakesASideRam() {
        val g = match("dart", "dart"); val b = g.cycle("b")!!
        put(b, -40.0, 0.0, 0.0); put(g.cycle("a")!!, 0.0, -47.9, PI / 2); b.shield = true
        run(g, 80, 46.0, 40.0)
        assertTrue(b.alive && !b.shield)
    }

    @Test fun ridingIntoTheWakeBehindItShatters() {
        assertFalse(side("dart", "dart", 90.0, 40.0, behind = 6.0).alive("a"))
    }

    @Test fun theHeavierCycleShovesHarder() {
        /** The sideways knock [b] gets when [a]'s nose touches the middle of its side, in m/s. */
        fun shoved(a: String, b: String): Double {
            val g = match(a, b); val from = g.cycle("a")!!; val to = g.cycle("b")!!
            put(to, 0.0, 0.0, 0.0); put(from, 0.0, -from.stats.half - 0.5, PI / 2)
            from.v = 20.0
            to.v = 40.0
            g.contact(from, to)
            return to.kz
        }
        val heavy = shoved("trike", "skiff"); val even = shoved("dart", "dart"); val light = shoved("skiff", "trike")
        assertTrue("heavy $heavy, even $even, light $light", heavy > even && even > light)
    }

    @Test fun brushingSideBySideTurnsBothAway() {
        val g = match("dart", "dart"); val a = g.cycle("a")!!; val b = g.cycle("b")!!
        put(a, -40.0, 0.0, 0.2); put(b, -40.0, 3.0, -0.2)   // two lines that cross ahead
        run(g, 40, 40.0, 40.0)
        assertTrue(a.alive && b.alive)
        assertTrue("they part: ${a.h} and ${b.h}", a.h < 0 && b.h > 0)
        assertTrue(hypot(a.x - b.x, a.z - b.z) > 2)
    }
}
