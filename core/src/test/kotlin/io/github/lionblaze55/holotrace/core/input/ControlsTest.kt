/* What sticks, keys, triggers and buttons tell the game to do. */
package io.github.lionblaze55.holotrace.core.input

import io.github.lionblaze55.holotrace.core.sim.Input
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlsTest {
    private val c = Controls()
    private fun hold(seconds: Double): Input { var i = Input(); repeat((seconds / DT).toInt()) { i = c.poll(DT) }; return i }
    /** The on-screen joystick at ([x], [y]), then the controls. */
    private fun stick(x: Double, y: Double): Input { c.steer = Stick.steer(x, y); c.touchPull = Stick.pull(x, y); return c.poll(DT) }

    @Test fun flatOutUnlessYouSlowDown() {
        assertEquals(1.0, c.poll(DT).thr, 0.0)
        assertEquals("forward", 1.0, stick(0.0, -1.0).thr, 0.0)
        val hard = stick(0.98, 0.2)
        assertTrue("full lock", hard.steer > 0.98); assertEquals("a sagging thumb doesn't slow you", 1.0, hard.thr, 0.0)
    }

    @Test fun pullingBackEasesOffThenBrakes() {
        val a = stick(0.0, 0.4); val b = stick(0.0, 0.6)
        assertTrue(a.thr < 1 && b.thr < a.thr && !a.brake && !b.brake)
        assertTrue(stick(0.0, 1.0).brake)
        assertTrue("a full diagonal steers and brakes fully", stick(0.707, 0.707).let { it.brake && it.steer > 0.99 })
        assertFalse(stick(0.0, 0.0).brake)
    }

    @Test fun easingOffPausesBoostAndBrakingEndsIt() {
        c.boostOn = true
        assertTrue(c.poll(DT).boost); assertFalse(stick(0.0, 0.6).boost); assertTrue("resumed", stick(0.0, 0.0).boost)
        stick(0.0, 1.0); assertFalse("ended", stick(0.0, 0.0).boost)
    }

    @Test fun keysBuildUp() {
        c.keySlow = true; assertTrue("a tap eases off", hold(0.15).let { it.thr < 1 && !it.brake }); assertTrue("a hold brakes", hold(0.4).brake)
        c.keySlow = false; assertEquals(1.0, c.poll(DT).thr, 0.0)
        c.keyRight = true; assertTrue(c.poll(DT).steer in 0.01..0.2); assertEquals(1.0, hold(0.5).steer, 1e-9)
    }

    @Test fun theBrakeButtonBrakesAtOnce() { c.brake = true; assertTrue(c.poll(DT).brake) }

    @Test fun controllersSlowDownByStickOrTrigger() {
        c.padPull = 0.5; assertEquals(0.0, c.poll(DT).thr, 1e-9); c.padPull = 0.0
        c.triggerPull = 1.0; assertTrue(c.poll(DT).brake)
    }

    @Test fun touchBeatsKeysAndKeysBeatTilt() {
        assertEquals(0.4, c.poll(DT, tilt = 0.4).steer, 0.0)
        c.keyLeft = true; assertTrue(c.poll(DT, tilt = 0.4).steer < 0)
        c.steer = 0.9; assertEquals(0.9, c.poll(DT, tilt = 0.4).steer, 0.0)
        c.reset(); assertEquals(0.0, c.poll(DT).steer, 0.0)
    }

    private companion object { const val DT = 1 / 60.0 }
}
