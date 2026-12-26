/*
 * Draws app screens to PNG files on a computer, for checking a layout without a phone and for the
 * website. Each shot is a composable drawn by Compose for Desktop at a phone's landscape size, with
 * the animation clock moved forward so entrance animations have finished.
 *
 * The fonts are the computer's, not Android's, so text looks a little different from the phone.
 */
package io.github.lionblaze55.holotrace.shots

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.match.MapVote
import io.github.lionblaze55.holotrace.ui.Holo
import io.github.lionblaze55.holotrace.ui.HoloButton
import io.github.lionblaze55.holotrace.ui.HoloTheme
import io.github.lionblaze55.holotrace.ui.MainMenuView
import io.github.lionblaze55.holotrace.ui.CycleSheet
import io.github.lionblaze55.holotrace.core.data.Cycles
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lionblaze55.holotrace.ui.MapVoteView
import io.github.lionblaze55.holotrace.ui.VoteStage
import io.github.lionblaze55.holotrace.ui.emblemText
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher

/** A phone in landscape: 800 × 360 dp at 2.5× (2000 × 900 pixels). Set SHOTS_W / SHOTS_H (in dp) for other screens. */
private val W_DP = System.getenv("SHOTS_W")?.toInt() ?: 800
private val H_DP = System.getenv("SHOTS_H")?.toInt() ?: 360
private const val DENSITY = 2.5f

/** Runs the screens' animations on the thread that draws them. Left to itself Compose uses another one, and the two can lock up. */
private object OnThisThread : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }
    fun runWaiting() { repeat(waiting.size) { waiting.poll()?.run() } }
}

/** The game's emblem font, as the game itself loads it. */
private val emblems = FontFamily(Font(File("shared/src/main/assets/emblems.ttf")))

/** Draws [content] after [ms] milliseconds of animation and saves it as shots/out/[name].png. */
private fun shoot(name: String, ms: Long = 2500, content: @Composable () -> Unit) {
    val scene = ImageComposeScene((W_DP * DENSITY).toInt(), (H_DP * DENSITY).toInt(), Density(DENSITY), coroutineContext = OnThisThread) { HoloTheme(emblems) { content() } }
    val name = if (W_DP != 800 || H_DP != 360) "$name-${W_DP}x$H_DP" else name
    // step the clock so springs and fades settle
    var t = 0L
    while (t < ms * 1_000_000) {
        OnThisThread.runWaiting()
        scene.render(t).close()
        t += 16_000_000
    }
    val img = scene.render(t)
    val out = File("shots/out/$name.png").apply { parentFile.mkdirs() }
    out.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    scene.close()
    println("wrote $out")
}

/** A vote between [cands] with some votes in, at [stage] with card [lit] lit. */
@Composable
private fun vote(
    race: Boolean, cands: List<String>, votes: Map<String, String>, stage: VoteStage, lit: Int, tied: List<String> = emptyList(),
    winner: String? = null, pool: String = "all",
) {
    val v = MapVote(race, cands, listOf("me", "p1", "p2", "p3"), votes, winner = winner, tied = tied)
    MapVoteView(
        v, cands.map { Maps.info(it, race) }, cands.map { Maps.preview(it, race) },
        mapOf("me" to "Lion", "p1" to "Kestrel", "p2" to "Juno", "p3" to "Brick"), "me",
        Maps.poolLabel(pool), 9_400, stage, lit,
    ) {}
}

fun main(args: Array<String>) {
    System.setProperty("skiko.renderApi", "SOFTWARE")
    val want = args.toSet()
    fun on(n: String) = (want.isEmpty() || n in want) && want.none { it.startsWith("cards:") }
    val arenas = listOf("narrows", "lens", "terrace", "causeway")
    // longest skyway names, to check they fit
    val tracks = listOf("switchback", "glasswater", "lattice", "trefoil")
    if (on("menu")) shoot("menu") { MainMenuView("1.2.3", emblemText("♠", "Rider"), Holo.cyan, "Bastion") {} }
    // every emblem, as the garage's picker shows them
    if (on("emblems")) shoot("emblems") {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(Holo.bg).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in DesignSchema.EMBLEMS) HoloButton(e, small = true, primary = e == "♠", emblem = true) {}
        }
    }
    // the driving numbers for each cycle, as on the garage's Cycle tab
    if (on("cycles")) shoot("cycles") {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(Holo.bg).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (c in Cycles.ALL) Column(Modifier.width(180.dp)) { CycleSheet(c) }
        }
    }
    if (on("vote")) shoot("vote") { vote(false, arenas, mapOf("me" to "terrace", "p1" to "causeway", "p2" to "terrace"), VoteStage.VOTING, -1) }
    if (on("vote-tie")) shoot("vote-tie") {
        vote(
            false, arenas, mapOf("me" to "terrace", "p1" to "causeway", "p2" to "terrace", "p3" to "causeway"), VoteStage.SPINNING, 3,
            listOf("terrace", "causeway"), "terrace",
        )
    }
    if (on("vote-landed")) shoot("vote-landed") {
        vote(
            false, arenas, mapOf("me" to "terrace", "p1" to "causeway", "p2" to "terrace", "p3" to "causeway"), VoteStage.LANDED, 2,
            listOf("terrace", "causeway"), "terrace",
        )
    }
    if (on("vote-race")) shoot("vote-race") { vote(true, tracks, mapOf("p1" to "lattice"), VoteStage.VOTING, -1, pool = "all") }
    if (on("vote-all-sweep")) shoot("vote-all-sweep", ms = 350) {
        vote(false, Maps.candidates(false, "all"), mapOf("me" to "citadel", "p1" to "oval", "p2" to "citadel"), VoteStage.VOTING, -1)
    }
    if (on("vote-all")) shoot("vote-all") { vote(false, Maps.candidates(false, "all"), mapOf("me" to "citadel", "p1" to "oval", "p2" to "citadel"), VoteStage.VOTING, -1) }
    // cards:<id>,<id>,... draws those arenas as vote cards, for checking map drawings
    for (a in args.filter { it.startsWith("cards:") }) {
        val ids = a.removePrefix("cards:").split(",")
        shoot("cards-" + ids.joinToString("-")) { vote(false, ids, emptyMap(), VoteStage.VOTING, -1) }
    }
    System.exit(0)
}
