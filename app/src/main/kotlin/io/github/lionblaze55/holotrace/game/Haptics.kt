/*
 * Short vibrations for hits, jumps and button presses (if the player has them on).
 */
package io.github.lionblaze55.holotrace.game

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import io.github.lionblaze55.holotrace.platform.Buzzer

class Haptics(ctx: Context) : Buzzer {
    private val vib: Vibrator? = if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    @Volatile override var enabled = true

    /**
     * Vibrates for [ms] milliseconds, at [strength] 0..1 of the motor's force where the phone can
     * vary it (most can; others buzz at their one strength). Does nothing with Vibration off.
     */
    override fun buzz(ms: Int, strength: Float) {
        val v = vib
        if (!enabled || v == null || !v.hasVibrator()) return
        val amp = if (strength < 0 || !v.hasAmplitudeControl()) VibrationEffect.DEFAULT_AMPLITUDE else (strength.coerceIn(0f, 1f) * 254 + 1).toInt()
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms.toLong(), amp)) }
    }
}
