/*
 * Game controllers on Linux. GLFW knows the layout of most of them (Xbox, PlayStation, Switch Pro
 * and many more), so a button here is named for where it sits on an Xbox controller, whatever is
 * printed on it. The layout is the Android one (docs/Controls.md).
 *
 * GLFW ships with layouts for the common controllers. More come from gamecontrollerdb.txt, packed
 * with the game, and from SDL_GAMECONTROLLERCONFIG if it's set (Steam sets it), in the same format.
 *
 * In a match the controller rides. In the menus its D-pad or left stick moves the highlight, A
 * presses what's highlighted and B goes back, by standing in for the arrow keys, Enter and Esc. The
 * right stick scrolls.
 */
package io.github.lionblaze55.holotrace.pc

import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWGamepadState
import org.lwjgl.system.MemoryUtil
import kotlin.math.abs
import kotlin.math.max

/**
 * @param keys where riding goes: a controller counts along with the keyboard.
 * @param menuKey presses or lets go of a key (GLFW's number for it) in the menus.
 * @param scroll scrolls the menu on screen by that many notches of a mouse wheel (down is positive).
 * @param onStart the Start button was pressed (pause, or carry on).
 * @param onBack B was pressed in a menu (the same as Esc).
 * @param onPress any button was pressed while riding (skips the flyover).
 * @param say tells the player something, such as that a controller was found.
 */
class Gamepad(
    private val keys: Keyboard, private val menuKey: (key: Int, down: Boolean) -> Unit, private val scroll: (Float) -> Unit,
    private val onStart: () -> Unit, private val onBack: () -> Unit, private val onPress: () -> Unit, private val say: (String) -> Unit,
) {
    private val state = GLFWGamepadState.create()
    private val buttons = BooleanArray(GLFW_GAMEPAD_BUTTON_LAST + 1)
    private val axes = FloatArray(GLFW_GAMEPAD_AXIS_LAST + 1)
    private val was = BooleanArray(buttons.size)
    private val holding = HashSet<Act>()
    private var hadOne = false
    /** The arrow key the D-pad or stick is holding in a menu (0 for none), and when it next repeats. */
    private var arrow = 0
    private var repeatAt = 0.0
    private var last = 0.0

    /** Loads the extra layouts, says which controllers are plugged in now, and keeps saying as they come and go. */
    fun watch() {
        Gamepad::class.java.getResourceAsStream("/gamecontrollerdb.txt")?.use { learn(it.readBytes().decodeToString()) }
        System.getenv("SDL_GAMECONTROLLERCONFIG")?.let(::learn)
        for (jid in GLFW_JOYSTICK_1..GLFW_JOYSTICK_LAST) if (glfwJoystickPresent(jid)) announce(jid)
        glfwSetJoystickCallback { jid, event -> if (event == GLFW_CONNECTED) announce(jid) else say("Controller unplugged") }
    }

    /** Teaches GLFW the controller [layouts] (one to a line, in SDL's format). Lines it can't use are skipped. */
    private fun learn(layouts: String) {
        val text = MemoryUtil.memASCII(layouts)
        try { glfwUpdateGamepadMappings(text) } finally { MemoryUtil.memFree(text) }
    }

    private fun announce(jid: Int) {
        if (glfwJoystickIsGamepad(jid)) { say("Controller ready: ${glfwGetGamepadName(jid)}"); return }
        // a stick or wheel GLFW has no layout for: say so, and leave what it is in the terminal for a bug report
        val name = glfwGetJoystickName(jid) ?: "unknown"
        say("Holotrace doesn't know this controller's layout: $name")
        System.err.println("Controller without a known layout: $name (id ${glfwGetJoystickGUID(jid)})")
    }

    /** Reads every controller plugged in and passes what they're doing to the match. Called once a frame. */
    fun poll() {
        buttons.fill(false); axes.fill(0f)
        axes[GLFW_GAMEPAD_AXIS_LEFT_TRIGGER] = -1f; axes[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER] = -1f   // let go
        var found = false
        for (jid in GLFW_JOYSTICK_1..GLFW_JOYSTICK_LAST) {
            if (!glfwJoystickPresent(jid) || !glfwJoystickIsGamepad(jid) || !glfwGetGamepadState(jid, state)) continue
            found = true
            // with more than one plugged in, whichever is being used wins
            for (b in buttons.indices) if (state.buttons(b).toInt() == GLFW_PRESS) buttons[b] = true
            for (a in axes.indices) {
                val v = state.axes(a)
                val trigger = a == GLFW_GAMEPAD_AXIS_LEFT_TRIGGER || a == GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER
                if (if (trigger) v > axes[a] else abs(v) > abs(axes[a])) axes[a] = v
            }
        }
        // once more after the last one is unplugged, so nothing it was holding sticks
        if (found || hadOne) feed(buttons, axes, System.nanoTime() / 1e9)
        hadOne = found
    }

    /**
     * What a controller's [buttons] and [axes] mean at time [now], in seconds (both numbered as GLFW
     * numbers a gamepad's; a trigger's axis runs from -1 let go to 1 squeezed).
     */
    internal fun feed(buttons: BooleanArray, axes: FloatArray, now: Double) {
        fun pressed(b: Int) = buttons[b] && !was[b]
        if (pressed(GLFW_GAMEPAD_BUTTON_START)) onStart()
        if (!keys.active) menus(buttons, axes, now)
        else {
            hold(0, now)
            if (buttons.indices.any { pressed(it) }) onPress()
            if (pressed(GLFW_GAMEPAD_BUTTON_A) || pressed(GLFW_GAMEPAD_BUTTON_B)) keys.press(Act.JUMP)
            if (pressed(GLFW_GAMEPAD_BUTTON_X) || pressed(GLFW_GAMEPAD_BUTTON_Y)) keys.press(Act.ITEM)
            if (pressed(GLFW_GAMEPAD_BUTTON_LEFT_BUMPER)) keys.press(Act.SHARP_LEFT)
            if (pressed(GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER)) keys.press(Act.SHARP_RIGHT)
            holding.clear()
            if (buttons[GLFW_GAMEPAD_BUTTON_DPAD_LEFT]) holding += Act.LEFT
            if (buttons[GLFW_GAMEPAD_BUTTON_DPAD_RIGHT]) holding += Act.RIGHT
            if (buttons[GLFW_GAMEPAD_BUTTON_DPAD_DOWN]) holding += Act.SLOW
            if (buttons[GLFW_GAMEPAD_BUTTON_DPAD_UP] || squeeze(axes[GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER]) > BOOST_AT) holding += Act.BOOST
            keys.pad(holding, axes[GLFW_GAMEPAD_AXIS_LEFT_X], axes[GLFW_GAMEPAD_AXIS_LEFT_Y], squeeze(axes[GLFW_GAMEPAD_AXIS_LEFT_TRIGGER]))
        }
        buttons.copyInto(was)
        last = now
    }

    /** In a menu: the D-pad or stick is the arrow keys, A is Enter and B is back. */
    private fun menus(buttons: BooleanArray, axes: FloatArray, now: Double) {
        val x = axes[GLFW_GAMEPAD_AXIS_LEFT_X]; val y = axes[GLFW_GAMEPAD_AXIS_LEFT_Y]
        hold(when {
            buttons[GLFW_GAMEPAD_BUTTON_DPAD_LEFT] -> GLFW_KEY_LEFT
            buttons[GLFW_GAMEPAD_BUTTON_DPAD_RIGHT] -> GLFW_KEY_RIGHT
            buttons[GLFW_GAMEPAD_BUTTON_DPAD_UP] -> GLFW_KEY_UP
            buttons[GLFW_GAMEPAD_BUTTON_DPAD_DOWN] -> GLFW_KEY_DOWN
            // the stick: whichever way it's pushed furthest, once it's pushed well over
            max(abs(x), abs(y)) < STICK_AT -> 0
            abs(x) > abs(y) -> if (x < 0) GLFW_KEY_LEFT else GLFW_KEY_RIGHT
            else -> if (y < 0) GLFW_KEY_UP else GLFW_KEY_DOWN
        }, now)
        if (buttons[GLFW_GAMEPAD_BUTTON_A] != was[GLFW_GAMEPAD_BUTTON_A]) menuKey(GLFW_KEY_ENTER, buttons[GLFW_GAMEPAD_BUTTON_A])
        if (buttons[GLFW_GAMEPAD_BUTTON_B] && !was[GLFW_GAMEPAD_BUTTON_B]) onBack()
        val ry = axes[GLFW_GAMEPAD_AXIS_RIGHT_Y]
        if (abs(ry) > SCROLL_AT) scroll(ry * SCROLL_SPEED * (now - last).coerceIn(0.0, 0.1).toFloat())
    }

    /** Holds down arrow key [key] (0 for none) in the menus. Held, it repeats like a keyboard's. */
    private fun hold(key: Int, now: Double) {
        if (key != arrow) {
            if (arrow != 0) menuKey(arrow, false)
            arrow = key
            if (key != 0) { menuKey(key, true); repeatAt = now + REPEAT_AFTER }
        } else if (key != 0 && now >= repeatAt) { menuKey(key, true); repeatAt = now + REPEAT_EVERY }
    }

    /** A trigger's axis as 0 (let go) to 1 (squeezed). */
    private fun squeeze(axis: Float) = max(0f, (axis + 1) / 2)

    private companion object {
        /** How far the right trigger is squeezed before boost comes on. */
        const val BOOST_AT = 0.3f
        /** How far the stick is pushed before it moves the highlight in a menu. */
        const val STICK_AT = 0.6f
        /** A held direction moves the highlight again after this long, and then this often (seconds). */
        const val REPEAT_AFTER = 0.4
        const val REPEAT_EVERY = 0.13
        /** How far the right stick is pushed before it scrolls, and how fast at full push (mouse-wheel notches a second). */
        const val SCROLL_AT = 0.25f
        const val SCROLL_SPEED = 14f
    }
}
