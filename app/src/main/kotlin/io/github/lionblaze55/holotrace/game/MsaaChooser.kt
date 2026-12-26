/*
 * Picks the GL surface format: RGB888 with a 24-bit depth buffer, and [samples]x multisampling for
 * smooth edges if the phone offers it (falling back to none).
 *
 * Why 24 bits of depth: Android hands back the smallest depth buffer that meets the request, and
 * at 16 bits the renderer can't tell an edge band from the deck a few centimetres under it beyond
 * about 30 m, so bands and outlines break into crawling dashes. The Linux build uses 24 too.
 */
package io.github.lionblaze55.holotrace.game

import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

class MsaaChooser(private val samples: Int) : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun pick(ms: Int): EGLConfig? {
            val attrs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT_KHR */,
                EGL10.EGL_SAMPLE_BUFFERS, if (ms > 0) 1 else 0, EGL10.EGL_SAMPLES, ms, EGL10.EGL_NONE,
            )
            val n = IntArray(1); val out = arrayOfNulls<EGLConfig>(1)
            return if (egl.eglChooseConfig(display, attrs, out, 1, n) && n[0] > 0) out[0] else null
        }
        return (if (samples > 0) pick(samples) else null) ?: pick(0) ?: error("No OpenGL ES 3 display format")
    }
}
