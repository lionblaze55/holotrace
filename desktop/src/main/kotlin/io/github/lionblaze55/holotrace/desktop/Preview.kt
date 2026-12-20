/*
 * The desktop preview: renders frames of the real game renderer to PNG files without a phone, so
 * looks can be checked on a computer. See docs/Desktop-preview.md.
 *
 * Usage: preview <shot> [<shot> ...] where each shot is
 *   smoke                       one triangle: checks GL works
 *   showroom                    the garage pedestal with the default cycle
 *   arena:<map>:<seconds>       an arena match of bots, after that many seconds
 *   race:<track>:<seconds>      a race of bots
 *   intro:<map>:<seconds>       the opening flyover at that time (arena or track id)
 * Add "@high" or "@low" to a shot for that quality. Each shot is written to desktop/out/<shot>.png.
 */
package io.github.lionblaze55.holotrace.desktop

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.gfx.Gl
import io.github.lionblaze55.holotrace.core.gfx.Quality
import io.github.lionblaze55.holotrace.core.gfx.Renderer
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

fun main(args: Array<String>) {
    val shots = if (args.isEmpty()) listOf("smoke") else args.toList()
    val w = System.getenv("PREVIEW_W")?.toInt() ?: 960
    val h = System.getenv("PREVIEW_H")?.toInt() ?: 540
    val hl = Headless(w, h)
    val gl = hl.gl
    println("GL: ${gl.getString(Gl.RENDERER)} / ${gl.getString(Gl.VERSION)}")
    val renderers = HashMap<Quality, Renderer>()
    for (shot in shots) {
        val (spec, q) = shot.split("@").let { it[0] to when (it.getOrNull(1)) { "high" -> Quality.HIGH; "low" -> Quality.LOW; else -> Quality.MEDIUM } }
        val parts = spec.split(":")
        val t0 = System.nanoTime()
        if (parts[0] == "smoke") smoke(gl) else {
            val r = renderers.getOrPut(q) { Renderer(gl, q).also { it.targetFb = hl.target } }
            when (parts[0]) {
                "showroom" -> { r.setShowroom(Design.DEFAULT); repeat(40) { r.frame(null, null, 1 / 60f, w, h) } }
                "arena", "race", "intro" -> match(r, parts[0], parts.getOrElse(1) { "" }, parts.getOrElse(2) { "6" }.toDouble(), w, h)
                else -> error("unknown shot $shot")
            }
        }
        val out = File("desktop/out/${shot.replace(':', '_').replace('@', '_')}.png")
        hl.save(out)
        println("wrote $out (${(System.nanoTime() - t0) / 1_000_000} ms)")
    }
}

/** Some differently built and painted riders. */
private fun riders(n: Int): List<PlayerSlot> {
    val chassis = listOf("dart", "skiff", "mono", "trike", "glaive", "comet")
    val trails = listOf("arc", "flare", "lime", "violet", "gold", "coral", "teal", "rose")
    val bodies = listOf("graphite", "navy", "chalk", "jet", "steel", "obsidian", "pearl", "graphite")
    return List(n) { i ->
        val d = Design.DEFAULT.with("chassis", chassis[i % chassis.size]).with("trail", trails[i % trails.size]).with("body", bodies[i % bodies.size])
        PlayerSlot("b$i", "Rider$i", d, isBot = true, skill = 0.7, aggr = 0.8)
    }
}

/** Runs a bot match and draws it at [seconds]: frames are drawn along the way so springs and effects are warm. */
private fun match(r: Renderer, kind: String, map: String, seconds: Double, w: Int, h: Int) {
    val race = when (kind) { "race" -> true; "arena" -> false; else -> Tracks.ALL.any { it.id == map } }
    val id = map.ifEmpty { if (race) Tracks.ALL[0].id else Arenas.ALL[0].id }
    val g = Game(MatchConfig(if (race) Mode.RACE else Mode.ARENA, id, riders(6), introSeconds = if (kind == "intro") MatchConfig.INTRO_SECONDS else 0.0, dm = !race))
    r.setVenue(g)
    val ticks = (seconds * 60).toInt()
    for (i in 0 until ticks) {
        g.step()
        for (e in g.drainEvents()) r.onEvent(e, g)
        // draw every fourth tick to keep the preview quick, and the last few for a settled camera
        if (i % 4 == 0 || i > ticks - 8) { g.interpolate(1.0); r.frame(g, "b0", if (i > ticks - 8) 1 / 60f else 4 / 60f, w, h) }
    }
    g.interpolate(1.0)
    r.frame(g, "b0", 1 / 60f, w, h)
}

/** One coloured triangle on blue: checks that the GL setup works at all. */
private fun smoke(gl: Gl) {
    gl.clearColor(0.05f, 0.1f, 0.3f, 1f); gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
    fun sh(type: Int, src: String) = gl.createShader(type).also { gl.shaderSource(it, src); gl.compileShader(it); check(gl.getShaderCompiled(it)) { gl.getShaderInfoLog(it) } }
    val p = gl.createProgram()
    gl.attachShader(p, sh(Gl.VERTEX_SHADER, "#version 300 es\nlayout(location=0) in vec2 a; out vec2 v; void main(){ v=a; gl_Position=vec4(a,0.0,1.0); }"))
    gl.attachShader(p, sh(Gl.FRAGMENT_SHADER, "#version 300 es\nprecision mediump float; in vec2 v; out vec4 o; void main(){ o=vec4(v*0.5+0.5,1.0,1.0); }"))
    gl.linkProgram(p); check(gl.getProgramLinked(p)) { gl.getProgramInfoLog(p) }
    val data = ByteBuffer.allocateDirect(6 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(-0.6f, -0.6f, 0.6f, -0.6f, 0f, 0.7f)).flip()
    val vao = gl.genVertexArray(); gl.bindVertexArray(vao)
    val vbo = gl.genBuffer(); gl.bindBuffer(Gl.ARRAY_BUFFER, vbo); gl.bufferData(Gl.ARRAY_BUFFER, 24, data, Gl.STATIC_DRAW)
    gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, Gl.FLOAT, false, 0, 0)
    gl.useProgram(p); gl.drawArrays(Gl.TRIANGLES, 0, 3)
}
