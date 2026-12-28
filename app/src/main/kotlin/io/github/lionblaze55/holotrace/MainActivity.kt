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
import android.view.Surface
import android.view.SurfaceHolder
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
import io.github.lionblaze55.holotrace.gl.AndroidGl
import io.github.lionblaze55.holotrace.platform.AndroidPlatform
import io.github.lionblaze55.holotrace.store.SaveStore
import io.github.lionblaze55.holotrace.ui.AppModel
import io.github.lionblaze55.holotrace.ui.HolotraceUi
import io.github.lionblaze55.holotrace.ui.Nav
import io.github.lionblaze55.holotrace.ui.Screen
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.roundToInt

/** The one activity: see the file comment for its three layers. */
class MainActivity : ComponentActivity() {
    private lateinit var app: AppModel
    private lateinit var surface: GLSurfaceView
    private lateinit var tilt: Tilt
    private lateinit var audio: AudioOut
    private lateinit var controls: ControlsView
    private var fullW = 0
    private var fullH = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 24) runCatching { window.setSustainedPerformanceMode(true) }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val store = SaveStore(filesDir)
        audio = AudioOut(this)
        val haptics = Haptics(this)
        tilt = Tilt(this)
        controls = ControlsView(this, tilt, haptics)
        val platform = AndroidPlatform(this, ::refreshRate)
        val engine = Engine(platform, audio, haptics, controls)
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            // edge smoothing (4x MSAA) except on Low; a change applies the next time the app starts
            setEGLConfigChooser(MsaaChooser(if (store.data.settings.quality == "low") 0 else 4))
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = engine.start(AndroidGl())
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = engine.resize(width, height)
                override fun onDrawFrame(gl: GL10?) = engine.frame()
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        app = AppModel(platform, store, engine, audio, haptics, controls)
        controls.onPause = { app.setPause(true) }
        // A tap during the opening flyover skips to the rez-in (offline only; the engine checks).
        controls.onTap = { app.engine.skipIntro() }
        engine.onScale = { k -> resize(k) }
        // the frame rate wish has to be given to each new surface as it's made
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { askFrameRate() }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { askFrameRate() }
            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
        surface.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> if (r - l != fullW || b - t != fullH) { fullW = r - l; fullH = b - t; resize(1f) } }

        val ui = ComposeView(this).apply { setContent { HolotraceUi(app) } }
        setContentView(FrameLayout(this).apply {
            addView(surface); addView(ui); addView(controls)
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!app.back()) finish() }
        })
        app.applySettings()
        app.go(Screen.MAIN)
        app.autoCheckUpdates()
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

    /** The refresh rate the game wants, in Hz; 0 until the settings are applied. */
    private var wantHz = 0f

    /**
     * Picks the screen's display mode for the game: the highest refresh rate it offers at the
     * current resolution when [high] is on, otherwise the one nearest 60 Hz. Android runs apps at
     * 60 Hz on many phones unless they ask, whatever the screen can do. The game simulates in fixed
     * 1/60 s ticks and draws in between them, so any rate works; the resolution governor still
     * keeps frames under about 18 ms whatever the rate.
     */
    private fun refreshRate(high: Boolean) {
        if (Build.VERSION.SDK_INT < 23) return
        val d = (if (Build.VERSION.SDK_INT >= 30) display else @Suppress("DEPRECATION") windowManager.defaultDisplay) ?: return
        val cur = d.mode
        val same = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }.ifEmpty { listOf(cur) }
        val mode = if (high) same.maxBy { it.refreshRate } else same.minBy { abs(it.refreshRate - 60f) }
        wantHz = mode.refreshRate
        window.attributes = window.attributes.apply { preferredDisplayModeId = mode.modeId }
        askFrameRate()
    }

    /** Tells the system the game surface's frame rate too (Android 11 and up), so it isn't held at 60. */
    private fun askFrameRate() {
        if (Build.VERSION.SDK_INT < 30 || wantHz <= 0f) return
        val s = surface.holder.surface ?: return
        if (s.isValid) runCatching { s.setFrameRate(wantHz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
    }

    // lifecycle: the game view, sound and tilt sensor run only while the app is in front
    override fun onResume() {
        super.onResume()
        surface.onResume()
        audio.start()
        tilt.start()
        if (::app.isInitialized) controls.setResumed(true)
    }
    override fun onPause() {
        super.onPause()
        app.setPause(true)
        surface.onPause()
        audio.pause()
        tilt.stop()
        if (::app.isInitialized) controls.setResumed(false)
    }
    override fun onDestroy() { super.onDestroy(); app.endSession(); audio.stop() }

    /**
     * Keyboard and controller buttons go to the controls during a match, and to the menus otherwise.
     * There, Android moves the highlight with the D-pad and presses with A by itself; this only
     * says that keys are in use, so the highlight shows (see Focus.kt).
     */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (app.screen == Screen.PLAY && e.keyCode != KeyEvent.KEYCODE_BACK) {
            val used = controls.key(e.keyCode, e.action == KeyEvent.ACTION_DOWN)
            if (used) return true
        } else if (e.keyCode != KeyEvent.KEYCODE_BACK) Nav.byKeys = true
        return super.dispatchKeyEvent(e)
    }

    /** A touch puts the highlight away again. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { Nav.byKeys = false; return super.dispatchTouchEvent(e) }

    /**
     * A controller's left stick and left trigger (which comes as one of two axes, depending on the
     * controller). In the menus the stick is left to Android, which turns it into D-pad presses.
     */
    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (app.screen == Screen.PLAY && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            controls.stick(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y),
                maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)))
            return true
        }
        return super.dispatchGenericMotionEvent(e)
    }
}
