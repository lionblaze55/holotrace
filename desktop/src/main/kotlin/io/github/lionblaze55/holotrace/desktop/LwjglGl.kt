/*
 * The renderer's GL interface (core/gfx/Gl.kt) implemented with LWJGL's OpenGL ES bindings,
 * for the desktop preview. Every buffer passed in must be a direct NIO buffer.
 */
package io.github.lionblaze55.holotrace.desktop

import io.github.lionblaze55.holotrace.core.gfx.Gl
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.MemoryUtil
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer

/** OpenGL ES through LWJGL. A context must be current on the calling thread (see [Headless]). */
class LwjglGl : Gl {
    /** The native address of a direct buffer at its current position, or 0 for null. */
    private fun addr(b: Buffer?): Long = when (b) {
        null -> 0L
        is ByteBuffer -> MemoryUtil.memAddress(b)
        is FloatBuffer -> MemoryUtil.memAddress(b)
        is IntBuffer -> MemoryUtil.memAddress(b)
        is ShortBuffer -> MemoryUtil.memAddress(b)
        else -> error("unsupported buffer type ${b.javaClass}")
    }

    override fun viewport(x: Int, y: Int, w: Int, h: Int) = GLES30.glViewport(x, y, w, h)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES30.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES30.glClear(mask)
    override fun enable(cap: Int) = GLES30.glEnable(cap)
    override fun disable(cap: Int) = GLES30.glDisable(cap)
    override fun blendFunc(src: Int, dst: Int) = GLES30.glBlendFunc(src, dst)
    override fun depthMask(on: Boolean) = GLES30.glDepthMask(on)
    override fun depthFunc(func: Int) = GLES30.glDepthFunc(func)
    override fun cullFace(mode: Int) = GLES30.glCullFace(mode)
    override fun frontFace(mode: Int) = GLES30.glFrontFace(mode)
    override fun getString(name: Int): String? = GLES30.glGetString(name)

    override fun createShader(type: Int) = GLES30.glCreateShader(type)
    override fun shaderSource(shader: Int, src: String) = GLES30.glShaderSource(shader, src)
    override fun compileShader(shader: Int) = GLES30.glCompileShader(shader)
    override fun getShaderCompiled(shader: Int) = GLES30.glGetShaderi(shader, GLES30.GL_COMPILE_STATUS) != 0
    override fun getShaderInfoLog(shader: Int): String = GLES30.glGetShaderInfoLog(shader)
    override fun deleteShader(shader: Int) = GLES30.glDeleteShader(shader)
    override fun createProgram() = GLES30.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES30.glAttachShader(program, shader)
    override fun bindAttribLocation(program: Int, index: Int, name: String) = GLES30.glBindAttribLocation(program, index, name)
    override fun linkProgram(program: Int) = GLES30.glLinkProgram(program)
    override fun getProgramLinked(program: Int) = GLES30.glGetProgrami(program, GLES30.GL_LINK_STATUS) != 0
    override fun getProgramInfoLog(program: Int): String = GLES30.glGetProgramInfoLog(program)
    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun deleteProgram(program: Int) = GLES30.glDeleteProgram(program)
    override fun getUniformLocation(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)
    override fun uniform1i(loc: Int, v: Int) = GLES30.glUniform1i(loc, v)
    override fun uniform1f(loc: Int, v: Float) = GLES30.glUniform1f(loc, v)
    override fun uniform2f(loc: Int, a: Float, b: Float) = GLES30.glUniform2f(loc, a, b)
    override fun uniform3f(loc: Int, a: Float, b: Float, c: Float) = GLES30.glUniform3f(loc, a, b, c)
    override fun uniform4f(loc: Int, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(loc, a, b, c, d)
    override fun uniformMatrix4fv(loc: Int, m: FloatArray) = GLES30.glUniformMatrix4fv(loc, false, m)
    override fun uniform3fv(loc: Int, count: Int, v: FloatArray) = if (v.size == count * 3) GLES30.glUniform3fv(loc, v) else GLES30.glUniform3fv(loc, v.copyOf(count * 3))
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = if (v.size == count * 4) GLES30.glUniform4fv(loc, v) else GLES30.glUniform4fv(loc, v.copyOf(count * 4))

    override fun genBuffer() = GLES30.glGenBuffers()
    override fun bindBuffer(target: Int, buffer: Int) = GLES30.glBindBuffer(target, buffer)
    override fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int) = GLES30.nglBufferData(target, size.toLong(), addr(data), usage)
    override fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer) = GLES30.nglBufferSubData(target, offset.toLong(), size.toLong(), addr(data))
    override fun deleteBuffer(buffer: Int) = GLES30.glDeleteBuffers(buffer)
    override fun genVertexArray() = GLES30.glGenVertexArrays()
    override fun bindVertexArray(vao: Int) = GLES30.glBindVertexArray(vao)
    override fun deleteVertexArray(vao: Int) = GLES30.glDeleteVertexArrays(vao)
    override fun enableVertexAttribArray(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, stride, offset.toLong())
    override fun vertexAttribDivisor(index: Int, divisor: Int) = GLES30.glVertexAttribDivisor(index, divisor)
    override fun vertexAttrib4f(index: Int, a: Float, b: Float, c: Float, d: Float) = GLES30.glVertexAttrib4f(index, a, b, c, d)

    override fun drawArrays(mode: Int, first: Int, count: Int) = GLES30.glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) = GLES30.glDrawElements(mode, count, type, offset.toLong())
    override fun drawArraysInstanced(mode: Int, first: Int, count: Int, instances: Int) = GLES30.glDrawArraysInstanced(mode, first, count, instances)
    override fun drawElementsInstanced(mode: Int, count: Int, type: Int, offset: Int, instances: Int) = GLES30.glDrawElementsInstanced(mode, count, type, offset.toLong(), instances)

    override fun genTexture() = GLES30.glGenTextures()
    override fun bindTexture(target: Int, tex: Int) = GLES30.glBindTexture(target, tex)
    override fun activeTexture(unit: Int) = GLES30.glActiveTexture(unit)
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int, data: Buffer?) =
        GLES30.nglTexImage2D(target, level, internalFormat, w, h, 0, format, type, addr(data))
    override fun texSubImage2D(target: Int, level: Int, x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, data: Buffer) =
        GLES30.nglTexSubImage2D(target, level, x, y, w, h, format, type, addr(data))
    override fun texParameteri(target: Int, pname: Int, value: Int) = GLES30.glTexParameteri(target, pname, value)
    override fun generateMipmap(target: Int) = GLES30.glGenerateMipmap(target)
    override fun deleteTexture(tex: Int) = GLES30.glDeleteTextures(tex)

    override fun genFramebuffer() = GLES30.glGenFramebuffers()
    override fun bindFramebuffer(target: Int, fb: Int) = GLES30.glBindFramebuffer(target, fb)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, tex: Int, level: Int) = GLES30.glFramebufferTexture2D(target, attachment, texTarget, tex, level)
    override fun checkFramebufferStatus(target: Int) = GLES30.glCheckFramebufferStatus(target)
    override fun deleteFramebuffer(fb: Int) = GLES30.glDeleteFramebuffers(fb)
    override fun readPixels(x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, out: Buffer) = GLES30.nglReadPixels(x, y, w, h, format, type, addr(out))
}
