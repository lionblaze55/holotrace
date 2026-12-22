/*
 * The on-screen controls, drawn over the game: a steering area (touch wheel, joystick or tilt),
 * buttons for boost, brake, jump and items, a pause button, and the speed slider for tilt with
 * throttle. Ported from the web version's input.js; the behaviour is the same.
 *
 * Steering styles (Settings.control):
 *   drag     touch anywhere on the left half and slide sideways: a wheel appears under the thumb
 *   stick    a joystick appears under the thumb: sideways steers, pull back to slow down and brake
 *   tilt     turn the phone like a wheel; touching the left half brakes
 *   buttons  left and right arrow buttons
 * Speed styles (Settings.speed):
 *   auto     always flat out; BOOST toggles boost, hold anywhere on the right half to brake
 *   manual   cruise until ACCEL is held
 *   throttle the joystick's up/down, or the slider with tilt, sets the speed
 *
 * A quick sideways swipe on the right half (or over the buttons) is an instant quarter turn.
 *
 * Input is read by the game thread through [poll], which returns a fresh [Input] each tick.
 */
package io.github.lionblaze55.holotrace.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

@SuppressLint("ViewConstructor")
class ControlsView(ctx: Context, private val tilt: Tilt, private val haptics: Haptics) : View(ctx) {
    private val dp = resources.displayMetrics.density
    var settings = Settings(); set(v) { field = v; if (v.speed == "manual") boostLatch = false; shake.wanted = v.shakeJump; invalidate() }
    /** Shake to jump (if it's on in Settings): a shake is a press of JUMP. */
    private val shake = Shake(ctx) { post { jumps++; tap("jump") } }
    /** Call when the app comes to the front or goes to the back, so the shake sensor only runs while playing is possible. */
    fun setResumed(on: Boolean) { shake.resumed = on }
    /** Called when the pause button is pressed. */
    var onPause: () -> Unit = {}

    // ---- what the game sees (written on the UI thread, read on the game thread)
    @Volatile private var steerNow = 0.0
    @Volatile private var stickThr = 0.0
    @Volatile private var slider = 0.0
    @Volatile private var boostLatch = false
    @Volatile private var boostHeld = 0
    @Volatile private var brakeHeld = 0
    @Volatile private var leftHeld = 0
    @Volatile private var rightHeld = 0
    @Volatile private var jumps = 0
    @Volatile private var items = 0
    @Volatile private var snapLs = 0
    @Volatile private var snapRs = 0
    @Volatile private var keyThr = 0.0
    private val keys = HashSet<Int>()
    @Volatile private var keyMask = 0
    /** Where "straight ahead" is for tilt. */
    @Volatile private var tiltNeutral = 0.0
    private var btnRamp = 0.0

    // ---- HUD state drawn on the buttons
    /** Boost charge 0..1, drawn round the boost button. */
    var charge = 0f; set(v) { if (abs(v - field) > 0.02f) { field = v; invalidate() }; if (v <= 0.005f && boostLatch) { boostLatch = false; invalidate() } }
    /** Whether a jump is ready. */
    var jumpReady = true; set(v) { if (v != field) { field = v; invalidate() } }
    /** The held item's name and colour, or null. */
    var item: Pair<String, Int>? = null; set(v) { if (v != field) { field = v; invalidate() } }
    /** Show the controls (hidden in menus and results). */
    var active = false; set(v) { field = v; if (!v) reset(); invalidate() }

    // ---- touch tracking
    private var steerId = -1; private var sx = 0f; private var sy = 0f; private var cur = 0f
    private var sliderId = -1
    private val brakeIds = HashSet<Int>(); private val boostIds = HashSet<Int>(); private val leftIds = HashSet<Int>(); private val rightIds = HashSet<Int>()
    /** A finger on the turning side that might become a sideways swipe (a sharp turn). [zone] is true if it started in the swipe area. */
    private class Swipe(var x: Float, var y: Float, var t: Long, var done: Boolean = false, val zone: Boolean)
    private val swipes = HashMap<Int, Swipe>()
    private var flashBtn = ""; private var flashUntil = 0L
    private var swipeFx: Triple<Float, Float, Long>? = null
    private var swipeDir = 0
    private var hintUntil = 0L

    /** Takes a new reading of the controls. Call once per game tick (any thread). */
    fun poll(dt: Double): Input {
        val s = settings
        var steer = 0.0
        val kl = keyMask and 1 != 0; val kr = keyMask and 2 != 0
        val dir = (if (kr || rightHeld > 0) 1 else 0) - (if (kl || leftHeld > 0) 1 else 0)
        if (dir != 0) btnRamp = (btnRamp + dir * dt * 4.5 * (if (sign(btnRamp) != dir.toDouble() && btnRamp != 0.0) 2 else 1)).coerceIn(-1.0, 1.0) else btnRamp = 0.0
        if (dir != 0) steer = btnRamp
        var brake = keyMask and 8 != 0 || brakeHeld > 0
        val stickY = if (s.control == "stick" && steerId >= 0 && s.speed != "throttle") stickThr else 0.0
        // Automatic speed: full speed is the joystick at rest, and pulling back eases off in proportion,
        // then brakes at the end of the pull. The first bit of pull does nothing, so a thumb that sags
        // while steering hard doesn't slow you down.
        val pull = if (s.speed == "auto") ((-stickY - 0.15) / 0.6).coerceIn(0.0, 1.0) else 0.0
        if (if (s.speed == "auto") pull >= 1 else stickY < -0.4) brake = true
        if (brake && boostLatch) boostLatch = false
        val boost = keyMask and 4 != 0 || (if (s.speed == "manual") boostHeld > 0 || stickY > 0.4 else boostLatch && pull < 0.25)   // easing off pauses the boost; letting the stick go resumes it
        if (steerId != -1 && s.control != "tilt") steer = steerNow
        if (s.control == "tilt" && dir == 0) {
            var d = tilt.angle - tiltNeutral
            while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
            // tipping the phone's right edge down turns right (Invert tilt swaps it)
            var v = -d / (0.42 / s.tiltSens); if (s.tiltInvert) v = -v
            if (abs(v) < 0.06) v = 0.0
            steer = v.coerceIn(-1.0, 1.0)
        }
        val base = when {
            s.speed == "auto" -> 1 - 2 * pull
            s.speed != "throttle" -> 0.0
            steerId >= 0 && s.control == "stick" -> stickThr
            s.control == "tilt" -> slider
            else -> 0.0
        }
        return Input().also {
            it.steer = steer; it.boost = boost; it.brake = brake; it.thr = (base + keyThr).coerceIn(-1.0, 1.0)
            it.jump = jumps; it.item = items; it.snapL = snapLs; it.snapR = snapRs
        }
    }

    /** Makes the current tilt "straight ahead". */
    fun calibrateTilt() { tiltNeutral = tilt.angle }

    /** Lets go of everything (between matches). */
    fun reset() {
        boostLatch = false; steerNow = 0.0; stickThr = 0.0; slider = 0.0; keyThr = 0.0; steerId = -1; sliderId = -1
        brakeIds.clear(); boostIds.clear(); leftIds.clear(); rightIds.clear(); swipes.clear(); sync()
        hintUntil = System.currentTimeMillis() + 6000
    }

    /** Counts the fingers on each button into the held flags the next [poll] reads. */
    private fun sync() { brakeHeld = brakeIds.size; boostHeld = boostIds.size; leftHeld = leftIds.size; rightHeld = rightIds.size }

    // ------------------------------------------------------------------ layout

    private val bs get() = max(0.7f, min(settings.btnScale.toFloat(), (height / dp - 152) / 190f)) * dp
    private val ex get() = 22 * dp
    /** A round button: centre and radius. */
    private class Btn(val x: Float, val y: Float, val r: Float) { fun hit(px: Float, py: Float, slack: Float = 1.15f) = hypot(px - x, py - y) < r * slack }
    // Where each on-screen control sits, in pixels. Buttons are scaled by Settings > Button size
    // ([bs]) and swap sides with the left-handed layout ([side]).
    private fun side(xFromRight: Float, w: Float) = if (settings.mirror) xFromRight + w / 2 else width - xFromRight - w / 2
    private fun jumpBtn() = bs.let { b -> Btn(side(ex, 108 * b), height - ex - 54 * b, 54 * b) }
    private fun boostBtn() = bs.let { b -> Btn(side(ex + 120 * b, 84 * b), height - ex - 6 * dp - 42 * b, 42 * b) }
    private fun brakeBtn() = bs.let { b -> Btn(side(ex + 92 * b, 76 * b), height - ex - 98 * b - 38 * b, 38 * b) }
    private fun itemBtn() = bs.let { b -> Btn(side(ex + 6 * dp, 68 * b), height - ex - 122 * b - 34 * b, 34 * b) }
    private fun pauseRect() = RectF(width - 10 * dp - 160 * dp - 42 * dp, 10 * dp, width - 10 * dp - 160 * dp, 52 * dp)
    private fun leftBtn() = Btn(if (settings.mirror) width - ex - 112 * dp - 48 * dp else ex + 48 * dp, height - 24 * dp - 48 * dp, 48 * dp)
    private fun rightBtn() = Btn(if (settings.mirror) width - ex - 48 * dp else ex + 112 * dp + 48 * dp, height - 24 * dp - 48 * dp, 48 * dp)
    private fun sliderRect() = RectF(if (settings.mirror) width - ex - 72 * dp else 16 * dp, height * 0.2f, (if (settings.mirror) width - ex else 16 * dp + 72 * dp), height * 0.78f)
    private fun inSteerZone(x: Float) = if (settings.mirror) x > width / 2 else x < width / 2

    // ------------------------------------------------------------------ touch

    /** Called on every new finger touching the screen; used to skip the opening flyover offline. */
    var onTap: (() -> Unit)? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!active) return false
        val i = e.actionIndex; val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { onTap?.invoke(); down(id, e.getX(i), e.getY(i), e.eventTime) }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) move(e.getPointerId(k), e.getX(k), e.getY(k), e.eventTime)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(id)
            MotionEvent.ACTION_CANCEL -> for (k in 0 until e.pointerCount) up(e.getPointerId(k))
        }
        sync(); invalidate()
        return true
    }

    /** Flashes button [name] and buzzes, for a press that registered. */
    private fun tap(name: String) { flashBtn = name; flashUntil = System.currentTimeMillis() + 120; haptics.buzz(15) }

    /** A finger [id] touched down at (x, y): a button, the steering side or the throttle slider. */
    private fun down(id: Int, x: Float, y: Float, t: Long) {
        val s = settings
        if (pauseRect().contains(x, y)) { onPause(); return }
        if (s.control == "tilt" && s.speed == "throttle" && sliderRect().contains(x, y)) { sliderId = id; slide(y); return }
        if (s.control == "buttons") {
            if (leftBtn().hit(x, y)) { leftIds += id; haptics.buzz(8); return }
            if (rightBtn().hit(x, y)) { rightIds += id; haptics.buzz(8); return }
        }
        when {
            jumpBtn().hit(x, y) -> { jumps++; tap("jump"); swipes[id] = Swipe(x, y, t, zone = false); return }
            itemBtn().hit(x, y) -> { items++; tap("item"); swipes[id] = Swipe(x, y, t, zone = false); return }
            boostBtn().hit(x, y) -> { boostIds += id; if (s.speed != "manual") boostLatch = !boostLatch; haptics.buzz(8); swipes[id] = Swipe(x, y, t, zone = false); return }
            brakeBtn().hit(x, y) -> { brakeIds += id; haptics.buzz(8); swipes[id] = Swipe(x, y, t, zone = false); return }
        }
        if (inSteerZone(x)) {
            when (s.control) {
                "tilt" -> if (s.speed != "throttle") brakeIds += id
                "stick", "drag" -> { steerId = id; sx = x; sy = y; cur = 0f; steerNow = 0.0; stickThr = 0.0 }
            }
            return
        }
        // the open right half: swipes turn, and in Auto speed holding it brakes
        swipes[id] = Swipe(x, y, t, zone = true)
        if (s.speed == "auto") brakeIds += id
    }

    /** Finger [id] moved: steering drags, the joystick, the throttle slider and swipe detection. */
    private fun move(id: Int, x: Float, y: Float, t: Long) {
        val s = settings
        if (id == sliderId) { slide(y); return }
        if (id == steerId) {
            if (s.control == "stick") {
                val R = 62 * dp / s.steerSens.toFloat()
                fun dz(v: Double) = if (abs(v) < 0.14) 0.0 else (v - sign(v) * 0.14) / 0.86
                var dx = x - sx; var dy = y - sy; val l = hypot(dx, dy); if (l > R) { dx *= R / l; dy *= R / l }
                val q = squared(dx, dy)
                cur = dx; steerNow = dz((dx / R * q).toDouble()); stickThr = dz((-dy / R * q).toDouble()); sy0 = dy
            } else {
                val range = (width * 0.08f).coerceIn(55 * dp, 110 * dp) / s.steerSens.toFloat()
                var dx = x - sx
                // the anchor follows the finger if it overshoots, so reversing is instant
                if (dx > range) { sx = x - range; dx = range }; if (dx < -range) { sx = x + range; dx = -range }
                cur = dx; steerNow = (dx / range).toDouble()
            }
            return
        }
        val sw = swipes[id] ?: return
        if (sw.done || !s.swipeTurn) return
        val dx = x - sw.x; val dy = y - sw.y
        if (t - sw.t > 380) { sw.x = x; sw.y = y; sw.t = t; return }   // slow drags are not swipes
        if (abs(dx) > 34 * dp && abs(dx) > abs(dy) * 1.3f) {
            sw.done = true
            if (dx > 0) snapRs++ else snapLs++
            haptics.buzz(18)
            if (sw.zone) brakeIds -= id
            swipeFx = Triple(x, y, System.currentTimeMillis()); swipeDir = if (dx > 0) 1 else -1
        }
    }
    private var sy0 = 0f

    /** Finger [id] lifted: lets go of whatever it held. */
    private fun up(id: Int) {
        if (id == sliderId) sliderId = -1
        if (id == steerId) { steerId = -1; steerNow = 0.0; stickThr = 0.0; cur = 0f }
        brakeIds -= id; boostIds -= id; leftIds -= id; rightIds -= id; swipes -= id
    }

    /** Sets the throttle from a finger at height [y] on the slider. */
    private fun slide(y: Float) {
        val r = sliderRect()
        var v = 1 - 2 * (y - r.top) / r.height(); v = v.coerceIn(-1f, 1f); if (abs(v) < 0.1f) v = 0f
        slider = v.toDouble()
    }

    // ------------------------------------------------------------------ keyboard and game controllers

    /** Keyboard and controller buttons. Returns true if the key was used. */
    fun key(code: Int, down: Boolean): Boolean {
        val first = down && code !in keys
        if (down) keys += code else keys -= code
        if (first) when (code) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B -> jumps++
            KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> items++
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_BUTTON_L1 -> snapLs++
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_BUTTON_R1 -> snapRs++
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_BUTTON_START -> onPause()
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> keyThr = min(1.0, keyThr + 0.25)
            KeyEvent.KEYCODE_MINUS -> keyThr = max(-1.0, keyThr - 0.25)
        }
        fun k(vararg c: Int) = c.any { it in keys }
        keyMask = (if (k(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A)) 1 else 0) or (if (k(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D)) 2 else 0) or
            (if (k(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_BUTTON_R2)) 4 else 0) or
            (if (k(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_BUTTON_L2)) 8 else 0)
        return code in KNOWN
    }

    /**
     * What to multiply a stick's (x, y) by so its round travel fills a square. A stick pushed all the
     * way at a slant can't reach the end of either axis, so without this you'd only get top speed
     * dead straight, and every bit of steering would take some of it away.
     */
    private fun squared(x: Float, y: Float): Float { val m = max(abs(x), abs(y)); return if (m < 1e-4f) 1f else hypot(x, y) / m }

    /** A controller's left stick: x steers (overriding touch while it's pushed). */
    fun stick(px: Float, py: Float) {
        val q = squared(px, py); val x = (px * q).coerceIn(-1f, 1f); val y = (py * q).coerceIn(-1f, 1f)
        if (abs(x) > 0.12f) { steerNow = x.toDouble(); if (steerId < 0) steerId = -2 } else if (steerId == -2) { steerId = -1; steerNow = 0.0 }
        keyThr = if (abs(y) > 0.2f && settings.speed == "throttle") ((-y - sign(-y) * 0.2f) / 0.8f).toDouble() else keyThr
    }

    // ------------------------------------------------------------------ drawing

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(238, 246, 255); textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC) }
    private val cyan = Color.rgb(49, 216, 255)
    private val orange = Color.rgb(255, 122, 26)

    /** Draws one round button, lit while [on], with an optional charge ring ([ring] 0..1). */
    private fun button(c: Canvas, b: Btn, label: String, on: Boolean, size: Float = 12f, ring: Float = -1f, ringColor: Int = 0) {
        fill.shader = RadialGradient(b.x, b.y, b.r, Color.argb(if (on) 200 else 140, 10, 26, 48), Color.argb(if (on) 220 else 166, 3, 9, 20), Shader.TileMode.CLAMP)
        c.drawCircle(b.x, b.y, b.r, fill); fill.shader = null
        stroke.strokeWidth = 1.5f * dp; stroke.color = if (on) Color.WHITE else Color.argb(115, 80, 225, 255)
        c.drawCircle(b.x, b.y, b.r, stroke)
        if (ring >= 0) {
            stroke.strokeWidth = b.r * 0.34f; stroke.color = ringColor
            c.drawArc(b.x - b.r * 0.83f, b.y - b.r * 0.83f, b.x + b.r * 0.83f, b.y + b.r * 0.83f, -90f, 360f * ring, false, stroke)
        }
        text.textSize = size * dp; c.drawText(label, b.x, b.y + size * dp * 0.36f, text)
    }

    /** A steering button's arrow (see [holoArrow]), brighter while it's held. */
    private fun arrow(c: Canvas, b: Btn, dir: Int, on: Boolean) = holoArrow(c, b.x, b.y, b.r * 0.84f, dir, if (on) 1f else 0.62f, on)

    /** The sharp-turn flash: a see-through cyan arrow [size] wide that fades out quickly ([alpha] 1 to 0). */
    private fun flashArrow(c: Canvas, x: Float, y: Float, size: Float, dir: Int, alpha: Float) {
        val w = size / 2; val h = size * 0.34f
        val p = Path().apply { moveTo(x + dir * w * 0.55f, y); lineTo(x - dir * w * 0.45f, y - h); lineTo(x - dir * w * 0.45f, y + h); close() }
        fill.color = Color.argb((alpha * 0.4f * 255).toInt().coerceIn(0, 255), 49, 216, 255); c.drawPath(p, fill)
    }

    /**
     * A holo arrow [size] wide centred on ([x], [y]), pointing left ([dir] -1) or right (+1): drawn,
     * not a font character, so it shows on every phone. A soft glow, a see-through fill and a bright
     * edge, all scaled by [alpha]; [white] makes the edge white (a pressed button).
     */
    private fun holoArrow(c: Canvas, x: Float, y: Float, size: Float, dir: Int, alpha: Float, white: Boolean = false) {
        val w = size / 2; val h = size * 0.3f
        val p = Path().apply { moveTo(x + dir * w * 0.55f, y); lineTo(x - dir * w * 0.45f, y - h); lineTo(x - dir * w * 0.45f, y + h); close() }
        fun a(v: Int) = (v * alpha).toInt().coerceIn(0, 255)
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.strokeWidth = size * 0.1f; stroke.color = Color.argb(a(80), 80, 225, 255); c.drawPath(p, stroke)
        fill.color = Color.argb(a(150), 80, 225, 255); c.drawPath(p, fill)
        stroke.strokeWidth = maxOf(1.6f * dp, size * 0.035f); stroke.color = if (white) Color.argb(a(255), 255, 255, 255) else Color.argb(a(230), 150, 238, 255); c.drawPath(p, stroke)
        stroke.strokeJoin = Paint.Join.MITER
    }

    /** Draws the touch controls for the current steering and speed settings. */
    override fun onDraw(c: Canvas) {
        if (!active) return
        val s = settings; val now = System.currentTimeMillis()
        // steering feedback
        if (steerId >= 0 && s.control == "drag") {
            val r = RectF(sx - 90 * dp, sy - 22 * dp, sx + 90 * dp, sy + 22 * dp)
            fill.color = Color.argb(100, 3, 9, 20); c.drawRoundRect(r, 22 * dp, 22 * dp, fill)
            stroke.strokeWidth = dp; stroke.color = Color.argb(72, 80, 225, 255); c.drawRoundRect(r, 22 * dp, 22 * dp, stroke)
            val range = (width * 0.08f).coerceIn(55 * dp, 110 * dp) / s.steerSens.toFloat()
            val kx = sx + cur * 75 * dp / range
            fill.shader = RadialGradient(kx, sy, 22 * dp, intArrayOf(Color.WHITE, cyan, orange), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(kx, sy, 22 * dp, fill); fill.shader = null
        }
        if (steerId >= 0 && s.control == "stick") {
            fill.color = Color.argb(90, 3, 9, 20); c.drawCircle(sx, sy, 75 * dp, fill)
            stroke.strokeWidth = dp; stroke.color = Color.argb(72, 80, 225, 255); c.drawCircle(sx, sy, 75 * dp, stroke)
            fill.shader = RadialGradient(sx + cur, sy + sy0, 29 * dp, intArrayOf(Color.WHITE, cyan, Color.rgb(26, 92, 255)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(sx + cur, sy + sy0, 29 * dp, fill); fill.shader = null
        }
        if (s.control == "buttons") { button(c, leftBtn(), "", leftHeld > 0); arrow(c, leftBtn(), -1, leftHeld > 0); button(c, rightBtn(), "", rightHeld > 0); arrow(c, rightBtn(), 1, rightHeld > 0) }
        if (s.control == "tilt" && s.speed == "throttle") {
            val r = sliderRect(); val mid = r.centerX()
            fill.color = Color.argb(140, 3, 9, 20); c.drawRect(mid - 6 * dp, r.top, mid + 6 * dp, r.bottom, fill)
            fill.color = Color.argb(140, 238, 246, 255); c.drawRect(r.left + 14 * dp, r.centerY() - dp, r.right - 14 * dp, r.centerY() + dp, fill)
            val ky = r.centerY() - (slider * r.height() / 2).toFloat()
            fill.shader = LinearGradient(r.left, 0f, r.right, 0f, cyan, Color.rgb(200, 238, 255), Shader.TileMode.CLAMP)
            c.drawRect(r.left + 8 * dp, ky - 15 * dp, r.right - 8 * dp, ky + 15 * dp, fill); fill.shader = null
        }
        val flashing = now < flashUntil
        button(c, jumpBtn(), "JUMP", flashing && flashBtn == "jump", 15f, if (jumpReady) 1f else 0f, Color.argb(153, 94, 255, 193))
        button(c, boostBtn(), if (s.speed == "manual") "ACCEL" else "BOOST", boostHeld > 0 || boostLatch, 12f, charge, Color.argb(140, 255, 210, 74))
        button(c, brakeBtn(), "BRAKE", brakeHeld > 0, 11f)
        val it = item
        if (it != null) { stroke.color = it.second; stroke.strokeWidth = 3 * dp; val b = itemBtn(); c.drawCircle(b.x, b.y, b.r + 2 * dp, stroke) }
        button(c, itemBtn(), it?.first?.uppercase() ?: "—", flashing && flashBtn == "item", 10f)
        // pause
        val pr = pauseRect(); fill.color = Color.argb(150, 3, 9, 20); c.drawRoundRect(pr, 4 * dp, 4 * dp, fill)
        fill.color = Color.rgb(238, 246, 255); c.drawRect(pr.centerX() - 7 * dp, pr.centerY() - 8 * dp, pr.centerX() - 3 * dp, pr.centerY() + 8 * dp, fill); c.drawRect(pr.centerX() + 3 * dp, pr.centerY() - 8 * dp, pr.centerX() + 7 * dp, pr.centerY() + 8 * dp, fill)
        // swipe marker
        swipeFx?.let { (x, y, t0) ->
            val k = (now - t0) / 350f
            if (k < 1f) { flashArrow(c, x + swipeDir * k * 30 * dp, y, 46 * dp, swipeDir, 1 - k); postInvalidateOnAnimation() }
            else swipeFx = null
        }
        // a hint for the first seconds
        if (now < hintUntil) {
            val h = listOfNotNull(if (s.speed == "auto") "HOLD TO BRAKE" else null, if (s.swipeTurn) "SWIPE TO TURN" else null).joinToString(" · ")
            val a = if (hintUntil - now > 1800) 190 else ((hintUntil - now) / 1800f * 190).toInt()
            text.textSize = 11 * dp; text.color = Color.argb(a, 191, 233, 255); c.drawText(h, width / 2f, height * 0.38f, text); text.color = Color.rgb(238, 246, 255)
            postInvalidateDelayed(100)
        }
        if (flashing) postInvalidateDelayed(130)
    }

    companion object {
        private val KNOWN = setOf(KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P,
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_START)
    }
}
