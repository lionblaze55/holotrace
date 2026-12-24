/*
 * Riding with the keyboard. The default layout keeps both hands on the home row: the left hand
 * steers, the right hand does everything else. A controller comes in here too (see Gamepad). What
 * the keys, buttons and sticks add up to is worked out by [Controls] in core, the same as on the
 * phone, and the player can change which key does what (core/input/Binds.kt).
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Binds
import io.github.lionblaze55.holotrace.core.input.Controls
import io.github.lionblaze55.holotrace.core.input.Stick
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.platform.PlayerControls
import io.github.lionblaze55.holotrace.platform.Rebindable
import org.lwjgl.glfw.GLFW.*

/** Waits for the player to press a new key, for both kinds of device. */
abstract class Listener : Rebindable {
    private var heard: ((Int?) -> Unit)? = null
    val listening get() = heard != null
    override fun listen(heard: (Int?) -> Unit) { this.heard = heard }
    override fun stopListening() { heard = null }
    /** [code] was pressed, or null: the player backed out. */
    fun hear(code: Int?) { val h = heard; heard = null; h?.invoke(code) }
}

/** The keyboard's keys. Codes are GLFW's, which go by where a key is, not what's printed on it. */
object Keys : Listener() {
    override val id = "keys"
    override val label = "Keyboard"
    override val defaults = Binds(mapOf(
        Act.LEFT to listOf(GLFW_KEY_A, GLFW_KEY_LEFT), Act.RIGHT to listOf(GLFW_KEY_D, GLFW_KEY_RIGHT),
        Act.SLOW to listOf(GLFW_KEY_S, GLFW_KEY_DOWN), Act.BOOST to listOf(GLFW_KEY_W, GLFW_KEY_I, GLFW_KEY_UP),
        Act.SHARP_LEFT to listOf(GLFW_KEY_J), Act.SHARP_RIGHT to listOf(GLFW_KEY_L),
        Act.JUMP to listOf(GLFW_KEY_SPACE), Act.ITEM to listOf(GLFW_KEY_K),
    ))

    private val NAMES = mapOf(
        GLFW_KEY_LEFT to "Left arrow", GLFW_KEY_RIGHT to "Right arrow", GLFW_KEY_UP to "Up arrow", GLFW_KEY_DOWN to "Down arrow",
        GLFW_KEY_SPACE to "Space", GLFW_KEY_ENTER to "Enter", GLFW_KEY_TAB to "Tab", GLFW_KEY_BACKSPACE to "Backspace",
        GLFW_KEY_LEFT_SHIFT to "Left Shift", GLFW_KEY_RIGHT_SHIFT to "Right Shift", GLFW_KEY_LEFT_CONTROL to "Left Ctrl",
        GLFW_KEY_RIGHT_CONTROL to "Right Ctrl", GLFW_KEY_LEFT_ALT to "Left Alt", GLFW_KEY_RIGHT_ALT to "Right Alt",
        GLFW_KEY_CAPS_LOCK to "Caps Lock", GLFW_KEY_INSERT to "Insert", GLFW_KEY_DELETE to "Delete", GLFW_KEY_HOME to "Home",
        GLFW_KEY_END to "End", GLFW_KEY_PAGE_UP to "Page Up", GLFW_KEY_PAGE_DOWN to "Page Down", GLFW_KEY_KP_ENTER to "Keypad Enter",
    )

    /** What this keyboard's own layout prints on the key, where GLFW can tell; a name or number for the rest. */
    override fun name(code: Int): String {
        NAMES[code]?.let { return it }
        if (code in GLFW_KEY_F1..GLFW_KEY_F25) return "F${code - GLFW_KEY_F1 + 1}"
        val printed = glfwGetKeyName(code, 0)?.uppercase() ?: return "Key $code"
        return if (code in GLFW_KEY_KP_0..GLFW_KEY_KP_EQUAL) "Keypad $printed" else printed
    }
}

class Keyboard : PlayerControls {
    private val controls = Controls()
    private val held = HashSet<Int>()
    /** What a controller's buttons are holding down; they count along with the keys. */
    private val padHeld = HashSet<Act>()

    /** What each key does, and each controller button. */
    private var binds = Keys.defaults
    var padBinds = Buttons.defaults; private set
    override val rebindable = listOf(Keys, Buttons)

    override var settings = Settings()
        set(v) { field = v; binds = Binds.from(v.binds[Keys.id], Keys.defaults); padBinds = Binds.from(v.binds[Buttons.id], Buttons.defaults) }
    override var active = false; set(v) { field = v; if (!v) reset() }
    override fun poll(dt: Double): Input = controls.poll(dt)
    override fun reset() { controls.reset(); held.clear(); padHeld.clear() }
    override fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?) {}   // the HUD shows these

    /** True while [key] is down. */
    fun holds(key: Int) = key in held

    /** [key] (a GLFW key) went down or up. */
    fun key(key: Int, down: Boolean) {
        if (down) held += key else held -= key
        if (down) binds.act(key)?.let(::press)
        refresh()
    }

    /** One press of [a], from a key or a controller button. Jumps, items and sharp turns happen once per press. */
    fun press(a: Act) {
        when (a) {
            Act.JUMP -> controls.jumps++
            Act.ITEM -> controls.items++
            Act.SHARP_LEFT -> controls.snapsLeft++
            Act.SHARP_RIGHT -> controls.snapsRight++
            else -> {}
        }
    }

    /**
     * What a controller is doing right now: the actions its buttons are [holding], its left stick
     * ([x] and [y], each -1 to 1; y is 1 pulled all the way back) and how far the trigger that slows
     * you down is squeezed ([trigger], 0 to 1). The stick steers and, pulled back, slows you down too.
     */
    fun pad(holding: Set<Act>, x: Float, y: Float, trigger: Float) {
        padHeld.clear(); padHeld += holding
        controls.steer = Stick.steer(x.toDouble(), y.toDouble()).takeIf { it != 0.0 }
        controls.padPull = Stick.pull(x.toDouble(), y.toDouble())
        controls.triggerPull = ((trigger - 0.05) / 0.8).coerceIn(0.0, 1.0)
        refresh()
    }

    /** Works out what's held, from the keys and the controller together. */
    private fun refresh() {
        fun on(a: Act) = a in padHeld || held.any { binds.act(it) == a }
        controls.keyLeft = on(Act.LEFT); controls.keyRight = on(Act.RIGHT)
        controls.keySlow = on(Act.SLOW); controls.keyBoost = on(Act.BOOST)
    }
}
