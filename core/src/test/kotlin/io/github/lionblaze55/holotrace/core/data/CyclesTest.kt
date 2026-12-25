/* The four cycles are balanced by their stat bars: every cycle but the even Dart is best at something and worst at something else. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CyclesTest {
    @Test fun eachStatIsSevenOnOneCycleAndThreeOnAnother() {
        for (st in Cycles.STATS) assertEquals(st.id, listOf(3, 5, 5, 7), Cycles.ALL.map { it[st.id] }.sorted())
    }

    @Test fun everyCycleIsBestAtSomethingAndWorstAtSomethingElse() {
        for (c in Cycles.ALL.filter { it.id != "dart" }) {
            assertTrue(c.name, Cycles.STATS.any { st -> Cycles.ALL.all { it[st.id] <= c[st.id] } })
            assertTrue(c.name, Cycles.STATS.any { st -> Cycles.ALL.all { it[st.id] >= c[st.id] } })
        }
    }

    @Test fun barsTurnIntoDrivingNumbers() {
        val dart = Rules.computeStats("dart")
        val glaive = Rules.computeStats("glaive")
        val razor = Rules.computeStats("skiff")
        val bastion = Rules.computeStats("trike")
        assertTrue(glaive.vmax > dart.vmax && glaive.accel < dart.accel && glaive.boostCap > dart.boostCap)
        assertTrue(razor.turn > dart.turn && razor.mass < dart.mass)
        assertTrue(bastion.mass > dart.mass && bastion.boostRefill > dart.boostRefill && bastion.turn < dart.turn)
        // turning costs the nimble one least and the heavy one most; the heavy one can lean on rails
        assertTrue(razor.cornerLoss < dart.cornerLoss && dart.cornerLoss < bastion.cornerLoss)
        assertTrue(razor.snapLoss < dart.snapLoss && dart.snapLoss < bastion.snapLoss)
        assertTrue(bastion.scrapeLoss < dart.scrapeLoss / 2 && razor.scrapeLoss == dart.scrapeLoss)
    }
}
