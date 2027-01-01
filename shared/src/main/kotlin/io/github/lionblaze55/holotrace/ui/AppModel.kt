/*
 * The app's state above the screens: which screen is showing, the play session, the update
 * popup, and the links to the game engine, sound and save. Each platform's
 * start-up code makes one.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.match.Lesson
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.net.Lan
import io.github.lionblaze55.holotrace.net.Online
import io.github.lionblaze55.holotrace.net.RoomCode
import io.github.lionblaze55.holotrace.net.Updates
import io.github.lionblaze55.holotrace.platform.Buzzer
import io.github.lionblaze55.holotrace.platform.Platform
import io.github.lionblaze55.holotrace.platform.PlayerControls
import io.github.lionblaze55.holotrace.platform.Release
import io.github.lionblaze55.holotrace.platform.Sound
import io.github.lionblaze55.holotrace.session.Kind
import io.github.lionblaze55.holotrace.session.Session
import io.github.lionblaze55.holotrace.store.SaveStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The screens. */
enum class Screen { MAIN, GARAGE, CAMPAIGN, MULTI, LOBBY, SETTINGS, KEYS, HOWTO, PLAY }

class AppModel(val platform: Platform, val store: SaveStore, val engine: Engine, val audio: Sound, val haptics: Buzzer, val controls: PlayerControls) {
    val scope = CoroutineScope(SupervisorJob() + platform.ui)

    var screen by mutableStateOf(Screen.MAIN); private set
    var session by mutableStateOf<Session?>(null); private set
    /** A short message at the bottom of the screen. */
    var toast by mutableStateOf<Pair<String, Long>?>(null)
    /** The pause menu is open. */
    var paused by mutableStateOf(false)
    /** The main menu is asking whether to quit. */
    var quitting by mutableStateOf(false)
    /** A newer release found on GitHub, for the update popup. */
    var update by mutableStateOf<Release?>(null)
    /** The campaign tab last viewed. */
    var campaignMode by mutableStateOf("arena")

    val save get() = store.data

    /** Shows a toast for [ms] milliseconds. */
    fun say(msg: String, ms: Long = 2200) { toast = msg to System.currentTimeMillis() + ms }

    /** Goes to screen [s] (menus use the garage pedestal and the menu music as a backdrop). */
    fun go(s: Screen) {
        if (s == Screen.MAIN) audio.synth.sfx.back() else audio.synth.sfx.click()
        if (s == Screen.MAIN) endSession()
        screen = s
        if (s != Screen.PLAY) {
            val d = save.design
            engine.post {
                showroom(d)
                showroomSide(when (s) { Screen.GARAGE -> -1f; Screen.MAIN -> 1f; else -> 0f })
            }
            audio.synth.music("menu")
        }
        controls.active = s == Screen.PLAY && !paused
    }

    /** Changes settings and passes them to everything that uses them. */
    fun setSettings(f: (Settings) -> Settings) { store.update { it.copy(settings = f(it.settings)) }; applySettings() }

    /** Sends the saved settings to the screen, the engine, the controls and the sound. */
    fun applySettings() {
        val s = save.settings
        platform.refreshRate(s.highFps)
        engine.settings = s; controls.settings = s; haptics.enabled = s.haptics
        audio.synth.setVolumes(s.music.toFloat(), s.sfx.toFloat(), s.engine.toFloat(), s.volume.toFloat())
    }

    /** Your design changed in the garage: show it on the pedestal and tell the lobby. */
    fun designChanged(d: Design) {
        store.update { it.copy(design = d) }
        engine.post { showroom(d) }
        session?.myDesignChanged()
    }

    // ------------------------------------------------------------------ sessions

    private fun newSession(kind: Kind): Session {
        endSession()
        val s = Session(kind, platform, store, engine)
        session = s
        engine.onMatchOver = { r -> session?.matchOver(r); controls.active = false }
        engine.onTrained = { session?.trainingOver(); controls.active = false }
        return s
    }

    /** Quick play against bots: the offline lobby. */
    fun quickPlay() { newSession(Kind.OFFLINE).startQuickPlay(); go(Screen.LOBBY) }

    /** Starts the training ride. */
    fun train() {
        // no point teaching a swipe that's switched off
        val swipes = !platform.touch || save.settings.swipeTurn
        newSession(Kind.OFFLINE).train(Lesson.entries.filter { it != Lesson.SHARP || swipes }); startPlay()
    }

    /** Rides campaign event [id]. */
    fun playCampaign(mode: String, tier: Int, e: CampaignEvent) {
        newSession(Kind.OFFLINE).playCampaign(e, mode, tier); startPlay()
    }

    /** Hosts a room (online with a code, or on the LAN). */
    fun host(online: Boolean) {
        val s = newSession(Kind.HOST)
        if (online) { val code = RoomCode.make(); s.host { ev -> Online.Host(platform.rtc, code, ev) } }
        else s.host { ev -> Lan.Host(platform, save.name + "'s room", ev) }
        go(Screen.LOBBY)
    }

    /** Joins a room: [code] is a room code (online) or an address (LAN). */
    fun join(online: Boolean, code: String) {
        val s = newSession(Kind.CLIENT)
        s.join(code) { ev -> if (online) Online.Client(platform.rtc, code, ev) else Lan.Client(code, ev) }
        go(Screen.LOBBY)
    }


    /** Starts the lobby's match (host or offline). */
    fun startFromLobby() { val s = session ?: return; s.startFromLobby(); if (s.playing) startPlay() }

    /** Switches to the play screen. */
    fun startPlay() {
        paused = false
        screen = Screen.PLAY
        controls.active = true
        controls.reset()
    }

    /** Pauses or unpauses (offline matches stop; online ones keep running behind the menu). */
    fun setPause(p: Boolean) {
        if (screen != Screen.PLAY || session?.over == true) return
        paused = p; controls.active = !p
        engine.post { setPaused(p) }
    }

    /** Leaves the session: closes rooms and connections. */
    fun endSession() {
        session?.close()
        session = null
        paused = false
        controls.active = false
    }

    /** Android's back button, or Esc. Returns true if the app used it. */
    fun back(): Boolean {
        when (screen) {
            Screen.MAIN -> { if (!quitting) return false; quitting = false }
            Screen.PLAY -> { if (session?.trained == true) go(Screen.MAIN) else setPause(!paused); return true }
            Screen.LOBBY -> { val k = session?.kind; endSession(); go(if (k == Kind.OFFLINE) Screen.MAIN else Screen.MULTI) }
            Screen.GARAGE -> go(if (session != null) Screen.LOBBY else Screen.MAIN)
            Screen.KEYS -> go(Screen.SETTINGS)
            else -> go(Screen.MAIN)
        }
        return true
    }

    /** Looks for a newer version as the game opens, if that's on in Settings and it hasn't looked for a few hours (GitHub allows 60 requests an hour). */
    fun autoCheckUpdates() {
        if (platform.updateFile != null && save.settings.autoUpdate && System.currentTimeMillis() - save.updateCheck > 6 * 3_600_000L) checkUpdates(false)
    }

    /** Checks GitHub for a newer version; [manual] reports "up to date" and errors too. */
    fun checkUpdates(manual: Boolean) {
        val file = platform.updateFile ?: return
        scope.launch {
            try {
                val r = Updates.newer(platform.version, file)
                store.update { it.copy(updateCheck = System.currentTimeMillis()) }
                if (r != null) update = r else if (manual) say("You have the latest version")
            } catch (e: Exception) { if (manual) say("Couldn't reach GitHub") }
        }
    }
}
