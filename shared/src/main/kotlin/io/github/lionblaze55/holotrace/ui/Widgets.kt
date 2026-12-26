/*
 * Small building blocks the screens share: buttons, panels, tabs, sliders, switches,
 * colour swatches, and the screen frame with its back button.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val holoGradient = Brush.linearGradient(listOf(Holo.cyan, Color(0xFFBFF2FF)))
private val darkGradient = Brush.linearGradient(listOf(Color(0xEB06121F), Color(0xEB0A1F35)))

/** The game's button: dark with a thin outline, or bright when [primary], with a strip of light down the left. [sub] is a line of smaller text. */
@Composable
fun HoloButton(
    text: String, modifier: Modifier = Modifier, primary: Boolean = false, sub: String? = null, big: Boolean = false, small: Boolean = false,
    enabled: Boolean = true, emblem: Boolean = false, onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        modifier
            .scale(if (pressed) 0.97f else 1f)
            .background(if (primary) holoGradient else darkGradient)
            .border(1.dp, if (primary) Color.Transparent else Holo.line)
            .drawBehind { drawRect(if (primary) Color.White else Holo.cyan, size = this.size.copy(width = 3.dp.toPx())) }
            .focusOutline(src)
            .clickable(src, null, enabled = enabled) { onClick() }
            .padding(horizontal = if (small) 14.dp else 20.dp, vertical = if (small) 8.dp else if (big) 15.dp else 12.dp),
    ) {
        Column {
            Text(
                if (emblem) emblemText(text) else AnnotatedString(text.uppercase()),
                style = Holo.heading.copy(
                    fontSize = if (big) 19.sp else if (small) 12.sp else 14.sp,
                    color = if (!enabled) Holo.dim else if (primary) Color(0xFF04101C) else Holo.text,
                ),
            )
            if (sub != null) Text(sub, style = Holo.hint.copy(color = if (primary) Color(0xFF0C2A3A) else Holo.dim), modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** A panel: dark glass with a cyan left edge and an orange corner. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .background(Holo.panel)
            .border(1.dp, Holo.line2)
            .drawBehind {
                drawRect(Holo.cyan, size = this.size.copy(width = 2.dp.toPx()))
                val c = 22.dp.toPx(); val w = 2.dp.toPx()
                drawLine(Holo.orange, Offset(size.width - c, w / 2), Offset(size.width, w / 2), w)
                drawLine(Holo.orange, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, c), w)
            }
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** A full screen with a title bar: back button, title, and anything wanted on the right. */
@Composable
fun ScreenFrame(title: String, onBack: (() -> Unit)?, right: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 22.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (onBack != null) HoloButton("‹ Back", small = true, onClick = onBack)
            Text(title.uppercase(), style = Holo.heading.copy(fontSize = 22.sp))
            Spacer(Modifier.weight(1f))
            right()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Holo.line))
        Spacer(Modifier.height(12.dp))
        // the highlight starts in here, not on Back
        Column(Modifier.fillMaxWidth().weight(1f).focusArea(), content = content)
    }
}

/** A row of tabs; [selected] is lit. */
@Composable
fun Tabs(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(options) { (id, label) -> HoloButton(label, small = true, primary = id == selected) { onSelect(id) } }
    }
}

/** A small caps label above a control. */
@Composable
fun FieldLabel(text: String) = Text(text.uppercase(), style = Holo.hint.copy(fontSize = 11.sp, letterSpacing = 1.6.sp))

/** A labelled slider showing its value. */
@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, steps: Int = 0, onChange: (Float) -> Unit) {
    Column {
        Row { FieldLabel(label); Spacer(Modifier.weight(1f)); Text(shown, style = Holo.hint) }
        val src = remember { MutableInteractionSource() }
        // with the highlight on it, left and right move it: a notch if it has notches, otherwise a twentieth of the way
        val nudge = (range.endInclusive - range.start) / (if (steps > 0) steps + 1 else 20)
        fun moved(by: Float): Boolean { onChange((value + by).coerceIn(range)); return true }
        Slider(
            value, onChange,
            Modifier.focusOutline(src).onKeyEvent {
                if (it.type != KeyEventType.KeyDown) false
                else when (it.key) { Key.DirectionLeft -> moved(-nudge); Key.DirectionRight -> moved(nudge); else -> false }
            },
            valueRange = range, steps = steps, interactionSource = src,
            colors = SliderDefaults.colors(thumbColor = Holo.orange, activeTrackColor = Holo.orange, inactiveTrackColor = Holo.line),
        )
    }
}

/** A labelled on/off switch with an optional hint. */
@Composable
fun LabeledSwitch(label: String, on: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().press { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, style = Holo.body.copy(fontWeight = FontWeight.Bold)); if (hint != null) Text(hint, style = Holo.hint) }
        // the row is the button; the switch only shows the state, so the highlight stops here once
        Switch(on, null, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Holo.orange, uncheckedTrackColor = Holo.panel2))
    }
}

/** A choice between a few options, as a row of small buttons. */
@Composable
fun Choice(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(label)
        Tabs(options, selected, onSelect)
    }
}

/** A colour swatch: a square, outlined when [selected]. */
@Composable
fun Swatch(color: Color, selected: Boolean, size: Dp = 40.dp, label: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(size).background(color).border(2.dp, if (selected) Color.White else Color(0x1FFFFFFF)).press { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        if (label != null) Text(label, style = Holo.heading.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Clip)
    }
}

/** A coloured diamond, as next to rider names. */
@Composable
fun Dot(color: Color, size: Dp = 10.dp) = Box(Modifier.size(size).background(
    color,
    GenericShape { s, _ ->
        moveTo(s.width / 2, 0f)
        lineTo(s.width, s.height / 2); lineTo(s.width / 2, s.height); lineTo(0f, s.height / 2)
        close()
    },
))

/** A gap of [w] by [h]. */
@Composable
fun Gap(w: Dp = 0.dp, h: Dp = 0.dp) = Spacer(Modifier.width(w).height(h))

/** A colour from 0xRRGGBB. */
fun rgb(c: Int) = Color(0xFF000000.toInt() or c)
