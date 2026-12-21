/*
 * The soundtrack, as data: five original pieces in a French-house and electro style. Each is a
 * loop of chords, a handful of one-bar patterns for the drums, bass, chord stabs and arpeggio,
 * a few melodies, and a form: the list of sections that says which layers play when and how the
 * sweep filter moves. Music.kt turns this into sound.
 *
 * To write a new piece, copy one, change the numbers, add it to [Songs.ALL] and play it with
 * Synth.music("its name"). The preview test (SynthTest) renders any piece to a file to listen to.
 *
 * How the patterns are written (each character is one sixteenth-note; 16 make a bar):
 *   kick, clap    x hit, . rest
 *   hat           c closed, o open, . rest
 *   bass          0 the chord's bass note, 8 an octave up, 5 a fifth up, 7 a seventh up, 3 the
 *                 chord's third, . rest
 *   stab          x a short chord, X a longer one, . rest
 *   arp           0-7 a note of the chord, counting up (4-7 are 0-3 an octave higher), . rest
 * Melodies are notes separated by spaces, each "step:length": the step of the key's minor scale
 * (0 the home note, 7 the one an octave up, a # after it raises it a semitone) and how many
 * sixteenths it lasts; "r:length" is a rest.
 */
package io.github.lionblaze55.holotrace.core.audio

/**
 * A chord: its [bass] note in semitones from the song's home note, and the [tones] above that
 * bass note that make up the chord (3 7 10 is a minor seventh, 4 7 11 a major seventh).
 */
internal class Chord(val bass: Int, vararg val tones: Int)

/**
 * One stretch of a song, [bars] long. [layers] says what plays, one letter each:
 *   k kick   g no kick, but the music still ducks in time ("ghost" kick)
 *   c clap   h hats   r shaker
 *   b bass   s chord stabs   p pad (held chords)   a arpeggio
 *   l the robot-voice lead   z the wide saw lead   (both play melody [lead])
 * The sweep filter's low-pass moves from [lp] to [lpTo] Hz across the section and its high-pass
 * from [hp] to [hpTo]. [bass] picks which bass pattern. [build] adds a snare roll and a riser and
 * leaves a breath of silence before the next section; [impact] opens with a crash and a boom.
 */
internal class Section(val bars: Int, val layers: String, val lp: Float = Synth.OPEN, val lpTo: Float = lp, val hp: Float = Synth.SHUT, val hpTo: Float = hp,
                       val bass: Int = 0, val lead: Int = 0, val build: Boolean = false, val impact: Boolean = false)

/**
 * A piece of music. [root] is the MIDI note of the home note in the bass's octave, [swing] how
 * late every second sixteenth plays (0 straight, 0.2 a lazy shuffle), [chordBars] how many bars
 * each chord lasts, [duck] how far the kick pushes the rest down (0.3 is a deep pump, 1 none),
 * [growl] a rougher bass.
 */
internal class Song(
    val bpm: Int, val root: Int, val swing: Float, val chordBars: Int, val chords: List<Chord>,
    val kick: String, val clap: String, val hat: String, val bass: List<String>, val stab: String, val arp: String,
    val leads: List<String>, val form: List<Section>, val duck: Float = 0.35f, val growl: Boolean = false, val kickGain: Float = 1f,
) {
    /** Each melody as (semitones above the home note, or -1 for nothing starting) and length, one entry per sixteenth. */
    val melodies: List<Pair<IntArray, IntArray>> = leads.map(::parse)
    /** The bar each section starts on, and the length of the whole piece in bars. */
    val starts: IntArray = IntArray(form.size).also { var b = 0; for (i in form.indices) { it[i] = b; b += form[i].bars } }
    val bars: Int = form.sumOf { it.bars }

    private fun parse(text: String): Pair<IntArray, IntArray> {
        val notes = ArrayList<Int>(); val lens = ArrayList<Int>()
        for (tok in text.trim().split(Regex("\\s+"))) {
            val (what, len) = tok.split(":"); val n = len.toInt()
            val semis = if (what == "r") -1 else { val sharp = what.endsWith("#"); val d = what.removeSuffix("#").toInt(); MINOR[d % 7] + 12 * (d / 7) + if (sharp) 1 else 0 }
            notes += semis; lens += n
            repeat(n - 1) { notes += -1; lens += 0 }
        }
        return notes.toIntArray() to lens.toIntArray()
    }

    companion object { val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10) }
}

internal object Songs {
    private const val FOUR = "x...x...x...x..."
    private const val BACKBEAT = "....x.......x..."

    /** Menus: slow and wide. A filtered arpeggio over held chords, a heartbeat kick, a robot voice far off. D minor. */
    private val standby = Song(96, 38, 0f, 2,
        listOf(Chord(0, 3, 7, 10, 14), Chord(-4, 4, 7, 11, 14), Chord(3, 4, 7, 11, 14), Chord(-2, 4, 7, 14)),
        kick = "x.........x.....", clap = "................", hat = "..c...c...c...c.",
        bass = listOf("0.......0.....8."), stab = "................", arp = "0.2.4.2.1.2.4.2.",
        leads = listOf("4:16 7:16 9:16 7:8 5:8 9:16 11:8 9:8 8:16 6:16"),
        form = listOf(
            Section(8, "pa", lp = 500f, lpTo = 1800f),
            Section(8, "pagr", lp = 1800f, lpTo = 4000f),
            Section(16, "pakrbl", lp = 4000f, lpTo = 7000f),
            Section(8, "pal", lp = 5000f, hp = 220f),
            Section(16, "pakrbhl", lp = 7000f),
            Section(8, "pag", lp = 6000f, lpTo = 500f),
        ), duck = 0.55f, kickGain = 0.55f)

    /** Arena: filtered-house. A chopped chord loop opens up over a pumping kick into an octave-jumping bass. A minor. */
    private val derez = Song(124, 45, 0.12f, 1,
        listOf(Chord(0, 3, 7, 10, 14), Chord(-4, 4, 7, 11, 14), Chord(-7, 3, 7, 10, 14), Chord(-5, 4, 7, 10, 16)),
        kick = FOUR, clap = BACKBEAT, hat = "c.o.c.o.c.o.c.oc",
        bass = listOf("0.80.0.8.080.058", "0...0...0...0.8.", "08.008.0.80.8.05"), stab = "..x..x....x..x..", arp = "0214031402140315",
        leads = listOf("4:6 5:2 4:8 2:6 3:2 2:8 3:6 4:2 5:8 4:8 6#:8",
            "11:3 9:3 7:2 9:4 r:4 9:3 7:3 5:2 7:4 r:4 10:3 9:3 7:2 5:4 r:4 8:3 6#:3 4:2 6#:4 8:4"),
        form = listOf(
            Section(8, "gsbh", lp = 260f, lpTo = 1600f, bass = 1),
            Section(8, "ksbha", lp = 1600f, lpTo = 9000f, bass = 1, build = true),
            Section(16, "kchbsa", impact = true),
            Section(8, "kchbsaz", lead = 1),
            Section(8, "gprl", lp = 3500f, hp = 300f, lead = 0),
            Section(8, "ksbhal", lp = 500f, lpTo = 9000f, hp = 300f, hpTo = 20f, bass = 1, lead = 0, build = true),
            Section(16, "kchbsaz", bass = 2, lead = 1, impact = true),
            Section(8, "kchbs", lp = 9000f, lpTo = 500f, bass = 1),
        ))

    /** Arena: electro. A growling bass riff and a clipped robot hook, heavier and slower. G minor. */
    private val gridlock = Song(118, 43, 0.08f, 1,
        listOf(Chord(0, 3, 7, 10, 15), Chord(0, 3, 7, 10, 15), Chord(-4, 4, 7, 11, 14), Chord(-2, 4, 7, 14)),
        kick = FOUR, clap = "....x.......x..x", hat = "c.o.c.o.c.occ.o.",
        bass = listOf("0.0.8.0.07.0.8.5", "00.08.0.00.07.08"), stab = "x.....x.....x...", arp = "0.2.4.2.0.2.4.3.",
        leads = listOf("0:2 r:2 0:2 2:2 r:2 3:2 2:2 r:2 0:2 r:2 0:2 2:2 r:2 4:2 3:2 2:2",
            "11:4 10:2 9:2 7:8 9:4 7:2 6:2 4:8 9:4 11:2 12:2 11:8 10:4 9:2 7:2 8:8"),
        form = listOf(
            Section(8, "kbh", lp = 400f, lpTo = 3000f),
            Section(8, "kcbhs", lp = 3000f, lpTo = 6000f),
            Section(4, "kcbhs", lp = 6000f, lpTo = 10000f, build = true),
            Section(16, "kchbsal", lead = 0, impact = true),
            Section(8, "kchbsaz", bass = 1, lead = 1),
            Section(8, "gpaz", lp = 2600f, hp = 250f, lead = 1),
            Section(8, "kbhal", lp = 500f, lpTo = 9000f, lead = 0, build = true),
            Section(16, "kchbsaz", bass = 1, lead = 1, impact = true),
            Section(8, "kbh", lp = 8000f, lpTo = 400f),
        ), growl = true)

    /** Races: a racing sixteenth-note arpeggio under big held chords and a slow heroic lead. C minor. */
    private val slipstream = Song(132, 48, 0f, 2,
        listOf(Chord(0, 3, 7, 14), Chord(-2, 4, 7, 14), Chord(-4, 4, 7, 11), Chord(-5, 4, 7, 10)),
        kick = FOUR, clap = BACKBEAT, hat = "c.o.c.o.c.o.c.o.",
        bass = listOf("0.0.0.0.0.0.0.80", "0.800.800.80.855"), stab = "x.......x..x....", arp = "0214021402140214",
        leads = listOf("4:12 7:4 9:8 8:8 8:12 6:4 8:8 10:8 9:12 7:4 9:8 11:8 8:12 6#:4 8:16",
            "4:8 3:4 2:4 4:8 r:8"),
        form = listOf(
            Section(8, "gap", lp = 500f, lpTo = 4000f),
            Section(8, "kahpb", lp = 4000f, lpTo = 7000f),
            Section(8, "kahpbs", lp = 7000f, lpTo = 11000f, build = true),
            Section(16, "kchbsapz", bass = 1, lead = 0, impact = true),
            Section(8, "gprl", lp = 4000f, hp = 220f, lead = 1),
            Section(8, "kahb", lp = 600f, lpTo = 9000f, build = true),
            Section(16, "kchbsapz", bass = 1, lead = 0, impact = true),
            Section(8, "kahp", lp = 9000f, lpTo = 500f),
        ))

    /** Races: disco-house. An octave bass under bouncing chord stabs, with a talking lead. F minor. */
    private val overclock = Song(128, 41, 0.14f, 1,
        listOf(Chord(0, 3, 7, 10, 14), Chord(-4, 4, 7, 11, 14), Chord(-7, 3, 7, 10), Chord(-5, 4, 7, 10, 13)),
        kick = FOUR, clap = BACKBEAT, hat = "c.o.c.o.c.o.ccoc",
        bass = listOf("0.8.0.8.0.8.0.8.", "0.8.0.850.8.0.87"), stab = "x..x..x..x..x.x.", arp = "4.2.1.2.4.2.1.0.",
        leads = listOf("0:3 2:3 4:2 7:8 5:3 7:3 9:2 7:8 3:3 5:3 7:2 9:8 4:3 6#:3 8:2 6#:4 4:4",
            "7:6 9:2 7:4 4:4 5:6 7:2 9:8 7:6 5:2 3:8 4:8 6#:4 8:4"),
        form = listOf(
            Section(8, "gsh", lp = 220f, lpTo = 1200f),
            Section(8, "ksbh", lp = 1200f, lpTo = 5000f),
            Section(4, "ksbha", lp = 5000f, lpTo = 10000f, build = true),
            Section(16, "kchbsa", bass = 1, impact = true),
            Section(16, "kchbsaz", bass = 1, lead = 1),
            Section(8, "gprl", lp = 3200f, hp = 280f, lead = 0),
            Section(8, "ksbhal", lp = 500f, lpTo = 9000f, hp = 280f, hpTo = 20f, lead = 0, build = true),
            Section(16, "kchbsaz", bass = 1, lead = 1, impact = true),
            Section(8, "ksbh", lp = 9000f, lpTo = 220f),
        ))

    /** Every piece by name: "menu", two for the arena, two for races. */
    val ALL: Map<String, Song> = linkedMapOf("menu" to standby, "arena" to derez, "arena2" to gridlock, "race" to slipstream, "race2" to overclock)
}
