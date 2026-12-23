/*
 * A controller on Linux does what the wiki says it does.
 */
package io.github.lionblaze55.holotrace.pc

import org.lwjgl.glfw.GLFW.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GamepadTest {
    private val kb = Keyboard().apply { active = true }
    private var starts = 0
    private var backs = 0
    /** What the menus were sent: "+263" is that key going down, "-263" it being let go. */
    private val sent = ArrayList<String>()
    private var now = 0.0
    private var scrolled = 0f
    private val pad = Gamepad(
        kb, menuKey = { key, down -> sent += (if (down) "+" else "-") + key }, scroll = { scrolled += it }, onStart = { starts++ }, onBack = { backs++ }, onPress = {}, say = {},
    )
    private val buttons = BooleanArray(GLFW_GAMEPAD_BUTTON_LAST + 1)
    private val axes = FloatArray(GLFW_GAMEPAD_AXIS_LAST + 1).also { letGo(it) }

    private fun letGo(a: FloatArray) { a.fill(0f); a[GLFW_GAMEPAD_AXIS_LEFT_TRIGGER] = -1f; a[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER] = -1f }
    /** One frame of the controller as it is now, and what the match gets from it. */
    private fun frame(): io.github.lionblaze55.holotrace.core.sim.Input { now += 1 / 60.0; pad.feed(buttons, axes, now); return kb.poll(1 / 60.0) }
    private fun tap(b: Int) { buttons[b] = true; frame(); buttons[b] = false; frame() }

    @Test fun theStickSteersAndSlows() {
        assertEquals(0.0, frame().steer, 0.0)
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = -1f; assertEquals(-1.0, frame().steer, 0.01)
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 1f; assertEquals(1.0, frame().steer, 0.01)
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 0f; axes[GLFW_GAMEPAD_AXIS_LEFT_Y] = 0.5f
        val easing = frame(); assertTrue(easing.thr < 1 && !easing.brake)
        axes[GLFW_GAMEPAD_AXIS_LEFT_Y] = 1f; assertTrue(frame().brake)
    }

    @Test fun theTriggersSlowAndBoost() {
        assertEquals(1.0, frame().thr, 0.0, "let go, you ride flat out"); assertFalse(frame().boost)
        axes[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER] = 1f; assertTrue(frame().boost)
        axes[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER] = -1f; assertFalse(frame().boost)
        axes[GLFW_GAMEPAD_AXIS_LEFT_TRIGGER] = 0f; val half = frame(); assertTrue(half.thr < 1 && !half.brake)
        axes[GLFW_GAMEPAD_AXIS_LEFT_TRIGGER] = 1f; assertTrue(frame().brake)
    }

    @Test fun buttonsCountOncePerPress() {
        val before = frame().let { listOf(it.jump, it.jump, it.item, it.item, it.snapL, it.snapR) }
        var jumps = 0; var items = 0
        for (b in listOf(GLFW_GAMEPAD_BUTTON_A, GLFW_GAMEPAD_BUTTON_B)) { tap(b); jumps++ }
        for (b in listOf(GLFW_GAMEPAD_BUTTON_X, GLFW_GAMEPAD_BUTTON_Y)) { tap(b); items++ }
        tap(GLFW_GAMEPAD_BUTTON_LEFT_BUMPER); tap(GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER)
        // held for many frames, a button is still one press
        buttons[GLFW_GAMEPAD_BUTTON_A] = true; repeat(30) { frame() }; buttons[GLFW_GAMEPAD_BUTTON_A] = false; jumps++
        val after = frame()
        assertEquals(before[0] + jumps, after.jump); assertEquals(before[2] + items, after.item)
        assertEquals(before[4] + 1, after.snapL); assertEquals(before[5] + 1, after.snapR)
    }

    @Test fun theDpadWorksLikeTheArrowKeys() {
        buttons[GLFW_GAMEPAD_BUTTON_DPAD_LEFT] = true; repeat(60) { frame() }; assertEquals(-1.0, frame().steer, 0.01)
        buttons[GLFW_GAMEPAD_BUTTON_DPAD_LEFT] = false; buttons[GLFW_GAMEPAD_BUTTON_DPAD_UP] = true; assertTrue(frame().boost)
    }

    @Test fun startPausesEvenWhenNotRiding() {
        tap(GLFW_GAMEPAD_BUTTON_START); assertEquals(1, starts)
        kb.active = false
        tap(GLFW_GAMEPAD_BUTTON_START); assertEquals(2, starts)
    }

    @Test fun nothingSticksWhenItIsUnpluggedOrPaused() {
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 1f; axes[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER] = 1f
        assertTrue(frame().boost)
        // unplugged: the game feeds one last frame with everything let go
        letGo(axes); val gone = frame()
        assertEquals(0.0, gone.steer, 0.0); assertFalse(gone.boost)
        // paused with the stick held over: riding again starts from what's held now
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 1f; frame()
        kb.active = false; letGo(axes); frame(); kb.active = true
        assertEquals(0.0, frame().steer, 0.0)
    }

    @Test fun theKeyboardStillWorksBesideIt() {
        frame()
        kb.key(GLFW_KEY_W, true); assertTrue(frame().boost)
        kb.key(GLFW_KEY_W, false); assertFalse(frame().boost)
    }

    @Test fun inMenusTheDpadAndStickAreArrowKeys() {
        kb.active = false
        buttons[GLFW_GAMEPAD_BUTTON_DPAD_DOWN] = true; frame(); buttons[GLFW_GAMEPAD_BUTTON_DPAD_DOWN] = false; frame()
        assertEquals(listOf("+$GLFW_KEY_DOWN", "-$GLFW_KEY_DOWN"), sent); sent.clear()
        // a small push of the stick does nothing; a full one is one press, and a change of mind is another
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 0.3f; frame(); assertTrue(sent.isEmpty())
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 1f; repeat(5) { frame() }
        axes[GLFW_GAMEPAD_AXIS_LEFT_X] = 0f; axes[GLFW_GAMEPAD_AXIS_LEFT_Y] = -1f; frame()
        letGo(axes); frame()
        assertEquals(listOf("+$GLFW_KEY_RIGHT", "-$GLFW_KEY_RIGHT", "+$GLFW_KEY_UP", "-$GLFW_KEY_UP"), sent)
    }

    @Test fun aHeldDirectionRepeatsLikeAKey() {
        kb.active = false
        buttons[GLFW_GAMEPAD_BUTTON_DPAD_RIGHT] = true
        repeat(20) { frame() }; assertEquals(1, sent.size, "not yet, a third of a second in")
        repeat(40) { frame() }
        assertTrue(sent.size in 4..6, "about one a moment after that: ${sent.size}"); assertTrue(sent.all { it == "+$GLFW_KEY_RIGHT" })
    }

    @Test fun inMenusAPressesAndBGoesBack() {
        kb.active = false
        val before = frame().jump
        buttons[GLFW_GAMEPAD_BUTTON_A] = true; frame(); frame(); buttons[GLFW_GAMEPAD_BUTTON_A] = false; frame()
        assertEquals(listOf("+$GLFW_KEY_ENTER", "-$GLFW_KEY_ENTER"), sent)
        tap(GLFW_GAMEPAD_BUTTON_B); assertEquals(1, backs)
        assertEquals(before, frame().jump, "and nobody jumped")
    }

    @Test fun theRightStickScrollsMenus() {
        kb.active = false
        axes[GLFW_GAMEPAD_AXIS_RIGHT_Y] = 1f; repeat(60) { frame() }
        assertTrue(scrolled in 10f..18f, "about a dozen notches down in a second: $scrolled")
        letGo(axes); val at = scrolled; repeat(10) { frame() }; assertEquals(at, scrolled)
    }

    @Test fun ridingSendsNothingToTheMenus() {
        buttons[GLFW_GAMEPAD_BUTTON_DPAD_LEFT] = true; buttons[GLFW_GAMEPAD_BUTTON_A] = true; frame()
        axes[GLFW_GAMEPAD_AXIS_LEFT_Y] = 1f; tap(GLFW_GAMEPAD_BUTTON_B)
        assertTrue(sent.isEmpty()); assertEquals(0, backs)
        // and a direction held when the match starts is let go of in the menus
        buttons.fill(false); letGo(axes); frame()
        kb.active = false; buttons[GLFW_GAMEPAD_BUTTON_DPAD_UP] = true; frame(); kb.active = true; frame()
        assertEquals(listOf("+$GLFW_KEY_UP", "-$GLFW_KEY_UP"), sent)
    }
}
