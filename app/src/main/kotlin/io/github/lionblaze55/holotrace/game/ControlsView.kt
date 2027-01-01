/*
 * The on-screen controls, drawn over the game: a steering area (joystick, touch wheel or tilt),
 * buttons for boost, brake, jump and items, and a pause button. Keyboards and controllers feed in
 * here too.
 *
 * Steering styles (Settings.control):
 *   stick    a joystick appears under the thumb: sideways steers, pull back to slow down and brake
 *   drag     touch anywhere on the left half and slide sideways: a wheel appears under the thumb
 *   tilt     turn the phone like a wheel; touching the left half brakes
 *
 * What it all adds up to (always flat out unless you slow down, and so on) is worked out by
 * [Controls] in core; this view only reports what's being touched and pressed.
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
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Controls
import io.github.lionblaze55.holotrace.core.input.Stick
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.platform.PlayerControls
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@SuppressLint("ViewConstructor")
class ControlsView(ctx: Context, private val tilt: Tilt, private val haptics: Haptics) : View(ctx), PlayerControls {
    private val dp = resources.displayMetrics.density
    override var settings = Settings()
        set(v) { field = v; shake.wanted = v.shakeJump; invalidate() }
    /** Shake to jump (if it's on in Settings): a shake is a press of JUMP. */
    private val shake = Shake(ctx) { post { input.jumps++; tap("jump") } }
    /** Call when the app comes to the front or goes to the back, so the shake sensor only runs while playing is possible. */
    fun setResumed(on: Boolean) { shake.resumed = on }
    /** Called when the pause button is pressed. */
    var onPause: () -> Unit = {}

    // ---- what the game sees (written on the UI thread, read on the game thread)
    private val input = Controls()
    private val keys = HashSet<Int>()
    /** Where "straight ahead" is for tilt. */
    @Volatile private var tiltNeutral = 0.0
    /** True once a controller has shown that its brake trigger reports how far it's pulled. */
    private var analogTrigger = false

    // ---- HUD state drawn on the buttons
    /**
     * Boost charge 0..1, drawn round the boost button. It's redrawn once the ring would move by a pixel or
     * two (not on every tiny change), which is often enough to look smooth while it slowly refills.
     */
    private var charge = 0f
        set(v) {
            if (abs(v - field) > 0.004f) { field = v; invalidate() }
            if (v <= 0.005f && input.boostOn) { input.boostOn = false; invalidate() }
        }
    /** Whether a jump is ready. */
    private var jumpReady = true; set(v) { if (v != field) { field = v; invalidate() } }
    /** The held item's name and colour, or null. */
    private var item: Pair<String, Int>? = null; set(v) { if (v != field) { field = v; invalidate() } }
    override fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?) { this.charge = charge; this.jumpReady = jumpReady; this.item = item }
    override var pointAt: Act? = null; set(v) { if (v != field) { field = v; invalidate() } }
    /** Show the controls (hidden in menus and results). */
    override var active = false
        set(v) { field = v; if (!v) reset(); invalidate() }

    // ---- touch tracking
    private var steerId = -1
    private var sx = 0f; private var sy = 0f
    private var cur = 0f
    private val brakeIds = HashSet<Int>(); private val boostIds = HashSet<Int>()
    /** A finger on the turning side that might become a sideways swipe (a sharp turn). [zone] is true if it started in the swipe area. */
    private class Swipe(var x: Float, var y: Float, var t: Long, var done: Boolean = false, val zone: Boolean)
    private val swipes = HashMap<Int, Swipe>()
    private var flashBtn = ""; private var flashUntil = 0L
    private var swipeFx: Triple<Float, Float, Long>? = null
    private var swipeDir = 0
    private var hintUntil = 0L

    /** Takes a new reading of the controls. Call once per game tick (any thread). */
    override fun poll(dt: Double): Input {
        val s = settings
        if (s.control != "tilt") return input.poll(dt)
        var d = tilt.angle - tiltNeutral
        while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
        // tipping the phone's right edge down turns right (Invert tilt swaps it)
        var v = -d / (0.42 / s.tiltSens); if (s.tiltInvert) v = -v
        if (abs(v) < 0.06) v = 0.0
        return input.poll(dt, tilt = v.coerceIn(-1.0, 1.0))
    }

    /** Makes the current tilt "straight ahead". */
    override fun calibrateTilt() { tiltNeutral = tilt.angle }

    /** Lets go of everything (between matches). */
    override fun reset() {
        input.reset(); keys.clear(); steerId = -1
        brakeIds.clear()
        boostIds.clear()
        swipes.clear()
        sync()
        hintUntil = System.currentTimeMillis() + 6000
    }

    /** Passes on whether any finger is braking. */
    private fun sync() { input.brake = brakeIds.isNotEmpty() }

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

    /** A finger [id] touched down at (x, y): a button, the steering side or the open side. */
    private fun down(id: Int, x: Float, y: Float, t: Long) {
        val s = settings
        if (pauseRect().contains(x, y)) { onPause(); return }
        when {
            jumpBtn().hit(x, y) -> {
                input.jumps++
                tap("jump")
                swipes[id] = Swipe(x, y, t, zone = false)
                return
            }
            itemBtn().hit(x, y) -> {
                input.items++
                tap("item")
                swipes[id] = Swipe(x, y, t, zone = false)
                return
            }
            boostBtn().hit(x, y) -> {
                boostIds += id
                input.boostOn = !input.boostOn
                haptics.buzz(8)
                swipes[id] = Swipe(x, y, t, zone = false)
                return
            }
            brakeBtn().hit(x, y) -> {
                brakeIds += id
                haptics.buzz(8)
                swipes[id] = Swipe(x, y, t, zone = false)
                return
            }
        }
        if (inSteerZone(x)) {
            when (s.control) {
                "tilt" -> brakeIds += id
                "stick", "drag" -> {
                    steerId = id
                    sx = x; sy = y
                    cur = 0f
                    input.steer = 0.0
                    input.touchPull = 0.0
                }
            }
            return
        }
        // the open right half: swipes turn, and holding it brakes
        swipes[id] = Swipe(x, y, t, zone = true)
        brakeIds += id
    }

    /** Finger [id] moved: steering drags, the joystick and swipe detection. */
    private fun move(id: Int, x: Float, y: Float, t: Long) {
        val s = settings
        if (id == steerId) {
            if (s.control == "stick") {
                val R = 62 * dp / s.steerSens.toFloat()
                var dx = x - sx; var dy = y - sy
                val l = hypot(dx, dy)
                if (l > R) { dx *= R / l; dy *= R / l }
                input.steer = Stick.steer(dx / R.toDouble(), dy / R.toDouble()); input.touchPull = Stick.pull(dx / R.toDouble(), dy / R.toDouble())
                cur = dx; sy0 = dy
            } else {
                val range = (width * 0.08f).coerceIn(55 * dp, 110 * dp) / s.steerSens.toFloat()
                var dx = x - sx
                // the anchor follows the finger if it overshoots, so reversing is instant
                if (dx > range) { sx = x - range; dx = range }
                if (dx < -range) { sx = x + range; dx = -range }
                cur = dx; input.steer = (dx / range).toDouble()
            }
            return
        }
        val sw = swipes[id] ?: return
        if (sw.done || !s.swipeTurn) return
        val dx = x - sw.x; val dy = y - sw.y
        // slow drags are not swipes
        if (t - sw.t > 380) {
            sw.x = x; sw.y = y; sw.t = t
            return
        }
        if (abs(dx) > 34 * dp && abs(dx) > abs(dy) * 1.3f) {
            sw.done = true
            if (dx > 0) input.snapsRight++ else input.snapsLeft++
            haptics.buzz(18)
            if (sw.zone) brakeIds -= id
            swipeFx = Triple(x, y, System.currentTimeMillis()); swipeDir = if (dx > 0) 1 else -1
        }
    }
    private var sy0 = 0f

    /** Finger [id] lifted: lets go of whatever it held. */
    private fun up(id: Int) {
        if (id == steerId) {
            steerId = -1
            input.steer = null
            input.touchPull = 0.0
            cur = 0f
        }
        brakeIds -= id; boostIds -= id; swipes -= id
    }

    // ------------------------------------------------------------------ keyboard and game controllers

    /** Keyboard and controller buttons. Returns true if the key was used. */
    fun key(code: Int, down: Boolean): Boolean {
        val first = down && code !in keys
        if (down) keys += code else keys -= code
        if (first) when (code) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> input.jumps++
            KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> input.items++
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_BUTTON_L1 -> input.snapsLeft++
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_BUTTON_R1 -> input.snapsRight++
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_BUTTON_START -> onPause()
        }
        fun k(vararg c: Int) = c.any { it in keys }
        input.keyLeft = k(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A)
        input.keyRight = k(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D)
        input.keyBoost = k(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_R2)
        input.keySlow = k(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S) || !analogTrigger && k(KeyEvent.KEYCODE_BUTTON_L2)
        return code in KNOWN
    }

    /**
     * A controller's left stick and left trigger: [px] steers (overriding touch while it's pushed),
     * and pulling back on [py] or squeezing [trigger] (0 to 1) slows down.
     */
    fun stick(px: Float, py: Float, trigger: Float) {
        val steer = Stick.steer(px.toDouble(), py.toDouble())
        // (steerId -2: a controller has the steering, until its stick is let go or a thumb takes over)
        if (steerId < 0) { steerId = if (steer != 0.0) -2 else -1; input.steer = steer.takeIf { it != 0.0 } }
        input.padPull = Stick.pull(px.toDouble(), py.toDouble())
        // many controllers also send the trigger as a button; once we know how far it's pulled, that's ignored
        if (trigger > 0.05f && !analogTrigger) { analogTrigger = true; if (KeyEvent.KEYCODE_BUTTON_L2 in keys) key(KeyEvent.KEYCODE_BUTTON_L2, false) }
        input.triggerPull = ((trigger - 0.05) / 0.8).coerceIn(0.0, 1.0)
    }

    // ------------------------------------------------------------------ drawing

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(238, 246, 255); textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
    }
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

    /** The sharp-turn flash: a see-through cyan arrow [size] wide that fades out quickly ([alpha] 1 to 0). */
    private fun flashArrow(c: Canvas, x: Float, y: Float, size: Float, dir: Int, alpha: Float) {
        val w = size / 2; val h = size * 0.34f
        val p = Path().apply {
            moveTo(x + dir * w * 0.55f, y)
            lineTo(x - dir * w * 0.45f, y - h); lineTo(x - dir * w * 0.45f, y + h)
            close()
        }
        fill.color = Color.argb((alpha * 0.4f * 255).toInt().coerceIn(0, 255), 49, 216, 255); c.drawPath(p, fill)
    }

    /** In training, shows how the control [a] works: a ghost thumb to copy, or a pulsing ring round the button. */
    private fun point(c: Canvas, a: Act, now: Long) {
        val stick = settings.control == "stick"
        val swing = sin(now % 2400 / 2400.0 * 2 * PI).toFloat()
        fun ring(b: Btn) {
            stroke.strokeWidth = 4 * dp; stroke.color = Color.argb((150 + 100 * swing).toInt(), 255, 122, 26)
            c.drawCircle(b.x, b.y, b.r + (7 + 4 * swing) * dp, stroke)
        }
        /** A thumb ([dx], [dy]) away from rest on the steering side, until the player's own is there. */
        fun thumb(dx: Float, dy: Float) {
            if (steerId >= 0) return
            val x = if (settings.mirror) width * 0.8f else width * 0.2f; val y = height * 0.62f
            stroke.strokeWidth = 2 * dp; stroke.color = Color.argb(130, 80, 225, 255); c.drawCircle(x, y, 62 * dp, stroke)
            fill.color = Color.argb(150, 255, 122, 26); c.drawCircle(x + dx * 45 * dp, y + dy * 45 * dp, 24 * dp, fill)
        }
        when (a) {
            Act.LEFT, Act.RIGHT -> if (settings.control != "tilt") thumb(swing, 0f)
            Act.SLOW -> if (stick) thumb(0f, abs(swing)) else ring(brakeBtn())
            Act.SHARP_LEFT, Act.SHARP_RIGHT -> {
                // across and back, in the open part of the turning side
                val k = now % 1100 / 1100f; val dir = if (now / 1100 % 2 == 0L) 1 else -1
                val x = if (settings.mirror) width * 0.34f else width * 0.66f
                flashArrow(c, x + dir * (k - 0.5f) * 110 * dp, height * 0.5f, 70 * dp, dir, 1.6f * (1 - k))
            }
            Act.BOOST -> ring(boostBtn())
            Act.JUMP -> ring(jumpBtn())
            Act.ITEM -> ring(itemBtn())
        }
        postInvalidateOnAnimation()
    }

    /** Draws the touch controls for the current steering style. */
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
        val flashing = now < flashUntil
        button(c, jumpBtn(), "JUMP", flashing && flashBtn == "jump", 15f, if (jumpReady) 1f else 0f, Color.argb(153, 94, 255, 193))
        button(c, boostBtn(), "BOOST", boostIds.isNotEmpty() || input.boostOn, 12f, charge, Color.argb(140, 255, 210, 74))
        button(c, brakeBtn(), "BRAKE", brakeIds.isNotEmpty(), 11f)
        val it = item
        if (it != null) {
            stroke.color = it.second
            stroke.strokeWidth = 3 * dp
            val b = itemBtn()
            c.drawCircle(b.x, b.y, b.r + 2 * dp, stroke)
        }
        button(c, itemBtn(), it?.first?.uppercase() ?: "—", flashing && flashBtn == "item", 10f)
        // pause
        val pr = pauseRect(); fill.color = Color.argb(150, 3, 9, 20); c.drawRoundRect(pr, 4 * dp, 4 * dp, fill)
        fill.color = Color.rgb(238, 246, 255)
        c.drawRect(pr.centerX() - 7 * dp, pr.centerY() - 8 * dp, pr.centerX() - 3 * dp, pr.centerY() + 8 * dp, fill)
        c.drawRect(pr.centerX() + 3 * dp, pr.centerY() - 8 * dp, pr.centerX() + 7 * dp, pr.centerY() + 8 * dp, fill)
        // swipe marker
        swipeFx?.let { (x, y, t0) ->
            val k = (now - t0) / 350f
            if (k < 1f) { flashArrow(c, x + swipeDir * k * 30 * dp, y, 46 * dp, swipeDir, 1 - k); postInvalidateOnAnimation() }
            else swipeFx = null
        }
        // in training, the control to try; otherwise a hint for the first seconds
        val show = pointAt
        if (show != null) point(c, show, now)
        else if (now < hintUntil) {
            val h = listOfNotNull(if (s.control == "stick") "PULL BACK TO SLOW DOWN" else "HOLD TO BRAKE", if (s.swipeTurn) "SWIPE TO TURN" else null).joinToString(" · ")
            val a = if (hintUntil - now > 1800) 190 else ((hintUntil - now) / 1800f * 190).toInt()
            text.textSize = 11 * dp
            text.color = Color.argb(a, 191, 233, 255)
            c.drawText(h, width / 2f, height * 0.38f, text)
            text.color = Color.rgb(238, 246, 255)
            postInvalidateDelayed(100)
        }
        if (flashing) postInvalidateDelayed(130)
    }

    companion object {
        private val KNOWN = setOf(KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_START)
    }
}
