/*
 * A [Venue] on the GPU, and the shader programs venues are drawn with.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

import io.github.lionblaze55.holotrace.core.gfx.Attr
import io.github.lionblaze55.holotrace.core.gfx.FrameCtx
import io.github.lionblaze55.holotrace.core.gfx.Gl
import io.github.lionblaze55.holotrace.core.gfx.GpuMesh
import io.github.lionblaze55.holotrace.core.gfx.Program
import io.github.lionblaze55.holotrace.core.gfx.StateCache
import kotlin.math.sin

/** Venue shader programs, compiled once and shared by every venue. */
class VenuePrograms(gl: Gl) {
    val lit = Program(gl, "venueLit", WorldShaders.LIT_VS, WorldShaders.LIT_FS)
    val flat = Program(gl, "venueFlat", WorldShaders.FLAT_VS, WorldShaders.FLAT_FS)
    val floor = Program(gl, "floor", WorldShaders.POS_VS, WorldShaders.FLOOR_FS)
    val barrier = Program(gl, "barrier", BARRIER_VS, WorldShaders.BARRIER_FS)
    val stadium = Program(gl, "stadium", WorldShaders.UV_VS, WorldShaders.STADIUM_FS)
    val beam = Program(gl, "beam", WorldShaders.UV_VS, WorldShaders.BEAM_FS)
    val launch = Program(gl, "launch", WorldShaders.UV_VS, WorldShaders.LAUNCH_FS)
    val boost = Program(gl, "boost", WorldShaders.UV_VS, WorldShaders.BOOST_FS)
    val road = Program(gl, "road", WorldShaders.UV_VS, WorldShaders.ROAD_FS)
    val city = Program(gl, "city", WorldShaders.CITY_VS, WorldShaders.CITY_FS)

    companion object {
        /** Like UV_VS, but the arena barrier can be drawn closed in toward the centre by [uShrink]. */
        const val BARRIER_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 3) in vec2 aUv;
uniform mat4 uViewProj; uniform float uShrink;
out vec2 vUv;
void main() { vUv = aUv; gl_Position = uViewProj * vec4(aPos.x * uShrink, aPos.y, aPos.z * uShrink, 1.0); }"""
    }
}

/** Live values a venue's shaders animate with. */
class VenueLive {
    /** How far the arena has closed in (1 = full size). */
    var shrink = 1f
}

/** A built [Venue] uploaded to the GPU. Call [delete] when leaving it. */
class VenueGpu(private val gl: Gl, private val p: VenuePrograms, val venue: Venue) {
    private class Item(val part: Part, val mesh: GpuMesh, val prog: Program, val mode: Int)
    private val items: List<Item>

    init {
        items = venue.parts.map { part ->
            val (layout, prog) = when (part.kind) {
                PartKind.LIT -> listOf(Attr.POS to 3, Attr.NRM to 3, Attr.COL to 3, Attr.INST to 3) to p.lit
                PartKind.FLAT, PartKind.LINES -> listOf(Attr.POS to 3, Attr.COL to 4) to p.flat
                PartKind.FLOOR -> listOf(Attr.POS to 3) to p.floor
                PartKind.CITY -> listOf(Attr.POS to 3, Attr.NRM to 3) to p.city
                PartKind.BARRIER -> listOf(Attr.POS to 3, Attr.UV to 2) to p.barrier
                PartKind.STADIUM -> listOf(Attr.POS to 3, Attr.UV to 2) to p.stadium
                PartKind.BEAM -> listOf(Attr.POS to 3, Attr.UV to 2) to p.beam
                PartKind.LAUNCH -> listOf(Attr.POS to 3, Attr.UV to 2) to p.launch
                PartKind.BOOST -> listOf(Attr.POS to 3, Attr.UV to 2) to p.boost
                PartKind.ROAD -> listOf(Attr.POS to 3, Attr.UV to 2) to p.road
            }
            Item(part, GpuMesh(gl, layout, part.data, null), prog, if (part.kind == PartKind.LINES) Gl.LINES else Gl.TRIANGLES)
        }.sortedBy { it.part.order }
    }

    /** Draws the solid parts ([transparent] false) or the see-through ones ([transparent] true). */
    fun draw(f: FrameCtx, sc: StateCache, live: VenueLive, transparent: Boolean, mirror: Boolean = false) {
        for (it in items) {
            if (it.part.transparent != transparent) continue
            sc.apply(it.part.state, mirror)
            val pr = it.prog
            pr.use()
            pr.m4("uViewProj", if (mirror) f.mirrorViewProj else f.viewProj)
            pr.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
            pr.f1("uTime", f.time)
            pr.rgb3("uTint", it.part.tint)
            when (it.part.kind) {
                PartKind.FLOOR -> {
                    pr.rgb3("uHor", SkyColours.HORIZON); pr.f1("uR", venue.radius); pr.f1("uShrink", live.shrink)
                    pr.f1("uOpaque", if (it.part.transparent) 0f else 1f)
                }
                PartKind.BARRIER -> {
                    val s = if (it.part.shrinks) live.shrink else 1f
                    pr.f1("uShrink", s)
                    pr.f1("uWarn", if (it.part.shrinks && s < 1f) 0.6f + 0.4f * sin(f.time * 6) else 0f)
                }
                PartKind.ROAD -> pr.f1("uLen", venue.roadLength)
                else -> {}
            }
            it.mesh.draw(it.mode)
        }
    }

    fun delete() { for (it in items) it.mesh.delete() }
}
