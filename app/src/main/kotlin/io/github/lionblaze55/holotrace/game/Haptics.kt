/*
 * Short vibrations for hits, jumps and button presses (if the player has them on).
 */
package io.github.lionblaze55.holotrace.game

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class Haptics(ctx: Context) {
    private val vib: Vibrator? = if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    @Volatile var enabled = true

    /** Vibrates for [ms] milliseconds. */
    fun buzz(ms: Int) {
        val v = vib
        if (!enabled || v == null || !v.hasVibrator()) return
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) }
    }
}
