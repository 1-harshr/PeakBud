package com.harsh.peakbud.platform

import com.harsh.peakbud.core.MagneticModel

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.room.Room
import androidx.room.RoomDatabase
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.peaks.PeakDatabase
import com.harsh.peakbud.data.peaks.PeakDatabaseConstructor
import com.harsh.peakbud.data.settings.AppSettings
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.device.DeviceReadings
import com.harsh.peakbud.device.IosDeviceReadings
import com.harsh.peakbud.device.IosPlaces
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.jetbrains.skia.TextLine
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDictionary
import platform.Foundation.dictionaryWithContentsOfFile
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIImage
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.Foundation.NSString
import platform.Foundation.NSCharacterSet
import platform.Foundation.URLQueryAllowedCharacterSet
import platform.Foundation.stringByAddingPercentEncodingWithAllowedCharacters

/** iOS services for the shared app; created once by MainViewController. */
@OptIn(ExperimentalForeignApi::class)
class IosPlatformServices : PlatformServices {
    private fun directory(kind: ULong): Path =
        (NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String).toPath()

    private val support: Path = directory(NSApplicationSupportDirectory).resolve("PeakBud").also { root ->
        fileSystem.createDirectories(root)
        // Downloaded terrain can be fetched again: keep it out of iCloud backups, like Android's noBackupFilesDir.
        NSURL.fileURLWithPath(root.toString()).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null)
    }

    override val storageDir: Path = support
    override val cacheDir: Path = directory(NSCachesDirectory)
    override val settingsFile: Path = support.resolve(AppSettings.FILE_NAME)

    override fun databaseBuilder(): RoomDatabase.Builder<PeakDatabase> =
        Room.databaseBuilder<PeakDatabase>(name = support.resolve(PeakDatabase.FILE_NAME).toString(), factory = { PeakDatabaseConstructor.initialize() })

    private val bundleRoot: Path = (NSBundle.mainBundle.resourcePath ?: error("No app bundle")).toPath()
    override fun openAsset(path: String): BufferedSource {
        require(!path.contains("..")) { "Invalid asset path" }
        return fileSystem.source(bundleRoot.resolve(path)).buffer()
    }

    override val deviceReadings: DeviceReadings by lazy { IosDeviceReadings() }
    override suspend fun placeName(point: GeoPoint): String? = IosPlaces.name(point)
    override suspend fun searchPlaces(query: String): List<AreaPlace> = IosPlaces.search(query)
    /** Poses already use true north when location access allows it; otherwise iOS offers no declination model. */
    override fun magneticDeclination(latitude: Double, longitude: Double, altitudeM: Double, epochMs: Long): Double =
        MagneticModel.declination(latitude, longitude, altitudeM, epochMs)

    // Firebase's own config file in the app bundle; absent in builds without Firebase.
    override val catalogUrl: String? by lazy {
        val file = NSBundle.mainBundle.pathForResource("GoogleService-Info", "plist")
        val config = file?.let { NSDictionary.dictionaryWithContentsOfFile(it) }
        com.harsh.peakbud.data.regions.RemoteCatalog.firebaseUrl(config?.get("PROJECT_ID") as? String)
    }
    override val appVersion: String? = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String

    private val timeFormatter = NSDateFormatter().apply { timeStyle = NSDateFormatterShortStyle; dateStyle = NSDateFormatterNoStyle }
    private val dateFormatter = NSDateFormatter().apply { dateStyle = NSDateFormatterMediumStyle; timeStyle = NSDateFormatterNoStyle }
    override fun formatTime(epochMs: Long): String = timeFormatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0))
    override fun formatDate(epochMs: Long): String = dateFormatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0))

    override fun beginBackgroundWork(text: BackgroundWorkText): BackgroundWork = IosBackgroundWork(text.title)

    override fun hasPermission(permission: AppPermission): Boolean = when (permission) {
        AppPermission.LOCATION -> IosDeviceReadings.hasLocation()
        AppPermission.CAMERA -> cameraAuthorized()
    }

    override fun openAppSettings() { open(UIApplicationOpenSettingsURLString) }
    /** iOS does not let apps open the Location Services page itself; the app's own settings page is the closest. */
    override fun openLocationSettings() { open(UIApplicationOpenSettingsURLString) }

    override fun openEmail(address: String, subject: String): Boolean {
        @Suppress("CAST_NEVER_SUCCEEDS")
        val encoded = (subject as NSString).stringByAddingPercentEncodingWithAllowedCharacters(NSCharacterSet.URLQueryAllowedCharacterSet) ?: ""
        val url = NSURL.URLWithString("mailto:$address?subject=$encoded") ?: return false
        if (!UIApplication.sharedApplication.canOpenURL(url)) return false
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
        return true
    }

    override fun openInMaps(point: GeoPoint, name: String) {
        // Everything but letters and digits encoded, so a name can't add its own parameters.
        val label = (name as NSString).stringByAddingPercentEncodingWithAllowedCharacters(NSCharacterSet.alphanumericCharacterSet) ?: ""
        open("https://maps.apple.com/?ll=${formatUs("%.6f", point.latitude)},${formatUs("%.6f", point.longitude)}&q=$label")
    }

    private fun open(address: String) {
        NSURL.URLWithString(address)?.let { UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any>(), null) }
    }

    /** Draws a caption strip under the view ("PeakBud · place · direction · date") and opens the share sheet. */
    override suspend fun shareImage(image: ImageBitmap, caption: String) {
        val png = withContext(Dispatchers.IO) {
            val view = Image.makeFromBitmap(image.asSkiaBitmap())
            val strip = (view.width * .09f).toInt()
            val surface = Surface.makeRasterN32Premul(view.width, view.height + strip)
            val canvas = surface.canvas
            canvas.clear(0xFF1F3A2E.toInt())
            canvas.drawImage(view, 0f, 0f)
            val typeface = FontMgr.default.matchFamilyStyle(null, FontStyle.BOLD)
            val font = Font(typeface, strip * .36f)
            val pad = strip * .35f
            var text = caption
            while (text.length > 1 && TextLine.make(text, font).width > view.width - pad * 2) text = text.dropLast(2) + "…"
            val line = TextLine.make(text, font)
            val metrics = font.metrics
            canvas.drawTextLine(line, pad, view.height + strip / 2f - (metrics.ascent + metrics.descent) / 2, Paint().apply { color = 0xFFFFFFFF.toInt() })
            surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("Could not encode the view")
        }
        val data = png.usePinned { NSData.create(bytes = it.addressOf(0), length = png.size.toULong()) }
        val picture = UIImage.imageWithData(data) ?: return
        presentShareSheet(picture, caption)
    }

    override suspend fun savePhoto(image: ImageBitmap): Boolean {
        val picture = withContext(Dispatchers.IO) { photoUiImage(image) } ?: return false
        return saveToPhotos(picture)
    }

    override suspend fun sharePhoto(image: ImageBitmap, caption: String) {
        val picture = withContext(Dispatchers.IO) { photoUiImage(image) } ?: return
        presentShareSheet(picture, caption)
    }

    private fun presentShareSheet(picture: UIImage, caption: String) {
        val sheet = UIActivityViewController(listOf(picture, caption), null)
        val presenter = topViewController() ?: return
        sheet.popoverPresentationController?.sourceView = presenter.view
        presenter.presentViewController(sheet, animated = true, completion = null)
    }
}

internal fun topViewController(): UIViewController? {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    val window = scene?.windows?.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
        ?: scene?.windows?.firstOrNull() as? UIWindow
    var top = window?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}
