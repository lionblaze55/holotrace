/*
 * A complete cycle and rider for one design, and the colours to draw it with.
 */
package io.github.lionblaze55.holotrace.core.gfx.model

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.gfx.geom.IndexedGeo

/**
 * The parts of a cycle that move separately when it's drawn:
 * [body] is the chassis, wheels and the rider's legs; [upper] (torso and arms) sits at
 * [upperPos] and rocks about it; [head] sits at [headPos] in the upper body's frame.
 * [tail] is the back of the cycle (for effects). On a trike ([trike]), [wheels] are the steering
 * wheels, each drawn at its pivot in [pivots] (x, y, z, side) and turned about it.
 * Units are model units, scaled by [MODEL_SCALE] when drawn.
 */
class CycleModel(
    val key: String, val body: ModelMesh, val upper: ModelMesh, val head: ModelMesh, val upperPos: FloatArray, val headPos: FloatArray, val tail: FloatArray,
    val trike: Boolean = false, val wheels: List<ModelMesh> = emptyList(), val pivots: List<FloatArray> = emptyList(),
)

private val modelCache = Lru<String, CycleModel>(32)

/** The model for design [d]. Colours don't matter here (see [palette]), so differently painted cycles share one model. */
fun cycleModel(d: Design): CycleModel {
    val ch = chassisModel(d)
    val rg = riderModel(ch, d)
    return modelCache.get(rg.key) {
        CycleModel(rg.key, join(ch.mesh, rg.lower), rg.upper, rg.head, f(ch.seat[0], ch.seat[1], 0), f(rg.headPos[0] * rg.sc, rg.headPos[1] * rg.sc, 0), ch.tail,
            ch.trike, ch.wheels, ch.pivots)
    }
}

/** The body and the rider's legs as one mesh: fewer draw calls. */
private fun join(a: ModelMesh, b: ModelMesh): ModelMesh {
    fun cat(x: MeshData?, y: MeshData?): MeshData? = if (x != null && y != null) MeshData(x.pos + y.pos, x.nrm + y.nrm, x.slot + y.slot) else x ?: y
    fun catO(x: IndexedGeo?, y: IndexedGeo?): IndexedGeo? = if (x != null && y != null) IndexedGeo(x.pos + y.pos, x.nrm + y.nrm, x.idx + y.idx.map { it + x.pos.size / 3 }.toIntArray()) else x ?: y
    return ModelMesh(cat(a.lit, b.lit), cat(a.unlit, b.unlit), cat(a.holo, b.holo), catO(a.outline, b.outline))
}

/** An RGB colour with channels 0..1 (they may go a little over 1 for lights). */
class Rgb(val r: Float, val g: Float, val b: Float) {
    fun times(k: Float) = Rgb(r * k, g * k, b * k)
    fun plus(o: Rgb) = Rgb(r + o.r, g + o.g, b + o.b)
    fun mix(o: Rgb, t: Float) = Rgb(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t)
    companion object {
        /** From 0xRRGGBB. */
        fun of(rgb: Int) = Rgb(((rgb shr 16) and 255) / 255f, ((rgb shr 8) and 255) / 255f, (rgb and 255) / 255f)
        /** From a paint id or "#rrggbb". */
        fun paint(id: String?) = of(Paints.rgb(id))
        val WHITE = Rgb(1f, 1f, 1f)
    }
}

/**
 * The colour of every slot for design [d], in [Slots.ALL] order, as r, g, b triples.
 *
 * The rider always wears the cycle's colours: armour and helmet in the primary, the plates on
 * top (shoulders, knees, thighs, shins, forearms, helmet crest) in the secondary like the cycle's
 * deck, the undersuit in the same dark as the cycle's underside, and the suit lights and visor in
 * the cycle's light colour. Auto colours follow: light lines the wake, wheel lights the light
 * lines, and the secondary the light colour.
 */
fun palette(d: Design): FloatArray {
    val body = Rgb.paint(d.body); val trail = Rgb.paint(d.trail)
    val glow = d.glow?.let { Rgb.paint(it) } ?: trail
    val wg = d.wheelGlow?.let { Rgb.paint(it) } ?: glow
    val b2 = d.body2?.let { Rgb.paint(it) } ?: glow.times(0.85f)
    val dark = Rgb.of(0x1a1a26)
    var paint = body; var paint2 = b2
    when (d.part("livery")) {
        "mono" -> paint2 = body
        "inverse" -> { paint = b2; paint2 = body }
        "stealth" -> paint2 = dark
        "bright" -> paint2 = glow.times(0.85f)
    }
    val p = mapOf(
        "paint" to paint, "paint2" to paint2, "dark" to dark,
        "gun" to (d.frame?.let { Rgb.paint(it) } ?: Rgb.of(0x4a4e63)),
        "glass" to Rgb.of(0x141a30).plus(glow.times(0.12f)), "boot" to Rgb.of(0x20202c),
        "suit" to dark, "armor" to paint, "armor2" to paint2, "helm" to paint,
        "glow" to glow.times(1.12f), "wglow" to wg.times(1.12f), "visor" to glow.mix(Rgb.WHITE, 0.25f),
        "rglow" to glow.times(1.12f), "holo" to wg,
    )
    val out = FloatArray(Slots.ALL.size * 3)
    for ((i, s) in Slots.ALL.withIndex()) { val c = p.getValue(s); out[i * 3] = c.r; out[i * 3 + 1] = c.g; out[i * 3 + 2] = c.b }
    return out
}

/** The design's light colour as 0xRRGGBB (for effects that match the cycle). */
fun glowRgb(d: Design): Int = Paints.rgb(d.glow ?: d.trail)

