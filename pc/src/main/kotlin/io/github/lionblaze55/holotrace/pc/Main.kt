/*
 * Holotrace on Linux: opens the window and runs the loop.
 *
 * Everything happens on the main thread, once per screen refresh: read the keyboard, mouse and
 * controller, run what was posted to the UI, draw the game, draw the menus and HUD over it, show
 * the result. The match itself steps in fixed 1/60 s ticks inside the engine, so any refresh rate
 * works.
 *
 * The window asks for X11 (through XWayland on Wayland desktops), because that's the only kind of
 * OpenGL ES window the menu toolkit's drawing library accepts.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.desktop.LwjglGl
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.store.SaveStore
import io.github.lionblaze55.holotrace.ui.AppModel
import io.github.lionblaze55.holotrace.ui.HolotraceUi
import io.github.lionblaze55.holotrace.ui.Screen
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengles.GLES
import org.lwjgl.system.MemoryUtil.NULL
import java.awt.AWTEvent
import java.awt.ActiveEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.io.File

fun main() {
    val win = openWindow()
    val platform = PcPlatform(win)
    keepOnThisThread(platform)
    val store = SaveStore(saveFolder())
    val sound = JavaSound()
    val keys = Keyboard()
    val engine = Engine(platform, sound, NoBuzzer, keys)
    val app = AppModel(platform, store, engine, sound, NoBuzzer, keys)
    val target = GameTarget()
    engine.onScale = { target.scale = it }
    app.applySettings()
    engine.start(LwjglGl())
    val ui = UiLayer(platform) { HolotraceUi(app) }
    connectInput(win, app, keys, ui)
    val back = { if (!app.back()) app.quitting = true }
    val pad = Gamepad(
        keys, menuKey = { key, down -> ui.key(key, down, 0) }, scroll = ui::scrollPanel, onStart = { if (app.screen == Screen.PLAY) app.back() },
        onBack = back, onPress = { engine.skipIntro() }, say = { app.say(it, 3500) },
    )
    pad.watch()
    app.go(Screen.MAIN)
    sound.start()
    app.autoCheckUpdates()

    val w = IntArray(1); val h = IntArray(1)
    while (!glfwWindowShouldClose(win)) {
        glfwPollEvents()
        pad.poll()
        platform.runPosted()
        glfwGetFramebufferSize(win, w, h)
        if (w[0] == 0 || h[0] == 0) { glfwWaitEventsTimeout(0.1); continue }   // minimised
        target.size(w[0], h[0], app.save.settings.quality)
        engine.resize(target.width, target.height)
        engine.frame(target.framebuffer)
        target.show()
        ui.draw(w[0], h[0], app.save.settings.menuScale.toFloat())
        glfwSwapBuffers(win)
        // the mouse pointer stays out of the way during a match
        val riding = app.screen == Screen.PLAY && !app.paused && app.session?.results == null
        glfwSetInputMode(win, GLFW_CURSOR, if (riding) GLFW_CURSOR_HIDDEN else GLFW_CURSOR_NORMAL)
    }
    app.endSession()
    sound.stop()
    store.close()
    ui.close()
    glfwDestroyWindow(win)
    glfwTerminate()
}

/** Opens the game's window, with OpenGL ES 3.0 ready to use in it. */
private fun openWindow(): Long {
    GLFWErrorCallback.createPrint(System.err).set()
    if (glfwPlatformSupported(GLFW_PLATFORM_X11)) glfwInitHint(GLFW_PLATFORM, GLFW_PLATFORM_X11)
    check(glfwInit()) { "Couldn't open the display" }
    glfwWindowHint(GLFW_CLIENT_API, GLFW_OPENGL_ES_API)
    glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
    glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 0)
    glfwWindowHint(GLFW_STENCIL_BITS, 8)   // the menus clip with it
    glfwWindowHint(GLFW_DEPTH_BITS, 0)     // the game brings its own (see GameTarget)
    val win = glfwCreateWindow(1280, 720, "Holotrace", NULL, NULL)
    check(win != NULL) { "Couldn't make an OpenGL ES 3.0 window. Updating your graphics driver may help." }
    glfwSetWindowSizeLimits(win, 640, 360, GLFW_DONT_CARE, GLFW_DONT_CARE)
    glfwMakeContextCurrent(win)
    GLES.createCapabilities()
    glfwSwapInterval(1)
    return win
}

/**
 * Sends the work Java would do on its own window-event thread to the main loop instead. Compose uses
 * that thread to announce that something on screen has changed, and when an announcement arrived while
 * the main loop was drawing, it got lost: a match would start with the lobby still covering it.
 */
private fun keepOnThisThread(platform: PcPlatform) {
    System.setProperty("java.awt.headless", "true")   // Java has no windows of its own here
    Toolkit.getDefaultToolkit().systemEventQueue.push(object : EventQueue() {
        override fun postEvent(e: AWTEvent) { if (e is ActiveEvent) platform.post { e.dispatch() } }
    })
}

/** Where the save goes: ~/.local/share/holotrace, or wherever the desktop keeps such things. */
private fun saveFolder(): File {
    val data = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.local/share")
    return File(data, "holotrace").apply { mkdirs() }
}

/** Sends the window's keyboard and mouse to the match while riding, and to the menus otherwise. */
private fun connectInput(win: Long, app: AppModel, keys: Keyboard, ui: UiLayer) {
    var picked = GLFW_KEY_UNKNOWN   // a key just chosen for something: the menus don't hear it until it's let go
    glfwSetKeyCallback(win) { _, key, _, action, mods ->
        val down = action != GLFW_RELEASE
        when {
            key == GLFW_KEY_F11 -> if (action == GLFW_PRESS) toggleFullscreen(win)
            // choosing a new key on the Keys and buttons screen: Esc backs out, and the press does nothing else
            key == GLFW_KEY_ESCAPE && action == GLFW_PRESS && (Keys.listening || Buttons.listening) -> { Keys.hear(null); Buttons.hear(null) }
            Keys.listening && action == GLFW_PRESS && key != GLFW_KEY_UNKNOWN -> { picked = key; Keys.hear(key) }
            key == picked -> if (!down) picked = GLFW_KEY_UNKNOWN
            key == GLFW_KEY_ESCAPE -> if (action == GLFW_PRESS && !app.back()) app.quitting = true
            // a key let go always reaches the match, so none can stick when a menu opens
            keys.active && action != GLFW_REPEAT || !down && keys.holds(key) -> { keys.key(key, down); if (down) app.engine.skipIntro() }
            else -> ui.key(key, down, mods)
        }
    }
    glfwSetCharCallback(win) { _, c -> if (!keys.active) ui.typed(c) }
    glfwSetCursorPosCallback(win) { _, x, y -> ui.mouseMoved(x, y) }
    glfwSetMouseButtonCallback(win) { _, button, action, _ -> ui.mouseButton(button, action == GLFW_PRESS) }
    glfwSetScrollCallback(win) { _, x, y -> ui.scrolled(x, y) }
    // switching to another window pauses, as leaving the app does on a phone
    glfwSetWindowFocusCallback(win) { _, focused -> if (!focused) { keys.reset(); app.setPause(true) } }
}

private var windowed = IntArray(4)

/** Switches between a window and the whole screen, and puts the window back where it was. */
private fun toggleFullscreen(win: Long) {
    if (glfwGetWindowMonitor(win) != NULL) {
        glfwSetWindowMonitor(win, NULL, windowed[0], windowed[1], windowed[2], windowed[3], GLFW_DONT_CARE)
    } else {
        val x = IntArray(1); val y = IntArray(1); val w = IntArray(1); val h = IntArray(1)
        glfwGetWindowPos(win, x, y); glfwGetWindowSize(win, w, h)
        windowed = intArrayOf(x[0], y[0], w[0], h[0])
        val screen = glfwGetPrimaryMonitor(); val mode = glfwGetVideoMode(screen) ?: return
        glfwSetWindowMonitor(win, screen, 0, 0, mode.width(), mode.height(), mode.refreshRate())
    }
    glfwSwapInterval(1)
}
