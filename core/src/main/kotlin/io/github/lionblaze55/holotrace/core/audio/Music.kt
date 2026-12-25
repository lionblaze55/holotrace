/*
 * The sequencer: it walks through a Song (Songs.kt) one sixteenth-note at a time and plays its
 * instruments. Everything here runs on the audio thread, called from Synth.render.
 *
 * The sound it's after is French house and electro: a short loop of chords and bass, ducked hard
 * by a four-on-the-floor kick so the whole track pumps, with a filter that opens slowly over the
 * loop until it bursts into the full mix. Leads are a "robot voice" (a saw pushed through two
 * moving vowel filters) and a wide stack of detuned saws.
 *
 * In a match the music has to sit under the riding for minutes without tiring or dropping out, the way the
 * Battle Grids soundtrack does. So once a piece has dropped it keeps a deep pulse (the undertow) and a light
 * tick going through every section, breakdowns included, and goes round from its loop point, not its opening.
 */
package io.github.lionblaze55.holotrace.core.audio

import io.github.lionblaze55.holotrace.core.audio.Synth.Bus
import kotlin.math.pow

internal class Music(private val s: Synth) {
    private var song: Song? = null
    private var kind: String? = null
    private var step = 0
    private var nextStep = 0L
    private var section = 0
    /** The last lead note's pitch and when it ended, so the next one can slide from it. */
    private var lastLead = 0f; private var lastLeadEnd = 0L
    private var vowel = 0

    /** The MIDI note of the home note of what's playing (D when nothing is). */
    val key: Int get() = song?.root ?: 38
    /** How far the kick pushes the rest of the music down. */
    val duck: Float get() = song?.duck ?: 1f

    /** Starts the piece called [name], or stops with null. Does nothing if it's already playing. */
    fun play(name: String?) {
        if (name == kind) return
        kind = name; song = name?.let { Songs.ALL[it] ?: Songs.ALL.getValue("menu") }
        step = 0
        section = 0
        nextStep = s.now + (0.15f * s.r).toLong()
        lastLeadEnd = 0
        val sg = song
        if (sg == null) { s.lpGoal = Synth.OPEN; s.hpGoal = Synth.SHUT } else {
            // the echo repeats every three sixteenths, the classic dotted delay
            s.echoDelay = (60f / sg.bpm / 4 * 3 * s.r).toInt()
            s.lpGoal = sg.form[0].lp; s.hpGoal = sg.form[0].hp
        }
    }

    /**
     * Jumps to the piece's first drop, if it hasn't got there yet. The game calls this on "GO", so
     * the build-up plays under the flyover and countdown and the drop lands with the start.
     */
    fun drop() {
        val sg = song ?: return
        val k = sg.form.indexOfFirst { it.impact }
        if (k < 0) return
        val at = sg.starts[k] * 16
        if (step < at) { step = at; nextStep = s.now }
    }

    /** Plays every step that starts before sample [until]. */
    fun sequence(until: Long) {
        val sg = song ?: return
        val stepLen = 60f / sg.bpm / 4
        while (nextStep < until) {
            val i = sg.place(step)
            section = sg.starts.indexOfLast { it <= i / 16 }
            // every second sixteenth plays a little late: the swing
            val t = (nextStep - s.now) / s.r + if (i % 2 == 1) sg.swing * stepLen else 0f
            Step(sg, sg.form[section], t, stepLen, bar = i / 16, s16 = i % 16, pos = i - sg.starts[section] * 16).run {
                sweep()
                drums()
                buildUp()
                bassLine()
                chords()
                arpeggio()
                lead()
            }
            nextStep += (stepLen * s.r).toLong()
            step++
        }
    }

    /**
     * One sixteenth of the piece and what plays on it: which layers do is up to the section ([sec]).
     * It starts [t] seconds from now and lasts [len]. It's sixteenth [s16] of [bar], and [pos] counts
     * sixteenths since the section began.
     */
    private inner class Step(val sg: Song, val sec: Section, val t: Float, val len: Float, val bar: Int, val s16: Int, val pos: Int) {
        val chord = sg.chords[(bar / sg.chordBars) % sg.chords.size]
        val root = sg.root + chord.bass
        /** Bars left in the section after this one. */
        val barsLeft = sec.bars - 1 - pos / 16
        /** A build ends with a breath of silence: the last half-bar has no kick and no bass. */
        val breath = sec.build && barsLeft == 0 && s16 >= 8

        fun has(layer: Char) = layer in sec.layers
        /** What a pattern, one letter per sixteenth, has for this step. */
        fun pat(p: String) = p[pos % p.length]

        /** The sweep filters move through the section. */
        fun sweep() {
            val frac = pos / (sec.bars * 16f)
            s.lpGoal = sec.lp * (sec.lpTo / sec.lp).pow(frac)
            s.hpGoal = sec.hp * (sec.hpTo / sec.hp).pow(frac)
        }

        fun drums() {
            if (pat(sg.kick) == 'x' && !breath) { if (has('k')) kick(t, sg.kickGain) else if (has('g')) s.pumpAt(t) }
            if (has('c') && pat(sg.clap) == 'x') clap(t)
            if (has('h')) when (pat(sg.hat)) {
                'c' -> hat(t, false, if (s16 % 4 == 0) 0.75f else 1f)
                'o' -> hat(t, true, 1f)
            }
            if (has('r')) shaker(t, if (s16 % 4 == 2) 1f else 0.55f)
            if (has('t') && !breath) tick(t, if (s16 % 4 == 0) 1f else if (s16 % 2 == 0) 0.7f else 0.5f, if (s16 % 2 == 0) -WIDE else WIDE)
            if (sec.impact && pos == 0) impact(t)
        }

        /** The riser and snare roll that lead into the next section. */
        fun buildUp() {
            if (!sec.build) return
            val riserBars = minOf(4, sec.bars)
            if (pos == (sec.bars - riserBars) * 16) riser(t, riserBars * 16 * len)
            // the roll: eighths, then sixteenths, getting louder
            val roll = when (barsLeft) {
                1 -> s16 % 4 == 0
                0 -> s16 >= 8 || s16 % 2 == 0
                else -> false
            }
            if (roll) snare(t, 0.3f + 0.7f * ((if (barsLeft == 1) 0 else 16) + s16) / 32f)
        }

        /** The undertow under each chord, and the bass line. */
        fun bassLine() {
            if (has('u') && s16 % 2 == 0) undertow(t, root, len * 2)
            if (!has('b') || breath) return
            val line = sg.bass[sec.bass % sg.bass.size]
            val note = pat(line)
            if (note == '.') return
            val up = when (note) { '8' -> 12; '5' -> 7; '7' -> 10; '3' -> chord.tones[0]; else -> 0 }
            // a note lasts until the next one, but no longer than three steps
            var steps = 1
            while (steps < 3 && line[(pos + steps) % line.length] == '.') steps++
            bass(t, root + up, len * (steps - 0.15f), sg.growl)
        }

        /** Stabs and pads. */
        fun chords() {
            if (has('s')) when (pat(sg.stab)) {
                'x' -> stab(t, voicing(sg, chord), len * 1.7f)
                'X' -> stab(t, voicing(sg, chord), len * 3.6f)
            }
            if (has('p') && s16 == 0 && bar % sg.chordBars == 0) pad(t, voicing(sg, chord), len * 16 * sg.chordBars)
        }

        /** The pattern's digits count up through the chord. */
        fun arpeggio() {
            if (!has('a')) return
            val note = pat(sg.arp)
            if (note == '.') return
            val k = note - '0'
            val up = (if (k % 4 == 0) 0 else chord.tones[minOf(k % 4 - 1, chord.tones.size - 1)]) + 12 * (k / 4)
            arp(t, root + 12 + up, len * 1.5f, if (s16 % 4 == 0) 1f else 0.7f, if (step % 2 == 0) -0.6f else 0.6f)
        }

        fun lead() {
            if (!has('l') && !has('z')) return
            val (notes, lens) = sg.melodies[sec.lead % sg.melodies.size]
            val k = pos % notes.size
            if (notes[k] < 0) return
            val m = sg.root + 24 + notes[k]
            val dur = len * lens[k] * 0.92f
            if (has('z')) saws(t, m, dur) else robot(t, m, dur)
        }
    }

    /**
     * The chord's notes, each moved by octaves to sit close to the same spot on the keyboard
     * (about two octaves above the bass), so one chord flows into the next without leaping.
     */
    private fun voicing(sg: Song, c: Chord): List<Int> {
        val centre = sg.root + 26
        return c.tones.map {
            var m = sg.root + c.bass + it
            while (m < centre - 6) m += 12
            while (m >= centre + 6) m -= 12
            m
        }
    }

    // ------------------------------------------------------------------ instruments

    private fun osc(w: Wave, m: Int, cents: Float = 0f, level: Float = 1f) = Osc(w, Curve(midi(m)), cents, level)

    /** The kick: a sine that drops fast in pitch, with a click on the front. It ducks the rest of the music. */
    private fun kick(t: Float, gain: Float) {
        s.add(s.Voice(
            s.at(t), 0.26f, Bus.DRUMS, Curve(0.0001f).set(0f, 0.0001f).exp(0.002f, 0.55f * gain).exp(0.24f, 0.0001f),
            listOf(Osc(Wave.SINE, Curve(165f).set(0f, 165f).exp(0.1f, 46f))),
        ))
        s.add(s.Voice(s.at(t), 0.012f, Bus.DRUMS, s.env(0.001f, 0.14f * gain, 0.012f), emptyList(), Noise(s.rnd.nextInt()), Biquad(FilterType.BANDPASS, 1f, Curve(3200f))))
        s.pumpAt(t)
    }

    /** A clap: three quick bursts of noise and a tail. */
    private fun clap(t: Float) {
        val g = Curve(0.0001f).set(0f, 0.5f).exp(0.009f, 0.05f).set(0.011f, 0.46f).exp(0.02f, 0.05f).set(0.022f, 0.54f).exp(0.19f, 0.0001f)
        s.add(s.Voice(s.at(t), 0.19f, Bus.DRUMS, g, emptyList(), Noise(s.rnd.nextInt()), Biquad(FilterType.BANDPASS, 0.9f, Curve(1500f)), room = 0.25f))
        s.add(s.Voice(s.at(t), 0.08f, Bus.DRUMS, s.env(0.001f, 0.1f, 0.08f), emptyList(), Noise(s.rnd.nextInt()), Biquad(FilterType.HIGHPASS, 0f, Curve(5000f)), pan = 0.15f))
    }

    /** A snare, for the rolls in build-ups; [vel] 0..1 is how hard. */
    private fun snare(t: Float, vel: Float) {
        s.add(s.Voice(
            s.at(t), 0.13f, Bus.DRUMS, s.env(0.001f, 0.3f * vel, 0.13f), emptyList(), Noise(s.rnd.nextInt()),
            Biquad(FilterType.BANDPASS, 0.8f, Curve(1800f + 1400f * vel)), room = 0.2f,
        ))
        s.add(s.Voice(s.at(t), 0.08f, Bus.DRUMS, s.env(0.001f, 0.12f * vel, 0.08f), listOf(Osc(Wave.TRIANGLE, Curve(230f).set(0f, 230f).exp(0.07f, 150f)))))
    }

    private fun hat(t: Float, open: Boolean, vel: Float) {
        val d = if (open) 0.19f else 0.035f; val p = (if (open) 0.22f else 0.2f) * vel
        s.add(s.Voice(
            s.at(t), d, Bus.DRUMS, s.env(0.001f, p, d), emptyList(), Noise(s.rnd.nextInt()),
            Biquad(FilterType.HIGHPASS, 0f, Curve(if (open) 7000f else 8500f)), pan = if (open) -0.45f else 0.4f,
        ))
    }

    /** The tick: a tiny bright click on every sixteenth, hopping from side to side. It keeps the pace up when the kick is out. */
    private fun tick(t: Float, vel: Float, pan: Float) {
        s.add(s.Voice(
            s.at(t), 0.022f, Bus.DRUMS, s.env(0.001f, TICK * vel, 0.022f), emptyList(), Noise(s.rnd.nextInt()),
            Biquad(FilterType.BANDPASS, 2.5f, Curve(6200f)), pan = pan,
        ))
    }

    private fun shaker(t: Float, vel: Float) {
        s.add(s.Voice(
            s.at(t), 0.03f, Bus.DRUMS, s.env(0.004f, 0.06f * vel, 0.03f), emptyList(), Noise(s.rnd.nextInt()),
            Biquad(FilterType.BANDPASS, 2f, Curve(6000f)), pan = -0.3f,
        ))
    }

    /** The hit that opens a drop: a crash that rings out and a boom underneath. */
    private fun impact(t: Float) {
        s.add(s.Voice(s.at(t), 1.6f, Bus.DRUMS, s.env(0.002f, 0.17f, 1.6f), emptyList(), Noise(s.rnd.nextInt()), Biquad(FilterType.HIGHPASS, 0f, Curve(5500f)), room = 0.4f))
        s.add(s.Voice(s.at(t), 1.1f, Bus.DRUMS, s.env(0.004f, 0.4f, 1.1f), listOf(Osc(Wave.SINE, Curve(72f).set(0f, 72f).exp(0.9f, 33f)))))
    }

    /** The rush before a drop: noise sweeping up, getting louder, over [dur] seconds. */
    private fun riser(t: Float, dur: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(dur, 0.17f).exp(dur + 0.04f, 0.0001f)
        s.add(s.Voice(
            s.at(t), dur + 0.04f, Bus.DRUMS, g, emptyList(), Noise(s.rnd.nextInt()),
            Biquad(FilterType.BANDPASS, 2.5f, Curve(300f).set(0f, 300f).exp(dur, 9000f)), room = 0.2f,
        ))
    }

    /**
     * The undertow: a deep pulse under everything, so the bottom of the music never drops out. Each eighth it plays the
     * chord's bass note [m], moved down to sit between 46 and 92 Hz, with a quiet octave above it for speakers too small
     * to reach that. A note sags to half by the time the next one lands on top of it, so it throbs without ever stopping.
     */
    private fun undertow(t: Float, m: Int, dur: Float) {
        var n = m; while (midi(n) >= 92f) n -= 12
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.012f, UNDERTOW).exp(dur, UNDERTOW * 0.5f).exp(dur + 0.05f, 0.0001f)
        s.add(s.Voice(s.at(t), dur + 0.05f, Bus.BED, g, listOf(osc(Wave.SINE, n), osc(Wave.TRIANGLE, n + 12, level = 0.22f))))
    }

    /** The bass: a saw with a square an octave under it, through a filter that snaps shut. [growl] leaves it open and rougher. */
    private fun bass(t: Float, m: Int, dur: Float, growl: Boolean) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.006f, (if (growl) 0.2f else 0.25f)).set(dur * 0.7f, (if (growl) 0.16f else 0.19f)).exp(dur, 0.0001f)
        // the square an octave down is the weight; it's kept under the saw so the bass doesn't swamp the mix
        val oscs = if (growl) listOf(osc(Wave.SAW, m, -8f), osc(Wave.SAW, m, 9f), osc(Wave.SQUARE, m - 12, level = 0.45f))
            else listOf(osc(Wave.SAW, m), osc(Wave.SQUARE, m, 5f, 0.5f), osc(Wave.SQUARE, m - 12, level = 0.4f))
        val f = if (growl) Curve(2600f).set(0f, 2600f).exp(dur, 320f) else Curve(1300f).set(0f, 1300f).exp(dur, 170f)
        s.add(s.Voice(s.at(t), dur, Bus.PUMP, g, oscs, filter = Biquad(FilterType.LOWPASS, 8f, f)))
    }

    /** A chord stab: the chord on saws, plucked, once on each side a little out of tune with the other so it's wide. */
    private fun stab(t: Float, ms: List<Int>, dur: Float) {
        for (side in intArrayOf(-1, 1)) {
            val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.004f, 0.27f).exp(dur, 0.0001f)
            s.add(s.Voice(s.at(t), dur, Bus.PUMP, g, ms.map { osc(Wave.SAW, it, side * (5f + s.rnd.nextFloat() * 6f)) },
                filter = Biquad(FilterType.LOWPASS, 4f, Curve(6500f).set(0f, 6500f).exp(dur, 1200f)), echo = 0.12f, room = 0.15f, pan = side * 0.85f))
        }
    }

    /** A pad: the chord held on saws, swelling in and out, wide. */
    private fun pad(t: Float, ms: List<Int>, dur: Float) {
        for (side in intArrayOf(-1, 1)) {
            val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.4f, 0.065f).set(dur - 0.3f, 0.065f).exp(dur, 0.0001f)
            val f = Curve(700f).set(0f, 700f).lin(dur * 0.6f, 2200f).lin(dur, 900f)
            s.add(s.Voice(
                s.at(t), dur, Bus.PUMP, g, ms.map { osc(Wave.SAW, it, side * (4f + s.rnd.nextFloat() * 7f)) },
                filter = Biquad(FilterType.LOWPASS, 0f, f), room = 0.5f, pan = side * WIDE,
            ))
        }
    }

    /** One note of the arpeggio: a short bright pluck, bouncing side to side with an echo. */
    private fun arp(t: Float, m: Int, dur: Float, vel: Float, pan: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.003f, 0.25f * vel).exp(dur, 0.0001f)
        s.add(s.Voice(s.at(t), dur, Bus.PUMP, g, listOf(osc(Wave.SAW, m), osc(Wave.SQUARE, m, 6f)),
            filter = Biquad(FilterType.LOWPASS, 6f, Curve(5200f).set(0f, 5200f).exp(dur, 900f)), echo = 0.3f, pan = pan))
    }

    /**
     * The robot voice: a saw through two narrow filters set like the two resonances of a vowel,
     * which slide from one vowel to another as the note sounds. Notes that follow straight on
     * slide in pitch too.
     */
    private fun robot(t: Float, m: Int, dur: Float) {
        val f = midi(m); val start = s.at(t)
        val from = if (lastLead > 0 && start - lastLeadEnd < 0.06f * s.r) lastLead else f
        lastLead = f; lastLeadEnd = start + (dur * s.r).toLong()
        val a = VOWELS[vowel % VOWELS.size]; val b = VOWELS[(vowel + 1) % VOWELS.size]; vowel++
        for (k in 0..1) {
            val pitch = { Curve(from).set(0f, from).exp(0.05f, f) }
            val g = s.held(0.02f, if (k == 0) 0.42f else 0.32f, dur * 0.7f, dur * 0.28f)
            s.add(s.Voice(start, dur, Bus.LEAD, g, listOf(Osc(Wave.SAW, pitch(), -7f), Osc(Wave.SAW, pitch(), 7f)),
                filter = Biquad(FilterType.BANDPASS, 5f, Curve(a[k]).set(0f, a[k]).exp(dur * 0.8f, b[k])), echo = 0.3f, room = 0.3f, pan = if (k == 0) -0.2f else 0.2f))
        }
    }

    /** The wide lead: three saws a little out of tune on each side. */
    private fun saws(t: Float, m: Int, dur: Float) {
        for (side in intArrayOf(-1, 1)) {
            val g = s.held(0.012f, 0.1f, dur * 0.6f, dur * 0.38f)
            s.add(s.Voice(s.at(t), dur, Bus.LEAD, g, listOf(osc(Wave.SAW, m, side * 14f), osc(Wave.SAW, m, side * -4f), osc(Wave.SAW, m + 12, side * 9f)),
                filter = Biquad(FilterType.LOWPASS, 3f, Curve(5200f).set(0f, 5200f).exp(dur, 1700f)), echo = 0.35f, room = 0.3f, pan = side * 0.7f))
        }
    }

    private companion object {
        /** How far out to each side the widest parts sit (1 is hard left or right). */
        const val WIDE = 0.9f
        /** How loud the undertow and the tick are. */
        const val UNDERTOW = 0.24f
        const val TICK = 0.17f
        /** The two resonances (Hz) of "oh", "ah", "eh", "ee" and "oo", which the robot voice moves between. */
        val VOWELS = arrayOf(floatArrayOf(450f, 800f), floatArrayOf(800f, 1200f), floatArrayOf(500f, 1900f), floatArrayOf(320f, 2300f), floatArrayOf(350f, 700f))
    }
}
