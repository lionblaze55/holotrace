/*
 * Riding with the keyboard. The default layout keeps both hands on the home row: the left hand
 * steers, the right hand does everything else. What the keys add up to is worked out by [Controls]
 * in core, the same as on the phone.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.core.input.Controls
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.platform.PlayerControls
import org.lwjgl.glfw.GLFW.*

/** Everything a key can do while riding, with its default [keys]. */
enum class Act(vararg val keys: Int) {
    LEFT(GLFW_KEY_A, GLFW_KEY_LEFT), RIGHT(GLFW_KEY_D, GLFW_KEY_RIGHT),
    SLOW(GLFW_KEY_S, GLFW_KEY_DOWN), BOOST(GLFW_KEY_W, GLFW_KEY_I, GLFW_KEY_UP),
    SHARP_LEFT(GLFW_KEY_J), SHARP_RIGHT(GLFW_KEY_L),
    JUMP(GLFW_KEY_SPACE), ITEM(GLFW_KEY_K),
}

class Keyboard : PlayerControls {
    private val controls = Controls()
    private val held = HashSet<Int>()

    override var settings = Settings()
    override var active = false; set(v) { field = v; if (!v) reset() }
    override fun poll(dt: Double): Input = controls.poll(dt)
    override fun reset() { controls.reset(); held.clear() }
    override fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?) {}   // the HUD shows these

    /** True while [key] is down. */
    fun holds(key: Int) = key in held

    /** [key] (a GLFW key) went down or up. */
    fun key(key: Int, down: Boolean) {
        if (down) held += key else held -= key
        if (down) when (Act.entries.firstOrNull { key in it.keys }) {
            Act.JUMP -> controls.jumps++
            Act.ITEM -> controls.items++
            Act.SHARP_LEFT -> controls.snapsLeft++
            Act.SHARP_RIGHT -> controls.snapsRight++
            else -> {}
        }
        fun on(a: Act) = a.keys.any { it in held }
        controls.keyLeft = on(Act.LEFT); controls.keyRight = on(Act.RIGHT)
        controls.keySlow = on(Act.SLOW); controls.keyBoost = on(Act.BOOST)
    }
}
