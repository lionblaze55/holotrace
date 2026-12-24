/* Changing keys: nothing is ever left without a key, and nothing odd in a save gets through. */
package io.github.lionblaze55.holotrace.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BindsTest {
    /** Two keys for each action: 0 and 1, 2 and 3, and so on. */
    private val start = Binds(Act.entries.associateWith { listOf(it.ordinal * 2, it.ordinal * 2 + 1) })

    @Test fun aFreeKeyTakesTheOldOnesPlace() {
        val b = start.change(Act.LEFT, 1, 99)
        assertEquals(listOf(0, 99), b.codes[Act.LEFT]); assertEquals(Act.LEFT, b.act(99)); assertNull(b.act(1))
        assertEquals("nothing else moved", start.codes - Act.LEFT, b.codes - Act.LEFT)
    }

    @Test fun aKeyInUseSwaps() {
        val b = start.change(Act.LEFT, 0, 3)
        assertEquals(listOf(3, 1), b.codes[Act.LEFT]); assertEquals(listOf(2, 0), b.codes[Act.RIGHT])
        assertEquals("the same one again changes nothing", b, b.change(Act.LEFT, 0, 3))
        assertEquals("within one action too", listOf(1, 3), b.change(Act.LEFT, 0, 1).codes[Act.LEFT])
    }

    @Test fun savesThatDoNotFitGiveTheDefaults() {
        val changed = start.change(Act.JUMP, 0, 50)
        assertEquals(changed, Binds.from(changed.saved(), start))
        assertEquals(start, Binds.from(null, start))
        assertEquals("an action missing", start, Binds.from(changed.saved() - "JUMP", start))
        assertEquals("too few keys", start, Binds.from(changed.saved() + ("JUMP" to listOf(50)), start))
        assertEquals("one key doing two things", start, Binds.from(changed.saved() + ("JUMP" to listOf(0, 50)), start))
    }
}
