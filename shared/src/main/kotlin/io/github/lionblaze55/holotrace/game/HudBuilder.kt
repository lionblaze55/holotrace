/*
 * Works out what the HUD shows from the state of a match: the title, status and scores in
 * [hudScores], the minimap in [MiniMaps]. The engine calls these a few times a second and adds the
 * parts that change every frame (speed, boost, name tags) itself.
 */
package io.github.lionblaze55.holotrace.game

import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.data.mapShapes
import io.github.lionblaze55.holotrace.core.match.Championship
import io.github.lionblaze55.holotrace.core.match.Teams
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.SceneState
import kotlin.math.max
import kotlin.math.min

/** 0xRRGGBB as the opaque ARGB colour the UI draws with. */
internal fun opaque(rgb: Int) = 0xff000000.toInt() or rgb
internal fun wakeColour(c: Cycle) = opaque(Paints.rgb(c.design.trail))
internal fun pickupColour(type: String) = opaque(Paints.rgb(Pickups.ALL[type]?.hex ?: "#ffffff"))

/** 1st, 2nd, 3rd... */
internal fun ordinal(n: Int): String {
    val suf = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suf"
}

/** [t] seconds as m:ss. */
internal fun clock(t: Double): String { val s = max(0, t.toInt()); return "%d:%02d".format(s / 60, s % 60) }

/** The title, status and score chips for [s], seen by rider [lid]. [champ] is the championship it's part of, if any. */
internal fun hudScores(s: SceneState, lid: String?, champ: Championship?): HudFrame {
    val order = s.standings()
    val me = s.cycles.firstOrNull { it.id == lid }
    val place = order.indexOfFirst { it.id == lid } + 1
    fun chip(c: Cycle, name: String, value: String, alive: Boolean = c.alive) = Chip(name, wakeColour(c), value, alive, c.id == lid)
    val h = when {
        s.dm -> {
            val left = max(0.0, s.cfg.timeLimit - s.roundT)
            HudFrame(
                title = "Deathmatch · ${clock(left)}", warn = left < 10,
                status = if (me != null) "${ordinal(place)} · ${me.kills} ${if (me.kills == 1) "shatter" else "shatters"}" else clock(left),
                chips = order.map { chip(it, it.name.take(10), "${it.kills}") },
            )
        }
        s.race -> HudFrame(
            title = if (me != null) "Lap ${(me.lap + 1).coerceIn(1, s.laps)}/${s.laps} · ${ordinal(place)}" else "",
            status = clock(s.roundT),
            chips = order.mapIndexed { i, c -> chip(c, "${i + 1}. ${c.name.take(9)}", "", alive = true) },
        )
        else -> {
            val alive = s.cycles.count { it.alive }; val closing = s.shrink < 1
            HudFrame(
                title = "Round ${s.round}", warn = closing,
                status = if (closing) "Deck collapsing · $alive left" else "$alive riders left · ${clock(s.roundT)}",
                chips = order.map { chip(it, it.name.take(10), "${it.roundWins}") },
            )
        }
    }
    val event = champ?.let { "Event ${it.index + 1}/${it.events.size} · " } ?: ""
    if (!s.cfg.teams) return h.copy(title = event + h.title)
    // team matches: the running score leads the title
    val score = Teams.scores(order, s.dm, s.race).toMap()
    val side = if (me != null && me.team != 0) "  (you: ${Teams.name(me.team)})" else ""
    return h.copy(title = "RED ${score[1]} · BLUE ${score[2]}$side · $event${h.title}")
}

/** Draws up minimaps. It keeps the parts that don't move between calls. */
internal class MiniMaps {
    /** The minimap's fixed parts (outline, obstacles, scale), kept until the map or the arena's size changes. */
    private class MapBase(val key: String, val outline: FloatArray, val shapes: FloatArray, val ox: Double, val oz: Double, val k: Double)
    private var mapBase: MapBase? = null
    /** Scratch space for the minimap's wake lines (grown as needed). */
    private var wakeTmp = FloatArray(256)

    private fun mapBase(s: SceneState): MapBase {
        val a = s.arena; val tr = s.track
        val key = (a?.id ?: tr?.def?.id ?: "") + "|" + s.shrink
        mapBase?.let { if (it.key == key) return it }
        val b = if (a != null) {
            val r = a.radius * 1.08; val k = 0.5 / r; val sh = s.shrink
            val outline = FloatArray(a.boundary.size * 2) { i -> val p = a.boundary[i / 2]; ((if (i % 2 == 0) p.x * sh else p.z * sh) * k + 0.5).toFloat() }
            MapBase(key, outline, a.mapShapes(k), 0.0, 0.0, k)
        } else {
            val t = tr!!
            var minx = 1e9; var maxx = -1e9
            var minz = 1e9; var maxz = -1e9
            for (q in t.s) {
                minx = min(minx, q.x); maxx = max(maxx, q.x)
                minz = min(minz, q.z); maxz = max(maxz, q.z)
            }
            val ox = (minx + maxx) / 2; val oz = (minz + maxz) / 2; val k = 0.78 / max(maxx - minx, maxz - minz)
            MapBase(key, FloatArray(t.n * 2) { i -> val q = t.s[i / 2]; ((if (i % 2 == 0) q.x - ox else q.z - oz) * k + 0.5).toFloat() }, FloatArray(0), ox, oz, k)
        }
        mapBase = b
        return b
    }

    /** The minimap of [s] now, seen by rider [lid], in unit-square coordinates. */
    fun of(s: SceneState, lid: String?): MiniMap {
        val b = mapBase(s); val tr = s.track
        val ox = b.ox; val oz = b.oz; val k = b.k
        fun mx(x: Double) = ((x - ox) * k + 0.5).toFloat()
        fun my(z: Double) = ((z - oz) * k + 0.5).toFloat()
        val wakes = s.cycles.map { c ->
            // at most about 90 points a wake, written straight into floats
            val step = max(1, (c.segs.size + 89) / 90)
            val need = (c.segs.size / step + 2) * 2
            if (wakeTmp.size < need) wakeTmp = FloatArray(need * 2)
            var n = 0; var i = 0
            for (sg in c.segs) { if (i++ % step != 0 || sg.dead) continue; wakeTmp[n++] = mx(sg.bx); wakeTmp[n++] = my(sg.bz) }
            if (c.alive && c.emitting && n > 0) { wakeTmp[n++] = mx(c.x); wakeTmp[n++] = my(c.z) }
            wakeColour(c) to wakeTmp.copyOf(n)
        }
        val alive = s.cycles.count { it.alive }
        val riders = FloatArray(alive * 4); val rc = IntArray(alive); var ri = 0
        for (c in s.cycles) if (c.alive) {
            riders[ri * 4] = mx(c.x); riders[ri * 4 + 1] = my(c.z); riders[ri * 4 + 2] = c.h.toFloat()
            riders[ri * 4 + 3] = if (c.id == lid) 1f else 0f; rc[ri++] = wakeColour(c)
        }
        val live = s.pickups.count { it.gone <= 0 }
        val pk = FloatArray(live * 2); val pc = IntArray(live); var pi = 0
        for (p in s.pickups) if (p.gone <= 0) { pk[pi * 2] = mx(p.x); pk[pi * 2 + 1] = my(p.z); pc[pi++] = pickupColour(p.type) }
        return MiniMap(b.outline, tr != null, ((tr?.hw ?: 0.0) * 2 * k).toFloat(), b.shapes, wakes, riders, rc, pk, pc, s.shrink < 1)
    }
}
