/*
 * Installing a new version on Linux. The download is unpacked into a folder inside the game's own, and once
 * the game has closed, a few lines of shell swap it in and start it again. (The game can't do that part
 * itself: it would be replacing the files it's running from.)
 *
 * Only the game's own two folders, bin and lib, are replaced. Anything else in there is left alone, and
 * the save is somewhere else entirely.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.net.Updates
import io.github.lionblaze55.holotrace.platform.Release
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Updates the game unpacked in [home], the folder with bin and lib in it. */
class Updater(private val home: File) {
    private val work = File(home, ".update")

    /** Downloads [r] and unpacks it, ready for [restart]. Throws if that fails, and the game stays as it is. */
    suspend fun prepare(r: Release, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        work.deleteRecursively(); if (!work.mkdir()) throw IOException("Can't write to $home")
        try {
            val file = File(work, "download.tar.gz")
            Updates.download(r, file, progress)
            val tar = ProcessBuilder("tar", "xzf", file.path, "-C", work.path).inheritIO().start().waitFor()
            if (tar != 0 || !File(work, "holotrace/bin/holotrace").canExecute()) throw IOException("The download couldn't be unpacked")
            file.delete()
        } catch (e: Exception) { work.deleteRecursively(); throw e }
    }

    /** Swaps the new version in and starts it, as soon as process [pid] has ended: this game, which should close now. */
    fun restart(pid: Long = ProcessHandle.current().pid()): Process =
        ProcessBuilder("sh", "-c", SWAP, "holotrace-update", pid.toString(), home.path).inheritIO().apply {
            // the launcher leaves itself a note here, and a new launcher that found it would think it was half started already
            environment().keys.removeAll { "JPACKAGE" in it }
        }.start()

    companion object {
        /** An updater for the running game, or null where it can't update itself: run from source, or from a folder it can't write to. */
        fun forThisGame(): Updater? {
            val launcher = File(System.getProperty("jpackage.app-path") ?: return null)
            val home = launcher.canonicalFile.parentFile?.parentFile ?: return null
            return if (listOf(home, File(home, "bin"), File(home, "lib")).all { it.canWrite() }) Updater(home) else null
        }

        /** Takes the process to wait for and the game's folder. If the new version can't be moved in, the old one goes back. */
        private val SWAP = """
            while kill -0 "$1" 2>/dev/null; do sleep 0.1; done
            cd "$2" || exit 1
            mkdir .update/old
            if ! { mv bin lib .update/old/ && mv .update/holotrace/bin .update/holotrace/lib . ; }; then
              for d in bin lib; do
                if [ -d .update/old/${'$'}d ]; then rm -rf "./${'$'}d"; mv ".update/old/${'$'}d" . ; fi
              done
            fi
            rm -rf ./.update
            exec bin/holotrace
        """.trimIndent()
    }
}
