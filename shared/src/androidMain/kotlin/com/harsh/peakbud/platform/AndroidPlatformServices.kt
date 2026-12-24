package com.harsh.peakbud.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.GeomagneticField
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.room.RoomDatabase
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.peaks.PeakDatabase
import com.harsh.peakbud.data.settings.AppSettings
import com.harsh.peakbud.device.AndroidDeviceReadings
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.device.DeviceReadings
import com.harsh.peakbud.device.PlaceNamer
import com.harsh.peakbud.device.PlaceSearch
import java.io.File
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.source

/** Android's services for the shared app. [context] should be the Application. */
class AndroidPlatformServices(context: Context) : PlatformServices {
    private val context = context.applicationContext
    init { (this.context as? android.app.Application)?.let(DownloadKeeper::install) }

    override fun beginBackgroundWork(text: BackgroundWorkText): BackgroundWork = androidBackgroundWork(text)

    override val storageDir: Path = this.context.noBackupFilesDir.toOkioPath()
    override val cacheDir: Path = this.context.cacheDir.toOkioPath()
    // The file Jetpack's preferencesDataStore("peakbud") used, so saved settings carry over.
    override val settingsFile: Path = File(this.context.filesDir, "datastore/${AppSettings.FILE_NAME}").toOkioPath()

    override fun databaseBuilder(): RoomDatabase.Builder<PeakDatabase> =
        Room.databaseBuilder<PeakDatabase>(context, context.getDatabasePath(PeakDatabase.FILE_NAME).absolutePath)

    override fun openAsset(path: String): BufferedSource = context.assets.open(path).source().buffer()

    override val deviceReadings: DeviceReadings by lazy { AndroidDeviceReadings(this.context) }
    override suspend fun placeName(point: GeoPoint): String? = PlaceNamer.name(context, point)
    override suspend fun searchPlaces(query: String): List<AreaPlace> = PlaceSearch.find(context, query)
    override fun magneticDeclination(latitude: Double, longitude: Double, altitudeM: Double, epochMs: Long): Double =
        GeomagneticField(latitude.toFloat(), longitude.toFloat(), altitudeM.toFloat(), epochMs).declination.toDouble()

    // The Google Services plugin turns app/google-services.json into string resources, "project_id" among them.
    override val catalogUrl: String? by lazy { com.harsh.peakbud.data.regions.RemoteCatalog.firebaseUrl(firebaseProjectId()) }
    @android.annotation.SuppressLint("DiscouragedApi")
    private fun firebaseProjectId(): String? =
        context.resources.getIdentifier("project_id", "string", context.packageName).takeIf { it != 0 }?.let(context::getString)
    override val appVersion: String? by lazy { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
    override fun formatTime(epochMs: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(Date(epochMs))
    override fun formatDate(epochMs: Long): String = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(Date(epochMs))

    override fun hasPermission(permission: AppPermission): Boolean = context.has(permission)
    override fun openAppSettings() = start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    override fun openLocationSettings() = start(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    override fun openEmail(address: String, subject: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(address)); putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }.isSuccess

    /** A geo: link for whichever map app is installed; the browser when there is none. PeakBud opens geo: links too, so it leaves itself out. */
    override fun openInMaps(point: GeoPoint, name: String) {
        val at = "${formatUs("%.6f", point.latitude)},${formatUs("%.6f", point.longitude)}"
        // Brackets end the label in "lat,lon(label)".
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=" + Uri.encode("$at(${name.replace('(', ' ').replace(')', ' ').trim()})")))
        val manager = context.packageManager
        val own = context.packageName
        val others = manager.queryIntentActivities(geo, 0).map { it.activityInfo }.filter { it.packageName != own }
        val usual = manager.resolveActivity(geo, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        when {
            others.isEmpty() -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(at))))
            others.size == 1 -> start(geo.setPackage(others.single().packageName))
            others.any { it.packageName == usual } -> start(geo.setPackage(usual))
            else -> {
                val mine = manager.queryIntentActivities(geo, 0).map { it.activityInfo }.filter { it.packageName == own }
                    .map { android.content.ComponentName(it.packageName, it.name) }.toTypedArray()
                start(Intent.createChooser(geo, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, mine))
            }
        }
    }

    private fun start(intent: Intent) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
    }

    /** Saves the drawn skyline with a caption strip ("PeakBud · place · direction · date") and opens the share sheet. */
    override suspend fun shareImage(image: ImageBitmap, caption: String) {
        val file = withContext(Dispatchers.IO) {
            // The captured layer may be a hardware bitmap; copy it so it can be drawn into a software canvas.
            val view = image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            val strip = (view.width * .09f).toInt()
            val out = Bitmap.createBitmap(view.width, view.height + strip, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawColor(0xFF1F3A2E.toInt())
                drawBitmap(view, 0f, 0f, null)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = strip * .36f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
                val pad = strip * .35f
                val text = android.text.TextUtils.ellipsize(caption, android.text.TextPaint(paint), view.width - pad * 2, android.text.TextUtils.TruncateAt.END).toString()
                drawText(text, pad, view.height + strip / 2f - (paint.ascent() + paint.descent()) / 2, paint)
            }
            view.recycle()
            File(context.cacheDir, "shared").apply { mkdirs() }.resolve("peakbud-view.png").also { f -> f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }; out.recycle() }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, caption)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Into Pictures/PeakBud through MediaStore, which needs no permission from Android 10. Older phones: share only. */
    override suspend fun savePhoto(image: ImageBitmap): Boolean = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return@withContext false
        val media = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "PeakBud_${System.currentTimeMillis()}.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/PeakBud")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(media, values) ?: return@withContext false
        try {
            val written = resolver.openOutputStream(uri)?.use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it) } ?: false
            if (!written) { resolver.delete(uri, null, null); return@withContext false }
            values.clear(); values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    override suspend fun sharePhoto(image: ImageBitmap, caption: String) {
        val file = withContext(Dispatchers.IO) {
            File(context.cacheDir, "shared").apply { mkdirs() }.resolve("peakbud-photo.jpg")
                .also { f -> f.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it) } }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, caption)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
