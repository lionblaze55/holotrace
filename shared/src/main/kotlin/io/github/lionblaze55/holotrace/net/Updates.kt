/*
 * Finding newer releases of the game on GitHub and downloading them. Android and Linux share this;
 * what they do with the download is theirs (see Platform.update). AppModel decides when to look.
 */
package io.github.lionblaze55.holotrace.net

import io.github.lionblaze55.holotrace.platform.Release
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

object Updates {
    /** Where GitHub describes the latest release. Tests point this at a server of their own. */
    internal var latest = "https://api.github.com/repos/lionblaze55/holotrace/releases/latest"

    /** True if version [remote] is newer than [local], number by number (1.10.0 is newer than 1.9.2). A leading "v" is ignored. */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * The latest release, if it's newer than [installed] and has a file whose name ends in [file].
     * Throws if GitHub can't be reached.
     */
    suspend fun newer(installed: String, file: String): Release? = withContext(Dispatchers.IO) {
        fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content.orEmpty()
        val r = Json.parseToJsonElement(open(latest) { it.inputStream.bufferedReader().readText() }).jsonObject
        val version = r.str("tag_name").removePrefix("v")
        if (!isNewer(version, installed)) return@withContext null
        val a = r["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.str("name").endsWith(file) } ?: return@withContext null
        Release(version, cleanNotes(r.str("body")), a.str("browser_download_url"), a.str("size").toLongOrNull() ?: 0)
    }

    /**
     * Downloads [r] to [to], calling [progress] with 0 to 1 as it goes, and checks it against the
     * checksum published next to it. Throws if it can't, or if the two don't match.
     */
    suspend fun download(r: Release, to: File, progress: (Float) -> Unit) {
        val caller = currentCoroutineContext().minusKey(Job)
        withContext(Dispatchers.IO) {
            val sha = MessageDigest.getInstance("SHA-256")
            open(r.url) { conn ->
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.size
                to.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var shown = -1
                    while (true) {
                        val n = conn.inputStream.read(buf); if (n < 0) break
                        out.write(buf, 0, n); sha.update(buf, 0, n); done += n
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != shown) { shown = percent; withContext(caller) { progress(percent / 100f) } }
                    }
                }
            }
            val got = sha.digest().joinToString("") { "%02x".format(it) }
            val want = open(r.url + ".sha256") { it.inputStream.bufferedReader().readText() }.substringBefore(' ').trim()
            if (got != want) { to.delete(); throw IOException("The download doesn't match its checksum") }
        }
    }

    /**
     * Release notes as plain text: wrapped lines joined back up, markdown headings, bold and links
     * removed, and the install footer dropped (it's for people reading the release page).
     */
    fun cleanNotes(md: String): String {
        val lines = mutableListOf<String>()
        for (raw in md.lines()) {
            if (raw.trimStart().startsWith("**Install")) break
            val wrapped = raw.startsWith("  ") && raw.isNotBlank() && lines.isNotEmpty() && lines.last().isNotBlank()
            val t = raw.trim().trimStart('#').trim()
                .replace("**", "").replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
                .let { if (it.startsWith("- ") || it.startsWith("* ")) "• " + it.drop(2) else it }
            if (wrapped) lines[lines.lastIndex] = lines.last() + " " + t else lines += t
        }
        return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Opens [url], following redirects, and hands the connection to [use]. Throws on anything but success. */
    private inline fun <T> open(url: String, use: (HttpURLConnection) -> T): T {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "Holotrace (FOSS game; github.com/lionblaze55/holotrace)")
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            return use(conn)
        } finally { conn.disconnect() }
    }
}
