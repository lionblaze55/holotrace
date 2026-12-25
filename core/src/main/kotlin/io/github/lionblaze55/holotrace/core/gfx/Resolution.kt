/*
 * Keeps the frame rate steady by changing the render resolution: drop it when frames run long,
 * raise it again when there's headroom. Ported from tickPerf in the web version.
 *
 * A display that tops out at 60 frames a second never shows headroom in its frame times, so after
 * a drop the resolution is also tried one step higher every so often; if that step proves too much
 * it comes back down and the next try waits longer.
 */
package io.github.lionblaze55.holotrace.core.gfx

import kotlin.math.max
import kotlin.math.min

class ResolutionGovernor(
    /** The lowest scale allowed (fraction of full resolution, per side). */
    private val floor: Float = 0.5f,
) {
    /** The current scale: 1 = full resolution. */
    var scale = 1f; private set
    private var acc = 0f
    private var n = 0
    private var cool = 0f
    private var long = 0
    private var retry = 10f
    private var upT = 10f
    private var probing = false
    private var ok = 0

    /**
     * Feeds one frame's time [dt] in seconds. Returns true when [scale] changed and the drawing
     * surface should be resized.
     */
    fun tick(dt: Float): Boolean {
        acc += min(dt, 0.034f)   // one long hitch must not read as a slow device
        n++
        cool -= dt
        if (dt > 0.0235f) long++
        if (n < 40) return false
        val avg = acc / n; val longFrac = long.toFloat() / n; val span = acc
        acc = 0f; n = 0; long = 0
        if (cool > 0) return false
        val slow = avg > 0.0183f || longFrac > 0.2f
        if (slow) {
            if (scale <= floor) return false
            if (probing) retry = min(120f, retry * 2)
            scale = max(floor, scale * 0.86f)
            cool = 1.2f
            probing = false
            upT = retry
            return true
        }
        if (probing && ++ok >= 3) { probing = false; retry = max(10f, retry * 0.7f) }
        if (scale >= 1f) return false
        upT -= span
        if (avg < 0.0135f || upT <= 0) {
            scale = min(1f, scale * 1.1f)
            cool = 2f
            probing = true
            ok = 0
            upT = retry
            return true
        }
        return false
    }

    /** Back to full resolution (after a settings change). */
    fun reset() {
        scale = 1f
        probing = false
        retry = 10f
        upT = 10f
    }
}
