/*
 * The one activity. Three layers fill the screen: the game view (OpenGL, drawn by the engine on
 * its own thread), the Compose UI (menus and HUD), and the touch controls on top (they only take
 * touches during a match; otherwise touches pass through to the UI).
 */
package io.github.lionblaze55.holotrace

import android.annotation.SuppressLint
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.lionblaze55.holotrace.audio.AudioOut
import io.github.lionblaze55.holotrace.game.ControlsView
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.game.Haptics
import io.github.lionblaze55.holotrace.game.MsaaChooser
import io.github.lionblaze55.holotrace.game.Tilt
import io.github.lionblaze55.holotrace.store.SaveStore
import io.github.lionblaze55.holotrace.ui.AppModel
import io.github.lionblaze55.holotrace.ui.HolotraceUi
import io.github.lionblaze55.holotrace.update.AppUpdater
import kotlin.math.roundToInt

/** The one activity: see the file comment for its three layers. */
class MainActivity : ComponentActivity() {
    private lateinit var app: AppModel
    private lateinit var surface: GLSurfaceView
    private lateinit var tilt: Tilt
    private lateinit var audio: AudioOut
    private var fullW = 0
    private var fullH = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (Build.VERSION.SDK_INT >= 24) runCatching { window.setSustainedPerformanceMode(true) }
        WindowInsetsControllerCompat(window, window.decorView).apply { hide(WindowInsetsCompat.Type.systemBars()); systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }

        val store = SaveStore(this)
        audio = AudioOut(this)
        val haptics = Haptics(this)
        tilt = Tilt(this)
        val controls = ControlsView(this, tilt, haptics)
        val engine = Engine(audio, haptics, controls)
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            // edge smoothing (4x MSAA) except on Low; a change applies the next time the app starts
            setEGLConfigChooser(MsaaChooser(if (store.data.settings.quality == "low") 0 else 4))
            preserveEGLContextOnPause = true
            setRenderer(engine)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        app = AppModel(this, store, engine, audio, haptics, controls)
        controls.onPause = { app.setPause(true) }
        // A tap during the opening flyover skips to the rez-in (offline only; the engine checks).
        controls.onTap = { app.engine.skipIntro() }
        engine.onScale = { k -> resize(k) }
        surface.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> if (r - l != fullW || b - t != fullH) { fullW = r - l; fullH = b - t; resize(1f) } }

        val ui = ComposeView(this).apply { setContent { HolotraceUi(app) } }
        setContentView(FrameLayout(this).apply {
            addView(surface); addView(ui); addView(controls)
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!app.back()) finish() }
        })
        app.applySettings()
        app.go(io.github.lionblaze55.holotrace.ui.Screen.MAIN)
        if (AppUpdater.shouldAutoCheck(this, store.data.settings.autoUpdate)) app.checkUpdates(false)
    }

    /**
     * Sets the size the game renders at: the screen size scaled for the graphics setting and by
     * [k] from the frame-rate governor. The display hardware stretches it to the screen for free.
     */
    private fun resize(k: Float) {
        if (fullW == 0) return
        val q = app.save.settings.quality
        val dpr = resources.displayMetrics.density
        // like the web version: Low renders at one pixel per dp, Medium at 1.5, High at 2 (never above the screen)
        val base = (when (q) { "low" -> 1f; "high" -> 2f; else -> 1.5f } / dpr).coerceAtMost(1f)
        val s = (base * k).coerceIn(0.3f, 1f)
        surface.holder.setFixedSize((fullW * s).roundToInt(), (fullH * s).roundToInt())
    }

    // lifecycle: the game view, sound and tilt sensor run only while the app is in front
    override fun onResume() { super.onResume(); surface.onResume(); audio.start(); tilt.start(); if (::app.isInitialized) app.controls.setResumed(true) }
    override fun onPause() {
        super.onPause()
        app.setPause(true)
        surface.onPause(); audio.pause(); tilt.stop(); if (::app.isInitialized) app.controls.setResumed(false)
    }
    override fun onDestroy() { super.onDestroy(); app.endSession(); audio.stop() }

    /** Keyboard and controller buttons go to the controls during play, and to the menus otherwise. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (app.screen == io.github.lionblaze55.holotrace.ui.Screen.PLAY && e.keyCode != KeyEvent.KEYCODE_BACK) {
            val used = app.controls.key(e.keyCode, e.action == KeyEvent.ACTION_DOWN)
            if (used) return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** A controller's sticks. */
    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            app.controls.stick(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y)); return true
        }
        return super.dispatchGenericMotionEvent(e)
    }
}
