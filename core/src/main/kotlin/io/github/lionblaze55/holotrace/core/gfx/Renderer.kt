/*
 * Draws a frame: the venue, cycles, wakes, pickups, effects, sky and clouds, from a match state.
 * One Renderer lives on the GL thread for the life of the GL context. Ported from render.js.
 *
 * Draw order: (High only) the reflections under the deck; then everything solid (venue, cycles,
 * pickups, voxels, clouds, sky); then everything see-through, back layers first (deck, barrier,
 * shadows, pads, beams, holo parts, wakes, flames, effects, glows).
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.model.MODEL_SCALE
import io.github.lionblaze55.holotrace.core.gfx.model.Slots
import io.github.lionblaze55.holotrace.core.gfx.world.Col
import io.github.lionblaze55.holotrace.core.gfx.world.Sky
import io.github.lionblaze55.holotrace.core.gfx.world.Venue
import io.github.lionblaze55.holotrace.core.gfx.world.VenueBuilder
import io.github.lionblaze55.holotrace.core.gfx.world.VenueGpu
import io.github.lionblaze55.holotrace.core.gfx.world.VenueLive
import io.github.lionblaze55.holotrace.core.gfx.world.VenuePrograms
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.SceneState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** How fast the showroom cycle turns on its own, in radians a second. */
private const val STAND_SPEED = 0.4f

/** How near the camera a cycle must be, in metres, for its ink outline and for its glow and shadow on the ground. */
private const val INK_RANGE = 90f
private const val UNDER_RANGE = 120f

/** A rider's name tag position on screen, for the HUD to draw. */
class NameTag(val name: String, val emblem: String, val color: Int, val x: Float, val y: Float)

class Renderer(private val gl: Gl, var quality: Quality) {
    private val f = FrameCtx()
    private val sc = StateCache(gl)
    private val venuePrograms = VenuePrograms(gl)
    private val kit = CycleKit(gl)
    private val trailKit = TrailKit(gl)
    private val glows = Glows(gl)
    private val fx = Effects(gl)
    private val sky = Sky(gl, if (quality == Quality.LOW) 512 else 1024)
    val camera = CameraRig()
    val cameraOpts = CameraOpts()
    private val rnd = Random(5)

    /** The framebuffer frames are drawn into (0 = the screen). */
    var targetFb = 0
    /** Show other riders' name tags (the HUD reads [nameTags]). */
    var nameTagsOn = true
    /** Name tags for the last frame, in drawing-buffer pixels. */
    val nameTags = ArrayList<NameTag>()

    private var time = 0f
    private var venue: VenueGpu? = null
    private var venueKey: String? = null
    private val live = VenueLive()
    /** Bumps when every wall must be rebuilt (new round, arena collapse). */
    private var trailEpoch = 0
    /**
     * True from a match's intro until its second round: the cycles materialised at the end of the
     * intro, so the first countdown starts with them already in place. Later rounds (and matches
     * without an intro) materialise during the countdown instead.
     */
    private var introRez = false

    /** Everything kept per cycle between frames. */
    private inner class View(val id: String, val design: Design, val own: Boolean) {
        val gpu = kit.gpuFor(design)
        val look = CycleLook(design)
        val trail = TrailGpu(gl, trailKit, look.wake, look.style, look.special, own)
        val anim = CycleAnim(gpu.model.trike)
        val pose = CyclePose()
        var spawned = false
        var grow = -1f
        var wasBoost = false
        /** 1 in a jump, easing to 0 on the ground. */
        var flying = 0f
        var si = -1
        var visible = false
        var scale = 1f
        var stretch = 1f
        var ghost = false
        var ink = true
        var under = true
        var shadowY = 0f
        var shadowAlpha = 0.75f
        var shadowScale = 1f
        var shieldRot = 0f
        var shield = false
        /** How strongly the slipstream bubble shows, 0..1, eased in and out. */
        var slip = 0f
        /** This cycle has built itself out of voxels in this match's intro. */
        var rezzed = false
        fun delete() = trail.delete()
    }
    private val views = HashMap<String, View>()

    /** The garage showroom, while it's showing. */
    private inner class Showroom {
        val venue = VenueGpu(gl, venuePrograms, VenueBuilder.showroom())
        var view: View? = null
        var key: String? = null
        /** How far the cycle has turned on its stand, in radians, and how fast it's turning. */
        var turn = 0.6f
        var speed = STAND_SPEED
        /** Whether someone is dragging it round, and how far since the last frame. */
        var held = false
        var dragged = 0f
        var pop = 0f
        var side = 0f
        val arc = GpuMesh(
            gl, listOf(Attr.POS to 3, Attr.NRM to 3),
            Prims.torus(6.4f, 0.03f, 4, 96, (PI * 0.6).toFloat()).let {
                GpuMesh.interleave(it.pos to 3, it.nrm to 3)
            },
            null,
        )
    }
    private var showroom: Showroom? = null

    // ------------------------------------------------------------------ venues

    /** Builds (or reuses) the venue for match [s]. Call when a match starts. */
    fun setVenue(s: SceneState) {
        val key = if (s.race) "t:" + s.track!!.def.id else "a:" + s.arena!!.id + ":" + quality
        exitShowroom()
        if (key != venueKey) {
            venue?.delete()
            val v: Venue = if (s.race) VenueBuilder.track(s.track!!) else VenueBuilder.arena(s.arena!!, quality)
            venue = VenueGpu(gl, venuePrograms, v); venueKey = key
        }
        clearMatch()
        camera.reset()
    }

    /** Drops the cycles, wakes and effects of the last match. */
    fun clearMatch() {
        for (v in views.values) v.delete()
        views.clear()
        fx.clear()
        trailEpoch++
        introRez = false
        pendingBeams.clear()
    }

    // ------------------------------------------------------------------ garage

    /** Shows design [d] on the showroom pedestal (rebuilding only when it changed). */
    fun setShowroom(d: Design) {
        val s = showroom ?: Showroom().also { showroom = it; clearMatch() }
        val key = d.toJson().toString()
        if (s.key != key) {
            s.view?.delete()
            s.view = View("showroom", d, false)
            s.key = key
            s.pop = 0f
        }
    }
    /**
     * Holds the showroom cycle still at heading [0] radians with steer [1], for still pictures
     * (the desktop preview). Null lets it turn on its pedestal as usual.
     */
    var showroomStill: FloatArray? = null
    /** Shifts the showroom cycle aside (-1..1) to make room for a side panel. */
    fun setShowroomSide(side: Float) { showroom?.let { it.side = side; it.held = false } }
    /** Turns the showroom cycle by [angle] radians, for a finger or mouse dragging it. Call [releaseShowroom] when they let go. */
    fun dragShowroom(angle: Float) { showroom?.let { it.held = true; it.dragged += angle } }
    /** Lets the showroom cycle go: it spins on at the speed it was dragged, then settles back to its slow turn. */
    fun releaseShowroom() { showroom?.held = false }
    fun exitShowroom() {
        showroom?.let { it.view?.delete(); it.venue.delete(); it.arc.delete() }
        showroom = null
    }

    // ------------------------------------------------------------------ events

    private fun col(hex: String) = Col.hex(Paints.rgb(hex))
    private fun viewColour(id: String?) = views[id]?.look?.wake ?: Col(1f, 1f, 1f)

    /** Turns a match event into effects. Call for each event the match emits. */
    fun onEvent(e: GameEvent, s: SceneState) {
        fun cyc(id: String) = s.cycles.firstOrNull { it.id == id }
        when (e) {
            is GameEvent.Shatter -> {
                val x = e.x.toFloat(); val z = e.z.toFloat(); val y = e.y.toFloat(); val c = viewColour(e.id)
                val gy = s.arena?.groundAt(e.x, e.z, e.y)?.toFloat() ?: y
                views[e.id]?.let { derez(it, e, min(gy, y), c) }
                val hx = cos(e.h).toFloat(); val hz = sin(e.h).toFloat()
                fx.burst(x, y + 0.6f, z, Col(1f, 1f, 1f), 22, 22f, 0.45f, 0f, 0f, 0.5f)
                fx.burst(x, y + 0.6f, z, c, 60, 15f, 1f, hx * e.v.toFloat() * 0.4f, hz * e.v.toFloat() * 0.4f, 1.1f)
                fx.ring(x, y, z, Col(1f, 1f, 1f), 22f, 0.4f); fx.ring(x, y + 0.9f, z, c, 12f, 0.55f); fx.ring(x, y + 1.8f, z, c, 7f, 0.4f)
                fx.flash(x, y + 1, z, c, 11f)
            }
            is GameEvent.Ram -> {
                val x = e.x.toFloat(); val z = e.z.toFloat(); fx.burst(x, 0.8f, z, Col(1f, 1f, 1f), 14, 8f, 0.4f, 0f, 0f, 0.5f)
                fx.star(x, 1.2f, z, Col(1f, 1f, 1f), 3 + e.power.toFloat() * 6)
            }
            is GameEvent.Glance -> {
                // sparks the colour of what was hit (a wake's colour, or the deck's light for a wall)
                val c = if (e.by == "wall" || e.by == "rail") Col.hex(s.arena?.tint ?: 0x31d8ff) else if (e.by == "gate") Col.hex(0xff7a1a) else viewColour(e.by)
                val x = e.x.toFloat(); val y = e.y.toFloat(); val z = e.z.toFloat(); val p = e.power.toFloat()
                val v = (s.cycles.firstOrNull { it.id == e.id }?.v ?: 30.0).toFloat()
                fx.spray(x, y, z, c, (10 + p * 40).toInt(), e.tx.toFloat(), e.tz.toFloat(), e.nx.toFloat(), e.nz.toFloat(), 6f + v * 0.35f, 0.25f + p * 0.5f, 0.42f)
                if (p > 0.45f) fx.flash(x, y + 0.8f, z, c, 1.5f + p * 2.5f)
            }
            is GameEvent.Scrape -> fx.burst(e.x.toFloat(), e.y.toFloat() + 0.3f, e.z.toFloat(), Col.hex(0xb8f6ff), 4, 5f, 0.3f, 0f, 0f, 0.35f)
            is GameEvent.PickupTaken -> {
                val p = s.pickups.firstOrNull { it.id == e.id } ?: return
                val c = col(Pickups.ALL[e.type]?.hex ?: "#ffffff"); val y = p.y.toFloat() + 1.4f
                fx.ring(p.x.toFloat(), y - 1.2f, p.z.toFloat(), c, 5f, 0.4f); fx.star(p.x.toFloat(), y, p.z.toFloat(), c, 6f)
                fx.burst(p.x.toFloat(), y, p.z.toFloat(), c, 14, 8f, 0.3f, 0f, 0f, 0.45f)
            }
            is GameEvent.Collapse -> {
                trailEpoch++; fx.ring(e.x.toFloat(), 0f, e.z.toFloat(), Col.hex(0xff7a1a), e.r.toFloat(), 0.6f)
                fx.flash(e.x.toFloat(), 1f, e.z.toFloat(), Col.hex(0xffb070), 30f)
            }
            is GameEvent.Round -> { trailEpoch++; if (e.r > 1) introRez = false }
            is GameEvent.ShieldHit -> cyc(e.id)?.let { fx.flash(it.x.toFloat(), it.y.toFloat() + 1, it.z.toFloat(), Col.hex(0x5ab8ff), 8f) }
            is GameEvent.Land -> cyc(e.id)?.let {
                val c = viewColour(e.id); fx.ring(it.x.toFloat(), it.y.toFloat(), it.z.toFloat(), c, 4f, 0.28f)
                fx.burst(it.x.toFloat(), it.y.toFloat() + 0.1f, it.z.toFloat(), c, 6, 5f, 0.25f, 0f, 0f, 0.3f)
            }
            is GameEvent.Snap -> cyc(e.id)?.let { fx.ring(it.x.toFloat(), it.y.toFloat(), it.z.toFloat(), viewColour(e.id), 2.6f, 0.22f) }
            is GameEvent.Jump -> cyc(e.id)?.let { fx.ring(it.x.toFloat(), it.y.toFloat(), it.z.toFloat(), viewColour(e.id), 3f, 0.35f) }
            else -> {}
        }
    }

    /** Breaks [v]'s cycle into voxels, sampling about 300 points of its model at its last pose. */
    private fun derez(v: View, e: GameEvent.Shatter, ground: Float, light: Col) {
        // pose it where it died, in case it wasn't drawn this frame
        v.pose.set(e.x.toFloat(), e.y.toFloat(), e.z.toFloat(), e.h.toFloat(), 1f, 1f, v.anim, v.gpu.model)
        val (pts, cols, lights) = samplePoints(v, 300)
        fx.derez(pts, cols, lights, e.x.toFloat(), e.z.toFloat(), cos(e.h).toFloat(), sin(e.h).toFloat(), e.v.toFloat(), ground, light)
    }

    /**
     * Starts [v]'s cycle building itself out of voxels where [c] sits, over [dur] seconds, with a
     * ring and a column of light as it locks together.
     */
    private fun rezIn(v: View, c: Cycle, dur: Float) {
        val x = c.x.toFloat(); val y = c.y.toFloat(); val z = c.z.toFloat()
        v.pose.set(x, y, z, c.h.toFloat(), 1f, 1f, v.anim, v.gpu.model)
        // your own cycle gets the most detail: it's the one the camera is looking at
        val (pts, cols, _) = samplePoints(v, if (v.own) 460 else 200)
        val light = v.look.wake
        fx.rezIn(pts, cols, x, z, y, light, dur)
        fx.ring(x, y, z, light, 6f, dur * 0.9f)
        pendingBeams += Triple(time + dur * 0.68f, v, floatArrayOf(x, y, z))
    }
    /** Spawn flashes waiting for their moment in a rez-in: when, which cycle, where. */
    private val pendingBeams = ArrayList<Triple<Float, View, FloatArray>>()

    /** About [n] points on [v]'s model at its current pose, with their colours and whether each is a light. */
    private fun samplePoints(v: View, n: Int): Triple<FloatArray, FloatArray, BooleanArray> {
        val m = v.gpu.model
        val parts = listOf(
            m.body.lit to v.pose.lean, m.body.unlit to v.pose.lean, m.upper.lit to v.pose.upper, m.upper.unlit to v.pose.upper,
            m.head.lit to v.pose.head, m.head.unlit to v.pose.head,
        )
        var total = 0; for ((d, _) in parts) total += d?.count ?: 0
        val stride = max(1, total / n)
        val pts = ArrayList<Float>(); val cols = ArrayList<Float>(); val lights = ArrayList<Boolean>()
        val tmp = FloatArray(3)
        for ((d, mat) in parts) {
            if (d == null) continue
            var i = rnd.nextInt(stride)
            while (i < d.count) {
                Mat4.transformPoint(mat, d.pos[i * 3], d.pos[i * 3 + 1], d.pos[i * 3 + 2], tmp)
                pts += tmp[0]; pts += tmp[1]; pts += tmp[2]
                val slot = d.slot[i].toInt()
                cols += v.look.palette[slot * 3]; cols += v.look.palette[slot * 3 + 1]; cols += v.look.palette[slot * 3 + 2]
                lights += slot >= Slots.LIT.size
                i += stride
            }
        }
        return Triple(pts.toFloatArray(), cols.toFloatArray(), lights.toBooleanArray())
    }

    /** Holds the camera at the first three numbers, looking at the next three, with an optional field of view in degrees (55 if left out). For screenshots and film. */
    var fixedCamera: FloatArray? = null

    /** Shakes the camera. */
    fun shake(a: Float) = camera.shake(a)

    // ------------------------------------------------------------------ frames

    private fun easeBack(t: Float): Float { val c1 = 1.70158f; val c3 = c1 + 1; return 1 + c3 * (t - 1).pow(3) + c1 * (t - 1).pow(2) }

    /**
     * Draws one frame [dt] seconds after the last, [w] by [h] pixels. [s] is the match (null
     * between matches); [localId] is this player's cycle.
     */
    fun frame(s: SceneState?, localId: String?, dt: Float, w: Int, h: Int) {
        time += dt
        f.time = time
        glows.begin()
        val sr = showroom
        if (sr != null) { drawShowroom(sr, dt, w, h); return }
        val v = venue
        if (s == null || v == null) {
            fx.update(dt, glows)
            camera.apply(f, w, h)
            drawScene(null, w, h)
            return
        }
        live.shrink = s.shrink.toFloat()
        updateViews(s, localId, dt)
        pendingBeams.removeAll { (at, vw, p) ->
            if (time < at) return@removeAll false
            val c = vw.look.wake
            fx.beam(p[0], p[1], p[2], c); fx.star(p[0], p[1] + 1.2f, p[2], c, 5.5f); fx.ring(p[0], p[1], p[2], Col(1f, 1f, 1f), 4f, 0.3f)
            true
        }
        fx.update(dt, glows)
        camera.update(s, localId, dt, cameraOpts, v.venue.bounds, fx = fx)
        fixedCamera?.let { fc ->
            for (i in 0..2) { camera.pos[i] = fc[i]; camera.look[i] = fc[i + 3] }
            camera.fov = fc.getOrElse(6) { 55f }
            camera.roll = 0f
        }
        camera.apply(f, w, h)
        collectTags(s, localId)
        drawScene(s, w, h)
    }

    /** Brings each cycle's view up to date: how it's built in, how it moves, its effects and its wake. */
    private fun updateViews(s: SceneState, localId: String?, dt: Float) {
        val seen = HashSet<String>()
        for (c in s.cycles) {
            var vw = views[c.id]
            if (vw != null && vw.design !== c.design) { vw.delete(); vw = null }
            if (vw == null) { vw = View(c.id, c.design, c.id == localId); views[c.id] = vw }
            seen += c.id
            vw.visible = c.alive
            if (c.alive) { buildIn(vw, c, s, dt); move(vw, c, s, dt); mark(vw, c, s, dt) }
            else vw.spawned = false
            updateWake(vw, c, dt)
        }
        // riders who've left: free their views (rare, so only look when the count says so)
        if (views.size > seen.size) {
            val it = views.entries.iterator()
            while (it.hasNext()) { val e = it.next(); if (e.key !in seen) { e.value.delete(); it.remove() } }
        }
        if (kit.cached > 12) kit.trim(views.values.map { it.gpu })
        // pickups' glows go in with the rest
        for (p in s.pickups) if (p.gone <= 0) {
            val bob = sin(time * 3 + p.id) * 0.25f
            glows.add(p.x.toFloat(), p.y.toFloat() + 1.4f + bob, p.z.toFloat(), 5f, col(Pickups.ALL[p.type]?.hex ?: "#ffffff"), 0.7f)
        }
    }

    /**
     * How much of cycle [c] there is to see: its size and stretch while it materialises. That's at the end of the intro
     * (voxels fly in and build it), during the countdown for later rounds, and after a respawn.
     */
    private fun buildIn(vw: View, c: Cycle, s: SceneState, dt: Float) {
        // how far built it is, 0 to 1, and the size that makes it (which springs past 1 and back)
        var built = 1f; var size = 1f
        if (s.phase == Phase.INTRO) {
            introRez = true
            val t = (s.cfg.introSeconds - s.phaseT).toFloat()
            val rezStart = (s.cfg.introSeconds - MatchConfig.REZ_SECONDS).toFloat()
            val rez = MatchConfig.REZ_SECONDS.toFloat()
            if (t >= rezStart && !vw.rezzed) { vw.rezzed = true; rezIn(vw, c, rez) }
            // the solid cycle fades up through the last part of the build
            built = ((t - rezStart - rez * 0.62f) / (rez * 0.3f)).coerceIn(0f, 1f)
            size = if (built <= 0) 0.001f else easeBack(built)
            vw.spawned = true; vw.grow = -1f
        } else if (s.phase == Phase.COUNTDOWN && !(introRez && vw.rezzed)) {
            // one after another, down the grid
            built = ((3 - s.phaseT.toFloat() - 0.12f * c.idx) / 0.5f).coerceIn(0f, 1f)
            size = if (built <= 0) 0.001f else easeBack(built)
            if (built <= 0) vw.spawned = false
        }
        if (size > 0.01f && !vw.spawned) {
            vw.spawned = true; vw.grow = 0f
            if (s.phase != Phase.INTRO) spawnFlash(vw, c)
        }
        if (vw.grow in 0f..0.999f && s.phase != Phase.COUNTDOWN && s.phase != Phase.INTRO) {
            vw.grow = min(1f, vw.grow + dt * 2.8f)
            size = easeBack(vw.grow); built = vw.grow
        }
        vw.scale = size
        vw.stretch = 1 + (1 - built) * (1 - built) * 2.8f
        if (size < 0.01f) vw.visible = false
    }

    /** The burst of light where cycle [c] appears. */
    private fun spawnFlash(vw: View, c: Cycle) {
        val x = c.rx.toFloat(); val y = c.ry.toFloat(); val z = c.rz.toFloat()
        val col = vw.look.wake
        fx.beam(x, y, z, col)
        fx.ring(x, y, z, col, 8f, 0.55f)
        fx.ring(x, y, z, Col(1f, 1f, 1f), 4f, 0.3f)
        fx.star(x, y + 1.2f, z, col, 5.5f)
        fx.burst(x, y + 0.5f, z, col, 22, 9f, 0.35f, 0f, 0f, 0.5f)
    }

    /** Where cycle [c] is and how it sits: leaning with its springs and the road's banking, over its shadow. */
    private fun move(vw: View, c: Cycle, s: SceneState, dt: Float) {
        val x = c.rx.toFloat(); val z = c.rz.toFloat(); val y = c.ry.toFloat()
        val hd = c.rh.toFloat()
        val boosting = c.boosting || c.surgeT > 0; val jumping = c.jumpT > 0
        if (boosting && !vw.wasBoost) {
            fx.ring(x - cos(hd) * 1.6f, y, z - sin(hd) * 1.6f, vw.look.wake, 5f, 0.3f)
            fx.star(x - cos(hd) * 2.2f, y + 0.9f, z - sin(hd) * 2.2f, vw.look.wake, 2.4f)
        }
        vw.wasBoost = boosting
        val track = s.track
        if (track != null) {   // lean with the banking
            vw.si = track.nearest(c.rx, c.rz, vw.si, c.ry); val ts = track.s[vw.si]
            val target = (-atan(ts.bank) * (cos(c.rh) * ts.tx + sin(c.rh) * ts.tz)).toFloat()
            vw.anim.bank += (target - vw.anim.bank) * min(1f, dt * 8)
        }
        vw.anim.step(c.steer.toFloat(), c.v.toFloat(), jumping, c.vy.toFloat(), boosting, dt, time)
        vw.pose.set(x, y, z, hd, vw.scale, vw.stretch, vw.anim, vw.gpu.model)
        val ground = if (s.race) (if (c.groundY.isNaN()) y else c.groundY.toFloat()) else (s.arena?.groundAt(c.rx, c.rz, c.ry)?.toFloat() ?: 0f)
        vw.shadowY = 0.04f - (y - ground)
        vw.shadowAlpha = if (jumping) 0.3f else 0.75f; vw.shadowScale = if (jumping) 1.3f else 1f
    }

    /** What marks cycle [c] out: its shield, slipstream bubble and sparks, whether it's a ghost, and how much detail it needs from here. */
    private fun mark(vw: View, c: Cycle, s: SceneState, dt: Float) {
        val x = c.rx.toFloat(); val z = c.rz.toFloat(); val y = c.ry.toFloat()
        val hd = c.rh.toFloat()
        vw.shield = c.shield; if (c.shield) vw.shieldRot += dt * 1.5f
        // the slipstream bubble, worked out here so it shows on every phone in a room too
        val slip = if (s.race) Physics.slipDepth(c, s.cycles).toFloat() else 0f
        vw.slip += (slip - vw.slip) * min(1f, dt * 7)
        // sparks off the rear tyre when leaning hard at speed
        if (abs(c.steer) > 0.75 && c.v > 30 && c.jumpT <= 0 && rnd.nextFloat() < dt * 30)
            fx.burst(x - cos(hd) * 1.4f, y + 0.05f, z - sin(hd) * 1.4f, vw.look.wake, 1, 4f, 0.22f, -cos(hd) * 6, -sin(hd) * 6, 0.35f)
        vw.ghost = c.phaseT > 0 || c.invulnT > 0
        val dx = camera.pos[0] - x; val dy = camera.pos[1] - y; val dz = camera.pos[2] - z
        val far2 = dx * dx + dy * dy + dz * dz
        vw.ink = !vw.ghost && far2 < INK_RANGE * INK_RANGE
        vw.under = far2 < UNDER_RANGE * UNDER_RANGE
    }

    /** Joins cycle [c]'s wake to its back tyre, wherever its lean and height have put that. */
    private fun updateWake(vw: View, c: Cycle, dt: Float) {
        val rear = vw.gpu.model.rear
        vw.flying += ((if (c.jumpT > 0) 1f else 0f) - vw.flying) * min(1f, dt * 12)
        val tyreY = c.ry.toFloat() + (vw.anim.leanY + rear[0] * sin(vw.anim.leanZ)) * MODEL_SCALE
        vw.trail.update(c, -rear[0] * MODEL_SCALE, rear[1] * MODEL_SCALE, tyreY, vw.flying, trailEpoch)
    }

    private val tagTmp = FloatArray(4)

    /** Works out where other riders' name tags go on screen. */
    private fun collectTags(s: SceneState, localId: String?) {
        nameTags.clear()
        if (!nameTagsOn) return
        val tmp = tagTmp
        for (c in s.cycles) {
            if (c.id == localId || !c.alive) continue
            val dx = camera.pos[0] - c.rx; val dy = camera.pos[1] - c.ry; val dz = camera.pos[2] - c.rz
            if (dx * dx + dy * dy + dz * dz <= 150) continue
            if (!project(c.rx.toFloat(), c.ry.toFloat() + 3.2f * MODEL_SCALE, c.rz.toFloat(), tmp)) continue
            nameTags += NameTag(c.name, c.design.emblem, Paints.rgb(c.design.trail), tmp[0], tmp[1])
        }
    }

    /** Projects a world point to drawing-buffer pixels (y down). Returns false if it's behind the camera. */
    fun project(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        val m = f.viewProj
        val cx = m[0] * x + m[4] * y + m[8] * z + m[12]; val cy = m[1] * x + m[5] * y + m[9] * z + m[13]; val cw = m[3] * x + m[7] * y + m[11] * z + m[15]
        if (cw <= 0.1f) return false
        out[0] = (cx / cw * 0.5f + 0.5f) * f.width; out[1] = (1 - (cy / cw * 0.5f + 0.5f)) * f.height
        return true
    }

    private val tmpM = FloatArray(16)
    private val tmpM2 = FloatArray(16)

    /** Draws the frame from what [frame] prepared. */
    private fun drawScene(s: SceneState?, w: Int, h: Int) {
        gl.bindFramebuffer(Gl.FRAMEBUFFER, targetFb)
        gl.viewport(0, 0, w, h)
        sc.reset()
        gl.depthMask(true)
        gl.clearColor(0.024f, 0.078f, 0.157f, 1f)
        gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
        gl.depthFunc(Gl.LESS)
        val v = venue
        val reflect = quality == Quality.HIGH && v != null && v.venue.isArena && s != null

        // reflections in the deck (High): the cycles and wakes mirrored below the floor
        if (reflect) {
            for (vw in views.values) if (vw.visible && !vw.ghost) kit.drawCycle(f, sc, vw.gpu, vw.pose, vw.look.palette, CyclePass.SOLID, false, 1f, false, mirror = true)
            for ((id, vw) in views) { val c = s!!.cycles.firstOrNull { it.id == id } ?: continue; vw.trail.draw(f, sc, c.alive || !c.dissolve, 0.55f, mirror = true) }
        }

        // solid
        v?.draw(f, sc, live, transparent = false)
        for (vw in views.values) if (vw.visible) kit.drawCycle(f, sc, vw.gpu, vw.pose, vw.look.palette, CyclePass.SOLID, vw.ghost, 0.4f + 0.2f * sin(time * 20), vw.ink)
        if (s != null) drawPickups(s)
        fx.drawSolid(f, sc)
        sky.drawClouds(f, sc)
        sky.drawSky(f, sc)

        // see-through
        v?.draw(f, sc, live, transparent = true)
        drawShadows(views.values)
        for (vw in views.values) if (vw.visible) kit.drawCycle(f, sc, vw.gpu, vw.pose, vw.look.palette, CyclePass.SEE_THROUGH, vw.ghost, 0.4f + 0.2f * sin(time * 20), false)
        // wakes: your own last, because it hides nothing behind it (see Trails.kt)
        if (s != null) for (own in listOf(false, true)) for ((id, vw) in views) {
            if (vw.trail.own != own) continue
            val c = s.cycles.firstOrNull { it.id == id } ?: continue
            vw.trail.draw(f, sc, c.alive || !c.dissolve)
        }
        drawFlamesAndShields()
        fx.drawTransparent(f, sc)
        v?.let { glows.addAll(it.venue.glows) }
        for (vw in views.values) if (vw.visible && vw.anim.boosting) {
            // the exhaust glow, no bigger than fits above the deck
            val t = vw.gpu.model.tail
            Mat4.transformPoint(vw.pose.root, 0f, vw.shadowY, 0f, tmpP); val deck = tmpP[1]
            Mat4.transformPoint(vw.pose.lean, t[0] - 0.15f, t[1], 0f, tmpP)
            glows.add(tmpP[0], tmpP[1], tmpP[2], min(2.1f * vw.anim.pulse * MODEL_SCALE * vw.scale, 2 * (tmpP[1] - deck)), vw.look.light, 0.45f)
        }
        glows.draw(f, sc)
        sc.apply(State.OPAQUE); gl.depthMask(true)
    }
    private val tmpP = FloatArray(3)

    /**
     * What each cycle casts on the deck: a soft dark oval, and over it a pool of its own light, brighter
     * while boosting. Both lie flat and stay on the ground when the cycle jumps. (A round glow facing the
     * camera would be sliced off in a straight line where it met the deck.)
     */
    private fun drawShadows(cycles: Collection<View>) {
        if (cycles.none { it.visible }) return
        kit.shadow.use(); kit.shadow.m4("uViewProj", f.viewProj)
        sc.apply(State.ALPHA)
        for (vw in cycles) if (vw.visible) spot(vw, 6.2f, 3.0f, 0f, 0f, 0f, vw.shadowAlpha)
        sc.apply(State.ADD)
        for (vw in cycles) if (vw.visible && vw.under) {
            val c = vw.look.light
            spot(vw, 7.5f, 4.6f, c.r, c.g, c.b, if (vw.anim.boosting) 0.34f else 0.2f)
        }
    }

    /** One soft oval under [vw], [l] by [w] metres, in the shadow shader (which must be in use). */
    private fun spot(vw: View, l: Float, w: Float, r: Float, g: Float, b: Float, alpha: Float) {
        Mat4.compose(tmpM, 0f, vw.shadowY, 0f, 0f, 0f, 0f, l * vw.shadowScale, 1f, w * vw.shadowScale)
        Mat4.mul(tmpM2, vw.pose.root, tmpM)
        kit.shadow.m4("uModel", tmpM2); kit.shadow.f3("uColor", r, g, b); kit.shadow.f1("uAlpha", alpha)
        kit.quad.draw()
    }

    /** Boost flames, shields and slipstream bubbles. */
    private fun drawFlamesAndShields() {
        for (vw in views.values) {
            if (!vw.visible) continue
            if (vw.anim.boosting) {
                val t = vw.gpu.model.tail; val p = vw.anim.pulse
                Mat4.compose(tmpM, t[0] - 0.1f, t[1], 0f, 0f, 0f, 0f, 1.1f * p, 1.15f, 1.15f)
                Mat4.mul(tmpM2, vw.pose.lean, tmpM)
                sc.apply(State.ALPHA)
                kit.solid(f, tmpM2, vw.look.flame, 0.6f, lit = false)
                kit.flame.draw()
            }
            if (vw.slip > 0.03f) {
                // a halo stretched round the cycle, nose first, that swells a little as it deepens
                val k = vw.slip
                Mat4.compose(tmpM, 0.15f, 1.0f, 0f, 0f, 0f, 0f, 3.1f + 0.3f * k, 1.45f + 0.1f * k, 1.4f + 0.1f * k)
                Mat4.mul(tmpM2, vw.pose.root, tmpM)
                sc.apply(State.ADD)
                val p = kit.bubbleProg; val c = vw.look.wake
                p.use()
                p.m4("uViewProj", f.viewProj); p.m4("uModel", tmpM2)
                p.f3("uCam", f.cam[0], f.cam[1], f.cam[2]); p.f1("uTime", time)
                p.f4("uColor", c.r, c.g, c.b, 0.75f * k)
                kit.bubble.draw()
            }
            if (vw.shield) {
                Mat4.compose(tmpM, 0f, 1.2f, 0f, 0f, vw.shieldRot, 0f, 1f, 1f, 1f)
                Mat4.mul(tmpM2, vw.pose.root, tmpM)
                sc.apply(State.ADD)
                kit.solid(f, tmpM2, Col.hex(0x5ab8ff), 0.4f, lit = false)
                kit.shield.draw(Gl.LINES)
            }
        }
    }

    /** Pickup crystals spinning above the deck, each with a ring. */
    private fun drawPickups(s: SceneState) {
        sc.apply(State.OPAQUE)
        for (p in s.pickups) {
            if (p.gone > 0) continue
            val c = col(Pickups.ALL[p.type]?.hex ?: "#ffffff")
            val y = p.y.toFloat() + 1.4f + sin(time * 3 + p.id) * 0.25f
            Mat4.compose(tmpM, p.x.toFloat(), y, p.z.toFloat(), time, time * 2, 0f, 1f, 1f, 1f)
            kit.solid(f, tmpM, c, 1f, lit = true, e = c * 0.9f); kit.crystal.draw()
            Mat4.compose(tmpM, p.x.toFloat(), y, p.z.toFloat(), (PI / 2).toFloat(), 0f, time, 1f, 1f, 1f)
            kit.solid(f, tmpM, c, 1f, lit = false); kit.pickupRing.draw()
        }
    }

    /** The garage: the cycle turning on its pedestal. */
    private fun drawShowroom(sr: Showroom, dt: Float, w: Int, h: Int) {
        sr.pop = min(1f, sr.pop + dt * 3)
        if (sr.held) { sr.turn += sr.dragged; sr.speed += (sr.dragged / max(dt, 0.001f) - sr.speed) * min(1f, dt * 15); sr.dragged = 0f }
        else { sr.speed += (STAND_SPEED - sr.speed) * min(1f, dt * 1.5f); sr.turn += sr.speed * dt }
        val vw = sr.view
        if (vw != null) {
            val still = showroomStill
            vw.anim.step(still?.get(1) ?: (sin(time * 0.7f) * 0.25f), 6f, false, 0f, false, dt, time)
            val heading = still?.get(0) ?: -sr.turn
            val sc0 = easeBack(sr.pop)
            vw.pose.set(0f, 0f, 0f, heading, sc0, 1f, vw.anim, vw.gpu.model)
            vw.visible = true
            vw.scale = sc0
            vw.shadowY = 0.04f
            vw.shadowAlpha = 0.85f
            vw.shadowScale = 1f
            vw.ink = true
            vw.under = true
            vw.ghost = false
        }
        camera.showroom(time, w < h * 1.1f, sr.side)
        camera.apply(f, w, h)
        gl.bindFramebuffer(Gl.FRAMEBUFFER, targetFb)
        gl.viewport(0, 0, w, h)
        sc.reset(); gl.depthMask(true)
        gl.clearColor(0.024f, 0.078f, 0.157f, 1f); gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT); gl.depthFunc(Gl.LESS)
        sr.venue.draw(f, sc, live, false)
        // the turning arc
        Mat4.compose(tmpM, 0f, 0.6f, 0f, (PI / 2).toFloat(), 0f, -time * 0.6f, 1f, 1f, 1f)
        sc.apply(State.OPAQUE); kit.solid(f, tmpM, Col.hex(0xff9a3c) * 1.5f, 1f, lit = false); sr.arc.draw()
        if (vw != null) kit.drawCycle(f, sc, vw.gpu, vw.pose, vw.look.palette, CyclePass.SOLID, false, 1f, true)
        sky.drawClouds(f, sc); sky.drawSky(f, sc)
        sr.venue.draw(f, sc, live, true)
        if (vw != null) {
            drawShadows(listOf(vw))
            kit.drawCycle(f, sc, vw.gpu, vw.pose, vw.look.palette, CyclePass.SEE_THROUGH, false, 1f, false)
        }
        glows.addAll(sr.venue.venue.glows)
        glows.draw(f, sc)
        sc.apply(State.OPAQUE); gl.depthMask(true)
    }
}
