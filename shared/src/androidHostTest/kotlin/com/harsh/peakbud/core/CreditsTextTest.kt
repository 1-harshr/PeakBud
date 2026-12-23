package com.harsh.peakbud.core

import com.harsh.peakbud.data.regions.CreditsText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditsTextTest {
    private val raw = """
        PeakBud Kedarkantha trek · catalog version 1
        Terrain: Mapzen/Tilezen Skadi, 1 arc-second HGT, WGS84 / EGM96.
        Global SRTM and GMTED2010 terrain data courtesy of the U.S. Geological Survey.
        Source and attribution: https://github.com/tilezen/joerd/blob/master/docs/attribution.md
        Terrain tiles may combine SRTM and other source data; not labelled NASA SRTMGL1 v003.
        Verified tile downloads: 2026-12-22. Source bytes are pinned by SHA-256 in this app.
        Peak names/coordinates: GeoNames, https://www.geonames.org/ (CC BY 4.0).
        https://download.geonames.org/export/dump/IN.zip  SHA-256 55364f1fa6518da18efdb077425193cd2702bb69321fec6295615ceb552b69de
        Tile source URLs:
        https://s3.amazonaws.com/elevation-tiles-prod/skadi/N30/N30E077.hgt.gz

        # Attribution
        ***Required attribution:*** see [Data Sources](data-sources.md) and [ODbL](https://opendatacommons.org/licenses/odbl/)
        ```
        code block
        ```
        Peak-name service completed: false
    """.trimIndent()

    @Test fun keepsCreditsAndDropsBookkeeping() {
        val text = CreditsText.readable(raw)
        assertTrue(text, text.contains("courtesy of the U.S. Geological Survey"))
        assertTrue(text, text.contains("GeoNames, https://www.geonames.org/ (CC BY 4.0)"))
        assertTrue(text, text.contains("Required attribution: see Data Sources and ODbL (https://opendatacommons.org/licenses/odbl/)"))
        for (gone in listOf("SHA-256", "55364f", ".hgt.gz", "catalog version", "not labelled", "```", "code block", "# ", "***", "completed: false", "Tile source URLs"))
            assertFalse("$gone in:\n$text", text.contains(gone))
    }

    @Test fun collapsesBlankRuns() {
        assertEquals("a\n\nb", CreditsText.readable("a\n\n\n\nb\n\n"))
    }
}
