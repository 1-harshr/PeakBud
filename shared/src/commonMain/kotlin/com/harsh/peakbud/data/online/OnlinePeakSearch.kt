package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.platform.*
import okio.Buffer
import okio.use

/** Finds OpenStreetMap peaks and volcanoes (Mount Fuji is only tagged as one) anywhere by name, from the public Photon service, for choosing a spot in online mode. */
class OnlinePeakSearch(private val http: HttpConnector = platformHttp()) {
    /** Peaks whose names resemble [query], best first. Blocking; throws when the service can't be reached. */
    fun find(query: String, checkpoint: () -> Unit = {}): List<AreaPlace> =
        http.open("$ENDPOINT?q=${formUrlEncode(query.take(100))}&osm_tag=natural:peak&osm_tag=natural:volcano&limit=$LIMIT&lang=en",
            mapOf("User-Agent" to "PeakBud/1.0 (online view)"), connectTimeoutMs = 8_000, readTimeoutMs = 8_000).use { connection ->
            require(connection.responseCode == 200) { "Peak search unavailable (${connection.responseCode})" }
            val output = Buffer()
            copyBounded(connection.body, output, MAX_RESPONSE_BYTES, checkpoint)
            parse(output.readUtf8())
        }

    companion object {
        private const val ENDPOINT = "https://photon.komoot.io/api/"
        private const val LIMIT = 8
        private const val MAX_RESPONSE_BYTES = 1_048_576L

        internal fun parse(text: String): List<AreaPlace> {
            val features = parseJsonObject(text).getJsonArray("features")
            return (0 until features.size).mapNotNull { index ->
                runCatching {
                    val feature = features.getJsonObject(index)
                    val properties = feature.getJsonObject("properties")
                    val position = feature.getJsonObject("geometry").getJsonArray("coordinates")
                    fun number(i: Int) = position[i].toString().toDouble()
                    val name = properties.optString("name").trim().take(200)
                    require(name.isNotEmpty())
                    AreaPlace(name, listOf("state", "country").map { properties.optString(it).trim() }.filter { it.isNotEmpty() }.joinToString(", "),
                        GeoPoint(number(1), number(0)))
                }.getOrNull()
            }
        }
    }
}
