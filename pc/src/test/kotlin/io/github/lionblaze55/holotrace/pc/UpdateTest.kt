/*
 * Updating: finding a newer release, checking the download, and swapping the new version in on Linux.
 * GitHub is played by a small web server, and the game by a folder with a script in it.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.net.Updates
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateTest {
    private val tmp = createTempDirectory("holotrace-update").toFile()
    private val home = File(tmp, "game with a space")
    private val server = MockWebServer()
    private val github = Updates.latest

    @AfterTest fun tidy() { Updates.latest = github; server.shutdown(); tmp.deleteRecursively() }

    /** Makes a game folder whose launcher writes [version] to a file called started. */
    private fun game(at: File, version: String) {
        File(at, "bin").mkdirs(); File(at, "lib").mkdirs()
        File(at, "lib/version").writeText(version)
        File(at, "bin/holotrace").apply { writeText("#!/bin/sh\ncat lib/version > started\n"); setExecutable(true) }
    }

    /** A GitHub whose latest release is [version], with that version's Linux download on it. */
    private fun release(version: String, damaged: Boolean = false) {
        val build = File(tmp, "build"); game(File(build, "holotrace"), version)
        val tar = File(tmp, "new.tar.gz")
        ProcessBuilder("tar", "czf", tar.path, "-C", build.path, "holotrace").start().waitFor()
        val sum = MessageDigest.getInstance("SHA-256").digest(tar.readBytes()).joinToString("") { "%02x".format(it) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/latest" -> MockResponse().setBody("""{"tag_name":"v$version","body":"- **New.** Things\n  and more\n\n**Install:** no","assets":[
                    {"name":"Holotrace-$version.apk","browser_download_url":"${server.url("/apk")}","size":1},
                    {"name":"Holotrace-$version-linux-x64.tar.gz","browser_download_url":"${server.url("/tar")}","size":${tar.length()}}]}""")
                "/tar" -> MockResponse().setBody(Buffer().write(tar.readBytes().also { if (damaged) it[it.size / 2]++ }))
                "/tar.sha256" -> MockResponse().setBody("$sum  Holotrace-$version-linux-x64.tar.gz\n")
                else -> MockResponse().setResponseCode(404)
            }
        }
        Updates.latest = server.url("/latest").toString()
    }
    private fun find(installed: String) = runBlocking { Updates.newer(installed, "-linux-x64.tar.gz") }

    @Test fun comparesVersionsByNumber() {
        assertTrue(Updates.isNewer("v2.10.0", "2.9.4")); assertTrue(Updates.isNewer("3.0", "2.9.4"))
        assertFalse(Updates.isNewer("2.9.4", "2.9.4")); assertFalse(Updates.isNewer("2.9", "2.9.4"))
    }

    @Test fun findsANewerRelease() {
        release("9.0.0")
        val r = find("2.9.4")!!
        assertEquals("9.0.0", r.version); assertEquals("• New. Things and more", r.notes); assertTrue(r.url.endsWith("/tar"))
        assertNull(find("9.0.0"))
    }

    @Test fun swapsTheNewVersionInAndStartsIt() {
        game(home, "old"); File(home, "my notes.txt").writeText("keep me"); release("9.0.0")
        val shown = ArrayList<Float>()
        val u = Updater(home)
        runBlocking { u.prepare(find("2.9.4")!!) { shown += it } }
        assertEquals(1f, shown.last())
        assertEquals("old", File(home, "lib/version").readText(), "nothing changes until the game has closed")
        val running = ProcessBuilder("sleep", "0.7").start()
        val swap = u.restart(running.pid())
        assertEquals(0, swap.waitFor()); assertFalse(running.isAlive)
        assertEquals("9.0.0", File(home, "started").readText())
        assertEquals("keep me", File(home, "my notes.txt").readText())
        assertFalse(File(home, ".update").exists())
    }

    @Test fun aDamagedDownloadChangesNothing() {
        game(home, "old"); release("9.0.0", damaged = true)
        assertFailsWith<IOException> { runBlocking { Updater(home).prepare(find("2.9.4")!!) {} } }
        assertEquals("old", File(home, "lib/version").readText()); assertFalse(File(home, ".update").exists())
    }

    @Test fun theOldVersionGoesBackIfTheNewOneCannotBeMovedIn() {
        game(home, "old"); release("9.0.0")
        val u = Updater(home); runBlocking { u.prepare(find("2.9.4")!!) {} }
        File(home, ".update/holotrace/lib").deleteRecursively()
        assertEquals(0, u.restart(ProcessBuilder("true").start().apply { waitFor() }.pid()).waitFor())
        assertEquals("old", File(home, "started").readText())
    }
}
