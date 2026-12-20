/*
 * Soft round glows drawn as camera-facing quads: lamps, a cycle's underglow and exhaust, flashes.
 * Every glow in a frame goes into one buffer and one instanced draw.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.gfx.world.Col
import io.github.lionblaze55.holotrace.core.gfx.world.WorldShaders

class Glows(private val gl: Gl, private val capacity: Int = 512) {
    private val prog = Program(gl, "glow", WorldShaders.GLOW_VS, WorldShaders.GLOW_FS)
    /** Corners of a unit quad, two triangles. */
    private val quad = GpuMesh(gl, listOf(Attr.POS to 2), floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f, 1f), null)
    private val inst = gl.genBuffer()
    private val data = FloatArray(capacity * 8)
    private val buf = Buffers.floats(capacity * 8)
    private var n = 0

    init {
        gl.bindVertexArray(quad.vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, inst)
        gl.bufferData(Gl.ARRAY_BUFFER, capacity * 8 * 4, null, Gl.DYNAMIC_DRAW)
        gl.enableVertexAttribArray(Attr.INST); gl.vertexAttribPointer(Attr.INST, 4, Gl.FLOAT, false, 32, 0); gl.vertexAttribDivisor(Attr.INST, 1)
        gl.enableVertexAttribArray(Attr.INST2); gl.vertexAttribPointer(Attr.INST2, 4, Gl.FLOAT, false, 32, 16); gl.vertexAttribDivisor(Attr.INST2, 1)
        gl.bindVertexArray(0)
    }

    /** Starts a new frame's list. */
    fun begin() { n = 0 }

    /** Adds a glow [size] metres across at (x, y, z) in colour [c], scaled by [k]. */
    fun add(x: Float, y: Float, z: Float, size: Float, c: Col, k: Float) {
        if (n >= capacity || k <= 0.001f || size <= 0f) return
        val o = n * 8
        data[o] = x; data[o + 1] = y; data[o + 2] = z; data[o + 3] = size
        data[o + 4] = c.r; data[o + 5] = c.g; data[o + 6] = c.b; data[o + 7] = k
        n++
    }

    /** Adds glows packed 8 floats each, as [io.github.lionblaze55.holotrace.core.gfx.world.Venue.glows] holds them. */
    fun addAll(packed: FloatArray) {
        val m = minOf(packed.size / 8, capacity - n)
        packed.copyInto(data, n * 8, 0, m * 8); n += m
    }

    /** Draws everything added since [begin]. */
    fun draw(f: FrameCtx, sc: StateCache, maxPx: Float = 256f) {
        if (n == 0) return
        sc.apply(State.ADD)
        buf.clear(); buf.put(data, 0, n * 8); buf.flip()
        gl.bindBuffer(Gl.ARRAY_BUFFER, inst)
        gl.bufferData(Gl.ARRAY_BUFFER, capacity * 8 * 4, null, Gl.DYNAMIC_DRAW)   // orphan the old storage so the GPU never waits
        gl.bufferSubData(Gl.ARRAY_BUFFER, 0, n * 8 * 4, buf)
        prog.use()
        prog.m4("uView", f.view); prog.m4("uProj", f.proj)
        prog.f1("uMaxPx", maxPx * f.height / 720f); prog.f1("uPxPerUnit", f.pixelsPerUnit)
        gl.bindVertexArray(quad.vao)
        gl.drawArraysInstanced(Gl.TRIANGLES, 0, 6, n)
    }
}
