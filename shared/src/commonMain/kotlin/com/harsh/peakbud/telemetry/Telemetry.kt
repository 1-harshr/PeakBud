package com.harsh.peakbud.telemetry

import kotlin.concurrent.Volatile

/** Where telemetry goes: Firebase on Android (set by the app module), the console elsewhere. */
interface TelemetryBackend {
    fun setEnabled(enabled: Boolean) {}
    fun log(message: String)
    fun event(name: String, params: List<Pair<String, Any?>>) {}
    fun error(where: String, error: Throwable)
    fun key(name: String, value: String) {}
}

/** Prints breadcrumbs and errors; used until a platform installs its own backend. */
object ConsoleTelemetry : TelemetryBackend {
    override fun log(message: String) = println("PeakBud: $message")
    override fun error(where: String, error: Throwable) = println("PeakBud: $where: ${error.stackTraceToString()}")
}

/**
 * One place for logging, usage events and crash reporting.
 *
 * Everything goes to the platform log in debug builds. When Firebase is configured (Android and iOS), breadcrumbs and
 * non-fatal errors go to Crashlytics and events go to Analytics, but only while the user's "Send crash reports and
 * usage" setting is on. Never pass coordinates or other personal data here; as a safety net, every string that passes
 * through is [scrub]bed of the place codes in "around you" area ids, which encode where the user stood.
 */
object Telemetry {
    @Volatile var backend: TelemetryBackend = ConsoleTelemetry

    /** Follows the user's consent. Firebase persists the choice, so crashes early in the next launch are covered too. */
    fun setEnabled(enabled: Boolean) {
        backend.setEnabled(enabled)
        log("diagnostics ${if (enabled) "on" else "off"}")
    }

    /** Breadcrumb attached to the next crash or non-fatal report. */
    fun log(message: String) = backend.log(scrub(message))

    /** Usage event. Names and keys: lowercase snake_case, at most 40 characters. */
    fun event(name: String, vararg params: Pair<String, Any?>) {
        val clean = params.map { (key, value) -> key to (if (value is String) scrub(value) else value) }
        log("event $name ${clean.joinToString { "${it.first}=${it.second}" }}")
        backend.event(name, clean)
    }

    /** Firebase Analytics' screen_view event. */
    fun screen(name: String) = event("screen_view", "screen_name" to name)

    /** Something went wrong but the app recovered. Shows in Crashlytics as a non-fatal issue. */
    fun error(where: String, error: Throwable) = backend.error(scrub(where), scrubbed(error))

    fun key(name: String, value: String) = backend.key(name, scrub(value))

    /**
     * An "around you" area's id is built from the user's position ("nearby-n3012-e07945", about 1 km), and it also
     * appears in file paths and in far views of that area ("far-nearby-…"). Telemetry keeps only the kind: "nearby".
     */
    private val placeCode = Regex("""nearby-[ns]\d{3,}-[ew]\d{3,}""")
    fun scrub(text: String): String = placeCode.replace(text, "nearby")

    /** [error] itself if nothing in it names a place; otherwise a plain stand-in with the place codes removed. */
    internal fun scrubbed(error: Throwable): Throwable {
        val trace = error.stackTraceToString()
        return if (!placeCode.containsMatchIn(trace)) error
            else ScrubbedError(scrub("${error::class.simpleName}: ${error.message}"), scrub(trace))
    }
}

/** Stands in for an error whose message or causes named a place: same type name and text, place codes removed. */
class ScrubbedError(message: String, val scrubbedTrace: String) : Exception(message) {
    override fun toString(): String = scrubbedTrace
}
