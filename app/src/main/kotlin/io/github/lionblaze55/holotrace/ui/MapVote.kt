/*
 * The map vote screen: the maps on offer as cards, each with a drawing of the map from above, its
 * name and size, and who voted for it. Tap a card to vote. When the vote closes the winner lights
 * up and the match loads; on a tie a highlight bounces between the tied cards, slowing down until
 * it lands (the same spin on every phone, see core/.../match/MapVote.kt).
 *
 * The vote itself lives in the session (session/Session.kt), and MapVoteScreen.kt connects it to
 * this view. This file has no Android parts, so the desktop screenshot tool (:shots) can draw it.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.MapInfo
import io.github.lionblaze55.holotrace.core.data.MapPreview
import io.github.lionblaze55.holotrace.core.data.MapSize
import io.github.lionblaze55.holotrace.core.match.MapVote
import kotlinx.coroutines.delay
import kotlin.math.ceil

/** Where the vote screen is in its ending. */
enum class VoteStage { VOTING, SPINNING, LANDED }

/**
 * The vote screen itself, with no Android parts, so the desktop screenshot tool can draw it too.
 * @param maps each candidate's details (null if unknown), in card order.
 * @param previews each candidate drawn from above, in card order.
 * @param names the room's people by id, to list who voted for what.
 * @param poolLabel the pool the maps came from ("All maps").
 * @param leftMs time left in the vote.
 * @param stage and [lit]: how far the ending has got, and which card is lit (-1 for none).
 */
@Composable
fun MapVoteView(
    v: MapVote, maps: List<MapInfo?>, previews: List<MapPreview>, names: Map<String, String>, myId: String,
    poolLabel: String, leftMs: Long, stage: VoteStage, lit: Int, onVote: (String) -> Unit,
) {
    val counts = v.counts()
    val mine = v.votes[myId]
    val canVote = myId in v.voters && !v.over
    val frac = (leftMs / (v.seconds * 1000f)).coerceIn(0f, 1f)

    Box(Modifier.fillMaxSize().background(Color(0xF0030814)).clickable(remember { MutableInteractionSource() }, null) {}) {
        GridBackdrop()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 18.dp, vertical = 8.dp)) {
            // header: title, pool and votes in, countdown
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when (stage) { VoteStage.VOTING -> "VOTE FOR THE MAP"; VoteStage.SPINNING -> "IT'S A TIE"; VoteStage.LANDED -> "NEXT MAP" },
                        style = Holo.heading.copy(fontSize = 19.sp, color = if (stage == VoteStage.SPINNING) Holo.orange else Holo.text),
                    )
                    val pool = poolLabel.uppercase() + " · " + (if (v.race) "SKYWAYS" else "ARENAS")
                    val sub = when (stage) {
                        VoteStage.VOTING -> "$pool · ${v.cands.size} maps · ${v.votes.size} of ${v.voters.size} voted" + if (!canVote && !v.over) " · you'll ride the one they pick" else ""
                        VoteStage.SPINNING -> "Breaking the tie…"
                        VoteStage.LANDED -> (maps.getOrNull(lit)?.name ?: "") + " · loading"
                    }
                    Text(sub, style = Holo.hint)
                }
                if (stage == VoteStage.VOTING) Countdown(ceil(leftMs / 1000.0).toInt(), frac)
            }
            // the time bar
            Box(Modifier.padding(top = 6.dp, bottom = 4.dp).fillMaxWidth().height(3.dp).background(Color(0x22FFFFFF))) {
                if (stage == VoteStage.VOTING) Box(Modifier.fillMaxWidth(frac).height(3.dp).background(Brush.horizontalGradient(listOf(Holo.cyan, Holo.orange))))
            }
            // the cards: as many small columns as fit, scrolling down through the rest of the pool
            // (the tie spinner scrolls to whichever card is lit)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                val cols = (maxWidth / 150.dp).toInt().coerceIn(2, 7)
                val scroll = rememberScrollState()
                // On opening, the list starts at its end and sweeps quickly back up to the top,
                // slowing as it arrives: a glimpse of every map, and a hint that it scrolls.
                // Touching the list stops the sweep.
                LaunchedEffect(v.cands) {
                    withFrameMillis { }                                   // let the list measure first
                    if (scroll.maxValue > 0) {
                        scroll.scrollTo(scroll.maxValue)
                        scroll.animateScrollTo(0, tween((700 + scroll.maxValue / 3).coerceAtMost(1800), easing = CubicBezierEasing(0.15f, 0.7f, 0.3f, 1f)))
                    }
                }
                Column(
                    Modifier.widthIn(max = 1100.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    v.cands.indices.chunked(cols).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in row) {
                        val id = v.cands[i]
                        val m = maps.getOrNull(i)
                        MapCard(
                            index = i,
                            name = m?.name ?: id,
                            mapSize = m?.size,
                            tint = Color(0xFF000000 or (m?.tint ?: 0x31d8ff).toLong()),
                            preview = previews[i],
                            race = v.race,
                            votes = counts[id] ?: 0,
                            voters = v.votes.filterValues { it == id }.keys.map { if (it == myId) "You" else names[it] ?: "Rider" },
                            mine = mine == id,
                            lit = lit == i,
                            tieCandidate = stage == VoteStage.SPINNING && id in v.tied,
                            stage = stage,
                            enabled = canVote,
                            modifier = Modifier.weight(1f),
                        ) { onVote(id) }
                        }
                        // an odd card out keeps its column's width
                        repeat(cols - row.size) { Box(Modifier.weight(1f)) }
                    } }
                }
            }
        }
    }
}

/** A slowly drifting floor grid behind the cards, like the decks. */
@Composable
private fun GridBackdrop() {
    val t by rememberInfiniteTransition(label = "grid").animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "grid")
    Canvas(Modifier.fillMaxSize()) {
        val step = 64.dp.toPx()
        val off = t * step
        val c = Holo.cyan.copy(alpha = 0.06f)
        var x = -step + off
        while (x < size.width + step) { drawLine(c, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
        var y = -step + off
        while (y < size.height + step) { drawLine(c, Offset(0f, y), Offset(size.width, y), 1f); y += step }
        // a soft glow rising from the bottom edge
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Holo.cyan.copy(alpha = 0.07f)), startY = size.height * 0.55f, endY = size.height))
    }
}

/** The seconds left, in a ring that empties. */
@Composable
private fun Countdown(secs: Int, frac: Float) {
    val warn = secs <= 5
    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 3.dp.toPx()
            drawArc(Color(0x22FFFFFF), 0f, 360f, false, style = Stroke(w))
            drawArc(if (warn) Holo.orange else Holo.cyan, -90f, 360f * frac, false, style = Stroke(w, cap = StrokeCap.Round))
        }
        Text("$secs", style = Holo.heading.copy(fontSize = 15.sp, color = if (warn) Holo.orange else Holo.text))
    }
}

/** One map on offer. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MapCard(
    index: Int, name: String, mapSize: MapSize?, tint: Color, preview: MapPreview, race: Boolean,
    votes: Int, voters: List<String>, mine: Boolean, lit: Boolean, tieCandidate: Boolean, stage: VoteStage,
    enabled: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    // slide up and fade in, one card after another (quickly, with a big pool)
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(20L * (index % 6)); enter.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow)) }
    val landed = stage == VoteStage.LANDED
    val scale by animateFloatAsState(
        when { landed && lit -> 1.07f; landed -> 0.93f; lit -> 1.04f; mine && stage == VoteStage.VOTING -> 1.03f; else -> 1f },
        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "scale",
    )
    val fade by animateFloatAsState(
        when { landed && !lit -> 0.3f; stage == VoteStage.SPINNING && !tieCandidate -> 0.35f; else -> 1f },
        tween(350), label = "fade",
    )
    // the selection frame: cyan for your vote, orange for the spinner, white when it lands
    val frame = when { landed && lit -> Color.White; lit -> Holo.orange; mine && stage == VoteStage.VOTING -> Holo.cyan; else -> Color(0x1FFFFFFF) }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    val glow = if (lit || (mine && stage == VoteStage.VOTING)) frame.copy(alpha = if (landed) 0.55f else 0.25f + 0.25f * pulse) else Color.Transparent

    // the spinner scrolls the lit card into view
    val seen = remember { BringIntoViewRequester() }
    LaunchedEffect(lit) { if (lit) seen.bringIntoView() }

    Column(
        modifier
            .bringIntoViewRequester(seen)
            .graphicsLayer { alpha = enter.value * fade; translationY = (1f - enter.value) * 60.dp.toPx(); scaleX = scale; scaleY = scale }
            .drawBehind {
                // outer glow: a few widening, fading copies of the card's cut outline
                if (glow.alpha > 0f) for (k in 1..10) {
                    val g = k * 1.3f * density
                    val f = 1f - k / 11f
                    drawPath(cutOutline(size.width, size.height, 10f * 2.6f * density, g), glow.copy(alpha = glow.alpha * f * f), style = Stroke(1.5f * density))
                }
            }
            .background(Holo.panel, cutShape(10.dp))
            .border(if (frame.alpha > 0.5f) 2.dp else 1.dp, frame, cutShape(10.dp))
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled) { onClick() }
            .padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // the drawing, with the size in its corner
        Box(Modifier.fillMaxWidth().aspectRatio(2.1f)) {
            MapPreviewView(preview, tint, race, highlight = lit || mine, modifier = Modifier.fillMaxSize())
            if (mapSize != null) Box(Modifier.align(Alignment.TopStart).padding(4.dp)) { SizeChip(mapSize) }
        }
        Text(name.uppercase(), style = Holo.heading.copy(fontSize = 12.sp, lineHeight = 14.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        // votes: a pip per vote and who cast them
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(votes.coerceAtMost(8)) { Box(Modifier.size(8.dp, 8.dp).background(if (mine) Holo.cyan else tint, cutShape(2.dp))) }
            Text(
                if (voters.isEmpty()) "No votes" else voters.take(2).joinToString(", ") + if (voters.size > 2) " +${voters.size - 2}" else "",
                style = Holo.hint.copy(fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A small label for the map's size. */
@Composable
private fun SizeChip(size: MapSize) {
    val c = when (size) { MapSize.SMALL -> Holo.good; MapSize.MEDIUM -> Holo.cyan; MapSize.LARGE -> Holo.orange }
    Text(
        size.label.uppercase(),
        style = Holo.label.copy(fontSize = 8.sp, letterSpacing = 1.2.sp, color = c),
        modifier = Modifier.background(Color(0xD9020A16), cutShape(3.dp)).border(1.dp, c.copy(alpha = 0.6f), cutShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * The map from above: the deck (or road) in its light colour on a dark floor, with its grid,
 * raised decks, walls and pads, and a scan line sweeping over it like a hologram.
 */
@Composable
fun MapPreviewView(p: MapPreview, tint: Color, race: Boolean, highlight: Boolean, modifier: Modifier = Modifier) {
    val scan by rememberInfiniteTransition(label = "scan").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "scan")
    Canvas(modifier.clipToBounds().background(Color(0xFF020A16))) {
        val side = minOf(size.width, size.height)
        val ox = (size.width - side) / 2; val oy = (size.height - side) / 2
        fun px(v: Float) = ox + v * side
        fun py(v: Float) = oy + v * side
        val line = tint.copy(alpha = if (highlight) 1f else 0.85f)

        if (race) drawRoad(p, side, ::px, ::py, line) else drawDeck(p, side, ::px, ::py, line)

        // pads: rings for launch pads and jumps, filled chevrons for boosts
        for (i in 0 until p.pads.size / 4) {
            val x = px(p.pads[i * 4]); val y = py(p.pads[i * 4 + 1]); val r = maxOf(2.5f, p.pads[i * 4 + 2] * side)
            if (p.pads[i * 4 + 3] == 1f) drawCircle(Holo.cyan, r * 0.8f, Offset(x, y))
            else { drawCircle(Holo.orange, r, Offset(x, y), style = Stroke(1.5f)); drawCircle(Holo.orange.copy(alpha = 0.35f), r * 0.55f, Offset(x, y)) }
        }
        // the scan line: a thin bright line with a faint trail above it
        val y = size.height * scan
        val trail = 14.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, tint.copy(alpha = 0.10f)), startY = y - trail, endY = y), Offset(0f, y - trail), Size(size.width, trail))
        drawLine(tint.copy(alpha = 0.45f), Offset(0f, y), Offset(size.width, y), 1f)
    }
}

/** An arena: its floor with a grid, the edge, decks, ramps, walls and pillars. */
private fun DrawScope.drawDeck(p: MapPreview, side: Float, px: (Float) -> Float, py: (Float) -> Float, line: Color) {
    val edge = Path().apply {
        for (i in 0 until p.outline.size / 2) { val x = px(p.outline[i * 2]); val y = py(p.outline[i * 2 + 1]); if (i == 0) moveTo(x, y) else lineTo(x, y) }
        close()
    }
    drawPath(edge, Color(0xFF071A30))
    // the grid, clipped to the deck by drawing it only inside the edge's bounds and masking with the path
    val b = edge.getBounds()
    val step = p.grid * side
    if (step > 3f) {
        clipPath(edge) {
            var x = px(0.5f) - step * ceil((px(0.5f) - b.left) / step)
            while (x < b.right) { drawLine(line.copy(alpha = 0.16f), Offset(x, b.top), Offset(x, b.bottom), 1f); x += step }
            var y = py(0.5f) - step * ceil((py(0.5f) - b.top) / step)
            while (y < b.bottom) { drawLine(line.copy(alpha = 0.16f), Offset(b.left, y), Offset(b.right, y), 1f); y += step }
        }
    }
    // raised decks and ramps, then walls and pillars
    for (i in 0 until p.shapes.size / 5) {
        val kind = p.shapes[i * 5].toInt()
        val cx = px(p.shapes[i * 5 + 1]); val cy = py(p.shapes[i * 5 + 2])
        val w = p.shapes[i * 5 + 3] * side; val h = p.shapes[i * 5 + 4] * side
        val tl = Offset(cx - w / 2, cy - h / 2)
        when (kind) {
            1 -> { drawCircle(Color(0xFF0E2A48), w / 2, Offset(cx, cy)); drawCircle(line.copy(alpha = 0.7f), w / 2, Offset(cx, cy), style = Stroke(1.2f)) }
            2 -> drawRect(Brush.linearGradient(listOf(Color(0xFF0B2240), Color(0xFF14365C)), tl, Offset(tl.x + w, tl.y + h)), tl, Size(w, h))
            3 -> { drawRect(Color(0xFF0E2A48), tl, Size(w, h)); drawRect(line.copy(alpha = 0.7f), tl, Size(w, h), style = Stroke(1.2f)) }
            4 -> drawRect(Color(0xFFBFE9FF), tl, Size(maxOf(w, 1.5f), maxOf(h, 1.5f)))
            6 -> {
                val dm = Path().apply { moveTo(cx - w / 2, cy); lineTo(cx, cy - h / 2); lineTo(cx + w / 2, cy); lineTo(cx, cy + h / 2); close() }
                drawPath(dm, Color(0xFF0E2A48)); drawPath(dm, line.copy(alpha = 0.7f), style = Stroke(1.2f))
            }
            5 -> drawCircle(Color(0xFFBFE9FF), maxOf(w / 2, 1.5f), Offset(cx, cy))
            7 -> { drawCircle(Color(0xFF0E2A48), (w + h) / 4, Offset(cx, cy), style = Stroke((w - h) / 2)); drawCircle(line.copy(alpha = 0.7f), w / 2, Offset(cx, cy), style = Stroke(1.2f)); drawCircle(line.copy(alpha = 0.7f), h / 2, Offset(cx, cy), style = Stroke(1.2f)) }
            8 -> { drawRect(Color(0xFF163A60), tl, Size(w, h)); drawRect(line, tl, Size(w, h), style = Stroke(1.6f)) }
        }
    }
    // the deck edge, with a soft glow
    drawPath(edge, line.copy(alpha = 0.25f), style = Stroke(5f, join = StrokeJoin.Round))
    drawPath(edge, line, style = Stroke(1.8f, join = StrokeJoin.Round))
}

/** A skyway: the road as a glowing band with its centre line. */
private fun DrawScope.drawRoad(p: MapPreview, side: Float, px: (Float) -> Float, py: (Float) -> Float, line: Color) {
    val road = Path().apply {
        for (i in 0 until p.outline.size / 2) { val x = px(p.outline[i * 2]); val y = py(p.outline[i * 2 + 1]); if (i == 0) moveTo(x, y) else lineTo(x, y) }
        close()
    }
    val w = maxOf(3f, p.road * side)
    drawPath(road, line.copy(alpha = 0.18f), style = Stroke(w * 2.2f, join = StrokeJoin.Round))
    drawPath(road, Color(0xFF0B2442), style = Stroke(w, join = StrokeJoin.Round))
    drawPath(road, line, style = Stroke(1.6f, join = StrokeJoin.Round))
    // the start line
    if (p.outline.size >= 4) {
        val x0 = px(p.outline[0]); val y0 = py(p.outline[1]); val x1 = px(p.outline[2]); val y1 = py(p.outline[3])
        val ang = Math.toDegrees(kotlin.math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        rotate(ang, Offset(x0, y0)) { drawRect(Color.White, Offset(x0 - 1.5f, y0 - w * 0.7f), Size(3f, w * 1.4f)) }
    }
}

/**
 * The outline of [cutShape] for a [w] × [h] box with corner cut [c] (in pixels), grown outwards
 * by [g] on every side. Used for the glow around a selected card.
 */
private fun cutOutline(w: Float, h: Float, c: Float, g: Float): Path = Path().apply {
    // the cut corners move out along their diagonal, so the glow keeps the same 45° shape
    val d = g * 0.414f
    moveTo(-g, -g); lineTo(w - c + d, -g); lineTo(w + g, c - d); lineTo(w + g, h + g); lineTo(c - d, h + g); lineTo(-g, h - c + d); close()
}
