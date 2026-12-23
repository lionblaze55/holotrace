/*
 * The match screen over the game view: the HUD, the pause menu and the results.
 *
 * The HUD reads the engine's latest HudFrame once per display frame. Most of it changes a few
 * times a second at most; Compose only redraws the parts whose values changed.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.match.Teams
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.game.HudFrame
import io.github.lionblaze55.holotrace.game.MiniMap
import io.github.lionblaze55.holotrace.platform.clockMs
import io.github.lionblaze55.holotrace.session.Kind
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PlayScreen(app: AppModel) {
    val s = app.session ?: return
    // the latest HUD frame, polled once per display frame
    var hud by remember { mutableStateOf(HudFrame()) }
    LaunchedEffect(Unit) { while (true) { withFrameMillis { hud = app.engine.hud } } }
    LaunchedEffect(s.ended) { s.ended?.let { app.say(it, 4000); app.endSession(); app.go(Screen.MULTI) } }
    Box(Modifier.fillMaxSize()) {
        if (s.results == null) Hud(hud, keyboard = !app.platform.touch)
        hud.flash?.let { (c, k, t0) -> Flash(c, k, t0) }
        if (app.paused && s.results == null) PauseMenu(app)
        s.results?.let { ResultsPanel(app) }
    }
}

/** A brief colour wash over the screen (getting hit, shattering someone). */
@Composable
private fun Flash(c: Int, k: Float, t0: Long) {
    var a by remember(t0) { mutableStateOf(k) }
    LaunchedEffect(t0) { while (a > 0f) { withFrameMillis { a = (k * (1f - (clockMs() - t0) / 500f)).coerceAtLeast(0f) } } }
    if (a > 0f) Box(Modifier.fillMaxSize().background(Color(c).copy(alpha = a)))
}

private val glow = Shadow(Color(0xB3FF7A1A), Offset(0f, 0f), 14f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hud(h: HudFrame, keyboard: Boolean) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 14.dp, vertical = 10.dp)) {
        // top left: what's going on, the scores, the status line
        Column(Modifier.align(Alignment.TopStart).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                h.title.uppercase(), style = Holo.heading.copy(fontSize = 22.sp, fontWeight = FontWeight.Black, shadow = glow),
                modifier = Modifier.drawBehind { drawRect(Holo.cyan, size = Size(3.dp.toPx(), size.height)) }.padding(start = 10.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (c in h.chips) Row(Modifier.graphicsLayer { alpha = if (c.alive) 1f else 0.5f }
                    .background(Color(0xB3030914)).drawBehind { if (c.me) drawRect(Holo.cyan, style = Stroke(1.dp.toPx())) }
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dot(Color(c.color)); Text("${c.name} ${c.value}".trim(), style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold))
                }
            }
            Text(h.status, style = Holo.body.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (h.warn) Holo.bad else Holo.dim))
        }
        // top right: minimap and kill feed
        Column(Modifier.align(Alignment.TopEnd), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            h.map?.let { MiniMapView(it) }
            for (f in h.feed) Text(buildAnnotatedString { append(f.text); f.bold?.let { withStyle(SpanStyle(fontWeight = FontWeight.Black)) { append(" $it") } } },
                style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), modifier = Modifier.background(Color(0xB3030914))
                    .drawBehind { drawRect(Color(f.color), size = Size(2.dp.toPx(), size.height)) }.padding(horizontal = 10.dp, vertical = 3.dp))
            h.fps?.let { Text(it, style = Holo.hint.copy(fontSize = 11.sp)) }
        }
        // centre message
        h.center?.let { c ->
            val pop = remember(c.id) { Animatable(1.4f) }
            LaunchedEffect(c.id) { pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
            Column(Modifier.align(Alignment.Center).offset(y = (-60).dp).scale(pop.value), horizontalAlignment = Alignment.CenterHorizontally) {
                c.small?.let { Text(it.uppercase(), style = Holo.label.copy(fontSize = 16.sp, letterSpacing = 6.sp)) }
                if (c.big.isNotEmpty()) Text(
                    c.big.uppercase(),
                    style = Holo.heading.copy(
                        fontSize = 64.sp, fontWeight = FontWeight.Black, letterSpacing = 6.sp,
                        shadow = Shadow(Color(0xE6FF7A1A), Offset.Zero, 34f),
                    ),
                    textAlign = TextAlign.Center,
                )
            }
        }
        // bottom right, when there are no on-screen buttons to show it: the held item
        if (keyboard) h.item?.let { Text(it.uppercase(), style = Holo.heading.copy(fontSize = 18.sp, fontWeight = FontWeight.Black, color = Color(h.itemColor)),
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0xB3030914))
                .drawBehind { drawRect(Color(h.itemColor), size = Size(3.dp.toPx(), size.height)) }
                .padding(horizontal = 14.dp, vertical = 6.dp)) }
        // bottom centre: speed and boost charge
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${h.speed}", style = Holo.heading.copy(fontSize = 34.sp, fontWeight = FontWeight.Black, shadow = glow))
                Text("KM/H", style = Holo.hint.copy(fontSize = 11.sp, letterSpacing = 2.sp), modifier = Modifier.padding(bottom = 6.dp))
                Box(Modifier.padding(bottom = 10.dp).width(180.dp).height(8.dp).background(Color(0x22FFFFFF))) {
                    Box(Modifier.fillMaxWidth(h.charge).height(8.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Holo.cyan, Holo.orange))))
                }
            }
        }
    }
    // name tags over other riders
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        val kx = with(d) { maxWidth.toPx() } / h.bufW; val ky = with(d) { maxHeight.toPx() } / h.bufH
        for (t in h.tags) {
            Text("${t.emblem} ${t.name}", style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = rgb(t.color)),
                modifier = Modifier.offset { IntOffset((t.x * kx).roundToInt() - 40.dp.roundToPx(), (t.y * ky).roundToInt() - 14.dp.roundToPx()) }
                    .background(Color(0x8C030914), CircleShape).padding(horizontal = 10.dp, vertical = 2.dp))
        }
    }
}

/** The round minimap: the deck or track, everyone's wakes, pickups and riders. */
@Composable
private fun MiniMapView(m: MiniMap) {
    Canvas(Modifier.size(130.dp).clip(CircleShape).background(Color(0x99030914))) {
        val w = size.width
        fun p(x: Float, y: Float) = Offset(x * w, y * w)
        val outline = Path().apply {
            for (i in 0 until m.outline.size / 2) {
                val o = p(m.outline[i * 2], m.outline[i * 2 + 1]); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y)
            }
            close()
        }
        if (m.isTrack) drawPath(outline, Color(0x73FFB35C), style = Stroke(maxOf(4f, m.roadWidth * w), cap = StrokeCap.Round, join = StrokeJoin.Round))
        else {
            drawPath(outline, Color(0xB3081830)); drawPath(outline, if (m.shrinking) Color(0xFFFF5A6A) else Color(0xCCFFB35C), style = Stroke(3f))
            for (i in 0 until m.shapes.size / 5) {
                val k = m.shapes[i * 5].toInt(); val c = p(m.shapes[i * 5 + 1], m.shapes[i * 5 + 2]); val sw = m.shapes[i * 5 + 3] * w; val sh = m.shapes[i * 5 + 4] * w
                val col = when (k) { 2 -> Color(0x47FF7A1A); 3, 1 -> Color(0x3331D8FF); else -> Color(0x80FFBE8C) }
                when (k) {
                    1, 5 -> drawCircle(col, sw / 2, c)
                    6 -> drawPath(
                        Path().apply {
                            moveTo(c.x - sw / 2, c.y); lineTo(c.x, c.y - sh / 2); lineTo(c.x + sw / 2, c.y)
                            lineTo(c.x, c.y + sh / 2); close()
                        },
                        Color(0x3331D8FF),
                    )
                    // a ring: outer and inner diameters
                    7 -> drawCircle(Color(0x3331D8FF), (sw + sh) / 4, c, style = Stroke((sw - sh) / 2))
                    // a bridge: lighter, with its edges drawn, so you can see it passes over things
                    8 -> {
                        drawRect(Color(0x4D7FD4FF), Offset(c.x - sw / 2, c.y - sh / 2), Size(sw, sh))
                        drawRect(Color(0x997FD4FF), Offset(c.x - sw / 2, c.y - sh / 2), Size(sw, sh), style = Stroke(1.5f))
                    }
                    else -> drawRect(col, Offset(c.x - sw / 2, c.y - sh / 2), Size(sw, sh))
                }
            }
        }
        for ((col, pts) in m.wakes) {
            if (pts.size < 4) continue
            val path = Path().apply { moveTo(pts[0] * w, pts[1] * w); for (i in 1 until pts.size / 2) lineTo(pts[i * 2] * w, pts[i * 2 + 1] * w) }
            drawPath(path, Color(col), style = Stroke(2f))
        }
        for (i in 0 until m.pickups.size / 2) drawRect(Color(m.pickupColors[i]), Offset(m.pickups[i * 2] * w - 3, m.pickups[i * 2 + 1] * w - 3), Size(6f, 6f))
        for (i in 0 until m.riders.size / 4) {
            val c = p(m.riders[i * 4], m.riders[i * 4 + 1]); val me = m.riders[i * 4 + 3] > 0.5f; val col = Color(m.riderColors[i])
            drawCircle(col, if (me) 7f else 5f, c)
            if (me) {
                drawCircle(Color.White, 7f, c, style = Stroke(2f)); val hdg = m.riders[i * 4 + 2]
                drawLine(Color.White, c, Offset(c.x + cos(hdg) * 14, c.y + sin(hdg) * 14), 2f)
            }
        }
    }
}

@Composable
private fun PauseMenu(app: AppModel) {
    val s = app.session ?: return
    Box(Modifier.fillMaxSize().background(Color(0xB301050C)), contentAlignment = Alignment.Center) {
        Panel(Modifier.width(360.dp).focusArea(dialog = true)) {
            Text(if (s.kind == Kind.OFFLINE) "PAUSED" else "MENU", style = Holo.heading.copy(fontSize = 22.sp))
            if (s.kind != Kind.OFFLINE) Text("The match keeps running.", style = Holo.hint)
            HoloButton("Resume", Modifier.fillMaxWidth(), primary = true) { app.setPause(false) }
            if (app.platform.touch) {
                Choice("Steering", listOf("stick" to "Stick", "drag" to "Wheel", "tilt" to "Tilt"), app.save.settings.control) { v ->
                    app.setSettings { it.copy(control = v) }; if (v == "tilt") app.controls.calibrateTilt()
                }
                if (app.save.settings.control == "tilt") HoloButton("Re-centre tilt", Modifier.fillMaxWidth()) { app.controls.calibrateTilt(); app.say("Tilt centred") }
            }
            if (s.kind == Kind.HOST) HoloButton("End match, back to lobby", Modifier.fillMaxWidth()) { app.paused = false; s.backToLobby(); app.go(Screen.LOBBY) }
            HoloButton(if (s.kind == Kind.OFFLINE) "Quit to menu" else "Leave room", Modifier.fillMaxWidth()) {
                val camp = s.campaign != null; val k = s.kind
                app.endSession(); app.go(if (k == Kind.OFFLINE) (if (camp) Screen.CAMPAIGN else Screen.MAIN) else Screen.MULTI)
            }
        }
    }
}

@Composable
private fun ResultsPanel(app: AppModel) {
    val s = app.session ?: return
    val r = s.results ?: return
    val mine = r.rows.firstOrNull { it.id == s.myId }
    val camp = s.campaign
    val champ = r.champ
    val title = when {
        camp != null -> if (s.reward?.eventCleared == true) "EVENT CLEARED" else "EVENT FAILED"
        champ != null && champ.index >= champ.events.size - 1 -> if (champ.points.maxByOrNull { it.value.pts }?.key == s.myId) "CHAMPION" else "CHAMPIONSHIP OVER"
        r.teamScores != null -> when (r.winningTeam) { 0 -> "DRAW"; mine?.team -> "VICTORY"; else -> "DEFEAT" }
        mine?.place == 1 -> "VICTORY"
        else -> "RESULTS"
    }
    LaunchedEffect(r) {
        if (s.reward?.eventCleared == true || (if (r.teamScores != null) r.winningTeam == mine?.team else mine?.place == 1)) app.audio.synth.sfx.win()
            else app.audio.synth.sfx.lose()
    }
    Box(Modifier.fillMaxSize().background(Color(0x9901050C)).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Panel(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()).focusArea(dialog = true, grab = false)) {
            Text(title, style = Holo.heading.copy(fontSize = 40.sp, fontWeight = FontWeight.Black), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            camp?.let { (e, mode, _) -> Text(goalText(mode, e), style = Holo.hint, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
            r.teamScores?.let { ts ->
                val byTeam = ts.toMap()
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = rgb(Teams.rgb(1)))) { append("RED ${byTeam[1] ?: 0}") }
                    append("  ·  ")
                    withStyle(SpanStyle(color = rgb(Teams.rgb(2)))) { append("BLUE ${byTeam[2] ?: 0}") }
                }, style = Holo.heading.copy(fontSize = 22.sp), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
            val (h1, h2) = when { r.dm -> "Shatters" to "Deaths"; !r.race -> "Rounds" to "Shatters"; else -> "Time" to "Shatters" }
            @Composable fun RowOf(a: String, b: String, c: String, d: String, me: Boolean, col: Color?, hdr: Boolean = false) =
                Row(Modifier.fillMaxWidth()
                    .background(if (hdr) Color.Transparent else if (me) Color(0x3331D8FF) else Holo.panel2)
                    .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(a, style = Holo.body.copy(fontWeight = FontWeight.Bold, color = if (hdr) Holo.dim else Holo.text), modifier = Modifier.width(40.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (col != null) Dot(col)
                        Text(b, style = Holo.body.copy(fontWeight = FontWeight.Bold, color = if (hdr) Holo.dim else Holo.text))
                    }
                    Text(c, style = Holo.body.copy(fontWeight = FontWeight.Bold, color = if (hdr) Holo.dim else Holo.text), modifier = Modifier.width(80.dp))
                    Text(d, style = Holo.body.copy(fontWeight = FontWeight.Bold, color = if (hdr) Holo.dim else Holo.text), modifier = Modifier.width(70.dp))
                }
            RowOf("#", "Rider", h1, h2, false, null, hdr = true)
            for (x in r.rows) RowOf(
                x.place.toString(), x.name,
                when {
                    r.dm -> "${x.kills}"
                    !r.race -> "${x.wins}"
                    x.time != null -> Engine.fmt(x.time!!) + "." + ((x.time!! % 1) * 10).toInt(); else -> "DNF"
                },
                if (r.dm) "${x.deaths}" else "${x.kills}", x.id == s.myId, rgb(Paints.rgb(x.trail)),
            )
            if (champ != null) {
                Text("CHAMPIONSHIP · AFTER EVENT ${champ.index + 1} OF ${champ.events.size}", style = Holo.label, modifier = Modifier.padding(top = 8.dp))
                champ.points.entries.sortedByDescending { it.value.pts }.forEachIndexed {
                    i, (id, e) -> RowOf("${i + 1}", e.name, "${e.pts} pts", "", id == s.myId, rgb(Paints.rgb(e.trail)))
                }
            }
            s.reward?.let { rw ->
                rw.message?.let {
                    Text(
                        it, style = Holo.body.copy(color = Holo.good, fontWeight = FontWeight.ExtraBold), modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
                // the story moves on the first time an event is cleared
                if (camp != null && rw.firstClear) io.github.lionblaze55.holotrace.core.data.Story.AFTER[camp.first.id]?.let { Dialogue(it, app.save.name) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                when {
                    s.kind == Kind.OFFLINE && camp != null -> {
                        HoloButton("Campaign") { app.campaignMode = camp.second; app.endSession(); app.go(Screen.CAMPAIGN) }
                        HoloButton(if (s.reward?.eventCleared == true) "Ride again" else "Retry", primary = true) { s.again(); app.startPlay() }
                    }
                    s.kind != Kind.CLIENT -> if (champ != null && champ.index < champ.events.size - 1) {
                        HoloButton("End championship") { s.endChampionship(); app.go(Screen.LOBBY) }
                        HoloButton("Next event", primary = true) { s.nextEvent(); app.startPlay() }
                    } else {
                        HoloButton(if (s.kind == Kind.OFFLINE) "Menu" else "Leave") {
                            val k = s.kind; app.endSession(); app.go(if (k == Kind.OFFLINE) Screen.MAIN else Screen.MULTI)
                        }
                        HoloButton(if (s.kind == Kind.OFFLINE) "Play again" else "Back to lobby", primary = true) { s.backToLobby(); app.go(Screen.LOBBY) }
                    }
                    else -> { HoloButton("Leave room") { app.endSession(); app.go(Screen.MULTI) }; Text("Waiting for the host…", style = Holo.hint) }
                }
            }
        }
    }
}

