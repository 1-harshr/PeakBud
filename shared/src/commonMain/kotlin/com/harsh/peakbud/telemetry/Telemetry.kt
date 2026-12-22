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
 * Everything goes to the platform log in debug builds. On Android, when Firebase is configured (app/google-services.json
 * present), breadcrumbs and non-fatal errors go to Crashlytics and events go to Analytics, but only while the user's
 * "Send crash reports and usage" setting is on. Never pass coordinates or other personal data here.
 */
object Telemetry {
    @Volatile var backend: TelemetryBackend = ConsoleTelemetry

    /** Follows the user's consent. Firebase persists the choice, so crashes early in the next launch are covered too. */
    fun setEnabled(enabled: Boolean) {
        backend.setEnabled(enabled)
        log("diagnostics ${if (enabled) "on" else "off"}")
    }

    /** Breadcrumb attached to the next crash or non-fatal report. */
    fun log(message: String) = backend.log(message)

    /** Usage event. Names and keys: lowercase snake_case, at most 40 characters. */
    fun event(name: String, vararg params: Pair<String, Any?>) {
        log("event $name ${params.joinToString { "${it.first}=${it.second}" }}")
        backend.event(name, params.toList())
    }

    /** Firebase Analytics' screen_view event. */
    fun screen(name: String) = event("screen_view", "screen_name" to name)

    /** Something went wrong but the app recovered. Shows in Crashlytics as a non-fatal issue. */
    fun error(where: String, error: Throwable) = backend.error(where, error)

    fun key(name: String, value: String) = backend.key(name, value)
}
