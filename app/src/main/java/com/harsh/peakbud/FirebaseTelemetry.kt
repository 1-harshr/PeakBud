package com.harsh.peakbud

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.harsh.peakbud.telemetry.TelemetryBackend

/**
 * Logcat in debug builds; Crashlytics breadcrumbs and non-fatals plus Analytics events when Firebase is configured
 * (app/google-services.json present).
 */
class FirebaseTelemetry private constructor(private val analytics: FirebaseAnalytics?, private val crashlytics: FirebaseCrashlytics?) : TelemetryBackend {
    override fun setEnabled(enabled: Boolean) {
        analytics?.setAnalyticsCollectionEnabled(enabled)
        crashlytics?.isCrashlyticsCollectionEnabled = enabled
    }

    override fun log(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message)
        crashlytics?.log(message)
    }

    override fun event(name: String, params: List<Pair<String, Any?>>) {
        val bundle = Bundle().apply {
            params.forEach { (key, value) ->
                when (value) {
                    null -> Unit
                    is Int -> putLong(key, value.toLong())
                    is Long -> putLong(key, value)
                    is Double -> putDouble(key, value)
                    is Float -> putDouble(key, value.toDouble())
                    is Boolean -> putString(key, value.toString())
                    else -> putString(key, value.toString().take(100))
                }
            }
        }
        analytics?.logEvent(name, bundle)
    }

    override fun error(where: String, error: Throwable) {
        Log.w(TAG, where, error)
        crashlytics?.log(where)
        crashlytics?.recordException(error)
    }

    override fun key(name: String, value: String) { crashlytics?.setCustomKey(name, value) }

    companion object {
        private const val TAG = "PeakBud"

        fun create(context: Context): FirebaseTelemetry {
            val app = runCatching { FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context) }.getOrNull()
            if (app == null) {
                Log.i(TAG, "Firebase is not configured; logging to Logcat only")
                return FirebaseTelemetry(null, null)
            }
            return FirebaseTelemetry(FirebaseAnalytics.getInstance(context), FirebaseCrashlytics.getInstance().apply {
                setCustomKey("build_type", BuildConfig.BUILD_TYPE)
                setCustomKey("version", BuildConfig.VERSION_NAME)
            })
        }
    }
}
