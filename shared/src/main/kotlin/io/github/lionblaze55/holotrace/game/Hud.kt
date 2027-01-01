/*
 * What the HUD shows, worked out by the game thread and read by the UI. Each frame the engine
 * publishes a new [HudFrame]; the HUD composables only redraw the parts that changed.
 */
package io.github.lionblaze55.holotrace.game

import io.github.lionblaze55.holotrace.core.gfx.NameTag
import io.github.lionblaze55.holotrace.core.match.Lesson

/** A rider chip in the score row. */
data class Chip(val name: String, val color: Int, val value: String, val alive: Boolean, val me: Boolean)

/** A line in the kill feed, gone once the clock passes [until]. */
data class FeedLine(val id: Long, val text: String, val bold: String?, val color: Int, val until: Long)

/**
 * The big message in the middle of the screen ("3", "GO", "SHATTERED"). [small] is the line
 * above or below it; [id] changes each time a new message appears (for the pop animation).
 */
data class Center(val id: Long, val big: String, val small: String?, val until: Long)

/** Everything the minimap draws, in its own unit square coordinates (0..1). */
class MiniMap(
    /** Arena outline (x, y pairs) or the track's centre line, closed. */
    val outline: FloatArray,
    val isTrack: Boolean,
    /** Road width on the map (tracks). */
    val roadWidth: Float,
    /** Obstacles and decks as rectangles/circles: kind (0 box, 1 circle, 2 ramp deck, 3 deck), x, y, w, h. */
    val shapes: FloatArray,
    /** Wakes: for each rider, a polyline. */
    val wakes: List<Pair<Int, FloatArray>>,
    /** Riders: x, y, heading, me (1/0); and their colours. */
    val riders: FloatArray,
    val riderColors: IntArray,
    /** Pickups: x, y; and their colours. */
    val pickups: FloatArray,
    val pickupColors: IntArray,
    /** The arena has started closing in. */
    val shrinking: Boolean,
)

/** Where training is up to: see core/match/Training.kt. [number] counts from 1. */
data class LessonHud(val lesson: Lesson, val number: Int, val count: Int, val progress: Float, val now: Boolean)

/** One frame's HUD. */
data class HudFrame(
    val title: String = "",
    val status: String = "",
    val warn: Boolean = false,
    val chips: List<Chip> = emptyList(),
    /** Speed in km/h. */
    val speed: Int = 0,
    /** Boost charge 0..1. */
    val charge: Float = 0f,
    val item: String? = null, val itemColor: Int = 0,
    val jumpReady: Boolean = true,
    val center: Center? = null,
    val feed: List<FeedLine> = emptyList(),
    val map: MiniMap? = null,
    /** A white (or coloured) flash over the screen: colour and strength 0..1, and when it started. */
    val flash: Triple<Int, Float, Long>? = null,
    val fps: String? = null,
    val lesson: LessonHud? = null,
    val tags: List<NameTag> = emptyList(),
    /** The drawing buffer size, to place name tags on the screen. */
    val bufW: Int = 1, val bufH: Int = 1,
)
