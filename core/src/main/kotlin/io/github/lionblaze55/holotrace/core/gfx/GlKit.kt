/*
 * Small helpers over [Gl]: shader programs, meshes on the GPU, textures, and direct buffers.
 */
package io.github.lionblaze55.holotrace.core.gfx

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer

/** Direct NIO buffers, as GL needs them. */
object Buffers {
    fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    fun floats(a: FloatArray): FloatBuffer = floats(a.size).put(a).also { it.flip() }
    fun ints(a: IntArray): IntBuffer = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(a).also { it.flip() }
    fun bytes(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
}

/** Vertex attribute locations shared by every shader (declared with layout(location = N) in GLSL). */
object Attr {
    const val POS = 0
    const val NRM = 1
    /** Colour slot (models), vertex colour (scenery) or extra data, depending on the shader. */
    const val COL = 2
    const val UV = 3
    /** Per-instance data for instanced effects. */
    const val INST = 4
    const val INST2 = 5
}

/**
 * A compiled shader program. Uniform locations are looked up once and cached.
 * Every shader gets the [PRELUDE] (version, precision and the fog helper) prepended.
 */
class Program(private val gl: Gl, val name: String, vs: String, fs: String) {
    val id: Int
    private val locs = HashMap<String, Int>()

    init {
        fun compile(type: Int, src: String): Int {
            val s = gl.createShader(type)
            gl.shaderSource(s, src); gl.compileShader(s)
            if (!gl.getShaderCompiled(s)) error("shader $name (${if (type == Gl.VERTEX_SHADER) "vertex" else "fragment"}) failed:\n${gl.getShaderInfoLog(s)}\n${src.lines().mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")}")
            return s
        }
        val v = compile(Gl.VERTEX_SHADER, PRELUDE + vs)
        val f = compile(Gl.FRAGMENT_SHADER, PRELUDE + "out vec4 fragColor;\n" + fs)
        id = gl.createProgram()
        gl.attachShader(id, v); gl.attachShader(id, f); gl.linkProgram(id)
        if (!gl.getProgramLinked(id)) error("program $name failed to link: ${gl.getProgramInfoLog(id)}")
        gl.deleteShader(v); gl.deleteShader(f)
    }

    /** The location of uniform [u], or -1 if the shader doesn't use it. */
    fun loc(u: String): Int = locs.getOrPut(u) { gl.getUniformLocation(id, u) }

    fun use() = gl.useProgram(id)
    fun f1(u: String, v: Float) { val l = loc(u); if (l >= 0) gl.uniform1f(l, v) }
    fun i1(u: String, v: Int) { val l = loc(u); if (l >= 0) gl.uniform1i(l, v) }
    fun f2(u: String, a: Float, b: Float) { val l = loc(u); if (l >= 0) gl.uniform2f(l, a, b) }
    fun f3(u: String, a: Float, b: Float, c: Float) { val l = loc(u); if (l >= 0) gl.uniform3f(l, a, b, c) }
    fun rgb(u: String, rgb: Int, k: Float = 1f) = f3(u, ((rgb shr 16) and 255) / 255f * k, ((rgb shr 8) and 255) / 255f * k, (rgb and 255) / 255f * k)
    fun f4(u: String, a: Float, b: Float, c: Float, d: Float) { val l = loc(u); if (l >= 0) gl.uniform4f(l, a, b, c, d) }
    fun m4(u: String, m: FloatArray) { val l = loc(u); if (l >= 0) gl.uniformMatrix4fv(l, m) }

    companion object {
        /** Prepended to every shader. */
        const val PRELUDE = """#version 300 es
precision highp float;
precision highp int;
"""
    }
}

/**
 * A mesh on the GPU: one interleaved vertex buffer described by [layout] (attribute location
 * to float count, in order) and an optional index buffer.
 */
class GpuMesh(private val gl: Gl, val layout: List<Pair<Int, Int>>, data: FloatArray?, val index: IntArray?, dynamic: Boolean = false, capacityFloats: Int = 0) {
    val vao = gl.genVertexArray()
    val vbo = gl.genBuffer()
    private val ibo = if (index != null) gl.genBuffer() else 0
    /** Floats per vertex. */
    val stride = layout.sumOf { it.second }
    /** Vertices (or indices) to draw. */
    var count: Int = if (index != null) index.size else (data?.size ?: 0) / stride

    init {
        gl.bindVertexArray(vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        val floats = if (data != null) data.size else capacityFloats
        gl.bufferData(Gl.ARRAY_BUFFER, floats * 4, data?.let { Buffers.floats(it) }, if (dynamic) Gl.DYNAMIC_DRAW else Gl.STATIC_DRAW)
        var off = 0
        for ((loc, n) in layout) {
            gl.enableVertexAttribArray(loc)
            gl.vertexAttribPointer(loc, n, Gl.FLOAT, false, stride * 4, off * 4)
            off += n
        }
        if (index != null) { gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, ibo); gl.bufferData(Gl.ELEMENT_ARRAY_BUFFER, index.size * 4, Buffers.ints(index), Gl.STATIC_DRAW) }
        gl.bindVertexArray(0)
    }

    /** Replaces [floats] floats of vertex data starting at float [offset] (dynamic meshes). */
    fun update(buf: FloatBuffer, offset: Int, floats: Int) {
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        buf.position(offset)
        gl.bufferSubData(Gl.ARRAY_BUFFER, offset * 4, floats * 4, buf)
        buf.position(0)
    }

    /** Draws [n] vertices (or indices) from [first] as [mode]. */
    fun draw(mode: Int = Gl.TRIANGLES, first: Int = 0, n: Int = count) {
        if (n <= 0) return
        gl.bindVertexArray(vao)
        if (index != null) gl.drawElements(mode, n, Gl.UNSIGNED_INT, first * 4) else gl.drawArrays(mode, first, n)
    }

    fun delete() { gl.deleteVertexArray(vao); gl.deleteBuffer(vbo); if (ibo != 0) gl.deleteBuffer(ibo) }

    companion object {
        /** Interleaves per-vertex arrays: each pair is (array, floats per vertex). */
        fun interleave(vararg parts: Pair<FloatArray, Int>): FloatArray {
            val n = parts[0].first.size / parts[0].second
            val stride = parts.sumOf { it.second }
            val out = FloatArray(n * stride)
            for (v in 0 until n) {
                var o = v * stride
                for ((a, k) in parts) { for (j in 0 until k) out[o + j] = a[v * k + j]; o += k }
            }
            return out
        }
    }
}

/** Texture helpers. */
object Tex {
    /** A 2D texture from RGBA bytes (or single-channel R8 when [channels] is 1). */
    fun create(gl: Gl, w: Int, h: Int, data: ByteBuffer, channels: Int = 4, linear: Boolean = true, repeat: Boolean = false, mipmaps: Boolean = false): Int {
        val t = gl.genTexture()
        gl.bindTexture(Gl.TEXTURE_2D, t)
        if (channels == 1) gl.texImage2D(Gl.TEXTURE_2D, 0, Gl.R8, w, h, Gl.RED, Gl.UNSIGNED_BYTE, data)
        else gl.texImage2D(Gl.TEXTURE_2D, 0, Gl.RGBA8, w, h, Gl.RGBA, Gl.UNSIGNED_BYTE, data)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MIN_FILTER, if (mipmaps) Gl.LINEAR_MIPMAP_LINEAR else if (linear) Gl.LINEAR else Gl.NEAREST)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MAG_FILTER, if (linear) Gl.LINEAR else Gl.NEAREST)
        val wrap = if (repeat) Gl.REPEAT else Gl.CLAMP_TO_EDGE
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_S, wrap); gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_T, wrap)
        if (mipmaps) gl.generateMipmap(Gl.TEXTURE_2D)
        return t
    }
}

/** Uploads a vec3 array uniform (such as a cycle's palette). */
fun Program.v3(gl: Gl, u: String, v: FloatArray) { val l = loc(u); if (l >= 0) gl.uniform3fv(l, v.size / 3, v) }
/** Uploads a vec4 array uniform. */
fun Program.v4(gl: Gl, u: String, v: FloatArray, count: Int = v.size / 4) { val l = loc(u); if (l >= 0) gl.uniform4fv(l, count, v) }
