/*
 * Renders Holotrace's menus with Robolectric and saves them as PNGs in app/build/screens/, for
 * looking at and for the website. The game view can't run under Robolectric (it needs a GPU), so
 * a still from the desktop preview stands behind the UI. Run with:
 *
 *     ./gradlew testDebugUnitTest -Pscreens --tests '*ScreenshotTest*'
 */
package io.github.lionblaze55.holotrace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.lionblaze55.holotrace.audio.AudioOut
import io.github.lionblaze55.holotrace.core.data.Campaign
import io.github.lionblaze55.holotrace.core.match.Lobby
import io.github.lionblaze55.holotrace.game.ControlsView
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.game.Haptics
import io.github.lionblaze55.holotrace.game.Tilt
import io.github.lionblaze55.holotrace.store.SaveStore
import io.github.lionblaze55.holotrace.ui.AppModel
import io.github.lionblaze55.holotrace.ui.CampaignScreen
import io.github.lionblaze55.holotrace.ui.GarageScreen
import io.github.lionblaze55.holotrace.ui.HoloTheme
import io.github.lionblaze55.holotrace.ui.LobbyScreen
import io.github.lionblaze55.holotrace.ui.MainMenu
import io.github.lionblaze55.holotrace.ui.MultiScreen
import io.github.lionblaze55.holotrace.ui.SettingsScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h360dp-land-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun model(): AppModel {
        val a = rule.activity
        val haptics = Haptics(a)
        val controls = ControlsView(a, Tilt(a), haptics)
        return AppModel(a, SaveStore(a), Engine(AudioOut(a), haptics, controls), AudioOut(a), haptics, controls)
    }

    private fun shoot(name: String, bg: String, content: @Composable () -> Unit) {
        val img = BitmapFactory.decodeStream(javaClass.classLoader!!.getResourceAsStream("$bg.png")).asImageBitmap()
        rule.setContent { HoloTheme { Box(Modifier.fillMaxSize()) { Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop); content() } } }
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun main() { val m = model(); shoot("main", "bg_garage") { MainMenu(m) } }
    @Test fun garage() { val m = model(); shoot("garage", "bg_garage") { GarageScreen(m) } }
    @Test fun campaign() { val m = model(); shoot("campaign", "bg_arena") { CampaignScreen(m) } }
    @Test fun cast() { val m = model(); m.campaignMode = "cast"; shoot("cast", "bg_arena") { CampaignScreen(m) } }
    @Test fun settings() { val m = model(); shoot("settings", "bg_arena") { SettingsScreen(m) } }
    @Test fun multiplayer() { val m = model(); shoot("multiplayer", "bg_arena") { MultiScreen(m) } }
    @Test fun lobby() {
        val m = model(); m.quickPlay()
        m.session!!.setLobby { it.withTeams(true) }
        shoot("lobby", "bg_arena") { LobbyScreen(m) }
    }

    @Suppress("unused") private val keep = listOf(Campaign.ARENA, Lobby())
}
