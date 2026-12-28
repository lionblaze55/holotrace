/*
 * Keeps the wiki and the comments honest without anyone having to remember to check them.
 */
package io.github.lionblaze55.holotrace.core

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.MapSize
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.sim.Track
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DocsTest {
    /** The repository's root folder, wherever the tests are run from. */
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "docs").isDirectory }

    /** The skyway table in docs/Modes-and-maps.md has every track at its real size. */
    @Test fun wikiListsEverySkywayAtItsRealSize() {
        val page = File(root, "docs/Modes-and-maps.md").readText()
        val byLength = Tracks.ALL.sortedBy { Track(it).len }
        val third = byLength.size / 3
        val wrong = byLength.mapIndexedNotNull { i, t ->
            val size = if (i < third) MapSize.SMALL else if (i < byLength.size - third) MapSize.MEDIUM else MapSize.LARGE
            "| ${t.name} | ${size.label} |".takeIf { it !in page }
        }
        assertTrue("docs/Modes-and-maps.md is missing these skyway rows: $wrong", wrong.isEmpty())
    }

    /** The README says how many maps there are. */
    @Test fun readmeCountsTheMaps() {
        val words = listOf("Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen", "Twenty")
        val count = "${words[Arenas.ALL.size - 10]} arenas and ${words[Tracks.ALL.size - 10].lowercase()} skyways"
        assertTrue("README.md should say \"$count\"", count in File(root, "README.md").readText())
    }

    /** The stats table in docs/Garage.md matches every cycle's real stat bars. */
    @Test fun wikiHasEveryCyclesRealStats() {
        val page = File(root, "docs/Garage.md").readText()
        val wrong = Cycles.ALL.map { c -> "| ${c.name} | " + Cycles.STATS.joinToString(" | ") { "${c[it.id]}" } + " |" }.filter { it !in page }
        assertTrue("docs/Garage.md is missing these rows: $wrong", wrong.isEmpty())
    }

    /** A doc comment straight after another has lost the code it described, usually because something was put between them. */
    @Test fun everyDocCommentSitsOnItsCode() {
        val orphan = Regex("""\*/\s*/\*\*""")
        val bad = listOf("core/src", "shared/src", "app/src", "pc/src", "desktop/src", "shots/src").flatMap { d ->
            File(root, d).walk().filter { it.extension == "kt" }.flatMap { f ->
                val s = f.readText()
                orphan.findAll(s).filter { !s.startsWith("package", it.range.last) }.map { "${f.relativeTo(root)}:${s.take(it.range.first).count { c -> c == '\n' } + 1}" }
            }
        }
        assertTrue("doc comments with nothing under them: $bad", bad.isEmpty())
    }
}
