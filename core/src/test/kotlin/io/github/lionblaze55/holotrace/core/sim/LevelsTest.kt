/*
 * Getting around multi-level decks: the Oval's diamond throws you into the air at speed, launch
 * pads throw you high enough to reach the tallest decks, and every raised deck can be reached.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DeckKind
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class LevelsTest {
    /** A game on [map] with one rider and two parked out of the way, in play. */
    private fun game(map: String): Pair<Game, Cycle> {
        val g = Game(MatchConfig(Mode.ARENA, map, listOf(PlayerSlot("r", "Rider", Design.DEFAULT), PlayerSlot("a", "A", Design.DEFAULT), PlayerSlot("b", "B", Design.DEFAULT)), seed = 1, target = 3, introSeconds = 0.0))
        var i = 0
        while (g.phase != Phase.PLAY && i++ < 600) g.step()
        val far = g.arena!!.radius * 0.6
        g.cycle("a")!!.let { it.x = -far; it.z = far * 0.9; it.h = 0.0; it.lpx = it.x; it.lpz = it.z }
        g.cycle("b")!!.let { it.x = far; it.z = far * 0.9; it.h = Math.PI; it.lpx = it.x; it.lpz = it.z }
        val r = g.cycle("r")!!
        r.invulnT = 0.0; r.armor = 0
        return g to r
    }

    private fun place(r: Cycle, x: Double, z: Double, h: Double, y: Double) {
        r.x = x; r.z = z; r.h = h; r.y = y; r.px = x; r.pz = z; r.py = y; r.lpx = x; r.lpz = z; r.lpy = y; r.air = false; r.vy = 0.0; r.gvy = 0.0
    }

    @Test fun theOvalsDiamondIsAJump() {
        val (g, r) = game("oval")
        val d = g.arena!!.decks.first { it.kind == DeckKind.DIAMOND }
        place(r, d.x, d.z - d.hz - 25, Math.PI / 2, 0.0)       // heading +z, straight over its narrow way
        var maxY = 0.0; var airborne = 0
        repeat(150) { r.v = r.stats.vmax; g.step(); if (r.air) airborne++; if (r.y > maxY) maxY = r.y }
        println("over the diamond: top ${"%.2f".format(maxY)} m, ${airborne} ticks in the air; alive ${r.alive}")
        assertTrue(r.alive)
        assertTrue("it should throw you into the air", airborne > 10 && maxY > d.h + 0.3)
    }

    @Test fun padsReachTheSpireTop() {
        val (g, r) = game("spire")
        val a = g.arena!!
        val top = a.decks.maxByOrNull { it.h }!!
        val p = a.pads.first { it.y > 0 }
        place(r, p.x - cos(atan2(-p.z, -p.x)) * 12, p.z - sin(atan2(-p.z, -p.x)) * 12, atan2(-p.z, -p.x), p.y)
        var landedOnTop = false
        repeat(300) { r.v = r.stats.vmax * 0.6; r.input.steer = 0.0; g.step(); if (!r.air && r.alive && r.y > top.h - 0.1) landedOnTop = true }
        assertTrue("a pad on the mid tier should throw you up onto the spire top", landedOnTop)
    }

    @Test fun padsAreHigh() {
        val apex = Physics.PAD_V * Physics.PAD_V / (2 * Physics.GRAV)
        assertTrue(apex > 10)
        // every deck is either low enough to jump onto, has a ramp up to it, or a pad that clears it
        for (a in Arenas.ALL + Arenas.VARIANTS) for (d in a.decks) {
            if (d.kind == DeckKind.RAMP || d.kind == DeckKind.DIAMOND || d.h <= Physics.JUMP_V * Physics.JUMP_V / (2 * Physics.GRAV)) continue
            val ramp = a.decks.any { it.kind == DeckKind.RAMP && Math.abs(it.h - d.h) < 0.01 }
            val pad = a.pads.any { it.y + apex > d.h + 1 }
            assertTrue("${a.id}: a ${d.h} m deck with no way up", ramp || pad)
        }
        // and nothing on any deck is a wall you can't get over
        for (a in Arenas.ALL + Arenas.VARIANTS) assertTrue("${a.id} has a solid obstacle", a.obstacles.isEmpty())
    }
}
