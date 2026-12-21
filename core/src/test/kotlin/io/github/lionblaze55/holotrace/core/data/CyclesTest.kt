/* The four cycles are balanced by their stat bars: every cycle is best at something and worst at something else. */
package io.github.lionblaze55.holotrace.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CyclesTest {
    @Test fun everyPairAddsUpToTen() {
        for (c in Cycles.ALL) for ((a, b) in listOf("top" to "accel", "handling" to "armor", "boost" to "recharge")) assertEquals(c.name, 10, c[a] + c[b])
    }

    @Test fun eachStatIsSevenOnOneCycleAndThreeOnAnother() {
        for (st in Cycles.STATS) assertEquals(st.id, listOf(3, 5, 5, 7), Cycles.ALL.map { it[st.id] }.sorted())
    }

    @Test fun barsTurnIntoDrivingNumbers() {
        val dart = Rules.computeStats("dart"); val glaive = Rules.computeStats("glaive"); val razor = Rules.computeStats("skiff"); val bastion = Rules.computeStats("trike")
        assertTrue(glaive.vmax > dart.vmax && glaive.accel < dart.accel && glaive.boostCap > dart.boostCap)
        assertTrue(razor.turn > dart.turn && razor.mass < dart.mass)
        assertTrue(bastion.mass > dart.mass && bastion.boostRefill > dart.boostRefill && bastion.turn < dart.turn)
    }
}
