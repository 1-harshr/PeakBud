package com.harsh.peakbud.platform

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.harsh.peakbud.telemetry.Telemetry
import java.lang.ref.WeakReference

/**
 * A data-sync foreground service that runs while a user-started download does, with its progress in a notification.
 * Android cuts a background app off the network (and may freeze or kill it) unless something like this runs, so
 * without it a download stalls the moment the person switches apps and fails with a timeout a minute later.
 *
 * The download itself stays in the app's view model; this service only keeps the process in the foreground. All calls
 * come from the main thread.
 */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground first in every case: a service started this way that stops without it upsets Android.
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, DownloadKeeper.notification(this),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }.onFailure { Telemetry.error("download service", it) }.isSuccess
        Telemetry.log("download service ${if (started) "in foreground" else "not started"}, ${DownloadKeeper.holders} open")
        DownloadKeeper.serviceStarted(started)
        // Not started, or the work already finished (a quick download): stop.
        if (!started || DownloadKeeper.holders == 0) stopSelf()
        // Not sticky: after a kill the app offers the download again on its next launch instead (see ActiveDownload).
        return START_NOT_STICKY
    }

    /** Android 15 limits data-sync services to 6 hours a day; past that the download can't be kept going. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadKeeper.serviceEnded()
        stopSelf()
    }

    override fun onDestroy() {
        DownloadKeeper.serviceEnded()
        super.onDestroy()
    }

    companion object { internal const val NOTIFICATION_ID = 0x5045 }
}

/** Starts and stops [DownloadService] for the [BackgroundWork] handles that are open, and tracks whether the app is in view. */
internal object DownloadKeeper {
    private const val CHANNEL = "downloads"
    private const val NOTIFICATION_ASKED = "notifications-asked"
    private lateinit var context: Context
    var holders = 0; private set
    private var running = false
    private var title = ""
    private var channelName = ""
    private var text = ""
    private var lastPost = 0L
    private val open = LinkedHashSet<Handle>()
    /** Activities started (on screen); zero when the app is in the background. */
    private var visible = 0
    private var resumed: WeakReference<Activity>? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun install(application: Application) {
        context = application
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { visible++ }
            override fun onActivityStopped(activity: Activity) {
                visible = (visible - 1).coerceAtLeast(0)
                // Out of sight with nothing keeping the work alive: Android will cut it off.
                if (visible == 0 && !running) open.forEach { it.exposed = true }
            }
            override fun onActivityResumed(activity: Activity) { resumed = WeakReference(activity) }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun begin(work: BackgroundWorkText): BackgroundWork {
        val handle = Handle()
        open += handle
        holders++
        title = work.title; channelName = work.channel; text = ""
        if (running) post(force = true)
        else if (holders == 1) start()
        return handle
    }

    private fun start() {
        askForNotifications()
        val started = runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
            .onFailure { Telemetry.error("start download service", it) }.isSuccess
        // Refused (the app is already in the background): the work runs only while the app is in view.
        if (!started && visible == 0) open.forEach { it.exposed = true }
    }

    fun serviceStarted(started: Boolean) {
        running = started && holders > 0
        if (!started && holders > 0 && visible == 0) open.forEach { it.exposed = true }
    }

    fun serviceEnded() {
        if (running && holders > 0) open.forEach { it.exposed = true }
        running = false
    }

    private fun stop() {
        running = false
        context.stopService(Intent(context, DownloadService::class.java))
        NotificationManagerCompat.from(context).cancel(DownloadService.NOTIFICATION_ID)
    }

    private fun update(line: String) {
        if (line == text) return
        text = line
        post(force = false)
    }

    /** Redraws the notification at most twice a second; Android drops updates that come faster. */
    private fun post(force: Boolean) {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPost < 500) return
        lastPost = now
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        runCatching { NotificationManagerCompat.from(context).notify(DownloadService.NOTIFICATION_ID, notification(context)) }
    }

    fun notification(context: Context): android.app.Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL, channelName.ifBlank { "Downloads" }, NotificationManager.IMPORTANCE_LOW))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text.ifBlank { null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .build()
    }

    /**
     * Android 13 and later show the progress notification only with permission. Asked once, at the first download;
     * declined, downloads still carry on in the background, just without the notification.
     */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = context.getSharedPreferences("download-service", Context.MODE_PRIVATE)
        if (prefs.getBoolean(NOTIFICATION_ASKED, false)) return
        val activity = resumed?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return
        prefs.edit().putBoolean(NOTIFICATION_ASKED, true).apply()
        ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0x5045)
    }

    private class Handle : BackgroundWork {
        var exposed = false
        private var finished = false
        override val interrupted: Boolean get() = exposed
        // Progress comes from the download's worker thread; the notification is managed on the main thread.
        // Any open handle may report: a chain (area, then its far view) holds an extra handle that never reports, and
        // requiring the reporter to be the newest one silenced the area part.
        override fun update(text: String) { main.post { if (!finished) DownloadKeeper.update(text) } }
        override fun finish() {
            if (finished) return
            finished = true
            open -= this
            holders--
            if (holders == 0) stop()
        }
    }
}

/** Opens [BackgroundWork] for Android's services: see [DownloadService]. */
internal fun androidBackgroundWork(text: BackgroundWorkText): BackgroundWork = DownloadKeeper.begin(text)
