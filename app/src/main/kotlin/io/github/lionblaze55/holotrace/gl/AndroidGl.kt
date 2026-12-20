/*
 * The renderer's GL interface on a phone: each call goes straight to android.opengl.GLES30.
 * See core/.../gfx/Gl.kt for why the renderer talks to GL through an interface.
 */
package io.github.lionblaze55.holotrace.gl

import android.opengl.GLES30
import io.github.lionblaze55.holotrace.core.gfx.Gl
import java.nio.Buffer

class AndroidGl : Gl {
    private val one = IntArray(1)
    private inline fun gen(f: (IntArray) -> Unit): Int { f(one); return one[0] }
    private inline fun del(name: Int, f: (IntArray) -> Unit) { one[0] = name; f(one) }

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
    override fun getShaderCompiled(shader: Int): Boolean { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, one, 0); return one[0] != 0 }
    override fun getShaderInfoLog(shader: Int): String = GLES30.glGetShaderInfoLog(shader)
    override fun deleteShader(shader: Int) = GLES30.glDeleteShader(shader)
    override fun createProgram() = GLES30.glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = GLES30.glAttachShader(program, shader)
    override fun bindAttribLocation(program: Int, index: Int, name: String) = GLES30.glBindAttribLocation(program, index, name)
    override fun linkProgram(program: Int) = GLES30.glLinkProgram(program)
    override fun getProgramLinked(program: Int): Boolean { GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, one, 0); return one[0] != 0 }
    override fun getProgramInfoLog(program: Int): String = GLES30.glGetProgramInfoLog(program)
    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun deleteProgram(program: Int) = GLES30.glDeleteProgram(program)
    override fun getUniformLocation(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)
    override fun uniform1i(loc: Int, v: Int) = GLES30.glUniform1i(loc, v)
    override fun uniform1f(loc: Int, v: Float) = GLES30.glUniform1f(loc, v)
    override fun uniform2f(loc: Int, a: Float, b: Float) = GLES30.glUniform2f(loc, a, b)
    override fun uniform3f(loc: Int, a: Float, b: Float, c: Float) = GLES30.glUniform3f(loc, a, b, c)
    override fun uniform4f(loc: Int, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(loc, a, b, c, d)
    override fun uniformMatrix4fv(loc: Int, m: FloatArray) = GLES30.glUniformMatrix4fv(loc, 1, false, m, 0)
    override fun uniform3fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform3fv(loc, count, v, 0)
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform4fv(loc, count, v, 0)

    override fun genBuffer() = gen { GLES30.glGenBuffers(1, it, 0) }
    override fun bindBuffer(target: Int, buffer: Int) = GLES30.glBindBuffer(target, buffer)
    override fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int) = GLES30.glBufferData(target, size, data, usage)
    override fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer) = GLES30.glBufferSubData(target, offset, size, data)
    override fun deleteBuffer(buffer: Int) = del(buffer) { GLES30.glDeleteBuffers(1, it, 0) }
    override fun genVertexArray() = gen { GLES30.glGenVertexArrays(1, it, 0) }
    override fun bindVertexArray(vao: Int) = GLES30.glBindVertexArray(vao)
    override fun deleteVertexArray(vao: Int) = del(vao) { GLES30.glDeleteVertexArrays(1, it, 0) }
    override fun enableVertexAttribArray(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, stride, offset)
    override fun vertexAttribDivisor(index: Int, divisor: Int) = GLES30.glVertexAttribDivisor(index, divisor)
    override fun vertexAttrib4f(index: Int, a: Float, b: Float, c: Float, d: Float) = GLES30.glVertexAttrib4f(index, a, b, c, d)

    override fun drawArrays(mode: Int, first: Int, count: Int) = GLES30.glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) = GLES30.glDrawElements(mode, count, type, offset)
    override fun drawArraysInstanced(mode: Int, first: Int, count: Int, instances: Int) = GLES30.glDrawArraysInstanced(mode, first, count, instances)
    override fun drawElementsInstanced(mode: Int, count: Int, type: Int, offset: Int, instances: Int) = GLES30.glDrawElementsInstanced(mode, count, type, offset, instances)

    override fun genTexture() = gen { GLES30.glGenTextures(1, it, 0) }
    override fun bindTexture(target: Int, tex: Int) = GLES30.glBindTexture(target, tex)
    override fun activeTexture(unit: Int) = GLES30.glActiveTexture(unit)
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int, data: Buffer?) =
        GLES30.glTexImage2D(target, level, internalFormat, w, h, 0, format, type, data)
    override fun texSubImage2D(target: Int, level: Int, x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, data: Buffer) =
        GLES30.glTexSubImage2D(target, level, x, y, w, h, format, type, data)
    override fun texParameteri(target: Int, pname: Int, value: Int) = GLES30.glTexParameteri(target, pname, value)
    override fun generateMipmap(target: Int) = GLES30.glGenerateMipmap(target)
    override fun deleteTexture(tex: Int) = del(tex) { GLES30.glDeleteTextures(1, it, 0) }

    override fun genFramebuffer() = gen { GLES30.glGenFramebuffers(1, it, 0) }
    override fun bindFramebuffer(target: Int, fb: Int) = GLES30.glBindFramebuffer(target, fb)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, tex: Int, level: Int) = GLES30.glFramebufferTexture2D(target, attachment, texTarget, tex, level)
    override fun checkFramebufferStatus(target: Int) = GLES30.glCheckFramebufferStatus(target)
    override fun deleteFramebuffer(fb: Int) = del(fb) { GLES30.glDeleteFramebuffers(1, it, 0) }
    override fun readPixels(x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, out: Buffer) = GLES30.glReadPixels(x, y, w, h, format, type, out)
}
