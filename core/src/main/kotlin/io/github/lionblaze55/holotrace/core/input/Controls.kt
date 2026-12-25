/*
 * Turns what the player is touching, pressing and pulling into the [Input] the game rides by. It
 * knows nothing about the platform: the app's ControlsView feeds it from the touch screen, keyboard
 * and controllers, and any other version of the game can do the same.
 *
 * You always ride flat out unless you slow down. Anything with travel in it (a stick, a trigger, a
 * key held for a moment) eases you off in proportion and brakes at the end of its travel; a brake
 * button brakes at once.
 */
package io.github.lionblaze55.holotrace.core.input

import io.github.lionblaze55.holotrace.core.sim.Input
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/** What a thumb stick (on screen or on a controller) at some position means. */
object Stick {
    /**
     * What to multiply a stick's ([x], [y]) by so its round travel fills a square. A stick pushed all
     * the way at a slant can't reach the end of either axis, so without this you couldn't steer and
     * brake fully at once.
     */
    private fun squared(x: Double, y: Double): Double { val m = max(abs(x), abs(y)); return if (m < 1e-4) 1.0 else hypot(x, y) / m }

    /** A position along one axis, with a little slack in the middle. */
    private fun slack(v: Double) = if (abs(v) < 0.14) 0.0 else ((v - sign(v) * 0.14) / 0.86).coerceIn(-1.0, 1.0)

    /** Steering, -1 (left) to 1, for a stick at ([x], [y]), each -1 to 1. */
    fun steer(x: Double, y: Double): Double = slack(x * squared(x, y))

    /**
     * How far back the stick is pulled, 0 to 1 for a full brake ([y] is 1 all the way back). The first
     * bit does nothing, so a thumb that sags while steering hard doesn't slow you down.
     */
    fun pull(x: Double, y: Double): Double = ((slack(y * squared(x, y)) - 0.15) / 0.6).coerceIn(0.0, 1.0)
}

/** Everything the player is doing right now. The setters are for the UI thread; the game thread calls [poll]. */
class Controls {
    // ---- keys, or a controller's buttons, held down
    @Volatile var keyLeft = false
    @Volatile var keyRight = false
    @Volatile var keySlow = false
    @Volatile var keyBoost = false

    /** Steering from a touch or a stick, -1 to 1, or null while nobody's steering that way. Beats the keys. */
    @Volatile var steer: Double? = null
    /** How far back the on-screen joystick, a controller's stick and its trigger are pulled, 0 to 1 (see [Stick.pull]). */
    @Volatile var touchPull = 0.0
    @Volatile var padPull = 0.0
    @Volatile var triggerPull = 0.0
    /** A brake button is held. */
    @Volatile var brake = false
    /** Boost is switched on (the on-screen button toggles it). Braking switches it off. */
    @Volatile var boostOn = false

    // ---- presses so far: the game acts each time one goes up
    @Volatile var jumps = 0
    @Volatile var items = 0
    @Volatile var snapsLeft = 0
    @Volatile var snapsRight = 0

    /** How far a held steering key has built up (-1 to 1), and a held brake key (0 to 1). */
    private var keySteer = 0.0
    private var keyPull = 0.0

    /** Lets go of everything (between matches). The press counts stay, as the game compares them with the last ones it saw. */
    fun reset() {
        keyLeft = false
        keyRight = false
        keySlow = false
        keyBoost = false
        steer = null
        touchPull = 0.0
        padPull = 0.0
        triggerPull = 0.0
        brake = false
        boostOn = false
    }

    /**
     * The controls for the next game tick, [dt] seconds after the last. [tilt] is steering from
     * tilting the phone, or null when that's off; anything else that steers beats it.
     */
    fun poll(dt: Double, tilt: Double? = null): Input {
        // a held key builds up over a moment, so a tap is a nudge and a hold is full lock or a full brake
        val dir = (if (keyRight) 1 else 0) - (if (keyLeft) 1 else 0)
        val turningBack = keySteer != 0.0 && sign(keySteer) != dir.toDouble()
        keySteer = if (dir == 0) 0.0 else (keySteer + dir * dt * KEY_STEER_RATE * (if (turningBack) 2 else 1)).coerceIn(-1.0, 1.0)
        keyPull = if (keySlow) min(1.0, keyPull + dt / KEY_BRAKE_TIME) else 0.0

        val pull = max(max(touchPull, padPull), max(triggerPull, keyPull))
        val braking = brake || pull >= 1
        if (braking) boostOn = false
        return Input().also {
            it.steer = steer ?: if (dir != 0) keySteer else tilt ?: 0.0
            it.thr = 1 - 2 * pull
            it.brake = braking
            // easing off pauses the boost; letting go resumes it
            it.boost = (keyBoost || boostOn) && pull < BOOST_PAUSE
            it.jump = jumps
            it.item = items
            it.snapL = snapsLeft; it.snapR = snapsRight
        }
    }

    private companion object {
        /** How fast a held key builds up steering, in full locks per second. */
        const val KEY_STEER_RATE = 4.5
        /** How long a brake key is held before it brakes fully, in seconds; until then it eases you off. */
        const val KEY_BRAKE_TIME = 0.35
        /** Pulled back further than this, boost waits. */
        const val BOOST_PAUSE = 0.25
    }
}
