/*
 * Tilt steering: reads gravity from the accelerometer and turns it into an angle, the way the
 * phone is turned like a steering wheel in landscape.
 */
package io.github.lionblaze55.holotrace.game

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import kotlin.math.atan2

/** The phone's tilt from the accelerometer, for tilt steering. Listens only between [start] and [stop]. */
class Tilt(private val ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    /** The steering angle in radians, positive turning right. */
    @Volatile var angle = 0.0; private set
    private var on = false

    /** Starts listening to the sensor (when the app comes to the front). */
    fun start() { if (!on && sensor != null) { sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME); on = true } }
    /** Stops listening, to save battery (when the app goes to the back). */
    fun stop() { if (on) { sm.unregisterListener(this); on = false } }

    override fun onSensorChanged(e: SensorEvent) {
        @Suppress("DEPRECATION")
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        val gx = e.values[0].toDouble(); val gy = e.values[1].toDouble()
        // gravity in screen coordinates, whichever way round the phone is held
        val (sx, sy) = when (rot) {
            Surface.ROTATION_90 -> -gy to gx
            Surface.ROTATION_180 -> -gx to -gy
            Surface.ROTATION_270 -> gy to -gx
            else -> gx to gy
        }
        angle = atan2(sx, sy)
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
