/* Tuning trades steps between stats; whatever is pressed, a tune must stay fair. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneTest {
    private val dart = Cycles.byId("dart")
    private fun sum(t: Tune) = Tune.STATS.sumOf { t[it.id] }

    @Test fun everyChassisHasTheSamePoints() {
        for (c in Cycles.ALL) assertEquals(c.name, 20, Tune.STATS.sumOf { c[it.id] })
    }

    @Test fun fullTuningReachesTenAndZeroForEveryStat() {
        // the best chassis at each stat can tune it to 10, and the worst can tune it down to 0
        for (st in Tune.STATS) {
            val best = Cycles.ALL.maxBy { it[st.id] }; val worst = Cycles.ALL.minBy { it[st.id] }
            var t = Tune(); repeat(3) { t = t.plus(best, st.id) }
            assertEquals("${best.name} ${st.id}", 10, t.bar(best, st.id))
            t = Tune(); repeat(3) { t = t.minus(worst, st.id) }
            assertEquals("${worst.name} ${st.id}", 0, t.bar(worst, st.id))
        }
    }

    @Test fun raisingAStatLowersTheOneItCosts() {
        val t = Tune().plus(dart, "top")
        assertEquals(Tune(top = 1, accel = -1), t)
        // lowering it again gives the step back to acceleration
        assertEquals(Tune(), t.minus(dart, "top"))
        // acceleration in turn costs armor
        assertEquals(Tune(top = 1, armor = -1), t.plus(dart, "accel"))
    }

    @Test fun theStatsGoRoundInOneRing() {
        var id = "top"; val seen = mutableListOf<String>()
        repeat(4) { seen += id; id = Tune.stat(id).costs }
        assertEquals("top", id)
        assertEquals(Tune.STATS.map { it.id }.toSet(), seen.toSet())
    }

    @Test fun movesStayFairWhateverIsPressed() {
        val r = kotlin.random.Random(3)
        for (c in Cycles.ALL) {
            var t = Tune()
            repeat(2000) {
                val id = Tune.STATS[r.nextInt(Tune.STATS.size)].id
                t = if (r.nextBoolean()) t.plus(c, id) else t.minus(c, id)
                assertEquals(0, sum(t))
                for (st in Tune.STATS) {
                    assertTrue(t[st.id] in Tune.MIN..Tune.MAX)
                    assertTrue("${c.name} ${st.id} ${t.bar(c, st.id)}", t.bar(c, st.id) in 0..10)
                }
                assertEquals(t, t.sanitized())
            }
        }
    }

    @Test fun aStatGoesAtMostThreeStepsEachWay() {
        var t = Tune()
        repeat(6) { t = t.plus(dart, "top") }
        assertEquals(3, t.top)
        assertNull(t.payer(dart, "top"))
    }

    @Test fun barsStayInsideZeroToTen() {
        val razor = Cycles.byId("skiff")   // top 3, accel 7
        var t = Tune(); repeat(3) { t = t.minus(razor, "top") }
        assertEquals(Tune(top = -3, accel = 3), t)
        assertNull(t.taker(razor, "top"))
        assertNull(t.payer(razor, "accel"))
    }

    @Test fun unfairTunesAreStock() {
        assertEquals(Tune(), Tune(top = 2, accel = 2).sanitized())
        assertEquals(Tune(), Tune(top = 4, accel = -4).sanitized())
        assertEquals(Tune(top = 3, accel = -3), Tune(top = 3, accel = -3).sanitized())
    }

    @Test fun tuningChangesTheDrivingNumbers() {
        val base = Rules.computeStats("dart", Tune(), false)
        val fast = Rules.computeStats("dart", Tune(top = 2, accel = -2), false)
        assertTrue(fast.vmax > base.vmax && fast.accel < base.accel)
        assertEquals(base, Rules.computeStats("dart", Tune(top = 2, accel = -2), stock = true))
    }
}
