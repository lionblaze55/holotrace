/* Tuning presets turn one dial, trading one stat for its partner; every cycle must stay inside its bars, and the ends must be reachable. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneTest {
    @Test fun everyPairAddsUpToTen() {
        for (c in Cycles.ALL) for (d in Tune.DIALS) assertEquals("${c.name} ${d.id}", 10, c[d.low] + c[d.high])
    }

    @Test fun eachStatIsSevenOnOneCycleAndThreeOnAnother() {
        for (st in Tune.STATS) assertEquals(st.id, listOf(3, 5, 5, 7), Cycles.ALL.map { it[st.id] }.sorted())
    }

    @Test fun theDialTurnedAllTheWayReachesTheEndsOfTheBar() {
        for (d in Tune.DIALS) for (id in listOf(d.low, d.high)) {
            val best = Cycles.ALL.maxBy { it[id] }; val worst = Cycles.ALL.minBy { it[id] }
            val up = Tune().with(d.id, if (id == d.high) Tune.MAX else Tune.MIN)
            val down = Tune().with(d.id, if (id == d.high) Tune.MIN else Tune.MAX)
            assertEquals("${best.name} $id", 10, up.bar(best, id))
            assertEquals("${worst.name} $id", 0, down.bar(worst, id))
        }
    }

    @Test fun aPresetTradesThreeStepsForThree() {
        val dart = Cycles.byId("dart")
        val t = Tune.PRESETS.first { it.id == "cruise" }.tune
        assertEquals(8, t.bar(dart, "top")); assertEquals(2, t.bar(dart, "accel"))
        assertEquals(5, t.bar(dart, "handling")); assertEquals(5, t.bar(dart, "boost"))
    }

    @Test fun everyDialEndIsAPreset() {
        for (d in Tune.DIALS) for (l in listOf(Tune.MIN, Tune.MAX)) assertTrue(Tune.PRESETS.any { it.tune == Tune().with(d.id, l) })
    }

    @Test fun onlyPresetsAreAllowed() {
        assertEquals(Tune(), Tune(2, -1, 0).sanitized())
        assertEquals(Tune(setup = 3), Tune(setup = 3).sanitized())
        // tunes from before 2.7.4 aren't presets, so they go back to stock
        val old = mapOf("engine" to 2, "gyro" to -1, "struts" to 1, "cap" to -2)
        assertEquals(Tune(), Tune.read { old[it] })
    }

    @Test fun tuningChangesTheDrivingNumbers() {
        val base = Rules.computeStats("dart", Tune(), false)
        val fast = Rules.computeStats("dart", Tune(gearing = 3), false)
        assertTrue(fast.vmax > base.vmax && fast.accel < base.accel)
        val big = Rules.computeStats("dart", Tune(capacitor = 3), false)
        assertTrue(big.boostCap > base.boostCap && big.boostRefill < base.boostRefill)
        assertEquals(base, Rules.computeStats("dart", Tune(gearing = 3), stock = true))
    }

    @Test fun theWeakestSettingsStillDrive() {
        // a 0 bar is slow, not stopped
        for (c in Cycles.ALL) for (p in Tune.PRESETS) {
            val s = Rules.computeStats(c.id, p.tune, false)
            assertTrue(s.vmax > 30 && s.accel > 15 && s.turn > 1.5 && s.boostCap >= 40 && s.boostRefill >= 0.5)
        }
    }
}
