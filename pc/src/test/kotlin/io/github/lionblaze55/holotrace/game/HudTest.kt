package io.github.lionblaze55.holotrace.game

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import org.junit.Assert.assertEquals
import org.junit.Test

/** The title, status and scores over the match. */
class HudTest {
    private fun riders(vararg teams: Int) = teams.mapIndexed { i, t -> PlayerSlot("r$i", "Rider$i", Design.DEFAULT, team = t) }

    @Test fun levelOnShattersTheRiderWithFewerDeathsIsAhead() {
        val g = Game(MatchConfig(Mode.ARENA, "basin", riders(0, 0), dm = true, introSeconds = 0.0))
        g.cycles[0].kills = 3; g.cycles[0].deaths = 5
        g.cycles[1].kills = 3; g.cycles[1].deaths = 1
        val h = hudScores(g, "r0", null)
        assertEquals("Deathmatch · 3:00", h.title); assertEquals("2nd · 3 shatters", h.status)
        assertEquals(listOf("Rider1", "Rider0"), h.chips.map { it.name })
    }

    @Test fun finishersKeepTheirPlaceWhileTheRaceGoesOn() {
        val g = Game(MatchConfig(Mode.RACE, "sunfall", riders(0, 0, 0), laps = 3, introSeconds = 0.0))
        g.cycles[2].let { it.finished = true; it.finishT = 80.0; it.lap = 3 }
        g.cycles[0].let { it.finished = true; it.finishT = 85.0; it.lap = 3 }
        assertEquals("Lap 3/3 · 1st", hudScores(g, "r2", null).title)
        assertEquals("Lap 3/3 · 2nd", hudScores(g, "r0", null).title)
        assertEquals("Lap 1/3 · 3rd", hudScores(g, "r1", null).title)
    }

    @Test fun teamMatchesShowBothScores() {
        val g = Game(MatchConfig(Mode.ARENA, "basin", riders(1, 2), dm = true, teams = true, introSeconds = 0.0))
        g.cycles[1].kills = 4
        assertEquals("RED 0 · BLUE 4  (you: Blue) · Deathmatch · 3:00", hudScores(g, "r1", null).title)
    }
}
