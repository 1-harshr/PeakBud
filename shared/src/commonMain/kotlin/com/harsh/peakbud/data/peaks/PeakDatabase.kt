package com.harsh.peakbud.data.peaks

import androidx.room.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

@Entity(tableName = "peaks", primaryKeys = ["packKey", "sourceId"], indices = [Index(value = ["packKey", "latitude", "longitude"])])
data class PeakRecord(
    val packKey: String, val sourceId: String, val name: String,
    val latitude: Double, val longitude: Double, val publishedHeightM: Double?, val source: String,
) {
    fun toPeak() = Peak(sourceId, name, GeoPoint(latitude, longitude), publishedHeightM, source)
}

/**
 * One peak per source id across overlapping packs (neighbouring areas and a far-view ring often list the same summit).
 * Keeps the record from the earliest pack in [preferredKeys], so the active area's own catalogue wins.
 */
fun distinctPeaks(records: List<PeakRecord>, preferredKeys: List<String>): List<Peak> {
    val rank = preferredKeys.withIndex().associate { it.value to it.index }
    return records.groupBy { it.sourceId }.values.map { same -> same.minBy { rank[it.packKey] ?: Int.MAX_VALUE }.toPeak() }
}

@Entity(tableName = "regions")
data class RegionRecord(@PrimaryKey val packKey: String, val regionId: String, val name: String, val version: String)

@Dao
interface PeakDao {
    @Query("SELECT * FROM peaks WHERE packKey = :key AND latitude BETWEEN :south AND :north AND longitude BETWEEN :west AND :east")
    suspend fun candidates(key: String, south: Double, west: Double, north: Double, east: Double): List<PeakRecord>
    /** Peaks of several packs in one rectangle; the same summit may come back once per pack, see [distinctPeaks]. */
    @Query("SELECT * FROM peaks WHERE packKey IN (:keys) AND latitude BETWEEN :south AND :north AND longitude BETWEEN :west AND :east")
    suspend fun candidatesIn(keys: List<String>, south: Double, west: Double, north: Double, east: Double): List<PeakRecord>
    /**
     * Every peak of these packs, for "Choose spot" name search. Names are matched in Kotlin ([com.harsh.peakbud.feature.panorama.SpotSearch.fold]):
     * SQLite's LIKE ignores case for ASCII letters only, so "punch" would never find "Bandarpūnch" here.
     */
    @Query("SELECT * FROM peaks WHERE packKey IN (:keys)")
    suspend fun allIn(keys: List<String>): List<PeakRecord>
    @Query("SELECT * FROM regions WHERE packKey = :key") suspend fun region(key: String): RegionRecord?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(peaks: List<PeakRecord>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertRegion(region: RegionRecord)
    @Query("DELETE FROM peaks WHERE packKey = :key") suspend fun deletePeaks(key: String)
    @Query("DELETE FROM regions WHERE packKey = :key") suspend fun deleteRegion(key: String)

    /** Replaces a pack's cached peak catalogue in one transaction. */
    @Transaction
    suspend fun replace(key: String, peaks: List<PeakRecord>, region: RegionRecord) {
        deletePeaks(key)
        insert(peaks)
        insertRegion(region)
    }

    @Transaction
    suspend fun remove(key: String) {
        deletePeaks(key)
        deleteRegion(key)
    }
}

@Database(entities = [PeakRecord::class, RegionRecord::class], version = 1, exportSchema = true)
@ConstructedBy(PeakDatabaseConstructor::class)
abstract class PeakDatabase : RoomDatabase() {
    abstract fun peaks(): PeakDao
    companion object {
        /** The same SQLite file name as earlier Android versions, so existing caches stay valid. */
        const val FILE_NAME = "peakbud.db"
        fun build(builder: Builder<PeakDatabase>): PeakDatabase =
            builder.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    }
}

// Room generates the actual implementation for each platform.
@Suppress("KotlinNoActualForExpect")
expect object PeakDatabaseConstructor : RoomDatabaseConstructor<PeakDatabase> {
    override fun initialize(): PeakDatabase
}
