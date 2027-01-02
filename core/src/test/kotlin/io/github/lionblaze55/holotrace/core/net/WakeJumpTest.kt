/*
 * Jumping over a wake in someone else's room: what you see must agree with the host.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.core.sim.Seg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class WakeJumpTest {
    /**
     * A rider who joined jumps a wake lying across their path [ahead] metres on. Returns the furthest
     * their own view of themselves got from the host's, and whether the host let them over without a touch.
     * The view runs a tick or so ahead of the host, so about 1.5 m is a perfect match.
     */
    private fun jump(ahead: Double): Pair<Double, Boolean> {
        val g = Game(MatchConfig(Mode.ARENA, "basin", listOf("h", "p", "o").map { PlayerSlot(it, it, Design.DEFAULT) }, seed = 1, introSeconds = 0.0))
        while (g.phase != Phase.PLAY) { g.step(); g.drainEvents() }
        val me = g.cycle("p")!!; val wall = g.cycle("h")!!
        for (c in g.cycles) if (c !== me) {
            c.x = 0.0; c.z = if (c === wall) 60.0 else -60.0; c.h = 0.0; c.v = 1.0
            c.emitting = false
        }
        me.x = -60.0; me.z = 0.0
        me.px = me.x; me.pz = me.z
        me.lpx = me.x; me.lpz = me.z
        me.h = 0.0; me.v = me.stats.vmax * 0.8
        // the wake: straight across, with older pieces first so the part being jumped isn't its fading tail
        for (i in 0 until 20) {
            val z = -16 + i * 1.6; val s = Seg(me.x + ahead, z, 0.0, me.x + ahead, z + 1.6, 0.0, "h", i, 1.6)
            wall.segs.addLast(s)
            g.grid.add(s)
        }
        wall.segN = 30
        val w = ClientWorld(g.cfg, "p"); val feed = SnapshotFeed(g); val inp = Input()
        var worst = 0.0; var bounced = false
        fun snapshot(t: Double) = g.drainEvents().let { ev ->
            bounced = bounced || ev.any { it is GameEvent.Glance && it.id == "p" }; feed.add(ev); w.applySnapshot(feed.next("p"), t); feed.got("p", g.tick)
        }
        snapshot(0.0)
        inp.jump++
        for (n in 1..90) {
            me.input.set(inp); g.step(); w.predict(Physics.TICK, inp)
            w.alpha = 1.0; w.prepareRender(n * Physics.TICK)
            val seen = w.get("p")!!
            if (n > 1) worst = maxOf(worst, hypot(seen.rx - me.x, seen.rz - me.z))
            if (n % 3 == 0) snapshot(n * Physics.TICK)
        }
        return worst to (me.alive && !bounced && me.x > -60 + ahead + 5)
    }

    @Test fun aJumpThatClearsOnTheHostClearsOnYourScreen() {
        var cleared = 0
        for (i in 16..110) {
            val (off, over) = jump(i / 4.0)
            if (!over) continue
            cleared++
            assertTrue("a wake ${i / 4.0} m ahead: you saw yourself ${"%.2f".format(off)} m from where you were", off < 2)
        }
        assertTrue("some jumps clear ($cleared)", cleared > 50)
    }

    /** The height rule itself: wheels over it in the air, a full wall when riding, and nothing from another level. */
    @Test fun aWakeStopsYouAtTheRightHeights() {
        assertEquals(listOf(true, false), listOf(0.8, 1.0).map { Physics.wakeBlocks(it, 0.0, air = true) })
        assertEquals(listOf(true, false), listOf(1.0, 1.5).map { Physics.wakeBlocks(it, 0.0, air = false) })
        assertEquals(false, Physics.wakeBlocks(0.0, 5.0, air = false))
    }
}
