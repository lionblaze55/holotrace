/*
 * GL state for each kind of draw, and the per-frame values every draw can use.
 */
package io.github.lionblaze55.holotrace.core.gfx

import kotlin.math.tan

/** How a draw mixes with what is already on screen. */
enum class Blend { NONE, ALPHA, ADD }

/** Which triangle faces are skipped. */
enum class Cull { NONE, BACK, FRONT }

/** Fixed-function state for one draw. */
data class State(val blend: Blend = Blend.NONE, val depthTest: Boolean = true, val depthWrite: Boolean = true, val cull: Cull = Cull.NONE) {
    companion object {
        val OPAQUE = State()
        val OPAQUE_BACK = State(cull = Cull.BACK)
        val ALPHA = State(Blend.ALPHA, depthWrite = false)
        /** See-through, but hides whatever is drawn behind it afterwards. For wakes: see Trails.kt. */
        val ALPHA_COVERING = State(Blend.ALPHA)
        val ADD = State(Blend.ADD, depthWrite = false)
    }
}

/** Applies [State]s, skipping GL calls for settings that haven't changed since the last draw. */
class StateCache(private val gl: Gl) {
    private var blend: Blend? = null
    private var depthTest: Boolean? = null
    private var depthWrite: Boolean? = null
    private var cull: Cull? = null
    private var mirrored: Boolean? = null

    /** Sets [s]. When [mirror] is true the scene is drawn flipped (reflections), so front and back faces swap. */
    fun apply(s: State, mirror: Boolean = false) {
        if (s.blend != blend) {
            when (s.blend) {
                Blend.NONE -> gl.disable(Gl.BLEND)
                Blend.ALPHA -> { gl.enable(Gl.BLEND); gl.blendFunc(Gl.SRC_ALPHA, Gl.ONE_MINUS_SRC_ALPHA) }
                Blend.ADD -> { gl.enable(Gl.BLEND); gl.blendFunc(Gl.SRC_ALPHA, Gl.ONE) }
            }
            blend = s.blend
        }
        if (s.depthTest != depthTest) { if (s.depthTest) gl.enable(Gl.DEPTH_TEST) else gl.disable(Gl.DEPTH_TEST); depthTest = s.depthTest }
        if (s.depthWrite != depthWrite) { gl.depthMask(s.depthWrite); depthWrite = s.depthWrite }
        if (s.cull != cull) {
            when (s.cull) {
                Cull.NONE -> gl.disable(Gl.CULL_FACE)
                Cull.BACK -> { gl.enable(Gl.CULL_FACE); gl.cullFace(Gl.BACK) }
                Cull.FRONT -> { gl.enable(Gl.CULL_FACE); gl.cullFace(Gl.FRONT) }
            }
            cull = s.cull
        }
        if (mirror != mirrored) { gl.frontFace(if (mirror) Gl.CW else Gl.CCW); mirrored = mirror }
    }

    /** Forgets what was set, after something outside this class changed GL state. */
    fun reset() {
        blend = null
        depthTest = null
        depthWrite = null
        cull = null
        mirrored = null
    }
}

/**
 * Values shared by every draw in a frame: the camera, the clock and the screen.
 * Matrices are column-major, as GL wants them.
 */
class FrameCtx {
    val view = FloatArray(16)
    val proj = FloatArray(16)
    val viewProj = FloatArray(16)
    /** viewProj for the reflection pass: the world mirrored in the floor (y = 0). */
    val mirrorViewProj = FloatArray(16)
    /** Camera position. */
    val cam = FloatArray(3)
    /** Seconds since the renderer started; drives every animated shader. */
    var time = 0f
    /** Drawing buffer size in pixels. */
    var width = 1
    var height = 1
    /** Vertical field of view in degrees. */
    var fov = 68f
    /** World units to pixels at distance 1: sprites and hairlines use it to keep a size on screen. */
    val pixelsPerUnit: Float get() = height / (2f * tan(Math.toRadians(fov / 2.0)).toFloat())
}

/** Graphics quality. Low and Medium suit most phones; High adds reflections and finer detail. */
enum class Quality { LOW, MEDIUM, HIGH }
