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
import androidx.compose.ui.graphics.Brush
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
import io.github.lionblaze55.holotrace.core.data.Story
import io.github.lionblaze55.holotrace.core.match.Championship
import io.github.lionblaze55.holotrace.core.match.Results
import io.github.lionblaze55.holotrace.core.match.Teams
import io.github.lionblaze55.holotrace.game.Center
import io.github.lionblaze55.holotrace.game.FeedLine
import io.github.lionblaze55.holotrace.game.HudFrame
import io.github.lionblaze55.holotrace.game.MiniMap
import io.github.lionblaze55.holotrace.game.clock
import io.github.lionblaze55.holotrace.platform.clockMs
import io.github.lionblaze55.holotrace.session.Kind
import io.github.lionblaze55.holotrace.session.Session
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
        if (s.results == null) Hud(hud, keyboard = !app.platform.touch, buttonsRight = app.platform.touch && !app.save.settings.mirror)
        if (!app.paused) hud.lesson?.let { LessonPanel(app, it) }
        hud.flash?.let { (c, k, t0) -> Flash(c, k, t0) }
        if (app.paused && !s.over) PauseMenu(app, training = hud.lesson != null)
        if (s.trained) TrainedPanel(app)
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

/** Everything drawn over the match. [keyboard] is true when there are no on-screen buttons. */
@Composable
private fun Hud(h: HudFrame, keyboard: Boolean, buttonsRight: Boolean) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 14.dp, vertical = 10.dp)) {
        // the feed goes on whichever side the on-screen buttons aren't
        @Composable fun feed() { for (line in h.feed) FeedLineView(line) }
        Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Scores(h)
            if (buttonsRight) feed()
        }
        Column(Modifier.align(Alignment.TopEnd), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            h.map?.let { MiniMapView(it) }
            if (!buttonsRight) feed()
            h.fps?.let { Text(it, style = Holo.hint.copy(fontSize = 11.sp)) }
        }
        h.center?.let { CentreMessage(it, Modifier.align(Alignment.Center)) }
        // on-screen buttons show the held item themselves
        if (keyboard) h.item?.let { HeldItem(it, Color(h.itemColor), Modifier.align(Alignment.BottomEnd)) }
        SpeedAndBoost(h, Modifier.align(Alignment.BottomCenter))
    }
    NameTags(h)
}

/** Top left: what's going on, the scores and the status line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Scores(h: HudFrame) {
    Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
}

/** A line of the kill feed. */
@Composable
private fun FeedLineView(f: FeedLine) = Text(
    buildAnnotatedString {
        append(f.text)
        f.bold?.let { withStyle(SpanStyle(fontWeight = FontWeight.Black)) { append(" $it") } }
    },
    style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
    modifier = Modifier.background(Color(0xB3030914))
        .drawBehind { drawRect(Color(f.color), size = Size(2.dp.toPx(), size.height)) }.padding(horizontal = 10.dp, vertical = 3.dp),
)

/** The big message in the middle, which pops in. */
@Composable
private fun CentreMessage(c: Center, modifier: Modifier) {
    val pop = remember(c.id) { Animatable(1.4f) }
    LaunchedEffect(c.id) { pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
    Column(modifier.offset(y = (-60).dp).scale(pop.value), horizontalAlignment = Alignment.CenterHorizontally) {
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

@Composable
private fun HeldItem(name: String, colour: Color, modifier: Modifier) = Text(
    name.uppercase(),
    style = Holo.heading.copy(fontSize = 18.sp, fontWeight = FontWeight.Black, color = colour),
    modifier = modifier.background(Color(0xB3030914))
        .drawBehind { drawRect(colour, size = Size(3.dp.toPx(), size.height)) }.padding(horizontal = 14.dp, vertical = 6.dp),
)

/** Bottom centre: speed and boost charge. */
@Composable
private fun SpeedAndBoost(h: HudFrame, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${h.speed}", style = Holo.heading.copy(fontSize = 34.sp, fontWeight = FontWeight.Black, shadow = glow))
        Text("KM/H", style = Holo.hint.copy(fontSize = 11.sp, letterSpacing = 2.sp), modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.padding(bottom = 10.dp).width(180.dp).height(8.dp).background(Color(0x22FFFFFF))) {
            Box(Modifier.fillMaxWidth(h.charge).height(8.dp).background(Brush.horizontalGradient(listOf(Holo.cyan, Holo.orange))))
        }
    }
}

/** Names over the other riders. */
@Composable
private fun NameTags(h: HudFrame) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        val kx = with(d) { maxWidth.toPx() } / h.bufW; val ky = with(d) { maxHeight.toPx() } / h.bufH
        for (t in h.tags) {
            Text(emblemText(t.emblem, t.name), style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = rgb(t.color)),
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
                val k = m.shapes[i * 5].toInt(); val c = p(m.shapes[i * 5 + 1], m.shapes[i * 5 + 2])
                val sw = m.shapes[i * 5 + 3] * w; val sh = m.shapes[i * 5 + 4] * w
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
private fun PauseMenu(app: AppModel, training: Boolean) {
    val s = app.session ?: return
    Box(Modifier.fillMaxSize().background(Color(0xB301050C)), contentAlignment = Alignment.Center) {
        Panel(Modifier.width(360.dp).focusArea(dialog = true)) {
            Text(if (s.kind == Kind.OFFLINE) "PAUSED" else "MENU", style = Holo.heading.copy(fontSize = 22.sp))
            if (s.kind != Kind.OFFLINE) Text("The match keeps running.", style = Holo.hint)
            HoloButton("Resume", Modifier.fillMaxWidth(), primary = true) { app.setPause(false) }
            if (training) HoloButton("Skip this lesson", Modifier.fillMaxWidth()) { app.engine.post { skipLesson() }; app.setPause(false) }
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
    LaunchedEffect(r) {
        val won = if (r.teamScores != null) r.winningTeam == mine?.team else mine?.place == 1
        if (won || s.reward?.eventCleared == true) app.audio.synth.sfx.win() else app.audio.synth.sfx.lose()
    }
    val centred = Modifier.fillMaxWidth()
    Box(Modifier.fillMaxSize().background(Color(0x9901050C)).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        Panel(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(16.dp).focusArea(dialog = true, grab = false)) {
            // the buttons stay in reach on a phone: only what's above them scrolls
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(resultsTitle(s, r), style = Holo.heading.copy(fontSize = 40.sp, fontWeight = FontWeight.Black), modifier = centred, textAlign = TextAlign.Center)
                s.campaign?.let { (e, mode, _) -> Text(goalText(mode, e), style = Holo.hint, modifier = centred, textAlign = TextAlign.Center) }
                r.teamScores?.let { TeamScores(it.toMap()) }
                Standings(r, s.myId)
                r.champ?.let { ChampionshipStandings(it, s.myId) }
                s.reward?.let { reward ->
                    reward.message?.let {
                        Text(it, style = Holo.body.copy(color = Holo.good, fontWeight = FontWeight.ExtraBold), modifier = centred, textAlign = TextAlign.Center)
                    }
                    // the story moves on the first time an event is cleared
                    val event = s.campaign?.first
                    if (event != null && reward.firstClear) Story.AFTER[event.id]?.let { Dialogue(it, app.save.name) }
                }
            }
            ResultsButtons(app, s)
        }
    }
}

private fun resultsTitle(s: Session, r: Results): String {
    val mine = r.rows.firstOrNull { it.id == s.myId }
    val champ = r.champ
    return when {
        s.campaign != null -> if (s.reward?.eventCleared == true) "EVENT CLEARED" else "EVENT FAILED"
        champ != null && champ.done -> if (champ.points.maxByOrNull { it.value.pts }?.key == s.myId) "CHAMPION" else "CHAMPIONSHIP OVER"
        r.teamScores != null -> when (r.winningTeam) { 0 -> "DRAW"; mine?.team -> "VICTORY"; else -> "DEFEAT" }
        mine?.place == 1 -> "VICTORY"
        else -> "RESULTS"
    }
}

@Composable
private fun TeamScores(byTeam: Map<Int, Int>) {
    Text(buildAnnotatedString {
        withStyle(SpanStyle(color = rgb(Teams.rgb(1)))) { append("RED ${byTeam[1] ?: 0}") }
        append("  ·  ")
        withStyle(SpanStyle(color = rgb(Teams.rgb(2)))) { append("BLUE ${byTeam[2] ?: 0}") }
    }, style = Holo.heading.copy(fontSize = 22.sp), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

/** The table of riders, best first. */
@Composable
private fun Standings(r: Results, myId: String) {
    val (score, other) = when { r.dm -> "Shatters" to "Deaths"; !r.race -> "Rounds" to "Shatters"; else -> "Time" to "Shatters" }
    TableRow("#", "Rider", score, other, Holo.dim, Color.Transparent)
    for (x in r.rows) {
        val time = x.time
        val main = when {
            r.dm -> "${x.kills}"
            !r.race -> "${x.wins}"
            time != null -> clock(time) + "." + ((time % 1) * 10).toInt()
            else -> "DNF"
        }
        RiderRow(x.place, x.name, main, if (r.dm) "${x.deaths}" else "${x.kills}", x.trail, me = x.id == myId, award = x.award)
    }
}

@Composable
private fun ChampionshipStandings(champ: Championship, myId: String) {
    Text("CHAMPIONSHIP · AFTER EVENT ${champ.index + 1} OF ${champ.events.size}", style = Holo.label, modifier = Modifier.padding(top = 8.dp))
    champ.points.entries.sortedByDescending { it.value.pts }.forEachIndexed { i, (id, e) ->
        RiderRow(i + 1, e.name, "${e.pts} pts", "", e.trail, me = id == myId)
    }
}

@Composable
private fun RiderRow(place: Int, name: String, main: String, other: String, trail: String, me: Boolean, award: String? = null) =
    TableRow("$place", name, main, other, Holo.text, if (me) Color(0x3331D8FF) else Holo.panel2, dot = rgb(Paints.rgb(trail)), award = award)

@Composable
private fun TableRow(place: String, name: String, main: String, other: String, colour: Color, background: Color, dot: Color? = null, award: String? = null) {
    val style = Holo.body.copy(fontWeight = FontWeight.Bold, color = colour)
    Row(Modifier.fillMaxWidth().background(background).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(place, style = style, modifier = Modifier.width(40.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (dot != null) Dot(dot)
            Text(name, style = style)
            if (award != null) Text(award, style = Holo.hint.copy(color = Holo.orange))
        }
        Text(main, style = style, modifier = Modifier.width(80.dp))
        Text(other, style = style, modifier = Modifier.width(70.dp))
    }
}

/** What to do next, which depends on how the match was started. */
@Composable
private fun ResultsButtons(app: AppModel, s: Session) {
    val camp = s.campaign
    val champ = s.results?.champ
    val offline = s.kind == Kind.OFFLINE
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        when {
            offline && camp != null -> {
                HoloButton("Campaign") { app.campaignMode = camp.second; app.endSession(); app.go(Screen.CAMPAIGN) }
                HoloButton(if (s.reward?.eventCleared == true) "Ride again" else "Retry", primary = true) { s.again(); app.startPlay() }
            }
            s.kind == Kind.CLIENT -> {
                HoloButton("Leave room") { app.endSession(); app.go(Screen.MULTI) }
                Text("Waiting for the host…", style = Holo.hint)
            }
            champ != null && !champ.done -> {
                HoloButton("End championship") { s.endChampionship(); app.go(Screen.LOBBY) }
                HoloButton("Next event", primary = true) { s.nextEvent(); app.startPlay() }
            }
            else -> {
                HoloButton(if (offline) "Menu" else "Leave") { app.endSession(); app.go(if (offline) Screen.MAIN else Screen.MULTI) }
                HoloButton("Back to lobby") { s.backToLobby(); app.go(Screen.LOBBY) }
                HoloButton("Rematch", primary = true) { s.rematch(); app.startPlay() }
            }
        }
    }
}

