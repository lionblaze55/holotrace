/*
 * Shake to jump: a quick jolt of the phone counts as a press of JUMP, whatever controls are in use.
 */
package io.github.lionblaze55.holotrace.game

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Watches for a sharp shake and calls [onShake]. It listens only while it's [wanted] (the setting
 * is on) and the app is [resumed], so it costs nothing otherwise.
 */
class Shake(ctx: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    // the phone's movement without gravity; older phones without that sensor get the raw one, with gravity taken out below
    private val linear: Sensor? = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val sensor: Sensor? = linear ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val grav = FloatArray(3)
    private var last = 0L
    private var on = false

    /** Whether the player has shake to jump turned on. */
    var wanted = false; set(v) { field = v; update() }
    /** Whether the app is in front. */
    var resumed = false; set(v) { field = v; update() }

    private fun update() {
        val want = wanted && resumed && sensor != null
        if (want && !on) { sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME); on = true }
        else if (!want && on) { sm.unregisterListener(this); on = false }
    }

    override fun onSensorChanged(e: SensorEvent) {
        var x = e.values[0]; var y = e.values[1]; var z = e.values[2]
        if (linear == null) {
            // take out gravity: a slow average of the reading is gravity, what's left is movement
            grav[0] += (x - grav[0]) * 0.1f; grav[1] += (y - grav[1]) * 0.1f; grav[2] += (z - grav[2]) * 0.1f
            x -= grav[0]; y -= grav[1]; z -= grav[2]
        }
        val t = e.timestamp / 1_000_000L
        if (sqrt(x * x + y * y + z * z) > THRESHOLD && t - last > COOLDOWN_MS) { last = t; onShake() }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private companion object {
        /** How hard a shake has to be, m/s² (about 1.3 g): more than a bump in the hand. */
        const val THRESHOLD = 13f
        /** One shake is one jump: ignore anything for this long after one. */
        const val COOLDOWN_MS = 400L
    }
}
