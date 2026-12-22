/*
 * The picture the game draws into before it's copied to the window. Having its own lets the game
 * run at a lower resolution than the window (Graphics setting, and the frame-rate governor on
 * slower computers) while the menus and HUD on top stay sharp.
 */
package io.github.lionblaze55.holotrace.pc

import org.lwjgl.opengles.GLES30.*
import kotlin.math.roundToInt

class GameTarget {
    /** The governor's share of the full resolution, 0 to 1. */
    var scale = 1f
    var width = 0; private set
    var height = 0; private set
    /** The framebuffer the game draws into. */
    var framebuffer = 0; private set
    /** The finished picture, with edges smoothed. The same as [framebuffer] without edge smoothing. */
    private var finished = 0
    private var samples = -1
    private var winW = 0
    private var winH = 0
    private val buffers = ArrayList<Int>()

    /** Gets ready to draw for a window of [w] by [h] pixels at graphics setting [quality]. */
    fun size(w: Int, h: Int, quality: String) {
        winW = w; winH = h
        val low = quality == "low"
        val s = scale * if (low) 0.6f else 1f
        val nw = (w * s).roundToInt().coerceAtLeast(1); val nh = (h * s).roundToInt().coerceAtLeast(1)
        val n = if (low) 0 else 4
        if (nw == width && nh == height && n == samples) return
        width = nw; height = nh; samples = n
        close()
        framebuffer = make(n, depth = true)
        finished = if (n == 0) framebuffer else make(0, depth = false)
    }

    private fun make(samples: Int, depth: Boolean): Int {
        val fb = glGenFramebuffers(); glBindFramebuffer(GL_FRAMEBUFFER, fb)
        attach(samples, GL_RGBA8, GL_COLOR_ATTACHMENT0)
        if (depth) attach(samples, GL_DEPTH_COMPONENT24, GL_DEPTH_ATTACHMENT)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "Couldn't make a ${width}x$height picture to draw in" }
        return fb
    }

    private fun attach(samples: Int, format: Int, where: Int) {
        val rb = glGenRenderbuffers(); buffers += rb
        glBindRenderbuffer(GL_RENDERBUFFER, rb)
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, format, width, height)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, where, GL_RENDERBUFFER, rb)
    }

    /** Copies what was drawn to the window, stretched to fill it. */
    fun show() {
        if (finished != framebuffer) copy(framebuffer, finished, width, height, GL_NEAREST)
        copy(finished, 0, winW, winH, GL_LINEAR)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    private fun copy(from: Int, to: Int, toW: Int, toH: Int, filter: Int) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, from); glBindFramebuffer(GL_DRAW_FRAMEBUFFER, to)
        glBlitFramebuffer(0, 0, width, height, 0, 0, toW, toH, GL_COLOR_BUFFER_BIT, filter)
    }

    private fun close() {
        if (framebuffer != 0) { glDeleteFramebuffers(framebuffer); if (finished != framebuffer) glDeleteFramebuffers(finished) }
        for (b in buffers) glDeleteRenderbuffers(b)
        buffers.clear()
    }
}
