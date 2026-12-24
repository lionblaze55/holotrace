/*
 * The default keyboard layout does what the wiki says it does.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.core.input.Act
import org.lwjgl.glfw.GLFW.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeyboardTest {
    private val kb = Keyboard().apply { active = true }
    private fun hold(key: Int, seconds: Double = 1.0) = kb.key(key, true).let { repeat((seconds * 60).toInt()) { kb.poll(1 / 60.0) }; kb.poll(1 / 60.0) }

    @Test fun steering() {
        assertEquals(-1.0, hold(GLFW_KEY_A).steer, 0.01); kb.key(GLFW_KEY_A, false)
        assertEquals(1.0, hold(GLFW_KEY_D).steer, 0.01)
    }

    @Test fun boostOnEitherHand() {
        for (k in listOf(GLFW_KEY_W, GLFW_KEY_I)) { assertTrue(hold(k).boost); kb.key(k, false); assertFalse(kb.poll(1 / 60.0).boost) }
    }

    @Test fun slowThenBrake() {
        val early = hold(GLFW_KEY_S, 0.1); assertTrue(early.thr < 1 && !early.brake)
        assertTrue(hold(GLFW_KEY_S).brake)
    }

    @Test fun pressesCountOnce() {
        val before = kb.poll(1 / 60.0).let { listOf(it.jump, it.item, it.snapL, it.snapR) }
        for (k in listOf(GLFW_KEY_SPACE, GLFW_KEY_K, GLFW_KEY_J, GLFW_KEY_L)) { kb.key(k, true); kb.key(k, false) }
        val after = kb.poll(1 / 60.0).let { listOf(it.jump, it.item, it.snapL, it.snapR) }
        assertEquals(before.map { it + 1 }, after)
    }

    @Test fun nothingSticksAfterAPause() {
        hold(GLFW_KEY_W); hold(GLFW_KEY_A)
        kb.active = false; kb.active = true
        val i = kb.poll(1 / 60.0)
        assertFalse(i.boost); assertFalse(kb.holds(GLFW_KEY_A))
    }

    @Test fun noKeyDoesTwoThings() {
        for (d in kb.rebindable) { val all = d.defaults.codes.values.flatten(); assertEquals(all.size, all.toSet().size, d.label); assertEquals(Act.entries.toSet(), d.defaults.codes.keys) }
    }

    @Test fun changedKeysWork() {
        // Space and W swap, and F takes over from K
        val binds = Keys.defaults.change(Act.BOOST, 0, GLFW_KEY_SPACE).change(Act.ITEM, 0, GLFW_KEY_F)
        kb.settings = kb.settings.copy(binds = mapOf(Keys.id to binds.saved()))
        val before = kb.poll(1 / 60.0).let { it.jump to it.item }
        assertTrue(hold(GLFW_KEY_SPACE).boost); kb.key(GLFW_KEY_SPACE, false)
        assertFalse(hold(GLFW_KEY_W).boost); kb.key(GLFW_KEY_W, false)
        for (k in listOf(GLFW_KEY_F, GLFW_KEY_K)) { kb.key(k, true); kb.key(k, false) }
        assertEquals(before.first + 1 to before.second + 1, kb.poll(1 / 60.0).let { it.jump to it.item })
        kb.settings = kb.settings.copy(binds = emptyMap())
        assertTrue(hold(GLFW_KEY_W).boost)
    }
}
