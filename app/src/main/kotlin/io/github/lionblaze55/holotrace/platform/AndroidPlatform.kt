/*
 * The Android side of [Platform]: what the shared game asks of the phone.
 */
package io.github.lionblaze55.holotrace.platform

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.FileProvider
import io.github.lionblaze55.holotrace.BuildConfig
import io.github.lionblaze55.holotrace.net.AndroidRtc
import io.github.lionblaze55.holotrace.net.Updates
import kotlinx.coroutines.Dispatchers
import java.io.File

/** [onRefreshRate] changes its display mode. */
class AndroidPlatform(private val ctx: Activity, private val onRefreshRate: (high: Boolean) -> Unit) : Platform {
    private val main = Handler(Looper.getMainLooper())
    private val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    override val ui get() = Dispatchers.Main
    override fun post(delayMs: Long, f: () -> Unit) { main.postDelayed(f, delayMs) }

    override fun quit() = ctx.finishAndRemoveTask()
    override val touch = true
    override fun refreshRate(high: Boolean) = onRefreshRate(high)

    override var clipboard: String?
        get() = clip.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
        set(v) { clip.setPrimaryClip(ClipData.newPlainText("Holotrace", v.orEmpty())) }
    override val share = { text: String ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        ctx.startActivity(Intent.createChooser(send, "Share design").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val wifi get() = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    override fun hearBroadcasts(): AutoCloseable {
        val lock = wifi?.createMulticastLock("holotrace")
        lock?.setReferenceCounted(false); lock?.acquire()
        return AutoCloseable { lock?.release() }
    }

    @Suppress("DEPRECATION")   // the high performance mode is what phones before Android 10 have
    override fun quickWifi(): AutoCloseable {
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        val lock = wifi?.createWifiLock(mode, "holotrace")
        lock?.setReferenceCounted(false); lock?.acquire()
        return AutoCloseable { lock?.release() }
    }

    override val emblemFont = FontFamily(Font("emblems.ttf", ctx.assets))

    override val rtc = AndroidRtc(ctx)

    override val version: String get() = BuildConfig.VERSION_NAME

    override val updateFile = ".apk"
    /** Hands the new APK to Android's installer, which asks the player to confirm (and, the first time, to allow installs from Holotrace). */
    override suspend fun update(r: Release, progress: (Float) -> Unit) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val apk = File(dir, "Holotrace-${r.version}.apk")
        Updates.download(r, apk, progress)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
