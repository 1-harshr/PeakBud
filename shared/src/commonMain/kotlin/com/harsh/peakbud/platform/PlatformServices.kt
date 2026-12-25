package com.harsh.peakbud.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.RoomDatabase
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.peaks.PeakDatabase
import com.harsh.peakbud.data.settings.AppSettings
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.device.DeviceReadings
import okio.BufferedSource
import okio.Path

/** What the shared app needs from the operating system. One instance per process, installed in [AppGraph]. */
interface PlatformServices {
    /** Private storage that is not backed up (Android's noBackupFilesDir). Regions and downloads live here. */
    val storageDir: Path
    /** Temporary files the system may clear (shared images). */
    val cacheDir: Path
    /** DataStore file for settings. */
    val settingsFile: Path
    /** Room builder for [PeakDatabase.FILE_NAME] in the platform's database directory. */
    fun databaseBuilder(): RoomDatabase.Builder<PeakDatabase>
    /** A file bundled with the app, such as "regions/catalog.json" (APK assets, iOS app bundle). */
    fun openAsset(path: String): BufferedSource

    val deviceReadings: DeviceReadings
    /** A short place name like "Yosemite Valley, California"; null offline or when the platform has no geocoder. */
    suspend fun placeName(point: GeoPoint): String?
    /** Places matching [query]; coordinates like "27.98, 86.92" also work offline. */
    suspend fun searchPlaces(query: String): List<AreaPlace>
    /** Degrees east of true north that magnetic north lies at this place and time. */
    fun magneticDeclination(latitude: Double, longitude: Double, altitudeM: Double, epochMs: Long): Double

    /**
     * Where areas published after this build are fetched from ([com.harsh.peakbud.data.regions.RemoteCatalog]): the
     * Firebase project's Hosting site, read from the app's Firebase config. Null when the build has none.
     */
    val catalogUrl: String? get() = null

    /** Keeps a download running while the app is in the background (see [BackgroundWork]). */
    fun beginBackgroundWork(text: BackgroundWorkText): BackgroundWork = NoBackgroundWork

    /** User-visible version, like "1.1". */
    val appVersion: String?
    /** A time of day in the phone's 12/24-hour style. */
    fun formatTime(epochMs: Long): String
    /** A medium-length date in the phone's language. */
    fun formatDate(epochMs: Long): String

    fun hasPermission(permission: AppPermission): Boolean
    fun openAppSettings()
    fun openLocationSettings()
    /** Shows [point] in the person's map app, labelled [name]. */
    fun openInMaps(point: GeoPoint, name: String) {}
    /** Opens the mail app; false when there is none. */
    fun openEmail(address: String, subject: String): Boolean
    /** [address] in the browser. */
    fun openWebPage(address: String)
    /** Opens the share sheet for a finished drawing as it is (PNG), with [caption] as its text. */
    suspend fun shareImage(image: ImageBitmap, caption: String)
    /** Saves a finished camera photo to the phone's gallery (Photos on iOS); false when it could not. */
    suspend fun savePhoto(image: ImageBitmap): Boolean = false
    /** The same for a camera photo (JPEG). */
    suspend fun sharePhoto(image: ImageBitmap, caption: String) = shareImage(image, caption)
}

/** A copy of [image] that can be drawn into an ordinary (software) canvas; Android's captured layers live on the GPU. */
expect fun softwareCopy(image: ImageBitmap): ImageBitmap

enum class AppPermission { LOCATION, CAMERA }

/** Process-wide singletons. Platforms call [install] before showing any UI. */
object AppGraph {
    private var installed: PlatformServices? = null
    val services: PlatformServices get() = installed ?: error("AppGraph.install was not called")
    val isInstalled: Boolean get() = installed != null

    fun install(services: PlatformServices) {
        if (installed == null) installed = services
    }

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.createWithPath(produceFile = { services.settingsFile })
    }
    val settings: AppSettings by lazy { AppSettings(dataStore) }
    val database: PeakDatabase by lazy { PeakDatabase.build(services.databaseBuilder()) }
}

val LocalPlatformServices = staticCompositionLocalOf<PlatformServices> { AppGraph.services }

/** Asks for [permission] when the returned function is called; [onResult] receives whether it was granted. */
@Composable
expect fun rememberPermissionRequest(permission: AppPermission, onResult: (Boolean) -> Unit): () -> Unit

/** The display's quarter turns from the device's natural orientation, for [DeviceReadings.poses]. */
@Composable
expect fun rememberDisplayRotation(): Int

/** System back gesture or button (Android); iOS has no system back, so this does nothing there. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** Light or dark status bar icons, and hides the system bars while [immersive]. */
@Composable
expect fun SystemBarsEffect(lightBackground: Boolean, immersive: Boolean = false)

/**
 * Holds the screen in landscape (either way round, following the sensor) while composed with [enabled]; the previous
 * orientation behaviour returns when it leaves. Used by the Simple UI only; Classic never calls it.
 */
@Composable
expect fun LandscapeLock(enabled: Boolean)

/** A dialog that fills the window and draws behind the system bars. */
expect fun fullScreenDialogProperties(): androidx.compose.ui.window.DialogProperties
