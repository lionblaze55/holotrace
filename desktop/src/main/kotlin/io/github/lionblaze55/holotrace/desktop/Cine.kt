/*
 * Cinematic angles on a real bot match, for the website's screenshots and film.
 *
 *   cine:<angle>:<map>:<seconds>[:<rider>[:<length>]]
 *
 * plays the match for that many seconds (arena or track id), then puts the camera at that angle to one
 * rider (0 is the first). With a length it films that many seconds from there into desktop/out/<shot>.mp4
 * at 60 frames a second, one for each tick of the game, which needs ffmpeg installed. The same shot always plays out the same.
 */
package io.github.lionblaze55.holotrace.desktop

import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.gfx.Renderer
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.util.wrapAng
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * A camera angle, measured from the rider: [ahead], [side] (positive is to the right) and [up] in metres,
 * looking at a point [lookAhead] in front of them and [lookUp] off the ground. [fov] is in degrees; small
 * is a long lens. [drift] is how far it slides forward each second while filming.
 */
private class Angle(val ahead: Double, val side: Double, val up: Double, val lookAhead: Double, val lookUp: Double, val fov: Float, val drift: Double = 0.0)

private val ANGLES = mapOf(
    "front" to Angle(7.0, 2.6, 0.7, -1.0, 1.1, 48f, -0.5),       // low, in front, the wake streaming away behind
    "side" to Angle(1.0, 6.2, 0.9, 0.3, 1.0, 46f, 0.6),          // alongside at wheel height
    "wide" to Angle(-3.4, 9.0, 1.3, -3.4, 0.9, 46f),       // further out, with a good length of the wake
    "tail" to Angle(-6.0, -1.9, 0.9, 6.0, 1.3, 62f, 0.4),        // low behind the back wheel, looking up the deck
    "wheel" to Angle(3.6, 1.7, 0.55, 0.6, 0.8, 52f, -0.3),       // close on the front wheel
    "crane" to Angle(-15.0, 9.0, 11.0, 9.0, 0.0, 52f, 1.6),      // up on a crane, the wakes laid out below
    "chase" to Angle(26.0, -7.0, 3.2, -6.0, 0.8, 34f, -1.0),     // a long lens far ahead, the pack bearing down
)

internal fun cine(r: Renderer, hl: Headless, parts: List<String>, name: String, w: Int, h: Int) {
    val angle = checkNotNull(ANGLES[parts[1]]) { "angles are ${ANGLES.keys}" }
    val map = parts[2]; val race = Tracks.ALL.any { it.id == map }
    val g = Game(MatchConfig(if (race) Mode.RACE else Mode.ARENA, map, riders(8), introSeconds = 0.0, dm = !race, seed = 7))
    val rider = g.cycles[parts.getOrElse(4) { "0" }.toInt()]
    r.setVenue(g)
    val start = (parts[3].toDouble() * 60).toInt()
    for (i in 0 until start) {
        g.step()
        for (e in g.drainEvents()) r.onEvent(e, g)
        // the last second is drawn, so springs, sparks and lights have settled by the first frame kept
        if (i >= start - 60) { g.interpolate(1.0); aim(r, rider, angle, 0.0); r.frame(g, rider.id, DT.toFloat(), w, h) }
    }
    val frames = ((parts.getOrNull(5)?.toDouble() ?: 0.0) * 60).toInt()
    val film = if (frames > 0) film(File("desktop/out/$name.mp4"), w, h) else null
    for (k in 0 until maxOf(1, frames)) {
        g.interpolate(1.0); aim(r, rider, angle, k * DT); r.frame(g, rider.id, DT.toFloat(), w, h)
        film?.let {
            val px = hl.read()
            val b = ByteArray(px.remaining())
            px.get(b)
            it.outputStream.write(b)
        }
        g.step(); for (e in g.drainEvents()) r.onEvent(e, g)
    }
    film?.let { it.outputStream.close(); check(it.waitFor() == 0) { "ffmpeg failed" } }
    r.fixedCamera = null; facing = null; height = null
}

/** Starts ffmpeg writing [file] from the raw frames sent to its input (upside down, as OpenGL reads them). */
private fun film(file: File, w: Int, h: Int): Process {
    file.absoluteFile.parentFile.mkdirs()
    return ProcessBuilder(
        "ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "${w}x$h", "-r", "60", "-i", "-",
        "-vf", "vflip,format=yuv420p", "-c:v", "libx264", "-crf", "16", "-preset", "veryfast", file.path,
    ).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}

/** Seconds from one frame to the next: a tick of the game. */
private const val DT = 1 / 60.0

/** A value that glides after another, speeding up and slowing down gently, the way someone filming would. [speed] is how closely it follows. */
private class Glide(var at: Double, val speed: Double) {
    private var v = 0.0
    fun towards(target: Double): Double { v += (speed * speed * (target - at) - 2 * speed * v) * DT; at += v * DT; return at }
}

/** Which way the camera faces round the rider, and the height of the deck it rides along on. */
private var facing: Glide? = null
private var height: Glide? = null

/** Points the camera at [c], [t] seconds into the shot. */
private fun aim(r: Renderer, c: Cycle, a: Angle, t: Double) {
    val f = facing ?: Glide(c.rh, 7.0).also { facing = it }; val y = (height ?: Glide(c.ry, 9.0).also { height = it }).towards(c.ry)
    val hd = f.towards(f.at + wrapAng(c.rh - f.at))
    val fx = cos(hd); val fz = sin(hd)
    val ahead = a.ahead + a.drift * t
    r.fixedCamera = floatArrayOf(
        (c.rx + fx * ahead - fz * a.side).toFloat(), (y + a.up).toFloat(), (c.rz + fz * ahead + fx * a.side).toFloat(),
        (c.rx + fx * a.lookAhead).toFloat(), (y + a.lookUp).toFloat(), (c.rz + fz * a.lookAhead).toFloat(), a.fov,
    )
}
