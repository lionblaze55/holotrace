/*
 * The cycle models: nothing of a body may sit inside the open middle of one of its wheels, where
 * it would show through the glowing wheel face.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.gfx.model.SPECS
import io.github.lionblaze55.holotrace.core.gfx.model.Slots
import io.github.lionblaze55.holotrace.core.gfx.model.chassisModel
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Builds every chassis at several body shapes and looks for body surface inside a wheel. */
class WheelClearTest {
    /** How many sample points of [d]'s solid surface lie inside the open middle of a wheel, with a note on the first few. */
    private fun inside(d: Design): Pair<Int, String> {
        val sp = SPECS.getValue(d.chassis)
        val len = d.slider("len").toFloat()
        val sz = d.slider("wid").toFloat()
        val k = d.slider("whl").toFloat()
        val half = sp.b.last()[0] * len; val back = sp.b.first()[0] * len
        val mesh = chassisModel(d).mesh.lit!!; val p = mesh.pos
        var n = 0; val notes = StringBuilder()
        for (w in sp.wheels) {
            val rw = w.r * k; val out = if (w.z != 0f) 0.3f else 1f
            val cx = if (w.side < 0) back - rw * out else half + rw * out
            val ri = rw - min(0.13f, rw * 0.2f)
            for (cz in if (w.z != 0f) listOf(w.z * sz, -w.z * sz) else listOf(0f)) {
                var t = 0
                while (t < p.size) {
                    // points spread over the triangle
                    for (a in 0..6) for (b in 0..6 - a) {
                        val u = a / 6f; val v = b / 6f; val q = 1 - u - v
                        val x = p[t] * q + p[t + 3] * u + p[t + 6] * v; val y = p[t + 1] * q + p[t + 4] * u + p[t + 7] * v; val z = p[t + 2] * q + p[t + 5] * u + p[t + 8] * v
                        val r = hypot(x - cx, y - rw)
                        // inside the rim, between the wheel's two faces, and not the wheel's own hub
                        if (r < ri - 0.02f && r > 0.14f && abs(z - cz) < w.w - 0.02f) {
                            if (n < 4) notes.append(" [${Slots.ALL[mesh.slot[t / 3].toInt()]} at r=%.2f dx=%.2f dy=%.2f dz=%.2f]".format(r, x - cx, y - rw, z - cz))
                            n++
                        }
                    }
                    t += 9
                }
            }
        }
        return n to notes.toString()
    }

    @Test fun nothingShowsInsideAWheel() {
        for (c in Cycles.ALL) for ((key, v) in listOf("len" to 1.0, "wid" to 0.8, "wid" to 1.25, "whl" to 0.85, "whl" to 1.2, "len" to 0.85, "len" to 1.2)) {
            val d = Design.DEFAULT.with("chassis", c.id).with(key, v)
            val (n, notes) = inside(d)
            println("${c.id} $key=${d.slider(key)}: $n$notes")
            assertEquals("${c.id} with $key=$v has body inside a wheel:$notes", 0, n)
        }
    }
}
