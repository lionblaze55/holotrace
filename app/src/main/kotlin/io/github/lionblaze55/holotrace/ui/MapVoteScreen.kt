/*
 * Connects the session's map vote to the vote view (MapVote.kt): counts down the clock, plays the
 * tie spin with its sounds, and sends taps as votes.
 */
package io.github.lionblaze55.holotrace.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.match.MapVote
import io.github.lionblaze55.holotrace.core.match.TieSpin
import io.github.lionblaze55.holotrace.session.Session
import kotlinx.coroutines.delay

/** The map vote, drawn over whatever screen is showing. */
@Composable
fun MapVoteScreen(app: AppModel, s: Session, v: MapVote) {
    val maps = remember(v.cands) { v.cands.map { id -> Maps.info(id, v.race) } }
    val previews = remember(v.cands) { v.cands.map { id -> Maps.preview(id, v.race) } }

    // the ending: which card is lit, and when the spin has landed
    var stage by remember(v.cands) { mutableStateOf(VoteStage.VOTING) }
    var lit by remember(v.cands) { mutableIntStateOf(-1) }
    LaunchedEffect(v.winner) {
        val w = v.winner ?: return@LaunchedEffect
        if (v.tied.size > 1) {
            stage = VoteStage.SPINNING
            val hops = TieSpin.hops(v.tied.size, v.tied.indexOf(w))
            hops.forEachIndexed { i, (k, ms) ->
                lit = v.cands.indexOf(v.tied[k])
                app.audio.synth.sfx.hop(i.toFloat() / hops.size)
                if (i < hops.lastIndex) delay(ms)
            }
        }
        lit = v.cands.indexOf(w); stage = VoteStage.LANDED
        app.audio.synth.sfx.beep(true); app.haptics.buzz(30)
    }

    // the clock, counted down on this phone
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { withFrameMillis { now = SystemClock.elapsedRealtime() } } }

    MapVoteView(
        v, maps, previews, s.lobby.players.associate { it.id to it.name }, s.myId,
        Maps.poolLabel(s.lobby.mapPool), (s.voteEndsAt - now).coerceAtLeast(0), stage, lit,
    ) { id -> app.audio.synth.sfx.click(); s.castVote(id) }
}
