package com.reelcounter.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.reelcounter.analytics.Category
import com.reelcounter.analytics.DailyUsage
import com.reelcounter.analytics.defaultCategory
import java.time.LocalDate

@Entity(tableName = "app_preferences", primaryKeys = ["packageId"])
data class AppPreference(
    val packageId: String,
    val timer: Boolean = false,
    val timerInstall: Long = 0,
    val goalMinutes: Int? = null,
    val categoryOverride: String? = null,
    val counted: Boolean = true,
) {
    val category get() = Category.entries.firstOrNull { it.name == categoryOverride } ?: defaultCategory(packageId)
}

@Entity(tableName = "collection_windows", primaryKeys = ["generation"])
data class CollectionWindow(val generation: Long, val start: Long, val end: Long?, val zone: String)

@Entity(tableName = "coverage", primaryKeys = ["generation", "start"])
data class CoverageRow(val generation: Long, val start: Long, val end: Long)

@Entity(
    tableName = "foreground_sessions",
    primaryKeys = ["generation", "start", "packageId"],
    indices = [Index("end"), Index("packageId", "start")],
)
data class SessionRow(
    val generation: Long, val packageId: String, val start: Long, val end: Long, val open: Boolean,
)

@Entity(tableName = "daily_usage", primaryKeys = ["epochDay", "packageId"])
data class DailyRow(
    val epochDay: Long, val packageId: String, val duration: Long, val opens: Int,
    val lastUsed: Long, val lateNight: Long,
    val overnight: Long? = null,
) {
    fun metric() = DailyUsage(packageId, LocalDate.ofEpochDay(epochDay), duration, opens, lastUsed, lateNight, overnight)
}

@Entity(tableName = "ingest_checkpoint", primaryKeys = ["id"])
data class Checkpoint(
    val id: Int = 0,
    val generation: Long = 0,
    val enabled: Boolean = false,
    val cursor: Long = 0,
    val importBoundary: Long = 0,
    val zone: String,
    val zoneCaptured: Boolean = false,
    val state: String = "",
    val boot: Int = -1,
    val clockOffset: Long = 0,
    val corner: Int = 1,
)

@Dao
interface UsageDao {
    @Query("SELECT * FROM ingest_checkpoint WHERE id = 0")
    suspend fun checkpoint(): Checkpoint?

    @Upsert suspend fun save(checkpoint: Checkpoint)
    @Upsert suspend fun save(window: CollectionWindow)
    @Upsert suspend fun save(preference: AppPreference)
    @Upsert suspend fun saveCoverage(coverage: List<CoverageRow>)
    @Upsert suspend fun saveSessions(sessions: List<SessionRow>)
    @Upsert suspend fun saveDaily(days: List<DailyRow>)
    @Upsert suspend fun saveScoreSettings(settings: ScoreSettingsRow)
    @Upsert suspend fun saveScoreTargets(targets: List<ScoreTargetsRow>)

    @Query("SELECT * FROM score_settings ORDER BY effectiveDay")
    suspend fun scoreSettings(): List<ScoreSettingsRow>

    @Query("SELECT * FROM score_targets")
    suspend fun scoreTargets(): List<ScoreTargetsRow>

    @Query("DELETE FROM score_targets")
    suspend fun clearScoreTargets()

    @Query("SELECT * FROM daily_usage ORDER BY epochDay")
    suspend fun days(): List<DailyRow>

    @Query("SELECT * FROM daily_usage WHERE epochDay BETWEEN :first AND :last")
    suspend fun daysBetween(first: Long, last: Long): List<DailyRow>

    @Query("SELECT duration FROM daily_usage WHERE epochDay = :day AND packageId = :packageId")
    suspend fun dailyDuration(day: Long, packageId: String): Long?

    @Query("SELECT * FROM coverage ORDER BY start")
    suspend fun coverage(): List<CoverageRow>

    @Query("SELECT * FROM coverage WHERE generation = :generation ORDER BY start DESC LIMIT 1")
    suspend fun lastCoverage(generation: Long): CoverageRow?

    @Query("SELECT * FROM collection_windows WHERE generation = :generation")
    suspend fun window(generation: Long): CollectionWindow?

    @Query("SELECT * FROM app_preferences")
    suspend fun preferences(): List<AppPreference>

    @Query("SELECT * FROM app_preferences WHERE packageId = :id")
    suspend fun preference(id: String): AppPreference?

    @Query("DELETE FROM foreground_sessions WHERE end < :before")
    suspend fun compact(before: Long)

    @Query("DELETE FROM foreground_sessions") suspend fun clearSessions()
    @Query("DELETE FROM daily_usage") suspend fun clearDaily()
    @Query("DELETE FROM coverage") suspend fun clearCoverage()
    @Query("DELETE FROM collection_windows") suspend fun clearWindows()
}

@Database(
    entities = [AppPreference::class, CollectionWindow::class, CoverageRow::class,
        SessionRow::class, DailyRow::class, Checkpoint::class, ScoreSettingsRow::class, ScoreTargetsRow::class],
    version = 2,
)
abstract class UsageDatabase : RoomDatabase() {
    abstract fun usage(): UsageDao
}
