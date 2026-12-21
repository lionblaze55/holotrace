/* The four cycles are balanced by their stat bars: every cycle but the even Dart is best at something and worst at something else. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CyclesTest {
    @Test fun eachStatIsSevenOnOneCycleAndThreeOnAnother() {
        // top speed apart: it only differs a little, so its bars do too
        for (st in Cycles.STATS.filter { it.id != "top" }) assertEquals(st.id, listOf(3, 5, 5, 7), Cycles.ALL.map { it[st.id] }.sorted())
        assertEquals(listOf(4, 5, 5, 6), Cycles.ALL.map { it["top"] }.sorted())
    }

    @Test fun everyCycleIsBestAtSomethingAndWorstAtSomethingElse() {
        for (c in Cycles.ALL.filter { it.id != "dart" }) {
            assertTrue(c.name, Cycles.STATS.any { st -> Cycles.ALL.all { it[st.id] <= c[st.id] } })
            assertTrue(c.name, Cycles.STATS.any { st -> Cycles.ALL.all { it[st.id] >= c[st.id] } })
        }
    }

    @Test fun barsTurnIntoDrivingNumbers() {
        val dart = Rules.computeStats("dart"); val glaive = Rules.computeStats("glaive"); val razor = Rules.computeStats("skiff"); val bastion = Rules.computeStats("trike")
        assertTrue(glaive.vmax > dart.vmax && glaive.accel < dart.accel && glaive.boostCap > dart.boostCap)
        assertTrue(razor.turn > dart.turn && razor.mass < dart.mass)
        assertTrue(bastion.mass > dart.mass && bastion.boostRefill > dart.boostRefill && bastion.turn < dart.turn)
    }
}
