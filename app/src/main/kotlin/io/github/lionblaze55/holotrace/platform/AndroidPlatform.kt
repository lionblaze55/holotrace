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
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import io.github.lionblaze55.holotrace.BuildConfig
import io.github.lionblaze55.holotrace.net.AndroidRtc
import io.github.lionblaze55.holotrace.update.AppUpdater
import kotlinx.coroutines.Dispatchers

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

    override fun hearBroadcasts(): AutoCloseable {
        val lock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("holotrace")
        lock?.setReferenceCounted(false); lock?.acquire()
        return AutoCloseable { lock?.release() }
    }

    override val rtc = AndroidRtc(ctx)

    override val version: String get() = BuildConfig.VERSION_NAME
    override val updates = true
    override val lastUpdateCheck: String? get() = AppUpdater.lastChecked(ctx).takeIf { it > 0 }?.let { DateUtils.getRelativeTimeSpanString(it).toString() }
    override suspend fun newerRelease() = AppUpdater.newer(ctx)
    override suspend fun update(r: Release, progress: (Float) -> Unit) = AppUpdater.install(ctx, AppUpdater.download(ctx, r, progress))
}
