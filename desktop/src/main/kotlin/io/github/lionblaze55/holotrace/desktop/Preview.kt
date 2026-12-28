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
 *   cine:<angle>:<map>:<seconds>[:<rider>[:<length>]]   a cinematic angle on a bot match (see Cine.kt)
 *   glance:<degrees>:<speed>    a rider glancing off a wake at that angle and fraction of top speed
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
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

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
                // cycle:<chassis>:<heading degrees>:<steer -1..1>[:<wheel style>], held still in the garage
                "cycle" -> {
                    r.setShowroom(Design.DEFAULT.with("chassis", parts.getOrElse(1) { "dart" }).let { d -> parts.getOrNull(4)?.let { d.with("wheel", it) } ?: d })
                    r.showroomStill = floatArrayOf(Math.toRadians(parts.getOrElse(2) { "0" }.toDouble()).toFloat(), parts.getOrElse(3) { "0" }.toFloat())
                    repeat(90) { r.frame(null, null, 1 / 60f, w, h) }
                    r.showroomStill = null
                }
                "glance" -> glance(r, parts.getOrElse(1) { "8" }.toDouble(), parts.getOrElse(2) { "0.9" }.toDouble(), w, h)
                "arena", "race", "intro" -> match(r, parts[0], parts.getOrElse(1) { "" }, parts.getOrElse(2) { "6" }.toDouble(), w, h)
                // view:<arena>:<bearing deg>:<elevation deg>:<distance, x the arena's size>[:<seconds of play>]
                "view" -> view(
                    r, parts[1], parts.getOrElse(2) { "35" }.toDouble(), parts.getOrElse(3) { "35" }.toDouble(),
                    parts.getOrElse(4) { "1.1" }.toDouble(), parts.getOrElse(5) { "6" }.toDouble(), w, h,
                )
                // road:<track>:<block number, or start>:<metres back>:<height> looks down the road at one of its blocks or the start line
                "road" -> road(r, parts[1], parts.getOrElse(2) { "0" }.toIntOrNull(), parts.getOrElse(3) { "45" }.toDouble(), parts.getOrElse(4) { "6" }.toDouble(), w, h)
                "cine" -> { cine(r, hl, parts, shot.replace(':', '_').replace('@', '_'), w, h); if (parts.size > 5) continue }
                "slip" -> slip(r, parts.getOrElse(1) { "sunfall" }, parts.getOrElse(2) { "0" }.toInt(), w, h)
                else -> error("unknown shot $shot")
            }
        }
        val out = File("desktop/out/${shot.replace(':', '_').replace('@', '_')}.png")
        hl.save(out)
        println("wrote $out (${(System.nanoTime() - t0) / 1_000_000} ms)")
    }
}

/** Some differently built and painted riders. */
internal fun riders(n: Int): List<PlayerSlot> {
    val chassis = listOf("dart", "skiff", "trike", "glaive")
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

/** An arena from a fixed point, [bearing] degrees round and [elev] up, [dist] times its radius away, after [seconds] of bots riding it. */
private fun view(r: Renderer, map: String, bearing: Double, elev: Double, dist: Double, seconds: Double, w: Int, h: Int) {
    val g = Game(MatchConfig(Mode.ARENA, map, riders(6), introSeconds = 0.0, dm = true))
    r.setVenue(g)
    val a = g.arena!!; val R = a.radius * dist
    val b = Math.toRadians(bearing); val e = Math.toRadians(elev)
    r.fixedCamera = floatArrayOf(
        (cos(b) * cos(e) * R).toFloat(), (sin(e) * R).toFloat(),
        (sin(b) * cos(e) * R).toFloat(), 0f, 0f, 0f,
    )
    val ticks = (seconds * 60).toInt()
    for (i in 0 until ticks) {
        g.step()
        for (ev in g.drainEvents()) r.onEvent(ev, g)
        if (i % 6 == 0 || i > ticks - 4) { g.interpolate(1.0); r.frame(g, "b0", if (i > ticks - 4) 1 / 60f else 6 / 60f, w, h) }
    }
    r.fixedCamera = null
}

/**
 * A race on [map], drawn following whichever rider is first found deep in another's slipstream
 * (after the start, skipping the first [skip] such moments), so the slipstream bubble shows.
 */
private fun slip(r: Renderer, map: String, skip: Int, w: Int, h: Int) {
    val g = Game(MatchConfig(Mode.RACE, map, riders(6), introSeconds = 0.0))
    r.setVenue(g)
    var found = 0; var who: String? = null; var since = 0
    for (i in 0 until 60 * 60) {
        g.step()
        for (e in g.drainEvents()) r.onEvent(e, g)
        g.interpolate(1.0)
        if (who == null && g.t > 4) g.cycles.firstOrNull { it.draft > 0.7 }?.let { if (found++ >= skip) who = it.id }
        val id = who ?: "b0"
        if (i % 3 == 0 || who != null) r.frame(g, id, if (who != null) 1 / 60f else 3 / 60f, w, h)
        if (who != null && ++since > 20) break
    }
}

/**
 * A rider glancing off a long straight wake at [deg] degrees and [frac] of its top speed, drawn a
 * few frames after the hit, while the sparks are flying.
 */
private fun glance(r: Renderer, deg: Double, frac: Double, w: Int, h: Int) {
    val slots = listOf(PlayerSlot("r", "Rider", Design.DEFAULT), PlayerSlot("w", "Wall", Design.DEFAULT.with("trail", "flare")), PlayerSlot("o", "Other", Design.DEFAULT))
    val g = Game(MatchConfig(Mode.ARENA, "basin", slots, seed = 1, target = 3, introSeconds = 0.0))
    r.setVenue(g)
    var i = 0
    while (g.phase != Phase.PLAY && i++ < 600) { g.step(); g.drainEvents() }
    g.cycle("o")!!.let {
        it.x = 0.0; it.z = 150.0
        it.lpx = it.x; it.lpz = it.z
    }
    // a wall of light along z = 0, and the rider coming at it from the -z side
    val wl = g.cycle("w")!!
    wl.x = 70.0; wl.z = 0.0; wl.h = 0.0
    wl.lpx = -60.0; wl.lpz = 0.0; wl.lpy = 0.0
    var x = -60.0; while (x < 68) { x += 1.6; g.pushSeg(wl, x, 0.0, 0.0) }
    val c = g.cycle("r")!!; val a = Math.toRadians(deg)
    c.v = c.stats.vmax * frac; c.h = a; c.invulnT = 0.0
    c.x = -30.0; c.z = -sin(a) * 30.0
    c.px = c.x; c.pz = c.z
    c.lpx = c.x; c.lpz = c.z
    var hitAt = -1
    for (k in 0 until 240) {
        c.input.steer = 0.0
        if (hitAt < 0) c.v = c.stats.vmax * frac   // hold the speed until the hit
        g.step()
        for (e in g.drainEvents()) { r.onEvent(e, g); if (e is GameEvent.Glance && hitAt < 0) hitAt = k }
        g.interpolate(1.0); r.frame(g, "r", 1 / 60f, w, h)
        if (hitAt >= 0 && k >= hitAt + 7) break
    }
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

/** The road on [map] seen from [back] metres before its block number [bi] (the start line if null), [up] metres up, after a few seconds of racing. */
private fun road(r: Renderer, map: String, bi: Int?, back: Double, up: Double, w: Int, h: Int) {
    val g = Game(MatchConfig(Mode.RACE, map, riders(6), introSeconds = 0.0))
    r.setVenue(g)
    val t = g.track!!; val at = bi?.let { t.blocks[it].i } ?: 0; val n = t.n
    val e = t.s[((at - (back / t.step).toInt()) % n + n) % n]; val f = t.s[(at + 4) % n]
    r.fixedCamera = floatArrayOf(e.x.toFloat(), (e.y + up).toFloat(), e.z.toFloat(), f.x.toFloat(), f.y.toFloat(), f.z.toFloat())
    for (i in 0 until 240) {
        g.step()
        for (ev in g.drainEvents()) r.onEvent(ev, g)
        if (i % 6 == 0 || i > 236) { g.interpolate(1.0); r.frame(g, "b0", 1 / 60f, w, h) }
    }
    r.fixedCamera = null
}
