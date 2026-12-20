/*
 * Keeps the save on disk (files/save.json) and in memory for the UI.
 */
package io.github.lionblaze55.holotrace.store

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lionblaze55.holotrace.core.match.SaveData
import java.io.File
import java.util.concurrent.Executors

class SaveStore(ctx: Context) {
    private val file = File(ctx.filesDir, "save.json")
    private val writer = Executors.newSingleThreadExecutor()

    /** The current save. Compose screens that read it recompose when it changes. */
    var data: SaveData by mutableStateOf(load())
        private set

    private fun load(): SaveData = if (file.exists()) SaveData.fromJson(runCatching { file.readText() }.getOrNull()) else SaveData.fresh()

    /** Changes the save and writes it to disk in the background (atomically: a temp file, then a rename). */
    fun update(f: (SaveData) -> SaveData) {
        val next = f(data)
        if (next == data) return
        data = next
        val text = next.toJson().toString()
        writer.execute {
            val tmp = File(file.parentFile, "save.json.tmp")
            runCatching { tmp.writeText(text); tmp.renameTo(file) }
        }
    }
}
