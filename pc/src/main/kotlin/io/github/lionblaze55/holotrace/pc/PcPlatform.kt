/*
 * The Linux side of [Platform]: what the shared game asks of the computer.
 */
package io.github.lionblaze55.holotrace.pc

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import io.github.lionblaze55.holotrace.platform.Buzzer
import io.github.lionblaze55.holotrace.platform.Platform
import io.github.lionblaze55.holotrace.platform.Release
import io.github.lionblaze55.holotrace.platform.clockMs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.lwjgl.glfw.GLFW.glfwGetClipboardString
import org.lwjgl.glfw.GLFW.glfwSetClipboardString
import org.lwjgl.glfw.GLFW.glfwSetWindowShouldClose
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/** [win] is the GLFW window. */
class PcPlatform(private val win: Long) : Platform {
    /** Something to run on the main thread at [due] (see [clockMs]); [n] keeps things posted together in order. */
    private class Posted(val due: Long, val n: Long, val run: Runnable)
    private val posted = PriorityBlockingQueue<Posted>(16, compareBy({ it.due }, { it.n }))
    private val count = AtomicLong()

    /** Runs everything that's due. Called by the main loop every frame. */
    fun runPosted() {
        val now = clockMs(); val upTo = count.get()
        while (true) {
            val p = posted.peek() ?: return
            if (p.due > now || p.n >= upTo) return   // things posted from here on wait for the next frame
            posted.poll(); p.run.run()
        }
    }

    override val ui = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = add(0, block)
    }
    override fun post(delayMs: Long, f: () -> Unit) = add(delayMs, Runnable(f))
    private fun add(delayMs: Long, r: Runnable) { posted += Posted(clockMs() + delayMs, count.getAndIncrement(), r) }

    override fun quit() = glfwSetWindowShouldClose(win, true)   // ends the main loop
    override val touch = false
    override var clipboard: String?
        get() = glfwGetClipboardString(win)
        set(v) = glfwSetClipboardString(win, v.orEmpty())

    override val rtc get() = PcRtc

    override val emblemFont = FontFamily(Font("emblems.ttf"))
    override val version: String = System.getProperty("jpackage.app-version") ?: "dev"

    private val updater = Updater.forThisGame()
    override val updateFile = if (updater != null) "-linux-x64.tar.gz" else null
    /** Gets the new version ready, then closes the game so it can be swapped in and started. */
    override suspend fun update(r: Release, progress: (Float) -> Unit) { updater!!.prepare(r, progress); updater.restart(); quit() }
}

/** Computers don't vibrate. */
object NoBuzzer : Buzzer {
    override var enabled = false
    override fun buzz(ms: Int, strength: Float) {}
}
