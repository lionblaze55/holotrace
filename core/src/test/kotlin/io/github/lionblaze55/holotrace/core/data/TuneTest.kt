/* Tuning presets are whole-cycle setups; they must stay fair, keep every cycle inside its bars, and let the ends be reached. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneTest {
    @Test fun everyPairAddsUpToTen() {
        for (c in Cycles.ALL) for ((a, b) in listOf("top" to "accel", "handling" to "armor", "boost" to "recharge")) assertEquals(c.name, 10, c[a] + c[b])
    }

    @Test fun eachStatIsSevenOnOneCycleAndThreeOnAnother() {
        for (st in Tune.STATS) assertEquals(st.id, listOf(3, 5, 5, 7), Cycles.ALL.map { it[st.id] }.sorted())
    }

    @Test fun everyPresetIsFairWithOneBigTrade() {
        for (p in Tune.PRESETS.drop(1)) {
            assertEquals(p.id, 0, p.moves.values.sum())
            assertEquals(p.id, listOf(-3, 3), p.moves.values.filter { kotlin.math.abs(it) == 3 }.sorted())
            assertTrue(p.id, p.moves.values.all { kotlin.math.abs(it) <= Tune.MAX })
        }
    }

    @Test fun theEndsOfEveryBarCanBeReached() {
        for (st in Tune.STATS) {
            val best = Cycles.ALL.maxBy { it[st.id] }; val worst = Cycles.ALL.minBy { it[st.id] }
            assertTrue("${best.name} ${st.id} to 10", Tune.PRESETS.any { Tune(it.id).bar(best, st.id) == 10 })
            assertTrue("${worst.name} ${st.id} to 0", Tune.PRESETS.any { Tune(it.id).bar(worst, st.id) == 0 })
        }
    }

    @Test fun barsStayInsideZeroToTen() {
        for (c in Cycles.ALL) for (p in Tune.PRESETS) for (st in Tune.STATS) assertTrue(c[st.id] + (p.moves[st.id] ?: 0) in 0..10)
    }

    @Test fun onlyKnownPresetsAreAllowed() {
        assertEquals(Tune(), Tune.read("rocket"))
        assertEquals(Tune(), Tune.read(null))
        assertEquals(Tune("razorline"), Tune.read("razorline"))
    }

    @Test fun tuningChangesTheDrivingNumbers() {
        val base = Rules.computeStats("dart", Tune(), false)
        val fast = Rules.computeStats("dart", Tune("overdrive"), false)
        assertTrue(fast.vmax > base.vmax && fast.turn < base.turn)
        val big = Rules.computeStats("dart", Tune("afterburner"), false)
        assertTrue(big.boostCap > base.boostCap && big.boostRefill < base.boostRefill)
        assertEquals(base, Rules.computeStats("dart", Tune("overdrive"), stock = true))
    }

    @Test fun theWeakestSettingsStillDrive() {
        // a 0 bar is slow, not stopped
        for (c in Cycles.ALL) for (p in Tune.PRESETS) {
            val s = Rules.computeStats(c.id, Tune(p.id), false)
            assertTrue(s.vmax > 30 && s.accel > 15 && s.turn > 1.5 && s.boostCap >= 40 && s.boostRefill >= 0.5)
        }
    }
}
