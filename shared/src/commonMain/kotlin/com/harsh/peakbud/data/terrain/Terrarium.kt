package com.harsh.peakbud.data.terrain

import com.harsh.peakbud.core.toRadians
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan
import okio.Buffer
import okio.Inflater
import okio.InflaterSource
import okio.buffer
import okio.use

/**
 * Mapzen/Tilezen "Terrarium" elevation tiles, served free from the AWS Open Data terrain-tiles bucket at every zoom:
 * 256 × 256 Web Mercator PNGs whose red, green and blue bytes encode height as R·256 + G + B/256 − 32768 metres.
 * Distant terrain needs far less detail than a hiking area, and these come ready at any detail, so a far view fetches
 * only what it can resolve (see FarDetail) instead of full-detail tiles it would throw away.
 *
 * Each 1° tile is resampled once, at download time, into the same grid format as HGT (big-endian 16-bit metres, rows
 * from the north, edges shared with neighbours) at the spacing chosen for it, so the view reads it like any other tile.
 */
object Terrarium {
    const val TILE_PX = 256
    /** Web Mercator's sphere: the WGS84 equatorial radius. */
    private const val MERCATOR_RADIUS_M = 6_378_137.0
    /** Ground width of the world at one pixel per Web Mercator unit at the equator, in metres. */
    const val EQUATOR_M = 2 * PI * MERCATOR_RADIUS_M

    fun url(zoom: Int, x: Int, y: Int): String {
        require(zoom in 0..15 && x in 0 until (1 shl zoom) && y in 0 until (1 shl zoom))
        return "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$zoom/$x/$y.png"
    }

    /** Global pixel column (Web Mercator, [zoom]) of [longitude]; pixel centres sit at whole numbers plus 0.5. */
    fun pixelX(longitude: Double, zoom: Int): Double = (longitude + 180) / 360 * (TILE_PX shl zoom)
    /** Global pixel row (Web Mercator, [zoom]) of [latitude]. */
    fun pixelY(latitude: Double, zoom: Int): Double =
        (1 - asinh(tan(toRadians(latitude))) / PI) / 2 * (TILE_PX shl zoom)

    /** Terrarium tiles (x, y) at [zoom] needed to interpolate every post of the 1° tile at ([latitude], [longitude]). */
    fun tilesFor(latitude: Int, longitude: Int, zoom: Int): List<Pair<Int, Int>> {
        val count = 1 shl zoom
        fun tile(pixel: Double) = (floor(pixel).toInt() / TILE_PX).coerceIn(0, count - 1)
        // One pixel beyond each edge, so the bilinear neighbours of the edge posts are included.
        val west = tile(pixelX(longitude.toDouble(), zoom) - 1); val east = tile(pixelX(longitude + 1.0, zoom) + 1)
        val north = tile(pixelY(latitude + 1.0, zoom) - 1); val south = tile(pixelY(latitude.toDouble(), zoom) + 1)
        return (north..south).flatMap { y -> (west..east).map { x -> x to y } }
    }

    /** Heights (metres, rows from the north) of one tile, decoded from [png]. */
    fun decode(png: ByteArray): FloatArray {
        val image = Png.decodeRgb(png)
        require(image.width == TILE_PX && image.height == TILE_PX) { "Unexpected terrain tile size" }
        val pixels = image.rgb
        return FloatArray(TILE_PX * TILE_PX) { i ->
            val r = pixels[i * 3].toInt() and 255; val g = pixels[i * 3 + 1].toInt() and 255; val b = pixels[i * 3 + 2].toInt() and 255
            r * 256f + g + b / 256f - 32768f
        }
    }

    /**
     * The 1° tile at ([latitude], [longitude]) as an HGT-format grid with posts every [postingArcSec] seconds, read from
     * Terrarium tiles at [zoom] by bilinear interpolation between pixel centres. [heights] gives a decoded tile (see
     * [decode]) or null where the source has none; posts that need a missing tile are written as voids.
     *
     * Terrarium includes sea-floor depths and has no land mask, so heights below sea level are written as 0: the sea
     * surface is what a sight line meets. Dry land below sea level (the Dead Sea shore) is raised to 0 too, which never
     * matters for distant views.
     */
    fun resample(latitude: Int, longitude: Int, postingArcSec: Int, zoom: Int, heights: (Int, Int) -> FloatArray?): ByteArray {
        require(postingArcSec > 0 && 3600 % postingArcSec == 0)
        val side = 3600 / postingArcSec + 1
        val out = ByteArray(side * side * 2)
        val count = 1 shl zoom
        val columns = DoubleArray(side) { c -> pixelX(longitude + c.toDouble() / (side - 1), zoom) - 0.5 }
        var lastKey = -1L; var last: FloatArray? = null
        fun pixel(x: Int, y: Int): Float? {
            val row = y.coerceIn(0, TILE_PX * count - 1)
            val tileX = x.floorDiv(TILE_PX).mod(count); val tileY = row / TILE_PX
            val key = tileX.toLong() * count + tileY
            val tile = if (key == lastKey) last else heights(tileX, tileY).also { lastKey = key; last = it }
            tile ?: return null
            return tile[(row - tileY * TILE_PX) * TILE_PX + x.mod(TILE_PX)]
        }
        for (r in 0 until side) {
            val py = pixelY(latitude + 1 - r.toDouble() / (side - 1), zoom) - 0.5
            val top = floor(py).toInt(); val fy = py - top
            for (c in 0 until side) {
                val px = columns[c]
                val left = floor(px).toInt(); val fx = px - left
                val a = pixel(left, top); val b = pixel(left + 1, top); val d = pixel(left, top + 1); val e = pixel(left + 1, top + 1)
                val value = if (a == null || b == null || d == null || e == null) HGT_VOID.toInt()
                    else ((a * (1 - fx) + b * fx) * (1 - fy) + (d * (1 - fx) + e * fx) * fy).roundToInt().coerceIn(0, Short.MAX_VALUE.toInt())
                val at = (r * side + c) * 2
                out[at] = (value shr 8).toByte(); out[at + 1] = value.toByte()
            }
        }
        return out
    }

    private const val HGT_VOID: Short = Short.MIN_VALUE
}

/**
 * A minimal PNG reader for the 8-bit RGB or RGBA, non-interlaced images Terrarium serves, in common code: zlib from
 * Okio and the five scanline filters of the PNG specification. Platform decoders (BitmapFactory, UIImage) are not used
 * because they may premultiply alpha or convert colour spaces, and either would silently corrupt heights packed into
 * the colour bytes; this also runs unchanged in host tests and on both platforms.
 */
internal object Png {
    class Image(val width: Int, val height: Int, val rgb: ByteArray)
    private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    /** Largest image accepted, in pixels; a terrain tile is 256 × 256. */
    private const val MAX_PIXELS = 1 shl 20

    fun decodeRgb(png: ByteArray): Image {
        val source = Buffer().write(png)
        require(source.readByteArray(8).contentEquals(SIGNATURE)) { "Not a PNG image" }
        var width = 0; var height = 0; var channels = 0
        val compressed = Buffer()
        while (true) {
            val length = source.readInt()
            require(length in 0..png.size) { "Damaged PNG image" }
            val type = source.readUtf8(4)
            val data = source.readByteArray(length.toLong())
            source.skip(4) // CRC; the download's own checks cover damaged transfers
            when (type) {
                "IHDR" -> {
                    val header = Buffer().write(data)
                    width = header.readInt(); height = header.readInt()
                    val depth = header.readByte().toInt(); val colour = header.readByte().toInt()
                    header.readByte(); header.readByte(); val interlace = header.readByte().toInt()
                    require(depth == 8 && (colour == 2 || colour == 6) && interlace == 0) { "Unsupported PNG format" }
                    require(width in 1..MAX_PIXELS && height in 1..MAX_PIXELS && width.toLong() * height <= MAX_PIXELS) { "PNG image too large" }
                    channels = if (colour == 2) 3 else 4
                }
                "IDAT" -> compressed.write(data)
                "IEND" -> break
            }
        }
        require(channels > 0) { "PNG image has no header" }
        val stride = width * channels
        val raw = InflaterSource(compressed, Inflater()).buffer().use { it.readByteArray() }
        require(raw.size == (stride + 1) * height) { "Damaged PNG image" }
        val rgb = ByteArray(width * height * 3)
        var previous = ByteArray(stride)
        var line = ByteArray(stride)
        for (y in 0 until height) {
            val offset = y * (stride + 1)
            val filter = raw[offset].toInt()
            for (x in 0 until stride) {
                val value = raw[offset + 1 + x].toInt() and 255
                val a = if (x >= channels) line[x - channels].toInt() and 255 else 0
                val b = previous[x].toInt() and 255
                val c = if (x >= channels) previous[x - channels].toInt() and 255 else 0
                line[x] = (value + when (filter) {
                    0 -> 0
                    1 -> a
                    2 -> b
                    3 -> (a + b) / 2
                    4 -> paeth(a, b, c)
                    else -> throw IllegalArgumentException("Damaged PNG image")
                }).toByte()
            }
            for (x in 0 until width) {
                line.copyInto(rgb, (y * width + x) * 3, x * channels, x * channels + 3)
            }
            val swap = previous; previous = line; line = swap
        }
        return Image(width, height, rgb)
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a); val pb = kotlin.math.abs(p - b); val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }
}
