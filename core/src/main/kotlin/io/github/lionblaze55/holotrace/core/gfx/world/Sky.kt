/*
 * The sky and the cloud deck far below. The sky is painted once into a cube map when the renderer
 * starts; each frame it costs one texture read per uncovered pixel.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

import io.github.lionblaze55.holotrace.core.gfx.Attr
import io.github.lionblaze55.holotrace.core.gfx.Buffers
import io.github.lionblaze55.holotrace.core.gfx.FrameCtx
import io.github.lionblaze55.holotrace.core.gfx.Gl
import io.github.lionblaze55.holotrace.core.gfx.GpuMesh
import io.github.lionblaze55.holotrace.core.gfx.Mat4
import io.github.lionblaze55.holotrace.core.gfx.Program
import io.github.lionblaze55.holotrace.core.gfx.State
import io.github.lionblaze55.holotrace.core.gfx.StateCache
import io.github.lionblaze55.holotrace.core.gfx.Tex
import kotlin.math.floor
import kotlin.math.sin

/** Sky colours: deep blue overhead to a bright horizon, a dark band below it, a white sun low on the horizon. */
object SkyColours {
    val ZENITH = Col.hex(0x01040c)
    val MID = Col.hex(0x06224c)
    val HORIZON = Col.hex(0x2b8cff)
    val LOW = Col.hex(0x020814)
    val SUN = Col.hex(0xffffff)
    /** Toward the sun, normalize(-0.55, 0.12, -0.83). */
    val SUN_DIR = floatArrayOf(-0.5450f, 0.1189f, -0.8225f)
}

/**
 * Draws the sky and the clouds.
 * @param size cube map face size in pixels (512 is plenty on a phone).
 */
class Sky(private val gl: Gl, size: Int) {
    private val bake = Program(gl, "skyBake", WorldShaders.SKY_BAKE_VS, WorldShaders.SKY_BAKE_FS)
    private val draw = Program(gl, "sky", WorldShaders.SKY_VS, WorldShaders.SKY_FS)
    private val cloud = Program(gl, "clouds", WorldShaders.POS_VS, WorldShaders.CLOUD_FS)
    /** One triangle that covers the whole screen. */
    private val screen = GpuMesh(gl, listOf(Attr.POS to 2), floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f), null)
    private val cloudMesh: GpuMesh
    private val cube = gl.genTexture()
    private val noise: Int
    private val invViewProj = FloatArray(16)

    init {
        // paint the six faces
        gl.bindTexture(Gl.TEXTURE_CUBE_MAP, cube)
        for (i in 0 until 6) gl.texImage2D(Gl.TEXTURE_CUBE_MAP_POSITIVE_X + i, 0, Gl.RGBA8, size, size, Gl.RGBA, Gl.UNSIGNED_BYTE, null)
        gl.texParameteri(Gl.TEXTURE_CUBE_MAP, Gl.TEXTURE_MIN_FILTER, Gl.LINEAR); gl.texParameteri(Gl.TEXTURE_CUBE_MAP, Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.texParameteri(Gl.TEXTURE_CUBE_MAP, Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE); gl.texParameteri(Gl.TEXTURE_CUBE_MAP, Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        val fb = gl.genFramebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, fb)
        gl.viewport(0, 0, size, size)
        gl.disable(Gl.DEPTH_TEST); gl.disable(Gl.BLEND); gl.disable(Gl.CULL_FACE)
        bake.use()
        bake.rgb3("zen", SkyColours.ZENITH); bake.rgb3("mid", SkyColours.MID); bake.rgb3("hor", SkyColours.HORIZON)
        bake.rgb3("low", SkyColours.LOW); bake.rgb3("sun", SkyColours.SUN)
        bake.f3("sunDir", SkyColours.SUN_DIR[0], SkyColours.SUN_DIR[1], SkyColours.SUN_DIR[2])
        // For each face (+X, -X, +Y, -Y, +Z, -Z): the direction through its centre, and the directions
        // screen x and y point along, following GL's cube map layout.
        val faces = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, -1f, 0f), floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f),
            floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f), floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, -1f),
            floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, -1f, 0f), floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, -1f, 0f),
        )
        for (i in 0 until 6) {
            gl.framebufferTexture2D(Gl.FRAMEBUFFER, Gl.COLOR_ATTACHMENT0, Gl.TEXTURE_CUBE_MAP_POSITIVE_X + i, cube, 0)
            val f = faces[i]
            bake.f3("uFwd", f[0], f[1], f[2]); bake.f3("uRight", f[3], f[4], f[5]); bake.f3("uUp", f[6], f[7], f[8])
            screen.draw()
        }
        gl.bindFramebuffer(Gl.FRAMEBUFFER, 0)
        gl.deleteFramebuffer(fb)
        gl.deleteProgram(bake.id)

        val s = 6000f
        cloudMesh = GpuMesh(gl, listOf(Attr.POS to 3), floatArrayOf(-s, -110f, -s, -s, -110f, s, s, -110f, s, -s, -110f, -s, s, -110f, s, s, -110f, -s), null)
        noise = Tex.create(gl, 256, 256, noiseTexture(256), channels = 1, repeat = true, mipmaps = true)
    }

    /** Draws the cloud deck. Call among the solid draws. */
    fun drawClouds(f: FrameCtx, sc: StateCache) {
        sc.apply(State.OPAQUE)
        cloud.use()
        cloud.m4("uViewProj", f.viewProj); cloud.f1("uTime", f.time)
        cloud.rgb3("uHor", SkyColours.HORIZON); cloud.rgb3("uDeep", Col.hex(0x030a18)); cloud.rgb3("uLit", Col.hex(0x0c3466))
        cloud.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
        gl.activeTexture(Gl.TEXTURE0); gl.bindTexture(Gl.TEXTURE_2D, noise); cloud.i1("uNoise", 0)
        cloudMesh.draw()
    }

    /** Draws the sky into every pixel nothing solid has covered. Call after the solid draws. */
    fun drawSky(f: FrameCtx, sc: StateCache) {
        sc.apply(State(depthWrite = false))
        gl.depthFunc(Gl.LEQUAL)
        draw.use()
        Mat4.invert(invViewProj, f.viewProj)
        draw.m4("uInvViewProj", invViewProj)
        gl.activeTexture(Gl.TEXTURE0); gl.bindTexture(Gl.TEXTURE_CUBE_MAP, cube); draw.i1("uSky", 0)
        screen.draw()
        gl.depthFunc(Gl.LESS)
    }

    companion object {
        /**
         * Tileable value noise, four octaves, as single-channel bytes: the cloud pattern.
         * The same numbers as the web version's noiseTexture().
         */
        fun noiseTexture(size: Int): java.nio.ByteBuffer {
            val data = Buffers.bytes(size * size)
            fun h(x: Int, y: Int): Double { val v = sin(x * 127.1 + y * 311.7) * 43758.5453; return v - floor(v) }
            for (y in 0 until size) for (x in 0 until size) {
                var a = 0.5; var sum = 0.0
                for (o in 0 until 4) {
                    val fq = 4 shl o
                    val px = x.toDouble() / size * fq; val py = y.toDouble() / size * fq
                    val ix = floor(px).toInt(); val iy = floor(py).toInt()
                    var fx = px - ix; var fy = py - iy
                    fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy)
                    val x1 = (ix + 1) % fq; val y1 = (iy + 1) % fq
                    val top = h(ix, iy) + (h(x1, iy) - h(ix, iy)) * fx; val bot = h(ix, y1) + (h(x1, y1) - h(ix, y1)) * fx
                    sum += a * (top + (bot - top) * fy); a *= 0.5
                }
                data.put((minOf(255.0, sum * 255)).toInt().toByte())
            }
            data.flip()
            return data
        }
    }
}

/** Sets a vec3 uniform from a [Col]. */
fun Program.rgb3(u: String, c: Col, k: Float = 1f) = f3(u, c.r * k, c.g * k, c.b * k)
