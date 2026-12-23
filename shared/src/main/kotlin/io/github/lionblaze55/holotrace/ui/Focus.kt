/*
 * Getting round the menus without a mouse or a finger: the keyboard's arrows, or a controller's
 * D-pad or stick, move a highlight from one button to the next, and Enter (or A) presses it.
 *
 * Compose already knows which button has the "focus" and how to move it. What's here is the rest:
 * the highlight itself ([focusOutline]), where it starts on each screen and dialog ([focusArea]),
 * and [Nav], which the platform tells when the player is using keys and which way to move.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** The highlight's state, shared between the screens and the platform's keyboard and controller code. */
object Nav {
    /** True while the player is getting around with keys or a controller. The highlight only shows then. */
    var byKeys by mutableStateOf(false)

    /** Compose's own focus mover, and whether anything has the focus now. Set by [HolotraceUi]. */
    internal var manager: FocusManager? = null
    internal var somethingFocused = false

    /** Where the highlight starts: one entry for the screen, and one more for each dialog over it. */
    private val areas = ArrayList<FocusRequester>()

    /** An arrow key or the D-pad was pressed: moves the highlight, or puts it on the top area's first button. */
    fun move(dir: FocusDirection) {
        byKeys = true
        val m = manager ?: return
        if (somethingFocused) m.moveFocus(dir) else enter()
    }

    /** Puts the highlight on the first button of the screen, or of the dialog on top of it. */
    internal fun enter() {
        val top = areas.lastOrNull()
        if (top == null || runCatching { top.requestFocus() }.isFailure) manager?.moveFocus(FocusDirection.Next)
    }

    internal fun opened(area: FocusRequester) { areas += area }
    internal fun closed(area: FocusRequester) { areas -= area }
}

/** An orange outline round this while it has the focus and the player is using keys or a controller. */
@Composable
fun Modifier.focusOutline(src: InteractionSource): Modifier {
    val focused by src.collectIsFocusedAsState()
    return if (focused && Nav.byKeys) drawWithContent { drawContent(); drawRect(Holo.orange, style = Stroke(3.dp.toPx())) } else this
}

/** Something to click or tap, with the highlight. (Buttons draw their own way of being pressed; this is for the rest.) */
@Composable
fun Modifier.press(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    return focusOutline(src).clickable(src, LocalIndication.current, enabled = enabled, onClick = onClick)
}

/** Takes taps without being a button: the dimmed screen behind a dialog, and the dialog's own background. */
fun Modifier.tapped(onTap: () -> Unit = {}): Modifier = pointerInput(Unit) { detectTapGestures { onTap() } }

/**
 * A screen's buttons, or a dialog's: the highlight starts on the first one here.
 * @param dialog the highlight can't leave (there's a screen behind), and when this appears the
 *   highlight moves here.
 * @param grab move the highlight here as soon as this appears, if the player is using keys. Off for
 *   the results, which appear while you're still pressing buttons to ride.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.focusArea(dialog: Boolean = false, grab: Boolean = true): Modifier {
    val area = remember { FocusRequester() }
    DisposableEffect(area) { Nav.opened(area); onDispose { Nav.closed(area) } }
    LaunchedEffect(area) {
        if (Nav.byKeys && grab) runCatching { area.requestFocus() }
        else if (dialog) Nav.manager?.clearFocus()   // nothing behind a dialog should be pressed by Enter
    }
    return focusRequester(area).focusProperties { if (dialog) exit = { FocusRequester.Cancel } }.focusGroup()
}
