/*
 * The menus and HUD, drawn straight over the game in the same window. Compose (the toolkit the
 * screens are written in) draws with Skia; this gives Skia the window's own OpenGL context, sends
 * Compose the mouse and keyboard, and cleans up the OpenGL state each of the two leaves behind for
 * the other.
 */
@file:OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)

package io.github.lionblaze55.holotrace.pc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.lionblaze55.holotrace.ui.Nav
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.FramebufferFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengles.GLES30.*
import java.awt.event.KeyEvent as AwtKey

class UiLayer(platform: PcPlatform, content: @Composable () -> Unit) {
    private val skia = DirectContext.makeGL()
    private var frame: BackendRenderTarget? = null
    private var surface: Surface? = null
    private var size = IntSize.Zero
    private val scene = CanvasLayersComposeScene(coroutineContext = platform.ui).apply {
        setContent { CompositionLocalProvider(LocalClipboardManager provides Clipboard(platform), content) }
    }

    /** Draws the menus and HUD over whatever is in the window, which is [w] by [h] pixels, at [scale] times their usual size. */
    fun draw(w: Int, h: Int, scale: Float) {
        if (size != IntSize(w, h)) resize(w, h)
        // everything grows with the window, but never gets too small to read
        val density = (h / SCREEN_DP).coerceAtLeast(0.9f) * scale
        if (scene.density.density != density) scene.density = Density(density)
        val s = surface ?: return
        skia.resetGLAll()   // the game changed OpenGL's state behind Skia's back
        scene.render(s.canvas.asComposeCanvas(), System.nanoTime())
        skia.flush()
        cleanUp()
    }

    private fun resize(w: Int, h: Int) {
        size = IntSize(w, h)
        surface?.close(); frame?.close()
        val rt = BackendRenderTarget.makeGL(w, h, 0, 8, 0, FramebufferFormat.GR_GL_RGBA8)
        frame = rt
        surface = Surface.makeFromBackendRenderTarget(skia, rt, SurfaceOrigin.BOTTOM_LEFT, SurfaceColorFormat.RGBA_8888, ColorSpace.sRGB)
        scene.size = size
    }

    /** Puts back the OpenGL state the game's renderer takes for granted. */
    private fun cleanUp() {
        glBindVertexArray(0); glBindBuffer(GL_ARRAY_BUFFER, 0); glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0)
        glUseProgram(0)
        for (unit in 7 downTo 0) { glActiveTexture(GL_TEXTURE0 + unit); glBindSampler(unit, 0) }
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0); glPixelStorei(GL_UNPACK_ALIGNMENT, 4)
        glDisable(GL_SCISSOR_TEST); glDisable(GL_STENCIL_TEST)
        glColorMask(true, true, true, true); glBlendEquation(GL_FUNC_ADD)
    }

    fun close() {
        scene.close()
        surface?.close()
        frame?.close()
        skia.close()
    }

    // ------------------------------------------------------------------ mouse

    private var at = Offset.Zero
    private var pressed = false

    fun mouseMoved(x: Double, y: Double) { Nav.byKeys = false; at = Offset(x.toFloat(), y.toFloat()); pointer(PointerEventType.Move) }

    /** A mouse button went down or up. The menus only use the left one. */
    fun mouseButton(button: Int, down: Boolean) {
        if (button != GLFW_MOUSE_BUTTON_LEFT) return
        Nav.byKeys = false
        pressed = down
        pointer(if (down) PointerEventType.Press else PointerEventType.Release, PointerButton.Primary)
    }

    fun scrolled(x: Double, y: Double) = scene.sendPointerEvent(
        PointerEventType.Scroll, at, Offset(-x.toFloat(), -y.toFloat()), buttons = PointerButtons(isPrimaryPressed = pressed),
    )

    /**
     * Scrolls by [notches] of a mouse wheel without a mouse (a controller's right stick): whatever is
     * under a spot left of the middle of the window, where every screen that scrolls has its panel.
     */
    fun scrollPanel(notches: Float) = scene.sendPointerEvent(PointerEventType.Scroll, Offset(size.width * 0.3f, size.height * 0.5f), Offset(0f, notches))

    private fun pointer(type: PointerEventType, button: PointerButton? = null) =
        scene.sendPointerEvent(type, at, buttons = PointerButtons(isPrimaryPressed = pressed), button = button)

    // ------------------------------------------------------------------ keyboard: moving around, and typing in text boxes

    /** Compose expects Java's own key events inside its own; they have to come from some component. */
    private val nobody = object : java.awt.Component() {}

    /**
     * A key went down (or repeated) or up. Only keys that do something in a menu are passed on; letters
     * come through [typed]. An arrow key that nothing wanted (a text box or a slider would) moves the
     * highlight instead. A controller's D-pad and A button arrive here as arrows and Enter.
     */
    fun key(key: Int, down: Boolean, mods: Int) {
        val code = MENU_KEYS[key] ?: return
        val way = WAYS[key]
        if (way != null || key == GLFW_KEY_TAB || key == GLFW_KEY_ENTER) Nav.byKeys = true
        val shift = mods and GLFW_MOD_SHIFT != 0; val ctrl = mods and GLFW_MOD_CONTROL != 0
        val m = (if (shift) AwtKey.SHIFT_DOWN_MASK else 0) or (if (ctrl) AwtKey.CTRL_DOWN_MASK else 0)
        val awt = AwtKey(nobody, if (down) AwtKey.KEY_PRESSED else AwtKey.KEY_RELEASED, System.currentTimeMillis(), m, code, AwtKey.CHAR_UNDEFINED)
        val used = scene.sendKeyEvent(
            KeyEvent(Key(code), if (down) KeyEventType.KeyDown else KeyEventType.KeyUp, isShiftPressed = shift, isCtrlPressed = ctrl, nativeEvent = awt),
        )
        if (!used && down && way != null) Nav.move(way)
    }

    /** The character [c] was typed. */
    fun typed(c: Int) {
        for (ch in Character.toChars(c)) {
            val awt = AwtKey(nobody, AwtKey.KEY_TYPED, System.currentTimeMillis(), 0, AwtKey.VK_UNDEFINED, ch)
            scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = ch.code, nativeEvent = awt))
        }
    }

    private companion object {
        /**
         * How many of the screens' own units (dp) fit in the window's height. A phone on its side has
         * about 400, but a monitor fills less of your view, held further away, and has room to spare.
         */
        const val SCREEN_DP = 860f
        val WAYS = mapOf(
            GLFW_KEY_LEFT to FocusDirection.Left, GLFW_KEY_RIGHT to FocusDirection.Right,
            GLFW_KEY_UP to FocusDirection.Up, GLFW_KEY_DOWN to FocusDirection.Down,
        )
        val MENU_KEYS = mapOf(
            GLFW_KEY_BACKSPACE to AwtKey.VK_BACK_SPACE, GLFW_KEY_DELETE to AwtKey.VK_DELETE, GLFW_KEY_ENTER to AwtKey.VK_ENTER,
            GLFW_KEY_KP_ENTER to AwtKey.VK_ENTER, GLFW_KEY_TAB to AwtKey.VK_TAB, GLFW_KEY_SPACE to AwtKey.VK_SPACE,
            GLFW_KEY_LEFT to AwtKey.VK_LEFT, GLFW_KEY_RIGHT to AwtKey.VK_RIGHT, GLFW_KEY_UP to AwtKey.VK_UP, GLFW_KEY_DOWN to AwtKey.VK_DOWN,
            GLFW_KEY_HOME to AwtKey.VK_HOME, GLFW_KEY_END to AwtKey.VK_END, GLFW_KEY_PAGE_UP to AwtKey.VK_PAGE_UP, GLFW_KEY_PAGE_DOWN to AwtKey.VK_PAGE_DOWN,
            GLFW_KEY_A to AwtKey.VK_A, GLFW_KEY_C to AwtKey.VK_C, GLFW_KEY_V to AwtKey.VK_V, GLFW_KEY_X to AwtKey.VK_X, GLFW_KEY_Z to AwtKey.VK_Z,
        )
    }
}

/** Copy and paste in the text boxes, through the window's clipboard. */
private class Clipboard(private val platform: PcPlatform) : ClipboardManager {
    override fun getText() = platform.clipboard?.let { AnnotatedString(it) }
    override fun setText(annotatedString: AnnotatedString) { platform.clipboard = annotatedString.text }
}
