/*
 * Riding with the keyboard. The default layout keeps both hands on the home row: the left hand
 * steers, the right hand does everything else. A controller comes in here too (see Gamepad). What
 * the keys, buttons and sticks add up to is worked out by [Controls] in core, the same as on the phone.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.core.input.Controls
import io.github.lionblaze55.holotrace.core.input.Stick
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.platform.PlayerControls
import org.lwjgl.glfw.GLFW.*

/** Everything a key or a controller button can do while riding, with its default [keys]. */
enum class Act(vararg val keys: Int) {
    LEFT(GLFW_KEY_A, GLFW_KEY_LEFT), RIGHT(GLFW_KEY_D, GLFW_KEY_RIGHT),
    SLOW(GLFW_KEY_S, GLFW_KEY_DOWN), BOOST(GLFW_KEY_W, GLFW_KEY_I, GLFW_KEY_UP),
    SHARP_LEFT(GLFW_KEY_J), SHARP_RIGHT(GLFW_KEY_L),
    JUMP(GLFW_KEY_SPACE), ITEM(GLFW_KEY_K),
}

class Keyboard : PlayerControls {
    private val controls = Controls()
    private val held = HashSet<Int>()
    /** What a controller's buttons are holding down; they count along with the keys. */
    private val padHeld = HashSet<Act>()

    override var settings = Settings()
    override var active = false; set(v) { field = v; if (!v) reset() }
    override fun poll(dt: Double): Input = controls.poll(dt)
    override fun reset() { controls.reset(); held.clear(); padHeld.clear() }
    override fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?) {}   // the HUD shows these

    /** True while [key] is down. */
    fun holds(key: Int) = key in held

    /** [key] (a GLFW key) went down or up. */
    fun key(key: Int, down: Boolean) {
        if (down) held += key else held -= key
        if (down) Act.entries.firstOrNull { key in it.keys }?.let(::press)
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
     * ([x] and [y], each -1 to 1; y is 1 pulled all the way back) and how far its left [trigger] is
     * squeezed (0 to 1). The stick steers and, pulled back, slows you down; so does the trigger.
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
        fun on(a: Act) = a in padHeld || a.keys.any { it in held }
        controls.keyLeft = on(Act.LEFT); controls.keyRight = on(Act.RIGHT)
        controls.keySlow = on(Act.SLOW); controls.keyBoost = on(Act.BOOST)
    }
}
