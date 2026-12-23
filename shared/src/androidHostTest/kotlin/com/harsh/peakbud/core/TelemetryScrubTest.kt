package com.harsh.peakbud.core

import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.telemetry.TelemetryBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

/** "Around you" area ids encode where the user stood; none of it may reach telemetry. */
class TelemetryScrubTest {
    private val sent = mutableListOf<String>()
    private val previous = Telemetry.backend
    private val recorder = object : TelemetryBackend {
        override fun log(message: String) { sent += "log $message" }
        override fun event(name: String, params: List<Pair<String, Any?>>) { sent += "event $name $params" }
        override fun error(where: String, error: Throwable) { sent += "error $where ${error.message} ${error.stackTraceToString()}" }
        override fun key(name: String, value: String) { sent += "key $name $value" }
    }

    @After fun restore() { Telemetry.backend = previous }

    @Test fun placeCodesAreRemovedFromIdsAndPaths() {
        assertEquals("nearby", Telemetry.scrub("nearby-n3012-e07945"))
        assertEquals("far-nearby", Telemetry.scrub("far-nearby-s3312-w07045"))
        assertEquals("open /data/packs/nearby/peaks.db failed", Telemetry.scrub("open /data/packs/nearby-n0512-e10234/peaks.db failed"))
        assertEquals("kedarkantha", Telemetry.scrub("kedarkantha"))
    }

    @Test fun nothingSentCarriesThePlace() {
        Telemetry.backend = recorder
        val id = "nearby-n3012-e07945"
        Telemetry.event("region_open", "region" to id, "size_mb" to 12)
        Telemetry.key("region", "far-$id")
        Telemetry.log("view not calculated: $id")
        Telemetry.error("download $id", IllegalStateException("file /packs/$id/terrain.hgt", RuntimeException("in $id")))
        assertFalse(sent.joinToString("\n"), sent.any { "n3012" in it || "e07945" in it })
        assert(sent.any { "region=nearby" in it || "(region, nearby)" in it })
    }

    @Test fun errorsWithoutPlacesPassThroughUnchanged() {
        val error = IllegalStateException("disk full")
        assertSame(error, Telemetry.scrubbed(error))
    }
}
