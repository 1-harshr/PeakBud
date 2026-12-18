package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.regions.downsampleHgt
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.sink
import com.harsh.peakbud.platform.source
import okio.Path.Companion.toOkioPath
import okio.use
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in long-range benchmark on synthetic 1″ mountains (about 400 MB of tiles, kept in PEAKBUD_FAR_BENCH_DIR between runs).
 * Prints timings only; no hardware-dependent assertions.
 */
class FarViewPerformanceTest {
    private val area = GeoPoint(30.5, 79.5)

    @Test fun reportLongRadiusLatency() {
        val dir = System.getenv("PEAKBUD_FAR_BENCH_DIR")
        assumeTrue("Set PEAKBUD_FAR_BENCH_DIR to a scratch directory for synthetic tiles", dir != null)
        val root = File(dir!!).apply { mkdirs() }
        for (lat in 29..31) for (lon in 77..81) synthetic(root, lat, lon)
        val bounds = GeoBounds(29.0, 77.0, 32.0, 82.0)
        // A summit lookout: the highest ground on a 300 m grid within 10 km, where long views are open.
        val centre = HgtTerrain(root, bounds).use { terrain ->
            (-33..33).flatMap { i -> (-33..33).map { j -> GeoPoint(area.latitude + i * .0027, area.longitude + j * .0031) } }
                .maxBy { (terrain.sample(it) as TerrainSample.Valid).heightM }
        }
        val random = Random(7)
        val peaks = HgtTerrain(root, bounds).use { terrain ->
            List(2_000) { i ->
                val point = Geography.destination(centre, random.nextDouble(360.0), 2_000 + random.nextDouble(148_000.0))
                Peak("p$i", "Peak $i", point, (terrain.sample(point) as TerrainSample.Valid).heightM, "synthetic")
            }
        }
        for (radius in listOf(50_000.0, 100_000.0, 150_000.0)) {
            HgtTerrain(root, bounds).use { terrain ->
                var calls = 0L
                val counted = object : Terrain by terrain {
                    override fun sample(point: GeoPoint): TerrainSample { calls++; return terrain.sample(point) }
                }
                val ground = (terrain.sample(centre) as TerrainSample.Valid).heightM
                var first = -1.0
                val start = System.nanoTime()
                val scene = TerrainEngine().calculate(Observer(centre, ground), counted, peaks, CalculationSettings(radius),
                    onProgress = { if (first < 0) first = (System.nanoTime() - start) / 1e9 }, progressMs = 0)
                val seconds = (System.nanoTime() - start) / 1e9
                println("FAR BENCH radius=${(radius / 1000).toInt()}km seconds=${"%.2f".format(seconds)} firstPeaks=${"%.2f".format(first)} samples=$calls " +
                    "peaks=${scene.peaks.size} visible=${scene.peaks.count { it.visibility == Visibility.TERRAIN_VISIBLE }} " +
                    "farthestHorizon=${scene.horizon.maxOf { it.distanceM ?: 0.0 }.toInt()}")
                assertEquals(720, scene.horizon.size)
            }
            HgtTerrain(root, bounds).use { terrain ->
                val start = System.nanoTime()
                TerrainEngine().calculate(Observer(centre, (terrain.sample(centre) as TerrainSample.Valid).heightM), terrain, emptyList(), CalculationSettings(radius))
                println("FAR BENCH radius=${(radius / 1000).toInt()}km skylineOnlySeconds=${"%.2f".format((System.nanoTime() - start) / 1e9)}")
            }
        }
    }

    /** The same view with only the area's own tile at 1″ and the far ring at 3″, as an extended view stores it. */
    @Test fun reportMixedResolutionLatency() {
        val dir = System.getenv("PEAKBUD_FAR_BENCH_DIR")
        assumeTrue("Set PEAKBUD_FAR_BENCH_DIR to a scratch directory for synthetic tiles", dir != null)
        val root = File(dir!!).apply { mkdirs() }
        val coarse = root.resolve("3s").apply { mkdirs() }
        for (lat in 29..31) for (lon in 77..81) {
            synthetic(root, lat, lon)
            val name = HgtTerrain.tileName(lat, lon)
            if (coarse.resolve(name).length() != HgtTerrain.THREE_ARC_SECOND_BYTES)
                root.resolve(name).toOkioPath().source().use { input -> coarse.resolve(name).toOkioPath().sink().use { downsampleHgt(input, it) } }
        }
        fun pool() = HgtTerrain(null) { lat, lon ->
            val name = HgtTerrain.tileName(lat, lon)
            if (lat == 30 && lon == 79) root.resolve(name).toOkioPath() else coarse.resolve(name).toOkioPath()
        }
        val centre = pool().use { terrain ->
            (-33..33).flatMap { i -> (-33..33).map { j -> GeoPoint(area.latitude + i * .0027, area.longitude + j * .0031) } }
                .maxBy { (terrain.sample(it) as TerrainSample.Valid).heightM }
        }
        val random = Random(7)
        val peaks = pool().use { terrain ->
            List(2_000) { i ->
                val point = Geography.destination(centre, random.nextDouble(360.0), 2_000 + random.nextDouble(148_000.0))
                Peak("p$i", "Peak $i", point, (terrain.sample(point) as TerrainSample.Valid).heightM, "synthetic")
            }
        }
        pool().use { terrain ->
            val start = System.nanoTime()
            val scene = TerrainEngine().calculate(Observer(centre, (terrain.sample(centre) as TerrainSample.Valid).heightM), terrain, peaks,
                CalculationSettings(150_000.0, coverageM = 30_000.0))
            println("FAR BENCH mixed 1″/3″ radius=150km seconds=${"%.2f".format((System.nanoTime() - start) / 1e9)} peaks=${scene.peaks.size} " +
                "visible=${scene.peaks.count { it.visibility == Visibility.TERRAIN_VISIBLE }}")
        }
    }

    /** Ridged synthetic mountains: long ranges plus shorter spurs, 500 to 6,500 m. */
    private fun synthetic(root: File, lat: Int, lon: Int) {
        val file = root.resolve(HgtTerrain.tileName(lat, lon))
        if (file.length() == 3601L * 3601 * 2) return
        val row = ByteArray(3601 * 2)
        BufferedOutputStream(FileOutputStream(file), 1 shl 20).use { out ->
            for (r in 0 until 3601) {
                val y = lat + 1 - r / 3600.0
                for (c in 0 until 3601) {
                    val x = lon + c / 3600.0
                    val h = 3000 + 1800 * sin(y * 9.1 + x * 2.3) * cos(x * 7.7 - y * 1.9) +
                        900 * abs(sin(y * 41.0 + x * 13.0)) + 400 * sin(x * 97.0) * sin(y * 83.0)
                    val v = h.roundToInt()
                    row[c * 2] = (v shr 8).toByte(); row[c * 2 + 1] = v.toByte()
                }
                out.write(row)
            }
        }
    }
}
