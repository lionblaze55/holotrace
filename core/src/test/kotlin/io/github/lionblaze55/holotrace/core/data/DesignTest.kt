/* Designs arrive from saves, files and other phones; whatever comes in must become a valid design. */
package io.github.lionblaze55.holotrace.core.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesignTest {
    @Test fun junkBecomesDefaults() {
        val d = Design.normalize(mapOf("chassis" to "spaceship", "tail" to 7, "len" to 99.0, "body" to "prism", "trail" to "#050505", "glow" to "not a colour"))
        assertEquals("dart", d.chassis)
        assertEquals("stock", d.part("tail"))
        assertEquals(1.15, d.slider("len"), 1e-9)
        assertEquals("graphite", d.body)           // animated paints can't be body colours
        assertEquals("#ffffff", d.trail)          // very dark wakes are brightened (near-black goes all the way to white)
        assertNull(d["glow"])
    }

    @Test fun jsonRoundTrip() {
        val d = Design.DEFAULT.with(mapOf("chassis" to "glaive", "body" to "#224466", "tail" to "wing", "len" to 1.07, "helmet" to "blade"))
        val back = Design.fromJson(Json.parseToJsonElement(d.toJson().toString()))
        assertEquals(d, back)
    }

    @Test fun oldBuildBecomesBulk() {
        assertEquals(0.9, Design.normalize(mapOf("build" to "slim")).slider("bulk"), 1e-9)
    }
}
