/*
 * Whole matches played by bots at full speed. These catch rule changes that break the game:
 * rounds that never end, races nobody can finish, gaps the bots fall into, respawns that fail.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.util.wrapAng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class MatchTest {
    /** [n] bots on a mix of chassis. */
    private fun bots(n: Int, skill: Double) = List(n) { i ->
        PlayerSlot("b$i", "Bot$i", Design.DEFAULT.with("chassis", listOf("dart", "skiff", "trike", "glaive")[i % 4]), isBot = true, skill = skill, aggr = 0.8)
    }

    /** Steps [g] until the match ends or [maxSeconds] pass. Returns the events seen. */
    private fun play(g: Game, maxSeconds: Double): List<GameEvent> {
        val all = ArrayList<GameEvent>()
        var i = 0
        while (g.phase != Phase.MATCH_END && i < maxSeconds * 60) { g.step(); all += g.drainEvents(); i++ }
        return all
    }

    /** Between rounds and after the match, the survivors roll to a stop inside the arena instead of riding off its edge. */
    @Test fun winnersStayInsideAfterARound() {
        for (a in Arenas.ALL) {
            val g = Game(MatchConfig(Mode.ARENA, a.id, bots(4, 0.6), seed = 9, target = 1, introSeconds = 0.0))
            var i = 0
            while (g.phase != Phase.MATCH_END && i < 600 * 60) { g.step(); g.drainEvents(); i++ }
            repeat(10 * 60) { g.step(); g.drainEvents() }
            for (c in g.cycles.filter { it.alive }) {
                assertTrue("${a.id}: ${c.id} rode out of the arena after the match", pointInPoly(c.x, c.z, g.arena!!.boundary, 1.0))
                assertTrue("${a.id}: ${c.id} is still moving at ${c.v} m/s", c.v < 1.0)
            }
        }
    }

    @Test fun everyArenaFinishesAMatch() {
        for (a in Arenas.ALL) for (skill in listOf(0.3, 0.9)) {
            val g = Game(MatchConfig(Mode.ARENA, a.id, bots(6, skill), seed = 5, target = 2, introSeconds = 0.0))
            val ev = play(g, 900.0)
            val rounds = ev.count { it is GameEvent.RoundEnd }
            println("arena ${a.id} skill $skill: rounds $rounds, ${"%.0f".format(g.t)} s, shatters ${ev.count { it is GameEvent.Shatter }} (into walls, ledges or the edge ${ev.count { it is GameEvent.Shatter && it.by == "wall" }})")
            assertEquals("arena ${a.id} at skill $skill never ended", Phase.MATCH_END, g.phase)
            assertTrue("arena ${a.id}: rounds were too short", g.t / rounds > 4)
        }
    }

    @Test fun deathmatchRespawnsAndScores() {
        for (a in listOf("terrace", "fourfold", "causeway")) {
            val g = Game(MatchConfig(Mode.ARENA, a, bots(8, 0.6), seed = 3, dm = true, timeLimit = 120.0, introSeconds = 0.0))
            val ev = play(g, 200.0)
            val respawns = ev.count { it is GameEvent.Respawn }
            println("deathmatch $a: ${respawns} respawns, kills ${g.cycles.sumOf { it.kills }}")
            assertEquals(Phase.MATCH_END, g.phase)
            assertTrue("$a: nobody respawned", respawns > 5)
            assertTrue("$a: no shatters scored", g.cycles.sumOf { it.kills } > 0)
        }
    }

    @Test fun everyTrackCanBeFinished() {
        for (t in Tracks.ALL) for (skill in listOf(0.3, 0.8)) {
            val g = Game(MatchConfig(Mode.RACE, t.id, bots(8, skill), seed = 3, laps = 2, introSeconds = 0.0))
            val ev = play(g, 420.0)
            val finishers = g.cycles.count { it.finished }
            val falls = ev.count { it is GameEvent.Shatter && it.by == "wall" }
            val gates = ev.count { it is GameEvent.Shatter && it.by == "gate" }
            println("race ${t.id} skill $skill: ${"%.0f".format(g.t)} s, finishers $finishers/8, falls $falls, blockades hit $gates, launches ${ev.count { it is GameEvent.Launch }}")
            assertEquals("race ${t.id} never ended", Phase.MATCH_END, g.phase)
            assertTrue("race ${t.id}: only $finishers finished", finishers >= 5)
            // bot decisions are random, so allow a rare slip; before the port the same check usually gave 0
            if (skill > 0.5) assertTrue("race ${t.id}: good bots fell into gaps $falls times", falls <= 1)
            // blockades are meant to catch the careless, and tall chicanes are hard: good bots
            // still get past at least 92% of the time (bots never swipe-turn through chicanes)
            val passes = g.track!!.blocks.size * 8 * 2
            if (skill > 0.5) assertTrue("race ${t.id}: good bots hit blockades $gates times in $passes", gates <= maxOf(6, passes * 8 / 100))
        }
    }

    @Test fun introThenCountdownThenPlay() {
        val g = Game(MatchConfig(Mode.ARENA, "basin", bots(2, 0.5), introSeconds = 2.0))
        assertEquals(Phase.INTRO, g.phase)
        repeat(119) { g.step() }
        assertEquals(Phase.INTRO, g.phase)
        g.drainEvents()
        val ev = ArrayList<GameEvent>()
        repeat(2) { g.step(); ev += g.drainEvents() }
        assertEquals(Phase.COUNTDOWN, g.phase)
        repeat(181) { g.step(); ev += g.drainEvents() }
        assertEquals(Phase.PLAY, g.phase)
        assertEquals(listOf(3, 2, 1), ev.filterIsInstance<GameEvent.Countdown>().map { it.n })
        // single player can skip the flyover, but the cycles still materialise before the countdown
        val s = Game(MatchConfig(Mode.RACE, "sunfall", bots(2, 0.5)))
        s.skipIntro(); s.step()
        assertEquals(Phase.INTRO, s.phase)
        assertTrue(s.phaseT <= MatchConfig.REZ_SECONDS)
        repeat((MatchConfig.REZ_SECONDS * 60).toInt() + 2) { s.step() }
        assertEquals(Phase.COUNTDOWN, s.phase)
    }

    @Test fun snapTurnIsAQuarterTurnWithOneCorner() {
        val g = Game(MatchConfig(Mode.ARENA, "basin", listOf(PlayerSlot("me", "Me", Design.DEFAULT)), introSeconds = 0.0))
        while (g.phase != Phase.PLAY) g.step()
        repeat(60) { g.step() }
        val c = g.cycles[0]; g.drainEvents()
        val h0 = c.h; val segs0 = c.segN
        c.input.snapR++
        g.step()
        val turned = wrapAng(c.h - h0)
        assertTrue("turned $turned", abs(turned - PI / 2) < 0.05)
        assertEquals(1, g.drainEvents().count { it is GameEvent.Snap })
        assertTrue(c.segN - segs0 in 1..2)
    }

    @Test fun slowRiderFallsIntoAGapAndRespawnsBeforeIt() {
        val g = Game(MatchConfig(Mode.RACE, "switchback", listOf(PlayerSlot("me", "Me", Design.DEFAULT)), introSeconds = 0.0))
        val tr = g.track!!; val gap = tr.gaps[0]
        while (g.phase != Phase.PLAY) g.step()
        val c = g.cycles[0]
        val s = tr.s[(gap.i0 - 3 + tr.n) % tr.n]
        c.x = s.x; c.z = s.z; c.y = s.y; c.h = s.h
        c.si = (gap.i0 - 3 + tr.n) % tr.n
        c.v = 8.0
        c.groundY = s.y
        c.input.brake = true
        var fell = false; var respawnedAt = -1
        repeat(60 * 6) {
            g.step()
            for (e in g.drainEvents()) {
                if (e is GameEvent.Shatter && e.by == "wall") fell = true
                if (e is GameEvent.Respawn && respawnedAt < 0) respawnedAt = c.si
            }
        }
        assertTrue("didn't fall", fell)
        assertTrue("never respawned", respawnedAt >= 0)
        assertTrue("respawned on the gap or its ramp", !tr.s[respawnedAt].gap && !tr.s[respawnedAt].noSpawn)
    }
}
